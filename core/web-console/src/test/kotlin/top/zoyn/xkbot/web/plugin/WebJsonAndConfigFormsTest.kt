package top.zoyn.xkbot.web.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import top.zoyn.xkbot.api.config.WebField
import top.zoyn.xkbot.api.web.WebBadRequestException
import kotlin.reflect.typeOf

@Serializable
data class SerDto(val a: Int, val b: String = "x")

class PlainDto(val a: Int)

enum class Mode { FAST, SAFE }

data class Reward(
    @WebField(label = "下限", order = 2) val min: Int = 1,
    @WebField(label = "上限", order = 1) val max: Int = 10,
)

data class SampleConfig(
    @WebField(label = "名称", help = "显示名") val name: String = "bot",
    @WebField(label = "密钥", secret = true) val apiKey: String = "k-123",
    val enabled: Boolean = true,
    val mode: Mode = Mode.FAST,
    val tags: List<String> = listOf("a"),
    val reward: Reward = Reward(),
    val extra: Map<String, Int> = mapOf("x" to 1),
    val note: String? = null,
) {
    init {
        require(reward.min <= reward.max) { "reward.min 不能大于 reward.max" }
    }
}

class WebJsonAndConfigFormsTest {

    @Test
    fun `返回值序列化规则`() {
        assertEquals(JsonNull, WebJson.toJson(null))
        assertEquals(JsonPrimitive(3), WebJson.toJson(3))
        assertEquals(JsonPrimitive("s"), WebJson.toJson("s"))
        assertEquals(JsonPrimitive("SAFE"), WebJson.toJson(Mode.SAFE))
        assertEquals("""{"k":[1,"a",null]}""", WebJson.toJson(mapOf("k" to listOf(1, "a", null))).toString())
        assertEquals("""{"a":1,"b":"x"}""", WebJson.toJson(SerDto(1)).toString())
        assertEquals("""[{"a":2,"b":"y"}]""", WebJson.toJson(listOf(SerDto(2, "y"))).toString())
        val e = buildJsonObject { put("z", 1) }
        assertTrue(WebJson.toJson(e) === e)
        val ex = assertThrows<WebUnserializableException> { WebJson.toJson(PlainDto(1)) }
        assertTrue(ex.typeName.endsWith("PlainDto"), ex.typeName)
    }

    @Test
    fun `请求体解码`() {
        assertEquals(SerDto(5, "q"), WebJson.decode<SerDto>("""{"a":5,"b":"q"}""", typeOf<SerDto>()))
        assertEquals(SerDto(5), WebJson.decode("""{"a":5}""", SerDto::class))
        assertEquals(mapOf("a" to 1L, "b" to listOf("x")), WebJson.decode<Map<String, Any?>>("""{"a":1,"b":["x"]}""", typeOf<Map<String, Any?>>()))
        assertEquals(listOf(SerDto(1)), WebJson.decode<List<SerDto>>("""[{"a":1}]""", typeOf<List<SerDto>>()))
        assertEquals(null, WebJson.decode<SerDto?>("", typeOf<SerDto?>()))
        assertThrows<WebBadRequestException> { WebJson.decode<SerDto>("{bad", typeOf<SerDto>()) }
        assertThrows<WebBadRequestException> { WebJson.decode<SerDto>("""{"b":"x"}""", typeOf<SerDto>()) }
        assertThrows<WebBadRequestException> { WebJson.decode("""{"a":1}""", PlainDto::class) }
    }

    @Test
    fun `配置描述符 嵌套展开 枚举 list json secret 打码 排序`() {
        val dto = PluginConfigForms.describe("config.conf", SampleConfig::class, SampleConfig())
        val byKey = dto.fields.associateBy { it.key }
        assertEquals(
            listOf("name", "apiKey", "enabled", "mode", "tags", "reward.max", "reward.min", "extra", "note"),
            dto.fields.map { it.key },
        )
        assertEquals("text", byKey["name"]!!.kind)
        assertEquals("名称", byKey["name"]!!.label)
        assertEquals("显示名", byKey["name"]!!.help)
        assertEquals("******", byKey["apiKey"]!!.value.jsonPrimitive.content)
        assertTrue(byKey["apiKey"]!!.secret)
        assertEquals("switch", byKey["enabled"]!!.kind)
        assertEquals("select", byKey["mode"]!!.kind)
        assertEquals(listOf("FAST", "SAFE"), byKey["mode"]!!.options)
        assertEquals("FAST", byKey["mode"]!!.value.jsonPrimitive.content)
        assertEquals("list", byKey["tags"]!!.kind)
        assertEquals("a", byKey["tags"]!!.value.jsonArray.single().jsonPrimitive.content)
        assertEquals("number", byKey["reward.min"]!!.kind)
        assertEquals("下限", byKey["reward.min"]!!.label)
        assertEquals("json", byKey["extra"]!!.kind)
        assertEquals("""{"x":1}""", byKey["extra"]!!.value.toString())
        assertTrue(byKey["note"]!!.nullable)
        assertFalse(byKey["name"]!!.nullable)
    }

    private fun values(vararg pairs: Pair<String, JsonElement>) = mapOf(*pairs)

    @Test
    fun `合并写回 secret 收到掩码不修改 字段错误不产出新值`() {
        val cur = SampleConfig()
        val ok = PluginConfigForms.merge(
            SampleConfig::class, cur,
            values(
                "name" to JsonPrimitive("new"), "apiKey" to JsonPrimitive("******"), "reward.min" to JsonPrimitive("5"),
                "mode" to JsonPrimitive("SAFE"), "tags" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("b"))),
                "note" to JsonNull,
            ),
        )
        assertTrue(ok.ok, ok.errors.toString())
        val v = ok.value as SampleConfig
        assertEquals("new", v.name)
        assertEquals("k-123", v.apiKey, "secret 收到掩码不修改")
        assertEquals(5, v.reward.min)
        assertEquals(10, v.reward.max)
        assertEquals(Mode.SAFE, v.mode)
        assertEquals(listOf("b"), v.tags)
        assertEquals(listOf("name", "reward.min", "mode", "tags"), ok.changed)

        val secret = PluginConfigForms.merge(SampleConfig::class, cur, values("apiKey" to JsonPrimitive("k-999")))
        assertEquals("k-999", (secret.value as SampleConfig).apiKey)

        val bad = PluginConfigForms.merge(
            SampleConfig::class, cur,
            values("reward.min" to JsonPrimitive("abc"), "mode" to JsonPrimitive("X"), "nope" to JsonPrimitive(1), "enabled" to JsonPrimitive("maybe")),
        )
        assertFalse(bad.ok)
        assertEquals(null, bad.value)
        assertEquals("必须是整数", bad.errors["reward.min"])
        assertTrue(bad.errors["mode"]!!.contains("FAST"))
        assertEquals("未知字段", bad.errors["nope"])
        assertTrue(bad.errors.containsKey("enabled"))

        val invalid = PluginConfigForms.merge(SampleConfig::class, cur, values("reward.min" to JsonPrimitive(50)))
        assertFalse(invalid.ok)
        assertTrue(invalid.message.contains("reward.min 不能大于"), invalid.message)
    }

    @Test
    fun `按名称识别密钥`() {
        val secret = listOf(
            "apiKey", "api_key", "X-Api-Key", "APIKey", "secretKey", "privateKey", "accessKey", "apiKeys",
            "botToken", "accessToken", "token", "tokens", "password", "dbPassword", "clientSecret", "Authorization", "cookie",
        )
        val plain = listOf(
            "key", "galleryKey", "cacheKey", "keys", "maxTokens", "totalTokens", "dailyTokenLimit", "tokenLimit",
            "apiKeyEnvironmentVariable", "passwordHint", "model", "baseUrl", "id",
        )
        for (n in secret) assertTrue(PluginConfigForms.looksSecret(n), "$n 应视为密钥")
        for (n in plain) assertFalse(PluginConfigForms.looksSecret(n), "$n 不应视为密钥")
    }

    @Test
    fun `未标 secret 的旧插件配置 密钥不出现在表单里 原样提交能还原`() {
        val cur = LegacyConfig()
        val dto = PluginConfigForms.describe("config.conf", LegacyConfig::class, cur)
        val all = dto.toString()
        for (s in listOf("sk-top", "sk-a", "sk-b", "Bearer xyz", "t-1", "t-2")) assertFalse(all.contains(s), "表单里不应出现 $s")

        val byKey = dto.fields.associateBy { it.key }
        assertTrue(byKey["apiKey"]!!.secret, "文本字段 apiKey 自动按 secret 处理")
        assertFalse(byKey["maxTokens"]!!.secret)
        assertEquals(JsonPrimitive(""), byKey["emptyToken"]!!.value, "空密钥保持为空")
        assertEquals("json", byKey["providers"]!!.kind)
        assertTrue(byKey["providers"]!!.help.contains("******"))
        val p0 = byKey["providers"]!!.value.jsonArray[0].toString()
        assertTrue(p0.contains(""""id":"a"""") && p0.contains(""""maxTokens":8"""), p0)
        assertEquals(listOf("******", "******"), byKey["apiKeys"]!!.value.jsonArray.map { it.jsonPrimitive.content })

        // 前端把表单值原样提交：密钥全部还原，判定为没有变化
        val same = PluginConfigForms.merge(LegacyConfig::class, cur, dto.fields.associate { it.key to it.value })
        assertTrue(same.ok, same.errors.toString())
        assertEquals(cur, same.value)
        assertEquals(emptyList<String>(), same.changed)
    }

    @Test
    fun `json 字段 重排后按 id 还原 新增项保留掩码时报错`() {
        val cur = LegacyConfig()
        val masked = PluginConfigForms.describe("config.conf", LegacyConfig::class, cur).fields.first { it.key == "providers" }.value.jsonArray

        // 调换顺序并改 b 的模型：密钥跟着 id 走
        val reordered = kotlinx.serialization.json.JsonArray(listOf(
            kotlinx.serialization.json.JsonObject(masked[1].jsonObject + ("model" to JsonPrimitive("m2"))),
            masked[0],
        ))
        val r = PluginConfigForms.merge(LegacyConfig::class, cur, values("providers" to reordered))
        assertTrue(r.ok, r.errors.toString())
        val ps = (r.value as LegacyConfig).providers
        assertEquals(listOf("b" to "sk-b", "a" to "sk-a"), ps.map { it.id to it.apiKey })
        assertEquals("m2", ps[0].model)
        assertEquals("Bearer xyz", ps[1].headers["Authorization"])

        // 新增一项却保留掩码：报错，不把 ****** 写进配置
        val added = kotlinx.serialization.json.JsonArray(masked + kotlinx.serialization.json.JsonObject(
            masked[0].jsonObject + ("id" to JsonPrimitive("c")),
        ))
        val bad = PluginConfigForms.merge(LegacyConfig::class, cur, values("providers" to added))
        assertFalse(bad.ok)
        assertTrue(bad.errors["providers"]!!.contains("providers[2].apiKey"), bad.errors.toString())

        // 填了新值的项照常写入；不在密钥位置的 ****** 是普通文本
        val newKey = kotlinx.serialization.json.JsonArray(listOf(
            kotlinx.serialization.json.JsonObject(masked[0].jsonObject + ("apiKey" to JsonPrimitive("sk-new")) + ("model" to JsonPrimitive("******"))),
            masked[1],
        ))
        val ok = PluginConfigForms.merge(LegacyConfig::class, cur, values("providers" to newKey))
        assertTrue(ok.ok, ok.errors.toString())
        val p = (ok.value as LegacyConfig).providers
        assertEquals("sk-new", p[0].apiKey)
        assertEquals("******", p[0].model)
        assertEquals("sk-b", p[1].apiKey)

        // 密钥列表：长度不变按下标还原，长度变了且仍有掩码则报错
        val keys = PluginConfigForms.merge(LegacyConfig::class, cur, values("apiKeys" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("******"), JsonPrimitive("t-9")))))
        assertEquals(listOf("t-1", "t-9"), (keys.value as LegacyConfig).apiKeys)
        val keysBad = PluginConfigForms.merge(LegacyConfig::class, cur, values("apiKeys" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("******")))))
        assertFalse(keysBad.ok)
    }
}

/** 模拟没有任何 `@WebField` 的旧插件配置（形状参照 XkChat / Echoe 的供应商列表）。 */
data class LegacyProvider(
    val id: String = "a",
    val apiKey: String = "",
    val model: String = "m",
    val maxTokens: Int = 8,
    val headers: Map<String, String> = emptyMap(),
)

data class LegacyConfig(
    val apiKey: String = "sk-top",
    val emptyToken: String = "",
    val maxTokens: Int = 600,
    val providers: List<LegacyProvider> = listOf(
        LegacyProvider(id = "a", apiKey = "sk-a", headers = mapOf("Authorization" to "Bearer xyz")),
        LegacyProvider(id = "b", apiKey = "sk-b"),
    ),
    val apiKeys: List<String> = listOf("t-1", "t-2"),
)
