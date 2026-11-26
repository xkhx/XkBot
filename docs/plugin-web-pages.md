# 插件页面开发指南（Web 控制台）

插件可以在 Web 控制台里拥有自己的页面、总览小组件、数据接口和操作按钮。页面跟随插件生命周期：插件启用时出现，禁用 / 重载时自动回收，浏览器不需要刷新。鉴权、审计、主题、错误隔离由宿主负责。

设计依据：[web-ui-v2/DESIGN.md §3](web-ui-v2/DESIGN.md)；接口契约：[web-ui-v2/API-CONTRACT.md §7](web-ui-v2/API-CONTRACT.md)。示例插件：`samples/echo-plugin`（Tier 1）、`samples/custom-page-plugin`（Tier 2）。

Schema v2 的 URL 筛选、服务端表格、批量操作、参数化 overlay 与依赖表单见[独立教程](plugin-web-pages-v2.md)。已有插件想加页面，或者插件不在 XkBot 仓库里，先看 [§8 给现有插件加页面](#8-给现有插件加页面)；升级框架前看 [§9 旧插件升级须知](#9-旧插件升级须知)；遇到问题看 [§10 常见问题](#10-常见问题)。

## 1. 三层能力怎么选

| | Tier 0 · 自动页 | Tier 1 · 声明式页面 | Tier 2 · 自定义页面 |
|---|---|---|---|
| 插件要写什么 | 什么都不写（可选 `@WebField`） | Kotlin DSL：布局 + 数据源 + 动作 | Kotlin 注册 + 一个 ESM 前端入口 |
| 谁来渲染 | 宿主 | 宿主（控制台组件库） | 插件自己（任意框架或原生 DOM） |
| 适合 | 关于 / 配置 / 日志 | 看板、排行、表单、批量操作 | 编辑器、可视化、拖拽 |
| 路由 | `/p/{id}/_about` | `/p/{id}/{page}` | `/p/{id}/{page}/*`（子路径归插件） |

选择顺序：先看 Tier 0 够不够（只需要改配置）；不够就用 Tier 1（绝大多数场景）；只有交互复杂到 Schema 表达不了时才用 Tier 2。Tier 1 页面会随控制台升级自动获得新样式，Tier 2 需要自己维护前端。

## 2. Tier 0：自动页与配置表单

每个插件自动拥有 `/p/{id}/_about`：描述文件信息、已注册命令、冷却规则、`Plugin.{id}` 日志，以及 `@Config` 字段生成的配置表单。

配置表单从 `@Config` 字段的数据类主构造参数反射得到，不要求 `@Serializable`。用 `@WebField`（`top.zoyn.xkbot.api.config.WebField`）补充展示信息：

```kotlin
data class SigninConfig(
    @WebField(label = "每日奖励下限", help = "单位：积分", order = 1)
    val rewardMin: Int = 5,
    @WebField(label = "欢迎语", multiline = true)
    val welcome: String = "签到成功",
    @WebField(label = "API 密钥", secret = true)
    val apiKey: String = "",
    val mode: Mode = Mode.DAILY,          // 枚举 → 下拉框
    val groups: List<Long> = emptyList(), // List<String/数字/布尔/枚举> → 列表
    val reward: Reward = Reward(),        // 嵌套 data class → 展开为 reward.xxx
) {
    init { require(rewardMin >= 0) { "rewardMin 不能为负数" } }
}
```

| Kotlin 类型 | 表单 `kind` |
|---|---|
| `String`、`Char` | `text`（`multiline = true` 时 `textarea`） |
| `Int` / `Long` / `Short` / `Byte` / `Double` / `Float` | `number` |
| `Boolean` | `switch` |
| 枚举 | `select`（选项为常量名） |
| 元素为字符串 / 数值 / 布尔 / 枚举的 `List` / `Set` | `list` |
| 非空嵌套 data class | 展开为点分键（最多 4 层） |
| 其他（`Map`、对象列表、可空嵌套类等） | `json` |

- `order` 小的在前，相同时按声明顺序；嵌套类的字段排在父字段的位置。
- `secret = true`：读取时返回 `"******"`，提交 `"******"` 视为不修改。审计只记录修改了哪些键，不记录值。
- 没标 `secret` 的字段也会按名称自动打码，防止旧插件的密钥被只读账号看到：
  - 文本字段名的最后一个词是 `password` / `secret` / `token` / `cookie` / `credential` / `authorization`，或者是 api / secret / private / access 等词后面跟 `key`（如 `apiKey`、`botToken`、`dbPassword`），整个字段按 `secret` 处理。`galleryKey`、`maxTokens`、`apiKeyEnvironmentVariable` 不算。
  - `list` / `json` 字段（如供应商列表）内部按键名打码，例如 `providers[0].apiKey`、`headers.Authorization`。保存时把仍是 `"******"` 的位置还原成原值，数组元素按 `id` / `name` / `key` 字段对应。新增的项如果密钥还是 `"******"`，会报错要求重新填写，不会把掩码写进配置。
  - 自动识别只是兜底，密钥字段仍然建议显式写 `secret = true`。
- 保存流程：字段级校验（类型、枚举取值）→ 用主构造器重建对象（`init { require(...) }` 失败时整体报错）→ `ConfigStore.save` 写回 → 字段立即更新，文件监听随后发布 `ConfigReloadEvent` → 审计 `plugin.config`。有错误时不写入。
- 保存后 `@Config` 字段立刻换成新对象，每次用到时读 `config.xxx` 就能拿到新值。在 `onEnable` 里复制到别的变量、或者用它建好的定时任务（比如轮询间隔）不会跟着变：在 `help` 里写明「改后需重载插件」，或者监听 `ConfigReloadEvent` 自己重建。
- Kotlin 2.3 会对标在主构造参数上的 `@WebField` 给出警告「This annotation is currently applied to the value parameter only…」。不影响使用；想消掉就写成 `@param:WebField(...)`。

在 Tier 1 页面里也可以用 `configForm()` 嵌入同一个表单。

## 3. Tier 1：声明式页面

在 `onEnable` 里调用 `webUi { }`。每次注册返回的句柄都会自动登记到插件资源作用域（kind = `web`），插件禁用时统一注销，和 `commands {}`、`on<E> {}` 一样不需要手动管理。Web 控制台未启用时全部调用都是 no-op，插件不用判断。

```kotlin
class SigninPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        webUi {
            // 只读数据源 → GET /api/plugins/signin/ui/data/{name}，默认任意已登录账号可读
            dataSource("summary") { SummaryDto(repo.countToday(), repo.countYesterday()) }
            dataSource("history") { call -> repo.dailyCounts(days = call.queryInt("days") ?: 14) }
            dataSource("ranking") { mapOf("items" to repo.ranking(200)) }

            // 写操作 → POST …/actions/{name}；默认要求 admin，宿主自动写审计 plugin.action
            action("resetUser") { call ->
                val req = call.body<ResetRequest>()      // @Serializable 或 Map<String, Any?>
                repo.reset(req.qq)
                publish("updated")                       // → /ws/events 的 plugin.signin.updated
                ActionResult.ok("已清零 ${req.qq}", refresh = listOf("ranking"))
            }

            page("dashboard", title = "签到看板", icon = "chart", keywords = listOf("签到")) {
                source("history", query = mapOf("days" to "14"), refreshSec = 60)
                source("summary", topics = listOf("updated"))   // 收到 plugin.signin.updated 时重新拉取

                grid(columns = 4) {
                    stat("今日签到", bind = "summary.today", unit = "人")
                    stat("昨日签到", bind = "summary.yesterday", unit = "人")
                }
                grid(columns = "2:1") {
                    card("近 14 天") { barChart(bind = "history", x = "date", y = "count") }
                    card("运营操作") {
                        actions { button("grantMakeup", "补签昨天", confirm = "确定补签？") }
                    }
                }
            }
            page("ranking", title = "积分排行", icon = "trophy", navOrder = 1) {
                table(bind = "ranking.items", rowKey = "qq", search = listOf("name", "qq"), pageSize = 20) {
                    column("rank", "#")
                    column("name", "昵称")
                    column("qq", "QQ", format = ValueFormat.QQ)
                    column("points", "积分", format = ValueFormat.NUMBER, align = Align.RIGHT)
                    mutedColumn("lastSignIn", "最后签到", format = ValueFormat.RELATIVE)
                    rowAction(
                        "resetUser", "清零", tone = ActionTone.DANGER,
                        typeToConfirm = "{row.qq}", body = mapOf("qq" to "{row.qq}"),
                    )
                }
            }
            widget("today", title = "今日签到", size = WidgetSize.SM, link = "/p/signin/dashboard") {
                stat("今日签到", bind = "summary.today", unit = "人")
            }
        }
    }
}
```

### 3.1 数据绑定与数据源

- `bind = "源名.路径"`：`summary.today`、`ranking.items`、`summary.list.0.name`。只取值，不做计算；需要算的请在数据源里算好。
- 页面挂载时并行拉取用到的数据源。只在 `bind` 里出现、不带参数的数据源不必声明，宿主会从节点里收集补全到 `sources`；需要查询参数、轮询（`refreshSec`）或订阅事件（`topics`）时用 `source(...)` 声明。
- `topics` 写短名（`updated` → `plugin.{id}.updated`）或完整主题（`plugin.other.changed`、`ui.manifest.changed`）。
- 数据源 / 动作名：`[A-Za-z0-9_.-]{1,64}`，不能含 `..`，同一插件内唯一。

处理器返回值的序列化规则（数据源返回值与 `ActionResult.data` 相同）：

| 返回值 | 结果 |
|---|---|
| `null`、`Unit` | `null` |
| `String` / 数字 / `Boolean` / `Char` | 原样 |
| 枚举 | 常量名 |
| `Map<*, *>` | 对象（键用 `toString()`） |
| `List` / `Set` / 数组 | 数组 |
| `JsonElement` | 原样 |
| 带 `@Serializable` 的类 | 用它的序列化器 |
| 其他 | 500，日志报出插件 id 与类型名 |

### 3.2 WebCall

处理器参数 `call: WebCall`：

- `call.account`：当前 Web 账号（`username`、`role: WebRole`）
- `call.query("k")`、`call.queryInt("k")`、`call.queryLong("k")`、`call.queryBoolean("k")`、`call.queryParameters`
- `call.body<T>()`：解码请求体。`T` 可以是 `@Serializable` 类、`List<Dto>`、`Map<String, Any?>`、`JsonElement`、`String`。解码失败返回 400（不算插件故障）
- `call.bodyText`：原始请求体

处理器里抛 `WebBadRequestException("…")` 返回 400；抛其他异常返回 500 `{"error": "...", "plugin": "<id>"}`，只影响这一次请求。

### 3.3 动作与审计

- `action(name, minRole = WebRole.ADMIN, audit = true) { call -> ActionResult }`
- `ActionResult.ok(message, data, refresh)` / `ActionResult.fail(message)`。`fail` 时 HTTP 仍是 200，前端按 `ok` 显示失败通知；`refresh` 列出成功后要重新拉取的数据源。
- `audit = true`（默认）时写审计 `plugin.action`，`target = "plugin=<id> action=<name>"`，带执行者（Web 账号名）。处理器抛异常也会写一条失败审计。高频且无副作用的动作可以设 `audit = false`。
- 前端提交时，按钮的 `body` 与表单值合并（表单值优先）；`confirm` / `typeToConfirm` / `body` 里的字符串支持 `{row.字段}`、`{form.字段}`、`{query.字段}` 模板。

### 3.4 Schema 节点参考（v1，已冻结）

所有节点都有可选的 `id` 与 `visibleFor`（最低角色，低于则不渲染）。DSL 函数与 JSON `type` 对应如下。

| DSL | type | 主要参数 |
|---|---|---|
| `stack(gap) {}` | `stack` | `gap`: `Gap.SM/MD/LG` |
| `grid(columns) {}` | `grid` | `1`–`4` 或 `"2:1"` / `"1:2"`，窄屏自动单列 |
| `card(title, subtitle) {}` | `card` | 块内 `headerAction(...)` 添加标题栏按钮 |
| `tabs { tab("标签") {} }` | `tabs` | |
| `section(title, description) {}` | `section` | |
| `stat(label, bind, unit, format, hint, hintBind, tone, icon)` | `stat` | |
| `kv { item(label, bind, format) }` | `kv` | |
| `table(bind, rowKey, searchable, search, pageSize, empty, server, selectable, selectionKey) { column(); rowAction() }` | `table` | `search` 非空时只搜这些列 |
| `chart(kind, bind, x, y, height)` / `barChart` / `lineChart` | `chart` | `x` / `y` 为数组元素的字段名 |
| `badge(text 或 bind, tone)` | `badge` | `ok` / `warn` / `danger` 色调自动带状态圆点；`dot` 可显式覆盖 |
| `markdown(text)` | `markdown` | 子集：段落、粗斜体、行内代码、链接、列表；不渲染 HTML |
| `alert(text, tone, title)` | `alert` | |
| `logView(logger, levels, limit)` | `log-view` | `logger` 省略为 `Plugin.{id}` |
| `empty(title, description)` | `empty` | |
| `text(text 或 bind, tone, mono)` | `text` | |
| `form(action, submitLabel, …, initial) { text(); number(); … }` | `form` | 字段：`text` `textarea` `number` `switch` `select` `multiselect` `qq` `group` `password`；`initial` 用于编辑回填，见 3.6 |
| `dialog(id, title, subtitle) {}` / `drawer(...) {}` | `dialog` / `drawer` | 参数化弹窗模板，由 `openOverlay(target, label, params)` 打开，见 3.6 |
| `actions { button(...) }` | `actions` | |
| `link(label, to, icon)` | `link` | `to` 为 `/p/...` 或内建路由 |
| `configForm(file)` | `config-form` | 嵌入 Tier 0 配置表单 |

- `ValueFormat`：`NUMBER` `PERCENT` `DURATION`（毫秒）`BYTES` `DATETIME` `RELATIVE` `QQ` `GROUP`
- `Tone`：`DEFAULT` `OK` `INFO` `WARN` `DANGER` `ACCENT`；按钮用 `ActionTone`：`DEFAULT` `PRIMARY` `DANGER`
- `icon`：前端图标集名称（`chart`、`users`、`star`、`trophy`、`list`、`book`、`gift`、`settings`、`bot`、`zap` 等），未知名称显示默认图标
- 页面 / 小组件 id：`[a-z0-9-]{1,32}`，`_` 开头保留给宿主；同一插件内唯一（页面与小组件各自独立）。不合法或重复时注册立即抛 `IllegalArgumentException`，消息里带插件 id
- 小组件 `size`：`SM`（1 列）/ `MD`（2 列）/ `LG`（整行）；`link` 省略时指向 `/p/{id}`
- 前端遇到未知节点只在该位置提示「需要更新版本的控制台」，其余照常渲染

也可以不用 DSL，直接构造 `WebPage.Schema(id, title, layout = UiNode.Stack(...))` 再调用 `webUi { page(it) }` 或 `context.web.page(...)`。直接调用 `context.web` 注册的条目不会自动登记到资源作用域，但插件卸载时宿主仍会兜底清理。

### 3.5 表格列的展示方式

除了 `column()`，`TableBuilder` 还提供三种专用列，用来还原控制台设计规范里的表格观感：

| 方法 | 效果 | 典型用途 |
|---|---|---|
| `column(key, label, format, align)` | 常规单元格 | 主内容 |
| `mutedColumn(key, label, format, align)` | 次要信息弱化色（`--text-3`） | 时间、模型名、分辨率 |
| `ellipsisColumn(key, label, format, align)` | 超长内容截断，悬浮显示完整值 | 提示词、备注 |
| `badgeColumn(key, label, tones, align)` | 值渲染为彩色徽标 | 状态列 |

```kotlin
table(bind = "jobs.items", rowKey = "id") {
    column("id", "ID")
    badgeColumn(
        "status", "状态",
        tones = mapOf("成功" to Tone.OK, "失败" to Tone.DANGER, "已取消" to Tone.WARN),
    )
    mutedColumn("at", "时间", format = ValueFormat.RELATIVE)   // 渲染为「2 分钟前」并弱化
    mutedColumn("model", "模型")
    ellipsisColumn("prompt", "提示词")
    column("elapsed", "耗时", format = ValueFormat.DURATION, align = Align.RIGHT)
}
```

- `badgeColumn` 的 `tones` 是「单元格值 → 色调」映射；未命中的值用默认色调，映射为空则全部走默认样式。
- `align = Align.RIGHT` 的数字列自动使用等宽数字（`tabular-nums`），与徽标列互不冲突。
- 未使用这些新方法时，页面 schema 与旧版逐字段一致，老插件行为不变。

### 3.6 可编辑列表：弹窗、编辑回填与密码字段

典型的「列表 + 新增 + 编辑 + 删除」由四部分组成：列表数据源、详情数据源、增 / 改 / 删三个动作，以及两个弹窗。完整可运行示例见 `samples/echo-plugin` 的 `/p/echo/hooks` 页面（`EchoWebUi.kt`、`EchoHooks.kt`）。

```kotlin
page("hooks", title = "推送目标") {
    source("hooks", topics = listOf("hooks-updated"))
    card("推送目标") {
        headerOpenOverlay("hook-create", "新增推送目标", tone = ActionTone.PRIMARY)
        table(bind = "hooks", rowKey = "id") {
            column("name", "名称")
            openOverlay("hook-edit", "编辑", params = mapOf("id" to "{row.id}"))
            rowAction("deleteHook", "删除", tone = ActionTone.DANGER, confirm = "确定删除？",
                body = mapOf("id" to "{row.id}"), refresh = listOf("hooks"))
        }
    }
    dialog("hook-create", title = "新增推送目标") {
        form("createHook", submitLabel = "新增", refresh = listOf("hooks")) { hookFields() }
    }
    dialog("hook-edit", title = "编辑推送目标") {
        source("hookDetail", query = mapOf("id" to "{param.id}"))   // 弹窗打开时按参数加载
        form(
            "updateHook", submitLabel = "保存",
            body = mapOf("id" to "{param.id}"),                     // id 随表单一起提交
            refresh = listOf("hooks", "hookDetail"),
            initial = "hookDetail",                                 // 用详情数据回填表单
        ) { hookFields() }
    }
}
```

**弹窗参数**

- `dialog` / `drawer` 是模板，不直接渲染；由行内 `openOverlay`、卡片 `headerOpenOverlay` 或 `actions { openOverlay(...) }` 打开。
- `params` 里的值可引用 `{row.字段}`；弹窗内部用 `{param.名称}` 读取，可用于 `source` 的 `query` 和表单的 `body`。
- 表单提交成功后按 `refresh` 刷新数据源；新增和编辑共用一套字段时，建议抽成 `FormBuilder` 扩展函数。

**`initial`：编辑回填**

- `initial` 是一个 bind 路径（通常就是弹窗里声明的数据源名）。数据到达后，表单按**字段 key 同名**取值回填，所以详情数据源返回的字段名要和表单 key 一致。
- 数据还没到时提交按钮不会执行，避免用默认值覆盖原记录；数据源加载失败时表单顶部显示错误提示。
- 不写 `initial` 时表单使用各字段的 `default`，适合新增场景。
- `initial` 不能是空串，否则注册时抛 `IllegalArgumentException`。

**`password`：敏感字段**

- `password(key, label, required, placeholder, help, maxLength)` 渲染为密码输入框，**永远不参与 `initial` 回填**，打开编辑弹窗时总是空的。
- 非必填时 `help` 默认为「留空则不修改」。动作里要按这个约定实现：留空时 body 里是 `null`，收到就保留原值，只有非空时才覆盖。
- 回填被跳过只是前端行为，不能代替后端脱敏：详情 / 列表数据源本身就不应返回令牌原文，可以返回「已配置 / 未配置」之类的状态字段（示例里的 `tokenSet`）。

## 4. Tier 2：自定义页面

### 4.1 Kotlin 侧

```kotlin
webUi {
    dataSource("entries", minRole = WebRole.ADMIN) { store.all() }
    action("save") { call -> /* … */ ActionResult.ok("已保存", data = saved, refresh = listOf("entries")) }
    action("delete") { call -> store.delete(call.body<IdRequest>().id); ActionResult.ok("已删除") }

    customPage("editor", title = "词库编辑器", icon = "book", minRole = WebRole.ADMIN) {
        entryAsset("editor")            // 从 web/xkbot-web.json 查带 hash 的实际文件名
        isolation = Isolation.SHADOW    // 来源不完全可信时用 Isolation.IFRAME
    }
}
```

- 入口文件在 jar 内 `web/` 目录，宿主以 `GET /plugin-assets/{id}/{version}/{path}` 提供，manifest 里的 `entry` 是完整 URL。
- 文件名带内容 hash，运行时用 `entryAsset(name)`（或 `asset(name)`）查实际文件名：先读 `web/xkbot-web.json`（SDK Vite 预设输出的 `{入口名: 文件名}`），再读 `web/.vite/manifest.json`（键为源文件路径，或 `isEntry` 条目的 `name`）。找不到时 `entryAsset` 抛 `IllegalStateException`；示例插件先用 `asset("editor") == null` 判断，前端没构建时只跳过页面注册。
- 也可以直接写 `entry = "editor-3f9a1c.js"`（可带 `web/` 前缀，不能含 `..`）。
- `/plugin-assets` 不鉴权（只放代码，数据一律走带鉴权的 `/api/plugins/{id}/ui/**`），响应 `Cache-Control: public, max-age=31536000, immutable` 与 `Access-Control-Allow-Origin: *`；只读插件自己 jar 里的 `web/`，拒绝 `..` 与目录，版本号必须与已加载版本一致。
- 全局 `web-console.plugin-isolation = "iframe"` 时所有 Tier 2 页面一律按 IFRAME 加载。

### 4.2 前端工程

推荐结构（参照 `samples/custom-page-plugin`）：

```
my-plugin/
├─ build.gradle.kts
├─ src/main/kotlin/…               # 插件代码
├─ src/main/resources/web/         # 前端构建产物（Gradle 打进 jar）
└─ web-src/
   ├─ package.json                 # devDependencies: @xkbot/plugin-sdk、vite、typescript
   ├─ vite.config.ts
   ├─ index.html + src/dev.ts      # 只给 vite dev 用的 mock 宿主
   └─ src/editor.ts                # 页面入口
```

仓库内的插件把 `web-src` 加进 `core/web-console/ui/pnpm-workspace.yaml`，用 `workspace:*` 引用 SDK。仓库外的插件项目见 [§8.4](#84-仓库外项目的-tier-2-前端)。

`vite.config.ts` 使用 SDK 预设：

```ts
import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";
import { xkbotPluginPage } from "@xkbot/plugin-sdk/vite";

export default defineConfig(xkbotPluginPage({
  root: fileURLToPath(new URL(".", import.meta.url)),
  entry: { editor: "src/editor.ts" },   // 键 = 产物文件名前缀 = xkbot-web.json 的键 = entryAsset 的参数
}));
```

预设做的事：library 模式只输出 ESM；文件名带 hash（`editor-<hash>.js`，chunk 在 `chunks/`，资源在 `assets/`）；默认输出到 `../src/main/resources/web/` 并清空该目录；写出 `xkbot-web.json`；`base: "./"`；dev server 端口 5174。v1 不共享宿主的 React（CSP 不允许内联 import map），依赖自行打包或用原生 DOM；CSS 用 `import css from "./x.css?inline"` 注入 Shadow Root。

页面入口：

```ts
import { definePage, type PageContext } from "@xkbot/plugin-sdk";
import css from "./editor.css?inline";

export default definePage({
  async mount(root, ctx: PageContext) {
    root.innerHTML = `<style>${css}</style><div class="wb"></div>`;   // 可直接用 var(--accent) 等设计令牌
    const entries = await ctx.api.data<Entry[]>("entries");
    render(root, entries);
    const off = ctx.api.subscribe("updated", () => reload());          // plugin.{id}.updated
    return () => off();                                                // 卸载 / 切页 / 插件重载时调用
  },
  onRoute(subpath) {                                                   // /p/custom-page/editor/entry/3 → "entry/3"
    select(subpath);
  },
});
```

`PageContext` 主要成员：

| 成员 | 说明 |
|---|---|
| `plugin` / `page` / `user` | 插件 id 与版本、页面 id、当前账号（`username`、`role`） |
| `api.data(source, query?)` | `GET …/ui/data/{source}` |
| `api.action(name, body?)` | `POST …/ui/actions/{name}`，返回 `{ok, message, data, refresh}`；`ok:false`、403、500 时 reject |
| `api.subscribe(topic, fn)` | 只能订阅本插件的 `plugin.{id}.*`（短名或完整主题，末段可用 `*`），返回退订函数 |
| `route.subpath` / `route.navigate(sub)` | 子路径；只有子路径变化时宿主不重新挂载，只调 `onRoute` |
| `ui.toast(...)` / `ui.confirm({...})` | 宿主统一样式的通知与确认框（支持 `typeToConfirm`） |
| `nav.open(path)` | 打开控制台内其他页面，宿主校验只允许站内路径 |
| `theme.mode` / `theme.density` / `theme.onChange` | 主题与密度 |

隔离方式：

- **SHADOW（默认）**：宿主 `import()` 入口并挂进 Shadow Root，已注入 SDK 的 `base.css`（Shadow DOM 不继承宿主的全局 reset）。样式不外泄，设计令牌能穿透。
- **IFRAME**：`sandbox="allow-scripts"` 的 `/plugin-frame.html?entry=…`，`ctx` 经 postMessage 桥接，宿主代发全部请求。

> **SHADOW 模式不做接口隔离。** `ctx.api` 只能访问本插件的 `/api/plugins/{id}/ui/**`，但插件脚本与控制台同源，可以直接 `fetch` 任意 `/api`，拥有当前登录者的全部前端权限。不完全可信的插件请用 IFRAME，或全局设置 `web-console.plugin-isolation = "iframe"`。IFRAME 宿主页的 CSP 为 `connect-src 'none'`，插件只能经 postMessage 由宿主代发请求。

错误边界：`mount` 抛错或 10 秒内未完成，显示带插件 id / 版本 / 错误信息的错误卡片和「重试」，不影响外壳与其他页面。

### 4.3 Gradle 接线

参照 `samples/custom-page-plugin/build.gradle.kts`：注册一个 `Exec` 任务在 `core/web-console/ui` 下执行 `pnpm --filter <包名> build`，依赖 `:core:web-console:uiInstall`，并让 `processResources` 依赖它；`-PskipUi=true`（或环境变量 `XKBOT_SKIP_UI=1`）时跳过，使用上次的产物。Windows 下命令是 `pnpm.cmd`。

### 4.4 调试

- **脱离 Bot 开发**：`pnpm --filter <包名> dev` 打开 `http://localhost:5174`。`src/dev.ts` 用 `createMockHost(page, { plugin, page, user, data: {...}, actions: {...} })` 模拟宿主：设计令牌、主题 / 密度切换、Shadow Root、子路径（存在 URL hash）、toast / confirm；`host.publish("updated")` 模拟服务端推送。mock 的数据源 / 动作返回结构要与 Kotlin 侧一致。
- **接入真实控制台**：构建前端 → `./gradlew :your-plugin:jar` → 把 jar 放进 `plugins/` → 控制台「插件」页加载或 `/plugin reload <id>`。入口文件名随内容变化，重载后 manifest 自动更新，浏览器不用刷新。
- `web-console.dev-overrides`（让控制台从本地 dev server 加载入口）是设计稿里的规划，后端尚未实现。
- 排查：`GET /api/ui/manifest` 看页面是否登记、`entry` 是否正确；直接访问 `entry` URL 看资源是否 200；`Plugin.{id}` 日志里有处理器异常与「返回值无法序列化」提示。

## 5. 权限与审计

- 页面、小组件、数据源、动作各自声明 `minRole`（`WebRole.USER` / `ADMIN` / `SUPERADMIN`），这是 **Web 账号角色**，与权限节点无关。默认：页面 / 小组件 / 数据源 `USER`，动作 `ADMIN`。
- 服务端强制校验：角色不足 403，插件或条目不存在 404。manifest 按角色过滤只是隐藏入口。
- 配置表单：读取任意已登录账号可用（secret 打码），写回需要 admin，审计 `plugin.config`。
- 审计：动作 `plugin.action`（默认开启）、配置 `plugin.config`，都带执行者。需要额外记录的业务细节请放进 `ActionResult.message`。
- 所有接口都在 `/api/plugins/{id}/ui` 之下，插件不能注册任意路径。

## 6. 生命周期与热重载

1. 插件加载时框架为它创建一个绑定了插件 id、版本与 ClassLoader 的 `WebUi`（`context.web`）。Web 控制台未启用时是 no-op 实现（`available = false`）。
2. `onEnable` 中注册；每次注册或注销页面 / 小组件，manifest `rev` +1 并向 `/ws/events` 推送 `ui.manifest.changed`，已打开的控制台重新拉取 manifest，刷新侧栏与路由。数据源 / 动作的增减不影响 `rev`。
3. 禁用 / 卸载：框架 cancel 插件作用域 → `onDisable` → `resourceScope.closeAll()` 注销全部注册项 → 关闭门面（兜底清理没登记到作用域的条目）。正在查看该插件页面的用户看到「插件正在重载 / 已卸载」占位。
4. 重载：同一插件重新登记同 id 页面后，页面自动恢复。
5. 注册表只弱引用插件 ClassLoader，条目关闭即释放，卸载后不会触发 ClassLoader 泄漏告警。处理器里不要把插件对象存进宿主或其他插件的全局结构。
6. `publish(topic, payload)` 推送 `plugin.{id}.{topic}`；topic 段只能是 `[A-Za-z0-9_-]`，多段用 `.` 连接。事件不回放，前端收到后只做重新拉取，所以 payload 尽量小。

## 7. 接口速查

| 接口 | 说明 |
|---|---|
| `GET /api/ui/manifest` | 插件页面 + 小组件 + `rev`，按角色过滤 |
| `GET /api/plugins/{id}/ui/pages/{page}/schema` | Tier 1 schema |
| `GET /api/plugins/{id}/ui/widgets/{widget}/schema` | 小组件 schema |
| `GET /api/plugins/{id}/ui/data/{source}?k=v` | 数据源 |
| `POST /api/plugins/{id}/ui/actions/{action}` | 动作 |
| `GET` / `POST /api/plugins/{id}/ui/config` | Tier 0 配置表单 |
| `GET /plugin-assets/{id}/{version}/{path}` | Tier 2 静态资源 |
| `WS /ws/events?topics=plugin.{id}.*` | 插件事件 |

## 8. 给现有插件加页面

### 8.1 不改代码能得到什么

插件升级到新框架后，不改一行代码也有：

- 控制台「插件」页的详情抽屉和 `/p/{id}/_about` 概览页：描述文件信息、已注册命令、冷却规则、`Plugin.{id}` 日志。
- 有 `@Config` 字段时，「配置 → 插件配置」里出现该插件，配置表单从数据类自动生成（§2）。名称像密钥的字段自动打码。

建议顺手做两件事：给配置字段补 `@WebField(label, help)`；给密钥字段写 `secret = true`。

### 8.2 加一个 Tier 1 页面

依赖不用改：`plugin-api` 已经传递了 `web-api`，`webUi {}`、`ActionResult` 等都能直接用。在 `onEnable` 里加一段 `webUi {}`，下面以一个定时轮询的插件为例：

```kotlin
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.ValueFormat

override suspend fun onEnable() {
    registerCommands()                       // 原有代码不动
    context.scheduler.repeat(10.seconds, interval) { pollAndBroadcast() }

    webUi {
        dataSource("status") {
            mapOf(
                "lastPollAt" to lastPollAt?.toEpochMilli(),
                "lastError" to (lastError ?: "无"),
                "targets" to config.targetGroupIds.size,
            )
        }
        action("pollNow") {                  // 默认要求 admin，自动写审计
            pollAndBroadcast()
            publish("polled")
            ActionResult.ok("已执行一次轮询", refresh = listOf("status"))
        }
        page("status", title = "预警状态", icon = "zap") {
            source("status", refreshSec = 30, topics = listOf("polled"))
            grid(columns = 3) {
                stat("上次轮询", bind = "status.lastPollAt", format = ValueFormat.RELATIVE)
                stat("推送群数", bind = "status.targets", unit = "个")
                stat("最近错误", bind = "status.lastError")
            }
            card("操作") { actions { button("pollNow", "立即轮询", confirm = "现在执行一次轮询？") } }
            card("日志") { logView() }
        }
    }
}
```

要点：

- 数据源返回 `Map`、`List`、基本类型或 `@Serializable` 类。普通类会返回 500（§3.1 的序列化规则）。
- 处理器是 `suspend` 函数，可以直接调用插件里的挂起函数。
- 不需要在 `onDisable` 里注销，插件禁用时自动回收。
- 页面出现在侧栏「插件页面」分组，地址是 `/p/{id}/{page}`。

### 8.3 仓库外的插件项目怎么拿到新 API

插件不在 XkBot 仓库里时，有两种方式依赖 API，两种都已验证可以编译。

**方式 A：composite build（开发期推荐）**。插件的 `settings.gradle.kts`：

```kotlin
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        maven("https://libraries.minecraft.net/")   // command-api 依赖的 brigadier 只发布在这里
    }
}
rootProject.name = "my-plugin"
includeBuild("D:/1NF/XkBot")                        // 改成你的 XkBot 仓库路径
```

`build.gradle.kts` 里照常写 `compileOnly("top.zoyn.xkbot:plugin-api:1.4.0")`。Gradle 会直接用仓库里的源码，主仓库改了 API 不用再发布。

**方式 B：mavenLocal**。先在 XkBot 仓库执行一次：

```bash
./gradlew publishToMavenLocal -PskipUi=true
```

这条命令会发布全部 API 模块（含新增的 `web-api` 和 `image-render`）。插件的仓库列表写 `mavenLocal()`、`mavenCentral()`、`maven("https://libraries.minecraft.net/")`。**框架 API 每次变化都要重新发布**，否则插件编译时看到的还是旧 API，`webUi {}`、`@WebField` 会报找不到。

两种方式共同的要求：

- 框架 API 一律 `compileOnly`，不要打进插件 jar。
- Kotlin 用 2.3.x，与框架一致；2.2.x 也能编译。JVM toolchain 21。

### 8.4 仓库外项目的 Tier 2 前端

`@xkbot/plugin-sdk` 没有发布到 npm，仓库外的项目用本地路径引用。推荐目录结构与 §4.2 相同，`web-src/` 是一个独立的 pnpm 项目，不加入任何 workspace。

`web-src/package.json`：

```json
{
  "name": "my-plugin-web",
  "private": true,
  "type": "module",
  "scripts": { "dev": "vite", "build": "vite build", "typecheck": "tsc -p tsconfig.json" },
  "devDependencies": {
    "@xkbot/plugin-sdk": "file:../../XkBot/core/web-console/ui/packages/plugin-sdk",
    "@types/node": "^24.0.0",
    "typescript": "~5.9.3",
    "vite": "^8.3.6"
  }
}
```

- 用 `file:`，路径相对 `web-src/` 写，换机器时只改这一处。`file:` 会把 SDK 复制一份，**SDK 更新后要重新 `pnpm install`**。
- 不推荐 `link:`。构建能过，但 SDK 的 `vite.d.ts` 会解析到 XkBot 仓库里那份 vite，和你装的 vite 类型不一致，`vite.config.ts` 做类型检查时报 TS2769。
- `vite` 和 `typescript` 要自己声明，SDK 只把 vite 列为 peer 依赖。
- 安装时加 `--ignore-workspace`（`pnpm install --ignore-workspace`），防止项目放在某个 pnpm workspace 下面时被它接管。

`web-src/tsconfig.json`：不能像仓库内的示例那样 `extends` XkBot 的 `tsconfig.base.json`，要写完整配置：

```json
{
  "compilerOptions": {
    "target": "ES2022",
    "lib": ["ES2023", "DOM", "DOM.Iterable"],
    "module": "ESNext",
    "moduleResolution": "bundler",
    "strict": true,
    "noEmit": true,
    "isolatedModules": true,
    "verbatimModuleSyntax": true,
    "skipLibCheck": true,
    "types": ["node"]
  },
  "include": ["src", "vite.config.ts"]
}
```

- `moduleResolution` 必须是 `bundler`：SDK 的 `exports` 直接指向 `.ts` 源码。
- `src/env.d.ts` 里自己声明 CSS 内联导入：`declare module "*.css?inline" { const css: string; export default css; }`。
- 不想装 `@types/node` 时，去掉 `types` 并把 `vite.config.ts` 移出 `include`。

`vite.config.ts` 与 §4.2 相同（`xkbotPluginPage({ root, entry: { editor: "src/editor.ts" } })`），默认输出到 `../src/main/resources/web/`。

Gradle 接线（`build.gradle.kts`）：

```kotlin
import org.gradle.internal.os.OperatingSystem

val webSrcDir = layout.projectDirectory.dir("web-src")
val pnpm = if (OperatingSystem.current().isWindows) "pnpm.cmd" else "pnpm"
val skipUi = providers.gradleProperty("skipUi").map { it.toBoolean() }.orElse(false)

val webInstall = tasks.register<Exec>("webInstall") {
    onlyIf { !skipUi.get() }
    workingDir = webSrcDir.asFile
    commandLine(pnpm, "install", "--ignore-workspace")
    inputs.file(webSrcDir.file("package.json"))
    outputs.dir(webSrcDir.dir("node_modules"))
}
val webBuild = tasks.register<Exec>("webBuild") {
    dependsOn(webInstall)
    onlyIf { !skipUi.get() }
    workingDir = webSrcDir.asFile
    commandLine(pnpm, "build")
    inputs.files(fileTree(webSrcDir) { exclude("**/node_modules/**") })
    outputs.dir(layout.projectDirectory.dir("src/main/resources/web"))
}
tasks.named("processResources") { dependsOn(webBuild) }
```

`./gradlew jar` 会依次执行 `webInstall → webBuild → processResources → jar`。用 `jar tf build/libs/*.jar` 检查：应包含 `xkbot-plugin.json`、`web/xkbot-web.json`、`web/<入口>-<hash>.js`，并且没有 `top/zoyn/**` 下的 class。

构建机器没有 pnpm 时，可以把 `src/main/resources/web/` 的产物提交进仓库，构建时加 `-PskipUi=true`。

### 8.5 部署与验证

1. `./gradlew jar`，把 jar 放进 bot 的 `plugins/`，替换旧 jar。
2. 在控制台「插件」页加载或重载，或执行 `/plugin reload <id>`。浏览器不用刷新，侧栏会自己更新。
3. 页面没出现时按顺序检查：`GET /api/ui/manifest` 里有没有这个插件 → `Plugin.{id}` 日志有没有注册异常 → 当前账号的角色是否满足页面的 `minRole`。

## 9. 旧插件升级须知

**已经编译好的旧插件 jar 不用重新编译。** 新 API 只增不减：`PluginResourceScope.track` 保留了单参数签名，`PluginContext.web` 有默认实现。多个外部插件用新 API 重新编译，源码也不用改。

升级时要注意：

1. **整体替换 `framework/` 目录。** 这一版新增了 `xkbot-web-api-1.4.0.jar`。只覆盖部分 jar 会在启动时报 `NoClassDefFoundError: top/zoyn/xkbot/api/web/WebUi`。升级步骤见 [部署与升级](deployment-upgrade.md)。
2. **仓库外项目要更新 API 才能用新功能**：用 mavenLocal 的重新 `publishToMavenLocal`，用 composite build 的不用做（§8.3）。
3. **配置会显示在控制台里。** 任意已登录账号（包括只读成员）都能看到 `@Config` 的值。密钥字段补上 `@WebField(secret = true)`。名称像密钥的字段框架会自动打码，但名字不典型的（如 `sk`、`pass`）认不出来。
4. **配置可以在网页上改。** 保存后 `@Config` 字段立刻更新。在 `onEnable` 里缓存了配置值的插件，改完要重载才生效（§2）。
5. **`context.scheduler.repeat` 创建的周期任务会在插件卸载时自动取消。** 以前重载插件可能留下旧任务继续跑，现在不会了。插件自己在 `onDisable` 里取消也没问题，重复取消无害。一次性任务（`schedule` / `run`）不会自动取消，还没跑完的长任务仍要在 `onDisable` 里自己取消。
6. **`handleFriendRequest` / `handleGroupRequest` 失败时抛 `BotActionException`**，以前只打日志。自动同意申请的插件要 `try/catch`。
7. **`PluginErrorEvent.pluginId` 改为真实的插件 id**，以前统一是 `<listener>` / `<runtime>`。按这个字段过滤的监听器要跟着改。
8. **`table` 保留了旧参数表的重载**，按旧版 `web-api` 编译的插件无需重编即可继续调用。该重载标记为 `DeprecationLevel.HIDDEN`，新代码不会看到它；但它不会永久保留，建议下次重编时去掉 `server` / `selectable` / `selectionKey` 以外的差异即可自然迁移。
9. **表格列新增 `mutedColumn` / `ellipsisColumn` / `badgeColumn`**（§3.5）。它们都是新增方法，`column()` 的签名与行为完全未变，老插件页面渲染结果逐字段一致。

## 10. 常见问题

| 现象 | 原因与处理 |
|---|---|
| 侧栏没有插件页面 | 插件没启用；`webUi {}` 之前的代码抛了异常；当前账号角色低于 `minRole`；Web 控制台没开（`webUi` 是 no-op）。先看 `GET /api/ui/manifest` |
| 启用插件时报 `IllegalArgumentException`，消息里带插件 id | 页面 / 小组件 id 不合法或重复，只能用 `[a-z0-9-]{1,32}`，且不能以 `_` 开头 |
| 数据源返回 500，日志提示「返回值无法序列化」 | 返回了普通类。改成 `Map`、`List` 或加 `@Serializable`（需要 `kotlin("plugin.serialization")`） |
| 点按钮报 403 | 动作默认要求 admin。只读成员也能用的动作写 `action(name, minRole = WebRole.USER)` |
| 启用时报「找不到前端入口」 | jar 里没有 `web/xkbot-web.json`：前端没构建，或构建时加了 `-PskipUi` 又没有旧产物。先构建前端再打 jar |
| Tier 2 页面空白，入口 JS 返回 404 | jar 里的文件名与 manifest 不一致，或插件版本号变了但没重载。重新构建并重载插件 |
| 「配置 → 插件配置」里没有这个插件 | 插件没有 `@Config` 字段，或者插件没加载 |
| 配置表单为空，日志「生成表单失败」 | 配置类没有主构造器，或字段类型无法反射。改成普通 data class |
| 保存配置报「密钥无法对应到原值」 | 在列表里新增了项，或改了某项的 `id`，而它的密钥还是 `******`。给这一项填上真实密钥 |
| 编译警告「This annotation is currently applied to the value parameter only」 | Kotlin 2.3 对 `@WebField` 的提示，不影响使用。写成 `@param:WebField(...)` 可以消掉 |
| 编译找不到 `webUi`、`WebField` | 插件编译用的还是旧 API。用 mavenLocal 的重新 `publishToMavenLocal` |
| 解析依赖失败：`com.mojang:brigadier` | 仓库列表缺 `maven("https://libraries.minecraft.net/")` |
| bot 启动报 `NoClassDefFoundError: top/zoyn/xkbot/api/web/...` | `framework/` 缺 `xkbot-web-api-*.jar`，整体替换 `framework/` 目录 |


