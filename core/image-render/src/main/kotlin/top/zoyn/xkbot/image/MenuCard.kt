package top.zoyn.xkbot.image

import org.jetbrains.skia.Color
import top.e404.tavolo.draw.compose.Composable
import top.e404.tavolo.draw.compose.HorizontalAlignment
import top.e404.tavolo.draw.compose.Modifier
import top.e404.tavolo.draw.compose.Shape
import top.e404.tavolo.draw.compose.background
import top.e404.tavolo.draw.compose.clip
import top.e404.tavolo.draw.compose.column
import top.e404.tavolo.draw.compose.padding
import top.e404.tavolo.draw.compose.row
import top.e404.tavolo.draw.compose.sizeIn
import top.e404.tavolo.draw.compose.text
import top.e404.tavolo.draw.compose.markdown as tavoloMarkdown

/**
 * 常用图文卡片模板，把数据排版成 [Composable]，交给 [ImageRenderer.renderToImageSegment] 渲染。
 *
 * 设计取向：深色卡片 + 高对比文字，命令菜单 / 状态信息两类够用。需要更复杂布局时
 * 直接用 Tavolo 的 Compose DSL 自行编排即可——本类只是开箱即用的快捷模板。
 *
 * 配色集中在 [Theme]，便于统一调整。
 */
public object MenuCard {

    /** 卡片配色主题（Skia ARGB int）。 */
    public data class Theme(
        public val background: Int,
        public val surface: Int,
        public val title: Int,
        public val subtitle: Int,
        public val itemKey: Int,
        public val itemValue: Int,
        public val divider: Int,
        public val accent: Int,
    ) {
        public companion object {
            /** 默认深色主题。 */
            public val DARK: Theme = Theme(
                background = Color.makeRGB(24, 27, 33),
                surface = Color.makeRGB(33, 37, 45),
                title = Color.makeRGB(240, 243, 248),
                subtitle = Color.makeRGB(150, 158, 170),
                itemKey = Color.makeRGB(120, 180, 255),
                itemValue = Color.makeRGB(220, 226, 235),
                divider = Color.makeRGB(52, 58, 68),
                accent = Color.makeRGB(48, 104, 255),
            )
        }
    }

    /** 菜单的一项：命令 + 说明。 */
    public data class MenuItem(
        public val command: String,
        public val description: String,
    )

    /**
     * 子命令树菜单的一项：节点名 + 别名 + 描述 + 该子节点的 flag。
     *
     * 用于 [commandTree] 模板，把"节点的不同维度信息"分开传，渲染器各自摆放，
     * 而不像 [MenuItem] 那样把一切塞进一个 description 字符串。
     *
     * @property flags 子命令专属的 flag 列表。结构化（[FlagOption]）而非字符串，
     *  以便渲染器在 name / value 之间精确控制间距，避免拼字符串时被字体 trim 或挤压。
     */
    public data class CommandTreeItem(
        public val label: String,             // 节点显示名，如 "allow <target>" 或 "group ..."
        public val aliases: List<String> = emptyList(),
        public val description: String? = null,
        public val flags: List<FlagOption> = emptyList(),
    )

    /**
     * Flag 选项的一行：名称 + 值占位 + 描述。
     * 用 [commandTree] 顶部"全局选项"区显示。
     */
    public data class FlagOption(
        public val name: String,           // "g" / "f"，不含 - 前缀
        public val valueLabel: String?,    // "<群号>"；boolean flag 为 null
        public val description: String,
    )

    /**
     * 命令菜单卡片：标题 +（可选）副标题 + 命令列表。
     *
     * @param title 主标题，如 "命令菜单"
     * @param subtitle 副标题，如 "前缀 / 或 #"；为 null 不显示
     * @param items 命令项列表
     * @param width 卡片固定宽度（px）
     * @param theme 配色
     */
    public fun menu(
        title: String,
        items: List<MenuItem>,
        subtitle: String? = null,
        width: Float = 560f,
        theme: Theme = Theme.DARK,
    ): Composable = {
        column(
            modifier = Modifier
                .sizeIn(minWidth = width, maxWidth = width)
                .clip(Shape.RoundedRect(24f))
                .background(theme.background)
                .padding(32f),
        ) {
            text(title, fontSize = 34f, textColor = theme.title, fontFamily = FontProvider.defaultFamily)
            if (subtitle != null) {
                text(
                    subtitle,
                    modifier = Modifier.padding(top = 6f),
                    fontSize = 18f,
                    textColor = theme.subtitle,
                    fontFamily = FontProvider.defaultFamily,
                )
            }
            column(modifier = Modifier.padding(top = 22f)) {
                for ((index, item) in items.withIndex()) {
                    row(
                        modifier = Modifier
                            .padding(top = if (index == 0) 0f else 10f)
                            .sizeIn(minWidth = width - 64f, maxWidth = width - 64f)
                            .clip(Shape.RoundedRect(14f))
                            .background(theme.surface)
                            .padding(horizontal = 18f, vertical = 14f),
                    ) {
                        column {
                            text(
                                item.command,
                                fontSize = 22f,
                                textColor = theme.itemKey,
                                fontFamily = FontProvider.defaultFamily,
                            )
                            if (item.description.isNotEmpty()) {
                                text(
                                    item.description,
                                    modifier = Modifier.padding(top = 4f),
                                    fontSize = 17f,
                                    textColor = theme.itemValue,
                                    fontFamily = FontProvider.defaultFamily,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 键值状态卡片：标题 + 若干 (key, value) 行。适合渲染 bot 状态、用户信息等。
     *
     * @param title 主标题
     * @param rows (字段名, 值) 列表
     * @param width 卡片固定宽度（px）
     * @param theme 配色
     */
    public fun keyValue(
        title: String,
        rows: List<Pair<String, String>>,
        width: Float = 520f,
        theme: Theme = Theme.DARK,
    ): Composable = {
        column(
            modifier = Modifier
                .sizeIn(minWidth = width, maxWidth = width)
                .clip(Shape.RoundedRect(24f))
                .background(theme.background)
                .padding(32f),
        ) {
            text(title, fontSize = 32f, textColor = theme.title, fontFamily = FontProvider.defaultFamily)
            column(
                modifier = Modifier
                    .padding(top = 20f)
                    .sizeIn(minWidth = width - 64f, maxWidth = width - 64f)
                    .clip(Shape.RoundedRect(16f))
                    .background(theme.surface)
                    .padding(horizontal = 22f, vertical = 18f),
            ) {
                for ((index, kv) in rows.withIndex()) {
                    row(
                        modifier = Modifier.padding(top = if (index == 0) 0f else 12f),
                    ) {
                        text(
                            kv.first,
                            modifier = Modifier.sizeIn(minWidth = 140f, maxWidth = 140f),
                            fontSize = 19f,
                            textColor = theme.subtitle,
                            fontFamily = FontProvider.defaultFamily,
                        )
                        text(
                            kv.second,
                            fontSize = 19f,
                            textColor = theme.itemValue,
                            fontFamily = FontProvider.defaultFamily,
                        )
                    }
                }
            }
        }
    }

    /**
     * 子命令树菜单：标题 + （可选）顶层 flag 区 + 子命令列表（每条独立卡片）。
     *
     * 对比 [codeBlock] 的"整段文字框"，本模板把命令树拆成结构化的元素：
     * - 顶部：命令路径（如 `/xi`）+ 路径描述
     * - 中段：「全局选项」区 —— 把当前节点声明的 flag 以 key/value/desc 三栏形式列出
     * - 下方：每个子命令一个 surface 卡片，包含 label / 描述 / 该子命令专属 flag
     *
     * 视觉层级靠子卡片 surface 区分，比 ASCII 树形（├─ ╰─）更易读，也比单一 surface
     * 大段文字更清晰。
     *
     * @param title 命令路径，如 "/xi"
     * @param subtitle 路径描述（可选），如 "群管理命令"
     * @param flags 顶层节点声明的 flag 列表
     * @param items 子命令列表
     */
    public fun commandTree(
        title: String,
        items: List<CommandTreeItem>,
        subtitle: String? = null,
        flags: List<FlagOption> = emptyList(),
        width: Float = 600f,
        theme: Theme = Theme.DARK,
    ): Composable = {
        column(
            modifier = Modifier
                .sizeIn(minWidth = width, maxWidth = width)
                .clip(Shape.RoundedRect(24f))
                .background(theme.background)
                .padding(40f),
        ) {
            // 标题 + 副标题
            text(title, fontSize = 30f, textColor = theme.title, fontFamily = FontProvider.defaultFamily)
            if (!subtitle.isNullOrEmpty()) {
                text(
                    subtitle,
                    modifier = Modifier.padding(top = 10f),
                    fontSize = 18f,
                    textColor = theme.subtitle,
                    fontFamily = FontProvider.defaultFamily,
                )
            }

            // 全局选项区
            if (flags.isNotEmpty()) {
                text(
                    "全局选项",
                    modifier = Modifier.padding(top = 26f),
                    fontSize = 17f,
                    textColor = theme.itemKey,
                    fontFamily = FontProvider.defaultFamily,
                )
                column(
                    modifier = Modifier
                        .padding(top = 10f)
                        .sizeIn(minWidth = width - 80f, maxWidth = width - 80f)
                        .clip(Shape.RoundedRect(14f))
                        .background(theme.surface)
                        .padding(horizontal = 20f, vertical = 18f),
                ) {
                    for ((index, f) in flags.withIndex()) {
                        column(modifier = Modifier.padding(top = if (index == 0) 0f else 16f)) {
                            // -name <值占位>
                            row {
                                text(
                                    "-${f.name}",
                                    fontSize = 19f,
                                    textColor = theme.itemKey,
                                    fontFamily = FontProvider.defaultFamily,
                                )
                                if (f.valueLabel != null) {
                                    // Tavolo 的 text 在 row 中会 trim 前导空格，必须用 Modifier.padding 留间距
                                    text(
                                        f.valueLabel,
                                        modifier = Modifier.padding(left = 8f),
                                        fontSize = 19f,
                                        textColor = theme.subtitle,
                                        fontFamily = FontProvider.defaultFamily,
                                    )
                                }
                            }
                            if (f.description.isNotEmpty()) {
                                text(
                                    f.description,
                                    modifier = Modifier.padding(top = 4f),
                                    fontSize = 17f,
                                    textColor = theme.itemValue,
                                    fontFamily = FontProvider.defaultFamily,
                                )
                            }
                        }
                    }
                }
            }

            // 子命令区
            if (items.isNotEmpty()) {
                text(
                    "子命令",
                    modifier = Modifier.padding(top = 26f),
                    fontSize = 17f,
                    textColor = theme.itemKey,
                    fontFamily = FontProvider.defaultFamily,
                )
                column(modifier = Modifier.padding(top = 10f)) {
                    for ((index, item) in items.withIndex()) {
                        column(
                            modifier = Modifier
                                .padding(top = if (index == 0) 0f else 12f)
                                .sizeIn(minWidth = width - 80f, maxWidth = width - 80f)
                                .clip(Shape.RoundedRect(14f))
                                .background(theme.surface)
                                .padding(horizontal = 20f, vertical = 18f),
                        ) {
                            // 子命令名 + 别名
                            row {
                                text(
                                    item.label,
                                    fontSize = 21f,
                                    textColor = theme.itemKey,
                                    fontFamily = FontProvider.defaultFamily,
                                )
                                if (item.aliases.isNotEmpty()) {
                                    text(
                                        "(${item.aliases.joinToString(", ")})",
                                        modifier = Modifier.padding(left = 10f),
                                        fontSize = 16f,
                                        textColor = theme.subtitle,
                                        fontFamily = FontProvider.defaultFamily,
                                    )
                                }
                            }
                            if (!item.description.isNullOrEmpty()) {
                                text(
                                    item.description,
                                    modifier = Modifier.padding(top = 6f),
                                    fontSize = 17f,
                                    textColor = theme.itemValue,
                                    fontFamily = FontProvider.defaultFamily,
                                )
                            }
                            if (item.flags.isNotEmpty()) {
                                // 子命令专属 flag：每条单独 row 渲染，避免拼字符串时被字体 trim
                                // 或多 flag 间距挤压。每个 flag = `-name <value>` 两段 text + padding。
                                row(modifier = Modifier.padding(top = 8f)) {
                                    for ((fIndex, f) in item.flags.withIndex()) {
                                        // 同一行内 flag 之间用 left padding 隔开（首个不加）
                                        val leftPad = if (fIndex == 0) 0f else 16f
                                        text(
                                            "-${f.name}",
                                            modifier = Modifier.padding(left = leftPad),
                                            fontSize = 16f,
                                            textColor = theme.itemKey,
                                            fontFamily = FontProvider.defaultFamily,
                                        )
                                        if (f.valueLabel != null) {
                                            text(
                                                f.valueLabel,
                                                modifier = Modifier.padding(left = 6f),
                                                fontSize = 16f,
                                                textColor = theme.subtitle,
                                                fontFamily = FontProvider.defaultFamily,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 代码块卡片：标题 + 一段多行预格式化文本（整段渲染在一个深色框里）。
     *
     * 适合渲染命令子树、ASCII 树形结构等"保持原样换行"的内容。文本作为单个 [text] 渲染，
     * 依赖换行符自然折行；用 [FontProvider] 默认字体（非真正等宽，但中文树形对齐足够）。
     *
     * @param title 主标题，如 "/help"
     * @param body 多行文本（含换行）
     * @param width 卡片固定宽度（px）
     * @param theme 配色
     */
    public fun codeBlock(
        title: String,
        body: String,
        width: Float = 560f,
        theme: Theme = Theme.DARK,
    ): Composable = {
        column(
            modifier = Modifier
                .sizeIn(minWidth = width, maxWidth = width)
                .clip(Shape.RoundedRect(24f))
                .background(theme.background)
                .padding(32f),
        ) {
            text(title, fontSize = 30f, textColor = theme.title, fontFamily = FontProvider.defaultFamily)
            column(
                modifier = Modifier
                    .padding(top = 18f)
                    .sizeIn(minWidth = width - 64f, maxWidth = width - 64f)
                    .clip(Shape.RoundedRect(16f))
                    .background(theme.surface)
                    .padding(horizontal = 22f, vertical = 18f),
            ) {
                text(
                    body.ifBlank { "（无内容）" },
                    fontSize = 19f,
                    textColor = theme.itemValue,
                    fontFamily = FontProvider.defaultFamily,
                )
            }
        }
    }

    /**
     * Markdown 卡片：把一段 CommonMark / GFM 文本渲染成图片（Tavolo 2.10.0+）。
     *
     * 支持标题、有序/无序列表、引用、任务列表、**GFM 表格**、代码块（JVM 语法高亮）、
     * 静态 HTML 子集与脚注。与 [codeBlock] 的区别：那个把整段文字当等宽文本画，
     * 本模板会解析结构并排版，适合日报、公告、文档摘要这类"有格式"的内容。
     *
     * @param text Markdown 源文本
     * @param width 卡片宽度（含内边距）
     */
    public fun markdown(
        text: String,
        width: Float = 640f,
        theme: Theme = Theme.DARK,
    ): Composable = {
        column(
            modifier = Modifier
                .sizeIn(minWidth = width, maxWidth = width)
                .clip(Shape.RoundedRect(24f))
                .background(theme.background)
                .padding(28f),
        ) {
            // 别名导入：本对象里也有同名 fun，不加别名会递归
            tavoloMarkdown(source = text.ifBlank { "（无内容）" }, width = width - 56f)
        }
    }
}
