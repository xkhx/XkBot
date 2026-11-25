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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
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
import top.zoyn.xkbot.web.service.LuckPermsService
import top.zoyn.xkbot.web.service.PermissionStatusDto
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.StatusService
import java.util.UUID

/** `/api/permissions/users/{qq}` 路由测试：成功、未接入 LP、鉴权与 qq 校验。 */
class PermissionRoutesTest {

    private val password = "Correct-Horse-9"

    private fun ApplicationTestBuilder.setup(service: LuckPermsService) {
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
            luckPermsService = service,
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
    fun `接入 LP 时返回主组`() = testApplication {
        setup(
            LuckPermsService(
                statusProvider = { PermissionStatusDto("luckperms", true) },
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
    fun `未接入 LP 时 primaryGroup 为 null`() = testApplication {
        setup(LuckPermsService({ PermissionStatusDto("noop", false) }))
        val token = client.token()
        val r = client.get("/api/permissions/users/10002") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, r.status)
        val obj = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals(10002L, obj["qq"]!!.jsonPrimitive.long)
        // 字段必须存在且显式为 null，前端据此回退到本地推算
        assertEquals(JsonNull, obj["primaryGroup"])
    }

    @Test
    fun `qq 非数字返回 400 未鉴权返回 401`() = testApplication {
        setup(LuckPermsService({ PermissionStatusDto("noop", false) }))
        val token = client.token()
        val bad = client.get("/api/permissions/users/abc") { bearerAuth(token) }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        val anon = client.get("/api/permissions/users/10003")
        assertEquals(HttpStatusCode.Unauthorized, anon.status)
    }
}
