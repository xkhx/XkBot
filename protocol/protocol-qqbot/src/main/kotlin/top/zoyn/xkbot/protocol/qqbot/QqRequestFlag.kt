package top.zoyn.xkbot.protocol.qqbot

/**
 * 加群 / 入群申请的处理凭据。
 *
 * `RequestEvent.flag` 是框架透传给插件的 opaque 字符串。官方审批接口需要
 * 「群 openid + 申请人 openid + join_request_id」三要素，这里把它们编码进 flag，
 * 使审批不需要额外服务端状态，重启后依然可用。
 */
public object QqRequestFlag {

    private const val PREFIX = "qq1."

    /** 编码为 opaque flag。 */
    public fun encode(groupOpenId: String, memberOpenId: String, joinRequestId: String): String {
        val payload = buildString {
            append(groupOpenId).append('\u0001')
            append(memberOpenId).append('\u0001')
            append(joinRequestId)
        }
        return PREFIX + java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray(Charsets.UTF_8))
    }

    /** 解码；非本协议产生的 flag 返回 null。 */
    public fun decode(flag: String): Decoded? {
        if (!flag.startsWith(PREFIX)) return null
        val raw = runCatching {
            java.util.Base64.getUrlDecoder().decode(flag.removePrefix(PREFIX))
        }.getOrNull() ?: return null
        val parts = String(raw, Charsets.UTF_8).split('\u0001')
        if (parts.size != 3) return null
        return Decoded(groupOpenId = parts[0], memberOpenId = parts[1], joinRequestId = parts[2])
    }

    /** 解码结果。 */
    public data class Decoded(
        public val groupOpenId: String,
        public val memberOpenId: String,
        public val joinRequestId: String,
    )
}
