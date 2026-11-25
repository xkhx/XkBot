package top.zoyn.xkbot.app.history

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.history.CoverageKind

/**
 * 官方 Bot 覆盖范围判定：只看平台给出的 recv_msg_setting，不从"收到过非 @ 消息"反推。
 */
class QqCoverageMapperTest {

    @Test
    fun `全量群消息才是 FULL`() {
        assertEquals(CoverageKind.FULL, coverageKindOfRecvMsgSetting("all"))
        assertEquals(CoverageKind.FULL, coverageKindOfRecvMsgSetting("ALL"))
        assertEquals(CoverageKind.FULL, coverageKindOfRecvMsgSetting(" all "))
    }

    @Test
    fun `只收 @机器人 记为 MENTION_ONLY`() {
        assertEquals(CoverageKind.MENTION_ONLY, coverageKindOfRecvMsgSetting("only_mention"))
    }

    @Test
    fun `@机器人 及上下文不足以断言完整`() {
        assertEquals(CoverageKind.OBSERVED_ONLY, coverageKindOfRecvMsgSetting("mention_and_context"))
    }

    @Test
    fun `缺失或未知设置一律 UNKNOWN 不猜 FULL`() {
        assertEquals(CoverageKind.UNKNOWN, coverageKindOfRecvMsgSetting(null))
        assertEquals(CoverageKind.UNKNOWN, coverageKindOfRecvMsgSetting(""))
        assertEquals(CoverageKind.UNKNOWN, coverageKindOfRecvMsgSetting("something_new"))
    }
}
