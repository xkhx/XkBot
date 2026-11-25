package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotActionException

/**
 * QQ 官方 Bot 开放 API 的薄封装。
 *
 * 统一处理：鉴权头、401 时刷新 token 并重试一次、错误体 `{code/message}` → [BotActionException]。
 * 各接口的业务字段由调用方拼装，这里只负责 URL、鉴权与错误语义。
 */
public class QqOpenApi(
    private val auth: QqAuth,
    private val http: HttpClient,
    private val apiBase: String = QqBotProfile.DEFAULT_API_BASE,
    private val logger: Logger = LoggerFactory.getLogger(QqOpenApi::class.java),
) {
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ------------------------------------------------------------------
    // 网关
    // ------------------------------------------------------------------

    /** `GET /gateway`：取 WebSocket 接入点。 */
    public suspend fun gateway(): JsonObject = call(HttpMethod.Get, "/gateway").body

    /** `GET /gateway/bot`：额外返回分片建议与登录次数限额。 */
    public suspend fun gatewayBot(): JsonObject = call(HttpMethod.Get, "/gateway/bot").body

    // ------------------------------------------------------------------
    // 消息
    // ------------------------------------------------------------------

    /** 发送群消息。 */
    public suspend fun sendGroupMessage(groupOpenId: String, body: JsonObject): JsonObject =
        call(HttpMethod.Post, "/v2/groups/$groupOpenId/messages", body).body

    /** 发送单聊消息。 */
    public suspend fun sendC2cMessage(openId: String, body: JsonObject): JsonObject =
        call(HttpMethod.Post, "/v2/users/$openId/messages", body).body

    /** 撤回群消息。 */
    public suspend fun deleteGroupMessage(groupOpenId: String, messageId: String) {
        call(HttpMethod.Delete, "/v2/groups/$groupOpenId/messages/$messageId")
    }

    /** 撤回单聊消息。 */
    public suspend fun deleteC2cMessage(openId: String, messageId: String) {
        call(HttpMethod.Delete, "/v2/users/$openId/messages/$messageId")
    }

    /** 上传群富媒体，`srv_send_msg` 由调用方在 body 里指定。 */
    public suspend fun uploadGroupMedia(groupOpenId: String, body: JsonObject): JsonObject =
        call(HttpMethod.Post, "/v2/groups/$groupOpenId/files", body).body

    /** 上传单聊富媒体。 */
    public suspend fun uploadC2cMedia(openId: String, body: JsonObject): JsonObject =
        call(HttpMethod.Post, "/v2/users/$openId/files", body).body

    // ------------------------------------------------------------------
    // 互动应答
    // ------------------------------------------------------------------

    /** 应答按钮互动；官方要求按钮回调必须应答，否则用户端一直转圈。 */
    public suspend fun ackInteraction(interactionId: String, code: Int = 0) {
        call(
            HttpMethod.Put,
            "/interactions/$interactionId",
            buildJsonObject { put("code", code) },
        )
    }

    // ------------------------------------------------------------------
    // 群信息与群管理
    // ------------------------------------------------------------------

    /** `GET /v2/groups/{id}/info`：群基本信息。 */
    public suspend fun groupInfo(groupOpenId: String): JsonObject =
        call(HttpMethod.Get, "/v2/groups/$groupOpenId/info").body

    /** `GET /v2/groups/{id}/bot_state`：机器人群内状态。 */
    public suspend fun botState(groupOpenId: String): JsonObject =
        call(HttpMethod.Get, "/v2/groups/$groupOpenId/bot_state").body

    /** `GET /v2/groups/{id}/restrict_chat_setting`：群禁言状态。 */
    public suspend fun muteState(groupOpenId: String): JsonObject =
        call(HttpMethod.Get, "/v2/groups/$groupOpenId/restrict_chat_setting").body

    /** `POST /v2/groups/{id}/restrict_chat_setting`：成员禁言增改删。 */
    public suspend fun updateMute(groupOpenId: String, members: kotlinx.serialization.json.JsonArray) {
        call(
            HttpMethod.Post,
            "/v2/groups/$groupOpenId/restrict_chat_setting",
            buildJsonObject { put("members", members) },
        )
    }

    /** `POST /v2/groups/{id}/approval_join_request/{member_openid}`：入群申请审批。 */
    public suspend fun approvalJoinRequest(
        groupOpenId: String,
        memberOpenId: String,
        body: JsonObject,
    ) {
        call(HttpMethod.Post, "/v2/groups/$groupOpenId/approval_join_request/$memberOpenId", body)
    }

    /** `GET /v2/groups/{id}/join_request_list`：入群申请列表。 */
    public suspend fun joinRequestList(
        groupOpenId: String,
        cursor: String? = null,
        limit: Int = 20,
    ): JsonObject {
        val query = buildString {
            append("/v2/groups/$groupOpenId/join_request_list?")
            append("limit=").append(limit)
            if (!cursor.isNullOrEmpty()) append("&cursor=").append(cursor)
        }
        return call(HttpMethod.Get, query).body
    }

    /** `GET /v2/groups/{id}/members`：群成员列表（需白名单，每页最多 30）。 */
    public suspend fun groupMembers(groupOpenId: String, cursor: String? = null): JsonObject {
        val query = if (cursor.isNullOrEmpty()) {
            "/v2/groups/$groupOpenId/members"
        } else {
            "/v2/groups/$groupOpenId/members?cursor=$cursor"
        }
        return call(HttpMethod.Get, query).body
    }

    /** `GET /v2/groups/{id}/members/{member_openid}`：单个群成员（需白名单）。 */
    public suspend fun groupMember(groupOpenId: String, memberOpenId: String): JsonObject =
        call(HttpMethod.Get, "/v2/groups/$groupOpenId/members/$memberOpenId").body

    /** `POST /v2/groups/{id}/batch_remove_members`：批量移除（踢人，需白名单）。 */
    public suspend fun batchRemoveMembers(groupOpenId: String, body: JsonObject): JsonObject =
        call(HttpMethod.Post, "/v2/groups/$groupOpenId/batch_remove_members", body).body

    /** `POST /v2/groups/{id}/member_blacklist`：群黑名单增删（需白名单）。 */
    public suspend fun updateMemberBlacklist(groupOpenId: String, body: JsonObject): JsonObject =
        call(HttpMethod.Post, "/v2/groups/$groupOpenId/member_blacklist", body).body

    /** `GET /v2/groups/{id}/member_blacklist`：群黑名单查询（需白名单）。 */
    public suspend fun memberBlacklist(groupOpenId: String): JsonObject =
        call(HttpMethod.Get, "/v2/groups/$groupOpenId/member_blacklist").body

    // ------------------------------------------------------------------
    // 内部：统一请求与错误处理
    // ------------------------------------------------------------------

    private class CallResult(val status: Int, val text: String, val body: JsonObject)

    private suspend fun call(
        method: HttpMethod,
        path: String,
        body: JsonObject? = null,
        retried: Boolean = false,
    ): CallResult {
        val token = auth.token()
        val url = apiBase + path
        val response: HttpResponse = try {
            http.request(url) {
                this.method = method
                header("Authorization", "QQBot $token")
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            }
        } catch (t: Throwable) {
            throw BotActionException(
                message = "调用 QQ 官方 Bot 接口失败（$method $path）：${t.message ?: t.javaClass.simpleName}",
                action = actionOf(path),
                status = "network_error",
            )
        }

        val status = response.status.value
        val text = response.bodyAsText()

        // 401：token 失效，刷新后重试一次
        if (status == 401 && !retried) {
            logger.debug("QQ 官方 Bot 接口返回 401，刷新 token 后重试：{} {}", method, path)
            auth.invalidate()
            return call(method, path, body, retried = true)
        }

        val obj = text.takeIf { it.isNotBlank() }
            ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())

        val errCode = obj.stringOrNull("code") ?: obj.stringOrNull("err_code")
        if (status !in 200..299 || (errCode != null && errCode != "0")) {
            val message = obj.stringOrNull("message").orEmpty()
            val traceId = obj.stringOrNull("trace_id").orEmpty()
            throw BotActionException(
                message = "QQ 官方 Bot 接口返回错误（$method $path）：${errCode ?: status} $message".trim(),
                action = actionOf(path),
                status = status.toString(),
                retcode = errCode ?: status.toString(),
                oneBotMessage = text.take(500),
                wording = describeError(errCode, message, traceId),
            )
        }

        return CallResult(status, text, obj)
    }

    private fun actionOf(path: String): String = path.substringBefore('?').trimStart('/')

    private fun describeError(code: String?, message: String, traceId: String): String {
        val base = when (code) {
            "11253" -> "该接口仅白名单机器人可用，请联系平台运营申请权限"
            "40062003", "304003" -> "无操作权限：请确认机器人是该群管理员，且操作对象不是群主或管理员"
            "40064004" -> "消息发送超过 2 分钟，无法撤回"
            "40034005", "304103" -> "被动回复消息已过期，需要开启主动消息或重新触发"
            "40034128" -> "被动回复已超时或已超过可回复次数"
            "40034100" -> "主动消息发送超过频率限制"
            "40054005" -> "消息被去重：同一条消息用相同 msg_seq 重复发送"
            "40054010" -> "不允许发送 URL"
            "40054013" -> "用户拒收消息"
            "40054002" -> "机器人被禁言"
            "40034101", "40054003" -> "机器人不在该群中"
            "22006" -> "msg_type 与消息内容不匹配"
            else -> message.ifEmpty { "未知错误" }
        }
        return if (traceId.isEmpty()) base else "$base（trace_id=$traceId）"
    }
}
