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
     * 渲染单个命令的子命令树（"代码块"风格，整段文字成一张图）。
     *
     * 历史接口，保留兼容。新代码请用 [renderCommandTree]——它接收结构化数据，
     * 渲染器可以分组排版（标题 / 全局选项区 / 子命令卡片），视觉层级更清晰。
     *
     * @param title 卡片标题，通常是 `/<name>`
     * @param treeText 已格式化好的多行树文本（等宽渲染）
     * @return 图片消息段；渲染失败返回 null
     */
    public suspend fun renderTree(title: String, treeText: String): MessageSegment.Image?

    /**
     * 结构化渲染命令子树菜单。相比 [renderTree] 接收预格式化文本，本方法接收"维度
     * 拆开"的数据（标题 / 子标题 / 全局 flag / 子命令列表），渲染器可以按视觉层级
     * 自由排版。
     *
     * @param title 命令路径，如 `/xi`
     * @param items 子命令列表
     * @param subtitle 路径描述（可选），如 `群管理命令`
     * @param flags 当前节点声明的 flag 列表
     * @return 图片消息段；渲染失败返回 null
     */
    public suspend fun renderCommandTree(
        title: String,
        items: List<CommandTreeEntry>,
        subtitle: String? = null,
        flags: List<MenuFlag> = emptyList(),
    ): MessageSegment.Image?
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

/**
 * 子命令树菜单的一条子命令项（[MenuRenderer.renderCommandTree] 用）。
 *
 * @property label 节点显示名，如 `allow <target>` 或 `group ...`
 * @property aliases 子命令别名
 * @property description 子命令描述
 * @property flags 该子节点专属的 flag
 */
public data class CommandTreeEntry(
    public val label: String,
    public val aliases: List<String> = emptyList(),
    public val description: String? = null,
    public val flags: List<MenuFlag> = emptyList(),
)

/**
 * 菜单中展示的 flag。结构化（区分 [name] / [valueLabel]），让渲染器在 name 和值
 * 占位之间精确控制间距，不靠拼字符串（字符串中的空格在某些字体下会被 trim 或挤压）。
 *
 * @property name flag 名（不含 `-` 前缀）
 * @property valueLabel 值占位，如 `<群号>`；boolean flag 为 null
 * @property description 描述文本，空字符串表示无描述
 */
public data class MenuFlag(
    public val name: String,
    public val valueLabel: String? = null,
    public val description: String = "",
)
