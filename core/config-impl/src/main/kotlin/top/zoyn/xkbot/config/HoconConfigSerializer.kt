package top.zoyn.xkbot.config

import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigValueFactory
import top.zoyn.xkbot.api.config.ConfigSerializer
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.createType
import kotlin.reflect.full.isSubtypeOf
import kotlin.reflect.full.memberProperties

/**
 * 把 Kotlin data class 实例渲染为 HOCON 文本。
 *
 * 实现路径: 先把对象转成 `Map<String, Any?>`（递归处理嵌套对象 / 列表 / 标量），
 * 再交给 typesafe-config 的 [ConfigValueFactory.fromAnyRef] / [ConfigRenderOptions]
 * 完成 HOCON 字符串化。这样可以复用现成的转义、缩进、注释处理逻辑，避免自己写
 * 字符串拼接踩 escape 坑。
 *
 * 局限: 
 * - 仅支持主构造器 + 默认值都齐备的 data class。
 * - 不支持 sealed / polymorphic（之后再说）。
 * - 不保留旧文件中的注释（参见 PLAN backlog）。
 */
public class HoconConfigSerializer : ConfigSerializer {

    override fun render(value: Any): String {
        val tree = toTree(value)
        val configValue = ConfigValueFactory.fromAnyRef(tree)
        val options = ConfigRenderOptions.defaults()
            .setOriginComments(false)
            .setComments(false)
            .setJson(false)
            .setFormatted(true)
        val body = configValue.render(options).trimEnd()
        return buildString {
            append("# 由 XkBot 自动生成的默认配置，可手动调整。\n")
            append("# 框架会监听该文件，保存后立即热重载。\n")
            append(body)
            if (!body.endsWith("\n")) append('\n')
        }
    }

    /** 把 Kotlin 对象递归转成 typesafe-config 能消化的标量 / `Map` / `List`。 */
    private fun toTree(value: Any?): Any? = when (value) {
        null -> null
        is String, is Boolean, is Number -> value
        is Enum<*> -> value.name
        is Iterable<*> -> value.map { toTree(it) }
        is Map<*, *> -> value.entries.associate { (k, v) ->
            (k?.toString() ?: error("HOCON map key 不可为 null")) to toTree(v)
        }
        else -> objectToMap(value)
    }

    /** 反射拆解一个对象为 `Map<String, Any?>`。 */
    private fun objectToMap(obj: Any): Map<String, Any?> {
        val klass = obj::class
        // 标量兜底: 万一上面 when 漏掉的类型（如 java.time.Duration），按 toString 兜底。
        if (klass.isSimpleScalar()) return mapOf("value" to obj.toString())
        val out = LinkedHashMap<String, Any?>()
        for (prop in klass.memberProperties) {
            @Suppress("UNCHECKED_CAST")
            val typed = prop as KProperty1<Any, Any?>
            val raw = try {
                typed.get(obj)
            } catch (t: Throwable) {
                // 私有字段或访问异常: 跳过而不是炸掉序列化
                continue
            }
            out[prop.name] = toTree(raw)
        }
        return out
    }

    private fun KClass<*>.isSimpleScalar(): Boolean {
        val type = this.createType()
        return type.isSubtypeOf(String::class.createType()) ||
            type.isSubtypeOf(Number::class.createType()) ||
            type.isSubtypeOf(Boolean::class.createType())
    }
}
