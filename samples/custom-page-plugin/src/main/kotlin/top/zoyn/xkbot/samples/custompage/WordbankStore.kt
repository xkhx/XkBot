package top.zoyn.xkbot.samples.custompage

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * 词库条目（与前端 web-src/src/model.ts 的 `Entry` 一致）。
 *
 * - [match]：`exact`（整句相等）/ `contains`（包含）/ `regex`（java.util.regex，`find()` 语义）
 * - [replies]：至少一条非空，命中时随机取一条
 * - [hits] / [updatedAt] 由服务端维护，前端传了也忽略
 */
@Serializable
public data class WordEntry(
    val id: Long = 0,
    val pattern: String = "",
    val replies: List<String> = emptyList(),
    val match: String = "contains",
    val enabled: Boolean = true,
    val hits: Long = 0,
    val updatedAt: Long = 0,
)

/** 删除动作的请求体。 */
@Serializable
public data class IdRequest(val id: Long)

/**
 * 词库存储：内存 + `plugins/custom-page/wordbank.json`（整体写入，先写临时文件再替换）。
 */
public class WordbankStore(private val file: Path) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val entries = LinkedHashMap<Long, WordEntry>()
    private val compiled = HashMap<String, Pattern>()
    private var nextId = 1L

    init {
        if (Files.exists(file)) {
            val list = json.decodeFromString(ListSerializer(WordEntry.serializer()), Files.readString(file))
            list.forEach { entries[it.id] = it }
            nextId = (entries.keys.maxOrNull() ?: 0) + 1
        } else {
            seed()
        }
    }

    private fun seed() {
        val now = System.currentTimeMillis()
        listOf(
            WordEntry(pattern = "早安", replies = listOf("早上好！", "早呀，今天也要元气满满"), match = "contains"),
            WordEntry(pattern = "^签到$", replies = listOf("签到功能在 signin 插件里哦"), match = "regex"),
        ).forEach { e -> val id = nextId++; entries[id] = e.copy(id = id, updatedAt = now) }
        persist()
    }

    public fun all(): List<WordEntry> = synchronized(lock) { entries.values.toList() }

    /** 校验并保存；返回错误文案（不保存）或保存后的条目。 */
    public fun upsert(input: WordEntry): Result<WordEntry> = synchronized(lock) {
        val pattern = input.pattern.trim()
        val replies = input.replies.map { it.trim() }.filter { it.isNotEmpty() }
        val match = input.match.takeIf { it in MATCH_MODES } ?: return Result.failure(IllegalArgumentException("匹配方式只能是 exact / contains / regex"))
        if (pattern.isEmpty()) return Result.failure(IllegalArgumentException("触发词不能为空"))
        if (replies.isEmpty()) return Result.failure(IllegalArgumentException("至少填写一条回复"))
        if (match == "regex") {
            try {
                Pattern.compile(pattern)
            } catch (e: PatternSyntaxException) {
                return Result.failure(IllegalArgumentException("正则无效：${e.description}"))
            }
        }
        val existing = if (input.id > 0) entries[input.id] ?: return Result.failure(IllegalArgumentException("条目 ${input.id} 不存在")) else null
        val id = existing?.id ?: nextId++
        val saved = WordEntry(
            id = id, pattern = pattern, replies = replies, match = match, enabled = input.enabled,
            hits = existing?.hits ?: 0, updatedAt = System.currentTimeMillis(),
        )
        entries[id] = saved
        persist()
        Result.success(saved)
    }

    public fun delete(id: Long): Boolean = synchronized(lock) {
        val removed = entries.remove(id) != null
        if (removed) persist()
        removed
    }

    /** 找第一条命中的启用条目，命中次数 +1（每 10 次落盘一次）。 */
    public fun match(text: String): WordEntry? = synchronized(lock) {
        val hit = entries.values.firstOrNull { it.enabled && matches(it, text) } ?: return null
        val updated = hit.copy(hits = hit.hits + 1)
        entries[hit.id] = updated
        if (updated.hits % 10 == 0L) persist()
        updated
    }

    private fun matches(e: WordEntry, text: String): Boolean = when (e.match) {
        "exact" -> text.trim() == e.pattern
        "regex" -> runCatching { compiled.getOrPut(e.pattern) { Pattern.compile(e.pattern) }.matcher(text).find() }.getOrDefault(false)
        else -> text.contains(e.pattern)
    }

    /** 落盘（插件禁用时也调用，保存命中计数）。 */
    public fun persist(): Unit = synchronized(lock) {
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        Files.writeString(tmp, json.encodeToString(ListSerializer(WordEntry.serializer()), entries.values.toList()))
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        val MATCH_MODES = setOf("exact", "contains", "regex")
    }
}
