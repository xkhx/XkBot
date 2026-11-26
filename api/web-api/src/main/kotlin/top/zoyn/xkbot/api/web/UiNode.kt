package top.zoyn.xkbot.api.web

/*
 * Schema v1 节点模型（API-CONTRACT §7.3，已冻结）。
 *
 * 这里只描述结构，不做 JSON 序列化：宿主（core:web-console）把节点按 `type` + 字段名编码成 JSON，
 * 可选字段为 null / 空列表时不输出。插件一般用 [UiBuilder] DSL 构建，不直接 new 这些类。
 */

/** 色调：`default` / `ok` / `info` / `warn` / `danger` / `accent`。 */
public enum class Tone(public val wire: String) {
    DEFAULT("default"), OK("ok"), INFO("info"), WARN("warn"), DANGER("danger"), ACCENT("accent"),
}

/** 按钮色调：`default` / `primary` / `danger`。 */
public enum class ActionTone(public val wire: String) {
    DEFAULT("default"), PRIMARY("primary"), DANGER("danger"),
}

/** 数值格式：`number` / `percent` / `duration`（毫秒）/ `bytes` / `datetime` / `relative` / `qq` / `group`。 */
public enum class ValueFormat(public val wire: String) {
    NUMBER("number"), PERCENT("percent"), DURATION("duration"), BYTES("bytes"),
    DATETIME("datetime"), RELATIVE("relative"), QQ("qq"), GROUP("group"),
}

/** `stack` 间距。 */
public enum class Gap(public val wire: String) { SM("sm"), MD("md"), LG("lg") }

/** 表格列对齐。 */
public enum class Align(public val wire: String) { LEFT("left"), RIGHT("right"), CENTER("center") }

/** 图表类型。 */
public enum class ChartKind(public val wire: String) { BAR("bar"), LINE("line") }

/** 表单字段类型。 */
public enum class FieldKind(public val wire: String) {
    TEXT("text"), TEXTAREA("textarea"), NUMBER("number"), SWITCH("switch"),
    SELECT("select"), MULTISELECT("multiselect"), QQ("qq"), GROUP("group"),

    /**
     * 密码 / 密钥：输入遮挡，**不会**从 `form(initial = …)` 回填（避免把密钥下发到浏览器）。
     * 非必填时留空提交 `null`，插件可按「不修改」处理。老版本控制台不认识时按普通文本框显示。
     */
    PASSWORD("password"),
}

/** Tier 1 筛选字段类型。 */
public enum class FilterKind(public val wire: String) {
    SEARCH("search"), SELECT("select"), MULTISELECT("multiselect"), DATE_RANGE("date-range"),
}

/** overlay 展示形态。 */
public enum class OverlayMode(public val wire: String) { DIALOG("dialog"), DRAWER("drawer") }

/** 小组件尺寸：`sm`（1 列）/ `md`（2 列）/ `lg`（整行）。 */
public enum class WidgetSize(public val wire: String) { SM("sm"), MD("md"), LG("lg") }

/** `grid` 列数：1–4 或比例 `"2:1"` / `"1:2"`。 */
public class GridColumns private constructor(public val count: Int?, public val ratio: String?) {
    override fun equals(other: Any?): Boolean = other is GridColumns && other.count == count && other.ratio == ratio
    override fun hashCode(): Int = (count ?: 0) * 31 + (ratio?.hashCode() ?: 0)
    override fun toString(): String = count?.toString() ?: ratio.orEmpty()

    public companion object {
        public val RATIO_2_1: GridColumns = GridColumns(null, "2:1")
        public val RATIO_1_2: GridColumns = GridColumns(null, "1:2")

        public fun of(count: Int): GridColumns {
            require(count in 1..4) { "grid columns 只能是 1–4，收到 $count" }
            return GridColumns(count, null)
        }

        public fun of(ratio: String): GridColumns = when (ratio.trim()) {
            "2:1" -> RATIO_2_1
            "1:2" -> RATIO_1_2
            else -> ratio.trim().toIntOrNull()?.let(::of)
                ?: throw IllegalArgumentException("grid columns 只能是 1–4、\"2:1\" 或 \"1:2\"，收到 \"$ratio\"")
        }
    }
}

/**
 * 动作引用（API-CONTRACT §7.3 `ActionRef`）。`confirm` / `typeToConfirm` / `body` 中的字符串支持
 * `{row.字段}`、`{form.字段}`、`{query.字段}` 模板，由宿主替换。
 */
public sealed interface UiActionRef {
    public val label: String
    public val tone: ActionTone?
    public val icon: String?
    public val visibleFor: WebRole?
}

/** 调用插件后端 action 的引用。 */
public data class ActionRef(
    public val action: String,
    override val label: String,
    override val tone: ActionTone? = null,
    override val icon: String? = null,
    public val confirm: String? = null,
    public val typeToConfirm: String? = null,
    public val body: Map<String, Any?>? = null,
    public val refresh: List<String> = emptyList(),
    override val visibleFor: WebRole? = null,
) : UiActionRef

/** 打开页面内 Dialog / Drawer 的 UI 操作，不会请求插件 action endpoint。 */
public data class OverlayRef(
    public val target: String,
    override val label: String,
    public val params: Map<String, Any?> = emptyMap(),
    override val tone: ActionTone? = null,
    override val icon: String? = null,
    override val visibleFor: WebRole? = null,
) : UiActionRef

/** 页面数据源声明（`sources[]`）。[topics] 可写短名（`updated` → `plugin.{id}.updated`）或完整主题。 */
public data class SchemaSource(
    public val name: String,
    public val query: Map<String, String> = emptyMap(),
    public val refreshSec: Int = 0,
    public val topics: List<String> = emptyList(),
)

/**
 * 表格列。
 *
 * @property muted 次要信息列（时间、模型名等）用弱化色渲染
 * @property ellipsis 超长内容截断，悬浮显示完整值
 * @property badge 以彩色徽标渲染该列的值
 * @property tones 徽标着色映射：单元格值 → 色调；未命中的值回退 [Tone.DEFAULT]
 */
public data class TableColumn(
    public val key: String,
    public val label: String,
    public val format: ValueFormat? = null,
    public val align: Align? = null,
    public val muted: Boolean = false,
    public val ellipsis: Boolean = false,
    public val badge: Boolean = false,
    public val tones: Map<String, Tone> = emptyMap(),
) {
    /** 兼容旧插件直接构造四参 `TableColumn` 的二进制签名。 */
    public constructor(
        key: String,
        label: String,
        format: ValueFormat?,
        align: Align?,
    ) : this(key, label, format, align, muted = false, ellipsis = false, badge = false, tones = emptyMap())
}

/** `kv` 条目。 */
public data class KvItem(public val label: String, public val bind: String, public val format: ValueFormat? = null)

/** `tabs` 的一页。 */
public data class TabItem(public val label: String, public val children: List<UiNode>)

/** 表单选项。 */
public data class FieldOption(public val value: String, public val label: String = value)

/** 动态 select 选项：query 的模板可引用 `{form.field}` 与 `{query.field}`。 */
public data class FormOptionsSource(
    public val source: String,
    public val query: Map<String, String> = emptyMap(),
    public val valueBind: String = "value",
    public val labelBind: String = "label",
)

/** 表单字段。[default] 支持基本类型、String、List、Map。 */
public data class FormField(
    public val key: String,
    public val label: String,
    public val kind: FieldKind = FieldKind.TEXT,
    public val required: Boolean = false,
    public val placeholder: String? = null,
    public val help: String? = null,
    public val options: List<FieldOption> = emptyList(),
    public val default: Any? = null,
    public val min: Double? = null,
    public val max: Double? = null,
    public val minLength: Int? = null,
    public val maxLength: Int? = null,
    public val optionsSource: FormOptionsSource? = null,
)

/** 服务端表格分页 / 排序的 URL 参数与总数 bind。 */
public data class ServerTable(
    public val totalBind: String,
    public val pageParam: String = "page",
    public val pageSizeParam: String = "pageSize",
    public val defaultPageSize: Int = 20,
    public val pageSizeOptions: List<Int> = listOf(10, 20, 50),
    public val sortParam: String = "sort",
    public val sortDirParam: String = "sortDir",
)

/** URL 驱动的筛选字段。 */
public data class FilterField(
    public val key: String,
    public val label: String,
    public val kind: FilterKind = FilterKind.SEARCH,
    public val placeholder: String? = null,
    public val options: List<FieldOption> = emptyList(),
    public val default: String? = null,
    public val endKey: String? = null,
    public val defaultEnd: String? = null,
)

/** 所有 Schema 节点。[id] 与 [visibleFor]（最低角色，低于则不渲染）为共有可选字段。 */
public sealed interface UiNode {
    /** JSON 中的 `type`。 */
    public val type: String
    public val id: String?
    public val visibleFor: WebRole?

    // ---------- 布局 ----------

    public data class Stack(
        val children: List<UiNode>, val gap: Gap? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "stack" }

    public data class Grid(
        val columns: GridColumns, val children: List<UiNode>,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "grid" }

    public data class Card(
        val children: List<UiNode>, val title: String? = null, val subtitle: String? = null,
        val actions: List<UiActionRef> = emptyList(),
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "card" }

    public data class Tabs(
        val tabs: List<TabItem>,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "tabs" }

    public data class Section(
        val title: String, val children: List<UiNode>, val description: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "section" }

    // ---------- 展示 ----------

    public data class Stat(
        val label: String, val bind: String, val unit: String? = null, val format: ValueFormat? = null,
        val hint: String? = null, val hintBind: String? = null, val tone: Tone? = null, val icon: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "stat" }

    public data class Kv(
        val items: List<KvItem>,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "kv" }

    /**
     * 表格。[searchable] 为 true 时在全部列中搜索；[searchKeys] 非空时只搜索这些列
     * （JSON 中 `searchable` 输出为字符串数组）。
     */
    public data class Table(
        val bind: String, val columns: List<TableColumn>, val rowKey: String? = null,
        val searchable: Boolean = false, val searchKeys: List<String> = emptyList(),
        val pageSize: Int? = null, val rowActions: List<UiActionRef> = emptyList(), val empty: String? = null,
        val server: ServerTable? = null, val selectable: Boolean = false,
        val selectionKey: String? = null, val bulkActions: List<ActionRef> = emptyList(),
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "table" }

    /** URL 同步筛选工具条。 */
    public data class Filters(
        val fields: List<FilterField>,
        val clearLabel: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "filters" }

    /** 参数化弹窗 / 侧边抽屉模板；由 OverlayRef 引用并打开。 */
    public data class Overlay(
        val mode: OverlayMode,
        val title: String,
        val children: List<UiNode>,
        val sources: List<SchemaSource> = emptyList(),
        val subtitle: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = mode.wire }

    public data class Chart(
        val kind: ChartKind, val bind: String, val x: String, val y: String, val height: Int? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "chart" }

    public data class Badge(
        val text: String? = null, val bind: String? = null, val tone: Tone? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "badge" }

    /** 受限 Markdown：段落、粗斜体、行内代码、链接、无序 / 有序列表；不渲染 HTML。 */
    public data class Markdown(
        val text: String,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "markdown" }

    public data class Alert(
        val tone: Tone, val text: String, val title: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "alert" }

    /** 日志视图；[logger] 省略时前端默认 `Plugin.{id}`。 */
    public data class LogView(
        val logger: String? = null, val levels: List<String> = emptyList(), val limit: Int? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "log-view" }

    public data class Empty(
        val title: String, val description: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "empty" }

    public data class Text(
        val text: String? = null, val bind: String? = null, val tone: Tone? = null, val mono: Boolean = false,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "text" }

    // ---------- 交互 ----------

    /** 表单；提交时 body 为表单值对象（与 `submit.body` 合并，表单值优先）。 */
    /**
     * 表单。[initial] 为 bind 路径（`"provider"` 或 `"provider.data"`）：数据到达后用它的同名字段覆盖
     * 各字段 [FormField.default]，用于「编辑」场景回填原值；`password` 字段不回填。
     */
    public data class Form(
        val fields: List<FormField>, val submit: ActionRef,
        override val id: String? = null, override val visibleFor: WebRole? = null,
        val initial: String? = null,
    ) : UiNode {
        override val type: String get() = "form"

        /**
         * 兼容旧插件直接构造 `Form` 的二进制签名：四参构造本身，以及省略 id / visibleFor 时调用的
         * 合成构造 `Form(List, ActionRef, String, WebRole, int, DefaultConstructorMarker)`。
         * HIDDEN 让它不参与源码重载解析，新代码只会走主构造。
         */
        @Deprecated("旧版 Form 构造，仅为二进制兼容保留", level = DeprecationLevel.HIDDEN)
        public constructor(fields: List<FormField>, submit: ActionRef, id: String? = null, visibleFor: WebRole? = null) :
            this(fields, submit, id, visibleFor, initial = null)
    }

    public data class Actions(
        val items: List<UiActionRef>,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "actions" }

    /** 站内链接：`/p/...` 或内建路由。 */
    public data class Link(
        val label: String, val to: String, val icon: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "link" }

    /** 嵌入插件配置表单（Tier 0）；[file] 省略时为第一个配置文件。 */
    public data class ConfigForm(
        val file: String? = null,
        override val id: String? = null, override val visibleFor: WebRole? = null,
    ) : UiNode { override val type: String get() = "config-form" }

    public companion object {
        /** v2 渲染器白名单内的全部 `type`（保留全部 v1 节点）。 */
        public val TYPES: List<String> = listOf(
            "stack", "grid", "card", "tabs", "section", "dialog", "drawer",
            "stat", "kv", "table", "filters", "chart", "badge", "markdown", "alert", "log-view", "empty", "text",
            "form", "actions", "link", "config-form",
        )
    }
}

/** 当前 schema 大版本。 */
public const val SCHEMA_VERSION: Int = 2

/**
 * 从节点树收集 `bind` 引用到的数据源名（`"summary.today"` → `summary`），按首次出现顺序。
 * 页面未显式声明的数据源由宿主按此自动补全到 `sources`。
 */
public fun UiNode.boundSources(includeOverlayChildren: Boolean = false): List<String> {
    val out = LinkedHashSet<String>()
    fun add(bind: String?) {
        val name = bind?.substringBefore('.')?.trim()
        if (!name.isNullOrEmpty()) out += name
    }
    fun walk(n: UiNode) {
        when (n) {
            is UiNode.Stack -> n.children.forEach(::walk)
            is UiNode.Grid -> n.children.forEach(::walk)
            is UiNode.Card -> n.children.forEach(::walk)
            is UiNode.Tabs -> n.tabs.forEach { t -> t.children.forEach(::walk) }
            is UiNode.Section -> n.children.forEach(::walk)
            is UiNode.Overlay -> if (includeOverlayChildren) n.children.forEach(::walk)
            is UiNode.Stat -> { add(n.bind); add(n.hintBind) }
            is UiNode.Kv -> n.items.forEach { add(it.bind) }
            is UiNode.Table -> add(n.bind)
            is UiNode.Chart -> add(n.bind)
            is UiNode.Badge -> add(n.bind)
            is UiNode.Text -> add(n.bind)
            is UiNode.Form -> add(n.initial)
            else -> Unit
        }
    }
    walk(this)
    return out.toList()
}
