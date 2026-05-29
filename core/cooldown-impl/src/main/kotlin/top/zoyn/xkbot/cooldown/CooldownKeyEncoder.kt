package top.zoyn.xkbot.cooldown

import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.encoded

/**
 * 把 [CooldownKey] 序列化为稳定字符串，作为 Caffeine cache 与 KV 的统一 key。
 *
 * 实际编码逻辑已上移到 command-api 的 [CooldownKey.encoded]，让 fallback 内存实现与
 * Caffeine 实现共用同一格式；本对象保留作 cooldown-impl 内的调用入口（向后兼容）。
 *
 * 形如：`u:123` / `g:456` / `b:789` / `*`（全局单桶）/ `s:custom` / `c:[u:123|g:456]`
 *
 * 仅供框架内部使用；插件不应直接依赖这个格式。
 */
internal object CooldownKeyEncoder {

    fun encode(key: CooldownKey): String = key.encoded()
}
