package top.zoyn.xkbot.web

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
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
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.account.FirstRunSetup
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
import top.zoyn.xkbot.web.service.PluginActionResult
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.StatusService
import java.util.UUID

/**
 * 路由级测试：Cookie 会话 / Origin 校验 / 响应头 / 审计 actor / 事件通道。
 *
 * test host 的 TCP 对端固定为 `localhost`，这里通过 `X-Test-Peer` 头模拟对端地址
 * （[ClientAddressResolver] 的 internal 构造参数），以覆盖「经可信代理 + HTTPS」的场景。
 */
class WebConsoleRoutesTest {

    private val password = "Correct-Horse-9"

    private class Env(
        val audit: AuditLogService,
        val hub: EventHub,
        val stats: DeploymentStats,
        val firstRun: FirstRunSetup,
        val server: WebConsoleServer,
    )

    /**
     * @param adminToken 默认用 [password] 自动建 admin；传 `change-me` 得到空账号表（走首次初始化）
     * @param entryCode 入口安全码；非空时启用入口闸门
     */
    private fun ApplicationTestBuilder.setup(
        publicUrl: String = "",
        adminToken: String = password,
        entryCode: String = "",
        botService: BotConnectionService = BotConnectionService({ emptyList() }),
    ): Env {
        val ds = JdbcDataSource().apply {
            setUrl("jdbc:h2:mem:routes-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
            user = "sa"
        }
        val hub = EventHub()
        val audit = AuditLogService(eventHub = hub)
        val resolver = ClientAddressResolver(
            trustedProxies = listOf("127.0.0.1"),
            clientIpHeader = "X-Real-IP",
            peerAddressOf = { it.request.headers["X-Test-Peer"] ?: "198.51.100.1:5000" },
        )
        val stats = DeploymentStats(defaultToken = false, trustedProxiesConfigured = true)
        val server = WebConsoleServer(
            host = "127.0.0.1",
            port = 0,
            allowRemote = false,
            enableLogStream = false,
            accountStore = AccountStore(ds, adminTokenForMigration = adminToken),
            statusService = StatusService({ "test" }, { 0L }, { emptyList() }, { 0 }),
            pluginService = PluginService(
                provider = { emptyList() },
                onLoad = { id ->
                    // 模拟 BootstrapMain 里拿不到 call 的 lambda：不传 actor
                    audit.record("web", "plugin.load", id, true, "")
                    PluginActionResult(true, "ok")
                },
            ),
            commandStatsService = CommandStatsService { CommandStatsDto(0, emptyList()) },
            botConnectionService = botService,
            configService = ConfigService { error("测试不读配置") },
            cooldownService = CooldownService({ emptyList() }),
            groupService = GroupService({ emptyList() }),
            commandExecService = CommandExecService(),
            auditLogService = audit,
            permissionWebService = PermissionWebService({ PermissionStatusDto("noop", false) }),
            ipAllowStore = IpAllowStore(ds, emptyList()),
            addressResolver = resolver,
            publicUrl = publicUrl,
            pluginIsolation = "IFRAME",
            entryCode = entryCode,
            deploymentStats = stats,
            eventHub = hub,
        )
        application { server.configureModule(this) }
        return Env(audit, hub, stats, server.firstRunSetup, server)
    }

    private fun setCookies(r: HttpResponse): List<String> = r.headers.getAll(HttpHeaders.SetCookie).orEmpty()

    private suspend fun HttpClient.login(vararg extra: Pair<String, String>): HttpResponse =
        post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            extra.forEach { (k, v) -> header(k, v) }
            setBody("""{"username":"admin","password":"$password"}""")
        }

    private fun cookiePair(setCookie: String): String = setCookie.substringBefore(';')

    private suspend fun HttpClient.submitSetup(code: String, username: String = "xiaox", pw: String = password): HttpResponse =
        post("/api/auth/setup") {
            contentType(ContentType.Application.Json)
            header("X-Test-Peer", "127.0.0.1:4000")
            setBody("""{"code":"$code","username":"$username","password":"$pw"}""")
        }

    @Test
    fun `首次初始化 安装码正确后创建超级管理员并直接登录 之后接口关闭`() = testApplication {
        val env = setup(adminToken = AccountStore.DEFAULT_ADMIN_TOKEN)
        assertEquals("""{"required":true}""", client.get("/api/auth/setup").bodyAsText())
        // 空账号表：默认 admin 不存在
        assertTrue(client.login("X-Test-Peer" to "127.0.0.1:4000").bodyAsText().contains("\"ok\":false"))

        val wrong = client.submitSetup("AAAA-AAAA-AAAA-AAAA")
        assertEquals(HttpStatusCode.OK, wrong.status)
        assertTrue(wrong.bodyAsText().contains("安装码错误"), wrong.bodyAsText())
        assertTrue(setCookies(wrong).isEmpty())
        assertEquals(1, env.audit.snapshot(typePrefix = "account.setup.fail").size)

        val code = env.firstRun.pendingCode!!
        val ok = client.submitSetup(code)
        assertEquals(HttpStatusCode.OK, ok.status)
        assertTrue(ok.bodyAsText().contains("\"ok\":true"), ok.bodyAsText())
        val cookie = cookiePair(setCookies(ok).single())
        assertTrue(cookie.startsWith("xk_session="), cookie)
        val me = client.get("/api/auth/me") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        assertTrue(me.contains("\"username\":\"xiaox\"") && me.contains("\"role\":\"superadmin\""), me)
        assertEquals("xiaox", env.audit.snapshot(typePrefix = "account.setup").first { it.type == "account.setup" }.actor)

        // 已初始化：同码再提交 409，状态接口返回 false
        assertEquals(HttpStatusCode.Conflict, client.submitSetup(code, username = "intruder").status)
        assertEquals("""{"required":false}""", client.get("/api/auth/setup").bodyAsText())
    }

    @Test
    fun `已有账号时 setup 状态为 false 提交返回 409`() = testApplication {
        setup()
        assertEquals("""{"required":false}""", client.get("/api/auth/setup").bodyAsText())
        assertEquals(HttpStatusCode.Conflict, client.submitSetup("ANY").status)
    }

    @Test
    fun `安装码错误计入登录限流 超限后即使码正确也 429`() = testApplication {
        val env = setup(adminToken = AccountStore.DEFAULT_ADMIN_TOKEN)
        repeat(21) { client.submitSetup("AAAA-AAAA-AAAA-AAAA") }
        val limited = client.submitSetup(env.firstRun.pendingCode!!)
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertTrue(env.firstRun.required, "被限流时不应建号")
    }

    // ---------------- 入口安全码 ----------------

    @Test
    fun `启用入口安全码后未解锁一律 404 解锁后可继续访问`() = testApplication {
        setup(entryCode = "s3cret-path")

        // 未解锁：接口和页面都是 404，且不返回接口 JSON
        val api = client.get("/api/auth/me")
        assertEquals(HttpStatusCode.NotFound, api.status)
        assertTrue(api.bodyAsText().contains("404 Not Found"), api.bodyAsText())
        val page = client.get("/")
        assertEquals(HttpStatusCode.NotFound, page.status)
        assertTrue(page.bodyAsText().contains("404 Not Found"), page.bodyAsText())
        // 写错的解锁地址同样是 404
        assertEquals(HttpStatusCode.NotFound, client.get("/wrong-code").status)

        // GET /<安全码> → 302 到 / 并下发入口 Cookie（测试客户端默认跟随跳转，这里关掉）
        val raw = createClient { followRedirects = false }
        val unlock = raw.get("/s3cret-path")
        assertEquals(HttpStatusCode.Found, unlock.status)
        assertEquals("/", unlock.headers[HttpHeaders.Location])
        val cookie = setCookies(unlock).single()
        assertTrue(cookie.startsWith("xk_entry="), cookie)
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax"), cookie)
        assertFalse(cookie.contains("Secure"), "本机 HTTP 不带 Secure: $cookie")

        // 带入口 Cookie 通过闸门，再走原有鉴权（未登录 → 401）
        val me = client.get("/api/auth/me") { header(HttpHeaders.Cookie, cookiePair(cookie)) }
        assertEquals(HttpStatusCode.Unauthorized, me.status)

        // Bearer 请求不受入口闸门影响
        val bearer = client.get("/api/auth/me") { bearerAuth("not-a-real-token") }
        assertEquals(HttpStatusCode.Unauthorized, bearer.status)
    }

    @Test
    fun `启用入口安全码时沙箱 iframe 的公开静态资源不带 Cookie 也放行`() = testApplication {
        setup(entryCode = "s3cret-path")
        val gatePage = top.zoyn.xkbot.web.auth.EntryGate.NOT_FOUND_HTML

        // 放行后交给真实路由：插件不存在可以是路由自己的 404，但不能是闸门的 404 页
        val asset = client.get("/plugin-assets/nope/1.0.0/x.js")
        assertTrue(asset.bodyAsText() != gatePage, "plugin-assets 被入口闸门拦截: ${asset.status}")
        val frameJs = client.get("/plugin-frame.js")
        assertTrue(frameJs.bodyAsText() != gatePage, "plugin-frame.js 被入口闸门拦截: ${frameJs.status}")

        // 写方法、路径穿越、宿主页仍被闸门挡住
        assertEquals(gatePage, client.get("/").bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.get("/").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/status").status)
        assertEquals(gatePage, client.get("/api/status").bodyAsText())
        assertEquals(gatePage, client.get("/plugin-frame.html").bodyAsText())
        assertEquals(gatePage, client.post("/plugin-assets/nope/1.0.0/x.js").bodyAsText())
        assertEquals(gatePage, client.get("/plugin-assets/%2e%2e/api/status").bodyAsText())
    }

    @Test
    fun `经可信代理 HTTPS 解锁时下发 __Host- 入口 Cookie`() = testApplication {
        setup(entryCode = "s3cret-path")
        val r = createClient { followRedirects = false }.get("/s3cret-path") {
            header("X-Test-Peer", "127.0.0.1:4000")
            header("X-Real-IP", "203.0.113.9")
            header("X-Forwarded-Proto", "https")
        }
        assertEquals(HttpStatusCode.Found, r.status)
        val cookie = setCookies(r).single()
        assertTrue(cookie.startsWith("__Host-xk_entry="), cookie)
        assertTrue(cookie.contains("; Secure"), cookie)
    }

    @Test
    fun `resetAccounts 清空账号 旧会话失效并回到初始化状态`() = testApplication {
        val env = setup()
        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())
        assertEquals(HttpStatusCode.OK, client.get("/api/auth/me") { header(HttpHeaders.Cookie, cookie) }.status)
        assertEquals("""{"required":false}""", client.get("/api/auth/setup").bodyAsText())

        assertEquals(1, env.server.resetAccounts())

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/auth/me") { header(HttpHeaders.Cookie, cookie) }.status)
        assertEquals("""{"required":true}""", client.get("/api/auth/setup").bodyAsText())
        assertTrue(client.login("X-Test-Peer" to "127.0.0.1:1").bodyAsText().contains("\"ok\":false"), "旧账号应已删除")

        // 新安装码可以完成初始化
        val fresh = env.firstRun.pendingCode!!
        val setupRes = client.submitSetup(fresh, username = "root")
        assertEquals(HttpStatusCode.OK, setupRes.status)
        assertTrue(setupRes.bodyAsText().contains("\"ok\":true"), setupRes.bodyAsText())
    }

    @Test
    fun `本机 HTTP 登录下发 xk_session 且响应体仍有 token`() = testApplication {
        setup()
        val r = client.login("X-Test-Peer" to "127.0.0.1:4000")
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue(r.bodyAsText().contains("\"token\":\""), "响应体应返回 token")
        val c = setCookies(r).single()
        assertTrue(c.startsWith("xk_session="), c)
        assertTrue(c.contains("HttpOnly") && c.contains("SameSite=Strict") && c.contains("Path=/"), c)
        assertFalse(c.contains("Secure"), "本机 HTTP 不带 Secure: $c")
        assertTrue(c.contains("Max-Age=${AccountStore.DEFAULT_SESSION_IDLE_MILLIS / 1000}"), c)
        assertEquals("no-store", r.headers[HttpHeaders.CacheControl])
        assertEquals(null, r.headers["Strict-Transport-Security"], "HTTP 不发 HSTS")
    }

    @Test
    fun `经可信代理 HTTPS 登录下发 __Host- Cookie 并发 HSTS`() = testApplication {
        setup()
        val r = client.login(
            "X-Test-Peer" to "127.0.0.1:4000",
            "X-Real-IP" to "203.0.113.9",
            "X-Forwarded-Proto" to "https",
        )
        val c = setCookies(r).single()
        assertTrue(c.startsWith("__Host-xk_session="), c)
        assertTrue(c.contains("; Secure"), c)
        assertEquals("max-age=31536000", r.headers["Strict-Transport-Security"])
    }

    @Test
    fun `登录审计与 session 记录真实客户端 IP 伪造头被忽略`() = testApplication {
        val env = setup()
        // 可信代理传来的真实 IP
        client.login("X-Test-Peer" to "127.0.0.1:4000", "X-Real-IP" to "203.0.113.9")
        // 不可信对端伪造 X-Real-IP
        client.login("X-Test-Peer" to "198.51.100.7:4000", "X-Real-IP" to "1.1.1.1")
        val targets = env.audit.snapshot(typePrefix = "account.login").map { it.target }
        assertTrue(targets.any { it.contains("from=203.0.113.9") }, targets.toString())
        assertTrue(targets.any { it.contains("from=198.51.100.7") }, targets.toString())
        assertFalse(targets.any { it.contains("1.1.1.1") }, targets.toString())
        assertEquals("admin", env.audit.snapshot(typePrefix = "account.login").first().actor)
    }

    @Test
    fun `Cookie 鉴权读请求不校验 Origin 写请求缺 Origin 403 并审计`() = testApplication {
        val env = setup()
        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())

        val me = client.get("/api/auth/me") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.OK, me.status)

        val noOrigin = client.post("/api/auth/logout") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.Forbidden, noOrigin.status)
        assertTrue(noOrigin.bodyAsText().contains("Origin 不匹配"))

        val badOrigin = client.post("/api/auth/logout") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Origin, "https://evil.example")
        }
        assertEquals(HttpStatusCode.Forbidden, badOrigin.status)
        // 降噪：同一 (ip, path) 只记一条
        assertEquals(1, env.audit.snapshot(typePrefix = "auth.origin").size)
    }

    @Test
    fun `未登录探测会话只回 401 不写鉴权失败审计`() = testApplication {
        val env = setup()
        // 登录页 / 外壳的守卫都要问一句「登录了吗」，未登录是正常答案
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/auth/me").status)
        assertTrue(env.audit.snapshot(typePrefix = "auth.fail").isEmpty(), "会话探测不该写 auth.fail")

        // 其它接口未登录仍是真实的鉴权失败
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/status").status)
        assertEquals(1, env.audit.snapshot(typePrefix = "auth.fail").size)
    }

    @Test
    fun `带无效会话凭据的 401 只审计不计入限流`() = testApplication {
        val env = setup()
        // 浏览器里的旧 Cookie：连续失败也不该把用户自己 429 / 封禁
        repeat(25) {
            val r = client.get("/api/status") { header(HttpHeaders.Cookie, "xk_session=deadbeef") }
            assertEquals(HttpStatusCode.Unauthorized, r.status)
        }
        // 降噪：同一 (ip, path, reason) 只记一条
        assertEquals(1, env.audit.snapshot(typePrefix = "auth.fail").size)
    }

    @Test
    fun `完全不带凭据的 401 仍按 IP 限流`() = testApplication {
        setup()
        // 扫描器 / 脚本探测：超过窗口上限（默认 60 秒 20 次）后 429
        val codes = (1..25).map { client.get("/api/status").status }
        assertTrue(HttpStatusCode.TooManyRequests in codes, codes.toString())
    }

    @Test
    fun `Cookie 登出 Origin 匹配 Host 时成功 清 Cookie 并吊销 session 审计带 actor`() = testApplication {
        val env = setup()
        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())
        val r = client.post("/api/auth/logout") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Host, "console.local:8090")
            header(HttpHeaders.Origin, "http://console.local:8090")
        }
        assertEquals(HttpStatusCode.OK, r.status)
        val cleared = setCookies(r)
        assertTrue(cleared.any { it.startsWith("xk_session=;") && it.contains("Max-Age=0") }, cleared.toString())
        assertEquals("admin", env.audit.snapshot(typePrefix = "account.logout").single().actor)

        val after = client.get("/api/auth/me") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.Unauthorized, after.status)
    }

    @Test
    fun `配置 public-url 时 Origin 必须与之相同`() = testApplication {
        setup(publicUrl = "https://bot.example.com/")
        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())
        val wrong = client.post("/api/plugins/x/load") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Host, "bot.example.com")
            header(HttpHeaders.Origin, "http://bot.example.com")
        }
        assertEquals(HttpStatusCode.Forbidden, wrong.status)
        val ok = client.post("/api/plugins/x/load") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Origin, "https://bot.example.com:443")
        }
        assertEquals(HttpStatusCode.OK, ok.status)
    }

    @Test
    fun `Bearer 写请求不要求 Origin 拿不到 call 的 lambda 审计也带 actor`() = testApplication {
        val env = setup()
        val body = client.login("X-Test-Peer" to "127.0.0.1:1").bodyAsText()
        val token = Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
        val r = client.post("/api/plugins/demo/load") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, r.status)
        val entry = env.audit.snapshot(typePrefix = "plugin.load").single()
        assertEquals("admin", entry.actor)
    }

    @Test
    fun `临时 manifest 规范化 isolation`() = testApplication {
        setup()
        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())
        val r = client.get("/api/ui/manifest") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.OK, r.status)
        val json = Json.parseToJsonElement(r.bodyAsText()).jsonObject
        assertEquals("0", json["rev"]!!.jsonPrimitive.content)
        assertEquals("iframe", json["isolation"]!!.jsonPrimitive.content)
        assertEquals("[]", json["plugins"].toString())
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/ui/manifest").status)
    }

    @Test
    fun `缓存头与安全头按路径区分`() = testApplication {
        setup()
        val index = client.get("/dashboard/logs")
        assertEquals(HttpStatusCode.OK, index.status)
        assertEquals("no-store", index.headers[HttpHeaders.CacheControl])
        assertEquals("nosniff", index.headers["X-Content-Type-Options"])
        assertEquals("same-origin", index.headers["Referrer-Policy"])
        val csp = index.headers["Content-Security-Policy"]!!
        assertTrue(csp.contains("frame-ancestors 'none'") && csp.contains("script-src 'self'"), csp)

        assertEquals("no-store", client.get("/").headers[HttpHeaders.CacheControl])

        val asset = client.get("/assets/xk-test-asset.js")
        assertEquals(HttpStatusCode.OK, asset.status)
        assertEquals("public, max-age=31536000, immutable", asset.headers[HttpHeaders.CacheControl])

        val missing = client.get("/assets/not-exist-123.js")
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals("no-store", missing.headers[HttpHeaders.CacheControl], "404 不能被 CDN 长缓存")

        assertEquals("public, max-age=3600", client.get("/xk-test.txt").headers[HttpHeaders.CacheControl])

        val frame = client.get("/plugin-frame.html")
        val frameCsp = frame.headers["Content-Security-Policy"]!!
        for (d in listOf("frame-ancestors 'self'", "script-src 'self'", "connect-src 'none'", "object-src 'none'", "base-uri 'none'")) {
            assertTrue(frameCsp.contains(d), "plugin-frame.html CSP 缺少 $d：$frameCsp")
        }

        val api = client.get("/api/status")
        assertEquals(HttpStatusCode.Unauthorized, api.status)
        assertEquals("no-store", api.headers[HttpHeaders.CacheControl])
    }

    @Test
    fun `部署统计 明文 HTTP 与缺真实 IP 头`() = testApplication {
        val env = setup()
        client.get("/") { header("X-Test-Peer", "198.51.100.7:1") }            // 公网明文 → plainHttp
        client.get("/") { header("X-Test-Peer", "127.0.0.1:1") }               // 本机明文、缺头 → missingRealIp
        client.get("/") {
            header("X-Test-Peer", "127.0.0.1:1")
            header("X-Real-IP", "203.0.113.9")
            header("X-Forwarded-Proto", "https")
        }                                                                       // 正常经代理 HTTPS
        assertEquals(1, env.stats.plainHttp24h)
        assertEquals(1, env.stats.missingRealIp24h)
    }

    @Test
    fun `WS 握手 Origin 不匹配 403`() = testApplication {
        setup()
        val body = client.login("X-Test-Peer" to "127.0.0.1:1").bodyAsText()
        val token = Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
        // Bearer 鉴权的 WS 握手同样校验 Origin；服务端 403 → 客户端握手失败
        val ws = createClient { install(WebSockets) }
        val err = runCatching {
            ws.webSocket("/ws/events", request = {
                bearerAuth(token)
                header(HttpHeaders.Origin, "https://evil.example")
            }) { error("不应握手成功") }
        }.exceptionOrNull()
        assertNotNull(err, "Origin 不匹配时 WS 握手应失败")
        // 拦截器在 Plugins 阶段、早于路由匹配：同一路径的普通请求可直接看到 403 状态与响应体
        val plain = client.get("/ws/events") {
            bearerAuth(token)
            header(HttpHeaders.Origin, "https://evil.example")
        }
        assertEquals(HttpStatusCode.Forbidden, plain.status)
        assertTrue(plain.bodyAsText().contains("Origin 不匹配"))
        // 缺 Origin 同样拒绝
        assertEquals(HttpStatusCode.Forbidden, client.get("/ws/events") { bearerAuth(token) }.status)
    }

    @Test
    fun `WS events 按 topics 推送 audit appended`() = testApplication {
        val env = setup()
        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())
        val ws = createClient { install(WebSockets) }
        ws.webSocket("/ws/events?topics=audit.*", request = {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Origin, "http://localhost")
        }) {
            withTimeout(5_000) { while (env.hub.subscriberCount == 0) delay(10) }
            env.hub.publish("bot.state", kotlinx.serialization.json.JsonPrimitive(1))
            env.audit.record("system", "test.event", "t", true, "hello")
            val frame = withTimeout(5_000) { incoming.receive() } as Frame.Text
            val json = Json.parseToJsonElement(frame.readText()).jsonObject
            assertEquals("audit.appended", json["topic"]!!.jsonPrimitive.content)
            assertNotNull(json["ts"])
            assertEquals("test.event", json["data"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        }
    }

    // ---------------- Bot 连接配置 ----------------

    @Test
    fun `Bot 连接配置读取需要登录 写入需要管理员且不泄露 token`() = testApplication {
        val profiles = mutableListOf(
            top.zoyn.xkbot.web.service.BotProfileDto(
                id = "bot-1",
                name = "生产",
                type = "forward",
                url = "ws://127.0.0.1:6700",
                tokenConfigured = true,
                connected = true,
                botId = 10001,
                lastHeartbeatAgoMs = 1200,
                sessionLabel = "forward:ws://127.0.0.1:6700",
                canReconnect = true,
            ),
        )
        val service = BotConnectionService(
            listProvider = { emptyList() },
            profileListProvider = { profiles.toList() },
            createProfileAction = { request ->
                top.zoyn.xkbot.web.service.BotProfileActionResult(true, "created")
            },
            deleteProfileAction = { id ->
                profiles.removeAll { it.id == id }
                top.zoyn.xkbot.web.service.BotProfileActionResult(true, "deleted")
            },
        )
        setup(botService = service)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/bots/profiles").status)

        val cookie = cookiePair(setCookies(client.login("X-Test-Peer" to "127.0.0.1:1")).single())
        val list = client.get("/api/bots/profiles") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.OK, list.status)
        val body = list.bodyAsText()
        assertTrue(body.contains("\"tokenConfigured\":true"), body)
        // 只断言"原文没漏出"，不断言字面量 secret：DTO 里有 secretConfigured 这类字段名
        assertFalse(body.contains("tk-9f2a-token-plain"), body)

        val create = client.post("/api/bots/profiles") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Host, "console.local:8090")
            header(HttpHeaders.Origin, "http://console.local:8090")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"新连接","type":"forward","url":"ws://127.0.0.1:6700","accessToken":"tk-9f2a-token-plain"}""")
        }
        assertEquals(HttpStatusCode.OK, create.status)
        assertFalse(create.bodyAsText().contains("tk-9f2a-token-plain"), create.bodyAsText())
    }
}
