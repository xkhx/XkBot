package top.zoyn.xkbot.image

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.MenuEntry
import top.zoyn.xkbot.api.command.MenuRenderer
import top.zoyn.xkbot.api.message.MessageSegment

/**
 * 基于 Tavolo 的 [MenuRenderer] 实现：把命令菜单渲染成图片。
 *
 * - [renderOverview] → [MenuCard.menu]：命令列表卡片，别名拼进命令名行
 * - [renderTree] → [MenuCard.codeBlock]：子命令树整段渲染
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
                    description = entry.description.orEmpty(),
                )
            }
            // 缓存键：标题 + 副标题 + 全量条目（含别名）。任何输入变化都会让 hash 变。
            // 字段间用 \u0000 分隔，避免拼接歧义（"a|b" 和 "a", "|b" 哈希一致那种）
            val cacheKey = buildString {
                append("overview").append('\u0000').append(title).append('\u0000')
                append(subtitle.orEmpty()).append('\u0000')
                for (item in items) {
                    append(item.command).append('\u0000')
                    append(item.description).append('\u0000')
                }
            }
            renderer.renderToImageSegmentCached(
                namePrefix = "menu",
                cacheKey = cacheKey,
                content = MenuCard.menu(title = title, items = items, subtitle = subtitle),
            )
        }.onFailure { logger.warn("命令总览图片渲染失败，回退文字: {}", it.message) }
            .getOrNull()
    }

    override suspend fun renderTree(title: String, treeText: String): MessageSegment.Image? {
        return runCatching {
            val cacheKey = "tree\u0000$title\u0000$treeText"
            renderer.renderToImageSegmentCached(
                namePrefix = "menu-tree",
                cacheKey = cacheKey,
                content = MenuCard.codeBlock(title = title, body = treeText),
            )
        }.onFailure { logger.warn("命令子树图片渲染失败，回退文字: {}", it.message) }
            .getOrNull()
    }

    /** 命令名 + 别名：`/name` 或 `/name (别名1, 别名2)`。 */
    private fun formatCommand(entry: MenuEntry): String = buildString {
        append('/').append(entry.command)
        if (entry.aliases.isNotEmpty()) {
            append(" (").append(entry.aliases.joinToString(", ")).append(')')
        }
    }
}
