package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotActionException

/**
 * Access Token 获取与提前刷新。
 *
 * 官方行为：`expires_in` 约 7200 秒；剩余不足 60 秒时再次获取会换发新 token，旧 token 在这 60 秒内仍有效。
 * 因此这里在到期前 5 分钟主动刷新，并保证并发调用只触发一次请求。
 */
public class QqAuth(
    private val appId: String,
    private val clientSecret: String,
    private val http: HttpClient,
    private val apiBase: String = QqBotProfile.DEFAULT_API_BASE,
    private val clock: () -> Long = System::currentTimeMillis,
    private val logger: Logger = LoggerFactory.getLogger(QqAuth::class.java),
) {
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mutex: Mutex = Mutex()

    private var token: String? = null
    private var expiresAtMs: Long = 0L

    /** 取当前可用 token，必要时刷新。 */
    public suspend fun token(): String = mutex.withLock {
        val cached = token
        if (cached != null && clock() < expiresAtMs) {
            return cached
        }
        fetch()
    }

    /** 主动作废当前 token（收到 401 时调用），下次 [token] 会重新获取。 */
    public suspend fun invalidate(): Unit = mutex.withLock {
        token = null
        expiresAtMs = 0L
    }

    private suspend fun fetch(): String {
        val body = buildJsonObject {
            put("appId", appId)
            put("clientSecret", clientSecret)
        }
        val response = try {
            http.post("$apiBase/app/getAppAccessToken") {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        } catch (t: Throwable) {
            throw BotActionException(
                message = "获取 QQ 官方 Bot access token 失败：${t.message ?: t.javaClass.simpleName}",
                action = "getAppAccessToken",
                status = "network_error",
            )
        }

        val status = response.status.value
        val text = response.bodyAsText()
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw BotActionException(
                message = "获取 access token 返回非 JSON（HTTP $status）",
                action = "getAppAccessToken",
                status = status.toString(),
                oneBotMessage = text.take(500),
            )

        // 官方出错时 HTTP 仍是 200，需要读 body 里的 code
        val errorCode = obj.stringOrNull("code")
        if (status != 200 || (errorCode != null && errorCode != "0")) {
            val message = obj.stringOrNull("message").orEmpty()
            throw BotActionException(
                message = "获取 access token 失败：${errorCode ?: status} $message".trim(),
                action = "getAppAccessToken",
                status = "failed",
                retcode = errorCode ?: status.toString(),
                wording = describeAuthError(errorCode, message),
            )
        }

        val accessToken = obj.stringOrNull("access_token")
            ?: throw BotActionException(
                message = "获取 access token 响应缺少 access_token 字段",
                action = "getAppAccessToken",
                status = "failed",
            )
        val expiresIn = obj.stringOrNull("expires_in")?.toLongOrNull() ?: DEFAULT_EXPIRES_IN_SECONDS

        token = accessToken
        // 提前 5 分钟过期，避免临界时刻被服务端拒绝
        val ttlMillis = (expiresIn * 1000L - REFRESH_AHEAD_MS).coerceAtLeast(60_000L)
        expiresAtMs = clock() + ttlMillis

        logger.info("QQ 官方 Bot access token 已获取：appId={} 有效期={}s", appId, expiresIn)
        return accessToken
    }

    private fun describeAuthError(code: String?, message: String): String = when (code) {
        "100001" -> "请求过于频繁，请稍后重试"
        "100007" -> "AppID 无效，请检查是否填写了正确的机器人 AppID"
        "100016" -> "AppID 或 AppSecret 不正确"
        "10004" -> "机器人不存在"
        else -> message.ifEmpty { "未知错误" }
    }

    public companion object {
        /** 默认有效期（官方示例值）。 */
        public const val DEFAULT_EXPIRES_IN_SECONDS: Long = 7200L

        /** 提前刷新窗口。 */
        public const val REFRESH_AHEAD_MS: Long = 5 * 60 * 1000L
    }
}

/** 供 [QqAuth] 内部读取的 JSON 访问器。 */
internal fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
