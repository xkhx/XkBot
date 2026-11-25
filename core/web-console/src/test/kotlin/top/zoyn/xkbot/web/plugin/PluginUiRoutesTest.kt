package top.zoyn.xkbot.web.plugin

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.api.web.WebUiBuilder
import top.zoyn.xkbot.api.web.body
import top.zoyn.xkbot.api.web.queryInt
import top.zoyn.xkbot.web.WebConsoleServer
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.auth.ClientAddressResolver
import top.zoyn.xkbot.web.auth.IpAllowStore
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.service.AuditLogService
import top.zoyn.xkbot.web.service.BotConnectionService
import top.zoyn.xkbot.web.service.CommandExecService
import top.zoyn.xkbot.web.service.CommandStatsDto
import top.zoyn.xkbot.web.service.CommandStatsService
import top.zoyn.xkbot.web.service.ConfigService
import top.zoyn.xkbot.web.service.CooldownService
import top.zoyn.xkbot.web.service.DeploymentStats
import top.zoyn.xkbot.web.service.GroupService
import top.zoyn.xkbot.web.service.PermissionWebService
import top.zoyn.xkbot.web.service.PermissionStatusDto
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.StatusService
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.reflect.KClass

class PluginUiRoutesTest {

    private val password = "Correct-Horse-9"

    @TempDir
    lateinit var dir: Path

    private class MemConfig(var value: SampleConfig) : PluginConfigFile {
        var saves = 0
        override val file: String = "config.conf"
        override val type: KClass<*> = SampleConfig::class
        override fun current(): Any = value
        override fun save(value: Any) { this.value = value as SampleConfig; saves++ }
    }

    private class Env(val audit: AuditLogService, val registry: WebUiRegistry, val config: MemConfig, val loader: URLClassLoader)

    private fun ApplicationTestBuilder.setup(): Env {
        val ds = JdbcDataSource().apply {
            setUrl("jdbc:h2:mem:plugin-ui-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
            user = "sa"
        }
        val accounts = AccountStore(ds, adminTokenForMigration = password)
        accounts.createAccount("viewer", password, AccountStore.ROLE_USER)
        val hub = EventHub()
        val audit = AuditLogService(eventHub = hub)
        val registry = WebUiRegistry(hub)

        // 模拟插件 jar：web/ 下有入口文件，web/ 外有一个不应被读到的文件
        val root = dir.resolve("jar")
        Files.createDirectories(root.resolve("web/chunks"))
        Files.writeString(root.resolve("web/editor-abc.js"), "export default {}")
        Files.writeString(root.resolve("web/chunks/a.css"), "a{}")
        Files.writeString(root.resolve("web/xkbot-web.json"), """{"editor":"editor-abc.js"}""")
        Files.writeString(root.resolve("secret.txt"), "top secret")
        val loader = URLClassLoader(arrayOf(root.toUri().toURL()), null)

        val web = registry.bind("signin", "签到", "2.3.1", loader)
        WebUiBuilder(web).apply {
            dataSource("summary") { call -> mapOf("today" to 12, "limit" to call.queryInt("limit")) }
            dataSource("adminData", minRole = WebRole.ADMIN) { listOf(1, 2) }
            dataSource("boom") { error("数据库挂了") }
            dataSource("weird") { Any() }
            action("reset") { call ->
                val qq = call.body<Map<String, Any?>>()["qq"]
                ActionResult.ok("已清零 $qq by ${call.account.username}", data = mapOf("qq" to qq), refresh = listOf("summary"))
            }
            action("refuse") { ActionResult.fail("不行") }
            action("crash") { error("动作炸了") }
            action("quiet", audit = false) { ActionResult.ok() }
            action("open", minRole = WebRole.USER) { ActionResult.ok("ok") }
            page("dashboard", title = "签到看板", icon = "chart") { stat("今日", bind = "summary.today") }
            page("secret", title = "管理", minRole = WebRole.ADMIN) { text("x") }
            customPage("editor", title = "编辑器") { entryAsset("editor") }
            widget("today", title = "今日") { stat("今日", bind = "summary.today") }
        }
        val config = MemConfig(SampleConfig())
        val server = WebConsoleServer(
            host = "127.0.0.1", port = 0, allowRemote = false, enableLogStream = false,
            accountStore = accounts,
            statusService = StatusService({ "test" }, { 0L }, { emptyList() }, { 0 }),
            pluginService = PluginService(provider = { emptyList() }),
            commandStatsService = CommandStatsService { CommandStatsDto(0, emptyList()) },
            botConnectionService = BotConnectionService({ emptyList() }),
            configService = ConfigService { error("测试不读配置") },
            cooldownService = CooldownService({ emptyList() }),
            groupService = GroupService({ emptyList() }),
            commandExecService = CommandExecService(),
            auditLogService = audit,
            permissionWebService = PermissionWebService({ PermissionStatusDto("noop", false) }),
            ipAllowStore = IpAllowStore(ds, emptyList()),
            addressResolver = ClientAddressResolver(emptyList(), "X-Real-IP", peerAddressOf = { "127.0.0.1:5000" }),
            deploymentStats = DeploymentStats(),
            eventHub = hub,
            webUiRegistry = registry,
            pluginConfigAccess = PluginConfigAccess { id -> if (id == "signin") listOf(config) else null },
        )
        application { server.configureModule(this) }
        return Env(audit, registry, config, loader)
    }

    private suspend fun HttpClient.token(user: String): String {
        val r = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"username":"$user","password":"$password"}""")
        }
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        return Json.parseToJsonElement(r.bodyAsText()).jsonObject["token"]!!.jsonPrimitive.content
    }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpClient.postJson(path: String, token: String, body: String) = post(path) {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    @Test
    fun `manifest 按角色过滤`() = testApplication {
        setup()
        val user = client.token("viewer")
        val admin = client.token("admin")
        val m1 = client.get("/api/ui/manifest") { bearerAuth(user) }.json()
        val pages1 = m1["plugins"]!!.jsonArray.single().jsonObject["pages"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf("dashboard", "editor"), pages1)
        assertTrue(m1["rev"]!!.jsonPrimitive.content.toLong() > 0)
        val m2 = client.get("/api/ui/manifest") { bearerAuth(admin) }.json()
        val p2 = m2["plugins"]!!.jsonArray.single().jsonObject
        assertEquals(3, p2["pages"]!!.jsonArray.size)
        assertEquals("2.3.1", p2["version"]!!.jsonPrimitive.content)
        val editor = p2["pages"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == "editor" }
        assertEquals("/plugin-assets/signin/2.3.1/editor-abc.js", editor["entry"]!!.jsonPrimitive.content)
    }

    @Test
    fun `schema 与数据源 角色拦截 404 异常隔离`() = testApplication {
        setup()
        val user = client.token("viewer")
        val schema = client.get("/api/plugins/signin/ui/pages/dashboard/schema") { bearerAuth(user) }
        assertEquals(HttpStatusCode.OK, schema.status)
        assertEquals("签到看板", schema.json()["title"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/plugins/signin/ui/pages/secret/schema") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/plugins/signin/ui/pages/editor/schema") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/plugins/signin/ui/pages/none/schema") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/plugins/ghost/ui/pages/dashboard/schema") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/plugins/signin/ui/widgets/today/schema") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/plugins/signin/ui/data/summary").status)

        val data = client.get("/api/plugins/signin/ui/data/summary?limit=5") { bearerAuth(user) }
        assertEquals("""{"today":12,"limit":5}""", data.bodyAsText())
        assertEquals("no-store", data.headers[HttpHeaders.CacheControl])
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/plugins/signin/ui/data/adminData") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/plugins/signin/ui/data/none") { bearerAuth(user) }.status)

        val boom = client.get("/api/plugins/signin/ui/data/boom") { bearerAuth(user) }
        assertEquals(HttpStatusCode.InternalServerError, boom.status)
        assertEquals("signin", boom.json()["plugin"]!!.jsonPrimitive.content)
        assertTrue(boom.json()["error"]!!.jsonPrimitive.content.contains("数据库挂了"))
        val weird = client.get("/api/plugins/signin/ui/data/weird") { bearerAuth(user) }
        assertEquals(HttpStatusCode.InternalServerError, weird.status)
        assertTrue(weird.json()["error"]!!.jsonPrimitive.content.contains("java.lang.Object"))
        // 异常不影响后续请求
        assertEquals(HttpStatusCode.OK, client.get("/api/plugins/signin/ui/data/summary") { bearerAuth(user) }.status)
    }

    @Test
    fun `动作 user 调 admin 动作 403 成功与失败都写审计带 actor`() = testApplication {
        val env = setup()
        val user = client.token("viewer")
        val admin = client.token("admin")
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/api/plugins/signin/ui/actions/reset", user, """{"qq":1}""").status)
        assertEquals(HttpStatusCode.OK, client.postJson("/api/plugins/signin/ui/actions/open", user, "").status)

        val r = client.postJson("/api/plugins/signin/ui/actions/reset", admin, """{"qq":10001}""")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("""{"ok":true,"message":"已清零 10001 by admin","data":{"qq":10001},"refresh":["summary"]}""", r.bodyAsText())

        val refuse = client.postJson("/api/plugins/signin/ui/actions/refuse", admin, "{}").json()
        assertEquals("false", refuse["ok"]!!.jsonPrimitive.content)
        val crash = client.postJson("/api/plugins/signin/ui/actions/crash", admin, "{}")
        assertEquals(HttpStatusCode.InternalServerError, crash.status)
        assertEquals("signin", crash.json()["plugin"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.OK, client.postJson("/api/plugins/signin/ui/actions/quiet", admin, "{}").status)
        assertEquals(HttpStatusCode.NotFound, client.postJson("/api/plugins/signin/ui/actions/none", admin, "{}").status)

        val entries = env.audit.snapshot().filter { it.type == "plugin.action" }.sortedBy { it.id }
        assertEquals(
            listOf("plugin=signin action=open", "plugin=signin action=reset", "plugin=signin action=refuse", "plugin=signin action=crash"),
            entries.map { it.target },
        )
        assertEquals(listOf("viewer", "admin", "admin", "admin"), entries.map { it.actor })
        assertEquals(listOf(true, true, false, false), entries.map { it.ok })
    }

    @Test
    fun `plugin-assets 只读插件 web 目录 拒绝穿越 缓存头与 CORS`() = testApplication {
        // 注册表只弱引用插件 ClassLoader（生产中由插件管理器强引用），测试里要自己持有
        val env = setup()
        val ok = client.get("/plugin-assets/signin/2.3.1/editor-abc.js")
        assertEquals(HttpStatusCode.OK, ok.status)
        assertEquals("export default {}", ok.bodyAsText())
        assertTrue(ok.headers[HttpHeaders.ContentType]!!.startsWith("application/javascript") || ok.headers[HttpHeaders.ContentType]!!.startsWith("text/javascript"))
        assertEquals("public, max-age=31536000, immutable", ok.headers[HttpHeaders.CacheControl])
        assertEquals("*", ok.headers[HttpHeaders.AccessControlAllowOrigin])
        assertEquals("frame-ancestors 'self'", ok.headers["Content-Security-Policy"])
        assertEquals(HttpStatusCode.OK, client.get("/plugin-assets/signin/2.3.1/chunks/a.css").status)

        for (bad in listOf(
            "/plugin-assets/signin/2.3.1/../secret.txt",
            "/plugin-assets/signin/2.3.1/%2e%2e/secret.txt",
            "/plugin-assets/signin/2.3.1/chunks/%2e%2e/%2e%2e/secret.txt",
            "/plugin-assets/signin/2.3.1/..%2fsecret.txt",
            "/plugin-assets/signin/2.3.1/%5c..%5csecret.txt",
            "/plugin-assets/signin/9.9.9/editor-abc.js",
            "/plugin-assets/ghost/1.0/editor-abc.js",
            "/plugin-assets/signin/2.3.1/missing.js",
            "/plugin-assets/signin/2.3.1/chunks",
        )) {
            val r = client.get(bad)
            assertFalse(r.bodyAsText().contains("top secret"), bad)
            assertTrue(r.status == HttpStatusCode.NotFound || r.status == HttpStatusCode.BadRequest, "$bad -> ${r.status}")
            assertEquals("no-store", r.headers[HttpHeaders.CacheControl], bad)
        }
        env.loader.close()
    }

    @Test
    fun `配置表单 读取打码 字段错误不写入 写回保留 secret 并审计`() = testApplication {
        val env = setup()
        val user = client.token("viewer")
        val admin = client.token("admin")
        val got = client.get("/api/plugins/signin/ui/config") { bearerAuth(user) }.json()
        val fields = got["files"]!!.jsonArray.single().jsonObject["fields"]!!.jsonArray.map { it.jsonObject }
        assertEquals("******", fields.single { it["key"]!!.jsonPrimitive.content == "apiKey" }["value"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/plugins/ghost/ui/config") { bearerAuth(user) }.status)

        assertEquals(
            HttpStatusCode.Forbidden,
            client.postJson("/api/plugins/signin/ui/config", user, """{"file":"config.conf","values":{"name":"x"}}""").status,
        )

        val bad = client.postJson("/api/plugins/signin/ui/config", admin, """{"file":"config.conf","values":{"reward.min":"abc","name":"x"}}""").json()
        assertEquals("false", bad["ok"]!!.jsonPrimitive.content)
        assertEquals("必须是整数", bad["errors"]!!.jsonObject["reward.min"]!!.jsonPrimitive.content)
        assertEquals(0, env.config.saves)
        assertEquals("bot", env.config.value.name)

        val ok = client.postJson("/api/plugins/signin/ui/config", admin, """{"file":"config.conf","values":{"name":"new","apiKey":"******","reward.max":20}}""").json()
        assertEquals("true", ok["ok"]!!.jsonPrimitive.content, ok.toString())
        assertEquals(1, env.config.saves)
        assertEquals("new", env.config.value.name)
        assertEquals("k-123", env.config.value.apiKey)
        assertEquals(20, env.config.value.reward.max)
        val audit = env.audit.snapshot().single { it.type == "plugin.config" }
        assertEquals("plugin=signin file=config.conf", audit.target)
        assertEquals("admin", audit.actor)
        assertFalse(audit.message.contains("k-123"))
    }

    @Test
    fun `插件卸载后页面接口 404 资源 404 manifest 为空`() = testApplication {
        val env = setup()
        val user = client.token("viewer")
        env.registry.plugin("signin")!!.close()
        env.loader.close()
        assertEquals(HttpStatusCode.NotFound, client.get("/api/plugins/signin/ui/pages/dashboard/schema") { bearerAuth(user) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/plugin-assets/signin/2.3.1/editor-abc.js").status)
        val m = client.get("/api/ui/manifest") { bearerAuth(user) }.json()
        assertEquals(0, m["plugins"]!!.jsonArray.size)
    }
}
