package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment

/**
 * OneBot v11 消息段 ↔ JSON / CQ 码 互转。
 *
 * - [encodeArray]: 把 [Message] 转 OneBot array 形式 JSON。
 * - [decodeArray]: 从 OneBot array JSON 还原 [Message]。
 * - [encodeCq]: 转 CQ 码字符串。
 * - [decodeCq]: 从 CQ 码字符串解析。
 */
public object MessageCodec {

    public fun encodeArray(message: Message): JsonArray = buildJsonArray {
        for (seg in message.segments) {
            add(encodeSegment(seg))
        }
    }

    private fun encodeSegment(seg: MessageSegment): JsonElement = when (seg) {
        is MessageSegment.Text -> obj("text") { put("text", seg.text) }
        is MessageSegment.At -> obj("at") { put("qq", if (seg.all) "all" else seg.qq.toString()) }
        is MessageSegment.Image -> obj("image") {
            put("file", seg.file)
            seg.imageType?.let { put("type", it) }
            seg.url?.let { put("url", it) }
            seg.cache?.let { put("cache", bool01(it)) }
            seg.proxy?.let { put("proxy", bool01(it)) }
            seg.timeout?.let { put("timeout", it.toString()) }
        }
        is MessageSegment.Reply -> obj("reply") { put("id", seg.messageId) }
        is MessageSegment.Face -> obj("face") { put("id", seg.id.toString()) }
        is MessageSegment.Record -> obj("record") {
            put("file", seg.file)
            seg.magic?.let { put("magic", bool01(it)) }
            seg.url?.let { put("url", it) }
            seg.cache?.let { put("cache", bool01(it)) }
            seg.proxy?.let { put("proxy", bool01(it)) }
            seg.timeout?.let { put("timeout", it.toString()) }
        }
        is MessageSegment.Forward -> obj("forward") { put("id", seg.id) }
        is MessageSegment.Json -> obj("json") { put("data", seg.data) }
        is MessageSegment.Video -> obj("video") {
            put("file", seg.file)
            seg.url?.let { put("url", it) }
            seg.cache?.let { put("cache", bool01(it)) }
            seg.proxy?.let { put("proxy", bool01(it)) }
            seg.timeout?.let { put("timeout", it.toString()) }
        }
        is MessageSegment.Poke -> obj("poke") {
            put("type", seg.pokeType.toString())
            put("id", seg.id.toString())
            seg.name?.let { put("name", it) }
        }
        is MessageSegment.Music -> obj("music") {
            put("type", seg.musicType)
            if (seg.id.isNotEmpty()) put("id", seg.id)
            seg.url?.let { put("url", it) }
            seg.audio?.let { put("audio", it) }
            seg.title?.let { put("title", it) }
            seg.content?.let { put("content", it) }
            seg.image?.let { put("image", it) }
        }
        is MessageSegment.Xml -> obj("xml") { put("data", seg.data) }
        MessageSegment.Rps -> obj("rps") {}
        MessageSegment.Dice -> obj("dice") {}
        MessageSegment.Shake -> obj("shake") {}
        is MessageSegment.Anonymous -> obj("anonymous") {
            seg.ignore?.let { put("ignore", bool01(it)) }
        }
        is MessageSegment.Share -> obj("share") {
            put("url", seg.url)
            put("title", seg.title)
            seg.content?.let { put("content", it) }
            seg.image?.let { put("image", it) }
        }
        is MessageSegment.Contact -> obj("contact") {
            put("type", seg.contactType)
            put("id", seg.id)
        }
        is MessageSegment.Location -> obj("location") {
            put("lat", seg.lat)
            put("lon", seg.lon)
            seg.title?.let { put("title", it) }
            seg.content?.let { put("content", it) }
        }
        is MessageSegment.Node -> obj("node") {
            seg.id?.let { put("id", it) }
            seg.userId?.let { put("user_id", it.toString()) }
            seg.nickname?.let { put("nickname", it) }
            seg.content?.let { put("content", encodeArray(it)) }
        }
        is MessageSegment.Custom -> obj(seg.type) {
            seg.data.forEach { (k, v) -> put(k, v) }
        }
    }

    public fun decodeArray(json: JsonElement): Message {
        if (json !is JsonArray) return Message.EMPTY
        val segments = mutableListOf<MessageSegment>()
        for (entry in json) {
            if (entry !is JsonObject) continue
            val type = (entry["type"] as? JsonPrimitive)?.content ?: continue
            val data = entry["data"] as? JsonObject ?: JsonObject(emptyMap())
            segments += decodeSegment(type, data)
        }
        return Message(segments)
    }

    public fun decodeStringOrArray(json: JsonElement?): Message = when (json) {
        is JsonArray -> decodeArray(json)
        is JsonPrimitive -> if (json.isString) decodeCq(json.content) else Message.text(json.content)
        else -> Message.EMPTY
    }

    private fun decodeSegment(type: String, data: JsonObject): MessageSegment {
        val map = data.mapValues { (_, v) -> if (v is JsonPrimitive) v.content else v.toString() }
        return when (type) {
            "text" -> MessageSegment.Text(map["text"].orEmpty())
            "at" -> {
                val qq = map["qq"].orEmpty()
                MessageSegment.At(qq.toLongOrNull() ?: 0L, all = qq == "all")
            }
            "image" -> MessageSegment.Image(
                file = map["file"].orEmpty(),
                url = map["url"],
                imageType = map["type"],
                cache = map["cache"]?.toOneBotBoolean(),
                proxy = map["proxy"]?.toOneBotBoolean(),
                timeout = map["timeout"]?.toIntOrNull(),
            )
            "reply" -> MessageSegment.Reply(map["id"].orEmpty())
            "face" -> MessageSegment.Face(map["id"]?.toIntOrNull() ?: 0)
            "record" -> MessageSegment.Record(
                file = map["file"].orEmpty(),
                magic = map["magic"]?.toOneBotBoolean(),
                url = map["url"],
                cache = map["cache"]?.toOneBotBoolean(),
                proxy = map["proxy"]?.toOneBotBoolean(),
                timeout = map["timeout"]?.toIntOrNull(),
            )
            "forward" -> MessageSegment.Forward(map["id"].orEmpty())
            "json" -> MessageSegment.Json(map["data"].orEmpty())
            "video" -> MessageSegment.Video(
                file = map["file"].orEmpty(),
                url = map["url"],
                cache = map["cache"]?.toOneBotBoolean(),
                proxy = map["proxy"]?.toOneBotBoolean(),
                timeout = map["timeout"]?.toIntOrNull(),
            )
            "poke" -> MessageSegment.Poke(
                pokeType = map["type"]?.toIntOrNull() ?: 0,
                id = map["id"]?.toIntOrNull() ?: 0,
                name = map["name"],
            )
            "music" -> MessageSegment.Music(
                musicType = map["type"].orEmpty(),
                id = map["id"].orEmpty(),
                url = map["url"],
                audio = map["audio"],
                title = map["title"],
                image = map["image"],
                content = map["content"],
            )
            "xml" -> MessageSegment.Xml(map["data"].orEmpty())
            "rps" -> MessageSegment.Rps
            "dice" -> MessageSegment.Dice
            "shake" -> MessageSegment.Shake
            "anonymous" -> MessageSegment.Anonymous(ignore = map["ignore"]?.toOneBotBoolean())
            "share" -> MessageSegment.Share(
                url = map["url"].orEmpty(),
                title = map["title"].orEmpty(),
                content = map["content"],
                image = map["image"],
            )
            "contact" -> MessageSegment.Contact(
                contactType = map["type"].orEmpty(),
                id = map["id"].orEmpty(),
            )
            "location" -> MessageSegment.Location(
                lat = map["lat"].orEmpty(),
                lon = map["lon"].orEmpty(),
                title = map["title"],
                content = map["content"],
            )
            "node" -> decodeNode(data, map)
            else -> MessageSegment.Custom(type, map.filterValues { it.isNotEmpty() })
        }
    }

    private fun decodeNode(data: JsonObject, map: Map<String, String>): MessageSegment.Node {
        val content = when (val raw = data["content"]) {
            is JsonArray -> decodeArray(raw)
            is JsonPrimitive -> if (raw.isString) decodeCq(raw.content) else Message.text(raw.content)
            else -> null
        }
        return MessageSegment.Node(
            id = map["id"],
            userId = map["user_id"]?.toLongOrNull(),
            nickname = map["nickname"],
            content = content,
        )
    }

    public fun encodeCq(message: Message): String = message.toCQString()

    /** 解析形如 `hi[CQ:at,qq=1]bye` 的字符串。 */
    public fun decodeCq(text: String): Message {
        val segments = mutableListOf<MessageSegment>()
        var i = 0
        val buf = StringBuilder()
        while (i < text.length) {
            val ch = text[i]
            if (ch == '[' && text.startsWith("[CQ:", i)) {
                if (buf.isNotEmpty()) {
                    segments += MessageSegment.Text(unescape(buf.toString()))
                    buf.setLength(0)
                }
                val end = text.indexOf(']', i)
                if (end < 0) {
                    buf.append(ch); i++; continue
                }
                val body = text.substring(i + 4, end)
                val parts = body.split(',')
                val type = parts[0]
                val data = mutableMapOf<String, String>()
                for (j in 1 until parts.size) {
                    val eq = parts[j].indexOf('=')
                    if (eq <= 0) continue
                    data[parts[j].substring(0, eq)] = unescape(parts[j].substring(eq + 1))
                }
                segments += decodeSegment(type, JsonObject(data.mapValues { JsonPrimitive(it.value) }))
                i = end + 1
            } else {
                buf.append(ch)
                i++
            }
        }
        if (buf.isNotEmpty()) segments += MessageSegment.Text(unescape(buf.toString()))
        return Message(segments)
    }

    private fun unescape(s: String): String =
        s.replace("&amp;", "&")
            .replace("&#91;", "[")
            .replace("&#93;", "]")
            .replace("&#44;", ",")

    private fun String.toOneBotBoolean(): Boolean? = when (lowercase()) {
        "1", "yes", "true" -> true
        "0", "no", "false" -> false
        else -> null
    }

    private fun bool01(value: Boolean): String = if (value) "1" else "0"

    private inline fun obj(type: String, build: JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("type", type)
            put("data", buildJsonObject(build))
        }
}
