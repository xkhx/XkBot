package top.zoyn.xkbot.web

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.http.ContentType
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.auth.IpAllowStore
import top.zoyn.xkbot.web.auth.LoginRateLimiter
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.stripPort
import top.zoyn.xkbot.web.route.accountRoutes
import top.zoyn.xkbot.web.route.auditRoutes
import top.zoyn.xkbot.web.route.authRoutes
import top.zoyn.xkbot.web.route.botRoutes
import top.zoyn.xkbot.web.route.commandExecRoutes
import top.zoyn.xkbot.web.route.configRoutes
import top.zoyn.xkbot.web.route.cooldownRoutes
import top.zoyn.xkbot.web.route.groupRoutes
import top.zoyn.xkbot.web.route.logRoutes
import top.zoyn.xkbot.web.route.permissionRoutes
import top.zoyn.xkbot.web.route.pluginRoutes
import top.zoyn.xkbot.web.route.sessionRoutes
import top.zoyn.xkbot.web.route.statsRoutes
import top.zoyn.xkbot.web.route.statusRoutes
import top.zoyn.xkbot.web.service.AuditLogService
import top.zoyn.xkbot.web.service.BotConnectionService
import top.zoyn.xkbot.web.service.CommandExecService
import top.zoyn.xkbot.web.service.CommandStatsService
import top.zoyn.xkbot.web.service.ConfigService
import top.zoyn.xkbot.web.service.CooldownService
import top.zoyn.xkbot.web.service.GroupService
import top.zoyn.xkbot.web.service.LogStreamService
import top.zoyn.xkbot.web.service.LuckPermsService
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.StatusService

/**
 * Web 控制台服务器。
 *
 * 设计要点:
 * - 默认本地监听，启动时若配置 `host=0.0.0.0` 但 `allowRemote=false` 会强制改回 `127.0.0.1`
 * - 默认 token 警告: `change-me` 不阻止启动但日志 warn
 * - 实时日志依赖 [LogStreamService.instance]（由 logback `MemoryLogAppender` 注入）
 *
 * 生命周期由调用方（BootstrapMain）持有；[start] 非阻塞，[close] 等待 1 秒优雅关闭。
 */
public class WebConsoleServer(
    private val host: String,
    private val port: Int,
    private val allowRemote: Boolean,
    private val enableLogStream: Boolean,
    private val accountStore: AccountStore,
    private val statusService: StatusService,
    private val pluginService: PluginService,
    private val commandStatsService: CommandStatsService,
    private val botConnectionService: BotConnectionService,
    private val configService: ConfigService,
    private val cooldownService: CooldownService,
    private val groupService: GroupService,
    private val commandExecService: CommandExecService,
    private val auditLogService: AuditLogService,
    private val luckPermsService: LuckPermsService,
    private val ipAllowStore: IpAllowStore,
    private val auditPersistence: top.zoyn.xkbot.web.service.AuditPersistence? = null,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(WebConsoleServer::class.java)
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    public fun start() {
        val effectiveHost = resolveHost()

        if (!ipAllowStore.allowAll) {
            logger.info("Web 控制台已启用 IP 白名单，名单外来源一律 403（loopback 永久放行）")
        } else if (allowRemote) {
            logger.warn(
                "Web 控制台允许远程访问但白名单为空（放行所有）；公网暴露会持续遭遇扫描 / 爆破，" +
                    "强烈建议用 /web allow <ip> 添加白名单或放在反向代理 / 防火墙后",
            )
        }

        val rateLimiter = LoginRateLimiter()
        val auth = TokenAuth(
            accountStore = accountStore,
            onAuthFailed = { path, ip, reason ->
                // 401 / 403 经常是 token 过期 / 浏览器无 token 时的"轮询拉数据"，静态资源也会触发；
                // 只记 path 在 api / ws 前缀下的"明显失败"。TokenAuth 已对 (ip, path, reason) 做降噪聚合。
                if (path.startsWith("/api/") || path.startsWith("/ws/")) {
                    val (auditType, auditMsg) = when (reason) {
                        top.zoyn.xkbot.web.auth.AuthFailReason.IP_NOT_ALLOWED ->
                            "auth.deny" to "IP 不在白名单，已 403 拒绝"
                        top.zoyn.xkbot.web.auth.AuthFailReason.TOKEN_INVALID ->
                            "auth.fail" to "Token 鉴权失败"
                    }
                    auditLogService.record(
                        source = "web",
                        type = auditType,
                        target = "$path from $ip",
                        ok = false,
                        message = auditMsg,
                    )
                }
            },
            onIpBanned = { ip ->
                logger.warn("Web 控制台已封禁来源 IP {}（鉴权失败次数过高，疑似爆破 / 扫描）", ip)
                auditLogService.record(
                    source = "web",
                    type = "auth.ban",
                    target = "ip=$ip",
                    ok = false,
                    message = "鉴权失败累计超阈值，已临时封禁该 IP",
                )
            },
            rateLimiter = rateLimiter,
            ipAllowChecker = ipAllowStore::isAllowed,
        )
        val logStream = LogStreamService.instance

        engine = embeddedServer(CIO, host = effectiveHost, port = port) {
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    // 始终输出默认值字段（如空 list），避免前端访问 undefined 报错
                    encodeDefaults = true
                })
            }
            install(WebSockets) {
                contentConverter = io.ktor.serialization.kotlinx.KotlinxWebsocketSerializationConverter(Json)
            }
            install(StatusPages) {
                exception<Throwable> { call, cause ->
                    // 关停期间会触发大量协程取消异常，是预期行为，静默
                    if (cause is kotlinx.coroutines.CancellationException) return@exception
                    logger.warn("Web 控制台请求异常: {}", cause.message, cause)
                    call.respond(HttpStatusCode.InternalServerError, mapOf("error" to (cause.message ?: "internal error")))
                }
            }
            routing {
                // auth / accounts 必须最早注册：登录路径自身不要求已登录态
                authRoutes(auth, accountStore, auditLogService, rateLimiter, ipAllowStore::isAllowed)
                accountRoutes(auth, accountStore, auditLogService)
                sessionRoutes(auth, accountStore, auditLogService)
                statusRoutes(auth, statusService)
                pluginRoutes(auth, pluginService)
                statsRoutes(auth, commandStatsService)
                botRoutes(auth, botConnectionService)
                configRoutes(auth, configService)
                cooldownRoutes(auth, cooldownService)
                groupRoutes(auth, groupService)
                commandExecRoutes(auth, commandExecService)
                auditRoutes(auth, auditLogService, auditPersistence)
                permissionRoutes(auth, luckPermsService)
                if (enableLogStream) {
                    logRoutes(auth, logStream)
                }

                // 静态资源 + SPA fallback 合并处理：
                // - 带扩展名（如 /assets/foo.js、/favicon.ico）→ 从 classpath:web/ 读对应文件，找不到 404
                // - 不带扩展名（如 /、/dashboard、/dashboard/logs）→ 返回 index.html，让前端路由接管
                get("/") { serveSpa(call, "/") }
                get("/{...}") { serveSpa(call, call.request.path()) }
            }
        }

        engine!!.start(wait = false)
        logger.info("Web 控制台已启动: http://{}:{}", effectiveHost, port)
    }

    override fun close() {
        engine?.stop(gracePeriodMillis = 500, timeoutMillis = 2000)
        engine = null
        logger.info("Web 控制台已停止")
    }

    private fun resolveHost(): String {
        if (host == "0.0.0.0" && !allowRemote) {
            logger.warn("Web 控制台 host 配置为 0.0.0.0 但 allowRemote=false，强制改回 127.0.0.1")
            return "127.0.0.1"
        }
        return host
    }

    private fun guessContentType(filename: String): ContentType {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> ContentType.Text.Html
            "js", "mjs" -> ContentType.Application.JavaScript
            "css" -> ContentType.Text.CSS
            "json" -> ContentType.Application.Json
            "svg" -> ContentType.Image.SVG
            "png" -> ContentType.Image.PNG
            "jpg", "jpeg" -> ContentType.Image.JPEG
            "gif" -> ContentType.Image.GIF
            "ico" -> ContentType.Image.XIcon
            "woff" -> ContentType("font", "woff")
            "woff2" -> ContentType("font", "woff2")
            "ttf" -> ContentType("font", "ttf")
            "otf" -> ContentType("font", "otf")
            "txt" -> ContentType.Text.Plain
            "wasm" -> ContentType.Application.OctetStream
            else -> ContentType.Application.OctetStream
        }
    }

    /** 静态资源 + SPA fallback 处理。 */
    private suspend fun serveSpa(
        call: io.ktor.server.application.ApplicationCall,
        path: String,
    ) {
        // IP 白名单闸门：静态资源 / SPA 主页不走 token 鉴权，必须在这里独立校验，
        // 否则名单外来源能直接拿到 index.html（业务 /api、/ws 已在各自路由 verify 内校验）。
        val ip = stripPort(call.request.local.remoteAddress)
        if (!ipAllowStore.isAllowed(ip)) {
            call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden"))
            return
        }
        if (path.startsWith("/api/") || path.startsWith("/ws/")) {
            call.respond(HttpStatusCode.NotFound)
            return
        }
        val lastSegment = path.substringAfterLast('/')
        val isFile = lastSegment.contains('.')
        val resourcePath = if (isFile) "web${path}" else "web/index.html"
        val bytes = javaClass.classLoader.getResourceAsStream(resourcePath)?.readBytes()
        if (bytes == null) {
            call.respond(HttpStatusCode.NotFound)
            return
        }
        val contentType = if (isFile) guessContentType(lastSegment) else ContentType.Text.Html
        call.respondBytes(bytes, contentType)
    }
}
