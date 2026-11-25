---
name: xkbot-plugin-development
description: XkBot 插件开发技能。用于创建、修改、排查 XkBot 插件，包括 Gradle 依赖、xkbot-plugin.json、XkBotPlugin 生命周期、命令 DSL、事件监听、权限、冷却、配置、KV 存储、图片渲染、Web 控制台插件页面（webUi / @WebField / Tier 2 前端）、旧插件升级与部署。
---

# XkBot 插件开发技能

## 何时使用

当用户要开发或排查 XkBot 插件时使用本技能，例如：

- 创建一个新的 XkBot 插件
- 修改插件命令、事件监听、权限节点、冷却规则
- 处理群聊 / 私聊消息
- 给插件加配置文件、KV 存储、定时任务
- 在插件中使用 `image-render` 生成图片消息
- 生成或修复 `xkbot-plugin.json`
- 给插件加 Web 控制台页面、总览小组件、配置表单说明，或写插件自带的前端页面
- 把旧插件升级到新框架、判断旧插件要不要改
- 排查插件加载失败、依赖冲突、命令不生效、图片发不出、插件页面不显示等问题

优先参考本机 XkBot 主仓库（绝对路径，便于在其它插件项目中使用全局技能时仍能读取最新文档）：

- `D:/1NF/XkBot/docs/plugin-development-guide.md`
- `D:/1NF/XkBot/docs/command-system.md`
- `D:/1NF/XkBot/docs/event-system.md`
- `D:/1NF/XkBot/docs/permission-system.md`
- `D:/1NF/XkBot/docs/image-rendering.md`
- `D:/1NF/XkBot/docs/plugin-web-pages.md`（Web 控制台插件页面；§8 给现有插件加页面、§9 旧插件升级、§10 常见问题）
- `D:/1NF/XkBot/samples/echo-plugin/`（含 Tier 1 页面 `EchoWebUi.kt`）
- `D:/1NF/XkBot/samples/custom-page-plugin/`（Tier 2 自定义前端页面）

如果以上路径不存在（例如换机器或主仓库移动了），再使用本技能文件内置说明，并优先询问用户当前 XkBot 主仓库路径。

## 核心原则

1. 插件只依赖 API，不依赖框架实现模块。
   - 推荐：`compileOnly(project(":api:plugin-api"))`
   - 独立插件项目：`compileOnly("top.zoyn.xkbot:plugin-api:<version>")`
   - 图片渲染另加：`compileOnly("top.zoyn.xkbot:image-render:<version>")`
2. 不要把框架 API / image-render 打进插件 jar。
   - 使用 `compileOnly`，不要用 `implementation`。
   - 运行时由 XkBot 的 `framework/` 目录提供这些 jar。
3. 插件主类继承 `XkBotPlugin`。
4. 优先用 `XkBotPlugin` 基类 helper：`commands {}`、`on<E> {}`、`registerService<T>()`、`webUi {}`。
   - 这些 helper 注册的资源会在插件 disable 时自动注销。
5. 命令优先走命令 DSL，非命令场景再用事件监听。
6. 群聊 / 私聊都要处理时，监听父类型 `MessageEvent`，需要区分来源时再 `when` 分支。
7. 权限节点统一用插件 id 作为前缀，例如 `myplugin.admin`、`myplugin.use`。
8. 配置和数据尽量放在插件自己的 dataDir / config 中，不要写框架全局文件。
9. 不要假设只有 OneBot：同一个框架可能同时接入 OneBot 与 QQ 官方 Bot。
   - 需要区分协议时读 `event.bot.platform`（`onebot11` / `qq-official`），**不要**用 `event.bot.id` 的位数或大小去猜。
   - 与协议无关的逻辑尽量只依赖 `MessageEvent` / `BotClient` 的公共能力，细节见「多协议差异」一节。

## 新建插件结构

仓库内置插件示例结构：

```text
my-plugin/
├── build.gradle.kts
└── src/main/
    ├── kotlin/<package>/MyPlugin.kt
    └── resources/xkbot-plugin.json
```

### build.gradle.kts

仓库内置插件：

```kotlin
plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    compileOnly(project(":api:plugin-api"))
}
tasks.jar {
    archiveBaseName.set("my-plugin")
}
```

`plugin-api` 已经透传全部公共 API（`core-api`、`command-api`、`permission-api`、`config-api`、
`storage-api`、`web-api`、`qqbot-api`），**不用逐个加坐标**。其中 `qqbot-api` 提供 QQ 官方 Bot 的
专有能力（`QqOfficialIds`、`QqSegments`、`QqGroupAdmin`、`QqInteractionEvent`），见「多协议差异」一节。

需要图片渲染时：

```kotlin
dependencies {
    compileOnly(project(":api:plugin-api"))
    compileOnly(project(":core:image-render"))
}
```

独立 Gradle 插件项目：

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
    // command-api 依赖的 brigadier 只发布在 Mojang 仓库
    maven("https://libraries.minecraft.net/")
}

dependencies {
    compileOnly("top.zoyn.xkbot:plugin-api:1.3.1")
    // 可选：图片渲染
    compileOnly("top.zoyn.xkbot:image-render:1.3.1")
}
```

使用 mavenLocal 时，先在 XkBot 主项目发布全部 API 模块（含 `web-api`、`image-render`）：

```bash
./gradlew publishToMavenLocal -PskipUi=true
```

框架 API 每次变化都要重新发布，否则插件编译时看到的是旧 API（找不到 `webUi`、`WebField`）。也可以在插件的 `settings.gradle.kts` 里写 `includeBuild("D:/1NF/XkBot")`（composite build），直接用主仓库源码，不用发布。
### xkbot-plugin.json

```json
{
  "id": "myplugin",
  "name": "My Plugin",
  "version": "1.0.0",
  "description": "插件描述",
  "main": "top.example.myplugin.MyPlugin",
  "authors": ["your-name"],
  "depends": [],
  "softDepends": [],
  "loadOrder": 0,
  "permissions": [
    {
      "node": "myplugin.use",
      "description": "允许使用插件基础功能",
      "default": true
    },
    {
      "node": "myplugin.admin",
      "description": "允许使用插件管理功能",
      "default": false
    }
  ]
}
```

注意：

- `id` 应短小、全小写、无空格。
- `main` 必须指向继承 `XkBotPlugin` 的类。
- 权限节点建议全部以 `id.` 开头。

## 插件主类模板

```kotlin
package top.example.myplugin

import top.zoyn.xkbot.api.plugin.XkBotPlugin

public class MyPlugin : XkBotPlugin() {

    override suspend fun onEnable() {
        logger.info("{} enabled, dataDir={}", description.id, dataDir)

        commands("my") {
            description("我的插件命令")
            requires { hasPermission("myplugin.use") }
            executes { source ->
                source.reply("插件已加载")
                top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
            }
        }
    }
}
```

## 命令 DSL

常用写法：

```kotlin
commands("echo", aliases = listOf("e")) {
    description("回显命令")

    executes { source ->
        source.reply("用法：/echo say <消息>")
        SINGLE_SUCCESS
    }

    literal("say") {
        requires { hasPermission("myplugin.say") }
        argument("message", com.mojang.brigadier.arguments.StringArgumentType.greedyString()) {
            executes { ctx ->
                val msg = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "message")
                ctx.source.reply(msg)
                SINGLE_SUCCESS
            }
        }
    }
}
```

冷却：

```kotlin
commands("ping") {
    cooldown {
        user(kotlin.time.Duration.Companion.seconds(1))
        onCooling { source, _, remain ->
            source.reply("再等 ${remain}ms")
        }
    }
    executes { source ->
        source.reply("pong")
        SINGLE_SUCCESS
    }
}
```

Flag：

```kotlin
commands("query") {
    flag("g", valueLabel = "<群号>", description = "指定群")
    booleanFlag("force", description = "强制执行")

    executes { source ->
        val group = source.flags["g"]
        val force = source.flags["force"] == "true"
        source.reply("group=$group force=$force")
        SINGLE_SUCCESS
    }
}
```

## 同时监听群聊和私聊

优先监听父类型 `MessageEvent`：

```kotlin
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent

on<MessageEvent> { event ->
    val text = event.message.contentToString()

    when (event) {
        is GroupMessageEvent -> {
            logger.info("群 {} 用户 {}: {}", event.groupId, event.senderId, text)
            event.reply("群聊收到")
        }
        is PrivateMessageEvent -> {
            logger.info("私聊 用户 {}: {}", event.senderId, text)
            event.reply("私聊收到")
        }
    }
}
```

如果逻辑完全不同，也可以分开监听：

```kotlin
on<GroupMessageEvent> { event ->
    event.reply("群聊")
}

on<PrivateMessageEvent> { event ->
    event.reply("私聊")
}
```

过滤示例：

```kotlin
on<MessageEvent>(filter = { event ->
    event.senderId != event.bot.id && event.message.contentToString().contains("关键词")
}) { event ->
    event.reply("命中关键词")
}
```

## 多协议差异（OneBot / QQ 官方 Bot）

框架可以同时接入 OneBot v11 和 QQ 官方 Bot。事件类型与 `BotClient` 接口完全一致，
但底层能力与 ID 语义有差异，写通用插件时要注意以下几点。

### 怎么判断当前是哪个协议

```kotlin
on<MessageEvent> { event ->
    when (event.bot.platform) {
        "qq-official" -> logger.info("来自官方 Bot")
        else -> logger.info("来自 OneBot")
    }
}
```

### 数字 ID 的含义不同（最容易踩）

| | OneBot | QQ 官方 Bot |
|---|---|---|
| `senderId` / `groupId` | 真实 QQ 号 / 群号 | **openid 映射出的数字 ID**，不是真实号码 |
| 区间 | 真实号码 | 用户 ≥ `1e12`、群 ≥ `2e12` |
| 稳定性 | — | 同一 openid 在同一个机器人下恒定；**换一个机器人就是另一个 ID** |

因此**不要**用 `senderId` 拼头像 URL（`qlogo` 之类），官方 Bot 下会得到错误结果。
需要真实身份时用官方提供的查询服务：

```kotlin
import top.zoyn.xkbot.api.qqbot.QqOfficialIds

val ids = context.services.getService<QqOfficialIds>()
val openId = ids?.openIdOf(event.bot.id, event.senderId)   // 数字 ID → openid
val nick = ids?.nicknameOf(event.bot.id, event.senderId)
```

### 事件语义差异

| 场景 | OneBot | QQ 官方 Bot |
|---|---|---|
| 群消息范围 | 全部消息 | 默认**只推 @机器人 的消息**；群主授权「接收全量消息」后才推全部 |
| 非 @ 消息标记 | 不适用 | `GroupMessageEvent.subType == "all_message"`，@ 消息为 `"normal"` |
| 判断"是否被 @" | 消息里带 `At` 段 | **不能用 `At` 段**：官方推送已去掉 @机器人 片段，改用 `subType` |
| 加好友申请 | `FriendRequestEvent` 可 accept/reject | 官方只有"已添加"通知（`FriendAddEvent`），没有待处理申请 |
| 入群申请 | `GroupRequestEvent` | 同样发布 `GroupRequestEvent`，`accept()` / `reject()` 可用 |
| 成员进退群 | 区分主动退群与被踢 | 不区分，`subType` 为 `UNKNOWN`，也没有操作人 |

### 管理类能力差异

| 能力 | 官方 Bot |
|---|---|
| 禁言 / 解禁、撤回、入群审批 | ✅ 可用，要求机器人在群内是**管理员** |
| 群成员列表、踢人、黑名单 | 🔒 需要平台白名单，否则抛 `BotActionException`（`retcode = 11253`） |
| 设管理员、改群名片、改群名、退群 | ❌ 官方无接口，抛 `UnsupportedOperationException` |
| 全员禁言 | ❌ 只支持按成员禁言，`setGroupWholeBan` 会抛带指引的 `BotActionException` |

失败统一抛 `BotActionException`，`wording` 字段带中文原因，可以直接展示给用户。

### 发送限制

官方 Bot 要求"被动回复"：必须带上触发消息的 `msg_id`，且有窗口与次数限制
（群 5 分钟 5 次、单聊 60 分钟 4 次）。框架已替插件自动处理，但要知道：

- 窗口用尽会抛 `BotActionException`（`status = reply_window_expired`），除非连接配置开启「允许主动消息」
- 单条消息只能带一个媒体，多张图会被框架自动拆成多条发送
- 本地文件走内联上传，**单文件上限 5MB**，超过会抛异常

### 官方 Bot 专有能力（`api:qqbot-api`）

`plugin-api` 已透传这些类型，无需额外声明坐标：

```kotlin
import top.zoyn.xkbot.api.qqbot.QqSegments          // 原生 Markdown / 按钮 / 群文件段
import top.zoyn.xkbot.api.qqbot.QqGroupAdmin        // 禁言状态、批量禁言、入群申请列表、黑名单
import top.zoyn.xkbot.api.qqbot.QqOfficialIds       // ID ↔ openid 查询
import top.zoyn.xkbot.api.qqbot.QqInteractionEvent  // 按钮点击事件

event.reply(message {
    segment(QqSegments.markdown("## 标题\n今日签到成功"))
})
```

这些能力只在官方 Bot 下生效；发到 OneBot 时按 `Custom` 段的默认行为处理（通常被丢弃或降级）。

## 配置

配置 data class：

```kotlin
import kotlinx.serialization.Serializable

@Serializable
public data class MyConfig(
    val enabled: Boolean = true,
    val prefix: String = "hello",
)
```

插件中注入：

```kotlin
import top.zoyn.xkbot.api.config.Config

public class MyPlugin : XkBotPlugin() {
    @Config
    public lateinit var config: MyConfig

    override suspend fun onEnable() {
        logger.info("enabled={}, prefix={}", config.enabled, config.prefix)
    }
}
```

框架会在插件目录下生成配置文件并支持热重载。不要手动读写框架根目录的 `config.conf`。

## KV 存储

```kotlin
private val key = "myplugin:count"

private suspend fun readCount(): Long {
    val bytes = context.storage.kv().get(key) ?: return 0L
    return bytes.decodeToString().toLongOrNull() ?: 0L
}

private suspend fun increment() {
    val next = readCount() + 1
    context.storage.kv().put(key, next.toString().encodeToByteArray())
}
```

建议 key 带插件名前缀，避免与其它插件冲突。

## 聊天历史（`context.history`）

框架自己采集、持久化、清理群聊记录；插件**只读查询**，不用自己存消息，插件重载也不丢数据。
完整合同（异常族、快照/游标、覆盖范围、限制）见 `docs/chat-history.md`。

```kotlin
val scope = ConversationKey(
    platform = "onebot11",        // 与 context.bot 所属 Bot 的 platform 一致
    botId = 10001L,               // OneBot 为 QQ 号，官方 Bot 为 AppID
    type = ConversationType.GROUP,
    conversationId = "914085636",  // 群号 / 官方 Bot 的映射群 ID
)

val status = context.history.status(scope)
if (!status.readable) return                      // 功能关闭或不可读

val page = context.history.query(
    HistoryQuery(scope = scope, order = HistoryOrder.DESC, limit = 100),
)
// 翻页必须复用同一个快照，否则期间新消息会造成重复或遗漏
var cursor = page.nextCursor
val snapshot = page.snapshot
while (cursor != null) {
    val next = context.history.query(
        HistoryQuery(scope = scope, snapshot = snapshot, order = HistoryOrder.DESC, cursor = cursor),
    )
    cursor = next.nextCursor
}

val stats = context.history.statistics(HistoryQuery(scope))          // 忽略分页，拒绝 cursor
val one = context.history.get(MessageKey(scope, "1234567890"))        // 没有/已撤回/已清理 -> null
val ctx = context.history.context(MessageKey(scope, "1234567890"), before = 20, after = 20)
```

要点：

- **默认不采集任何会话**：管理员用 `/history enable`（当前会话）或 `/history enable all`（已知会话）开启。
  判断"有没有历史"先看 `status().collecting` / `status().readable`，不要假设有数据。
- **`scope` 必填**，服务端不接受"省略作用域即全库查询"；首版只有群聊（`ConversationType` 只有 `GROUP`）。
- 出错抛 `HistoryException` 子类：`Disabled` / `Unavailable` / `InvalidQuery` / `SnapshotExpired` / `AccessDenied`。
  **`Unavailable` 不等于"没有数据"**，别用空列表兜底掩盖故障。
- `coverage.kind`：OneBot 是 `FULL`；官方 Bot 按平台的群接收设置判定（全量群消息才是 `FULL`，
  否则 `MENTION_ONLY` / `OBSERVED_ONLY`，接口查不到时是 `UNKNOWN`）。**`UNKNOWN` 不要当完整群历史。**
- 媒体不下载，附件地址可能失效；框架清理/撤回后，插件自己复制的数据要自行同步。
- 更完整的用法（翻页复用快照、增量同步位点、时间窗、关键词性能、异常处理、完整示例）见
  `docs/chat-history-tutorial.md`。

## 定时任务

```kotlin
context.scheduler.repeat(
    initialDelay = kotlin.time.Duration.Companion.seconds(10),
    period = kotlin.time.Duration.Companion.seconds(60),
) {
    logger.info("heartbeat")
}
```

`context.scheduler.repeat` 创建的周期任务会登记到插件资源作用域，卸载 / 重载时自动取消（在 `onDisable` 里再取消一次也无害）。一次性任务（`schedule` / `run`）不会自动取消；手动创建的线程、协程、渲染器必须在 `onDisable` 中释放。

## 图片渲染

依赖：

```kotlin
dependencies {
    compileOnly(project(":api:plugin-api"))
    compileOnly(project(":core:image-render"))
}
```

使用：

```kotlin
import top.zoyn.xkbot.image.ImageRenderer
import top.zoyn.xkbot.image.MenuCard

public class MyPlugin : XkBotPlugin() {
    private lateinit var renderer: ImageRenderer

    override suspend fun onEnable() {
        renderer = ImageRenderer(dataDir.resolve("rendered"))

        commands("card") {
            executes { source ->
                val seg = renderer.renderToImageSegmentCached(
                    namePrefix = "status",
                    cacheKey = "status-v1",
                    keepOnlyLatest = true,
                    content = MenuCard.keyValue(
                        title = "状态卡片",
                        rows = listOf("插件" to description.name, "版本" to description.version),
                    ),
                )
                source.reply(top.zoyn.xkbot.api.message.Message(listOf(seg)))
                SINGLE_SUCCESS
            }
        }
    }

    override suspend fun onDisable() {
        if (::renderer.isInitialized) renderer.close()
    }
}
```

字体：

- 推荐把 `LXGWWenKai-Regular.ttf` 放到 bot 工作目录 `data/font/`。
- 多字体可以放多个，按文件名字典序第一个作为默认 family。
- Linux 服务器通常需要 `fontconfig` + `libfreetype6`。

## Web 控制台页面

插件可以在 Web 控制台拥有自己的页面、总览小组件、数据源和动作，生命周期跟随插件。完整说明见 `D:/1NF/XkBot/docs/plugin-web-pages.md`，写页面前先读它。依赖不用改：`plugin-api` 已传递 `web-api`。

三层能力，按顺序选：

| | 插件要写什么 | 适合 |
|---|---|---|
| Tier 0 自动页 | 不写代码；有 `@Config` 就自动有配置表单，可选 `@WebField` | 关于 / 配置 / 日志 |
| Tier 1 声明式 | `webUi { dataSource; action; page { … } }`，宿主渲染 | 看板、排行、表单、批量操作（绝大多数场景） |
| Tier 2 自定义 | `customPage { entryAsset(...) }` + 插件自带 ESM 前端（`@xkbot/plugin-sdk`） | 编辑器、可视化、拖拽 |

### 配置表单（Tier 0）

```kotlin
import top.zoyn.xkbot.api.config.WebField

data class MyConfig(
    @param:WebField(label = "每日奖励", help = "单位：积分", order = 1)
    val reward: Int = 5,
    @param:WebField(label = "API 密钥", secret = true)
    val apiKey: String = "",
    @param:WebField(label = "轮询间隔（分钟）", help = "改后需重载插件")
    val pollMinutes: Int = 10,
)
```

- 写 `@param:WebField`，避免 Kotlin 2.3 的注解目标警告。
- 密钥字段一定写 `secret = true`。任意已登录账号（含只读成员）都能看配置表单；框架会按名称自动给 `apiKey`、`token`、`password` 等打码，但只是兜底。
- 网页保存后 `@Config` 字段立刻换成新对象：用到时读 `config.xxx`，不要在 `onEnable` 里复制出来。只在启动时用的值（定时任务间隔）在 `help` 里写「改后需重载插件」。

### Tier 1 页面模板

```kotlin
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.ValueFormat
import top.zoyn.xkbot.api.web.WidgetSize
import top.zoyn.xkbot.api.web.body       // call.body<T>()
import top.zoyn.xkbot.api.web.queryInt   // call.queryInt("k")

override suspend fun onEnable() {
    webUi {
        dataSource("summary") { mapOf("today" to repo.countToday(), "total" to repo.total()) }
        dataSource("ranking") { call -> mapOf("items" to repo.ranking(call.queryInt("limit") ?: 50)) }

        action("resetUser") { call ->                       // 默认 minRole = ADMIN，自动审计
            val qq = call.body<Map<String, Any?>>()["qq"].toString().toLong()
            repo.reset(qq)
            publish("updated")                              // → plugin.<id>.updated
            ActionResult.ok("已清零 $qq", refresh = listOf("ranking"))
        }

        page("dashboard", title = "签到看板", icon = "chart") {
            source("summary", topics = listOf("updated"))
            grid(columns = 2) {
                stat("今日签到", bind = "summary.today", unit = "人")
                stat("累计", bind = "summary.total", format = ValueFormat.NUMBER)
            }
            card("排行") {
                table(bind = "ranking.items", rowKey = "qq") {
                    column("qq", "QQ", format = ValueFormat.QQ)
                    column("points", "积分")
                    rowAction("resetUser", "清零", body = mapOf("qq" to "{row.qq}"), typeToConfirm = "{row.qq}")
                }
            }
            configForm()
            logView()
        }
        widget("today", title = "今日签到", size = WidgetSize.SM) { stat("今日", bind = "summary.today") }
    }
}
```

规则：

- 在 `onEnable` 里注册，禁用时自动注销，不要在 `onDisable` 里手动处理。控制台未启用时 `webUi` 是 no-op，不用判断。
- 数据源 / 动作的返回值只能是 `Map`、`List`、基本类型、枚举、`JsonElement` 或 `@Serializable` 类；普通类返回 500。
- 处理器是 `suspend (WebCall) -> …`；`call.query("k")` / `queryInt` / `body<T>()`；抛 `WebBadRequestException` 返回 400。
- `bind = "源名.路径"`，只取值不计算，要算的在数据源里算好。
- 页面 / 小组件 id 用 `[a-z0-9-]{1,32}`，不能以 `_` 开头；数据源 / 动作名 `[A-Za-z0-9_.-]{1,64}`。不合法时启用插件直接抛 `IllegalArgumentException`。
- `minRole` 是 Web 账号角色（`WebRole.USER` / `ADMIN` / `SUPERADMIN`），与 LuckPerms 无关。默认页面和数据源 USER、动作 ADMIN。
- 写节点前查 `plugin-web-pages.md` §3.4 的 Schema 节点表；图标用文档列出的名称。

### Tier 2 自定义页面

- Kotlin：`customPage("editor", title = "编辑器") { entryAsset("editor") }`。前端没构建时 `entryAsset` 抛异常，可以先用 `asset("editor") == null` 判断后跳过注册。
- 前端放在 `web-src/`，用 SDK 的 Vite 预设 `xkbotPluginPage({ root, entry: { editor: "src/editor.ts" } })`，产物输出到 `src/main/resources/web/`，Gradle 的 `processResources` 依赖前端构建任务。
- 入口：`export default definePage({ async mount(root, ctx) { …; return () => cleanup() } })`。数据走 `ctx.api.data` / `ctx.api.action`，订阅用 `ctx.api.subscribe("updated", fn)`。
- 仓库内插件：加入 `core/web-console/ui/pnpm-workspace.yaml`，用 `workspace:*`，Gradle 参照 `samples/custom-page-plugin/build.gradle.kts`。
- 仓库外插件：`"@xkbot/plugin-sdk": "file:<相对路径>/XkBot/core/web-console/ui/packages/plugin-sdk"`（不要用 `link:`，会出现两份 vite 类型），自己声明 vite / typescript；`pnpm install --ignore-workspace`；tsconfig 要 `"moduleResolution": "bundler"`，并自己声明 `declare module "*.css?inline"`。完整配置见文档 §8.4。
- 打包后用 `jar tf` 确认有 `web/xkbot-web.json` 和 `web/<入口>-<hash>.js`。

### 页面不显示时

1. `GET /api/ui/manifest` 里有没有这个插件。
2. `Plugin.<id>` 日志里有没有注册异常（id 不合法、找不到前端入口）。
3. 当前 Web 账号的角色是否满足 `minRole`。
4. Web 控制台是否开启（`xkbot.web-console.enabled = true`）。

## 跨插件服务（插件互相调用）

框架没有"取到另一个插件的实例直接调方法"的通道，插件之间的调用统一走 `ServiceRegistry`：
提供方按接口注册实现，消费方按同一接口取用。

### 提供方

```kotlin
public interface EconomyService {          // 接口要放在共享 API 里，见下方"最大的坑"
    public suspend fun getBalance(userId: Long): Long
}

class EconomyPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        registerService<EconomyService>(EconomyServiceImpl())
    }
}
```

注册句柄会自动登记到插件资源作用域，**disable / reload 时自动注销**，不用手动清。

### 消费方

```kotlin
class ShopPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        val economy = context.services.getService<EconomyService>()
            ?: run {
                logger.warn("Economy 服务不可用，商城功能已禁用")
                return
            }
        commands("buy") {
            executes { src ->
                src.reply("余额：${economy.getBalance(src.subject.userId)}")
                SINGLE_SUCCESS
            }
        }
    }
}
```

### 最大的坑：接口必须是同一个 Class

服务以 `KClass` 为键。插件各自是 parent-last 独立类加载器，如果两个插件**各自把自己那份
`EconomyService` 接口打进 jar**，它们是不同的 `Class`，`getService` 会**静默返回 null**（不报错）。

正确做法是把接口放进共享 API jar：

- 仓库内置插件：新建 `api:xxx-api` 模块，双方 `compileOnly(project(":api:xxx-api"))`
- 外部插件：把接口单独发一个 jar，双方 `compileOnly("你的坐标:xxx-api:版本")`
- 最小场景：接口放进框架已有的某个 `api:` 模块，随 `plugin-api` 一起透传

### 依赖声明：`depends` 还是 `softDepends`

| | `depends`（硬依赖） | `softDepends`（软依赖） |
|---|---|---|
| 被依赖方未加载 | 拒绝加载，报 `MissingDependency` | 照常加载，只打 warn |
| 加载顺序 | 框架保证被依赖方先加载 | 不保证 |
| 卸载被依赖方 | 拒绝（`DependedBy`） | 允许，只 warn |
| 适用场景 | 消费方在 `onEnable` 就取服务、缺了就没法工作 | 可选增强，缺了就降级 |

```json
{ "id": "shop", "depends": ["economy"], "softDepends": ["wordbank"] }
```

用 `softDepends` 时**必须容忍 `getService` 返回 null**，不要直接 `!!`。

### 热重载注意

- **不要缓存其他插件的服务实例**到字段里长期持有。对方 `/plugin reload` 后，你手里的对象来自旧
  ClassLoader，继续调用可能抛 `ClassCastException`。
- 正确做法：每次用时从 `context.services.getService<T>()` 现取；或监听对方的生命周期事件后重新取。
- 注册句柄只在本人 disable 时生效，不要替别的插件注销。

### 本地怎么验证

1. 两个插件都依赖同一个 `api:xxx-api` 模块
2. 把该 api 模块 `./gradlew :api:xxx-api:publishToMavenLocal`
3. 两个插件分别构建，丢进 `plugins/`
4. 启动后看日志：先出现提供方 `onEnable`，再出现消费方；`/plugin list` 确认都加载
5. 卸载提供方验证保护：硬依赖应被拒绝，软依赖应只 warn

## 旧插件升级

- 已编译的旧插件 jar 不用重新编译，新 API 只增不减；用新 API 重新编译，源码也不用改。
- 部署时**整体替换** bot 的 `framework/` 目录（1.3.1 新增了 `xkbot-history-api`、`xkbot-history-impl`，
  且 `plugin-api` / `core-api` / `config-impl` / `app` / 两个协议模块都有改动）。
  只覆盖部分 jar 会报 `NoSuchMethodError`（如 `XkBotConfig.getHistory()`）或 `NoClassDefFoundError`。
  详细步骤见 `docs/deployment-upgrade.md`。
- 要检查的地方：
  - `@Config` 里的密钥字段补 `@WebField(secret = true)`。
  - 在 `onEnable` 里缓存的配置值：网页改配置后不会生效，要重载或改成每次读 `config.xxx`。
  - 调用 `handleFriendRequest` / `handleGroupRequest` 的地方：失败时会抛 `BotActionException`，要 `try/catch`。
  - 按 `PluginErrorEvent.pluginId` 过滤的监听器：现在是真实插件 id，不再是 `<listener>` / `<runtime>`。
  - 把 `event.senderId` 当 QQ 号用的地方（拼头像、按号段判断、直接展示）：官方 Bot 下是映射 ID，
    见「多协议差异」一节。

## 回复消息

纯文字：

```kotlin
event.reply("文本")
source.reply("文本")
```

图片或图文混排：

```kotlin
source.reply(Message(listOf(imageSegment)))
```

如果要图文混排，使用 message builder（以实际 API 为准）：

```kotlin
source.reply(message {
    text("这是图片：\n")
    segment(imageSegment)
})
```

## 排查清单

### 插件加载失败

- 检查 `xkbot-plugin.json` 是否在 `src/main/resources/`。
- 检查 `main` 类路径是否正确。
- 检查插件 jar 是否把框架 API 打进去了；框架 API 应为 `compileOnly`。
- 检查 Java/Kotlin 版本是否与框架一致（JDK 21）。
- 启动报 `NoClassDefFoundError: top/zoyn/xkbot/api/web/...`：bot 的 `framework/` 缺 `xkbot-web-api-*.jar`，整体替换 `framework/`。
- 启用时报 `IllegalArgumentException`（带插件 id）：页面 / 小组件 id 不合法或重复。
- 启用时报「找不到前端入口」：Tier 2 前端没构建，jar 里缺 `web/xkbot-web.json`。

### 插件页面 / 配置表单问题

- 页面不显示：见上文「页面不显示时」。
- 数据源 500「返回值无法序列化」：返回了普通类，改成 `Map` / `List` 或加 `@Serializable`。
- 按钮 403：动作默认要求 admin，需要时写 `action(name, minRole = WebRole.USER)`。
- 配置页没有该插件：插件没有 `@Config` 字段。
- 保存配置报「密钥无法对应到原值」：列表里新增或改了 id 的项，密钥还是 `******`，要填真实值。
- 编译找不到 `webUi` / `WebField`：插件用的是旧 API，重新 `publishToMavenLocal` 或改用 `includeBuild`。
- 解析不到 `com.mojang:brigadier`：仓库列表缺 `maven("https://libraries.minecraft.net/")`。

### 命令不显示 / 不执行

- 检查是否在 `onEnable` 中注册命令。
- 检查权限节点默认值，`default=false` 时普通用户没有权限。
- 检查命令是否被其它插件注册冲突。
- 直接发 `/<命令名>` 可显示子命令菜单；`/help` 看总览。

### 事件监听不触发

- 群聊用 `GroupMessageEvent`，私聊用 `PrivateMessageEvent`，二者都要用 `MessageEvent`。
- 检查 filter 是否过严。
- OneBot：检查协议端是否真的上报对应消息事件。
- QQ 官方 Bot：
  - 默认**只推 @机器人 的群消息**；要收全部消息需要群主在手机 QQ 授权「接收全量消息」，并在连接配置里开启全量模式。
  - 看启动日志有没有 `QQ 官方 Bot 就绪：…（selfOpenId=…）`；没有就是没连上。
  - 订阅了没有权限的 intents 会被服务端直接断开，日志会打「网关连接异常」。
  - 入群申请、成员进退群需要额外开启「接收群成员事件」，且机器人必须是群管理员。

### 图片发不出

- 插件依赖用 `compileOnly("top.zoyn.xkbot:image-render:<version>")` 或 `compileOnly(project(":core:image-render"))`。
- 确认运行时 `framework/` 有 `xkbot-image-render-*.jar`。
- OneBot：确认 bot 与协议端同机，协议端能读取图片的本地绝对路径。
- QQ 官方 Bot：本地文件走内联上传，**单文件上限 5MB**，超过会抛 `BotActionException`；多张图会被拆成多条消息发送。
- 检查 `data/font/` 是否有中文字体。

## 常用构建命令

```bash
# 构建插件模块
./gradlew :samples:echo-plugin:build

# 构建整个框架
./gradlew build

# 归集运行时
./gradlew assembleRuntime

# 发布全部 API 模块到本地 maven（独立插件项目用）
./gradlew publishToMavenLocal -PskipUi=true

# 跳过 Web 控制台前端构建（只改 Kotlin 时更快）
./gradlew build -PskipUi=true
```

## 修改代码时的偏好

- 优先小范围修改插件模块，不改框架核心，除非用户明确要求。
- 新增插件示例时参考 `samples/echo-plugin`。
- 写命令时补 `description(...)`，方便 `/help` 菜单展示。
- 新增权限时同步写入 `xkbot-plugin.json` 的 `permissions`。
- 有图片渲染时优先用 `renderToImageSegmentCached`，并设计稳定 `cacheKey`。
- 对长期持有资源（线程、HttpClient、ImageRenderer）在 `onDisable` 释放。
- 需要看板 / 管理操作时优先 Tier 1 `webUi {}`，Schema 表达不了再考虑 Tier 2。
- `@Config` 数据类的字段补 `@param:WebField(label, help)`，密钥字段写 `secret = true`。
- 配置值在用到时读 `config.xxx`，不要在 `onEnable` 里复制出来。
