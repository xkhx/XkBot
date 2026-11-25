package top.zoyn.xkbot.protocol.qqbot

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqPlatform
import top.zoyn.xkbot.api.qqbot.QqOfficialIds

/**
 * 锁定聊天流水的日志格式。
 *
 * 用户要求官方 Bot 与 OneBot 的 Chat 日志统一为同一形状：
 * `[OneBot][Group:gid] 昵称(id): 内容` → `[QQ官方][Group:gid] 昵称(id): 内容`。
 * 这条测试直接读 logback 事件，防止后续重构把格式改掉。
 */
class QqChatLogFormatTest {

    private val appId = "102030405"

    private class NoopBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { }

        override suspend fun publish(event: Event) = Unit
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

    private fun dispatcher(): Pair<QqEventDispatcher, QqBotClient> {
        val mapper = QqIdMapper(Store())
        val profile = QqBotProfile(id = "p", name = "测试", appId = appId, clientSecret = "s")
        val http = HttpClient()
        val client = QqBotClient(profile, QqOpenApi(QqAuth(appId, "s", http), http), mapper)
        val bot = object : Bot {
            override val id: Long = appId.toLong()
            override val platform: String = QqPlatform.PLATFORM
            override val client: BotClient = client
        }
        return QqEventDispatcher(profile, bot, client, mapper, NoopBus()) to client
    }

    @Test
    fun `群消息写入 Chat logger 的格式与 OneBot 一致`() {
        val chat = LoggerFactory.getLogger("Chat") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        chat.addAppender(appender)
        try {
            val (dispatcher, _) = dispatcher()
            val payload = Json.parseToJsonElement(
                """{"id":"M1","group_openid":"G1","content":" /help ",
                   "author":{"member_openid":"U1","username":"小明"}}""",
            ).jsonObject

            runBlocking { dispatcher.dispatch("GROUP_AT_MESSAGE_CREATE", null, payload) }

            val line = appender.list.single { it.level == Level.INFO && it.loggerName == "Chat" }.formattedMessage
            assertEquals("[QQ官方][Group:${QqPlatform.GROUP_ID_BASE}] 小明(${QqPlatform.USER_ID_BASE}): /help", line)
        } finally {
            chat.detachAppender(appender)
        }
    }

    @Test
    fun `单聊消息使用 Private 前缀`() {
        val chat = LoggerFactory.getLogger("Chat") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        chat.addAppender(appender)
        try {
            val (dispatcher, _) = dispatcher()
            val payload = Json.parseToJsonElement(
                """{"id":"M2","content":"你好","author":{"user_openid":"U2"}}""",
            ).jsonObject

            runBlocking { dispatcher.dispatch("C2C_MESSAGE_CREATE", null, payload) }

            val line = appender.list.single { it.loggerName == "Chat" }.formattedMessage
            assertTrue(line.startsWith("[QQ官方][Private] "), "实际: $line")
            assertTrue(line.endsWith(": 你好"), "实际: $line")
        } finally {
            chat.detachAppender(appender)
        }
    }

    @Test
    fun `非 Chat 日志不带聊天前缀`() {
        // 防止误把普通运行日志塞进 Chat logger
        val chat = LoggerFactory.getLogger("Chat") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        chat.addAppender(appender)
        try {
            val (dispatcher, _) = dispatcher()
            val payload = Json.parseToJsonElement(
                """{"id":"M3","group_openid":"G1","content":"x","author":{"member_openid":"U1"}}""",
            ).jsonObject
            runBlocking { dispatcher.dispatch("GROUP_ADD_ROBOT", "EV1", payload) }

            assertTrue(appender.list.none { it.formattedMessage.contains("QQ官方") })
        } finally {
            chat.detachAppender(appender)
        }
    }
}
