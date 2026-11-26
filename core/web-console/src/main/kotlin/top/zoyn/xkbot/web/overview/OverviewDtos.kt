package top.zoyn.xkbot.web.overview

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * `GET /api/overview` 响应体（API-CONTRACT §4）。时间戳均为 Unix 毫秒。
 */
@Serializable
public data class OverviewDto(
    val generatedAt: Long = 0,
    val attention: List<AttentionItem> = emptyList(),
    val checks: List<CheckResult> = emptyList(),
    val bots: List<OverviewBot> = emptyList(),
    val plugins: OverviewPlugins = OverviewPlugins(),
    val resources: OverviewResources = OverviewResources(),
    val security: OverviewSecurity = OverviewSecurity(),
    val env: OverviewEnv = OverviewEnv(),
    val logs: OverviewLogs = OverviewLogs(),
    val requestsPending: Int = 0,
)

/**
 * 「待处理」条目。[severity]：`danger` / `warn` / `info`。
 *
 * [at] 为契约外附加字段：问题发生时间（排序依据），0 = 未知。
 */
@Serializable
public data class AttentionItem(
    val id: String,
    val rule: String,
    val severity: String,
    val title: String,
    val detail: String = "",
    val actions: List<AttentionAction> = emptyList(),
    val at: Long = 0,
)

/**
 * 处理按钮。[kind]：`navigate`（[to] 为前端路由）、`bot.reconnect`（[target] = sessionLabel）、
 * `plugin.load` / `plugin.reload`（[target] = 插件 id）、`security.ack`。
 * [to] / [target] 不适用时不输出该字段。
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class AttentionAction(
    val label: String,
    val kind: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val to: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val target: String? = null,
    val primary: Boolean = false,
)

/** 检查规则抽屉的一行：规则名、阈值说明、当前值、是否触发。 */
@Serializable
public data class CheckResult(
    val id: String,
    val rule: String,
    val threshold: String,
    val value: String,
    val triggered: Boolean,
)

@Serializable
public data class OverviewBot(
    val selfId: Long = 0,
    val nickname: String = "",
    val connected: Boolean = false,
    val sessionLabel: String = "",
    val connectionType: String = "",
    val canReconnect: Boolean = false,
    val app: String = "",
    val appVersion: String = "",
    val protocolVersion: String = "",
    val friendCount: Int = 0,
    val groupCount: Int = 0,
    val lastHeartbeatAt: Long = 0,
    val offlineSince: Long? = null,
    val messagesIn: Long = 0,
    val messagesOut: Long = 0,
    val messagesFailed: Long = 0,
    /** `connection` / `listener` / `inbound`，与 `/api/bots` 一致。 */
    val role: String = "connection",
    /** inbound 所属监听器。 */
    val listenerLabel: String? = null,
    /** 该连接来自哪个管理 profile。 */
    val profileId: String? = null,
    /** inbound 的对端地址。 */
    val remoteAddress: String? = null,
)

/** 加载失败条目；`GET /api/plugins/failures` 返回同结构列表。 */
@Serializable
public data class PluginFailureDto(
    val id: String? = null,
    val file: String,
    val reason: String = "",
    val at: Long = 0,
)

@Serializable
public data class OverviewPlugins(
    val enabled: Int = 0,
    val total: Int = 0,
    val loadFailed: List<PluginFailureDto> = emptyList(),
    val runtimeErrors1h: Int = 0,
)

@Serializable
public data class OverviewResources(
    val heapUsedMb: Long = 0,
    val heapMaxMb: Long = 0,
    val cpuPercent: Double = 0.0,
    val threads: Int = 0,
    val diskFreeGb: Double = 0.0,
)

@Serializable
public data class OverviewSecurity(
    val authFail24h: Long = 0,
    val bans24h: Long = 0,
    val lastEventAt: Long = 0,
    val ackAt: Long = 0,
    val plainHttp24h: Long = 0,
    val missingRealIp24h: Long = 0,
    /** `admin-token` 是否仍为默认值。仅照实返回，部署安全检查不再据此报警（默认值会走安装码初始化）。 */
    val defaultToken: Boolean = false,
    /** 最近一次鉴权失败的来源 IP；未知为 null。 */
    val lastSourceIp: String? = null,
    /** 收到过带 `X-Forwarded-For` 的请求，但 `web-console.public-url` 未配置（Origin 退回与 Host 比对）。 */
    val proxiedWithoutPublicUrl: Boolean = false,
)

@Serializable
public data class OverviewEnv(
    val version: String = "",
    val kotlin: String = "",
    val jdk: String = "",
    val os: String = "",
    val cpuCores: Int = 0,
    val startedAt: Long = 0,
    val db: String = "",
    val poolActive: Int = 0,
    val poolMax: Int = 0,
    val dataDirMb: Long = 0,
    val logsDirMb: Long = 0,
    val publicUrl: String = "",
    val listen: String = "",
    val trustedProxies: List<String> = emptyList(),
    val clientIpHeader: String = "",
    /**
     * 访问链路（从外到内），只含能从配置推出的事实：publicUrl 的 host → 反向代理（可信代理列表）→ 监听地址。
     * 由 [accessChainOf] 生成。
     */
    val proxyChain: List<String> = emptyList(),
)

/**
 * 按配置推出访问链路：
 * - [publicUrl] 非空时第一项为其 host（解析不出 host 时用原值）
 * - [trustedProxies] 非空时加一项「反向代理（a, b）」
 * - 最后一项为 [listen]（为空则省略）
 */
public fun accessChainOf(publicUrl: String, trustedProxies: List<String>, listen: String): List<String> = buildList {
    val url = publicUrl.trim()
    if (url.isNotEmpty()) {
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        add(if (host.isNullOrBlank()) url else host)
    }
    val proxies = trustedProxies.map { it.trim() }.filter { it.isNotEmpty() }
    if (proxies.isNotEmpty()) add("反向代理（${proxies.joinToString(", ")}）")
    if (listen.isNotBlank()) add(listen.trim())
}

@Serializable
public data class OverviewLogs(
    val warn1h: Long = 0,
    val error1h: Long = 0,
)

@Serializable
public data class OkResponse(val ok: Boolean = true)
