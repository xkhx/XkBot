package top.zoyn.xkbot.api.web

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/**
 * 插件页面（DESIGN §3.3）。页面 id 规则见 [WebNames.PAGE_ID]，同一插件内唯一。
 */
public sealed interface WebPage {
    public val id: String
    public val title: String
    /** 前端图标集名称（`chart`、`users`、`book` …）；未知名称显示默认图标。 */
    public val icon: String?
    public val minRole: WebRole
    /** 侧栏排序，小的在前；相同时按注册顺序。 */
    public val navOrder: Int
    /** 命令面板检索词。 */
    public val keywords: List<String>

    /** Tier 1：宿主按 [layout] 渲染。[sources] 只需声明有参数 / 轮询 / 订阅的数据源，其余由 `bind` 自动补全。 */
    public data class Schema(
        override val id: String,
        override val title: String,
        val layout: UiNode,
        override val icon: String? = null,
        override val minRole: WebRole = WebRole.USER,
        override val navOrder: Int = 0,
        override val keywords: List<String> = emptyList(),
        val sources: List<SchemaSource> = emptyList(),
    ) : WebPage

    /**
     * Tier 2：插件自带 ESM 入口。[entry] 是 jar 内 `web/` 目录下的相对路径（可带或不带 `web/` 前缀），
     * 宿主转换为 `/plugin-assets/{id}/{version}/{entry}`。文件名带 hash 时用 [WebUi.asset] 查实际文件名。
     */
    public data class Custom(
        override val id: String,
        override val title: String,
        val entry: String,
        override val icon: String? = null,
        override val minRole: WebRole = WebRole.USER,
        override val navOrder: Int = 0,
        override val keywords: List<String> = emptyList(),
        val isolation: Isolation = Isolation.SHADOW,
    ) : WebPage
}

/** 总览小组件。[link] 为空时指向 `/p/{pluginId}`。 */
public data class WebWidget(
    public val id: String,
    public val title: String,
    public val layout: UiNode,
    public val size: WidgetSize = WidgetSize.SM,
    public val minRole: WebRole = WebRole.USER,
    public val link: String? = null,
    public val sources: List<SchemaSource> = emptyList(),
)

/** 一次数据源 / 动作调用。 */
public interface WebCall {
    /** 当前登录的 Web 账号。 */
    public val account: WebAccount

    /** 查询参数（数据源 `?k=v`）；不存在为 null。 */
    public fun query(name: String): String?

    /** 全部查询参数（同名多值取第一个）。 */
    public val queryParameters: Map<String, String>

    /** 原始请求体文本；数据源调用为空串。 */
    public val bodyText: String

    /**
     * 按 [type] 解码请求体（kotlinx.serialization）。`Map` / `List` / 基本类型 / `JsonElement` 直接支持，
     * 其他类型需带 `@Serializable`。解码失败抛 [WebBadRequestException]（宿主返回 400）。
     */
    public fun <T> body(type: KType): T

    /** 按 [klass] 解码请求体；泛型类型请用 `body<T>()`。 */
    public fun <T : Any> body(klass: KClass<T>): T
}

/** 解码请求体：`call.body<ResetRequest>()`。 */
public inline fun <reified T> WebCall.body(): T = body(typeOf<T>())

/** 整数查询参数；缺失或格式不对为 null。 */
public fun WebCall.queryInt(name: String): Int? = query(name)?.trim()?.toIntOrNull()

public fun WebCall.queryLong(name: String): Long? = query(name)?.trim()?.toLongOrNull()

/** `true` / `1` / `yes` / `on` 为 true；`false` / `0` / `no` / `off` 为 false；其他为 null。 */
public fun WebCall.queryBoolean(name: String): Boolean? = when (query(name)?.trim()?.lowercase()) {
    "true", "1", "yes", "on" -> true
    "false", "0", "no", "off" -> false
    else -> null
}

/** 数据源处理器：返回值按 API-CONTRACT §7.2 的规则序列化。 */
public typealias WebDataHandler = suspend (WebCall) -> Any?

/** 动作处理器。 */
public typealias WebActionHandler = suspend (WebCall) -> ActionResult

/**
 * 插件 UI 注册入口（`PluginContext.web`）。每个插件一个实例，已绑定插件 id。
 *
 * - 返回的 [AutoCloseable] 关闭即注销；通过 `XkBotPlugin.webUi {}` 注册的会自动登记到资源作用域，
 *   插件禁用时自动回收，一般不用手动关闭
 * - 注册校验失败（id 不合法、重复）抛 [IllegalArgumentException]，消息里带插件 id
 */
public interface WebUi {
    /** Web 控制台未启用时为 false；此时所有注册调用为 no-op，插件无需判断。 */
    public val available: Boolean

    public fun page(page: WebPage): AutoCloseable

    public fun widget(widget: WebWidget): AutoCloseable

    /** 注册只读数据源：`GET /api/plugins/{id}/ui/data/{name}`。 */
    public fun dataSource(name: String, minRole: WebRole = WebRole.USER, handler: WebDataHandler): AutoCloseable

    /** 注册动作：`POST /api/plugins/{id}/ui/actions/{name}`；[audit] 为 true 时写审计 `plugin.action`。 */
    public fun action(
        name: String,
        minRole: WebRole = WebRole.ADMIN,
        audit: Boolean = true,
        handler: WebActionHandler,
    ): AutoCloseable

    /**
     * 推送到 `/ws/events` 的 `plugin.{id}.{topic}`，让订阅该主题的页面重新拉取数据。
     * [topic] 写短名（`updated`、`ranking.changed`）；[payload] 按数据源返回值规则序列化。
     */
    public fun publish(topic: String, payload: Any? = null)

    /**
     * 查找前端构建产物的实际文件名（相对 `web/`）：先读 `web/xkbot-web.json`（`@xkbot/plugin-sdk/vite`
     * 预设输出的 `{入口名: 文件名}`），再读 `web/.vite/manifest.json`（键为源文件路径或入口名）。
     * 找不到或控制台未启用时返回 null。
     */
    public fun asset(name: String): String? = null

    public companion object {
        /** 不做任何事的实现：Web 控制台未启用、测试桩等场景使用。 */
        public val NOOP: WebUi = NoopWebUi
    }
}

private object NoopWebUi : WebUi {
    private val NONE = AutoCloseable { }
    override val available: Boolean get() = false
    override fun page(page: WebPage): AutoCloseable = NONE
    override fun widget(widget: WebWidget): AutoCloseable = NONE
    override fun dataSource(name: String, minRole: WebRole, handler: WebDataHandler): AutoCloseable = NONE
    override fun action(name: String, minRole: WebRole, audit: Boolean, handler: WebActionHandler): AutoCloseable = NONE
    override fun publish(topic: String, payload: Any?): Unit = Unit
}
