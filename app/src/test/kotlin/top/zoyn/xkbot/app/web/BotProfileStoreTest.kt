package top.zoyn.xkbot.app.web

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.config.XkBotConfig
import top.zoyn.xkbot.web.service.BotProfileDto
import top.zoyn.xkbot.web.service.BotProfileRequest
import java.nio.file.Files
import java.nio.file.Path

class BotProfileStoreTest {

    @TempDir
    lateinit var dir: Path

    private fun store(config: XkBotConfig = XkBotConfig()) = BotProfileStore(dir.resolve("bot-profiles.json"), config)

    @Test
    fun `首次加载从主配置导入已启用连接`() {
        val config = XkBotConfig(
            protocol = top.zoyn.xkbot.config.ProtocolConfig(
                onebot = top.zoyn.xkbot.config.OneBotConfig(
                    forwardWs = top.zoyn.xkbot.config.ForwardWsConfig(enabled = true, url = "ws://127.0.0.1:6700"),
                    reverseWs = top.zoyn.xkbot.config.ReverseWsConfig(enabled = true, host = "127.0.0.1", port = 8080),
                ),
            ),
        )
        val loaded = store(config).load()
        assertEquals(2, loaded.size)
        assertEquals("forward", loaded[0].type)
        assertEquals("ws://127.0.0.1:6700", loaded[0].url)
        assertEquals("reverse", loaded[1].type)
        assertEquals(8080, loaded[1].port)
        assertTrue(Files.exists(dir.resolve("bot-profiles.json")), "首次加载应落盘")
    }

    @Test
    fun `未启用任何连接时保存空列表且不重复导入`() {
        val target = store()
        assertEquals(0, target.load().size)
        val record = BotProfileRecord(id = "bot-a", name = "A", type = "forward", url = "ws://x")
        target.save(listOf(record))
        assertEquals(listOf(record), target.load())
    }

    @Test
    fun `损坏文件按空列表处理且不覆盖`() {
        val file = dir.resolve("bot-profiles.json")
        Files.createDirectories(dir)
        Files.writeString(file, "{not-json")
        assertEquals(0, store().load().size)
        assertEquals("{not-json", Files.readString(file))
    }

    @Test
    fun `newId 不与现有 id 冲突`() {
        val id = store().newId(listOf("bot-default-forward"))
        assertFalse(id == "bot-default-forward")
        assertTrue(id.startsWith("bot-"))
    }
}

class BotProfileManagerTest {

    @TempDir
    lateinit var dir: Path

    private class FakeRuntime : BotProfileManager.BotProfileRuntime {
        val installed = mutableListOf<BotProfileRecord>()
        val replaced = mutableListOf<BotProfileRecord>()
        val removed = mutableListOf<String>()
        var failOnInstall = false

        override suspend fun install(profile: BotProfileRecord) {
            if (failOnInstall) error("端口被占用")
            installed += profile
        }

        override suspend fun replace(profile: BotProfileRecord) {
            replaced += profile
        }

        override suspend fun remove(id: String) {
            removed += id
        }

        override fun list(): List<BotProfileDto> = installed.map { record ->
            BotProfileDto(
                id = record.id,
                name = record.name,
                type = record.type,
                url = record.url,
                host = record.host,
                port = record.port,
                path = record.path,
                tokenConfigured = record.accessToken.isNotEmpty(),
                connected = true,
                botId = null,
                lastHeartbeatAgoMs = null,
                sessionLabel = record.id,
                canReconnect = record.type == "forward",
            )
        }
    }

    private fun manager(runtime: FakeRuntime) =
        BotProfileManager(BotProfileStore(dir.resolve("p.json"), XkBotConfig()), runtime)

    private val forward = BotProfileRequest(name = "生产", type = "forward", url = "ws://127.0.0.1:6700")

    @Test
    fun `创建正向配置会持久化并安装`() = runBlocking {
        val runtime = FakeRuntime()
        val result = manager(runtime).create(forward)
        assertTrue(result.ok, result.message)
        assertEquals(1, runtime.installed.size)
        assertEquals("ws://127.0.0.1:6700", runtime.installed.single().url)
    }

    @Test
    fun `非法请求不落盘也不安装`() = runBlocking {
        val runtime = FakeRuntime()
        val result = manager(runtime).create(BotProfileRequest(name = "x", type = "forward", url = "http://bad"))
        assertFalse(result.ok)
        assertTrue(runtime.installed.isEmpty())
    }

    @Test
    fun `运行期安装失败会回滚持久化`() = runBlocking {
        val runtime = FakeRuntime().apply { failOnInstall = true }
        val mgr = manager(runtime)
        val result = mgr.create(forward)
        assertFalse(result.ok)
        assertEquals(0, mgr.profiles().size)
        assertEquals(0, BotProfileStore(dir.resolve("p.json"), XkBotConfig()).load().size)
    }

    @Test
    fun `更新保留未提供的 token 并支持显式清除`() = runBlocking {
        val runtime = FakeRuntime()
        val mgr = manager(runtime)
        val created = mgr.create(forward.copy(accessToken = "secret"))
        val id = created.profile!!.id
        mgr.update(id, forward)
        assertEquals("secret", runtime.replaced.last().accessToken)
        mgr.update(id, forward.copy(clearAccessToken = true))
        assertEquals("", runtime.replaced.last().accessToken)
    }

    @Test
    fun `删除反向配置提示会话断开`() = runBlocking {
        val runtime = FakeRuntime()
        val mgr = manager(runtime)
        val created = mgr.create(BotProfileRequest(name = "反", type = "reverse", host = "127.0.0.1", port = 8080, path = "onebot"))
        assertEquals("/onebot", runtime.installed.single().path)
        val result = mgr.delete(created.profile!!.id)
        assertTrue(result.ok)
        assertEquals(1, runtime.removed.size)
        assertTrue(result.message.contains("入站会话"), result.message)
    }

    @Test
    fun `非回环反向监听缺少 token 被拒绝`() = runBlocking {
        val runtime = FakeRuntime()
        val mgr = manager(runtime)
        val open = mgr.create(BotProfileRequest(name = "开", type = "reverse", host = "0.0.0.0", port = 8080, path = "/onebot"))
        assertFalse(open.ok)
        assertTrue(runtime.installed.isEmpty())
        val loopback = mgr.create(BotProfileRequest(name = "本机", type = "reverse", host = "127.0.0.1", port = 8080, path = "/onebot"))
        assertTrue(loopback.ok, loopback.message)
    }

    @Test
    fun `dto 不含 token 原文`() = runBlocking {
        val runtime = FakeRuntime()
        val result = manager(runtime).create(forward.copy(accessToken = "tk-9f2a-token-plain"))
        val dto = result.profile!!
        assertTrue(dto.tokenConfigured)
        // 用不会与字段名（如 secretConfigured）撞名的哨兵值，确保断言的是"原文没漏出"
        assertFalse(dto.toString().contains("tk-9f2a-token-plain"))
    }
}
