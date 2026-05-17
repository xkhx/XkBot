package top.zoyn.xkbot.protocol

import kotlinx.coroutines.flow.Flow
import top.zoyn.xkbot.api.bot.Bot

/**
 * 协议适配器。
 *
 * 一个 Adapter 实例对应一个具体协议实现（如 OneBot v11）；可以管理多个连接，每个
 * 连接对应一个 [Bot]。
 */
public interface ProtocolAdapter {

    public val id: String

    public suspend fun start()
    public suspend fun stop()

    public fun bots(): Flow<Bot>
}
