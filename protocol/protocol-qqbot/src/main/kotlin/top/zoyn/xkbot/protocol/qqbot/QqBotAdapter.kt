package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.core.bot.BotRegistry
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.protocol.ProtocolAdapter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * QQ 官方 Bot 的物理连接快照，供 Web 控制台展示。
 *
 * @property sessionLabel 唯一标签，形如 `qq:102030405`
 * @property receiveMode 事件接收方式
 * @property isConnected 是否已完成握手
 * @property botId Bot 的数字 ID（即 AppID）
 * @property lastHeartbeatAtMs 最近一次事件/心跳时间
 * @property canReconnect 是否支持主动重连
 * @property webhookUrl Webhook 模式下需要配置到管理端的回调地址；WS 模式为 null
 */
public data class QqConnectionInfo(
    public val sessionLabel: String,
    public val receiveMode: QqReceiveMode,
    public val isConnected: Boolean,
    public val botId: Long?,
    public val lastHeartbeatAtMs: Long,
    public val canReconnect: Boolean,
    public val profileId: String? = null,
    public val name: String? = null,
    public val appId: String? = null,
    public val webhookUrl: String? = null,
    public val secretConfigured: Boolean = false,
)

/** [QqBotAdapter.reconnect] 的结果。 */
public sealed interface QqReconnectResult {
    public data object Success : QqReconnectResult
    public data object NotFound : QqReconnectResult
    public data class Failed(public val cause: Throwable) : QqReconnectResult
}

/**
 * QQ 官方 Bot 适配器。
 *
 * 一个 profile 对应一个 AppID 与一条连接（WS 网关或 Webhook 监听），与 `OneBotAdapter` 的结构对称：
 * 启动期注册、运行期可增删改，Bot 上下线同步到 [BotRegistry] 并回调控制台。
 */
public class QqBotAdapter(
    private val eventBus: EventBus,
    private val parentScope: CoroutineScope,
    private val botRegistry: BotRegistry,
    private val mapper: QqIdMapper,
    private val onPresenceChanged: ((botId: Long, connected: Boolean, sessionLabel: String) -> Unit)? = null,
    private val httpClientProvider: () -> HttpClient = { defaultHttpClient() },
    /** 框架级富字段发送观察者（聊天历史）；null 不记录。 */
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : ProtocolAdapter {

    private class Managed(
        val profile: QqBotProfile,
        val bot: Bot,
        val client: QqBotClient,
        val dispatcher: QqEventDispatcher,
        val gateway: QqGatewayClient?,
        val webhook: QqWebhookServer?,
        val http: HttpClient,
        var job: Job?,
    )

    private val logger: Logger = LoggerFactory.getLogger(QqBotAdapter::class.java)
    private val managed = ConcurrentHashMap<String, Managed>()
    private val lifecycleMutex = Mutex()
    private val botFlow = MutableSharedFlow<Bot>(replay = 0, extraBufferCapacity = 16)
    private val browsers = CopyOnWriteArrayList<QqWebhookServer>()

    @Volatile
    private var started = false

    override val id: String = "qq-official"

    /** 启动期注册 profile（尚未启动时调用）。 */
    public fun addProfile(profile: QqBotProfile): QqBotAdapter {
        check(!started) { "QqBotAdapter 已启动；运行期请使用 installProfile" }
        validate(profile)
        managed[profile.id] = create(profile)
        return this
    }

    /** 运行期新增 profile。 */
    public suspend fun installProfile(profile: QqBotProfile) {
        validate(profile)
        lifecycleMutex.withLock {
            check(started) { "QqBotAdapter 尚未启动" }
            check(!managed.containsKey(profile.id)) { "QQ 官方 Bot profile 已存在: ${profile.id}" }
            val m = create(profile)
            managed[profile.id] = m
            startManaged(m)
        }
    }

    /** 运行期替换 profile（先停旧的，再装新的）。 */
    public suspend fun replaceProfile(profile: QqBotProfile) {
        validate(profile)
        lifecycleMutex.withLock {
            check(started) { "QqBotAdapter 尚未启动" }
            managed.remove(profile.id)?.let { stopManaged(it) }
            val m = create(profile)
            managed[profile.id] = m
            startManaged(m)
        }
    }

    /** 运行期移除 profile。 */
    public suspend fun removeProfile(profileId: String): Boolean = lifecycleMutex.withLock {
        val m = managed.remove(profileId) ?: return@withLock false
        stopManaged(m)
        true
    }

    override suspend fun start(): Unit = lifecycleMutex.withLock {
        if (started) return@withLock
        started = true
        managed.values.forEach { startManaged(it) }
        logger.info(
            "QQ 官方 Bot 适配器已启动，profile 数={}{}",
            managed.size,
            if (managed.isEmpty()) "（未配置官方 Bot，如需接入请在控制台新增连接）" else "：" +
                managed.values.joinToString("，") { "${it.profile.name}(appId=${it.profile.appId},${it.profile.receiveMode})" },
        )
    }

    override suspend fun stop(): Unit = lifecycleMutex.withLock {
        if (!started) return@withLock
        started = false
        managed.values.forEach { stopManaged(it) }
        managed.clear()
    }

    override fun bots(): Flow<Bot> = botFlow

    /** 当前所有连接的只读快照。 */
    public fun connectionInfos(): List<QqConnectionInfo> = managed.values.map { m ->
        QqConnectionInfo(
            sessionLabel = sessionLabelOf(m.profile),
            receiveMode = m.profile.receiveMode,
            isConnected = m.client.isConnected,
            botId = m.profile.botId,
            lastHeartbeatAtMs = m.client.lastHeartbeatAt,
            canReconnect = m.profile.receiveMode == QqReceiveMode.WEBSOCKET,
            profileId = m.profile.id,
            name = m.profile.name,
            appId = m.profile.appId,
            webhookUrl = webhookUrlOf(m.profile),
            secretConfigured = m.profile.clientSecret.isNotEmpty(),
        )
    }

    /** 主动重连。 */
    public suspend fun reconnect(sessionLabel: String): QqReconnectResult = lifecycleMutex.withLock {
        val m = managed.values.firstOrNull { sessionLabelOf(it.profile) == sessionLabel }
            ?: return@withLock QqReconnectResult.NotFound
        return@withLock try {
            when {
                m.gateway != null -> m.gateway.reconnect()
                m.webhook != null -> {
                    m.webhook.stop()
                    m.webhook.start()
                }
                else -> Unit
            }
            QqReconnectResult.Success
        } catch (t: Throwable) {
            QqReconnectResult.Failed(t)
        }
    }

    /** 按 Bot 数字 ID 取客户端，供群管理服务与 `/qqid` 使用。 */
    public fun clientOf(botId: Long): QqBotClient? =
        managed.values.firstOrNull { it.profile.botId == botId }?.client

    /** 按 profile ID 取客户端。 */
    public fun clientOfProfile(profileId: String): QqBotClient? = managed[profileId]?.client

    /** 当前已配置的 profile（脱敏，不含 secret）。 */
    public fun profiles(): List<QqBotProfile> = managed.values.map { it.profile }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private fun sessionLabelOf(profile: QqBotProfile): String = "qq:${profile.appId}"

    private fun webhookUrlOf(profile: QqBotProfile): String? =
        if (profile.receiveMode == QqReceiveMode.WEBHOOK) {
            "http://${profile.webhookHost}:${profile.webhookPort}${profile.webhookPath}"
        } else {
            null
        }

    private fun validate(profile: QqBotProfile) {
        require(profile.appId.all { it.isDigit() }) { "AppID 必须是纯数字：${profile.appId}" }
        require(profile.botId > 0L) { "AppID 无法解析为 Bot ID：${profile.appId}" }
        if (started) {
            val clash = botRegistry.all().firstOrNull { it.id == profile.botId && it.platform != id }
            require(clash == null) {
                "Bot ID ${profile.botId} 已被 ${clash?.platform} 连接占用，请检查 AppID 是否与某个 QQ 号冲突"
            }
        }
    }

    private fun create(profile: QqBotProfile): Managed {
        val http = httpClientProvider()
        val auth = QqAuth(
            appId = profile.appId,
            clientSecret = profile.clientSecret,
            http = http,
            apiBase = profile.apiBase,
        )
        val api = QqOpenApi(auth = auth, http = http, apiBase = profile.apiBase)
        val client = QqBotClient(profile = profile, api = api, mapper = mapper, messageObserver = messageObserver)
        val bot = QqBot(id = profile.botId, client = client)
        val dispatcher = QqEventDispatcher(
            profile = profile,
            bot = bot,
            client = client,
            mapper = mapper,
            eventBus = eventBus,
        )
        val gateway = if (profile.receiveMode == QqReceiveMode.WEBSOCKET) {
            QqGatewayClient(
                profile = profile,
                auth = auth,
                api = api,
                dispatcher = dispatcher,
                botClient = client,
                http = http,
                scope = parentScope,
                onPresence = { connected, label ->
                    onPresenceChanged?.invoke(profile.botId, connected, label)
                    if (connected) {
                        botRegistry.register(bot)
                        botFlow.tryEmit(bot)
                    } else {
                        botRegistry.unregister(profile.botId)
                    }
                },
            )
        } else {
            null
        }
        val webhook = if (profile.receiveMode == QqReceiveMode.WEBHOOK) {
            QqWebhookServer(
                profile = profile,
                dispatcher = dispatcher,
                bot = bot,
                client = client,
                scope = parentScope,
                onPresence = { connected, label ->
                    onPresenceChanged?.invoke(profile.botId, connected, label)
                    if (connected) {
                        botRegistry.register(bot)
                        botFlow.tryEmit(bot)
                    } else {
                        botRegistry.unregister(profile.botId)
                    }
                },
            )
        } else {
            null
        }
        return Managed(profile, bot, client, dispatcher, gateway, webhook, http, null)
    }

    private suspend fun startManaged(m: Managed) {
        m.gateway?.start()
        m.webhook?.start()
        logger.info(
            "QQ 官方 Bot 连接启动：{}（{}，appId={}）",
            m.profile.name, m.profile.receiveMode, m.profile.appId,
        )
    }

    private suspend fun stopManaged(m: Managed) {
        m.gateway?.stop()
        m.webhook?.stop()
        botRegistry.unregister(m.profile.botId)
        m.job?.cancelAndJoin()
        // 关闭该 profile 独占的 HttpClient，释放 CIO 的连接池与线程
        runCatching { m.http.close() }
            .onFailure { logger.debug("关闭 QQ 官方 Bot HTTP 客户端失败：{}", it.message) }
        logger.info("QQ 官方 Bot 连接已停止：{}（appId={}）", m.profile.name, m.profile.appId)
    }

    public companion object {
        /**
         * 适配器默认的 Ktor 客户端：OkHttp 引擎 + WebSocket。
         *
         * framework-CL 上现在只有 Ktor 带来的 OkHttp 5.x；LuckPerms 的 OkHttp 3.14.9 已由
         * lp-CL 隔离，两者不会在同一 ClassLoader 里争抢 `okhttp3.*`。
         */
        public fun defaultHttpClient(): HttpClient = HttpClient(OkHttp) { install(WebSockets) }
    }
}
