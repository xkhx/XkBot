package top.zoyn.xkbot.api.permission

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message

/**
 * 事件 → 权限主体 / 上下文的统一构造。
 *
 * 这是「插件侧群作用域授权失效」的修复点：主体必须带群号与身份，上下文必须带 `qq-group`/`qq-role`。
 */
class MessageEventPermissionsTest {

    private val bot = object : Bot {
        override val id: Long = 1661492751L
        override val platform: String = "onebot11"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt =
                MessageReceipt()

            override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt =
                MessageReceipt()
        }
    }

    private fun groupEvent(role: String? = null) = GroupMessageEvent(
        bot = bot,
        groupId = 970509047L,
        senderId = 10001L,
        senderNickname = "小明",
        message = Message.text("hi"),
        messageId = "m1",
        senderRole = role,
    )

    private fun privateEvent() = PrivateMessageEvent(
        bot = bot,
        senderId = 10001L,
        senderNickname = "小明",
        message = Message.text("hi"),
        messageId = "m2",
    )

    @Test
    fun `群消息主体带群号与身份`() {
        val subject = groupEvent(role = "admin").permissionSubject()
        assertTrue(subject is GroupMemberSubject)
        subject as GroupMemberSubject
        assertEquals(970509047L, subject.groupId)
        assertEquals(10001L, subject.userId)
        assertEquals(GroupRole.ADMIN, subject.role)
    }

    @Test
    fun `身份缺失或无法识别时按 UNKNOWN`() {
        assertEquals(GroupRole.UNKNOWN, groupEvent(role = null).permissionSubject().let {
            (it as GroupMemberSubject).role
        })
        assertEquals(GroupRole.UNKNOWN, groupEvent(role = "weird").permissionSubject().let {
            (it as GroupMemberSubject).role
        })
    }

    @Test
    fun `私聊主体是 UserSubject`() {
        val subject = privateEvent().permissionSubject()
        assertTrue(subject is UserSubject)
        assertEquals(10001L, subject.userId)
    }

    @Test
    fun `群消息上下文含 qq-group 与 qq-role`() {
        val map = groupEvent(role = "owner").permissionContext().toMap()
        assertEquals("970509047", map[PermissionContextKeys.QQ_GROUP])
        assertEquals("owner", map[PermissionContextKeys.QQ_ROLE])
        assertEquals("1661492751", map[PermissionContextKeys.BOT])
    }

    @Test
    fun `身份未知时不写 qq-role 私聊不带 qq-group`() {
        val groupMap = groupEvent(role = null).permissionContext().toMap()
        assertEquals("970509047", groupMap[PermissionContextKeys.QQ_GROUP])
        assertFalse(groupMap.containsKey(PermissionContextKeys.QQ_ROLE))

        val privateMap = privateEvent().permissionContext().toMap()
        assertFalse(privateMap.containsKey(PermissionContextKeys.QQ_GROUP))
    }

    @Test
    fun `调用方上下文覆盖事件默认值`() {
        val merged = groupEvent(role = "member")
            .mergedPermissionContext(ContextSet.EMPTY.with(PermissionContextKeys.QQ_GROUP, "456"))
            .toMap()
        assertEquals("456", merged[PermissionContextKeys.QQ_GROUP], "调用方同 key 应覆盖")
        assertEquals("member", merged[PermissionContextKeys.QQ_ROLE])
    }
}
