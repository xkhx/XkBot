package top.zoyn.xkbot.core.bot

import top.zoyn.xkbot.api.bot.Bot
import java.util.concurrent.ConcurrentHashMap

/**
 * Bot 注册中心。
 *
 * 协议层启动一个连接后调用 [register] 注入 Bot；停止时 [unregister]。
 */
public class BotRegistry {

    private val bots: MutableMap<Long, Bot> = ConcurrentHashMap()

    public fun register(bot: Bot) {
        bots[bot.id] = bot
    }

    public fun unregister(id: Long) {
        bots.remove(id)
    }

    public fun get(id: Long): Bot? = bots[id]

    public fun all(): List<Bot> = bots.values.toList()

    public fun firstOrNull(): Bot? = bots.values.firstOrNull()

    public fun isEmpty(): Boolean = bots.isEmpty()
}
