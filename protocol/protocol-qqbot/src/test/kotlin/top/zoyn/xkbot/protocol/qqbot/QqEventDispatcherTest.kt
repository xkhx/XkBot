package top.zoyn.xkbot.protocol.qqbot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupRequestEvent
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.qqbot.QqGroupJoinRequestEvent
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqPlatform

/** 只做记录的事件总线。 */
private class RecordingEventBus : EventBus {
    val events = mutableListOf<Event>()

    override fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration = ListenerRegistration { }

    override suspend fun publish(event: Event) {
        events += event
    }
}

private class Store : QqIdStore {
    val records = mutableListOf<QqIdRecord>()
    override suspend fun get(appId: String, kind: QqIdKind, openId: String): QqIdRecord? =
        records.firstOrNull { it.appId == appId && it.kind == kind && it.openId == openId }

    override suspend fun getByMappedId(appId: String, kind: QqIdKind, mappedId: Long): QqIdRecord? =
        records.firstOrNull { it.appId == appId && it.kind == kind && it.mappedId == mappedId }

    override suspend fun upsert(
        appId: String,
        kind: QqIdKind,
        openId: String,
        unionOpenId: String?,
        nickname: String?,
    ): QqIdRecord {
        get(appId, kind, openId)?.let { return it }
        val base = if (kind == QqIdKind.USER) QqPlatform.USER_ID_BASE else QqPlatform.GROUP_ID_BASE
        val record = QqIdRecord(appId, kind, openId, base + records.count { it.kind == kind }, unionOpenId, nickname, 1, 1)
        records += record
        return record
    }

    override suspend fun list(appId: String, kind: QqIdKind, limit: Int): List<QqIdRecord> =
        records.filter { it.appId == appId && it.kind == kind }
}

class QqEventDispatcherTest {

    private val appId = "102030405"
    private val json = Json { ignoreUnknownKeys = true }

    private fun dispatcher(store: Store = Store()): Pair<QqEventDispatcher, RecordingEventBus> {
        val mapper = QqIdMapper(store)
        val bus = RecordingEventBus()
        val profile = QqBotProfile(id = "p", name = "测试", appId = appId, clientSecret = "s")
        val client = QqBotClient(profile, QqOpenApi(QqAuth(appId, "s", io.ktor.client.HttpClient()), io.ktor.client.HttpClient()), mapper)
        val bot = object : Bot {
            override val id: Long = appId.toLong()
            override val platform: String = QqPlatform.PLATFORM
            override val client: BotClient = client
        }
        return QqEventDispatcher(profile, bot, client, mapper, bus) to bus
    }

    private fun payload(text: String) = json.parseToJsonElement(text).jsonObject

    @Test
    fun `群 at 消息映射为 GroupMessageEvent 且 openid 换成数字 ID`() = runBlocking {
        val (dispatcher, bus) = dispatcher()
        dispatcher.dispatch(
            "GROUP_AT_MESSAGE_CREATE",
            "EV1",
            payload(
                """
                {"id":"M1","group_openid":"G1","content":" /help ",
                 "author":{"member_openid":"U1","username":"小明","member_role":"admin"}}
                """.trimIndent(),
            ),
        )

        val event = bus.events.filterIsInstance<GroupMessageEvent>().single()
        assertEquals(QqPlatform.GROUP_ID_BASE, event.groupId)
        assertEquals(QqPlatform.USER_ID_BASE, event.senderId)
        assertEquals("小明", event.senderNickname)
        assertEquals("admin", event.senderRole)
        assertEquals("normal", event.subType)
        assertEquals("/help", event.message.contentToString())
    }

    @Test
    fun `同一条消息重复推送只分发一次`() = runBlocking {
        val (dispatcher, bus) = dispatcher()
        val data = payload("""{"id":"M1","group_openid":"G1","content":"hi","author":{"member_openid":"U1"}}""")

        dispatcher.dispatch("GROUP_AT_MESSAGE_CREATE", null, data)
        dispatcher.dispatch("GROUP_AT_MESSAGE_CREATE", null, data)

        assertEquals(1, bus.events.filterIsInstance<GroupMessageEvent>().size)
    }

    @Test
    fun `全量模式的非 at 消息标记为 all_message`() = runBlocking {
        val (dispatcher, bus) = dispatcher()
        dispatcher.dispatch(
            "GROUP_MESSAGE_CREATE",
            null,
            payload("""{"id":"M2","group_openid":"G1","content":"随便聊聊","author":{"member_openid":"U1"}}"""),
        )

        val event = bus.events.filterIsInstance<GroupMessageEvent>().single()
        assertEquals("all_message", event.subType)
    }

    @Test
    fun `正文里的 at 占位符转成 At 段`() = runBlocking {
        val (dispatcher, bus) = dispatcher()
        dispatcher.dispatch(
            "GROUP_MESSAGE_CREATE",
            null,
            payload(
                """{"id":"M3","group_openid":"G1","content":"hi <@U2> and <@all>","author":{"member_openid":"U1"}}""",
            ),
        )

        val segments = bus.events.filterIsInstance<GroupMessageEvent>().single().message.segments
        assertTrue(segments.any { it is MessageSegment.At && !it.all })
        assertTrue(segments.any { it is MessageSegment.At && it.all })
    }

    @Test
    fun `入群申请同时发布完整事件与可处理的 GroupRequestEvent`() = runBlocking {
        val (dispatcher, bus) = dispatcher()
        dispatcher.dispatch(
            "GROUP_JOIN_REQUEST",
            null,
            payload(
                """
                {"group_openid":"G1","member_openid":"U1","join_request_id":"JR1","username":"小明",
                 "apply_source":"self_apply","risk_tips":"","verify_info":{"method":"verify_message","verify_message":"几款看看"}}
                """.trimIndent(),
            ),
        )

        val full = bus.events.filterIsInstance<QqGroupJoinRequestEvent>().single()
        assertEquals("几款看看", full.verifyMessage)
        assertEquals("小明", full.nickname)

        val request = bus.events.filterIsInstance<GroupRequestEvent>().single()
        assertEquals(GroupRequestEvent.SubType.ADD, request.subType)
        assertEquals("几款看看", request.comment)

        val flag = QqRequestFlag.decode(request.flag)
        assertNotNull(flag)
        assertEquals("G1", flag!!.groupOpenId)
        assertEquals("U1", flag.memberOpenId)
        assertEquals("JR1", flag.joinRequestId)
    }

    @Test
    fun `自动审批通过的申请只发布自动通过事件`() = runBlocking {
        val (dispatcher, bus) = dispatcher()
        dispatcher.dispatch(
            "GROUP_JOIN_REQUEST",
            null,
            payload(
                """
                {"group_openid":"G1","member_openid":"U1","join_request_id":"JR2",
                 "auto_approved":{"strategy_id":"st_1"}}
                """.trimIndent(),
            ),
        )

        assertTrue(bus.events.none { it is GroupRequestEvent })
        assertEquals(1, bus.events.count { it is top.zoyn.xkbot.api.qqbot.QqJoinAutoApprovedEvent })
    }

    @Test
    fun `flag 编解码可往返`() {
        val flag = QqRequestFlag.encode("G1", "U1", "JR1")
        val decoded = QqRequestFlag.decode(flag)!!
        assertEquals("G1", decoded.groupOpenId)
        assertEquals("U1", decoded.memberOpenId)
        assertEquals("JR1", decoded.joinRequestId)
        assertEquals(null, QqRequestFlag.decode("not-a-flag"))
    }
}
