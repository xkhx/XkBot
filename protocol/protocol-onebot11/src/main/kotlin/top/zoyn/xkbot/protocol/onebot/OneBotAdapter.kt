package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.protocol.ProtocolAdapter

/**
 * OneBot v11 协议适配器。第一版仅启动一个正向 WebSocket 连接。
 */
public class OneBotAdapter(
    public val client: OneBotForwardWsClient,
) : ProtocolAdapter {

    /** 直接暴露关联 Bot，便于外层注册到 BotRegistry。 */
    public val bot: top.zoyn.xkbot.api.bot.Bot get() = client.bot

    private val botFlow = MutableSharedFlow<Bot>(replay = 1, extraBufferCapacity = 4)

    override val id: String = "onebot11"

    override suspend fun start() {
        client.start()
        botFlow.tryEmit(client.bot)
    }

    override suspend fun stop() {
        client.close()
    }

    override fun bots(): Flow<Bot> = botFlow.asSharedFlow()

    public companion object {
        /**
         * 便捷构造：仅基于 [OneBotForwardWsClient] 的最小配置。
         */
        public fun forwardWs(
            url: String,
            accessToken: String,
            botId: Long,
            eventBus: EventBus,
            scope: CoroutineScope,
        ): OneBotAdapter = OneBotAdapter(
            OneBotForwardWsClient(
                url = url,
                accessToken = accessToken,
                botId = botId,
                eventBus = eventBus,
                parentScope = scope,
            )
        )
    }
}
