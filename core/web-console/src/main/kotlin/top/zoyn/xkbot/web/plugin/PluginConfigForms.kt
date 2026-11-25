@file:OptIn(kotlinx.serialization.InternalSerializationApi::class)

package top.zoyn.xkbot.web.plugin

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.serializerOrNull
import top.zoyn.xkbot.api.config.WebField
import java.lang.reflect.InvocationTargetException
import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible
import kotlin.reflect.jvm.javaField
import kotlin.reflect.jvm.jvmErasure

/** 一个插件配置文件的访问句柄（由 app 从插件管理器的 `@Config` 绑定适配而来）。 */
public interface PluginConfigFile {
    /** 文件名（`config.conf` / `<key>.conf`）。 */
    public val file: String
    /** 配置数据类。 */
    public val type: KClass<*>
    /** 当前生效的值。 */
    public fun current(): Any?
    /** 写回：经插件 `ConfigStore.save` 落盘，文件监听随后触发热重载。 */
    public fun save(value: Any)
}

/** 插件配置访问入口。插件未加载返回 null；已加载但没有 `@Config` 字段返回空列表。 */
public fun interface PluginConfigAccess {
    public fun files(pluginId: String): List<PluginConfigFile>?

    public companion object {
        public val NONE: PluginConfigAccess = PluginConfigAccess { null }
    }
}

// ---------------- DTO（API-CONTRACT §7.5） ----------------

@Serializable
public data class PluginConfigFieldDto(
    val key: String,
    val label: String = "",
    val help: String = "",
    /** `text` / `textarea` / `number` / `switch` / `select` / `list` / `json`。 */
    val kind: String,
    val secret: Boolean = false,
    val nullable: Boolean = false,
    val options: List<String> = emptyList(),
    val value: JsonElement = JsonNull,
)

@Serializable
public data class PluginConfigFileDto(val file: String, val title: String = "", val fields: List<PluginConfigFieldDto> = emptyList())

@Serializable
public data class PluginConfigDto(val files: List<PluginConfigFileDto> = emptyList())

@Serializable
public data class PluginConfigSaveRequest(val file: String = "", val values: Map<String, JsonElement> = emptyMap())

@Serializable
public data class PluginConfigSaveResult(
    val ok: Boolean,
    val message: String = "",
    val errors: Map<String, String> = emptyMap(),
)

/** 合并结果：[ok] 时 [value] 为新对象，[changed] 为实际变更的键；否则 [errors]（字段级）或 [message]（整体）说明原因。 */
public class ConfigMergeResult(
    public val value: Any?,
    public val changed: List<String>,
    public val errors: Map<String, String>,
    public val message: String = "",
) {
    public val ok: Boolean get() = value != null && errors.isEmpty()
}

/**
 * Tier 0 配置表单：反射 `@Config` 数据类主构造参数生成字段描述、合并写回（API-CONTRACT §7.5）。
 *
 * - 嵌套 data class 展开为点分键（最多 4 层）；可空的嵌套 data class 作为 `json`
 * - `String` → `text`（`@WebField(multiline = true)` 为 `textarea`）；数值 → `number`；`Boolean` → `switch`；
 *   枚举 → `select`（options 为常量名）；元素为 String / 数值 / 布尔 / 枚举的 List / Set → `list`；其他 → `json`
 * - `secret` 字段的值返回 `"******"`（为空时返回空串）；提交 `"******"` 视为不修改
 * - 没有标 `@WebField(secret = true)` 的旧插件也要防泄露：文本字段名称像密钥（`apiKey`、`botToken`、`password`）
 *   时自动按 secret 处理；`list` / `json` 字段内部按键名打码（如供应商列表里的 `apiKey`、`headers.Authorization`），
 *   保存时还原（见 [looksSecret]、[maskSecrets]、[restoreSecrets]）
 */
public object PluginConfigForms {
    public const val SECRET_MASK: String = "******"
    private const val MAX_DEPTH = 4

    /** 字段规格（内部用）：点分键 → 构造参数路径。 */
    internal class FieldSpec(
        val key: String,
        /** 叶子字段名（点分键的最后一段），用于按名称识别密钥。 */
        val name: String,
        val path: List<KParameter>,
        val type: KType,
        val kind: String,
        val label: String,
        val help: String,
        /** 整个值打码：`@WebField(secret = true)`，或文本字段的名称像密钥（[looksSecret]）。 */
        val secret: Boolean,
        val options: List<String>,
    )

    private fun webField(owner: KClass<*>, p: KParameter): WebField? =
        p.findAnnotation<WebField>()
            ?: owner.memberProperties.firstOrNull { it.name == p.name }?.let { prop ->
                prop.findAnnotation<WebField>() ?: prop.javaField?.getAnnotation(WebField::class.java)
            }

    private val NUMBER_CLASSES: Set<KClass<*>> = setOf(Int::class, Long::class, Short::class, Byte::class, Double::class, Float::class)
    private val SCALAR_CLASSES: Set<KClass<*>> = NUMBER_CLASSES + setOf(String::class, Boolean::class)

    private fun isNestedDataClass(k: KClass<*>): Boolean = k.isData && k.primaryConstructor != null

    internal fun specs(klass: KClass<*>): List<FieldSpec> = collect(klass, prefix = "", parents = emptyList(), depth = 0)

    private fun collect(klass: KClass<*>, prefix: String, parents: List<KParameter>, depth: Int): List<FieldSpec> {
        val ctor = klass.primaryConstructor ?: return emptyList()
        val params = ctor.parameters.withIndex().sortedWith(
            compareBy<IndexedValue<KParameter>> { webField(klass, it.value)?.order ?: 0 }.thenBy { it.index },
        ).map { it.value }
        val out = mutableListOf<FieldSpec>()
        for (p in params) {
            val name = p.name ?: continue
            val key = if (prefix.isEmpty()) name else "$prefix.$name"
            val anno = webField(klass, p)
            val type = p.type
            val erasure = type.jvmErasure
            if (!type.isMarkedNullable && isNestedDataClass(erasure) && depth < MAX_DEPTH) {
                out += collect(erasure, key, parents + p, depth + 1)
                continue
            }
            val (kind, options) = kindOf(type, anno)
            out += FieldSpec(
                key, name, parents + p, type, kind,
                label = anno?.label.orEmpty(), help = anno?.help.orEmpty(),
                secret = anno?.secret == true || ((kind == "text" || kind == "textarea") && looksSecret(name)),
                options = options,
            )
        }
        return out
    }

    private fun kindOf(type: KType, anno: WebField?): Pair<String, List<String>> {
        val k = type.jvmErasure
        return when {
            k == String::class || k == Char::class -> (if (anno?.multiline == true) "textarea" else "text") to emptyList()
            k in NUMBER_CLASSES -> "number" to emptyList()
            k == Boolean::class -> "switch" to emptyList()
            k.java.isEnum -> "select" to k.java.enumConstants.map { (it as Enum<*>).name }
            (k == List::class || k == Set::class || k == Collection::class) && isScalarElement(type) -> "list" to emptyList()
            else -> "json" to emptyList()
        }
    }

    private fun isScalarElement(type: KType): Boolean {
        val arg = type.arguments.firstOrNull()?.type?.jvmErasure ?: return false
        return arg in SCALAR_CLASSES || arg.java.isEnum
    }

    @Suppress("UNCHECKED_CAST")
    private fun readParam(owner: Any, p: KParameter): Any? {
        val prop = owner::class.memberProperties.firstOrNull { it.name == p.name } as KProperty1<Any, *>? ?: return null
        return try {
            prop.isAccessible = true
            prop.get(owner)
        } catch (_: Throwable) {
            prop.javaField?.let { f -> f.isAccessible = true; f.get(owner) }
        }
    }

    private fun valueAt(root: Any?, path: List<KParameter>): Any? =
        path.fold(root) { acc, p -> if (acc == null) null else readParam(acc, p) }

    /**
     * 生成字段描述（含当前值，密钥打码）。
     *
     * - [FieldSpec.secret] 字段整体打码。
     * - `list` / `json` 字段内部按名称识别密钥（[looksSecret]），只把对应的字符串打码；
     *   字段名本身像密钥（如 `apiKeys`）时，其中所有字符串都打码。
     */
    public fun describe(file: String, klass: KClass<*>, current: Any?): PluginConfigFileDto {
        val fields = specs(klass).map { s ->
            val raw = valueAt(current, s.path)
            var help = s.help
            val value = when {
                s.secret -> JsonPrimitive(if (raw == null || raw.toString().isEmpty()) "" else SECRET_MASK)
                s.kind == "list" || s.kind == "json" -> {
                    val plain = anyToJson(raw)
                    val masked = maskSecrets(plain, looksSecret(s.name))
                    if (masked != plain) help = listOf(help, MASKED_HELP).filter { it.isNotEmpty() }.joinToString(" · ")
                    masked
                }
                else -> anyToJson(raw)
            }
            PluginConfigFieldDto(
                key = s.key, label = s.label, help = help, kind = s.kind, secret = s.secret,
                nullable = s.type.isMarkedNullable, options = s.options, value = value,
            )
        }
        return PluginConfigFileDto(file = file, title = "", fields = fields)
    }

    /** 任意值 → JSON：优先 [WebJson] 规则，其次 data class 反射，最后 toString。 */
    internal fun anyToJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to anyToJson(v) })
        is Iterable<*> -> JsonArray(value.map(::anyToJson))
        is Array<*> -> JsonArray(value.map(::anyToJson))
        else -> runCatching { WebJson.toJson(value) }.getOrElse {
            val k = value::class
            if (isNestedDataClass(k)) {
                JsonObject(k.primaryConstructor!!.parameters.associate { p -> p.name!! to anyToJson(readParam(value, p)) })
            } else {
                JsonPrimitive(value.toString())
            }
        }
    }

    /**
     * 把 [values] 合并进 [current]，返回新对象或字段级错误。不写盘。
     * 未知键、类型不符、枚举值不在选项里、构造器校验（`init { require(...) }`）失败都会报错。
     */
    public fun merge(klass: KClass<*>, current: Any?, values: Map<String, JsonElement>): ConfigMergeResult {
        val specs = specs(klass).associateBy { it.key }
        val errors = LinkedHashMap<String, String>()
        val overrides = HashMap<List<KParameter>, Any?>()
        val changed = mutableListOf<String>()
        for ((key, element) in values) {
            val spec = specs[key]
            if (spec == null) { errors[key] = "未知字段"; continue }
            if (spec.secret && element is JsonPrimitive && element.isString && element.content == SECRET_MASK) continue
            try {
                // list / json 字段里被打码的密钥还原成当前值，再按类型转换
                val restored = if (spec.kind == "list" || spec.kind == "json") {
                    restoreSecrets(element, anyToJson(valueAt(current, spec.path)), looksSecret(spec.name), key)
                } else {
                    element
                }
                val v = convert(restored, spec.type)
                overrides[spec.path] = v
                if (valueAt(current, spec.path) != v) changed += key
            } catch (e: ConfigValueException) {
                errors[key] = e.message ?: "格式不对"
            }
        }
        if (errors.isNotEmpty()) return ConfigMergeResult(null, emptyList(), errors, "有 ${errors.size} 个字段不合法")
        return try {
            ConfigMergeResult(rebuild(klass, current, emptyList(), overrides), changed, emptyMap())
        } catch (e: ConfigValueException) {
            ConfigMergeResult(null, emptyList(), emptyMap(), "校验失败：${e.message ?: "构造配置对象出错"}")
        }
    }

    private fun rebuild(klass: KClass<*>, current: Any?, prefix: List<KParameter>, overrides: Map<List<KParameter>, Any?>): Any {
        val ctor = klass.primaryConstructor ?: throw ConfigValueException("${klass.simpleName} 没有主构造器")
        val args = HashMap<KParameter, Any?>()
        for (p in ctor.parameters) {
            val path = prefix + p
            val currentValue = if (current != null) readParam(current, p) else null
            val erasure = p.type.jvmErasure
            when {
                overrides.containsKey(path) -> args[p] = overrides[path]
                !p.type.isMarkedNullable && isNestedDataClass(erasure) && prefix.size < MAX_DEPTH &&
                    overrides.keys.any { it.size > path.size && it.subList(0, path.size) == path } ->
                    args[p] = rebuild(erasure, currentValue, path, overrides)
                current != null -> args[p] = currentValue
                p.isOptional -> Unit
                else -> args[p] = null
            }
        }
        return try {
            ctor.isAccessible = true
            ctor.callBy(args)!!
        } catch (e: InvocationTargetException) {
            throw ConfigValueException(e.targetException?.message ?: "校验失败")
        } catch (e: IllegalArgumentException) {
            throw ConfigValueException(e.message ?: "校验失败")
        }
    }

    // ---------------- 密钥识别与打码 ----------------

    private const val MASKED_HELP = "其中的密钥显示为 ******，保持原样即不修改"

    /** 末段是这些词时视为密钥（单数）。 */
    private val SECRET_WORDS = setOf("password", "passwd", "pwd", "passphrase", "secret", "token", "cookie", "credential", "credentials", "authorization")
    /** 末段是这些词的复数形式时视为密钥列表（`apiKeys`、`tokens`）。 */
    private val SECRET_PLURALS = setOf("passwords", "secrets", "tokens", "cookies", "keys")
    /** `key` / `keys` 前面是这些词时才视为密钥：`apiKey`、`secretKey`；`galleryKey`、`cacheKey` 不算。 */
    private val KEY_QUALIFIERS = setOf("api", "secret", "private", "access", "app", "auth", "client", "signing", "sign", "encryption", "master", "session")
    /** 复数 token 等前面是这些词时是计数而不是密钥：`maxTokens`、`totalTokens`。 */
    private val COUNT_WORDS = setOf("max", "min", "total", "input", "output", "prompt", "completion", "used", "remaining", "daily", "count", "num", "limit")

    /** 把 `apiKey` / `api_key` / `X-Api-Key` / `APIKey` 拆成小写单词。 */
    private fun words(name: String): List<String> =
        name.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")
            .split(Regex("[^A-Za-z0-9]+"))
            .filter { it.isNotEmpty() }
            .map { it.lowercase() }

    /**
     * 按名称判断字段是不是密钥：看最后一个单词。
     * - `password`、`secret`、`token`、`cookie`、`credential`、`authorization` → 是（`botToken`、`clientSecret`、`Authorization`）
     * - `key` 前面是 api / secret / private / access 等 → 是（`apiKey`、`X-Api-Key`）；`galleryKey`、`cacheKey` → 否
     * - 复数（`apiKeys`、`tokens`）同样算，前面是 max / total 等计数词时不算（`maxTokens`）
     * - 末段不是这些词的不算：`apiKeyEnvironmentVariable`、`tokenLimit`、`passwordHint`
     */
    internal fun looksSecret(name: String): Boolean {
        val w = words(name)
        val last = w.lastOrNull() ?: return false
        val prev = w.getOrNull(w.size - 2)
        return when {
            last in SECRET_WORDS -> true
            last == "key" -> prev in KEY_QUALIFIERS
            last in SECRET_PLURALS -> when (last) {
                "keys" -> prev in KEY_QUALIFIERS
                else -> prev !in COUNT_WORDS
            }
            else -> false
        }
    }

    /** 把 JSON 里名称像密钥的字符串（[all] 时为全部字符串）替换成 [SECRET_MASK]；空串保持为空。 */
    internal fun maskSecrets(e: JsonElement, all: Boolean = false): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (k, v) -> maskSecrets(v, all || looksSecret(k)) })
        is JsonArray -> JsonArray(e.map { maskSecrets(it, all) })
        is JsonPrimitive -> if (all && e.isString && e.content.isNotEmpty()) JsonPrimitive(SECRET_MASK) else e
    }

    /** 数组元素的身份字段：用来在重排、增删后把打码的密钥对回原来那一项。 */
    private val IDENTITY_KEYS = listOf("id", "name", "key")

    /**
     * [maskSecrets] 的逆操作：提交值里处在密钥位置、内容为 [SECRET_MASK] 的字符串换回 [original] 对应位置的值。
     *
     * 数组元素先按身份字段（`id` / `name` / `key`）匹配原数组里唯一的同值项；没有身份字段时，
     * 数组长度不变才按下标匹配。对不上（新增的项、改了 id）且仍是掩码时报错，要求重新填写，
     * 不会把掩码当成新值写进配置。不在密钥位置的 `"******"` 按普通文本保留。
     */
    internal fun restoreSecrets(submitted: JsonElement, original: JsonElement?, all: Boolean, path: String): JsonElement = when (submitted) {
        is JsonObject -> JsonObject(submitted.mapValues { (k, v) ->
            restoreSecrets(v, (original as? JsonObject)?.get(k), all || looksSecret(k), "$path.$k")
        })
        is JsonArray -> JsonArray(submitted.mapIndexed { i, v ->
            restoreSecrets(v, counterpart(v, i, submitted.size, original as? JsonArray), all, "$path[$i]")
        })
        is JsonPrimitive -> when {
            !(all && submitted.isString && submitted.content == SECRET_MASK) -> submitted
            original is JsonPrimitive && original.isString && original.content.isNotEmpty() -> original
            else -> throw ConfigValueException("$path 的密钥无法对应到原值（新增或改了 id 的项），请重新填写")
        }
    }

    private fun counterpart(element: JsonElement, index: Int, size: Int, original: JsonArray?): JsonElement? {
        if (original == null) return null
        val obj = element as? JsonObject
        val idKey = obj?.let { o -> IDENTITY_KEYS.firstOrNull { (o[it] as? JsonPrimitive)?.isString == true } }
        if (obj != null && idKey != null) {
            val matches = original.filter { (it as? JsonObject)?.get(idKey) == obj[idKey] }
            return matches.singleOrNull()
        }
        return if (original.size == size) original.getOrNull(index) else null
    }
    internal class ConfigValueException(message: String) : RuntimeException(message)

    /** JSON → 目标类型（数字字符串、"true"/"false" 字符串也接受）。 */
    @Suppress("UNCHECKED_CAST")
    internal fun convert(element: JsonElement, type: KType): Any? {
        if (element is JsonNull) {
            if (type.isMarkedNullable) return null
            throw ConfigValueException("不能为空")
        }
        val k = type.jvmErasure
        val prim = element as? JsonPrimitive
        fun text(): String = prim?.content ?: throw ConfigValueException("必须是单个值")
        return when {
            k == String::class -> if (prim != null) prim.content else throw ConfigValueException("必须是字符串")
            k == Char::class -> text().singleOrNull() ?: throw ConfigValueException("必须是单个字符")
            k == Int::class -> text().trim().toIntOrNull() ?: throw ConfigValueException("必须是整数")
            k == Long::class -> text().trim().toLongOrNull() ?: throw ConfigValueException("必须是整数")
            k == Short::class -> text().trim().toShortOrNull() ?: throw ConfigValueException("必须是整数")
            k == Byte::class -> text().trim().toByteOrNull() ?: throw ConfigValueException("必须是整数")
            k == Double::class -> text().trim().toDoubleOrNull() ?: throw ConfigValueException("必须是数字")
            k == Float::class -> text().trim().toFloatOrNull() ?: throw ConfigValueException("必须是数字")
            k == Boolean::class -> when (prim?.booleanOrNull ?: text().trim().lowercase().toBooleanStrictOrNull()) {
                true -> true
                false -> false
                null -> throw ConfigValueException("必须是 true 或 false")
            }
            k.java.isEnum -> {
                val name = text().trim()
                k.java.enumConstants.firstOrNull { (it as Enum<*>).name == name }
                    ?: throw ConfigValueException("必须是 ${k.java.enumConstants.joinToString(" / ") { (it as Enum<*>).name }} 之一")
            }
            k == List::class || k == Collection::class || k == Iterable::class || k == Set::class -> {
                val arr = element as? JsonArray ?: throw ConfigValueException("必须是数组")
                val elemType = type.arguments.firstOrNull()?.type
                val list = arr.mapIndexed { i, e ->
                    if (elemType == null) WebJson.toPlain(e)
                    else try { convert(e, elemType) } catch (x: ConfigValueException) { throw ConfigValueException("第 ${i + 1} 项${x.message}") }
                }
                if (k == Set::class) list.toSet() else list
            }
            k == Map::class -> {
                val obj = element as? JsonObject ?: throw ConfigValueException("必须是对象")
                val valueType = type.arguments.getOrNull(1)?.type
                obj.mapValues { (key, v) ->
                    if (valueType == null) WebJson.toPlain(v)
                    else try { convert(v, valueType) } catch (x: ConfigValueException) { throw ConfigValueException("$key: ${x.message}") }
                }
            }
            k == Any::class -> WebJson.toPlain(element)
            k == JsonElement::class -> element
            isNestedDataClass(k) -> {
                val obj = element as? JsonObject ?: throw ConfigValueException("必须是对象")
                val ctor = k.primaryConstructor!!
                val args = HashMap<KParameter, Any?>()
                for (p in ctor.parameters) {
                    val v = obj[p.name]
                    when {
                        v != null -> args[p] = try { convert(v, p.type) } catch (x: ConfigValueException) {
                            throw ConfigValueException("${p.name}: ${x.message}")
                        }
                        p.isOptional -> Unit
                        p.type.isMarkedNullable -> args[p] = null
                        else -> throw ConfigValueException("缺少 ${p.name}")
                    }
                }
                try {
                    ctor.isAccessible = true
                    ctor.callBy(args)
                } catch (e: InvocationTargetException) {
                    throw ConfigValueException(e.targetException?.message ?: "校验失败")
                }
            }
            else -> {
                val ser = k.serializerOrNull() as KSerializer<Any>? ?: throw ConfigValueException("不支持的类型 ${k.simpleName}")
                try {
                    WebJson.json.decodeFromJsonElement(ser, element)
                } catch (t: Throwable) {
                    throw ConfigValueException("格式不对: ${t.message}")
                }
            }
        }
    }

}
