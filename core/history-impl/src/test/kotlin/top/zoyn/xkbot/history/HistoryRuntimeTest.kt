package top.zoyn.xkbot.history

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupMessageRecallEvent
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.ConversationType
import top.zoyn.xkbot.api.history.CoverageKind
import top.zoyn.xkbot.api.history.HistoryException
import top.zoyn.xkbot.api.history.HistoryOrder
import top.zoyn.xkbot.api.history.HistoryQuery
import top.zoyn.xkbot.api.history.HistoryState
import top.zoyn.xkbot.api.history.MessageDirection
import top.zoyn.xkbot.api.history.MessageKey
import top.zoyn.xkbot.api.message.message
import java.util.UUID

/**
 * 历史服务在真实 H2 上的端到端验证：迁移、会话开关、写入、查询、去重、撤回、禁用态。
 */
class HistoryRuntimeTest {

    private lateinit var dataSource: HikariDataSource
    private lateinit var scope: CoroutineScope
    private lateinit var runtime: HistoryRuntime

    private val key = ConversationKey("onebot11", 10001L, ConversationType.GROUP, "914085636")

    private val bot = object : Bot {
        override val id: Long = 10001L
        override val platform: String = "onebot11"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(
                userId: Long,
                message: top.zoyn.xkbot.api.message.Message,
            ): top.zoyn.xkbot.api.bot.MessageReceipt = top.zoyn.xkbot.api.bot.MessageReceipt()

            override suspend fun sendGroupMessage(
                groupId: Long,
                message: top.zoyn.xkbot.api.message.Message,
            ): top.zoyn.xkbot.api.bot.MessageReceipt = top.zoyn.xkbot.api.bot.MessageReceipt()
        }
    }

    @BeforeEach
    fun setUp() {
        val name = "history_${UUID.randomUUID().toString().replace("-", "")}"
        dataSource = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            },
        )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        runtime = HistoryRuntime(
            dataSource = dataSource,
            settings = HistorySettings(),
            scope = scope,
            driver = "h2",
            coverageProvider = { CoverageKind.FULL },
        )
        runtime.start()
    }

    @AfterEach
    fun tearDown() {
        runBlocking { runtime.stop() }
        scope.cancel()
        dataSource.close()
    }

    private fun event(messageId: String, text: String, senderId: Long = 42L) = GroupMessageEvent(
        bot = bot,
        groupId = 914085636L,
        senderId = senderId,
        senderNickname = "小明",
        message = message { text(text) },
        messageId = messageId,
    )

    @Test
    fun `未启用采集的会话不写入 启用后可查询`() = runBlocking {
        val recorder = requireNotNull(runtime.recorder)

        // 未启用：写入应被忽略
        recorder.onGroupMessage(event("m1", "第一条"))
        assertTrue(page().items.isEmpty(), "未启用采集时不应写入")

        runtime.setScopeEnabled(key, true)
        recorder.onGroupMessage(event("m2", "第二条"))

        val page = page()
        assertEquals(1, page.items.size)
        assertEquals("第二条", page.items.first().text)
        assertEquals(MessageDirection.INBOUND, page.items.first().direction)
        assertEquals(CoverageKind.FULL, page.coverage.kind)
    }

    @Test
    fun `重复推送同一条消息 ID 只保留一条`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)

        recorder.onGroupMessage(event("dup", "重复"))
        recorder.onGroupMessage(event("dup", "重复"))

        assertEquals(1, page().items.size)
    }

    @Test
    fun `撤回只打标记 正文保留 且与采集开关解耦`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)
        recorder.onGroupMessage(event("r1", "要撤回的内容"))
        assertEquals(1, page().items.size)

        // 关闭采集后再收到撤回，仍应打上标记（撤回不等于删除，正文保留）
        runtime.setScopeEnabled(key, false)
        recorder.onGroupRecall(
            GroupMessageRecallEvent(
                bot = bot,
                groupId = 914085636L,
                userId = 42L,
                operatorId = 42L,
                messageId = "r1",
            ),
        )

        val recalled = runtime.service.get(MessageKey(key, "r1"))
        assertNotNull(recalled)
        assertTrue(recalled!!.recalled)
        assertEquals("要撤回的内容", recalled.text)
        assertTrue(recalled.message.segments.isNotEmpty())
    }

    @Test
    fun `快照限定上界 后续新消息不进入旧快照分页`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)
        recorder.onGroupMessage(event("s1", "旧消息"))

        val snapshot = runtime.service.snapshot(key)
        recorder.onGroupMessage(event("s2", "新消息"))

        val firstPage = runtime.service.query(HistoryQuery(scope = key, snapshot = snapshot))
        assertEquals(listOf("旧消息"), firstPage.items.map { it.text })
    }

    @Test
    fun `统计忽略分页并统计整个过滤结果`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)
        repeat(5) { recorder.onGroupMessage(event("c$it", "消息$it", senderId = 1L)) }
        recorder.onGroupMessage(event("c9", "另一个人", senderId = 2L))

        val stats = runtime.service.statistics(HistoryQuery(scope = key, limit = 1))
        assertEquals(6, page().items.size)
        assertEquals(6L, stats.count)
        assertEquals(2L, stats.participantCount)
    }

    @Test
    fun `关键词查询与降序`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)
        recorder.onGroupMessage(event("k1", "今天天气不错"))
        recorder.onGroupMessage(event("k2", "明天要下雨"))

        val ascending = runtime.service.query(
            HistoryQuery(
                scope = key,
                keyword = "天气",
                fromInclusive = System.currentTimeMillis() - 3_600_000L,
                limit = 10,
            ),
        )
        assertEquals(1, ascending.items.size)

        val descending = runtime.service.query(
            HistoryQuery(scope = key, order = HistoryOrder.DESC, limit = 10),
        )
        assertEquals(2, descending.items.size)
    }

    @Test
    fun `关闭采集后仍可读取已有历史`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        requireNotNull(runtime.recorder).onGroupMessage(event("p1", "历史"))
        runtime.setScopeEnabled(key, false)

        assertEquals(1, page().items.size)
        val status = runtime.service.status(key)
        assertEquals(HistoryState.AVAILABLE, status.state)
        assertEquals(false, status.collecting)
    }

    @Test
    fun `全局关闭时查询抛禁用异常 状态为 DISABLED`() = runBlocking {
        val name = "history_off_${UUID.randomUUID().toString().replace("-", "")}"
        val ds = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
                driverClassName = "org.h2.Driver"
            },
        )
        val offScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val offRuntime = HistoryRuntime(
            dataSource = ds,
            settings = HistorySettings(enabled = false),
            scope = offScope,
            driver = "h2",
        )
        try {
            offRuntime.start()
            assertNull(offRuntime.recorder)
            assertEquals(HistoryState.DISABLED, offRuntime.service.status(key).state)
            assertThrows(HistoryException.Disabled::class.java) {
                runBlocking { offRuntime.service.query(HistoryQuery(scope = key)) }
            }
        } finally {
            runBlocking { offRuntime.stop() }
            offScope.cancel()
            ds.close()
        }
    }

    @Test
    fun `非 H2 后端在启用时明确报错`() {
        val runtimeMySql = HistoryRuntime(
            dataSource = dataSource,
            settings = HistorySettings(),
            scope = scope,
            driver = "mysql",
        )
        val error = assertThrows(IllegalStateException::class.java) { runtimeMySql.start() }
        assertTrue(error.message!!.contains("仅支持 H2"))
    }

    /** 关键词检索必须带时间窗：CLOB 无法走索引，不设窗口就等于允许全表扫。 */
    @Test
    fun `关键词检索缺时间窗或窗口过大都被拒绝`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        requireNotNull(runtime.recorder).onGroupMessage(event("k1", "报名名单"))

        val noWindow = assertThrows(HistoryException.InvalidQuery::class.java) {
            runBlocking { runtime.service.query(HistoryQuery(scope = key, keyword = "报名")) }
        }
        assertTrue(noWindow.message!!.contains("fromInclusive"))

        val tooWide = assertThrows(HistoryException.InvalidQuery::class.java) {
            runBlocking {
                runtime.service.query(
                    HistoryQuery(
                        scope = key,
                        keyword = "报名",
                        fromInclusive = System.currentTimeMillis() - 400L * 24 * 60 * 60 * 1000,
                    ),
                )
            }
        }
        assertTrue(tooWide.message!!.contains("超过上限"))
    }

    private suspend fun page() = runtime.service.query(HistoryQuery(scope = key, limit = 50))

    /** 线上事故回归：含自定义段（未识别段）的消息曾因多态判别键冲突导致整批写入失败。 */
    @Test
    fun `含自定义段的消息也能入库`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)
        val message = top.zoyn.xkbot.api.message.Message(
            listOf(
                top.zoyn.xkbot.api.message.MessageSegment.Text("看这个"),
                top.zoyn.xkbot.api.message.MessageSegment.Custom("json", mapOf("data" to "{\"a\":1}")),
            ),
        )
        recorder.onGroupMessage(
            GroupMessageEvent(
                bot = bot,
                groupId = 914085636L,
                senderId = 42L,
                senderNickname = "小明",
                message = message,
                messageId = "c1",
            ),
        )

        val item = page().items.single()
        assertEquals(message, item.message)
        val custom = item.message.segments.filterIsInstance<top.zoyn.xkbot.api.message.MessageSegment.Custom>().single()
        assertEquals("json", custom.type)
    }


    /** 复现线上事故：库里已经有框架的数据表，Flyway 的 baselineOnMigrate 会打基线并跳过 V1。 */
    @Test
    fun `库中已有其它表时 历史表照样建起来`() = runBlocking {
        withFreshRuntime(preSql = listOf("CREATE TABLE qqbot_id_map (app_id VARCHAR(64))")) { rt ->
            rt.setScopeEnabled(key, true)
            requireNotNull(rt.recorder).onGroupMessage(event("n1", "非空 schema 也要能建表"))
            assertEquals(1, rt.service.query(HistoryQuery(scope = key, limit = 10)).items.size)
        }
    }

    /** 已经被错误基线跳过 V1 的库：启动时应自愈（重置迁移记录后重新建表）。 */
    @Test
    fun `已存在空的迁移记录表时 启动会自愈并补建历史表`() = runBlocking {
        withFreshRuntime(
            preSql = listOf(
                "CREATE TABLE qqbot_id_map (app_id VARCHAR(64))",
                "CREATE TABLE xkbot_history_schema_history (installed_rank INT)",
            ),
        ) { rt ->
            rt.setScopeEnabled(key, true)
            requireNotNull(rt.recorder).onGroupMessage(event("h1", "自愈后仍可写入"))
            assertEquals(1, rt.service.query(HistoryQuery(scope = key, limit = 10)).items.size)
        }
    }

    private suspend fun withFreshRuntime(preSql: List<String>, block: suspend (HistoryRuntime) -> Unit) {
        val name = "history_${UUID.randomUUID().toString().replace("-", "")}"
        val ds = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
            },
        )
        preSql.forEach { sql -> ds.connection.use { c -> c.createStatement().use { it.execute(sql) } } }
        val freshScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val freshRuntime = HistoryRuntime(ds, HistorySettings(), freshScope, "h2")
        try {
            freshRuntime.start()
            block(freshRuntime)
        } finally {
            runBlocking { freshRuntime.stop() }
            freshScope.cancel()
            ds.close()
        }
    }

    private fun sent(
        messageId: String?,
        text: String,
        status: top.zoyn.xkbot.api.bot.SendResultStatus,
        chunkIndex: Int = 0,
        chunkTotal: Int = 1,
    ) = top.zoyn.xkbot.api.bot.SentMessage(
        platform = "onebot11",
        botId = 10001L,
        conversationType = "group",
        conversationId = "914085636",
        message = message { text(text) },
        messageId = messageId,
        chunkIndex = chunkIndex,
        chunkTotal = chunkTotal,
        confirmedAt = System.currentTimeMillis(),
        status = status,
        action = "send_group_msg",
    )

    @Test
    fun `出站确认与平台回传同一消息 只留一条且方向为出站`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)

        recorder.onSent(sent("o1", "机器人说的", top.zoyn.xkbot.api.bot.SendResultStatus.CONFIRMED))
        // 平台把机器人自己的消息回传成入站事件（先后顺序可能颠倒），靠消息键合并
        recorder.onGroupMessage(event("o1", "机器人说的"))

        val items = page().items
        assertEquals(1, items.size)
        assertEquals(MessageDirection.OUTBOUND, items.single().direction)
    }

    @Test
    fun `超时或失败的发送不写入历史`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)

        recorder.onSent(sent(null, "超时那条", top.zoyn.xkbot.api.bot.SendResultStatus.UNKNOWN))
        recorder.onSent(sent(null, "失败那条", top.zoyn.xkbot.api.bot.SendResultStatus.FAILED))

        assertTrue(page().items.isEmpty(), "只有上游明确确认成功的发送才能进历史")
    }

    @Test
    fun `多分片发送按片记录 未成功的分片不伪造`() = runBlocking {
        runtime.setScopeEnabled(key, true)
        val recorder = requireNotNull(runtime.recorder)

        // 三片发出，第一片确认、第二片失败、第三片没发出去
        recorder.onSent(sent("c1", "第一片", top.zoyn.xkbot.api.bot.SendResultStatus.CONFIRMED, 0, 3))
        recorder.onSent(sent(null, "第二片", top.zoyn.xkbot.api.bot.SendResultStatus.FAILED, 1, 3))

        val items = page().items
        assertEquals(1, items.size)
        assertEquals("第一片", items.single().text)
        assertEquals(MessageDirection.OUTBOUND, items.single().direction)
    }
}
