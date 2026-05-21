package top.zoyn.xkbot.cooldown

import top.zoyn.xkbot.api.command.cooldown.BotKey
import top.zoyn.xkbot.api.command.cooldown.CompositeKey
import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.GlobalKey
import top.zoyn.xkbot.api.command.cooldown.GroupKey
import top.zoyn.xkbot.api.command.cooldown.StringKey
import top.zoyn.xkbot.api.command.cooldown.UserKey

/**
 * 把 [CooldownKey] 序列化为稳定字符串，作为 Caffeine cache 与 KV 的统一 key。
 *
 * 形如: 
 * - `u:123`
 * - `g:456`
 * - `b:789`
 * - `*`（全局单桶）
 * - `s:custom`
 * - `c:[u:123|g:456]`
 *
 * 仅供框架内部使用；插件不应直接依赖这个格式。
 */
internal object CooldownKeyEncoder {

    fun encode(key: CooldownKey): String = when (key) {
        is UserKey -> "u:${key.qq}"
        is GroupKey -> "g:${key.groupId}"
        is BotKey -> "b:${key.botId}"
        GlobalKey -> "*"
        is StringKey -> "s:${key.value}"
        is CompositeKey -> "c:[" + key.parts.joinToString("|", transform = ::encode) + "]"
    }
}
