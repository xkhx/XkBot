package top.zoyn.xkbot.api.command

import top.zoyn.xkbot.api.message.MessageSegment

/**
 * 命令菜单图片渲染器。
 *
 * 把 `/help` 的命令总览 / 子命令树渲染成图片消息段，供 [CommandRegistry] 在「图片菜单」
 * 模式下使用。接口放在 command-api、实现放在 image-render，目的是让核心命令模块不直接
 * 依赖图片渲染栈（Skiko native 库较大），实现由装配方（app 层）注入。
 *
 * 约定：任一方法**渲染失败时返回 null**，调用方据此回退到纯文字菜单——
 * 服务器缺字体、渲染异常等都不应导致 `/help` 不可用。
 */
public interface MenuRenderer {

    /**
     * 渲染命令总览（`/help` 无参）。
     *
     * @param title 卡片标题，如「命令菜单」
     * @param entries 有权限的顶层命令列表
     * @return 图片消息段；渲染失败返回 null
     */
    public suspend fun renderOverview(title: String, entries: List<MenuEntry>): MessageSegment.Image?

    /**
     * 渲染单个命令的子命令树（`/help <name>`）。
     *
     * @param title 卡片标题，通常是 `/<name>`
     * @param treeText 已格式化好的多行树文本（等宽渲染）
     * @return 图片消息段；渲染失败返回 null
     */
    public suspend fun renderTree(title: String, treeText: String): MessageSegment.Image?
}

/**
 * 命令总览里的一项。
 *
 * @property command 命令名（不含前缀）
 * @property aliases 别名列表，可空
 * @property description 命令描述，可空
 * @property flags 该命令树（含子命令）声明的所有 flag 简短描述，已格式化为 `-name <描述>` /
 *  `-name`（boolean），用于在菜单行尾展示。空列表表示该命令未声明任何 flag。
 */
public data class MenuEntry(
    public val command: String,
    public val aliases: List<String> = emptyList(),
    public val description: String? = null,
    public val flags: List<String> = emptyList(),
)
