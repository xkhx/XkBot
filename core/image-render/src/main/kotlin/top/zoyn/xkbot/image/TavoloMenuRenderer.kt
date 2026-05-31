package top.zoyn.xkbot.image

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandTreeEntry
import top.zoyn.xkbot.api.command.MenuEntry
import top.zoyn.xkbot.api.command.MenuFlag
import top.zoyn.xkbot.api.command.MenuRenderer
import top.zoyn.xkbot.api.message.MessageSegment

/**
 * 基于 Tavolo 的 [MenuRenderer] 实现：把命令菜单渲染成图片。
 *
 * - [renderOverview] → [MenuCard.menu]：命令列表卡片，别名拼进命令名行
 * - [renderTree] → [MenuCard.codeBlock]：子命令树整段渲染（旧接口，保留兼容）
 * - [renderCommandTree] → [MenuCard.commandTree]：结构化子命令树，分组排版（新接口）
 *
 * 任一渲染抛异常时记 warn 并返回 null，让调用方回退纯文字——保证 `/help` 永远可用。
 *
 * @param renderer 底层图片渲染器（持有 Skia 渲染线程 + 输出目录）
 * @param subtitle 总览卡片副标题，通常提示命令前缀；null 不显示
 */
public class TavoloMenuRenderer(
    private val renderer: ImageRenderer,
    private val subtitle: String? = null,
) : MenuRenderer {

    private val logger = LoggerFactory.getLogger(TavoloMenuRenderer::class.java)

    override suspend fun renderOverview(title: String, entries: List<MenuEntry>): MessageSegment.Image? {
        return runCatching {
            val items = entries.map { entry ->
                MenuCard.MenuItem(
                    command = formatCommand(entry),
                    description = formatDescription(entry),
                )
            }
            // 缓存键：标题 + 副标题 + 全量条目（含别名 + flags）。任何输入变化都会让 hash 变。
            // 字段间用 \u0000 分隔，避免拼接歧义（"a|b" 和 "a", "|b" 哈希一致那种）
            val cacheKey = buildString {
                append("overview").append('\u0000').append(title).append('\u0000')
                append(subtitle.orEmpty()).append('\u0000')
                for ((idx, entry) in entries.withIndex()) {
                    append(idx).append('\u0000')
                    append(entry.command).append('\u0000')
                    append(entry.aliases.joinToString(",")).append('\u0000')
                    append(entry.description.orEmpty()).append('\u0000')
                    append(entry.flags.joinToString(",")).append('\u0000')
                }
            }
            renderer.renderToImageSegmentCached(
                namePrefix = "menu",
                cacheKey = cacheKey,
                keepOnlyLatest = true,
                content = MenuCard.menu(title = title, items = items, subtitle = subtitle),
            )
        }.onFailure { logger.warn("命令总览图片渲染失败，回退文字: {}", it.message) }
            .getOrNull()
    }

    override suspend fun renderTree(title: String, treeText: String): MessageSegment.Image? {
        return runCatching {
            val cacheKey = "tree\u0000$title\u0000$treeText"
            // 子命令树：每个命令独立 prefix（menu-tree-<命令名>），各保留最新一张，
            // 互不覆盖。title 形如 "/draw"，去掉 / 作为 prefix 后缀，再清洗非法字符
            val cmdName = sanitizeForFileName(title.removePrefix("/"))
            renderer.renderToImageSegmentCached(
                namePrefix = "menu-tree-$cmdName",
                cacheKey = cacheKey,
                keepOnlyLatest = true,
                content = MenuCard.codeBlock(title = title, body = treeText),
            )
        }.onFailure { logger.warn("命令子树图片渲染失败，回退文字: {}", it.message) }
            .getOrNull()
    }

    override suspend fun renderCommandTree(
        title: String,
        items: List<CommandTreeEntry>,
        subtitle: String?,
        flags: List<MenuFlag>,
    ): MessageSegment.Image? {
        return runCatching {
            // 把接口的 [CommandTreeEntry] / [MenuFlag] 映射到 MenuCard 内部数据结构
            val cardItems = items.map { e ->
                MenuCard.CommandTreeItem(
                    label = e.label,
                    aliases = e.aliases,
                    description = e.description,
                    flags = e.flags.map { f -> MenuCard.FlagOption(f.name, f.valueLabel, f.description) },
                )
            }
            val cardFlags = flags.map { f -> MenuCard.FlagOption(f.name, f.valueLabel, f.description) }

            val cmdName = sanitizeForFileName(title.removePrefix("/"))
            val cacheKey = buildString {
                append("ctree").append('\u0000').append(title).append('\u0000')
                append(subtitle.orEmpty()).append('\u0000')
                for (f in flags) {
                    append("F:").append(f.name).append('\u0000')
                        .append(f.valueLabel.orEmpty()).append('\u0000')
                        .append(f.description).append('\u0000')
                }
                for ((idx, e) in items.withIndex()) {
                    append("I:").append(idx).append('\u0000')
                    append(e.label).append('\u0000')
                    append(e.aliases.joinToString(",")).append('\u0000')
                    append(e.description.orEmpty()).append('\u0000')
                    for (f in e.flags) {
                        append("If:").append(f.name).append('\u0000')
                            .append(f.valueLabel.orEmpty()).append('\u0000')
                            .append(f.description).append('\u0000')
                    }
                }
            }
            renderer.renderToImageSegmentCached(
                namePrefix = "menu-ctree-$cmdName",
                cacheKey = cacheKey,
                keepOnlyLatest = true,
                content = MenuCard.commandTree(
                    title = title,
                    items = cardItems,
                    subtitle = subtitle,
                    flags = cardFlags,
                ),
            )
        }.onFailure { logger.warn("命令子树（结构化）图片渲染失败，回退文字: {}", it.message) }
            .getOrNull()
    }

    /** 命令名转文件名片段：仅保留字母数字 _-，其余替换为 _，避免 OS 文件名非法字符。 */
    private fun sanitizeForFileName(s: String): String =
        s.map { c -> if (c.isLetterOrDigit() || c == '_' || c == '-') c else '_' }.joinToString("")

    /** 命令名 + 别名：`/name` 或 `/name (别名1, 别名2)`。 */
    private fun formatCommand(entry: MenuEntry): String = buildString {
        append('/').append(entry.command)
        if (entry.aliases.isNotEmpty()) {
            append(" (").append(entry.aliases.joinToString(", ")).append(')')
        }
    }

    /**
     * 描述行：原描述 + 换行 + flag 列表。
     *
     * flag 单独一行展示便于阅读（多 flag 横排很挤）；无 flag 时只返回描述本身，
     * 行高跟之前一致，UI 不变。无描述也无 flag 返回空串。
     */
    private fun formatDescription(entry: MenuEntry): String {
        val desc = entry.description.orEmpty()
        if (entry.flags.isEmpty()) return desc
        val flagLine = entry.flags.joinToString(" ")
        return if (desc.isEmpty()) flagLine else "$desc\n$flagLine"
    }
}
