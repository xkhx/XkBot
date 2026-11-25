package top.zoyn.xkbot.web

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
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
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.auth.ClientAddressResolver
import top.zoyn.xkbot.web.auth.IpAllowStore
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.overview.PluginFailureDto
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
import top.zoyn.xkbot.web.service.PendingRequestDto
import top.zoyn.xkbot.web.service.PermissionStatusDto
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.RequestService
import top.zoyn.xkbot.web.service.RequestStore
import top.zoyn.xkbot.web.service.StatusService
import java.util.UUID

/** 总览 / 申请 / 插件失败列表的路由测试（API-CONTRACT §4–§6）。 */
class OverviewRoutesTest {

    private val password = "Correct-Horse-9"

    private class Env(val audit: AuditLogService, val store: RequestStore, val changes: MutableList<Int>, val handled: MutableList<String>)

    private class FakeClient(val handled: MutableList<String>) : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
        override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
        override suspend fun handleFriendRequest(flag: String, approve: Boolean, remark: String?) {
            handled += "$flag:$approve"
        }
    }

    private fun ApplicationTestBuilder.setup(): Env {
        val ds = JdbcDataSource().apply {
            setUrl("jdbc:h2:mem:overview-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
            user = "sa"
        }
        val accounts = AccountStore(ds, adminTokenForMigration = password)
        accounts.createAccount("viewer", password, AccountStore.ROLE_USER)
        val hub = EventHub()
        val audit = AuditLogService(eventHub = hub)
        val changes = mutableListOf<Int>()
        val handled = mutableListOf<String>()
        val store = RequestStore(onChanged = { changes += it })
        val client = FakeClient(handled)
        val server = WebConsoleServer(
            host = "127.0.0.1", port = 0, allowRemote = false, enableLogStream = false,
            accountStore = accounts,
            statusService = StatusService({ "test" }, { 0L }, { emptyList() }, { 0 }),
            pluginService = PluginService(
                provider = { emptyList() },
                failuresProvider = { listOf(PluginFailureDto("gacha", "gacha-1.0.jar", "缺少依赖: base", 5L)) },
            ),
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
            requestService = RequestService(store, { id -> if (id == 1L) client else null }, audit),
        )
        application { server.configureModule(this) }
        return Env(audit, store, changes, handled)
    }

    private suspend fun HttpClient.token(user: String): String {
        val r = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"username":"$user","password":"$password"}""")
        }
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        return Json.parseToJsonElement(r.bodyAsText()).jsonObject["token"]!!.jsonPrimitive.content
    }

    private suspend fun HttpClient.overview(token: String): JsonObject =
        Json.parseToJsonElement(get("/api/overview") { bearerAuth(token) }.bodyAsText()).jsonObject

    private fun pending(id: String, bot: Long = 1) = PendingRequestDto(
        id = id, kind = PendingRequestDto.KIND_FRIEND, botId = bot, userId = 42, comment = "你好",
        at = System.currentTimeMillis(),
    )

    @Test
    fun `overview 结构符合契约且任意登录账号可读`() = testApplication {
        val env = setup()
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/overview").status)
        env.store.add(pending("f1"))
        val json = client.overview(client.token("viewer"))
        for (key in listOf("generatedAt", "attention", "checks", "bots", "plugins", "resources", "security", "env", "logs", "requestsPending")) {
            assertTrue(key in json, "缺少字段 $key: $json")
        }
        assertEquals(11, json["checks"]!!.jsonArray.size)
        assertEquals("1", json["requestsPending"]!!.jsonPrimitive.content)
        for (key in listOf("heapUsedMb", "heapMaxMb", "cpuPercent", "threads", "diskFreeGb")) {
            assertTrue(key in json["resources"]!!.jsonObject, key)
        }
        for (key in listOf("authFail24h", "bans24h", "lastEventAt", "ackAt", "plainHttp24h", "missingRealIp24h", "defaultToken")) {
            assertTrue(key in json["security"]!!.jsonObject, key)
        }
        val item = json["attention"]!!.jsonArray.single().jsonObject
        assertEquals("requests", item["rule"]!!.jsonPrimitive.content)
        assertEquals("info", item["severity"]!!.jsonPrimitive.content)
        val action = item["actions"]!!.jsonArray.single().jsonObject
        assertEquals("/requests", action["to"]!!.jsonPrimitive.content)
        assertFalse("target" in action, "不适用的 target 不输出: $action")
    }

    @Test
    fun `安全事件 ack 需要 admin 写审计 之后不再提醒`() = testApplication {
        val env = setup()
        repeat(5) { env.audit.record("web", "auth.fail", "/api/x from 1.2.3.$it", false, "Token 鉴权失败") }
        val viewer = client.token("viewer")
        val admin = client.token("admin")
        val before = client.overview(admin)["attention"]!!.jsonArray.map { it.jsonObject["rule"]!!.jsonPrimitive.content }
        assertTrue("security" in before, "$before")

        assertEquals(HttpStatusCode.Forbidden, client.post("/api/overview/security/ack") { bearerAuth(viewer) }.status)
        val r = client.post("/api/overview/security/ack") { bearerAuth(admin) }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("""{"ok":true}""", r.bodyAsText())
        val ack = env.audit.snapshot(typePrefix = "overview.ack").single()
        assertEquals("admin", ack.actor)

        val after = client.overview(admin)
        assertTrue(after["attention"]!!.jsonArray.none { it.jsonObject["rule"]!!.jsonPrimitive.content == "security" })
        assertTrue(after["security"]!!.jsonObject["ackAt"]!!.jsonPrimitive.content.toLong() > 0)
    }

    @Test
    fun `申请处理 成功移出并写审计 失败保留 非 admin 403 体错误 400`() = testApplication {
        val env = setup()
        env.store.add(pending("ok"))
        env.store.add(pending("offline", bot = 2))
        val viewer = client.token("viewer")
        val admin = client.token("admin")

        val list = Json.parseToJsonElement(client.get("/api/requests") { bearerAuth(viewer) }.bodyAsText()).jsonArray
        assertEquals(setOf("ok", "offline"), list.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet())
        assertEquals("friend", list.first().jsonObject["kind"]!!.jsonPrimitive.content)

        suspend fun handle(id: String, token: String, body: String = """{"approve":true}""") =
            client.post("/api/requests/$id") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(body)
            }

        assertEquals(HttpStatusCode.Forbidden, handle("ok", viewer).status)
        assertEquals(HttpStatusCode.BadRequest, handle("ok", admin, """{"reason":"x"}""").status)

        val ok = handle("ok", admin)
        assertEquals("""{"ok":true,"message":"已同意"}""", ok.bodyAsText())
        assertEquals(listOf("ok:true"), env.handled)
        val fail = Json.parseToJsonElement(handle("offline", admin).bodyAsText()).jsonObject
        assertEquals("false", fail["ok"]!!.jsonPrimitive.content)
        assertEquals(listOf("offline"), env.store.list().map { it.id }, "失败保留条目")
        assertEquals(listOf(1, 2, 1), env.changes, "成功处理后发布待处理数")

        val audits = env.audit.snapshot(typePrefix = "request.")
        assertEquals(2, audits.size)
        assertTrue(audits.all { it.actor == "admin" })

        env.store.add(pending("b1"))
        val batch = client.post("/api/requests/batch") {
            bearerAuth(admin)
            contentType(ContentType.Application.Json)
            setBody("""{"ids":["b1","offline"],"approve":false}""")
        }
        val b = Json.parseToJsonElement(batch.bodyAsText()).jsonObject
        assertEquals("1", b["done"]!!.jsonPrimitive.content)
        assertEquals("1", b["failed"]!!.jsonPrimitive.content)
        assertEquals("false", b["ok"]!!.jsonPrimitive.content)
    }

    @Test
    fun `plugins failures 返回加载失败列表`() = testApplication {
        setup()
        val r = client.get("/api/plugins/failures") { bearerAuth(client.token("viewer")) }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("""[{"id":"gacha","file":"gacha-1.0.jar","reason":"缺少依赖: base","at":5}]""", r.bodyAsText())
    }
}
