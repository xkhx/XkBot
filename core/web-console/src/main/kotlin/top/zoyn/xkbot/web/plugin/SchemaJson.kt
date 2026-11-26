package top.zoyn.xkbot.web.plugin

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import top.zoyn.xkbot.api.web.ActionRef
import top.zoyn.xkbot.api.web.FieldOption
import top.zoyn.xkbot.api.web.FilterField
import top.zoyn.xkbot.api.web.FormField
import top.zoyn.xkbot.api.web.OverlayRef
import top.zoyn.xkbot.api.web.SCHEMA_VERSION
import top.zoyn.xkbot.api.web.SchemaSource
import top.zoyn.xkbot.api.web.UiActionRef
import top.zoyn.xkbot.api.web.UiNode
import top.zoyn.xkbot.api.web.boundSources

/**
 * Schema v2 → JSON。可选字段为 null / 空 / false 时不输出；保留 v1 节点既有字段编码。
 *
 * - `sources`：显式声明的在前，其余由节点 `bind` 自动补全（`{"name": "summary"}`）
 * - `topics` 短名（不含 `.` 前缀命名空间的）补成 `plugin.{id}.{topic}`；已是 `plugin.` / `ui.` 等宿主主题的原样保留
 */
public object SchemaJson {
    private val HOST_TOPIC_PREFIXES = listOf("plugin.", "ui.", "audit.", "bot.", "requests.")

    public fun page(pluginId: String, title: String, layout: UiNode, sources: List<SchemaSource>): JsonObject = buildJsonObject {
        put("schema", SCHEMA_VERSION)
        put("title", title)
        put("sources", sources(pluginId, layout, sources))
        put("layout", node(layout, pluginId))
    }

    public fun normalizeTopic(pluginId: String, topic: String): String {
        val t = topic.trim()
        return if (HOST_TOPIC_PREFIXES.any { t.startsWith(it) }) t else "plugin.$pluginId.$t"
    }

    private fun sources(pluginId: String?, layout: UiNode, explicit: List<SchemaSource>): JsonArray = buildJsonArray {
        val names = LinkedHashSet<String>()
        for (s in explicit) {
            if (!names.add(s.name)) continue
            add(
                buildJsonObject {
                    put("name", s.name)
                    put("query", JsonObject(s.query.mapValues { JsonPrimitive(it.value) }))
                    put("refreshSec", s.refreshSec)
                    put("topics", JsonArray(s.topics.map { topic -> JsonPrimitive(pluginId?.let { normalizeTopic(it, topic) } ?: topic) }))
                },
            )
        }
        for (name in layout.boundSources()) {
            if (!names.add(name)) continue
            add(
                buildJsonObject {
                    put("name", name)
                    put("query", JsonObject(emptyMap()))
                    put("refreshSec", 0)
                    put("topics", JsonArray(emptyList()))
                },
            )
        }
    }

    private fun JsonObjectBuilder.opt(key: String, value: String?) { if (value != null) put(key, value) }
    private fun JsonObjectBuilder.opt(key: String, value: Int?) { if (value != null) put(key, value) }
    private fun JsonObjectBuilder.flag(key: String, value: Boolean) { if (value) put(key, true) }
    private fun JsonObjectBuilder.nodes(key: String, list: List<UiNode>, pluginId: String? = null) {
        put(key, JsonArray(list.map { node(it, pluginId) }))
    }
    private fun JsonObjectBuilder.strings(key: String, list: List<String>) {
        if (list.isNotEmpty()) put(key, JsonArray(list.map(::JsonPrimitive)))
    }
    private fun JsonObjectBuilder.actions(key: String, list: List<UiActionRef>) {
        if (list.isNotEmpty()) put(key, JsonArray(list.map(::uiAction)))
    }

    public fun action(a: ActionRef): JsonObject = buildJsonObject {
        put("action", a.action)
        put("label", a.label)
        opt("tone", a.tone?.wire)
        opt("icon", a.icon)
        opt("confirm", a.confirm)
        opt("typeToConfirm", a.typeToConfirm)
        a.body?.let { put("body", WebJson.toJson(it)) }
        strings("refresh", a.refresh)
        opt("visibleFor", a.visibleFor?.wire)
    }

    private fun uiAction(a: UiActionRef): JsonObject = when (a) {
        is ActionRef -> action(a)
        is OverlayRef -> buildJsonObject {
            put("kind", "openOverlay")
            put("target", a.target)
            put("label", a.label)
            if (a.params.isNotEmpty()) put("params", WebJson.toJson(a.params))
            opt("tone", a.tone?.wire)
            opt("icon", a.icon)
            opt("visibleFor", a.visibleFor?.wire)
        }
    }

    private fun option(o: FieldOption): JsonObject = buildJsonObject {
        put("value", o.value)
        put("label", o.label)
    }

    private fun field(f: FormField): JsonObject = buildJsonObject {
        put("key", f.key)
        put("label", f.label)
        put("kind", f.kind.wire)
        flag("required", f.required)
        opt("placeholder", f.placeholder)
        opt("help", f.help)
        if (f.options.isNotEmpty()) put("options", JsonArray(f.options.map(::option)))
        if (f.default != null) put("default", WebJson.toJson(f.default))
        f.min?.let { put("min", it) }
        f.max?.let { put("max", it) }
        opt("minLength", f.minLength)
        opt("maxLength", f.maxLength)
        f.optionsSource?.let { src ->
            put("optionsSource", buildJsonObject {
                put("source", src.source)
                put("query", WebJson.toJson(src.query))
                put("valueBind", src.valueBind)
                put("labelBind", src.labelBind)
            })
        }
    }

    private fun filterField(f: FilterField): JsonObject = buildJsonObject {
        put("key", f.key)
        put("label", f.label)
        put("kind", f.kind.wire)
        opt("placeholder", f.placeholder)
        if (f.options.isNotEmpty()) put("options", JsonArray(f.options.map(::option)))
        opt("default", f.default)
        opt("endKey", f.endKey)
        opt("defaultEnd", f.defaultEnd)
    }

    public fun node(n: UiNode, pluginId: String? = null): JsonElement = buildJsonObject {
        put("type", n.type)
        opt("id", n.id)
        opt("visibleFor", n.visibleFor?.wire)
        when (n) {
            is UiNode.Stack -> { opt("gap", n.gap?.wire); nodes("children", n.children, pluginId) }
            is UiNode.Grid -> {
                val c = n.columns
                if (c.count != null) put("columns", c.count) else put("columns", c.ratio)
                nodes("children", n.children, pluginId)
            }
            is UiNode.Card -> {
                opt("title", n.title); opt("subtitle", n.subtitle); actions("actions", n.actions)
                nodes("children", n.children, pluginId)
            }
            is UiNode.Tabs -> put(
                "tabs",
                JsonArray(n.tabs.map { t -> buildJsonObject { put("label", t.label); nodes("children", t.children, pluginId) } }),
            )
            is UiNode.Section -> { put("title", n.title); opt("description", n.description); nodes("children", n.children, pluginId) }
            is UiNode.Overlay -> {
                put("title", n.title)
                opt("subtitle", n.subtitle)
                nodes("children", n.children, pluginId)
                put("sources", sources(pluginId, UiNode.Stack(n.children), n.sources))
            }
            is UiNode.Stat -> {
                put("label", n.label); put("bind", n.bind); opt("unit", n.unit); opt("format", n.format?.wire)
                opt("hint", n.hint); opt("hintBind", n.hintBind); opt("tone", n.tone?.wire); opt("icon", n.icon)
            }
            is UiNode.Kv -> put(
                "items",
                JsonArray(
                    n.items.map { i ->
                        buildJsonObject { put("label", i.label); put("bind", i.bind); opt("format", i.format?.wire) }
                    },
                ),
            )
            is UiNode.Table -> {
                put("bind", n.bind)
                put(
                    "columns",
                    JsonArray(
                        n.columns.map { c ->
                            buildJsonObject {
                                put("key", c.key); put("label", c.label); opt("format", c.format?.wire); opt("align", c.align?.wire)
                                flag("muted", c.muted)
                                flag("ellipsis", c.ellipsis)
                                flag("badge", c.badge)
                                if (c.tones.isNotEmpty()) {
                                    put("tones", JsonObject(c.tones.mapValues { JsonPrimitive(it.value.wire) }))
                                }
                            }
                        },
                    ),
                )
                opt("rowKey", n.rowKey)
                when {
                    n.searchKeys.isNotEmpty() -> strings("searchable", n.searchKeys)
                    n.searchable -> put("searchable", true)
                }
                opt("pageSize", n.pageSize)
                actions("rowActions", n.rowActions)
                opt("empty", n.empty)
                n.server?.let { server ->
                    put("server", buildJsonObject {
                        put("totalBind", server.totalBind)
                        put("pageParam", server.pageParam)
                        put("pageSizeParam", server.pageSizeParam)
                        put("defaultPageSize", server.defaultPageSize)
                        put("pageSizeOptions", JsonArray(server.pageSizeOptions.map { JsonPrimitive(it) }))
                        put("sortParam", server.sortParam)
                        put("sortDirParam", server.sortDirParam)
                    })
                }
                flag("selectable", n.selectable)
                if (n.selectable) opt("selectionKey", n.selectionKey)
                actions("bulkActions", n.bulkActions)
            }
            is UiNode.Filters -> {
                put("fields", JsonArray(n.fields.map(::filterField)))
                opt("clearLabel", n.clearLabel)
            }
            is UiNode.Chart -> { put("kind", n.kind.wire); put("bind", n.bind); put("x", n.x); put("y", n.y); opt("height", n.height) }
            is UiNode.Badge -> { opt("text", n.text); opt("bind", n.bind); opt("tone", n.tone?.wire) }
            is UiNode.Markdown -> put("text", n.text)
            is UiNode.Alert -> { put("tone", n.tone.wire); opt("title", n.title); put("text", n.text) }
            is UiNode.LogView -> { opt("logger", n.logger); strings("levels", n.levels); opt("limit", n.limit) }
            is UiNode.Empty -> { put("title", n.title); opt("description", n.description) }
            is UiNode.Text -> { opt("text", n.text); opt("bind", n.bind); opt("tone", n.tone?.wire); flag("mono", n.mono) }
            is UiNode.Form -> { put("fields", JsonArray(n.fields.map(::field))); put("submit", action(n.submit)); opt("initial", n.initial) }
            is UiNode.Actions -> put("items", JsonArray(n.items.map(::uiAction)))
            is UiNode.Link -> { put("label", n.label); put("to", n.to); opt("icon", n.icon) }
            is UiNode.ConfigForm -> opt("file", n.file)
        }
    }
}
