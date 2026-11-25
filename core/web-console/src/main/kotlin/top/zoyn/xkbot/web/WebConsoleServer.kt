package top.zoyn.xkbot.web

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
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
import kotlin.time.Duration.Companion.seconds
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.account.FirstRunSetup
import top.zoyn.xkbot.web.auth.EntryGate
import top.zoyn.xkbot.web.auth.IpAllowStore
import top.zoyn.xkbot.web.auth.LoginRateLimiter
import top.zoyn.xkbot.web.auth.ClientAddressResolver
import top.zoyn.xkbot.web.auth.OriginPolicy
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.overview.OverviewService
import top.zoyn.xkbot.web.overview.PermissionState
import top.zoyn.xkbot.web.route.eventRoutes
import top.zoyn.xkbot.web.route.overviewRoutes
import top.zoyn.xkbot.web.route.requestRoutes
import top.zoyn.xkbot.web.route.uiRoutes
import top.zoyn.xkbot.web.route.pluginAssetRoutes
import top.zoyn.xkbot.web.route.pluginUiRoutes
import top.zoyn.xkbot.web.plugin.PluginConfigAccess
import top.zoyn.xkbot.web.plugin.WebUiRegistry
import top.zoyn.xkbot.web.service.RequestService
import top.zoyn.xkbot.web.service.DeploymentStats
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
import top.zoyn.xkbot.web.service.PermissionWebService
import top.zoyn.xkbot.web.service.PluginService
import top.zoyn.xkbot.web.service.StatusService

/**
 * Web 控制台服务器。
 *
 * 设计要点:
 * - 默认本地监听，启动时若配置 `host=0.0.0.0` 但 `allowRemote=false` 会强制改回 `127.0.0.1`
 * - 账号表为空时由 [firstRunSetup] 生成安装码，[start] 把初始化地址和安装码打印到日志
 * - 实时日志依赖 [LogStreamService.instance]（由 logback `MemoryLogAppender` 注入）
 * - 客户端 IP / HTTPS 判断统一走 [addressResolver]（可信代理后读转发头，见 API-CONTRACT §1.3）
 * - 安全响应头 / 缓存头见 [SecurityHeaders]；Origin 校验与审计 actor 见 [installRequestGuard]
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
    private val permissionWebService: PermissionWebService,
    private val ipAllowStore: IpAllowStore,
    private val auditPersistence: top.zoyn.xkbot.web.service.AuditPersistence? = null,
    /** 客户端地址解析（可信代理 / 真实 IP 头）。 */
    private val addressResolver: ClientAddressResolver = ClientAddressResolver(),
    /** `web-console.public-url`，用于 Origin 校验；空 = 与 Host 头比对。 */
    private val publicUrl: String = "",
    /** `web-console.plugin-isolation`：shadow / iframe。 */
    private val pluginIsolation: String = "shadow",
    /** `web-console.entry-code`：入口安全码；空 = 不启用。 */
    private val entryCode: String = "",
    /** 部署统计（明文 HTTP / 缺真实 IP 头）；null 则不统计。 */
    private val deploymentStats: DeploymentStats? = null,
    /** 统一事件通道；`/ws/events` 从这里订阅。 */
    private val eventHub: EventHub = EventHub(),
    /**
     * 总览聚合服务；null 时按已有组件构造一个只含安全 / 部署 / 日志 / 派发延迟 / 权限数据的默认实例
     * （Bot、插件、环境段为空）。
     */
    overviewService: OverviewService? = null,
    /** 申请处理服务；null 时 `/api/requests` 返回空列表、处理接口返回 ok=false。 */
    private val requestService: RequestService? = null,
    /** 插件页面注册表（P4）；null 时用一个空注册表（manifest 无插件条目）。 */
    webUiRegistry: WebUiRegistry? = null,
    /** 插件 `@Config` 访问（Tier 0 配置表单）；默认视所有插件为未加载。 */
    private val pluginConfigAccess: PluginConfigAccess = PluginConfigAccess.NONE,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(WebConsoleServer::class.java)
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    /** 实际使用的插件页面注册表。 */
    public val webUi: WebUiRegistry = webUiRegistry ?: WebUiRegistry(eventHub)

    /** 实际使用的总览服务（调用方可借此定时 [OverviewService.tick]）。 */
    public val overview: OverviewService = overviewService ?: OverviewService(
        deploymentStats = deploymentStats,
        requestStore = requestService?.store,
        latencyProvider = {
            val l = commandStatsService.snapshot().latency
            l?.p95Ms to (l?.sampleCount?.toLong() ?: 0L)
        },
        permissionFallback = {
            val s = permissionWebService.status()
            PermissionState(configured = s.provider, active = s.provider, available = s.available)
        },
    )

    /** 安全事件统计挂在审计流上（只挂一次，与 [configureModule] 调用次数无关）。 */
    private val securityListener: AutoCloseable = auditLogService.addListener(overview.securityStats::observe)

    /** 首次初始化（安装码）；账号表非空时 [FirstRunSetup.required] 恒为 false。 */
    internal val firstRunSetup: FirstRunSetup = FirstRunSetup(accountStore)

    /** 入口安全码；`entry-code` 为空或非法时不启用。 */
    internal val entryGate: EntryGate = EntryGate(entryCode)

    public fun start() {
        val effectiveHost = resolveHost()
        engine = embeddedServer(CIO, host = effectiveHost, port = port) {
            configureModule(this)
        }
        engine!!.start(wait = false)
        logger.info("Web 控制台已启动: http://{}:{}", effectiveHost, port)
        if (entryGate.enabled) {
            logger.warn("Web 控制台入口安全码已启用，浏览器需先访问 {} 解锁", "${effectiveBase(effectiveHost)}/${entryGate.code}")
        }
        announceSetup()
    }

    /**
     * 需要初始化时打印初始化横幅（启动时、[/web reset confirm] 重置后各调一次）。
     * 返回是否打印了。
     */
    public fun announceSetup(): Boolean {
        val code = firstRunSetup.pendingCode ?: return false
        logSetupBanner(code, effectiveBase(resolveHost()))
        return true
    }

    /** 对外访问基地址：优先 `public-url`，否则按实际监听地址拼 `http://host:port`。 */
    private fun effectiveBase(effectiveHost: String): String = publicUrl.trim().trimEnd('/').ifEmpty {
        val h = when (effectiveHost) {
            "0.0.0.0", "::", "[::]" -> "127.0.0.1"
            else -> if (effectiveHost.contains(':') && !effectiveHost.startsWith("[")) "[$effectiveHost]" else effectiveHost
        }
        "http://$h:$port"
    }

    /** 首次初始化提示：WARN 级别，避免被普通启动日志淹没。安装码不写审计。 */
    private fun logSetupBanner(code: String, base: String) {
        val line = "=".repeat(64)
        logger.warn(
            "\n{}\n  XkBot Web 控制台尚未初始化（还没有任何账号）\n" +
                "  在浏览器打开 {}/setup ，填写下面的安装码，自行设置管理员用户名和密码\n" +
                "  安装码：{}\n" +
                "  安装码仅本次启动有效，初始化完成后作废；重启会重新生成。\n{}",
            line, base, code, line,
        )
    }

    /** 当前 Web 账号数（`/web reset` 的确认提示用）。 */
    public fun accountCount(): Int = accountStore.listAccounts().size

    /**
     * 重置：删除全部 Web 账号与会话，重新生成安装码并打印初始化横幅。
     *
     * 重置后控制台回到「首次初始化」状态：现有浏览器会话全部失效，访问 `/setup` 用新安装码
     * 重新设置管理员用户名和密码。由控制台命令 `/web reset confirm` 调用。
     *
     * @return 被删除的账号数
     */
    public fun resetAccounts(): Int {
        val removed = accountStore.wipeAllAccounts()
        firstRunSetup.reset()
        announceSetup()
        logger.warn("Web 控制台账号已重置：删除 {} 个账号，等待重新初始化", removed)
        return removed
    }

    /** 安装插件与全部路由。[start] 内部调用；测试可直接装到 `testApplication` 上。 */
    internal fun configureModule(app: Application) {
        if (entryGate.invalid) {
            logger.error(
                "web-console.entry-code 不合法（只允许字母 / 数字 / _ / -，4–64 位），已按未启用处理",
            )
        }
        if (!ipAllowStore.allowAll) {
            logger.info("Web 控制台已启用 IP 白名单（按解析后的真实客户端 IP 判断，loopback 永久放行）")
        }
        if (allowRemote) {
            logger.warn(
                "Web 控制台允许远程直连；公网暴露会持续遭遇扫描 / 爆破。推荐保持 host=127.0.0.1、" +
                    "allow-remote=false，经 HTTPS 反向代理 + CDN 访问，并在 proxy.trusted-proxies 中只信任本机代理",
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
                        top.zoyn.xkbot.web.auth.AuthFailReason.ORIGIN_MISMATCH ->
                            "auth.origin" to "Origin 不匹配，已 403 拒绝"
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
            addressResolver = addressResolver,
        )
        val logStream = LogStreamService.instance
        val originPolicy = OriginPolicy(publicUrl)

        app.apply {
            install(SecurityHeaders) {
                resolver = addressResolver
                deploymentStats = this@WebConsoleServer.deploymentStats
            }
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    // 始终输出默认值字段（如空 list），避免前端访问 undefined 报错
                    encodeDefaults = true
                })
            }
            install(WebSockets) {
                // 心跳：避免 /ws/logs、/ws/events 空闲时被 CDN / 反向代理断开（API-CONTRACT §1.5）
                pingPeriodMillis = 30.seconds.inWholeMilliseconds
                timeoutMillis = 60.seconds.inWholeMilliseconds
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
            // 入口安全码：未解锁的请求一律 404（Plugins 阶段，早于 Origin 校验与路由）
            installEntryGate(entryGate, addressResolver)
            // Origin 校验 + 审计 actor 上下文（对 /api/、/ws/ 生效；Plugins 阶段，早于路由）
            installRequestGuard(auth, originPolicy)
            routing {
                // auth / accounts 必须最早注册：登录路径自身不要求已登录态
                authRoutes(
                    auth, accountStore, auditLogService, rateLimiter, ipAllowStore::isAllowed,
                    sessionMaxAgeSeconds = accountStore.sessionIdleMillis / 1000,
                    setup = firstRunSetup,
                )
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
                permissionRoutes(auth, permissionWebService)
                if (enableLogStream) {
                    logRoutes(auth, logStream)
                }
                eventRoutes(auth, eventHub)
                uiRoutes(auth, webUi, pluginIsolation)
                pluginUiRoutes(auth, webUi, auditLogService, pluginConfigAccess)
                pluginAssetRoutes(webUi)
                overviewRoutes(auth, overview, auditLogService)
                requestRoutes(auth, requestService)

                // 静态资源 + SPA fallback 合并处理：
                // - 带扩展名（如 /assets/foo.js、/favicon.ico）→ 从 classpath:web/ 读对应文件，找不到 404
                // - 不带扩展名（如 /、/dashboard、/dashboard/logs）→ 返回 index.html，让前端路由接管
                get("/") { serveSpa(call, "/") }
                get("/{...}") { serveSpa(call, call.request.path()) }
            }
        }
    }

    override fun close() {
        engine?.stop(gracePeriodMillis = 500, timeoutMillis = 2000)
        engine = null
        runCatching { securityListener.close() }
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
        val ip = addressResolver.resolve(call).ip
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
