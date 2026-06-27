package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.event.BotLifecycleEvent
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.FriendAddEvent
import top.zoyn.xkbot.api.event.FriendRequestEvent
import top.zoyn.xkbot.api.event.GroupAdminChangeEvent
import top.zoyn.xkbot.api.event.GroupDecreaseEvent
import top.zoyn.xkbot.api.event.GroupHonorEvent
import top.zoyn.xkbot.api.event.GroupIncreaseEvent
import top.zoyn.xkbot.api.event.GroupLuckyKingEvent
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupMessageRecallEvent
import top.zoyn.xkbot.api.event.GroupMuteEvent
import top.zoyn.xkbot.api.event.GroupPokeEvent
import top.zoyn.xkbot.api.event.GroupRequestEvent
import top.zoyn.xkbot.api.event.GroupUploadEvent
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageRecallEvent
import top.zoyn.xkbot.api.message.Message

/**
 * 验证 [OneBotEventDispatcher] 把各种 OneBot 上行 JSON 转成正确事件类型。
 *
 * 不启 ws，直接把 JSON 喂给 dispatcher，[RecordingEventBus] 收集发布到 EventBus 的事件。
 */
class OneBotEventDispatcherTest {

    private val bot: Bot = TestBot()
    private val bus = RecordingEventBus()
    private val dispatcher = OneBotEventDispatcher(bot, bus)
    private val json = Json { ignoreUnknownKeys = true }

    private fun feed(raw: String) = runBlocking { dispatcher.dispatch(json.parseToJsonElement(raw)) }

    // ---------------- 消息（保留现有覆盖）----------------

    @Test
    fun groupMessageEventPublished() {
        feed(
            """
            {"post_type":"message","message_type":"group","group_id":1,"user_id":2,
             "message_id":"m","sender":{"nickname":"alice"},"message":"hi"}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupMessageEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.senderId)
        assertEquals("alice", e.senderNickname)
        assertEquals("m", e.messageId)
    }

    @Test
    fun groupMessageExtendedFieldsPublished() {
        feed(
            """
            {"post_type":"message","message_type":"group","sub_type":"anonymous",
             "group_id":1,"user_id":2,"message_id":"m","raw_message":"hi","font":14,
             "anonymous":{"id":9,"name":"匿名","flag":"anon-flag"},
             "sender":{"nickname":"alice","card":"群名片","sex":"female","age":18,
                       "area":"earth","level":"lv1","role":"admin","title":"头衔"},
             "message":"hi"}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupMessageEvent
        assertEquals("anonymous", e.subType)
        assertEquals("hi", e.rawMessage)
        assertEquals(14, e.font)
        assertEquals("anon-flag", e.anonymous?.flag)
        assertEquals("群名片", e.senderCard)
        assertEquals("female", e.senderSex)
        assertEquals(18, e.senderAge)
        assertEquals("earth", e.senderArea)
        assertEquals("lv1", e.senderLevel)
        assertEquals("admin", e.senderRole)
        assertEquals("头衔", e.senderTitle)
    }

    @Test
    fun privateMessageExtendedFieldsPublished() {
        feed(
            """
            {"post_type":"message","message_type":"private","sub_type":"friend",
             "user_id":2,"message_id":"m","raw_message":"hi","font":12,
             "sender":{"nickname":"bob","sex":"male","age":20},"message":"hi"}
            """.trimIndent()
        )
        val e = bus.captured.single() as PrivateMessageEvent
        assertEquals("friend", e.subType)
        assertEquals("hi", e.rawMessage)
        assertEquals(12, e.font)
        assertEquals("male", e.senderSex)
        assertEquals(20, e.senderAge)
    }

    // ---------------- 通知 ----------------

    @Test
    fun groupUploadEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_upload","group_id":1,"user_id":2,
             "file":{"id":"fid","name":"a.txt","size":123,"busid":456}}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupUploadEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.userId)
        assertEquals("fid", e.file.id)
        assertEquals("a.txt", e.file.name)
        assertEquals(123L, e.file.size)
        assertEquals(456L, e.file.busId)
    }

    @Test
    fun friendAddEvent() {
        feed("""{"post_type":"notice","notice_type":"friend_add","user_id":2}""")
        val e = bus.captured.single() as FriendAddEvent
        assertEquals(2L, e.userId)
    }

    @Test
    fun notifyPokeEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"notify","sub_type":"poke",
             "group_id":1,"user_id":2,"target_id":3}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupPokeEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.userId)
        assertEquals(3L, e.targetId)
    }

    @Test
    fun notifyLuckyKingEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"notify","sub_type":"lucky_king",
             "group_id":1,"user_id":2,"target_id":3}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupLuckyKingEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.userId)
        assertEquals(3L, e.targetId)
    }

    @Test
    fun notifyHonorEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"notify","sub_type":"honor",
             "group_id":1,"user_id":2,"honor_type":"talkative"}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupHonorEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.userId)
        assertEquals(GroupHonorEvent.HonorType.TALKATIVE, e.honorType)
    }

    @Test
    fun groupIncreaseInviteSubtype() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_increase","sub_type":"invite",
             "group_id":1,"user_id":2,"operator_id":3}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupIncreaseEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.userId)
        assertEquals(3L, e.operatorId)
        assertEquals(GroupIncreaseEvent.SubType.INVITE, e.subType)
    }

    @Test
    fun groupDecreaseKickMeSubtype() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_decrease","sub_type":"kick_me",
             "group_id":1,"user_id":2,"operator_id":3}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupDecreaseEvent
        assertEquals(GroupDecreaseEvent.SubType.KICK_ME, e.subType)
    }

    @Test
    fun groupRecallEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_recall",
             "group_id":1,"user_id":2,"operator_id":3,"message_id":"abc"}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupMessageRecallEvent
        assertEquals(1L, e.groupId)
        assertEquals(2L, e.userId)
        assertEquals(3L, e.operatorId)
        assertEquals("abc", e.messageId)
    }

    @Test
    fun groupRecallReusesCachedOriginalMessage() {
        // 先发一条群消息，让 dispatcher 把内容入缓存
        feed(
            """
            {"post_type":"message","message_type":"group","group_id":1,
             "user_id":2,"sender":{"nickname":"alice"},
             "message":"原始内容","message_id":"mid-recall-1"}
            """.trimIndent()
        )
        // 再发撤回事件，断言 originalMessage 被回填
        feed(
            """
            {"post_type":"notice","notice_type":"group_recall",
             "group_id":1,"user_id":2,"operator_id":3,"message_id":"mid-recall-1"}
            """.trimIndent()
        )
        val recall = bus.captured.last() as GroupMessageRecallEvent
        assertEquals("mid-recall-1", recall.messageId)
        assertEquals(Message.text("原始内容"), recall.originalMessage)
    }

    @Test
    fun privateRecallReusesCachedOriginalMessage() {
        feed(
            """
            {"post_type":"message","message_type":"private",
             "user_id":2,"sender":{"nickname":"bob"},
             "message":"私聊原文","message_id":"mid-recall-2"}
            """.trimIndent()
        )
        feed(
            """
            {"post_type":"notice","notice_type":"friend_recall",
             "user_id":2,"message_id":"mid-recall-2"}
            """.trimIndent()
        )
        val recall = bus.captured.last() as PrivateMessageRecallEvent
        assertEquals("mid-recall-2", recall.messageId)
        assertEquals(Message.text("私聊原文"), recall.originalMessage)
    }

    @Test
    fun groupRecallWithoutCacheReturnsNullOriginal() {
        // 直接撤回，缓存里没有这个 messageId
        feed(
            """
            {"post_type":"notice","notice_type":"group_recall",
             "group_id":1,"user_id":2,"operator_id":3,"message_id":"never-cached"}
            """.trimIndent()
        )
        val recall = bus.captured.last() as GroupMessageRecallEvent
        assertEquals("never-cached", recall.messageId)
        org.junit.jupiter.api.Assertions.assertNull(recall.originalMessage)
    }

    @Test
    fun friendRecallEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"friend_recall","user_id":2,"message_id":"abc"}
            """.trimIndent()
        )
        val e = bus.captured.single() as PrivateMessageRecallEvent
        assertEquals(2L, e.userId)
        assertEquals("abc", e.messageId)
    }

    @Test
    fun groupBanEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_ban","sub_type":"ban","group_id":1,
             "user_id":2,"operator_id":3,"duration":600}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupMuteEvent
        assertEquals(600L, e.durationSeconds)
        assertEquals(GroupMuteEvent.SubType.BAN, e.subType)
    }

    @Test
    fun groupLiftBanEvent() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_ban","sub_type":"lift_ban","group_id":1,
             "user_id":2,"operator_id":3,"duration":0}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupMuteEvent
        assertEquals(0L, e.durationSeconds)
        assertEquals(GroupMuteEvent.SubType.LIFT_BAN, e.subType)
    }

    @Test
    fun groupAdminSetSubtype() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_admin","sub_type":"set",
             "group_id":1,"user_id":2}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupAdminChangeEvent
        assertEquals(GroupAdminChangeEvent.SubType.SET, e.subType)
    }

    @Test
    fun unknownNoticeSubtypeFallsBackToUnknown() {
        feed(
            """
            {"post_type":"notice","notice_type":"group_increase","sub_type":"weird_value",
             "group_id":1,"user_id":2,"operator_id":3}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupIncreaseEvent
        assertEquals(GroupIncreaseEvent.SubType.UNKNOWN, e.subType)
    }

    @Test
    fun unknownNoticeTypeIgnored() {
        feed(
            """
            {"post_type":"notice","notice_type":"some_new_thing","group_id":1}
            """.trimIndent()
        )
        assertTrue(bus.captured.isEmpty())
    }

    // ---------------- 请求 ----------------

    @Test
    fun friendRequestEvent() {
        feed(
            """
            {"post_type":"request","request_type":"friend","user_id":2,
             "comment":"加个好友","flag":"abc"}
            """.trimIndent()
        )
        val e = bus.captured.single() as FriendRequestEvent
        assertEquals(2L, e.userId)
        assertEquals("加个好友", e.comment)
        assertEquals("abc", e.flag)
    }

    @Test
    fun groupRequestInviteSubtype() {
        feed(
            """
            {"post_type":"request","request_type":"group","sub_type":"invite",
             "group_id":1,"user_id":2,"comment":"邀请","flag":"xyz"}
            """.trimIndent()
        )
        val e = bus.captured.single() as GroupRequestEvent
        assertEquals(GroupRequestEvent.SubType.INVITE, e.subType)
        assertEquals("xyz", e.flag)
    }

    // ---------------- 元事件 ----------------

    @Test
    fun heartbeatNotPublished() {
        feed(
            """
            {"post_type":"meta_event","meta_event_type":"heartbeat","interval":5000}
            """.trimIndent()
        )
        assertTrue(bus.captured.isEmpty(), "心跳不应该发到 EventBus")
    }

    @Test
    fun lifecycleConnectPublished() {
        feed(
            """
            {"post_type":"meta_event","meta_event_type":"lifecycle","sub_type":"connect"}
            """.trimIndent()
        )
        val e = bus.captured.single()
        assertInstanceOf(BotLifecycleEvent::class.java, e)
        assertEquals(BotLifecycleEvent.SubType.CONNECT, (e as BotLifecycleEvent).subType)
    }

    // ---------------- 测试用 stub ----------------

    private class TestBot : Bot {
        override val id: Long = 0L
        override val platform: String = "test"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt = MessageReceipt(null)
            override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt = MessageReceipt(null)
        }
    }

    /** 简单的 [EventBus] stub：只记录所有 publish 的事件，不分派给监听器。 */
    private class RecordingEventBus : EventBus {
        val captured: MutableList<Event> = mutableListOf()
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { /* noop */ }

        override suspend fun publish(event: Event) {
            captured += event
        }
    }
}
