package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.protocol.ProtocolAction

/** OneBot v11 动作。`R` 是该动作期待的返回 JSON 类型，第一版直接用 [JsonElement]。 */
public sealed interface OneBotAction<R : Any> : ProtocolAction<R> {
    /** OneBot 动作名，例如 `send_group_msg`。 */
    public val action: String

    /** 序列化为 OneBot 协议要求的 `params` JsonObject。 */
    public fun params(): JsonObject
}

/** 发送群消息。 */
public data class SendGroupMsg(
    val groupId: Long,
    val message: Message,
) : OneBotAction<JsonElement> {
    override val action: String = "send_group_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("message", MessageCodec.encodeArray(message))
    }
}

/** 发送私聊消息。 */
public data class SendPrivateMsg(
    val userId: Long,
    val message: Message,
) : OneBotAction<JsonElement> {
    override val action: String = "send_private_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("user_id", userId)
        put("message", MessageCodec.encodeArray(message))
    }
}
