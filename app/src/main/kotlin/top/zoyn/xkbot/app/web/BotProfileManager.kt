package top.zoyn.xkbot.app.web

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.web.service.BotConnectionService
import top.zoyn.xkbot.web.service.BotProfileActionResult
import top.zoyn.xkbot.web.service.BotProfileDto
import top.zoyn.xkbot.web.service.BotProfileRequest

/**
 * Bot 连接配置的运行期协调器：把控制台写操作落到持久化文件 + 运行中的 OneBot 适配器。
 *
 * 先校验、再持久化，最后应用运行期变更；运行期失败会回滚持久化快照，避免出现
 * “重启后生效但当前没生效”的半成功状态。
 */
public class BotProfileManager(
    private val store: BotProfileStore,
    private val runtime: BotProfileRuntime,
) {

    private val logger = LoggerFactory.getLogger(BotProfileManager::class.java)
    private val lock = Mutex()

    /** 由 [top.zoyn.xkbot.app.BootstrapMain] 注入的实际适配器操作；适配器未启用时返回失败。 */
    public interface BotProfileRuntime {
        public suspend fun install(profile: BotProfileRecord)
        public suspend fun replace(profile: BotProfileRecord)
        public suspend fun remove(id: String)
        public fun list(): List<BotProfileDto>
    }

    public fun profiles(): List<BotProfileDto> = runtime.list()

    public suspend fun create(request: BotProfileRequest): BotProfileActionResult = lock.withLock {
        val records = store.load().toMutableList()
        val record = toRecord(
            id = store.newId(records.map { it.id }),
            request = request,
            previous = null,
        ) ?: return@withLock invalidRequest()
        records += record
        return@withLock applyAndPersist(records, record.id, isCreate = true) { runtime.install(record) }
    }

    public suspend fun update(id: String, request: BotProfileRequest): BotProfileActionResult = lock.withLock {
        val records = store.load().toMutableList()
        val index = records.indexOfFirst { it.id == id }
        if (index < 0) return@withLock BotProfileActionResult(false, "找不到连接配置: $id")
        val record = toRecord(id = id, request = request, previous = records[index])
            ?: return@withLock invalidRequest()
        records[index] = record
        return@withLock applyAndPersist(records, id, isCreate = false) { runtime.replace(record) }
    }

    public suspend fun delete(id: String): BotProfileActionResult = lock.withLock {
        val records = store.load().toMutableList()
        val index = records.indexOfFirst { it.id == id }
        if (index < 0) return@withLock BotProfileActionResult(false, "找不到连接配置: $id")
        val removed = records.removeAt(index)
        return@withLock applyAndPersist(records, id, isCreate = false) { runtime.remove(id) }
            .copy(message = if (removed.type == "reverse") "已删除监听配置，相关入站会话已断开" else "已删除连接配置")
    }

    private suspend fun applyAndPersist(
        records: List<BotProfileRecord>,
        id: String,
        isCreate: Boolean,
        apply: suspend () -> Unit,
    ): BotProfileActionResult {
        val previous = runCatching { store.load() }.getOrElse { emptyList() }
        return try {
            store.save(records)
            apply()
            BotProfileActionResult(
                ok = true,
                message = if (isCreate) "连接配置已创建" else "连接配置已保存",
                profile = profiles().firstOrNull { it.id == id },
            )
        } catch (t: Throwable) {
            logger.warn("应用 Bot 连接配置 {} 失败: {}", id, t.message)
            runCatching { store.save(previous) }
                .onFailure { logger.error("回滚 Bot 连接配置失败", it) }
            BotProfileActionResult(false, t.message ?: "应用连接配置失败")
        }
    }

    private fun toRecord(id: String, request: BotProfileRequest, previous: BotProfileRecord?): BotProfileRecord? {
        val name = request.name.trim()
        if (name.isEmpty()) return null
        val token = when {
            request.clearAccessToken -> ""
            !request.accessToken.isNullOrBlank() -> request.accessToken.orEmpty().trim()
            else -> previous?.accessToken.orEmpty()
        }
        return when (request.type) {
            "forward" -> {
                val url = request.url.trim()
                if (!url.startsWith("ws://") && !url.startsWith("wss://")) return null
                BotProfileRecord(id = id, name = name, type = "forward", url = url, accessToken = token)
            }
            "reverse" -> {
                val host = request.host.trim()
                val path = normalizePath(request.path)
                if (host.isEmpty() || request.port !in 1..65535 || path == null) return null
                // 与 OneBotReverseWsServer 一致：非回环监听不接受匿名入站
                if (!isLoopbackHost(host) && token.isEmpty()) return null
                BotProfileRecord(
                    id = id,
                    name = name,
                    type = "reverse",
                    host = host,
                    port = request.port,
                    path = path,
                    accessToken = token,
                )
            }
            "qq-official" -> toQqRecord(id, name, request, previous)

            else -> null
        }
    }

    private fun toQqRecord(id: String, name: String, request: BotProfileRequest, previous: BotProfileRecord?): BotProfileRecord? {
        val appId = request.appId.trim()
        // AppID 同时也是框架内的 Bot ID，必须是纯数字
        if (appId.isEmpty() || !appId.all { it.isDigit() }) return null
        val secret = when {
            request.clearClientSecret -> ""
            !request.clientSecret.isNullOrBlank() -> request.clientSecret.orEmpty().trim()
            else -> previous?.clientSecret.orEmpty()
        }
        if (secret.isEmpty()) return null
        val mode = if (request.receiveMode == "webhook") "webhook" else "websocket"
        if (mode == "webhook") {
            if (request.webhookPort !in 1..65535) return null
            if (!request.webhookPath.startsWith("/")) return null
        }
        return BotProfileRecord(
            id = id,
            name = name,
            type = "qq-official",
            appId = appId,
            clientSecret = secret,
            receiveMode = mode,
            webhookHost = request.webhookHost.trim().ifEmpty { "0.0.0.0" },
            webhookPort = if (mode == "webhook") request.webhookPort else 0,
            webhookPath = request.webhookPath.trim().ifEmpty { "/qqbot/callback" },
            memberEvents = request.memberEvents,
            interaction = request.interaction,
            allowActiveMessage = request.allowActiveMessage,
            degradeUnsupported = request.degradeUnsupported,
            apiBase = request.apiBase.trim().ifEmpty { "https://api.bot.qq.com" },
        )
    }

    private fun normalizePath(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val path = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return path
    }

    private fun isLoopbackHost(raw: String): Boolean {
        val host = raw.removePrefix("[").substringBefore("]").substringBefore("%").lowercase()
        return host == "localhost" || host == "::1" || host.startsWith("127.")
    }

    private fun invalidRequest() =
        BotProfileActionResult(
            false,
            "连接配置无效：检查名称、URL 或监听 host/port/path；非回环反向监听必须设置 Access Token；" +
                "QQ 官方 Bot 需要纯数字 AppID 与 AppSecret，Webhook 模式还需要合法端口与以 / 开头的路径",
        )
}
