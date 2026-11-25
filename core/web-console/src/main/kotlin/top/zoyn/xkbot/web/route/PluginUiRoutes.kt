package top.zoyn.xkbot.web.route

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.WebAccount
import top.zoyn.xkbot.api.web.WebBadRequestException
import top.zoyn.xkbot.api.web.WebCall
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.plugin.PluginConfigAccess
import top.zoyn.xkbot.web.plugin.PluginConfigDto
import top.zoyn.xkbot.web.plugin.PluginConfigFileDto
import top.zoyn.xkbot.web.plugin.PluginConfigForms
import top.zoyn.xkbot.web.plugin.PluginConfigSaveRequest
import top.zoyn.xkbot.web.plugin.PluginConfigSaveResult
import top.zoyn.xkbot.web.plugin.PluginWebUi
import top.zoyn.xkbot.web.plugin.WebJson
import top.zoyn.xkbot.web.plugin.WebUiRegistry
import top.zoyn.xkbot.web.plugin.WebUnserializableException
import top.zoyn.xkbot.web.plugin.isSafeAssetPath
import top.zoyn.xkbot.web.service.AuditLogService
import kotlin.reflect.KClass
import kotlin.reflect.KType

private val logger = LoggerFactory.getLogger("top.zoyn.xkbot.web.route.PluginUiRoutes")

private suspend fun ApplicationCall.notFound(message: String) =
    respond(HttpStatusCode.NotFound, mapOf("error" to "Not Found", "message" to message))

private suspend fun ApplicationCall.forbidden(required: WebRole) =
    respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden", "message" to "需要 ${required.wire} 及以上角色"))

/** 角色不足时回写 403 并返回 false。 */
private suspend fun ApplicationCall.requireRole(required: WebRole): Boolean {
    if (webRole().satisfies(required)) return true
    forbidden(required)
    return false
}

private class RouteWebCall(
    override val account: WebAccount,
    override val queryParameters: Map<String, String>,
    override val bodyText: String,
) : WebCall {
    override fun query(name: String): String? = queryParameters[name]
    override fun <T> body(type: KType): T = WebJson.decode(bodyText, type)
    override fun <T : Any> body(klass: KClass<T>): T = WebJson.decode(bodyText, klass)
}

private fun ApplicationCall.webCall(bodyText: String): WebCall {
    val account = currentAccount()
    val query = request.queryParameters.entries().associate { (k, v) -> k to (v.firstOrNull() ?: "") }
    return RouteWebCall(WebAccount(account?.username ?: "", webRole()), query, bodyText)
}

/** 处理器结果：成功为 JSON；失败时已经回写错误响应，返回 null。 */
private suspend fun ApplicationCall.runHandler(pluginId: String, what: String, block: suspend () -> JsonElement): JsonElement? {
    return try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: WebBadRequestException) {
        respond(HttpStatusCode.BadRequest, mapOf("error" to (e.message ?: "请求不合法"), "plugin" to pluginId))
        null
    } catch (e: WebUnserializableException) {
        logger.warn("插件 {} 的{}返回值无法序列化：类型 {}", pluginId, what, e.typeName)
        respond(HttpStatusCode.InternalServerError, mapOf("error" to (e.message ?: "返回值无法序列化"), "plugin" to pluginId))
        null
    } catch (t: Throwable) {
        logger.warn("插件 {} 的{}执行失败: {}", pluginId, what, t.message, t)
        respond(
            HttpStatusCode.InternalServerError,
            mapOf("error" to (t.message ?: t::class.simpleName ?: "插件处理器异常"), "plugin" to pluginId),
        )
        null
    }
}

private fun actionJson(r: ActionResult): JsonObject = buildJsonObject {
    put("ok", r.ok)
    put("message", r.message)
    put("data", WebJson.toJson(r.data))
    put("refresh", JsonArray(r.refresh.map(::JsonPrimitive)))
}

/** 按路径参数 `id` 取已加载插件的门面；不存在回写 404。 */
private suspend fun ApplicationCall.pluginOr404(registry: WebUiRegistry): PluginWebUi? {
    val id = parameters["id"].orEmpty()
    val p = registry.plugin(id)
    if (p == null) notFound("插件 $id 未加载")
    return p
}

/**
 * 插件 UI 接口（API-CONTRACT §7.2）。全部位于 `/api/plugins/{id}/ui` 之下；条目不存在 404，角色不足 403。
 */
public fun Route.pluginUiRoutes(
    auth: TokenAuth,
    registry: WebUiRegistry,
    audit: AuditLogService,
    configAccess: PluginConfigAccess,
) {
    get("/api/plugins/{id}/ui/pages/{page}/schema") {
        if (!auth.verify(call)) return@get
        val p = call.pluginOr404(registry) ?: return@get
        val pageId = call.parameters["page"].orEmpty()
        val page = p.findPage(pageId)
        val schema = page?.schema
        if (page == null || schema == null) return@get call.notFound("页面 $pageId 不存在或不是 schema 页面")
        if (!call.requireRole(page.minRole)) return@get
        call.respond(schema)
    }

    get("/api/plugins/{id}/ui/widgets/{widget}/schema") {
        if (!auth.verify(call)) return@get
        val p = call.pluginOr404(registry) ?: return@get
        val widgetId = call.parameters["widget"].orEmpty()
        val w = p.findWidget(widgetId) ?: return@get call.notFound("小组件 $widgetId 不存在")
        if (!call.requireRole(w.minRole)) return@get
        call.respond(w.schema)
    }

    get("/api/plugins/{id}/ui/data/{source}") {
        if (!auth.verify(call)) return@get
        val p = call.pluginOr404(registry) ?: return@get
        val name = call.parameters["source"].orEmpty()
        val src = p.findDataSource(name) ?: return@get call.notFound("数据源 $name 不存在")
        if (!call.requireRole(src.minRole)) return@get
        val webCall = call.webCall("")
        val result = call.runHandler(p.pluginId, "数据源 $name") { WebJson.toJson(src.handler(webCall)) } ?: return@get
        call.respond(result)
    }

    post("/api/plugins/{id}/ui/actions/{action}") {
        if (!auth.verify(call)) return@post
        val p = call.pluginOr404(registry) ?: return@post
        val name = call.parameters["action"].orEmpty()
        val action = p.findAction(name) ?: return@post call.notFound("动作 $name 不存在")
        if (!call.requireRole(action.minRole)) return@post
        val body = runCatching { call.receiveText() }.getOrDefault("")
        val webCall = call.webCall(body)
        val actor = webCall.account.username.ifEmpty { null }
        var outcome: ActionResult? = null
        val result = call.runHandler(p.pluginId, "动作 $name") {
            val r = action.handler(webCall)
            outcome = r
            actionJson(r)
        }
        if (action.audit) {
            val r = outcome
            audit.record(
                source = "web",
                type = "plugin.action",
                target = "plugin=${p.pluginId} action=$name",
                ok = result != null && r?.ok == true,
                message = when {
                    r != null && result != null -> r.message
                    else -> "处理器异常"
                },
                actor = actor,
            )
        }
        if (result != null) call.respond(result)
    }

    get("/api/plugins/{id}/ui/config") {
        if (!auth.verify(call)) return@get
        val id = call.parameters["id"].orEmpty()
        val files = configAccess.files(id) ?: return@get call.notFound("插件 $id 未加载")
        val dtos = files.map { f ->
            runCatching { PluginConfigForms.describe(f.file, f.type, f.current()) }
                .getOrElse {
                    logger.warn("插件 {} 配置 {} 生成表单失败: {}", id, f.file, it.message)
                    PluginConfigFileDto(file = f.file)
                }
        }
        call.respond(PluginConfigDto(dtos))
    }

    post("/api/plugins/{id}/ui/config") {
        if (!auth.verifyAdmin(call)) return@post
        val id = call.parameters["id"].orEmpty()
        val files = configAccess.files(id) ?: return@post call.notFound("插件 $id 未加载")
        val req = try {
            WebJson.json.decodeFromString(PluginConfigSaveRequest.serializer(), call.receiveText())
        } catch (t: Throwable) {
            return@post call.respond(HttpStatusCode.BadRequest, PluginConfigSaveResult(false, "请求体格式不对: ${t.message}"))
        }
        val file = if (req.file.isBlank()) files.firstOrNull() else files.firstOrNull { it.file == req.file }
        if (file == null) return@post call.notFound("配置文件 ${req.file} 不存在")
        val merged = PluginConfigForms.merge(file.type, file.current(), req.values)
        val target = "plugin=$id file=${file.file}"
        if (!merged.ok) {
            return@post call.respond(PluginConfigSaveResult(false, merged.message, merged.errors))
        }
        if (merged.changed.isEmpty()) {
            return@post call.respond(PluginConfigSaveResult(true, "没有变化"))
        }
        val saved = runCatching { file.save(merged.value!!) }
        // 审计只记键名，不记值（避免把 secret 写进审计）
        audit.record(
            source = "web",
            type = "plugin.config",
            target = target,
            ok = saved.isSuccess,
            message = saved.exceptionOrNull()?.let { "写入失败: ${it.message}" } ?: "修改 ${merged.changed.joinToString(", ")}",
        )
        saved.exceptionOrNull()?.let {
            logger.warn("插件 {} 配置 {} 写入失败: {}", id, file.file, it.message, it)
            return@post call.respond(PluginConfigSaveResult(false, "写入失败: ${it.message}"))
        }
        call.respond(PluginConfigSaveResult(true, "已保存，配置已热重载"))
    }
}

/**
 * `GET /plugin-assets/{id}/{version}/{path...}`（API-CONTRACT §7.4）：只读该插件 jar 内 `web/` 目录。
 * 不鉴权（只有代码）；缓存头与 CORS 由 SecurityHeaders 统一设置。版本不符、路径不安全、文件不存在一律 404。
 */
public fun Route.pluginAssetRoutes(registry: WebUiRegistry) {
    get("/plugin-assets/{id}/{version}/{path...}") {
        val id = call.parameters["id"].orEmpty()
        val version = call.parameters["version"].orEmpty()
        val path = call.parameters.getAll("path").orEmpty().joinToString("/")
        if (!isSafeAssetPath(path)) {
            return@get call.respondText("Not Found", status = HttpStatusCode.NotFound)
        }
        val p = registry.plugin(id)
        val bytes = if (p != null && p.version == version) p.readAsset(path) else null
        if (bytes == null) return@get call.respondText("Not Found", status = HttpStatusCode.NotFound)
        call.respondBytes(bytes, assetContentType(path))
    }
}

internal fun assetContentType(path: String): ContentType = when (path.substringAfterLast('.', "").lowercase()) {
    "js", "mjs" -> ContentType.Application.JavaScript
    "css" -> ContentType.Text.CSS
    "html", "htm" -> ContentType.Text.Html
    "json", "map" -> ContentType.Application.Json
    "svg" -> ContentType.Image.SVG
    "png" -> ContentType.Image.PNG
    "jpg", "jpeg" -> ContentType.Image.JPEG
    "gif" -> ContentType.Image.GIF
    "webp" -> ContentType("image", "webp")
    "avif" -> ContentType("image", "avif")
    "ico" -> ContentType.Image.XIcon
    "woff" -> ContentType("font", "woff")
    "woff2" -> ContentType("font", "woff2")
    "ttf" -> ContentType("font", "ttf")
    "otf" -> ContentType("font", "otf")
    "txt" -> ContentType.Text.Plain
    "wasm" -> ContentType("application", "wasm")
    else -> ContentType.Application.OctetStream
}
