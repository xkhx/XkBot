package top.zoyn.xkbot.api.web

/*
 * Schema v1 构建 DSL。插件通常这样写（在 XkBotPlugin.onEnable 里）：
 *
 *   webUi {
 *       dataSource("summary") { SummaryDto(...) }
 *       action("resetUser") { call -> ...; ActionResult.ok("已清零") }
 *       page("dashboard", title = "签到看板", icon = "chart") {
 *           grid(columns = 4) { stat("今日签到", bind = "summary.today", unit = "人") }
 *           card("排行") {
 *               table(bind = "ranking.items", search = listOf("name", "qq"), pageSize = 8) {
 *                   column("name", "昵称"); column("qq", "QQ", format = ValueFormat.QQ)
 *                   rowAction("resetUser", "清零", tone = ActionTone.DANGER, typeToConfirm = "{row.qq}")
 *               }
 *           }
 *       }
 *   }
 */

@DslMarker
public annotation class WebUiDsl

/** 容器节点的子节点构建器。多个顶层节点自动包进一个 `stack`。 */
@WebUiDsl
public open class UiBuilder {
    private val nodes = mutableListOf<UiNode>()

    /** 当前已添加的节点（只读快照）。 */
    public val children: List<UiNode> get() = nodes.toList()

    /** 添加任意节点。 */
    public fun add(node: UiNode): UiNode {
        nodes += node
        return node
    }

    /** 构建结果：只有一个节点时直接返回它，否则包成 `stack`。 */
    public fun build(): UiNode = nodes.singleOrNull() ?: UiNode.Stack(nodes.toList())

    private fun childrenOf(block: UiBuilder.() -> Unit): List<UiNode> = UiBuilder().apply(block).children

    // ---------- 布局 ----------

    public fun stack(gap: Gap? = null, id: String? = null, visibleFor: WebRole? = null, block: UiBuilder.() -> Unit): UiNode =
        add(UiNode.Stack(childrenOf(block), gap, id, visibleFor))

    /** 等宽网格，[columns] 为 1–4；窄屏自动单列。 */
    public fun grid(columns: Int, id: String? = null, visibleFor: WebRole? = null, block: UiBuilder.() -> Unit): UiNode =
        add(UiNode.Grid(GridColumns.of(columns), childrenOf(block), id, visibleFor))

    /** 比例网格：`"2:1"` / `"1:2"`（也接受 `"1"`–`"4"`）。 */
    public fun grid(columns: String, id: String? = null, visibleFor: WebRole? = null, block: UiBuilder.() -> Unit): UiNode =
        add(UiNode.Grid(GridColumns.of(columns), childrenOf(block), id, visibleFor))

    public fun card(
        title: String? = null,
        subtitle: String? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
        block: CardBuilder.() -> Unit,
    ): UiNode {
        val b = CardBuilder().apply(block)
        return add(UiNode.Card(b.children, title, subtitle, b.headerActions, id, visibleFor))
    }

    public fun tabs(id: String? = null, visibleFor: WebRole? = null, block: TabsBuilder.() -> Unit): UiNode =
        add(UiNode.Tabs(TabsBuilder().apply(block).tabs, id, visibleFor))

    public fun section(
        title: String,
        description: String? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
        block: UiBuilder.() -> Unit,
    ): UiNode = add(UiNode.Section(title, childrenOf(block), description, id, visibleFor))

    /** URL query 同步的筛选条。 */
    public fun filters(
        id: String? = null,
        clearLabel: String? = null,
        visibleFor: WebRole? = null,
        block: FilterBuilder.() -> Unit,
    ): UiNode = add(UiNode.Filters(FilterBuilder().apply(block).fields, clearLabel, id, visibleFor))

    /** 参数化侧边抽屉模板；由表格行或 openOverlay 操作引用。 */
    public fun drawer(
        id: String,
        title: String,
        subtitle: String? = null,
        visibleFor: WebRole? = null,
        block: OverlayBuilder.() -> Unit,
    ): UiNode = add(OverlayBuilder(OverlayMode.DRAWER, id, title, subtitle, visibleFor).apply(block).buildOverlay())

    /** 参数化模态弹窗模板；由按钮或 openOverlay 操作引用。 */
    public fun dialog(
        id: String,
        title: String,
        subtitle: String? = null,
        visibleFor: WebRole? = null,
        block: OverlayBuilder.() -> Unit,
    ): UiNode = add(OverlayBuilder(OverlayMode.DIALOG, id, title, subtitle, visibleFor).apply(block).buildOverlay())

    // ---------- 展示 ----------

    /** 指标卡。[hint] 为静态说明，[hintBind] 从数据源取说明文字。 */
    public fun stat(
        label: String,
        bind: String,
        unit: String? = null,
        format: ValueFormat? = null,
        hint: String? = null,
        hintBind: String? = null,
        tone: Tone? = null,
        icon: String? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
    ): UiNode = add(UiNode.Stat(label, bind, unit, format, hint, hintBind, tone, icon, id, visibleFor))

    public fun kv(id: String? = null, visibleFor: WebRole? = null, block: KvBuilder.() -> Unit): UiNode =
        add(UiNode.Kv(KvBuilder().apply(block).items, id, visibleFor))

    /**
     * 表格。[bind] 指向数组。[searchable] 为 true 时在全部列中搜索；[search] 非空时只搜索这些列。
     */
    public fun table(
        bind: String,
        rowKey: String? = null,
        searchable: Boolean = false,
        search: List<String> = emptyList(),
        pageSize: Int? = null,
        empty: String? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
        server: ServerTable? = null,
        selectable: Boolean = false,
        selectionKey: String? = rowKey,
        block: TableBuilder.() -> Unit,
    ): UiNode {
        val b = TableBuilder().apply(block)
        require(b.columns.isNotEmpty()) { "table($bind) 至少需要一列" }
        if (server != null) {
            require(server.totalBind.contains('.')) { "table($bind) 的 server.totalBind 必须是 source.path" }
            require(server.defaultPageSize > 0) { "server.defaultPageSize 必须大于 0" }
            require(server.pageSizeOptions.isNotEmpty() && server.pageSizeOptions.all { it > 0 }) { "server.pageSizeOptions 必须全为正数" }
        }
        if (selectable) require(!selectionKey.isNullOrBlank()) { "table($bind) selectable=true 时需要 rowKey 或 selectionKey" }
        return add(
            UiNode.Table(
                bind, b.columns, rowKey, searchable || search.isNotEmpty(), search, pageSize, b.rowActions, empty,
                server, selectable, selectionKey, b.bulkActions, id, visibleFor,
            ),
        )
    }

    /**
     * 旧版 `table` 参数表（无 server / selectable / selectionKey）。
     *
     * 仅用于让按旧版 web-api 编译的插件继续链接：`DeprecationLevel.HIDDEN` 保证它不出现在
     * Kotlin 源码的候选集里（不会与新签名产生重载歧义），但仍保留在字节码中，连同编译器合成的
     * `table$default` 一起满足旧插件的调用。新代码请使用上面的完整签名。
     */
    @Deprecated("旧版 table 签名，仅为二进制兼容保留", level = DeprecationLevel.HIDDEN)
    public fun table(
        bind: String,
        rowKey: String? = null,
        searchable: Boolean = false,
        search: List<String> = emptyList(),
        pageSize: Int? = null,
        empty: String? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
        block: TableBuilder.() -> Unit,
    ): UiNode = table(
        bind = bind, rowKey = rowKey, searchable = searchable, search = search, pageSize = pageSize,
        empty = empty, id = id, visibleFor = visibleFor, server = null, selectable = false,
        selectionKey = rowKey, block = block,
    )

    /** 图表。[bind] 指向数组，[x] / [y] 为元素字段名。 */
    public fun chart(
        kind: ChartKind,
        bind: String,
        x: String,
        y: String,
        height: Int? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
    ): UiNode = add(UiNode.Chart(kind, bind, x, y, height, id, visibleFor))

    public fun barChart(bind: String, x: String = "label", y: String = "value", height: Int? = null, id: String? = null): UiNode =
        chart(ChartKind.BAR, bind, x, y, height, id)

    public fun lineChart(bind: String, x: String = "label", y: String = "value", height: Int? = null, id: String? = null): UiNode =
        chart(ChartKind.LINE, bind, x, y, height, id)

    /** 徽标：[text] 静态文字，或 [bind] 从数据源取。 */
    public fun badge(text: String? = null, bind: String? = null, tone: Tone? = null, id: String? = null, visibleFor: WebRole? = null): UiNode {
        require(text != null || bind != null) { "badge 需要 text 或 bind" }
        return add(UiNode.Badge(text, bind, tone, id, visibleFor))
    }

    public fun markdown(text: String, id: String? = null, visibleFor: WebRole? = null): UiNode =
        add(UiNode.Markdown(text, id, visibleFor))

    public fun alert(text: String, tone: Tone = Tone.INFO, title: String? = null, id: String? = null, visibleFor: WebRole? = null): UiNode =
        add(UiNode.Alert(tone, text, title, id, visibleFor))

    /** 日志视图；[logger] 省略时为本插件的 `Plugin.{id}`。[levels] 如 `listOf("WARN", "ERROR")`。 */
    public fun logView(
        logger: String? = null,
        levels: List<String> = emptyList(),
        limit: Int? = null,
        id: String? = null,
        visibleFor: WebRole? = null,
    ): UiNode = add(UiNode.LogView(logger, levels, limit, id, visibleFor))

    public fun empty(title: String, description: String? = null, id: String? = null, visibleFor: WebRole? = null): UiNode =
        add(UiNode.Empty(title, description, id, visibleFor))

    /** 文本：[text] 静态文字，或 [bind] 从数据源取。 */
    public fun text(
        text: String? = null,
        bind: String? = null,
        tone: Tone? = null,
        mono: Boolean = false,
        id: String? = null,
        visibleFor: WebRole? = null,
    ): UiNode {
        require(text != null || bind != null) { "text 需要 text 或 bind" }
        return add(UiNode.Text(text, bind, tone, mono, id, visibleFor))
    }

    // ---------- 交互 ----------

    /** 表单。提交时调用动作 [action]，body 为表单值对象（与 [body] 合并，表单值优先）。 */
    /**
     * 表单。[initial] 为 bind 路径：数据到达后用其同名字段回填表单（编辑场景），`password` 字段除外。
     * 典型写法：行内 `openOverlay("edit", params = mapOf("id" to "{row.id}"))` 打开弹窗，
     * 弹窗声明 `source("provider", mapOf("id" to "{param.id}"))`，表单写 `initial = "provider"`、
     * `body = mapOf("id" to "{param.id}")`。
     */
    public fun form(
        action: String,
        submitLabel: String = "提交",
        tone: ActionTone? = ActionTone.PRIMARY,
        confirm: String? = null,
        body: Map<String, Any?>? = null,
        refresh: List<String> = emptyList(),
        id: String? = null,
        visibleFor: WebRole? = null,
        initial: String? = null,
        block: FormBuilder.() -> Unit,
    ): UiNode {
        val fields = FormBuilder().apply(block).fields
        require(fields.isNotEmpty()) { "form($action) 至少需要一个字段" }
        require(initial == null || initial.isNotBlank()) { "form($action) 的 initial 不能为空串" }
        val submit = ActionRef(action, submitLabel, tone = tone, confirm = confirm, body = body, refresh = refresh)
        return add(UiNode.Form(fields, submit, id, visibleFor, initial))
    }

    /**
     * 旧版 `form` 参数表（无 initial）。仅为让按旧版 web-api 编译的插件继续链接，见 [table] 的同类说明。
     */
    @Deprecated("旧版 form 签名，仅为二进制兼容保留", level = DeprecationLevel.HIDDEN)
    public fun form(
        action: String,
        submitLabel: String = "提交",
        tone: ActionTone? = ActionTone.PRIMARY,
        confirm: String? = null,
        body: Map<String, Any?>? = null,
        refresh: List<String> = emptyList(),
        id: String? = null,
        visibleFor: WebRole? = null,
        block: FormBuilder.() -> Unit,
    ): UiNode = form(
        action = action, submitLabel = submitLabel, tone = tone, confirm = confirm, body = body,
        refresh = refresh, id = id, visibleFor = visibleFor, initial = null, block = block,
    )

    /** 一组按钮。 */
    public fun actions(id: String? = null, visibleFor: WebRole? = null, block: ActionsBuilder.() -> Unit): UiNode =
        add(UiNode.Actions(ActionsBuilder().apply(block).items, id, visibleFor))

    /** 站内链接：`/p/{插件}/{页面}` 或内建路由（`/logs` 等）。 */
    public fun link(label: String, to: String, icon: String? = null, id: String? = null, visibleFor: WebRole? = null): UiNode =
        add(UiNode.Link(label, to, icon, id, visibleFor))

    /** 嵌入本插件的配置表单；[file] 省略时为第一个配置文件。 */
    public fun configForm(file: String? = null, id: String? = null, visibleFor: WebRole? = null): UiNode =
        add(UiNode.ConfigForm(file, id, visibleFor))
}

/** `card` 内部：子节点 + 标题栏按钮。 */
@WebUiDsl
public class CardBuilder : UiBuilder() {
    internal val headerActions = mutableListOf<UiActionRef>()

    /** 标题栏右侧的按钮。 */
    public fun headerAction(
        action: String,
        label: String,
        tone: ActionTone? = null,
        icon: String? = null,
        confirm: String? = null,
        typeToConfirm: String? = null,
        body: Map<String, Any?>? = null,
        refresh: List<String> = emptyList(),
        visibleFor: WebRole? = null,
    ) {
        headerActions += ActionRef(action, label, tone, icon, confirm, typeToConfirm, body, refresh, visibleFor)
    }

    /** 标题栏按钮：打开参数化 Dialog / Drawer。 */
    public fun headerOpenOverlay(
        target: String,
        label: String,
        params: Map<String, Any?> = emptyMap(),
        tone: ActionTone? = null,
        icon: String? = null,
        visibleFor: WebRole? = null,
    ) {
        headerActions += OverlayRef(target, label, params, tone, icon, visibleFor)
    }
}

@WebUiDsl
public class TabsBuilder {
    internal val tabs = mutableListOf<TabItem>()

    public fun tab(label: String, block: UiBuilder.() -> Unit) {
        tabs += TabItem(label, UiBuilder().apply(block).children)
    }
}

@WebUiDsl
public class KvBuilder {
    internal val items = mutableListOf<KvItem>()

    public fun item(label: String, bind: String, format: ValueFormat? = null) {
        items += KvItem(label, bind, format)
    }
}

@WebUiDsl
public class TableBuilder {
    internal val columns = mutableListOf<TableColumn>()
    internal val rowActions = mutableListOf<UiActionRef>()
    internal val bulkActions = mutableListOf<ActionRef>()

    public fun column(key: String, label: String, format: ValueFormat? = null, align: Align? = null) {
        columns += TableColumn(key, label, format, align)
    }

    /** 次要信息列（时间、模型名等）：弱化色渲染，与主内容拉开层次。 */
    public fun mutedColumn(key: String, label: String, format: ValueFormat? = null, align: Align? = null) {
        columns += TableColumn(key, label, format, align, muted = true)
    }

    /** 超长内容列：截断显示，悬浮展示完整值。 */
    public fun ellipsisColumn(key: String, label: String, format: ValueFormat? = null, align: Align? = null) {
        columns += TableColumn(key, label, format, align, ellipsis = true)
    }

    /**
     * 徽标列：单元格值渲染为彩色徽标。
     *
     * @param tones 值 → 色调映射，例如 `mapOf("成功" to Tone.OK, "失败" to Tone.DANGER)`；未命中回退默认色调
     */
    public fun badgeColumn(
        key: String,
        label: String,
        tones: Map<String, Tone> = emptyMap(),
        align: Align? = null,
    ) {
        columns += TableColumn(key, label, format = null, align = align, badge = true, tones = tones)
    }

    /** 行内按钮；模板可用 `{row.字段}`，例如 `typeToConfirm = "{row.qq}"`、`body = mapOf("qq" to "{row.qq}")`。 */
    public fun rowAction(
        action: String,
        label: String,
        tone: ActionTone? = null,
        icon: String? = null,
        confirm: String? = null,
        typeToConfirm: String? = null,
        body: Map<String, Any?>? = null,
        refresh: List<String> = emptyList(),
        visibleFor: WebRole? = null,
    ) {
        rowActions += ActionRef(action, label, tone, icon, confirm, typeToConfirm, body, refresh, visibleFor)
    }

    /** 行内操作：打开 overlay，参数模板可引用 `{row.field}`。 */
    public fun openOverlay(
        target: String,
        label: String,
        params: Map<String, Any?> = emptyMap(),
        tone: ActionTone? = null,
        icon: String? = null,
        visibleFor: WebRole? = null,
    ) {
        rowActions += OverlayRef(target, label, params, tone, icon, visibleFor)
    }

    /** 批量 action；执行时默认把选中 rowKey 列表作为 `selection` 发送。 */
    public fun bulkAction(
        action: String,
        label: String,
        tone: ActionTone? = null,
        icon: String? = null,
        confirm: String? = null,
        typeToConfirm: String? = null,
        body: Map<String, Any?>? = null,
        refresh: List<String> = emptyList(),
        visibleFor: WebRole? = null,
    ) {
        bulkActions += ActionRef(action, label, tone, icon, confirm, typeToConfirm, body, refresh, visibleFor)
    }
}

@WebUiDsl
public class ActionsBuilder {
    internal val items = mutableListOf<UiActionRef>()

    public fun button(
        action: String,
        label: String,
        tone: ActionTone? = null,
        icon: String? = null,
        confirm: String? = null,
        typeToConfirm: String? = null,
        body: Map<String, Any?>? = null,
        refresh: List<String> = emptyList(),
        visibleFor: WebRole? = null,
    ) {
        items += ActionRef(action, label, tone, icon, confirm, typeToConfirm, body, refresh, visibleFor)
    }

    public fun openOverlay(
        target: String,
        label: String,
        params: Map<String, Any?> = emptyMap(),
        tone: ActionTone? = null,
        icon: String? = null,
        visibleFor: WebRole? = null,
    ) {
        items += OverlayRef(target, label, params, tone, icon, visibleFor)
    }
}

@WebUiDsl
public class FormBuilder {
    internal val fields = mutableListOf<FormField>()

    public fun field(
        key: String,
        label: String,
        kind: FieldKind = FieldKind.TEXT,
        required: Boolean = false,
        placeholder: String? = null,
        help: String? = null,
        options: List<FieldOption> = emptyList(),
        default: Any? = null,
        min: Double? = null,
        max: Double? = null,
        minLength: Int? = null,
        maxLength: Int? = null,
        optionsSource: FormOptionsSource? = null,
    ) {
        if (kind == FieldKind.SELECT || kind == FieldKind.MULTISELECT) {
            require(options.isNotEmpty() || optionsSource != null) { "表单字段 $key 是 ${kind.wire}，需要 options 或 optionsSource" }
        }
        require(min == null || max == null || min <= max) { "表单字段 $key 的 min 不能大于 max" }
        require(minLength == null || minLength >= 0) { "表单字段 $key 的 minLength 不能为负数" }
        require(maxLength == null || maxLength >= 0) { "表单字段 $key 的 maxLength 不能为负数" }
        require(minLength == null || maxLength == null || minLength <= maxLength) { "表单字段 $key 的 minLength 不能大于 maxLength" }
        fields += FormField(key, label, kind, required, placeholder, help, options, default, min, max, minLength, maxLength, optionsSource)
    }

    public fun text(key: String, label: String, required: Boolean = false, placeholder: String? = null, help: String? = null, default: String? = null, minLength: Int? = null, maxLength: Int? = null): Unit =
        field(key, label, FieldKind.TEXT, required, placeholder, help, default = default, minLength = minLength, maxLength = maxLength)

    public fun textarea(key: String, label: String, required: Boolean = false, placeholder: String? = null, help: String? = null, default: String? = null, minLength: Int? = null, maxLength: Int? = null): Unit =
        field(key, label, FieldKind.TEXTAREA, required, placeholder, help, default = default, minLength = minLength, maxLength = maxLength)

    public fun number(key: String, label: String, required: Boolean = false, placeholder: String? = null, help: String? = null, default: Number? = null, min: Double? = null, max: Double? = null): Unit =
        field(key, label, FieldKind.NUMBER, required, placeholder, help, default = default, min = min, max = max)

    public fun switch(key: String, label: String, help: String? = null, default: Boolean = false): Unit =
        field(key, label, FieldKind.SWITCH, help = help, default = default)

    public fun select(key: String, label: String, options: List<FieldOption>, required: Boolean = false, help: String? = null, default: String? = null): Unit =
        field(key, label, FieldKind.SELECT, required, help = help, options = options, default = default)

    /** 选项由数据源提供；query 模板可引用 `{form.field}` 实现级联选项。 */
    public fun selectFrom(
        key: String,
        label: String,
        source: String,
        query: Map<String, String> = emptyMap(),
        valueBind: String = "value",
        labelBind: String = "label",
        required: Boolean = false,
        help: String? = null,
        default: String? = null,
    ) {
        field(
            key, label, FieldKind.SELECT, required, help = help, default = default,
            optionsSource = FormOptionsSource(source, query, valueBind, labelBind),
        )
    }

    /** 选项值与显示文字相同时的简写。 */
    public fun select(key: String, label: String, vararg values: String, required: Boolean = false, help: String? = null, default: String? = null): Unit =
        select(key, label, values.map { FieldOption(it) }, required, help, default)

    public fun multiselect(key: String, label: String, options: List<FieldOption>, help: String? = null, default: List<String> = emptyList()): Unit =
        field(key, label, FieldKind.MULTISELECT, help = help, options = options, default = default)

    /** QQ 号输入（前端校验数字并显示头像）。 */
    public fun qq(key: String, label: String, required: Boolean = false, placeholder: String? = null, help: String? = null): Unit =
        field(key, label, FieldKind.QQ, required, placeholder, help)

    /** 群号选择（前端从已加入的群列表选择）。 */
    public fun group(key: String, label: String, required: Boolean = false, placeholder: String? = null, help: String? = null): Unit =
        field(key, label, FieldKind.GROUP, required, placeholder, help)

    /**
     * 密码 / API Key 输入框：输入遮挡，编辑时不回填原值。非必填时留空提交 `null`，插件可按「不修改」处理；
     * [help] 缺省时提示「留空则不修改」。
     */
    public fun password(key: String, label: String, required: Boolean = false, placeholder: String? = null, help: String? = null, maxLength: Int? = null): Unit =
        field(key, label, FieldKind.PASSWORD, required, placeholder, help ?: if (required) null else "留空则不修改", maxLength = maxLength)
}

@WebUiDsl
public class FilterBuilder {
    internal val fields = mutableListOf<FilterField>()

    private fun add(field: FilterField) {
        require(field.key.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}"))) { "筛选 key 不合法: ${field.key}" }
        if (field.kind == FilterKind.DATE_RANGE) {
            require(!field.endKey.isNullOrBlank()) { "日期范围 ${field.key} 必须设置 endKey" }
            require(field.endKey.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}"))) { "筛选 endKey 不合法: ${field.endKey}" }
        }
        if (field.kind == FilterKind.SELECT || field.kind == FilterKind.MULTISELECT) {
            require(field.options.isNotEmpty()) { "筛选 ${field.key} 是 ${field.kind.wire}，需要 options" }
        }
        fields += field
    }

    public fun search(key: String, label: String, placeholder: String? = null, default: String? = null) {
        add(FilterField(key, label, FilterKind.SEARCH, placeholder, default = default))
    }

    public fun select(key: String, label: String, options: List<FieldOption>, default: String? = null) {
        add(FilterField(key, label, FilterKind.SELECT, options = options, default = default))
    }

    public fun multiselect(key: String, label: String, options: List<FieldOption>, default: String? = null) {
        add(FilterField(key, label, FilterKind.MULTISELECT, options = options, default = default))
    }

    public fun dateRange(key: String, endKey: String, label: String, default: String? = null, defaultEnd: String? = null) {
        add(FilterField(key, label, FilterKind.DATE_RANGE, default = default, endKey = endKey, defaultEnd = defaultEnd))
    }
}

@WebUiDsl
public class OverlayBuilder(
    private val mode: OverlayMode,
    private val overlayId: String,
    private val title: String,
    private val subtitle: String?,
    private val role: WebRole?,
) : SchemaRootBuilder() {
    internal fun buildOverlay(): UiNode.Overlay {
        require(WebNames.isValidPageId(overlayId)) { "overlay id 不合法: $overlayId" }
        require(title.isNotBlank()) { "overlay($overlayId) title 不能为空" }
        return UiNode.Overlay(mode, title, children, sources.toList(), subtitle, overlayId, role)
    }
}

/** 页面 / 小组件共用：声明需要参数、轮询或订阅事件的数据源。 */
@WebUiDsl
public open class SchemaRootBuilder : UiBuilder() {
    internal val sources = mutableListOf<SchemaSource>()

    /**
     * 声明数据源。[topics] 写短名（`updated` → `plugin.{id}.updated`）或完整主题；[refreshSec] > 0 时轮询。
     * 只在 `bind` 中引用、无参数的数据源不必声明。
     */
    public fun source(name: String, query: Map<String, String> = emptyMap(), refreshSec: Int = 0, topics: List<String> = emptyList()) {
        require(refreshSec >= 0) { "refreshSec 不能为负数" }
        sources.removeAll { it.name == name }
        sources += SchemaSource(name, query, refreshSec, topics)
    }
}

@WebUiDsl
public class SchemaPageBuilder : SchemaRootBuilder()

@WebUiDsl
public class WidgetBuilder : SchemaRootBuilder()

/** Tier 2 页面配置。 */
@WebUiDsl
public class CustomPageBuilder(private val web: WebUi) {
    /** jar 内 `web/` 下的入口文件（`editor-3f9a1c.js` 或 `web/editor-3f9a1c.js`）。 */
    public var entry: String? = null
    public var isolation: Isolation = Isolation.SHADOW

    /**
     * 按构建产物清单设置 [entry]（见 [WebUi.asset]）。找不到时抛 [IllegalStateException]，
     * 提示先构建前端；控制台未启用时什么都不做（注册本身也是 no-op）。
     */
    public fun entryAsset(name: String) {
        if (!web.available) return
        entry = web.asset(name)
            ?: throw IllegalStateException("找不到前端入口「$name」：jar 内缺少 web/xkbot-web.json 或 web/.vite/manifest.json，请先构建插件前端")
    }
}

/**
 * `XkBotPlugin.webUi {}` 的接收者：注册页面、小组件、数据源、动作。
 *
 * 每次注册返回的 [AutoCloseable] 都会交给 [onRegistered]（框架用它登记到插件资源作用域，禁用时自动回收）。
 */
@WebUiDsl
public class WebUiBuilder(
    public val web: WebUi,
    private val onRegistered: (AutoCloseable) -> Unit = {},
) {
    /** Web 控制台是否启用（未启用时注册调用都是 no-op）。 */
    public val available: Boolean get() = web.available

    private fun track(handle: AutoCloseable): AutoCloseable {
        onRegistered(handle)
        return handle
    }

    /** Tier 1 页面。 */
    public fun page(
        id: String,
        title: String,
        icon: String? = null,
        minRole: WebRole = WebRole.USER,
        navOrder: Int = 0,
        keywords: List<String> = emptyList(),
        block: SchemaPageBuilder.() -> Unit,
    ): AutoCloseable {
        val b = SchemaPageBuilder().apply(block)
        return page(WebPage.Schema(id, title, b.build(), icon, minRole, navOrder, keywords, b.sources.toList()))
    }

    /** Tier 2 页面：`customPage("editor", "词库编辑器") { entryAsset("editor") }`。 */
    public fun customPage(
        id: String,
        title: String,
        icon: String? = null,
        minRole: WebRole = WebRole.USER,
        navOrder: Int = 0,
        keywords: List<String> = emptyList(),
        block: CustomPageBuilder.() -> Unit,
    ): AutoCloseable {
        val b = CustomPageBuilder(web).apply(block)
        if (!web.available) return AutoCloseable { }
        val entry = requireNotNull(b.entry) { "customPage($id) 需要设置 entry 或调用 entryAsset(...)" }
        return page(WebPage.Custom(id, title, entry, icon, minRole, navOrder, keywords, b.isolation))
    }

    public fun page(page: WebPage): AutoCloseable = track(web.page(page))

    /** 总览小组件。 */
    public fun widget(
        id: String,
        title: String,
        size: WidgetSize = WidgetSize.SM,
        minRole: WebRole = WebRole.USER,
        link: String? = null,
        block: WidgetBuilder.() -> Unit,
    ): AutoCloseable {
        val b = WidgetBuilder().apply(block)
        return widget(WebWidget(id, title, b.build(), size, minRole, link, b.sources.toList()))
    }

    public fun widget(widget: WebWidget): AutoCloseable = track(web.widget(widget))

    public fun dataSource(name: String, minRole: WebRole = WebRole.USER, handler: WebDataHandler): AutoCloseable =
        track(web.dataSource(name, minRole, handler))

    public fun action(
        name: String,
        minRole: WebRole = WebRole.ADMIN,
        audit: Boolean = true,
        handler: WebActionHandler,
    ): AutoCloseable = track(web.action(name, minRole, audit, handler))

    public fun publish(topic: String, payload: Any? = null): Unit = web.publish(topic, payload)

    public fun asset(name: String): String? = web.asset(name)
}
