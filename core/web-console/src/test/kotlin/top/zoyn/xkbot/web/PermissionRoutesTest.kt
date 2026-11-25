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
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.auth.ClientAddressResolver
import top.zoyn.xkbot.web.auth.IpAllowStore
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.service.AuditLogService
import top.zoyn.xkbot.web.service.BotConnectionService
import top.zoyn.xkbot.web.service.CheckCandidateDto
import top.zoyn.xkbot.web.service.CheckResultDto
import top.zoyn.xkbot.web.service.CommandExecService
import top.zoyn.xkbot.web.service.CommandStatsDto
import top.zoyn.xkbot.web.service.CommandStatsService
import top.zoyn.xkbot.web.service.ConfigService
import top.zoyn.xkbot.web.service.CooldownService
import top.zoyn.xkbot.web.service.CreateGroupRequest
import top.zoyn.xkbot.web.service.DeploymentStats
import top.zoyn.xkbot.web.service.GroupService
import top.zoyn.xkbot.web.service.PermissionActionResult
import top.zoyn.xkbot.web.service.PermissionWebService
import top.zoyn.xkbot.web.service.PermissionStatusDto
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.StatusService
import java.util.UUID

/** 权限面板路由测试：读写、鉴权、参数校验与新路由（组 CRUD / 判定解释）。 */
class PermissionRoutesTest {

    private val password = "Correct-Horse-9"

    private fun ApplicationTestBuilder.setup(service: PermissionWebService) {
        val ds = JdbcDataSource().apply {
            setUrl("jdbc:h2:mem:perm-routes-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
            user = "sa"
        }
        val hub = EventHub()
        val server = WebConsoleServer(
            host = "127.0.0.1",
            port = 0,
            allowRemote = false,
            enableLogStream = false,
            accountStore = AccountStore(ds, adminTokenForMigration = password),
            statusService = StatusService({ "test" }, { 0L }, { emptyList() }, { 0 }),
            pluginService = PluginService(provider = { emptyList() }),
            commandStatsService = CommandStatsService { CommandStatsDto(0, emptyList()) },
            botConnectionService = BotConnectionService({ emptyList() }),
            configService = ConfigService { error("测试不读配置") },
            cooldownService = CooldownService({ emptyList() }),
            groupService = GroupService({ emptyList() }),
            commandExecService = CommandExecService(),
            auditLogService = AuditLogService(eventHub = hub),
            permissionWebService = service,
            ipAllowStore = IpAllowStore(ds, emptyList()),
            addressResolver = ClientAddressResolver(
                trustedProxies = listOf("127.0.0.1"),
                clientIpHeader = "X-Real-IP",
                peerAddressOf = { it.request.headers["X-Test-Peer"] ?: "198.51.100.1:5000" },
            ),
            publicUrl = "",
            pluginIsolation = "IFRAME",
            deploymentStats = DeploymentStats(defaultToken = false, trustedProxiesConfigured = true),
            eventHub = hub,
        )
        application { server.configureModule(this) }
    }

    private suspend fun HttpClient.token(): String {
        val body = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            header("X-Test-Peer", "127.0.0.1:1")
            setBody("""{"username":"admin","password":"$password"}""")
        }.bodyAsText()
        return Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
    }

    @Test
    fun `接入 xkperm 时返回主组`() = testApplication {
        setup(
            PermissionWebService(
                statusProvider = { PermissionStatusDto("xkperm", true) },
                getUserPrimaryGroupAction = { qq -> if (qq == 10001L) "admin" else null },
            ),
        )
        val token = client.token()
        val r = client.get("/api/permissions/users/10001") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, r.status)
        val obj = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals(10001L, obj["qq"]!!.jsonPrimitive.long)
        assertEquals("admin", obj["primaryGroup"]!!.jsonPrimitive.content)
    }

    @Test
    fun `未提供主组来源时 primaryGroup 落到 default`() = testApplication {
        setup(PermissionWebService({ PermissionStatusDto("noop", false) }))
        val token = client.token()
        val r = client.get("/api/permissions/users/10002") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, r.status)
        val obj = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals(10002L, obj["qq"]!!.jsonPrimitive.long)
        assertEquals("default", obj["primaryGroup"]!!.jsonPrimitive.content)
    }

    @Test
    fun `创建组路由透传请求体`() = testApplication {
        var received: CreateGroupRequest? = null
        setup(
            PermissionWebService(
                statusProvider = { PermissionStatusDto("xkperm", true) },
                createGroupAction = { req ->
                    received = req
                    PermissionActionResult(true, "已创建权限组：${req.name}")
                },
            ),
        )
        val token = client.token()
        val r = client.post("/api/permissions/groups") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"vip","displayName":"VIP","weight":10}""")
        }
        assertEquals(HttpStatusCode.OK, r.status)
        val obj = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals(true, obj["ok"]!!.jsonPrimitive.boolean)
        assertEquals("vip", received?.name)
        assertEquals("VIP", received?.displayName)
        assertEquals(10, received?.weight)
    }

    @Test
    fun `判定解释路由返回三态与候选`() = testApplication {
        setup(
            PermissionWebService(
                statusProvider = { PermissionStatusDto("xkperm", true) },
                checkAction = { req ->
                    CheckResultDto(
                        node = req.node,
                        result = "FALSE",
                        finalAllowed = false,
                        superuser = false,
                        decidedBy = CheckCandidateDto(
                            layer = "USER_LOCAL",
                            holder = "用户 ${req.qq}",
                            scope = "群 ${req.groupId}",
                            pattern = "fun.*",
                            value = false,
                            distance = 0,
                        ),
                    )
                },
            ),
        )
        val token = client.token()
        val r = client.post("/api/permissions/check") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"qq":10001,"groupId":123,"role":"member","node":"fun.dice"}""")
        }
        assertEquals(HttpStatusCode.OK, r.status)
        val obj = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals("fun.dice", obj["node"]!!.jsonPrimitive.content)
        assertEquals(false, obj["finalAllowed"]!!.jsonPrimitive.boolean)
        assertEquals("USER_LOCAL", obj["decidedBy"]!!.jsonObject["layer"]!!.jsonPrimitive.content)
    }

    @Test
    fun `非 qq-group 的 contexts 返回 ok=false`() = testApplication {
        setup(
            PermissionWebService(
                statusProvider = { PermissionStatusDto("xkperm", true) },
                setUserNodeAction = { _, _ -> PermissionActionResult(true, "不应到这里") },
            ),
        )
        val token = client.token()
        val r = client.post("/api/permissions/users/10001/nodes") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"node":"fun.dice","value":"TRUE","contexts":{"channel":"group"}}""")
        }
        assertEquals(HttpStatusCode.OK, r.status)
        val obj = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals(false, obj["ok"]!!.jsonPrimitive.boolean)
        assertTrue(obj["message"]!!.jsonPrimitive.content.contains("只支持 qq-group"))
    }

    @Test
    fun `qq 非数字返回 400 未鉴权返回 401`() = testApplication {
        setup(PermissionWebService({ PermissionStatusDto("noop", false) }))
        val token = client.token()
        val bad = client.get("/api/permissions/users/abc") { bearerAuth(token) }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        val anon = client.get("/api/permissions/users/10003")
        assertEquals(HttpStatusCode.Unauthorized, anon.status)
    }
}
