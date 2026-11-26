# Tier 1 声明式页面：Schema v2 教程

本文面向 XkBot 插件作者，介绍 Schema v2 的参数化 Dialog / Drawer、URL 筛选、服务端表格、多选批量操作和依赖选项表单。它是 [插件页面开发指南](plugin-web-pages.md) 的 v2 补充；Tier 0、Tier 2、鉴权、角色和完整注册生命周期仍以主指南为准。一个端到端示例见 [`samples/echo-plugin`](../samples/echo-plugin/src/main/kotlin/top/zoyn/xkbot/samples/echo/EchoWebUi.kt)。

## 1. 选择 Tier 1 与安全边界

Tier 1 由插件以 Kotlin DSL 描述页面，宿主控制台渲染。数据通过受鉴权的数据源和 action 传递；不接受任意 JavaScript、HTML 插槽或运行时表达式。插件只提供数据和有限的字符串模板，例如 `{row.id}`、`{param.id}`、`{query.q}`、`{form.region}`。

Schema v2 在现有 Schema 节点上增量增加交互字段；旧 v1 页面仍由新版控制台渲染，原有 v1 节点字段编码不变。只支持 v1 的旧控制台遇到 `schema: 2` 会提示升级，应随框架一同更新控制台。可选的 null、空值和 false 不写入 JSON。

插件依赖继续使用 `compileOnly(project(":api:plugin-api"))`；`plugin-api` 会传递 `web-api`。页面、数据源和 action 在 `onEnable` 的 `webUi {}` 注册，插件禁用时自动注销。API 模块和角色、审计、错误处理等通用约定见[主指南](plugin-web-pages.md)。

## 2. 数据源与查询参数

数据源处理器是 `suspend (WebCall) -> Any?`。可返回 `Map`、`List`、基本类型、`JsonElement` 或 `@Serializable` 对象；普通未标注类不能直接序列化。用扩展方法解析查询参数：

```kotlin
import top.zoyn.xkbot.api.web.WebBadRequestException
import top.zoyn.xkbot.api.web.queryInt
import top.zoyn.xkbot.api.web.queryLong

webUi {
    dataSource("orders") { call ->
        val page = (call.queryInt("page") ?: 1).coerceAtLeast(1)
        val pageSize = (call.queryInt("pageSize") ?: 20).coerceIn(1, 100)
        val orderId = call.queryLong("id")
        val query = OrderQuery(
            text = call.query("q").orEmpty(),
            status = call.query("status").orEmpty(),
            from = call.query("from"),
            to = call.query("to"),
            page = page,
            pageSize = pageSize,
            sort = call.query("sort") ?: "createdAt",
            sortDir = call.query("sortDir") ?: "desc",
        )
        val result = repository.findOrders(query)
        mapOf("items" to result.items, "total" to result.total)
    }

    dataSource("orderDetail") { call ->
        val id = call.queryLong("id") ?: throw WebBadRequestException("订单 id 无效")
        repository.findOrder(id) ?: emptyMap<String, Any?>()
    }
}
```

上例的 `OrderQuery` / `repository` 代表插件自己的存储层，不是 XkBot API。查询参数都来自 URL；必须在服务端校验范围、排序字段和用户是否有权访问对应记录。缺少或格式错误的必填参数可抛 `WebBadRequestException`，宿主会返回 400。

服务端表格数据源约定返回 envelope：`{"items": [...], "total": 123}`。`items` 是当前筛选、排序和分页后的行，`total` 是筛选后的总行数（分页前）。不要把全量数据返回后再让浏览器假装做服务端分页。

## 3. URL 同步筛选与服务端分页 / 排序

用 `filters {}` 描述 URL 筛选项。首批字段为文本搜索、单选、多选和日期范围；日期范围用两个 query key。`source()` 把页面 query 值传给数据源，参数模板只做值替换，不会执行代码：

```kotlin
page("orders", title = "订单") {
    source(
        "orders",
        query = mapOf(
            "q" to "{query.q}",
            "status" to "{query.status}",
            "from" to "{query.from}",
            "to" to "{query.to}",
            "page" to "{query.page}",
            "pageSize" to "{query.pageSize}",
            "sort" to "{query.sort}",
            "sortDir" to "{query.sortDir}",
        ),
    )

    filters(clearLabel = "清除筛选") {
        search("q", "搜索订单", placeholder = "订单号或客户名")
        select("status", "状态", listOf(FieldOption("open"), FieldOption("closed")))
        dateRange("from", endKey = "to", label = "创建日期")
    }

    table(
        bind = "orders.items",
        rowKey = "id",
        empty = "没有符合条件的订单",
        server = ServerTable(
            totalBind = "orders.total",
            pageParam = "page",
            pageSizeParam = "pageSize",
            defaultPageSize = 20,
            pageSizeOptions = listOf(10, 20, 50),
            sortParam = "sort",
            sortDirParam = "sortDir",
        ),
    ) {
        column("id", "订单号")
        column("createdAt", "创建时间", format = ValueFormat.DATETIME)
        column("status", "状态")
    }
}
```

服务端表格将页码、页大小和排序同步到 URL，并把它们与筛选参数一起放入数据源请求；筛选或排序变化会回到第一页。`totalBind` 是 `source.path` 形式。排序字段应在插件后端设白名单，方向只接受 `asc` / `desc`，并使用稳定的次级排序避免跨页重复或漏行。`pageSizeOptions` 和 `defaultPageSize` 应与后端允许范围一致。

## 4. 参数化 Drawer / Dialog

在页面 DSL 中声明带唯一 id 的 `drawer()` 或 `dialog()` 模板；表格行可以通过 `openOverlay()` 打开并传有限参数。Overlay 内的数据源在打开时请求，`{param.id}` 作为普通 query 值传给插件：

```kotlin
page("orders", title = "订单") {
    source("orders", query = mapOf("page" to "{query.page}"))
    table(bind = "orders.items", rowKey = "id") {
        column("id", "订单号")
        column("customer", "客户")
        openOverlay("order-detail", "查看", params = mapOf("id" to "{row.id}"))
    }

    drawer("order-detail", title = "订单详情") {
        source("orderDetail", query = mapOf("id" to "{param.id}"))
        kv {
            item("订单号", "orderDetail.id")
            item("客户", "orderDetail.customer")
            item("状态", "orderDetail.status")
        }
        actions {
            openOverlay("order-edit", "编辑", params = mapOf("id" to "{param.id}"))
        }
    }

    dialog("order-edit", title = "编辑订单") {
        source("orderDetail", query = mapOf("id" to "{param.id}"))
        text(bind = "orderDetail.customer")
        form(
            "saveOrder",
            body = mapOf("id" to "{param.id}"),
            refresh = listOf("orders", "orderDetail"),
            initial = "orderDetail",                                    // 编辑回填
        ) {
            select("status", "状态", listOf(FieldOption("open"), FieldOption("closed")), required = true)
            password("apiToken", "对接令牌", maxLength = 128)           // 敏感字段，永不回填
        }
    }
}
```

Overlay 模板可以声明自己的 `source()`；模板参数进入其请求 query，也可供 action 的 `body` / 文案模板使用。action 成功后用 `refresh` 刷新相关数据源。控制台复用 Dialog / Drawer 组件的键盘关闭、焦点管理和遮罩行为；插件仍须在后端重新验证 id、权限和当前记录状态。不要把 overlay 参数当作可信授权凭据。

**编辑回填（`initial`）**：`initial` 写 overlay 内数据源的 bind 路径（`"orderDetail"`，也可写 `"orderDetail.data"`）。数据到达后，表单按**字段 key 同名**取值覆盖各字段的 `default`，所以详情数据源返回的字段名要和表单 key 对齐；数据未加载完时提交按钮不会执行，避免用默认值覆盖原记录。不需要回填的表单（新增）不要写 `initial`。字段名和语义的完整说明见 [plugin-web-pages.md §3.6](plugin-web-pages.md#36-可编辑列表弹窗编辑回填与密码字段)。

**密码字段（`password`）**：渲染为输入遮挡的密码框，**永不参与 `initial` 回填**，编辑弹窗打开时总是空的。非必填时留空提交 `null`，动作里按「不修改原值」处理。这只是前端行为，不能代替后端脱敏：详情与列表数据源本身就不应返回令牌原文，改用「已配置 / 未配置」之类的状态字段。

## 5. 多选与批量 action

需要选择行时，为表格提供稳定的 `rowKey`，然后设置 `selectable = true`（可选 `selectionKey`）。批量 action 只传选中 key，不会把整行对象当成可信输入：

```kotlin
action("archiveOrders") { call ->
    val body = call.body<Map<String, Any?>>()
    val ids = (body["selection"] as? List<*>)
        .orEmpty()
        .mapNotNull { (it as? Number)?.toLong() ?: it?.toString()?.toLongOrNull() }
        .distinct()
    if (ids.isEmpty()) return@action ActionResult.fail("请先选择订单")
    val archived = repository.archiveAllowed(ids) // 对每个 id 重新授权、校验
    publish("orders-updated")
    ActionResult.ok("已归档 $archived 个订单", refresh = listOf("orders"))
}

page("orders", title = "订单") {
    table(
        bind = "orders.items",
        rowKey = "id",
        server = ServerTable(totalBind = "orders.total"),
        selectable = true,
        selectionKey = "id",
    ) {
        column("id", "订单号")
        bulkAction(
            "archiveOrders", "归档所选", tone = ActionTone.DANGER,
            confirm = "归档选中的订单？", refresh = listOf("orders"),
        )
    }
}
```

批量动作默认走 action 的角色校验和审计；危险操作可用 `confirm` 或 `typeToConfirm`。页面查询条件变化后，宿主会清除失效的选择。后端必须逐条检查 id，不能因为 key 来自表格就信任它。

## 6. 表单校验与依赖选项

`text()` / `textarea()` 可声明 `minLength` / `maxLength`，`number()` 可声明 `min` / `max`。前端会在提交前显示字段错误，但 action 仍要实施权威校验。select 选项既可静态声明，也可用 `selectFrom()` 从插件数据源加载；query 模板中的 `{form.region}` 建立依赖，父字段变化时重新请求选项并清除过期值：

```kotlin
dataSource("cities") { call ->
    when (call.query("region")) {
        "north" -> listOf(mapOf("value" to "harbin", "label" to "哈尔滨"))
        "south" -> listOf(mapOf("value" to "shenzhen", "label" to "深圳"))
        else -> emptyList()
    }
}

action("saveDestination") { call ->
    val body = call.body<Map<String, Any?>>()
    val region = body["region"] as? String
    val city = body["city"] as? String
    require(region in setOf("north", "south"))
    require(city in allowedCities(region)) // 服务器端再次校验依赖关系
    val note = (body["note"] as? String).orEmpty()
    require(note.length in 3..120)
    repository.saveDestination(region!!, city!!, note)
    ActionResult.ok("目的地已保存")
}

form("saveDestination") {
    select("region", "区域", listOf(FieldOption("north", "北方"), FieldOption("south", "南方")), required = true)
    selectFrom(
        "city", "城市", source = "cities",
        query = mapOf("region" to "{form.region}"), required = true,
    )
    textarea("note", "备注", required = true, minLength = 3, maxLength = 120)
}
```

示例里的 `allowedCities` / `repository` 是插件自己的业务实现。后端必须校验来源与目标的组合；不能依赖前端下拉选项限制请求。

## 7. Schema v2 JSON 轮廓

控制台接收的页面外层仍包含 `schema`、`title`、`sources` 和 `layout`。v2 增加的主要结构如下（省略了空值和默认 false）：

```json
{
  "schema": 2,
  "layout": {
    "type": "stack",
    "children": [
      { "type": "filters", "fields": [{ "key": "q", "label": "搜索", "kind": "search" }] },
      {
        "type": "table", "bind": "orders.items", "rowKey": "id", "selectable": true,
        "selectionKey": "id", "server": {
          "totalBind": "orders.total", "pageParam": "page", "pageSizeParam": "pageSize",
          "defaultPageSize": 20, "pageSizeOptions": [10, 20, 50], "sortParam": "sort", "sortDirParam": "sortDir"
        },
        "bulkActions": [{ "action": "archiveOrders", "label": "归档所选" }]
      },
      {
        "type": "drawer", "id": "order-detail", "title": "订单详情",
        "sources": [{ "name": "orderDetail", "query": { "id": "{param.id}" } }],
        "children": []
      }
    ]
  }
}
```

表格里的 UI overlay 操作编码为 `kind: "openOverlay"`，带 `target`、`label` 和可选 `params`；普通后端动作仍用既有 `ActionRef`。表单动态选项编码在字段的 `optionsSource` 中，字段约束使用 `min` / `max` / `minLength` / `maxLength`。具体字段名及版本以 [API 契约 §7](web-ui-v2/API-CONTRACT.md#7-插件页面-p4--p5) 和当前 Kotlin API 模型为准。

## 8. 从 v1 迁移与回归

- 不需要为了使用 v2 交互重写旧页面。原有布局、图表、普通表格、表单、动作和绑定继续由新版控制台渲染。
- 只在需要 URL 筛选、服务端分页、选择/批量操作、overlay 或依赖选项时逐步采用新增 DSL 字段；普通表格仍可保留客户端搜索与分页。
- 保持数据源名称、action 请求体、角色要求和审计语义稳定；批量 action 是新增入口，必须显式检查 `selection` 中每个 id。
- 发布含 v2 Schema 的框架时同时发布新版控制台。Schema v2 是新前端能力，旧控制台提示升级不是插件 action 或数据源错误。
- 推荐直接阅读 [Echo 示例实现](../samples/echo-plugin/src/main/kotlin/top/zoyn/xkbot/samples/echo/EchoWebUi.kt)：它覆盖服务端 envelope、筛选与 query 参数、Drawer 详情、Dialog 编辑、批量删除和级联标签选项。
