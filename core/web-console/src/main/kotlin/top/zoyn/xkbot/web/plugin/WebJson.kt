@file:OptIn(kotlinx.serialization.InternalSerializationApi::class)

package top.zoyn.xkbot.web.plugin

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.serializer
import kotlinx.serialization.serializerOrNull
import top.zoyn.xkbot.api.web.WebBadRequestException
import kotlin.reflect.KClass
import kotlin.reflect.KType

/** 处理器返回值无法序列化（API-CONTRACT §7.2：返回 500，日志报出插件 id 与类型名）。 */
public class WebUnserializableException(public val typeName: String) :
    RuntimeException("返回值类型 $typeName 无法序列化：请返回 Map / List / 基本类型 / JsonElement，或给它加 @Serializable")

/**
 * 插件处理器返回值 ↔ JSON（API-CONTRACT §7.2）。
 *
 * 编码：`null`、基本类型、`String`、`Map<String, *>`、`List<*>`（及其他集合 / 数组）、`JsonElement` 直接转换；
 * 枚举输出常量名；其他对象若带 `@Serializable` 用其序列化器；都不是抛 [WebUnserializableException]。
 */
public object WebJson {
    internal val json: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = true }

    public fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Char -> JsonPrimitive(value.toString())
        is Enum<*> -> JsonPrimitive(value.name)
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
        is Iterable<*> -> JsonArray(value.map(::toJson))
        is Array<*> -> JsonArray(value.map(::toJson))
        is IntArray -> JsonArray(value.map(::JsonPrimitive))
        is LongArray -> JsonArray(value.map(::JsonPrimitive))
        is DoubleArray -> JsonArray(value.map(::JsonPrimitive))
        is FloatArray -> JsonArray(value.map(::JsonPrimitive))
        is ShortArray -> JsonArray(value.map(::JsonPrimitive))
        is ByteArray -> JsonArray(value.map(::JsonPrimitive))
        is BooleanArray -> JsonArray(value.map(::JsonPrimitive))
        is Unit -> JsonNull
        else -> encodeSerializable(value) ?: throw WebUnserializableException(value.javaClass.name)
    }

    /** 用类自身的 `@Serializable` 序列化器编码；类没有序列化器返回 null。 */
    @Suppress("UNCHECKED_CAST")
    internal fun encodeSerializable(value: Any): JsonElement? {
        val ser = value::class.serializerOrNull() as KSerializer<Any>? ?: return null
        return json.encodeToJsonElement(ser, value)
    }

    /** JSON → 普通 Kotlin 值（`Map<String, Any?>` / `List<Any?>` / String / Long / Double / Boolean / null）。 */
    public fun toPlain(element: JsonElement): Any? = when (element) {
        JsonNull -> null
        is JsonObject -> element.mapValues { toPlain(it.value) }
        is JsonArray -> element.map(::toPlain)
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.booleanOrNull
            element.longOrNull != null -> element.longOrNull
            else -> element.doubleOrNull ?: element.content
        }
    }

    private fun parse(text: String): JsonElement = try {
        json.parseToJsonElement(text)
    } catch (t: Throwable) {
        throw WebBadRequestException("请求体不是合法的 JSON: ${t.message}", t)
    }

    private val PLAIN_CLASSES: Set<KClass<*>> = setOf(Any::class, Map::class, List::class, Collection::class, Iterable::class)

    /** 按 [type] 解码请求体；失败抛 [WebBadRequestException]。 */
    @Suppress("UNCHECKED_CAST")
    public fun <T> decode(text: String, type: KType): T {
        if (text.isBlank()) {
            if (type.isMarkedNullable) return null as T
            if (type.classifier == String::class) return "" as T
        }
        val classifier = type.classifier
        if (classifier == String::class) return text as T
        val element = parse(text.ifBlank { "null" })
        // List<@Serializable> 等有序列化器的类型优先；Map<String, Any?> / List<Any?> 这类没有序列化器的退回普通值
        val ser = try {
            serializer(type)
        } catch (t: Throwable) {
            if (classifier in PLAIN_CLASSES) return toPlain(element) as T
            throw WebBadRequestException("类型 $type 不支持解码：请改用 Map / List / JsonElement 或给它加 @Serializable", t)
        }
        return try {
            json.decodeFromJsonElement(ser, element) as T
        } catch (t: Throwable) {
            throw WebBadRequestException("请求体格式不对: ${t.message}", t)
        }
    }

    /** 按 [klass] 解码请求体；失败抛 [WebBadRequestException]。 */
    @Suppress("UNCHECKED_CAST")
    public fun <T : Any> decode(text: String, klass: KClass<T>): T {
        if (klass == String::class) return text as T
        val element = parse(text.ifBlank { "null" })
        if (klass == JsonElement::class) return element as T
        if (klass in PLAIN_CLASSES) {
            return toPlain(element) as T? ?: throw WebBadRequestException("缺少请求体")
        }
        val ser = klass.serializerOrNull()
            ?: throw WebBadRequestException("类型 ${klass.qualifiedName} 不支持解码：请给它加 @Serializable")
        return try {
            json.decodeFromJsonElement(ser, element)
        } catch (t: Throwable) {
            throw WebBadRequestException("请求体格式不对: ${t.message}", t)
        }
    }
}
