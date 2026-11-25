package top.zoyn.xkbot.api.qqbot

import top.zoyn.xkbot.api.message.MessageSegment

/**
 * QQ 官方 Bot 专有消息段的构造入口。
 *
 * 官方 Bot 支持原生 Markdown 与按钮（keyboard），这两个能力在 OneBot 侧没有对应物，
 * 因此以 [MessageSegment.Custom] 承载，而不是向 `MessageSegment` 这个 sealed 层级里加子类
 * （加子类会让已有插件的 exhaustive `when` 编译失败）。
 *
 * 只有在 QQ 官方 Bot 下发送时才生效；发到 OneBot 等其它协议时按 Custom 段的默认行为处理。
 */
public object QqSegments {

    /** Markdown 段的段类型。 */
    public const val TYPE_MARKDOWN: String = "qq_markdown"

    /** 按钮（keyboard）段的段类型。 */
    public const val TYPE_KEYBOARD: String = "qq_keyboard"

    /** 群文件段的段类型。 */
    public const val TYPE_FILE: String = "qq_file"

    /**
     * 原生 Markdown 消息。
     *
     * @param content Markdown 正文
     */
    public fun markdown(content: String): MessageSegment.Custom =
        MessageSegment.Custom(TYPE_MARKDOWN, mapOf("content" to content))

    /**
     * 按钮面板。
     *
     * @param json 官方 keyboard 结构，原样透传
     */
    public fun keyboard(json: String): MessageSegment.Custom =
        MessageSegment.Custom(TYPE_KEYBOARD, mapOf("json" to json))

    /**
     * 群文件（`file_type = 4`）。
     *
     * @param url 可下载的 http(s) 地址
     * @param filename 展示用文件名
     */
    public fun file(url: String, filename: String? = null): MessageSegment.Custom =
        MessageSegment.Custom(
            TYPE_FILE,
            buildMap {
                put("url", url)
                filename?.let { put("filename", it) }
            },
        )
}
