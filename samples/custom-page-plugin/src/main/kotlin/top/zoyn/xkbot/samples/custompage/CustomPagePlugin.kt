package top.zoyn.xkbot.samples.custompage

import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.Isolation
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.api.web.body

/**
 * Tier 2 自定义页面示例：群聊关键词自动回复 + Web 控制台词库编辑器（DESIGN §3.9）。
 *
 * - 页面 `editor`（`/p/custom-page/editor` 及其子路径，admin）：前端在 `web-src/`，Vite 产物打进 jar 的 `web/`，
 *   入口文件名带 hash，运行时从 `web/xkbot-web.json` 读取（`entryAsset("editor")`）
 * - 数据源 `entries`（admin）：全部条目
 * - 动作 `save`（新建 / 更新）、`delete`；成功后 `publish("updated")` → `plugin.custom-page.updated`
 * - 匹配以服务端 java.util.regex 为准；前端的命中测试只是预览
 */
public class CustomPagePlugin : XkBotPlugin() {

    private lateinit var store: WordbankStore

    override suspend fun onEnable() {
        store = WordbankStore(dataDir.resolve("wordbank.json"))

        on<GroupMessageEvent> { event ->
            val hit = store.match(event.message.contentToString()) ?: return@on
            event.reply(hit.replies.random())
        }

        webUi {
            dataSource("entries", minRole = WebRole.ADMIN) { store.all() }

            action("save") { call ->
                store.upsert(call.body<WordEntry>()).fold(
                    onSuccess = { saved ->
                        publish("updated", mapOf("id" to saved.id))
                        ActionResult.ok("已保存「${saved.pattern}」", data = saved, refresh = listOf("entries"))
                    },
                    onFailure = { ActionResult.fail(it.message ?: "保存失败") },
                )
            }

            action("delete") { call ->
                val id = call.body<IdRequest>().id
                if (!store.delete(id)) return@action ActionResult.fail("条目 $id 不存在")
                publish("updated", mapOf("id" to id))
                ActionResult.ok("已删除", refresh = listOf("entries"))
            }

            // 前端没构建时（jar 里没有 xkbot-web.json）跳过页面注册，数据源 / 动作照常可用
            if (available && asset("editor") == null) {
                logger.warn("custom-page: jar 内缺少前端产物 web/xkbot-web.json，词库编辑器页面未注册（先构建 web-src）")
            } else {
                customPage("editor", title = "词库编辑器", icon = "book", minRole = WebRole.ADMIN, keywords = listOf("词库", "自动回复")) {
                    entryAsset("editor")
                    isolation = Isolation.SHADOW
                }
            }
        }
    }

    override suspend fun onDisable() {
        if (::store.isInitialized) runCatching { store.persist() }
    }
}
