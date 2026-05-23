package top.zoyn.xkbot.app

import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.command.CommandStats

/**
 * 基于 [KeyValueStore] 的命令统计持久化实现。
 *
 * 存储格式: key = `cmd-stats/<命令名>`, value = `<count>:<lastExecutedAt>` 的 UTF-8 字节。
 */
internal class KvCommandStatsPersistence(
    private val kv: KeyValueStore,
) : CommandStats.Persistence {

    private companion object {
        const val PREFIX = "cmd-stats/"
    }

    override suspend fun load(): Map<String, Pair<Long, Long>> {
        val keys = kv.list(PREFIX)
        val result = mutableMapOf<String, Pair<Long, Long>>()
        for (key in keys) {
            val name = key.removePrefix(PREFIX)
            val raw = kv.get(key) ?: continue
            val parts = raw.toString(Charsets.UTF_8).split(':', limit = 2)
            if (parts.size != 2) continue
            val count = parts[0].toLongOrNull() ?: continue
            val lastAt = parts[1].toLongOrNull() ?: continue
            result[name] = count to lastAt
        }
        return result
    }

    override suspend fun save(data: Map<String, Pair<Long, Long>>) {
        // 先删除已不存在的 key，再写入当前所有 key
        // 这样 CommandStats.clear() 后下次 flush 才能真正清空 KV
        val existingKeys = kv.list(PREFIX)
        val currentKeys = data.keys.map { "$PREFIX$it" }.toSet()
        for (key in existingKeys) {
            if (key !in currentKeys) kv.remove(key)
        }
        for ((name, pair) in data) {
            val value = "${pair.first}:${pair.second}".toByteArray(Charsets.UTF_8)
            kv.put("$PREFIX$name", value)
        }
    }
}
