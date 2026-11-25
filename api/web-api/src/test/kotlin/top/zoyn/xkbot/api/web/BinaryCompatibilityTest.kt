package top.zoyn.xkbot.api.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 二进制兼容性护栏。
 *
 * 老插件（按旧版 web-api 编译）在运行时会调用编译器合成的 `$default` 桥接方法，
 * 它的 JVM 签名一旦变化，插件就会 `NoSuchMethodError` 崩在 onEnable 里。
 *
 * 这些测试把当前公开的旧签名固定下来：任何人不小心给这些方法加参数、
 * 改参数类型或删掉隐藏重载，都会在这里立刻失败。
 */
class BinaryCompatibilityTest {

    /** 旧插件期望的 table$default 精确签名（来自真实线上报错）。 */
    private val legacyTableDefaultSignature =
        "top.zoyn.xkbot.api.web.UiNode table\$default(" +
            "top.zoyn.xkbot.api.web.UiBuilder, java.lang.String, java.lang.String, boolean, " +
            "java.util.List, java.lang.Integer, java.lang.String, java.lang.String, " +
            "top.zoyn.xkbot.api.web.WebRole, kotlin.jvm.functions.Function1, int, java.lang.Object)"

    @Test
    fun `table 保留旧参数表的 default 桥接方法`() {
        val defaults = UiBuilder::class.java.methods.filter { it.name == "table\$default" }

        assertTrue(defaults.size >= 2, "应同时存在新旧两个 table\$default，实际：${defaults.map { it.toGenericString() }}")
        // 旧桥接：无 ServerTable，参数 9 个 + 掩码 int + Object
        val legacy = defaults.firstOrNull { m ->
            val p = m.parameterTypes
            p.size == 12 && p.none { it == ServerTable::class.java } && p[8] == WebRole::class.java
        }
        assertNotNull(legacy, "缺少旧参数表的 table\$default（老插件会 NoSuchMethodError）")
        assertEquals(
            listOf(
                UiBuilder::class.java, String::class.java, String::class.java, Boolean::class.javaPrimitiveType,
                List::class.java, Integer::class.java, String::class.java, String::class.java,
                WebRole::class.java, Function1::class.java, Int::class.javaPrimitiveType, Any::class.java,
            ),
            legacy!!.parameterTypes.toList(),
            "旧 table\$default 签名已变化，老插件将无法链接",
        )
    }

    @Test
    fun `table 旧重载的参数类型与数量未被改动`() {
        // 旧签名：bind, rowKey, searchable, search, pageSize, empty, id, visibleFor, block
        val legacy = UiBuilder::class.java.methods
            .filter { it.name == "table" }
            .firstOrNull { m ->
                val p = m.parameterTypes
                p.size == 9 && p[0] == String::class.java && p[8] == Function1::class.java
            }
        assertNotNull(legacy, "旧版 9 参 table 重载已丢失，老插件无法链接")
        assertEquals(
            listOf(
                String::class.java, String::class.java, Boolean::class.javaPrimitiveType,
                List::class.java, Integer::class.java, String::class.java, String::class.java,
                WebRole::class.java, Function1::class.java,
            ),
            legacy!!.parameterTypes.toList(),
        )
    }

    @Test
    fun `TableBuilder column 的 default 桥接方法保持不变`() {
        val default = TableBuilder::class.java.methods.firstOrNull { it.name == "column\$default" }
        assertNotNull(default, "column\$default 缺失，老插件会 NoSuchMethodError")
        assertEquals(
            listOf(
                TableBuilder::class.java, String::class.java, String::class.java,
                ValueFormat::class.java, Align::class.java, Int::class.javaPrimitiveType, Any::class.java,
            ),
            default!!.parameterTypes.toList(),
        )
    }

    @Test
    fun `TableColumn 保留旧四参构造`() {
        val ctor = TableColumn::class.java.declaredConstructors.firstOrNull {
            it.parameterTypes.size == 4
        }
        assertNotNull(ctor, "旧四参 TableColumn 构造已丢失，直接构造列的插件会崩")
        assertEquals(
            listOf(String::class.java, String::class.java, ValueFormat::class.java, Align::class.java),
            ctor!!.parameterTypes.toList(),
        )
        val created = ctor.newInstance("k", "标签", null, null) as TableColumn
        assertEquals("k", created.key)
    }

    @Test
    fun `常用节点的 default 桥接方法齐全`() {
        // 这些是插件最常调用的 builder 方法；签名变化同样会让老插件崩在 onEnable
        val required = listOf(
            "badge\$default", "stat\$default", "card\$default", "grid\$default",
            "text\$default", "alert\$default", "kv\$default", "form\$default", "empty\$default",
        )
        val present = UiBuilder::class.java.methods.map { it.name }.toSet()
        val missing = required.filterNot { it in present }
        assertTrue(missing.isEmpty(), "缺失 default 桥接方法：$missing")
    }
}
