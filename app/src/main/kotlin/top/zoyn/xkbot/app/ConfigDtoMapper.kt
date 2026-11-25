package top.zoyn.xkbot.app

import top.zoyn.xkbot.config.XkBotConfig

/**
 * `XkBotConfig` → `ConfigDto` 转换器（仅供 [BootstrapMain] / 单测用）。
 *
 * 抽到顶层 `internal` 单例方便单测验证：[BootstrapMain.Runtime] 是 private inner class，
 * 测试无法直接访问。
 *
 * 修改 `XkBotConfig` 字段时同步本对象；缺字段会让 Web 控制台展示不到新配置项。
 */
internal object ConfigDtoMapper {

    /**
     * 把 [XkBotConfig] 转换为只读 DTO，敏感字段（accessToken / adminToken / database.password）
     * 走 [mask] 打码。
     */
    fun toConfigDto(cfg: XkBotConfig): top.zoyn.xkbot.web.service.ConfigDto {
        return top.zoyn.xkbot.web.service.ConfigDto(
            database = top.zoyn.xkbot.web.service.DatabaseDto(
                driver = cfg.database.driver,
                url = cfg.database.url,
                user = cfg.database.user,
                password = mask(cfg.database.password),
                pool = top.zoyn.xkbot.web.service.PoolDto(
                    maxSize = cfg.database.pool.maxSize,
                    idleTimeoutMillis = cfg.database.pool.idleTimeoutMillis,
                ),
            ),
            permission = top.zoyn.xkbot.web.service.PermissionDto(
                provider = cfg.permission.provider,
                luckperms = top.zoyn.xkbot.web.service.LuckPermsDto(
                    storageMethod = cfg.permission.luckperms.storageMethod,
                    autoDownloadDeps = cfg.permission.luckperms.autoDownloadDeps,
                ),
                insufficientMessage = cfg.permission.insufficientMessage,
            ),
            command = top.zoyn.xkbot.web.service.CommandDto(prefixes = cfg.command.prefixes),
            serialization = top.zoyn.xkbot.web.service.SerializationDto(binary = cfg.serialization.binary),
            protocol = top.zoyn.xkbot.web.service.ProtocolDto(
                onebot = top.zoyn.xkbot.web.service.OneBotDto(
                    forwardWs = top.zoyn.xkbot.web.service.ForwardWsDto(
                        enabled = cfg.protocol.onebot.forwardWs.enabled,
                        url = cfg.protocol.onebot.forwardWs.url,
                        accessToken = mask(cfg.protocol.onebot.forwardWs.accessToken),
                        botId = cfg.protocol.onebot.forwardWs.botId,
                    ),
                    reverseWs = top.zoyn.xkbot.web.service.ReverseWsDto(
                        enabled = cfg.protocol.onebot.reverseWs.enabled,
                        host = cfg.protocol.onebot.reverseWs.host,
                        port = cfg.protocol.onebot.reverseWs.port,
                        path = cfg.protocol.onebot.reverseWs.path,
                        accessToken = mask(cfg.protocol.onebot.reverseWs.accessToken),
                    ),
                    sendRateLimit = top.zoyn.xkbot.web.service.SendRateLimitDto(
                        enabled = cfg.protocol.onebot.sendRateLimit.enabled,
                        perSecond = cfg.protocol.onebot.sendRateLimit.perSecond,
                        burst = cfg.protocol.onebot.sendRateLimit.burst,
                    ),
                ),
            ),
            webConsole = top.zoyn.xkbot.web.service.WebConsoleDto(
                enabled = cfg.webConsole.enabled,
                host = cfg.webConsole.host,
                port = cfg.webConsole.port,
                adminToken = mask(cfg.webConsole.adminToken),
                allowRemote = cfg.webConsole.allowRemote,
                enableLogStream = cfg.webConsole.enableLogStream,
                publicUrl = cfg.webConsole.publicUrl,
                pluginIsolation = cfg.webConsole.pluginIsolation,
                entryCode = mask(cfg.webConsole.entryCode),
                proxy = top.zoyn.xkbot.web.service.WebConsoleProxyDto(
                    trustedProxies = cfg.webConsole.proxy.trustedProxies,
                    clientIpHeader = cfg.webConsole.proxy.clientIpHeader,
                ),
            ),
            cooldowns = cfg.cooldowns.mapValues { (_, v) ->
                top.zoyn.xkbot.web.service.CooldownOverrideDto(
                    window = v.window,
                    capacity = v.capacity,
                    persistent = v.persistent,
                    strategy = v.strategy,
                )
            },
        )
    }

    /**
     * 敏感字段脱敏。
     *
     * - 空字符串保留为 `""`（保留"未设置"语义，让前端区分"未配置"和"已配置但已脱敏"）
     * - 默认值 `change-me` 也保留原样：让用户在 Web 上能看到"提示该改 token 了"
     * - 长度 ≤ 4 → `"****"`
     * - 长度 > 4 → 首 2 位 + `***` + 末 2 位
     */
    fun mask(secret: String): String = when {
        secret.isEmpty() -> ""
        secret == "change-me" -> secret
        secret.length <= 4 -> "****"
        else -> "${secret.take(2)}***${secret.takeLast(2)}"
    }
}
