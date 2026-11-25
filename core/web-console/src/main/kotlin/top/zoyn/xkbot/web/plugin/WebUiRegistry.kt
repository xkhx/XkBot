package top.zoyn.xkbot.web.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.web.Isolation
import top.zoyn.xkbot.api.web.WebActionHandler
import top.zoyn.xkbot.api.web.WebDataHandler
import top.zoyn.xkbot.api.web.WebNames
import top.zoyn.xkbot.api.web.WebPage
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.api.web.WebUi
import top.zoyn.xkbot.api.web.WebWidget
import top.zoyn.xkbot.web.event.EventHub
import java.lang.ref.WeakReference
import java.net.URLClassLoader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

// ---------------- manifest DTO（API-CONTRACT §7.1） ----------------

@Serializable
public data class UiManifestPageDto(
    val id: String,
    val title: String,
    val icon: String? = null,
    val kind: String,
    val minRole: String,
    val navOrder: Int = 0,
    val keywords: List<String> = emptyList(),
    /** 仅 `custom`：完整 URL `/plugin-assets/{id}/{version}/{file}`。 */
    val entry: String? = null,
    /** 仅 `custom`：`shadow` / `iframe`。 */
    val isolation: String? = null,
)

@Serializable
public data class UiManifestWidgetDto(
    val id: String,
    val title: String,
    val size: String,
    val minRole: String,
    val link: String? = null,
)

@Serializable
public data class UiManifestPluginDto(
    val id: String,
    val name: String,
    val version: String,
    val pages: List<UiManifestPageDto> = emptyList(),
    val widgets: List<UiManifestWidgetDto> = emptyList(),
)

@Serializable
public data class UiManifestDto(
    val rev: Long = 0,
    val isolation: String = "shadow",
    val plugins: List<UiManifestPluginDto> = emptyList(),
)

/**
 * 插件页面注册表（DESIGN §3.4）。
 *
 * - 每个已加载插件一个 [PluginWebUi] 门面（[bind] 创建，绑定插件 id / 名称 / 版本 / ClassLoader）
 * - 页面 / 小组件注册或注销时 [rev] +1 并发布 `ui.manifest.changed`；数据源 / 动作不影响 manifest
 * - 只持有插件 ClassLoader 的弱引用；条目里的处理器在注销时移除，门面关闭后从注册表移除，
 *   因此卸载后不会拖住 PluginClassLoader（泄漏检测不会告警）
 *
 * @param enabled false 时（Web 控制台未启用）[bind] 返回 [WebUi.NOOP]
 */
public class WebUiRegistry(
    private val eventHub: EventHub? = null,
    public val enabled: Boolean = true,
) {
    private val logger = LoggerFactory.getLogger(WebUiRegistry::class.java)
    private val plugins = ConcurrentHashMap<String, PluginWebUi>()
    private val revCounter = AtomicLong(0)

    /** 当前 manifest 版本号。 */
    public val rev: Long get() = revCounter.get()

    /** 为插件创建门面。同 id 已有门面时先关闭旧的（正常的卸载流程会先关闭，这里只是兜底）。 */
    public fun bind(pluginId: String, name: String, version: String, classLoader: ClassLoader?): WebUi {
        if (!enabled) return WebUi.NOOP
        val facade = PluginWebUi(this, pluginId, name, version, classLoader)
        val old = plugins.put(pluginId, facade)
        if (old != null) {
            logger.warn("插件 {} 的 Web 门面被重复创建，旧门面的注册项已移除", pluginId)
            old.close()
        }
        return facade
    }

    /** 已绑定（已加载）的插件门面。 */
    public fun plugin(id: String): PluginWebUi? = plugins[id]

    /** 已加载插件注册的页面数（`PluginDto.pages`）。 */
    public fun pageCount(pluginId: String): Int = plugins[pluginId]?.pageCount() ?: 0

    internal fun unbind(facade: PluginWebUi) {
        plugins.remove(facade.pluginId, facade)
    }

    internal fun bumpRev() {
        val r = revCounter.incrementAndGet()
        eventHub?.publish("ui.manifest.changed", buildJsonObject { put("rev", r) })
    }

    internal fun publish(topic: String, payload: kotlinx.serialization.json.JsonElement) {
        eventHub?.publish(topic, payload)
    }

    /**
     * 按 [role] 过滤的 manifest。只列出有可见页面或小组件的插件，按插件 id 排序；
     * [forceIframe] 为 true（全局 `plugin-isolation = "iframe"`）时 custom 页面一律 `iframe`。
     */
    public fun manifest(role: WebRole, forceIframe: Boolean): UiManifestDto {
        val rev = revCounter.get()
        val list = plugins.values.sortedBy { it.pluginId }.mapNotNull { p ->
            val pages = p.pagesSnapshot().filter { role.satisfies(it.minRole) }.map { it.toDto(p, forceIframe) }
            val widgets = p.widgetsSnapshot().filter { role.satisfies(it.minRole) }.map { w ->
                UiManifestWidgetDto(w.id, w.title, w.size, w.minRole.wire, w.link ?: "/p/${p.pluginId}")
            }
            if (pages.isEmpty() && widgets.isEmpty()) null
            else UiManifestPluginDto(p.pluginId, p.name, p.version, pages, widgets)
        }
        return UiManifestDto(rev = rev, isolation = if (forceIframe) "iframe" else "shadow", plugins = list)
    }
}

/** 已登记的页面。Schema 页面在注册时就编码为 JSON，不保留插件对象。 */
public class PageEntry internal constructor(
    public val id: String,
    public val title: String,
    public val icon: String?,
    public val minRole: WebRole,
    public val navOrder: Int,
    public val keywords: List<String>,
    /** Tier 1 的 schema JSON；Tier 2 为 null。 */
    public val schema: JsonObject?,
    /** Tier 2：相对 `web/` 的入口路径。 */
    public val entry: String?,
    public val isolation: Isolation,
) {
    /** 注册顺序（navOrder 相同时的次序）。 */
    internal var seq: Long = 0

    public val kind: String get() = if (schema != null) "schema" else "custom"

    internal fun toDto(p: PluginWebUi, forceIframe: Boolean): UiManifestPageDto = UiManifestPageDto(
        id = id, title = title, icon = icon, kind = kind, minRole = minRole.wire, navOrder = navOrder, keywords = keywords,
        entry = entry?.let { "/plugin-assets/${p.pluginId}/${p.version}/$it" },
        isolation = if (schema == null) (if (forceIframe) Isolation.IFRAME else isolation).wire else null,
    )
}

public class WidgetEntry internal constructor(
    public val id: String,
    public val title: String,
    public val size: String,
    public val minRole: WebRole,
    public val link: String?,
    public val schema: JsonObject,
)

public class DataSourceEntry internal constructor(
    public val name: String,
    public val minRole: WebRole,
    public val handler: WebDataHandler,
)

public class ActionEntry internal constructor(
    public val name: String,
    public val minRole: WebRole,
    public val audit: Boolean,
    public val handler: WebActionHandler,
)

/**
 * 单个插件的 [WebUi] 门面。关闭（插件卸载）时移除全部注册项，并从注册表解绑。
 */
public class PluginWebUi internal constructor(
    private val registry: WebUiRegistry,
    public val pluginId: String,
    public val name: String,
    public val version: String,
    classLoader: ClassLoader?,
) : WebUi, AutoCloseable {
    private val logger = LoggerFactory.getLogger("Plugin.$pluginId")
    private val lock = Any()
    private val pages = LinkedHashMap<String, PageEntry>()
    private val widgets = LinkedHashMap<String, WidgetEntry>()
    private val sources = LinkedHashMap<String, DataSourceEntry>()
    private val actions = LinkedHashMap<String, ActionEntry>()
    private var seq = 0L
    @Volatile private var classLoaderRef: WeakReference<ClassLoader>? = classLoader?.let(::WeakReference)
    @Volatile private var closed = false

    override val available: Boolean get() = !closed

    internal fun pageCount(): Int = synchronized(lock) { pages.size }

    internal fun pagesSnapshot(): List<PageEntry> = synchronized(lock) {
        pages.values.sortedWith(compareBy<PageEntry> { it.navOrder }.thenBy { it.seq })
    }

    internal fun widgetsSnapshot(): List<WidgetEntry> = synchronized(lock) { widgets.values.toList() }

    public fun findPage(id: String): PageEntry? = synchronized(lock) { pages[id] }
    public fun findWidget(id: String): WidgetEntry? = synchronized(lock) { widgets[id] }
    public fun findDataSource(name: String): DataSourceEntry? = synchronized(lock) { sources[name] }
    public fun findAction(name: String): ActionEntry? = synchronized(lock) { actions[name] }

    /** 插件 ClassLoader（弱引用）；插件已卸载 / 已被回收返回 null。 */
    public fun classLoader(): ClassLoader? = if (closed) null else classLoaderRef?.get()

    private fun fail(message: String): Nothing = throw IllegalArgumentException("插件 $pluginId 注册 Web 页面失败：$message")

    private fun checkPageId(kind: String, id: String) {
        if (id.startsWith("_")) fail("$kind id「$id」以 _ 开头，保留给宿主")
        if (!WebNames.isValidPageId(id)) fail("$kind id「$id」不合法，只能是 [a-z0-9-]{1,32}")
    }

    private fun checkHandlerName(kind: String, name: String) {
        if (!WebNames.isValidHandlerName(name)) fail("$kind 名「$name」不合法，只能是 [A-Za-z0-9_.-]{1,64} 且不含 ..")
    }

    /** 闭包里只放 key 和条目本身；注销后条目被移除，处理器随之可回收。 */
    private fun <E : Any> register(map: MutableMap<String, E>, key: String, entry: E, affectsManifest: Boolean): AutoCloseable {
        if (closed) {
            logger.warn("插件 {} 已卸载，忽略 Web 注册 {}", pluginId, key)
            return AutoCloseable { }
        }
        if (affectsManifest) registry.bumpRev()
        return AutoCloseable {
            val removed = synchronized(lock) { if (map[key] === entry) map.remove(key) else null }
            if (removed != null && affectsManifest) registry.bumpRev()
        }
    }

    override fun page(page: WebPage): AutoCloseable {
        checkPageId("页面", page.id)
        require(page.title.isNotBlank()) { "插件 $pluginId 页面 ${page.id} 缺少 title" }
        val entry = when (page) {
            is WebPage.Schema -> PageEntry(
                page.id, page.title, page.icon, page.minRole, page.navOrder, page.keywords,
                schema = SchemaJson.page(pluginId, page.title, page.layout, page.sources),
                entry = null, isolation = Isolation.SHADOW,
            )
            is WebPage.Custom -> PageEntry(
                page.id, page.title, page.icon, page.minRole, page.navOrder, page.keywords,
                schema = null, entry = normalizeEntry(page.entry), isolation = page.isolation,
            )
        }
        val withSeq = entry
        synchronized(lock) {
            if (pages.containsKey(page.id)) fail("页面 id「${page.id}」重复")
            entry.seq = ++seq
            if (!closed) pages[page.id] = entry
        }
        return register(pages, page.id, withSeq, affectsManifest = true)
    }

    private fun normalizeEntry(raw: String): String {
        val path = raw.trim().removePrefix("/").removePrefix("web/")
        if (path.isEmpty() || !isSafeAssetPath(path)) fail("Tier 2 入口「$raw」不合法")
        return path
    }

    override fun widget(widget: WebWidget): AutoCloseable {
        checkPageId("小组件", widget.id)
        val entry = WidgetEntry(
            widget.id, widget.title, widget.size.wire, widget.minRole, widget.link,
            SchemaJson.page(pluginId, widget.title, widget.layout, widget.sources),
        )
        synchronized(lock) {
            if (widgets.containsKey(widget.id)) fail("小组件 id「${widget.id}」重复")
            if (!closed) widgets[widget.id] = entry
        }
        return register(widgets, widget.id, entry, affectsManifest = true)
    }

    override fun dataSource(name: String, minRole: WebRole, handler: WebDataHandler): AutoCloseable {
        checkHandlerName("数据源", name)
        val entry = DataSourceEntry(name, minRole, handler)
        synchronized(lock) {
            if (sources.containsKey(name)) fail("数据源「$name」重复")
            if (!closed) sources[name] = entry
        }
        return register(sources, name, entry, affectsManifest = false)
    }

    override fun action(name: String, minRole: WebRole, audit: Boolean, handler: WebActionHandler): AutoCloseable {
        checkHandlerName("动作", name)
        val entry = ActionEntry(name, minRole, audit, handler)
        synchronized(lock) {
            if (actions.containsKey(name)) fail("动作「$name」重复")
            if (!closed) actions[name] = entry
        }
        return register(actions, name, entry, affectsManifest = false)
    }

    override fun publish(topic: String, payload: Any?) {
        if (closed) return
        val short = topic.trim().removePrefix("plugin.$pluginId.")
        require(WebNames.isValidTopic(short)) { "插件 $pluginId publish 的 topic「$topic」不合法" }
        val data = try {
            WebJson.toJson(payload)
        } catch (t: Throwable) {
            logger.warn("插件 {} publish({}) 的 payload 无法序列化: {}", pluginId, short, t.message)
            return
        }
        registry.publish("plugin.$pluginId.$short", data)
    }

    override fun asset(name: String): String? {
        val text = readText("xkbot-web.json")
        if (text != null) {
            val map = runCatching { WebJson.json.parseToJsonElement(text).jsonObject }.getOrNull()
            (map?.get(name) as? JsonPrimitive)?.contentOrNull?.let { return it.removePrefix("/") }
        }
        val vite = readText(".vite/manifest.json") ?: return null
        val obj = runCatching { WebJson.json.parseToJsonElement(vite).jsonObject }.getOrNull() ?: return null
        val candidates = obj.entries.mapNotNull { (key, v) -> (v as? JsonObject)?.let { key to it } }
        fun fileOf(o: JsonObject) = (o["file"] as? JsonPrimitive)?.contentOrNull?.removePrefix("/")
        candidates.firstOrNull { it.first == name }?.let { return fileOf(it.second) }
        candidates.firstOrNull { (k, o) ->
            (o["isEntry"] as? JsonPrimitive)?.contentOrNull == "true" &&
                ((o["name"] as? JsonPrimitive)?.contentOrNull == name || k.substringAfterLast('/').substringBeforeLast('.') == name)
        }?.let { return fileOf(it.second) }
        return null
    }

    private fun readText(path: String): String? = readAsset(path)?.toString(Charsets.UTF_8)

    /**
     * 读取插件 jar 内 `web/[path]`（只查插件自己的 jar，不委托父加载器）。不存在或路径不安全返回 null。
     * 关闭 URLConnection 缓存，避免 Windows 下 jar 被锁住无法替换。
     */
    public fun readAsset(path: String): ByteArray? {
        if (!isSafeAssetPath(path)) return null
        val cl = classLoader() ?: return null
        val url = (if (cl is URLClassLoader) cl.findResource("web/$path") else cl.getResource("web/$path")) ?: return null
        if (url.path.endsWith("/")) return null
        return try {
            val conn = url.openConnection()
            conn.useCaches = false
            // 目录不是资源：file: 下目录会返回列表文本，jar: 下 getEntry 会匹配到 "dir/" 目录条目
            when {
                url.protocol == "file" -> if (!java.nio.file.Files.isRegularFile(java.nio.file.Paths.get(url.toURI()))) return null
                conn is java.net.JarURLConnection -> if (conn.jarEntry?.isDirectory != false) return null
            }
            conn.getInputStream().use { it.readBytes() }
        } catch (_: java.io.IOException) {
            null
        } catch (_: java.net.URISyntaxException) {
            null
        }
    }

    /** 插件卸载：移除全部注册项，解绑，放开 ClassLoader 弱引用。重复调用安全。 */
    override fun close() {
        val hadManifestEntries: Boolean
        synchronized(lock) {
            if (closed) return
            closed = true
            hadManifestEntries = pages.isNotEmpty() || widgets.isNotEmpty()
            pages.clear(); widgets.clear(); sources.clear(); actions.clear()
        }
        classLoaderRef = null
        registry.unbind(this)
        if (hadManifestEntries) registry.bumpRev()
    }
}

/** 资源路径校验：拒绝 `..`、`.`、空段、反斜杠、`:`、NUL 与绝对路径。 */
public fun isSafeAssetPath(path: String): Boolean {
    if (path.isEmpty() || path.startsWith("/") || path.length > 512) return false
    if (path.any { it == '\\' || it == ':' || it == '\u0000' }) return false
    return path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
}
