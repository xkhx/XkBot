package top.zoyn.xkbot.app.web

import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.qqbot.QqPlatform
import top.zoyn.xkbot.protocol.onebot.OneBotAdapter
import top.zoyn.xkbot.protocol.onebot.OneBotConnectionInfo
import top.zoyn.xkbot.protocol.qqbot.QqBotAdapter
import top.zoyn.xkbot.protocol.qqbot.QqConnectionInfo
import top.zoyn.xkbot.protocol.qqbot.QqReceiveMode
import top.zoyn.xkbot.web.service.BotInfo

/**
 * Bot 连接信息的唯一聚合点。
 *
 * `/api/status`、`/api/bots`、总览 `/api/overview` 都用它，避免出现「`/bots` 能看到 QQ 官方 Bot，
 * 总览却只有 OneBot」这种两套规则各写一份的问题。
 *
 * 数据来源：
 * - OneBot 适配器：正向连接一条，反向监听器按入站会话展开成多条（见 [OneBotConnectionInfo.role]）
 * - QQ 官方 Bot 适配器：每个 profile 一条（WS / Webhook）
 * - 两个适配器都没有任何连接时，退回「已注册的 Bot」列表（老行为，不带连接维度）
 */
public class BotInfoAggregator(
    private val oneBotInfos: () -> List<OneBotConnectionInfo>,
    private val qqInfos: () -> List<QqConnectionInfo>,
    private val registeredBots: () -> List<Bot>,
    private val now: () -> Long = System::currentTimeMillis,
) {

    public companion object {
        /** 从适配器实例取数据；适配器尚未创建（null）时视为没有连接。 */
        public fun fromAdapters(
            oneBotProvider: () -> OneBotAdapter?,
            qqProvider: () -> QqBotAdapter?,
            registeredBots: () -> List<Bot>,
        ): BotInfoAggregator = BotInfoAggregator(
            oneBotInfos = { oneBotProvider()?.connectionInfos().orEmpty() },
            qqInfos = { qqProvider()?.connectionInfos().orEmpty() },
            registeredBots = registeredBots,
        )
    }

    public fun infos(): List<BotInfo> {
        val oneBot = oneBotInfos()
        val qq = qqInfos()
        val bots = registeredBots()
        if (oneBot.isEmpty() && qq.isEmpty()) {
            return bots.map { BotInfo(id = it.id, platform = it.platform, connected = true) }
        }

        val platformById = bots.associate { it.id to it.platform }
        val nowMs = now()

        val fromOneBot = oneBot.map { info ->
            val botId = info.botId ?: 0L
            BotInfo(
                id = botId,
                platform = platformById[botId].orEmpty(),
                sessionLabel = info.sessionLabel,
                connectionType = info.connectionType.name.lowercase(),
                connected = info.isConnected,
                lastHeartbeatAgoMs = ago(info.lastHeartbeatAtMs, nowMs),
                canReconnect = info.canReconnect,
                role = info.role,
                listenerLabel = info.listenerLabel,
                profileId = info.profileId,
                remoteAddress = info.remoteAddress,
            )
        }

        val fromQq = qq.map { info ->
            val botId = info.botId ?: 0L
            BotInfo(
                id = botId,
                platform = platformById[botId] ?: QqPlatform.PLATFORM,
                sessionLabel = info.sessionLabel,
                connectionType = if (info.receiveMode == QqReceiveMode.WEBHOOK) "qq-webhook" else "qq-ws",
                connected = info.isConnected,
                lastHeartbeatAgoMs = ago(info.lastHeartbeatAtMs, nowMs),
                canReconnect = info.canReconnect,
                profileId = info.profileId,
            )
        }

        // 账号（有 selfId 的）排前面，监听器占位放最后
        return (fromOneBot + fromQq).sortedBy { if (it.id == 0L) 1 else 0 }
    }

    private fun ago(atMs: Long, nowMs: Long): Long? = if (atMs > 0L) nowMs - atMs else null
}
