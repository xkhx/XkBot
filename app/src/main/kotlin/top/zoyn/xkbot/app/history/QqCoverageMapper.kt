package top.zoyn.xkbot.app.history

import top.zoyn.xkbot.api.history.CoverageKind

/**
 * 官方 Bot 群接收设置 → 历史覆盖范围。
 *
 * 平台在 `bot_state` 里用 `recv_msg_setting` 表达机器人能看到哪些群消息：
 * - `all`：全量群消息，能看到群里所有消息 → [CoverageKind.FULL]
 * - `only_mention`：只收 @机器人 的消息 → [CoverageKind.MENTION_ONLY]
 * - `mention_and_context`：@机器人 及其上下文，会夹带少量非 @ 消息，但无法断言完整
 *   → [CoverageKind.OBSERVED_ONLY]
 * - 其他/缺失：无法判断 → [CoverageKind.UNKNOWN]
 *
 * 判定只用平台明确给出的设置，**不**根据"是否收到过非 @ 消息"反推。
 */
internal fun coverageKindOfRecvMsgSetting(recvMsgSetting: String?): CoverageKind =
    when (recvMsgSetting?.trim()?.lowercase()) {
        "all" -> CoverageKind.FULL
        "only_mention" -> CoverageKind.MENTION_ONLY
        "mention_and_context" -> CoverageKind.OBSERVED_ONLY
        else -> CoverageKind.UNKNOWN
    }
