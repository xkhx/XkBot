package top.zoyn.xkbot.protocol.qqbot

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.qqbot.QqGroupAdmin
import top.zoyn.xkbot.api.qqbot.QqGroupBotState
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqJoinRequestInfo
import top.zoyn.xkbot.api.qqbot.QqJoinRequestPage
import top.zoyn.xkbot.api.qqbot.QqMuteOperation
import top.zoyn.xkbot.api.qqbot.QqMuteOperationType
import top.zoyn.xkbot.api.qqbot.QqMuteRecurringRule
import top.zoyn.xkbot.api.qqbot.QqMuteScheduleRule
import top.zoyn.xkbot.api.qqbot.QqMuteState
import top.zoyn.xkbot.api.qqbot.QqMutedMember
import top.zoyn.xkbot.api.qqbot.QqReviewQuestion

/**
 * [QqGroupAdmin] 的实现。
 *
 * 通过 [QqBotAdapter] 找到对应 Bot 的客户端与 OpenAPI，再把数字 ID 还原成 openid 调官方接口。
 * 所有能力都要求机器人是目标群的管理员；白名单接口在无权限时返回 `11253`。
 */
public class QqGroupAdminImpl(
    private val adapter: QqBotAdapter,
    private val mapper: QqIdMapper,
    private val logger: Logger = LoggerFactory.getLogger(QqGroupAdminImpl::class.java),
) : QqGroupAdmin {

    override suspend fun muteState(botId: Long, groupId: Long): QqMuteState? {
        val (api, openId) = resolve(botId, groupId) ?: return null
        val response = api.muteState(openId)
        val global = response["global_rule"] as? JsonObject
        return QqMuteState(
            globalMode = global?.stringOrNull("mode") ?: "none",
            scheduleRules = (global?.get("schedule_rules") as? JsonArray)?.mapNotNull { element ->
                (element as? JsonObject)?.let {
                    QqMuteScheduleRule(
                        taskId = it.stringOrNull("task_id").orEmpty(),
                        startAt = parseMillis(it.stringOrNull("start_at")),
                        endAt = parseMillis(it.stringOrNull("end_at")),
                        enabled = it.stringOrNull("enabled") == "true",
                    )
                }
            }.orEmpty(),
            recurringRules = (global?.get("recurring_rules") as? JsonArray)?.mapNotNull { element ->
                (element as? JsonObject)?.let {
                    QqMuteRecurringRule(
                        taskId = it.stringOrNull("task_id").orEmpty(),
                        weekdays = (it["weekdays"] as? JsonArray)?.mapNotNull { day ->
                            day.toString().trim('"').toIntOrNull()
                        }.orEmpty(),
                        startTime = it.stringOrNull("start_time").orEmpty(),
                        endTime = it.stringOrNull("end_time").orEmpty(),
                        enabled = it.stringOrNull("enabled") == "true",
                    )
                }
            }.orEmpty(),
            members = (response["members"] as? JsonArray)?.mapNotNull { element ->
                (element as? JsonObject)?.let {
                    val memberOpenId = it.stringOrNull("member_openid") ?: return@let null
                    QqMutedMember(
                        userId = mapper.resolveUser(botId.toString(), memberOpenId, it.stringOrNull("union_openid"), it.stringOrNull("username")),
                        openId = memberOpenId,
                        nickname = it.stringOrNull("username"),
                        unionOpenId = it.stringOrNull("union_openid"),
                        expireAt = parseMillis(it.stringOrNull("mute_expire_at")),
                    )
                }
            }.orEmpty(),
        )
    }

    override suspend fun muteMembers(botId: Long, groupId: Long, operations: List<QqMuteOperation>) {
        require(operations.isNotEmpty()) { "禁言操作列表不能为空" }
        require(operations.size <= MAX_BATCH) { "单次最多设置 $MAX_BATCH 个成员，当前 ${operations.size}" }
        val (api, openId) = resolve(botId, groupId)
            ?: throw BotActionException("未知群 $groupId", action = "muteMembers", status = "unknown_target")
        val members = buildJsonArray {
            for (operation in operations) {
                val memberOpenId = mapper.openIdOf(botId, operation.userId)
                    ?: throw BotActionException(
                        "未知用户 ${operation.userId}",
                        action = "muteMembers",
                        status = "unknown_target",
                    )
                add(
                    buildJsonObject {
                        put("op", operation.operation.raw)
                        put("member_openid", memberOpenId)
                        if (operation.operation != QqMuteOperationType.DEL && operation.expireAt > 0) {
                            put("mute_expire_at", rfc3339(operation.expireAt))
                        }
                    },
                )
            }
        }
        api.updateMute(openId, members)
    }

    override suspend fun joinRequests(botId: Long, groupId: Long, cursor: String?, limit: Int): QqJoinRequestPage {
        val (api, openId) = resolve(botId, groupId)
            ?: return QqJoinRequestPage()
        val response = api.joinRequestList(openId, cursor, limit)
        val items = (response["list"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let { obj ->
                val memberOpenId = obj.stringOrNull("member_openid") ?: return@let null
                val verify = obj["verify_info"] as? JsonObject
                QqJoinRequestInfo(
                    joinRequestId = obj.stringOrNull("join_request_id").orEmpty(),
                    userId = mapper.resolveUser(
                        botId.toString(), memberOpenId,
                        obj.stringOrNull("union_openid"), obj.stringOrNull("username"),
                    ),
                    openId = memberOpenId,
                    nickname = obj.stringOrNull("username"),
                    applyAt = parseMillis(obj.stringOrNull("apply_at")),
                    applySource = obj.stringOrNull("apply_source").orEmpty(),
                    invitedBy = obj.stringOrNull("invited_by").orEmpty(),
                    riskTips = obj.stringOrNull("risk_tips").orEmpty(),
                    verifyMethod = verify?.stringOrNull("method").orEmpty(),
                    verifyMessage = verify?.stringOrNull("verify_message").orEmpty(),
                    reviewQuestions = (verify?.get("review_qa_list") as? JsonArray)?.mapNotNull { qa ->
                        (qa as? JsonObject)?.let {
                            QqReviewQuestion(
                                question = it.stringOrNull("question").orEmpty(),
                                answer = it.stringOrNull("answer").orEmpty(),
                            )
                        }
                    }.orEmpty(),
                    isBot = obj.stringOrNull("bot") == "true",
                )
            }
        }.orEmpty()
        return QqJoinRequestPage(items = items, nextCursor = response.stringOrNull("next_cursor").orEmpty())
    }

    override suspend fun blacklist(
        botId: Long,
        groupId: Long,
        add: Boolean,
        userIds: List<Long>,
    ): List<Long> {
        require(userIds.isNotEmpty()) { "成员列表不能为空" }
        require(userIds.size <= MAX_BATCH) { "单次最多操作 $MAX_BATCH 个成员，当前 ${userIds.size}" }
        val (api, openId) = resolve(botId, groupId) ?: return userIds
        val openIds = userIds.mapNotNull { mapper.openIdOf(botId, it) }
        val response = api.updateMemberBlacklist(
            openId,
            buildJsonObject {
                put("op", if (add) "add" else "del")
                put(
                    "member_openids",
                    buildJsonArray { openIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } },
                )
            },
        )
        val failed = (response["fail_openids"] as? JsonArray)?.mapNotNull { element ->
            val openIdValue = element.toString().trim('"')
            mapper.userIdOf(botId, openIdValue)
        }.orEmpty()
        if (failed.isNotEmpty()) {
            logger.info("群 {} 黑名单操作部分失败：{}", groupId, failed)
        }
        return failed
    }

    override suspend fun botState(botId: Long, groupId: Long): QqGroupBotState? {
        val (api, openId) = resolve(botId, groupId) ?: return null
        val response = api.botState(openId)
        return QqGroupBotState(
            memberOpenId = response.stringOrNull("member_openid").orEmpty(),
            joinedAt = parseMillis(response.stringOrNull("joined_at")),
            allowProactiveMsg = response.stringOrNull("allow_proactive_msg") == "true",
            recvMsgSetting = response.stringOrNull("recv_msg_setting").orEmpty(),
            memberRole = response.stringOrNull("member_role").orEmpty(),
        )
    }

    private suspend fun resolve(botId: Long, groupId: Long): Pair<QqOpenApi, String>? {
        val client = adapter.clientOf(botId) ?: return null
        val openId = mapper.groupOpenIdOf(botId, groupId) ?: return null
        return client.openApi() to openId
    }

    private fun parseMillis(raw: String?): Long {
        if (raw.isNullOrEmpty()) return 0L
        return runCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrDefault(0L)
    }

    private fun rfc3339(epochMillis: Long): String =
        java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private companion object {
        private const val MAX_BATCH = 20
    }
}
