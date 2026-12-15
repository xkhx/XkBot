# XkBot 插件开发指南

> 本文档面向 AI 或开发者，提供编写 XkBot 插件所需的全部 API 参考。
> 框架版本：1.4.0 | 运行环境：JDK 21+ | 语言：Kotlin

---

## 快速开始

### 项目结构

```
my-plugin/
├── build.gradle.kts
├── src/main/kotlin/com/example/myplugin/
│   └── MyPlugin.kt
└── src/main/resources/
    └── xkbot-plugin.json
```

### build.gradle.kts

```kotlin
plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    // 只需依赖 plugin-api，它透传所有 API 模块
    compileOnly(project(":api:plugin-api"))
}

tasks.jar {
    archiveBaseName.set("my-plugin")
}
```

### xkbot-plugin.json

```json
{
  "id": "my-plugin",
  "name": "My Plugin",
  "version": "1.1.0",
  "description": "插件功能描述（可选，仅 Web 控制台展示）",
  "main": "com.example.myplugin.MyPlugin",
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
      "description": "管理权限",
      "default": false
    }
  ]
}
```

字段说明：

| 字段 | 必填 | 类型 | 说明 |
|------|------|------|------|
| `id` | ✓ | String | 插件唯一标识，建议小写 + 短横线 |
| `name` | ✓ | String | 显示名 |
| `version` | ✓ | String | 版本号，建议遵循 SemVer |
| `description` | | String | 插件描述（可选），仅 Web 控制台展示 |
| `main` | ✓ | String | 主类全限定名，必须继承 `XkBotPlugin` |
| `authors` | | String[] | 作者列表 |
| `depends` | | String[] | 硬依赖插件 id；缺失时本插件无法启用 |
| `softDepends` | | String[] | 软依赖插件 id；仅决定加载顺序 |
| `loadOrder` | | Int | 加载权重，越小越早，默认 0 |
| `permissions` | | Array | 权限节点声明，详见 [权限系统](permission-system.md) |

### 最小插件

```kotlin
package com.example.myplugin

import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.plugin.XkBotPlugin

class MyPlugin : XkBotPlugin() {

    override suspend fun onEnable() {
        logger.info("MyPlugin 已启用")

        commands("hello") {
            executes { src ->
                src.reply("Hello from MyPlugin!")
                SINGLE_SUCCESS
            }
        }

        on<GroupMessageEvent> { event ->
            if ("你好" in event.message.contentToString()) {
                event.reply("你好！")
            }
        }
    }
}
```

### 开箱即用的依赖库

插件 ClassLoader 是 **parent-last**，父加载器是框架本身。框架启动时会把全部运行期依赖下载到 `libs/` 并挂上 classpath，**插件运行期能直接访问这些库**。因此下面两类库你都可以直接 import 使用，**不会打进插件 jar，也不需要插件自己下载**。

> 核心原则：凡是框架运行期已提供的库，插件一律用 `compileOnly`（编译期可见、运行期用框架那份）。**绝不要用 `implementation`** 把它们打进插件 jar——重复的库会和框架的版本冲突，可能引发 `LinkageError` / `ClassCastException`。

#### 第一类：`plugin-api` 自动透传（连坐标都不用写）

`compileOnly(project(":api:plugin-api"))`（外部项目 `compileOnly("top.zoyn.xkbot:plugin-api:1.4.0")`）以 `api(...)` 透传，加进 `plugin-api` 一个依赖即全部可用：

| 库 | 版本 | 用途 | 透传来源 |
|----|------|------|----------|
| Kotlin stdlib | 2.3.21 | 标准库 | Kotlin 插件自带 |
| Kotlin reflect | 2.3.21 | 反射（`@Config` 注入依赖它） | Kotlin 插件自带 |
| kotlinx-coroutines-core | 1.11.0 | 协程（所有 `suspend` 回调、`delay`、`withContext`） | core-api / command-api |
| kotlinx-serialization-core | 1.10.0 | 序列化核心 + `@Serializable` | core-api |
| kotlinx-serialization-json | 1.10.0 | JSON 编解码（KV 存对象的推荐方式） | core-api |
| slf4j-api | 2.0.17 | 日志门面（`logger` 即 SLF4J Logger） | core-api |
| brigadier | 1.3.10 | 命令解析（`StringArgumentType` 等参数类型） | command-api |
| exposed-core | 1.0.0 | Exposed ORM 表定义 / DSL | storage-api |
| exposed-jdbc | 1.0.0 | Exposed JDBC 事务（`transaction {}`） | storage-api |

```kotlin
// 仅 compileOnly(plugin-api) 即可，这些 import 开箱即用：
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.mojang.brigadier.arguments.StringArgumentType
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
```

#### 第二类：框架运行期提供（声明 `compileOnly` 坐标即可用）

这些库不在 `plugin-api` 的透传链上，但**框架运行期 classpath 已包含**（坐标为原始 Maven 坐标，框架未做 shadow 重定位）。插件只要用 `compileOnly` 声明坐标拿到编译期符号，运行期复用框架的那份，**无需打包、无需额外下载**：

| 库 | 坐标 | 版本 | 用途 |
|----|------|------|------|
| kotlinx-serialization-cbor | `org.jetbrains.kotlinx:kotlinx-serialization-cbor` | 1.10.0 | CBOR 二进制序列化 |
| kotlinx-coroutines-jdk8 | `org.jetbrains.kotlinx:kotlinx-coroutines-jdk8` | 1.11.0 | `CompletableFuture` ↔ 协程互操作 |
| Ktor Client | `io.ktor:ktor-client-core` / `ktor-client-okhttp` / `ktor-client-websockets` | 3.4.0 | HTTP / WebSocket 客户端（调外部 API） |
| Ktor Server | `io.ktor:ktor-server-core` / `ktor-server-cio` 等 | 3.4.0 | 内嵌 HTTP 服务端 |
| Jackson | `com.fasterxml.jackson.core:jackson-databind` 等 | 2.17.1 | JSON / TOML（需要 Jackson 生态时） |
| Caffeine | `com.github.ben-manes.caffeine:caffeine` | 3.2.0 | 高性能本地缓存 |
| HikariCP | `com.zaxxer:HikariCP` | 6.3.0 | JDBC 连接池 |
| H2 | `com.h2database:h2` | 2.4.240 | 内嵌数据库（框架默认库） |
| Flyway | `org.flywaydb:flyway-core` | 11.20.0 | 数据库迁移 |
| Hoplite | `com.sksamuel.hoplite:hoplite-core` / `hoplite-hocon` | 2.9.0 | HOCON 配置解析 |
| Typesafe Config | `com.typesafe:config` | 1.4.5 | HOCON 底层 |
| commons-text / commons-lang3 | `org.apache.commons:commons-text` / `commons-lang3` | 1.10.0 / 3.12.0 | 字符串 / 通用工具 |

```kotlin
// build.gradle.kts —— 用 compileOnly 声明坐标，运行期由框架提供
dependencies {
    compileOnly(project(":api:plugin-api"))            // 或外部坐标
    compileOnly("io.ktor:ktor-client-core:3.4.0")      // 例：调外部 HTTP API
    compileOnly("io.ktor:ktor-client-okhttp:3.4.0")
    compileOnly("com.github.ben-manes.caffeine:caffeine:3.2.0")
    compileOnly("com.typesafe:config:1.4.5")
}
```

> 完整运行期依赖清单见框架产物里的 `META-INF/xkbot/libs.json`（由 `bootstrap` 模块从版本目录生成）。版本务必与该文件一致，避免编译期符号和运行期实现对不上。

#### 第三类：框架不提供的库，需要自带

上面两类之外的第三方库（如某个小众工具库），框架运行期 classpath 没有，必须由插件自带：用 `implementation(...)` 声明，并通过 [Shadow 插件](https://github.com/GradleUp/shadow) 把它和其传递依赖一起打进插件 jar（fat-jar）。否则运行期会 `ClassNotFoundException` / `NoClassDefFoundError`。

```kotlin
plugins {
    id("xkbot.kotlin-conventions")
    id("com.gradleup.shadow") version "8.3.0"
}
dependencies {
    compileOnly(project(":api:plugin-api"))
    implementation("com.example:some-small-lib:1.2.3")  // 框架没有，打进 jar
}
// 用 shadowJar 产物作为插件 jar
```

> 打 fat-jar 时**务必只包含框架未提供的库**。把框架已有的库（Ktor、Jackson、coroutines 等）也打进去会造成同名类双份加载，引发难排查的 `LinkageError`。

---

## 1. 插件生命周期

### XkBotPlugin 基类

```kotlin
public abstract class XkBotPlugin {
    // ---- 便捷成员（onLoad/onEnable 中可用）----
    val context: PluginContext       // 运行上下文
    val logger: Logger               // SLF4J Logger（名称 Plugin.<id>）
    val dataDir: Path                // 插件数据目录 plugins/<id>/
    val description: PluginDescription
    val resourceScope: PluginResourceScope

    // ---- 生命周期回调 ----
    open suspend fun onLoad()        // 阶段1：数据准备、服务注册
    open suspend fun onEnable()      // 阶段2：注册命令、订阅事件
    open suspend fun onDisable()     // 阶段3：清理自管资源

    // ---- 框架 Helper（自动资源管理）----
    fun commands(name: String, block: LiteralBuilder.() -> Unit): LiteralCommandNode<CommandSource>
    inline fun <reified E : Event> on(priority: EventPriority = NORMAL, receiveCancelled: Boolean = false, handler: suspend (E) -> Unit): ListenerRegistration
    fun cooldown(name: String, block: CooldownBuilder.() -> Unit): Cooldown
    fun <T : Any> registerService(klass: KClass<T>, service: T): AutoCloseable
    inline fun <reified T : Any> registerService(service: T): AutoCloseable
}
```

**执行顺序**：构造(无参) → 框架注入 context → `onLoad`(拓扑序) → `onEnable`(拓扑序) → `onDisable`(反向拓扑序)

**资源回收**：通过基类 helper 注册的命令/事件/冷却/服务会在 disable 时自动注销，无需手动管理。

### PluginContext（运行上下文）

```kotlin
public interface PluginContext {
    val description: PluginDescription
    val dataDirectory: Path
    val logger: Logger
    val bot: BotClient               // 主动发消息/操作群
    val eventBus: EventBus           // 事件总线
    val commands: CommandRegistry     // 命令注册中心
    val permissionService: PermissionService
    val permissionRegistry: PermissionRegistry
    val configLoader: ConfigLoader
    val configSerializer: ConfigSerializer
    val configStore: ConfigStore     // 插件配置读写（load/save/update）
    val storage: StorageService      // KV 存储 + DataSource
    val scheduler: Scheduler         // 定时任务
    val services: ServiceRegistry    // 跨插件服务
    val history: ChatHistoryService   // 只读聊天历史查询（框架采集，见 chat-history.md）
    val resourceScope: PluginResourceScope
}
```

#### 聊天历史（history）

框架自己采集、持久化并清理群聊记录，插件只负责查——不必自己存消息，插件重载也不丢数据。

```kotlin
val scope = ConversationKey(
    platform = "onebot11",          // 与 Bot.platform 一致：onebot11 / qq-official
    botId = 10001L,                 // OneBot 为 QQ 号，官方 Bot 为 AppID
    type = ConversationType.GROUP,
    conversationId = "914085636",
)

val status = context.history.status(scope)   // 是否采集 / 可读 / 覆盖范围
val page = context.history.query(HistoryQuery(scope, order = HistoryOrder.DESC, limit = 100))
val stats = context.history.statistics(HistoryQuery(scope))
```

要点：

- **默认不采集任何会话**，需要管理员用 `/history enable` 开启；`status().collecting` 就是判断依据。
- `scope` 必填，服务端不接受"省略作用域即全库查询"；首版只有群聊。
- 翻页要复用 `page.snapshot` 与 `page.nextCursor`，否则期间新增消息会造成重复或遗漏。
- 出错抛 `HistoryException` 子类（`Disabled` / `Unavailable` / `InvalidQuery` / `SnapshotExpired` / `AccessDenied`），
  **不要**把 `Unavailable` 当成"没有数据"。
- `coverage.kind` 说明这份历史能不能当完整群历史用：OneBot 是 `FULL`；官方 Bot 按平台的群接收设置判定
  （全量群消息才是 `FULL`，否则是 `MENTION_ONLY` / `OBSERVED_ONLY`，查不到为 `UNKNOWN`）。
- 媒体不下载、附件地址可能失效；框架清理/撤回后，插件自己复制的数据要自行同步。

完整合同见 [聊天历史](chat-history.md)，按任务组织的用法教程见 [聊天历史 API 教程](chat-history-tutorial.md)。

---

## 2. 命令系统

### 命令 DSL

```kotlin
commands("mycommand") {
    // 权限检查
    requires { hasPermission("myplugin.use") }

    // 冷却
    cooldown {
        user(5.seconds)                    // 每用户 5 秒冷却
        onCooling { source, _, remain ->
            source.reply("冷却中，${remain}ms 后再试")
        }
    }

    // 执行体（LiteralBuilder 的 executes 接收 CommandSource）
    executes { src ->
        src.reply("执行成功")
        SINGLE_SUCCESS  // 返回 1 表示成功
    }
}
```

### 命令别名

```kotlin
// /ping 和 /p 都能触发同一个命令
commands("ping", aliases = listOf("p")) {
    description("测试延迟")
    executes { src ->
        src.reply("pong")
        SINGLE_SUCCESS
    }
}

// 多个别名
commands("teleport", aliases = listOf("tp", "goto")) {
    description("传送到目标位置")
    // ...
}
```

别名命令在 `/help` 里不单独列出，而是合并显示在主命令行：
```
/ping (p) - 测试延迟
/teleport (goto, tp) - 传送到目标位置
```

### 命令描述

在 `commands {}` 块里调用 `description("文本")` 设置描述，`/help` 会显示：

```kotlin
commands("ban") {
    description("封禁指定用户")
    requires { hasPermission("admin.ban") }
    // ...
}
```

`/help` 输出效果：
```
/ban - 封禁指定用户
/echo - 示例插件命令
/help - 查看可用命令列表
/perm - 权限管理（见 docs/permission-system.md）
/ping (p) - 测试延迟
```

- 只显示当前用户有权限的命令
- 无描述的命令只显示 `/name`
- 别名合并在主命令后面的括号里

### 子命令与参数

```kotlin
commands("mycommand") {
    // 子字面量
    literal("sub") {
        executes { src ->
            src.reply("子命令")
            SINGLE_SUCCESS
        }
    }

    // 带参数的子命令
    literal("greet") {
        argument("name", StringArgumentType.word()) {
            // ArgBuilder 的 executes 接收 CommandContext<CommandSource>
            executes { ctx ->
                val name = StringArgumentType.getString(ctx, "name")
                ctx.source.reply("你好，$name！")
                SINGLE_SUCCESS
            }
        }
    }

    // 贪婪字符串参数（到行尾）
    literal("say") {
        argument("message", StringArgumentType.greedyString()) {
            executes { ctx ->
                val msg = StringArgumentType.getString(ctx, "message")
                ctx.source.reply(msg)
                SINGLE_SUCCESS
            }
        }
    }
}
```

### 内置参数类型

| 工厂方法 | 类型 | 说明 |
|---------|------|------|
| `StringArgumentType.word()` | String | 单 token |
| `StringArgumentType.greedyString()` | String | 贪婪（到行尾） |
| `IntegerArgumentType.integer(min?, max?)` | Int | 整数 |
| `LongArgumentType.longArg(min?, max?)` | Long | 长整数 |

### CommandSource

```kotlin
sealed interface CommandSource {
    val subject: PermissionSubject
    val defaultContext: ContextSet
    suspend fun reply(message: Message)
    suspend fun reply(text: String)
    suspend fun hasPermission(node: String, ctx: ContextSet = defaultContext): Boolean
}
```

- `MessageCommandSource`：来自群消息/私聊
- `ConsoleCommandSource`：控制台（`hasPermission` 永远 true）

### 冷却 DSL

```kotlin
// 节点级冷却（在 commands/literal/argument 块内）
cooldown {
    user(duration)                    // 每用户
    group(duration)                   // 每群（私聊自动跳过）
    global(duration)                  // 全局
    bot(duration)                     // 每 Bot
    key(duration) { source -> CooldownKey? }  // 自定义维度
    onCooling { source, rule, remain -> ... } // 被冷却时回调
}

// 具名共享冷却（可挂到多个命令节点共享同一桶）
val shared = cooldown("my-shared") {
    window = 5.seconds
    capacity = 3
    strategy = CooldownStrategy.TOKEN_BUCKET
    key { source -> CooldownKey.user(source.subject.userId) }
    onCooling { source, remain -> source.reply("冷却中...") }
}
commands("foo") { cooldown(shared) }
commands("bar") { cooldown(shared) }
```

**CooldownStrategy**：`FIXED_WINDOW` / `TOKEN_BUCKET` / `SLIDING_WINDOW`

---

## 3. 事件系统

### 订阅事件

```kotlin
// 基类 helper（自动资源管理）
on<GroupMessageEvent> { event ->
    // event.groupId, event.senderId, event.message, event.bot
    event.reply("收到消息")
}

on<PrivateMessageEvent> { event ->
    event.reply("私聊回复")
}

// 指定优先级
on<GroupMessageEvent>(EventPriority.HIGH) { event -> ... }
```

### 事件过滤

使用带 `filter` 参数的 `on` 重载，只有 filter 返回 true 时才执行 handler：

```kotlin
// 只监听特定群
on<GroupMessageEvent>(filter = { it.groupId == 123456L }) { event ->
    event.reply("只在这个群生效")
}

// 只监听包含图片的消息
on<GroupMessageEvent>(filter = { it.message.segments.any { s -> s is MessageSegment.Image } }) { event ->
    event.reply("收到图片")
}

// 组合优先级 + 过滤
on<GroupMessageEvent>(priority = EventPriority.HIGH, filter = { it.senderId == 114514L }) { event ->
    event.reply("VIP 用户专属")
}
```

### 取消 / 拦截消息

消息事件（`GroupMessageEvent` / `PrivateMessageEvent`）可被取消。调用 `event.cancel()` 后，
后续未声明 `receiveCancelled = true` 的监听器——**包括其他插件**——都收不到这条消息：

```kotlin
// 拦截方：抢先处理并取消，后面的 AI 聊天插件就不会再响应
on<GroupMessageEvent>(EventPriority.HIGHEST) { event ->
    if (matches(event)) {
        event.reply("这条我来答")
        event.cancel()
    }
}

// 普通订阅（默认 receiveCancelled = false）：事件被取消后不会被调用 —— AI 插件无需改代码
on<GroupMessageEvent> { event -> callAi(event) }

// 观测方（统计 / 日志）：显式声明 receiveCancelled = true，取消后仍然收到
on<GroupMessageEvent>(receiveCancelled = true) { event -> counters.record(event) }
```

- 只与 `receiveCancelled` 有关，与优先级无关（`LOWEST` 默认也收不到已取消事件）；
- 已执行过的监听器不回滚，已发出的回复不撤回；取消不会触发 `PluginErrorEvent`；
- 取消状态是事件实例级的：`copy()` 得到的新事件为未取消；
- 框架内置订阅（历史采集、Web 统计、命令分发）已声明 `receiveCancelled = true`，不受影响。
  完整说明见 [事件系统](event-system.md)「取消事件（拦截消息）」。

### 事件类型

| 事件 | 关键字段 |
|------|---------|
| `GroupMessageEvent` | `bot, groupId, senderId, senderNickname?, message, messageId, timestamp` |
| `PrivateMessageEvent` | `bot, senderId, senderNickname?, message, messageId, timestamp` |
| `GroupIncreaseEvent` | `groupId, userId, operatorId, subType(APPROVE/INVITE)` |
| `GroupDecreaseEvent` | `groupId, userId, operatorId, subType(LEAVE/KICK/KICK_ME)` |
| `GroupMessageRecallEvent` | `groupId, userId, operatorId, messageId` |
| `PrivateMessageRecallEvent` | `userId, messageId` |
| `GroupMuteEvent` | `groupId, userId, operatorId, durationSeconds` |
| `GroupAdminChangeEvent` | `groupId, userId, subType(SET/UNSET)` |
| `FriendRequestEvent` | `userId, comment, flag` |
| `GroupRequestEvent` | `groupId, userId, subType(ADD/INVITE), comment, flag` |
| `BotLifecycleEvent` | `subType(ENABLE/DISABLE/CONNECT)` |
| `ConfigReloadEvent` | `source` |
| `CooldownPassEvent` | `ruleName, scope, botId, command` |
| `CooldownHitEvent` | `ruleName, scope, botId, command, remainMillis` |

### 发布自定义事件

```kotlin
// 定义
data class MyCustomEvent(
    val data: String,
    override val timestamp: Long = System.currentTimeMillis()
) : Event

// 发布
context.eventBus.publish(MyCustomEvent("hello"))
```

---

## 4. 权限系统

### 在命令中检查权限

```kotlin
commands("admin") {
    requires { hasPermission("myplugin.admin") }
    executes { src -> ... }
}
```

### 在事件中检查权限（推荐写法）

`on<E> {}` handler 里 `this` 是插件实例，可以直接 `event.hasPermission("node")`：

```kotlin
on<GroupMessageEvent> { event ->
    if (event.hasPermission("myplugin.vip")) {
        event.reply("VIP 专属功能")
    }
}
```

也可以按 userId 查：

```kotlin
on<GroupMessageEvent> { event ->
    if (hasPermission(event.senderId, "myplugin.admin")) {
        // 管理操作
    }
}
```

### 编程式权限操作

```kotlin
// 检查
val has = context.permissionService.hasPermission(subject, "myplugin.vip")

// 设置
context.permissionService.setPermission(subject, "myplugin.vip", true)

// 取消
context.permissionService.unsetPermission(subject, "myplugin.vip")
```

### PermissionSubject

```kotlin
// 从事件获取
val subject = UserSubject(event.senderId)

// 从命令源获取
val subject = source.subject

// 在 on<E> {} handler 里用扩展函数
val subject = event.senderSubject()
```

### 权限声明（xkbot-plugin.json）

```json
"permissions": [
  { "node": "myplugin.use", "description": "基础使用", "default": true },
  { "node": "myplugin.admin", "description": "管理权限", "default": false }
]
```

`"default": true` 表示所有用户默认拥有该权限。

### 上下文系统（Context）

框架会从消息事件**自动派生**上下文（`bot` / `channel` / `qq-group` / `qq-role`），插件作者不需要手动构造。
内置 `xkperm` 只用其中的 `qq-group`（作用域）与 `qq-role`（群身份组）；其它键保留给自定义 Provider。

#### 自动派生的 context key

| key | 值 | 来源 |
|-----|---|------|
| `bot` | Bot ID（如 `"123456789"`） | 所有消息 |
| `channel` | `"group"` / `"private"` / `"console"` | 按来源类型 |
| `qq-group` | 群号（如 `"987654"`） | 仅群消息 |
| `qq-role` | `owner` / `admin` / `member` | 仅群消息（身份未知时不写入） |

#### 上下文匹配示例

```bash
# 给用户设置"仅在群 123456 有效"的权限
/perm user 114514 set myplugin.vip true -g 123456

# 用户在群 123456 发消息 → 命中群作用域 → 有权限
# 用户在群 999999 发消息 → 群作用域不匹配 → 无权限
# 用户私聊发消息 → 没有群作用域 → 只有全局授权生效
```

#### 全局权限（不限作用域）

```bash
# 不带 -here / -g = 全局生效
/perm user 114514 set myplugin.admin true
```

#### 按 Bot 限定

内置 `xkperm` 不按 Bot 区分授权：同一个 QQ 号在所有 Bot 上判定结果一致。

#### 在代码中手动传 context

```kotlin
// 通常不需要——框架自动从消息事件派生
// 但如果需要手动指定：
val ctx = ContextSet.EMPTY.with("qq-group", "123456")
context.permissionService.hasPermission(subject, "myplugin.vip", ctx)
```

#### 解析链路

```
消息事件 → MessageCommandSource.buildDefaultContext()
         → 自动填充 bot / channel / qq-group（群消息还有 qq-role）
         → hasPermission(node) 时合并到查询
         → PermissionService → xkperm（快照 + 缓存）
         → Resolver 按 L1..L8 分层判定（群作用域优先）
```

---

## 5. 配置系统

### 声明配置

```kotlin
import top.zoyn.xkbot.api.config.Config

class MyPlugin : XkBotPlugin() {

    @Config
    public lateinit var config: MyConfig

    @Config(key = "database")  // 对应 plugins/<id>/database.conf
    public lateinit var dbConfig: DatabaseConfig

    override suspend fun onEnable() {
        logger.info("greeting = {}", config.greeting)
    }
}

data class MyConfig(
    val greeting: String = "你好",
    val maxRetries: Int = 3,
    val features: Features = Features(),
)

data class Features(
    val enableNotify: Boolean = true,
    val notifyInterval: Int = 60,
)

data class DatabaseConfig(
    val url: String = "jdbc:h2:./data/myplugin",
    val user: String = "",
    val password: String = "",
)
```

**行为**：
- 首次启动：框架用默认值生成 `plugins/<id>/config.conf`（HOCON 格式）
- 后续启动：从文件加载并注入字段
- 文件被修改：框架自动热重载，字段自动更新

### 生成的 config.conf 示例

```hocon
greeting = "你好"
maxRetries = 3
features {
  enableNotify = true
  notifyInterval = 60
}
```

### 更新并保存配置

推荐使用 `configStore.update<T>()` 读取当前配置、生成新对象、写回文件，并把返回值赋给 `@Config` 字段：

```kotlin
// data class 配置（推荐）：用 copy() 生成新配置，update 会写回 plugins/<id>/config.conf
config = configStore.update<MyConfig> {
    it.copy(greeting = "新问候语", maxRetries = 5)
}

// 只更新特定 @Config(key = "database") 对应的 plugins/<id>/database.conf
dbConfig = configStore.update<DatabaseConfig>(file = "database.conf") {
    it.copy(url = "jdbc:h2:./data/new-db")
}
```

也可以显式保存一个完整配置对象：

```kotlin
config = config.copy(greeting = "新问候语")
configStore.save(value = config)

// 保存到自定义文件名
configStore.save(file = "database.conf", value = dbConfig)
```

或手动加载：

```kotlin
val latest: MyConfig = configStore.load()
val latestDb: DatabaseConfig = configStore.load(file = "database.conf")
```

`ConfigStore` 的文件路径会被限制在当前插件数据目录内，不能写绝对路径或 `../` 逃逸路径。

> 注意：本版只提供整体配置对象级的 `load/save/update`，暂不提供 `set("a.b", value)` 这种按 HOCON path 局部修改。这样更符合 data class 配置模型，也能避免字段名写错、类型转换不明确等问题。

如果希望直接 `config.xx = xxx` 修改，配置类可以用普通 class + `var`，但仍建议保存完整对象：

```kotlin
class MyConfig(
    var greeting: String = "你好",
    var maxRetries: Int = 3,
)

config.greeting = "新问候语"
configStore.save(value = config)
```

注意：普通 class 会失去 data class 的 `copy()`/`equals()`/`toString()` 便利，且 Hoplite 对普通 class 的支持不如 data class 稳定。大多数场景推荐 data class + `copy()` + `configStore.update<T>()`。

---

## 6. 存储系统

框架提供两种存储方式：

| 场景 | 用 KV | 用 SQL |
|------|-------|--------|
| 计数器 / 开关 / 简单状态 | ✅ | 过重 |
| 用户设置（JSON 序列化） | ✅ | 可以 |
| 需要排序 / 聚合 / 多字段查询 | ❌ | ✅ |
| 多表关联 | ❌ | ✅ |
| 数据量大（>10万条） | 性能下降 | ✅ |

KV 底层也是 H2 单表，性能对 Bot 场景绰绰有余。大多数插件用 KV 就够了。

### KV 存储 API

```kotlin
val kv = context.storage.kv()

kv.get(key: String): ByteArray?          // 读取
kv.put(key: String, value: ByteArray)    // 写入（存在则覆盖）
kv.remove(key: String): Boolean          // 删除
kv.list(prefix: String): List<String>    // 列出前缀匹配的 key
```

### KV 基础用法

```kotlin
val kv = context.storage.kv()

// 写入
kv.put("user:12345:coins", "100".toByteArray())

// 读取
val bytes = kv.get("user:12345:coins")
val coins = bytes?.let { String(it).toLong() } ?: 0L

// 删除
kv.remove("user:12345:coins")

// 列出前缀匹配的 key
val keys = kv.list("user:12345:")  // ["user:12345:coins", "user:12345:level"]
```

### KV + JSON（推荐模式）

大多数插件用 KV 存 JSON 即可满足需求：

#### 模式 1：每用户一条 JSON（字段少、读写频繁）

```kotlin
@Serializable
data class UserStats(
    val commandUsage: MutableMap<String, Long> = mutableMapOf(),
    val lastActive: Long = 0,
    val totalMessages: Long = 0,
)

class StatsPlugin : XkBotPlugin() {

    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun loadStats(userId: Long): UserStats {
        val bytes = context.storage.kv().get("stats:user:$userId") ?: return UserStats()
        return json.decodeFromString(String(bytes))
    }

    private suspend fun saveStats(userId: Long, stats: UserStats) {
        context.storage.kv().put("stats:user:$userId", json.encodeToString(stats).toByteArray())
    }

    override suspend fun onEnable() {
        commands("use") {
            executes { src ->
                val stats = loadStats(src.subject.userId)
                stats.commandUsage["use"] = (stats.commandUsage["use"] ?: 0) + 1
                stats.lastActive = System.currentTimeMillis()
                saveStats(src.subject.userId, stats)
                src.reply("已记录，累计 ${stats.commandUsage["use"]} 次")
                SINGLE_SUCCESS
            }
        }

        commands("mystats") {
            executes { src ->
                val stats = loadStats(src.subject.userId)
                src.reply("命令使用：${stats.commandUsage}\n总消息：${stats.totalMessages}")
                SINGLE_SUCCESS
            }
        }
    }
}
```

#### 模式 2：按字段拆 key（字段多、只改单个字段）

```kotlin
// 每个维度独立 key，互不干扰
context.storage.kv().put("economy:$userId:balance", "1000".toByteArray())
context.storage.kv().put("economy:$userId:bank", "5000".toByteArray())
context.storage.kv().put("economy:$userId:transactions", Json.encodeToString(txList).toByteArray())

// 查某用户全部经济数据
val keys = context.storage.kv().list("economy:$userId:")
// → ["economy:12345:balance", "economy:12345:bank", "economy:12345:transactions"]
```

#### 模式 3：全局状态 / 排行榜

```kotlin
@Serializable
data class Leaderboard(val entries: List<Entry>) {
    @Serializable
    data class Entry(val userId: Long, val score: Long)
}

// 存
val board = Leaderboard(topUsers.map { Leaderboard.Entry(it.userId, it.score) })
context.storage.kv().put("game:leaderboard", Json.encodeToString(board).toByteArray())

// 读
val board = context.storage.kv().get("game:leaderboard")?.let {
    Json.decodeFromString<Leaderboard>(String(it))
} ?: Leaderboard(emptyList())
```

#### 泛型 JSON KV 封装（建议每个插件写一份）

```kotlin
private val json = Json { ignoreUnknownKeys = true }

private suspend inline fun <reified T> kvGet(key: String): T? {
    val bytes = context.storage.kv().get(key) ?: return null
    return json.decodeFromString(String(bytes))
}

private suspend inline fun <reified T> kvPut(key: String, value: T) {
    context.storage.kv().put(key, json.encodeToString(value).toByteArray())
}

// 用法
val stats: UserStats = kvGet("stats:user:$userId") ?: UserStats()
kvPut("stats:user:$userId", stats.copy(totalMessages = stats.totalMessages + 1))
```

### Key 命名规范

| 模式 | key 格式 | 适合 |
|------|---------|------|
| 每用户一坨 | `<plugin>:user:<userId>` | 字段少、读写频繁 |
| 按字段拆 | `<plugin>:<userId>:<field>` | 字段多、只改单个字段 |
| 全局单条 | `<plugin>:config` / `<plugin>:leaderboard` | 全局状态 |
| 按群拆 | `<plugin>:group:<groupId>:settings` | 群级配置 |

**核心原则**：一个 key 对应一次 `get/put` 的原子单位。如果你经常只改其中一个字段，就拆开；如果总是整体读写，就合成一条 JSON。

### SQL DataSource（复杂场景）

适合需要排序、聚合、多字段查询的场景：

```kotlin
class MyPlugin : XkBotPlugin() {

    override suspend fun onLoad() {
        // 建表（onLoad 阶段，保证其他插件 onEnable 时表已存在）
        val ds = context.storage.pluginDataSource(description.id)
        ds.connection.use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS command_usage (
                        user_id BIGINT NOT NULL,
                        command VARCHAR(64) NOT NULL,
                        count BIGINT DEFAULT 0,
                        last_used BIGINT DEFAULT 0,
                        PRIMARY KEY (user_id, command)
                    )
                """)
            }
        }
    }

    override suspend fun onEnable() {
        commands("top") {
            executes { src ->
                val top = getTopUsers("use", 5)
                src.reply("使用排行：\n$top")
                SINGLE_SUCCESS
            }
        }
    }

    private fun recordUsage(userId: Long, command: String) {
        val ds = context.storage.pluginDataSource(description.id)
        ds.connection.use { conn ->
            conn.prepareStatement("""
                MERGE INTO command_usage (user_id, command, count, last_used)
                KEY (user_id, command)
                VALUES (?, ?, COALESCE(
                    (SELECT count FROM command_usage WHERE user_id=? AND command=?), 0
                ) + 1, ?)
            """).use { ps ->
                ps.setLong(1, userId)
                ps.setString(2, command)
                ps.setLong(3, userId)
                ps.setString(4, command)
                ps.setLong(5, System.currentTimeMillis())
                ps.executeUpdate()
            }
        }
    }

    private fun getTopUsers(command: String, limit: Int): String {
        val ds = context.storage.pluginDataSource(description.id)
        ds.connection.use { conn ->
            conn.prepareStatement("""
                SELECT user_id, count FROM command_usage
                WHERE command = ? ORDER BY count DESC LIMIT ?
            """).use { ps ->
                ps.setString(1, command)
                ps.setInt(2, limit)
                val rs = ps.executeQuery()
                val lines = mutableListOf<String>()
                while (rs.next()) {
                    lines += "${rs.getLong("user_id")}: ${rs.getLong("count")} 次"
                }
                return lines.joinToString("\n").ifEmpty { "暂无数据" }
            }
        }
    }
}
```

### Exposed ORM（推荐的结构化存储方式）

框架内置 [Exposed](https://github.com/JetBrains/Exposed)（JetBrains 的 Kotlin ORM），插件可直接使用。

#### 内部项目（多模块）

`compileOnly(project(":api:plugin-api"))` 已透传 Exposed，无需额外依赖。

#### 外部项目

`plugin-api` 以 `api(...)` 透传 Exposed，作为传递依赖随 `plugin-api` 一起进入编译 classpath，通常无需单独声明：

```kotlin
dependencies {
    compileOnly("top.zoyn.xkbot:plugin-api:1.4.0")  // 已带 exposed-core / exposed-jdbc
}
```

如需锁定具体版本（与框架保持一致），可显式声明 `compileOnly("org.jetbrains.exposed:exposed-core:1.0.0")` / `exposed-jdbc:1.0.0`。运行期由框架提供，切勿用 `implementation` 打进 jar。

#### 定义表

```kotlin
import org.jetbrains.exposed.v1.core.*

object Users : Table("myplugin_users") {
    val id = long("id").autoIncrement()
    val qq = long("qq").uniqueIndex()
    val nickname = varchar("nickname", 64).default("")
    val coins = long("coins").default(0)
    val lastActive = long("last_active").default(0)
    override val primaryKey = PrimaryKey(id)
}
```

#### 建表（onLoad 阶段）

```kotlin
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

override suspend fun onLoad() {
    transaction(context.storage.database()) {
        SchemaUtils.create(Users)
    }
}
```

#### CRUD 操作

```kotlin
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

// 插入
transaction(context.storage.database()) {
    Users.insert {
        it[qq] = 12345L
        it[nickname] = "星空"
        it[coins] = 100
        it[lastActive] = System.currentTimeMillis()
    }
}

// 查询
val coins = transaction(context.storage.database()) {
    Users.selectAll().where { Users.qq eq 12345L }
        .firstOrNull()?.get(Users.coins) ?: 0L
}

// 更新
transaction(context.storage.database()) {
    Users.update({ Users.qq eq 12345L }) {
        it[coins] = coins + 50
        it[lastActive] = System.currentTimeMillis()
    }
}

// 删除
transaction(context.storage.database()) {
    Users.deleteWhere { Users.qq eq 12345L }
}

// 聚合查询（排行榜）
val top5 = transaction(context.storage.database()) {
    Users.selectAll()
        .orderBy(Users.coins to SortOrder.DESC)
        .limit(5)
        .map { "${it[Users.nickname]}: ${it[Users.coins]} 金币" }
}
```

#### 完整示例（经济插件）

```kotlin
class EconomyPlugin : XkBotPlugin() {

    object Wallets : Table("economy_wallets") {
        val qq = long("qq").uniqueIndex()
        val balance = long("balance").default(0)
    }

    override suspend fun onLoad() {
        transaction(context.storage.database()) {
            SchemaUtils.create(Wallets)
        }
    }

    override suspend fun onEnable() {
        commands("balance", aliases = listOf("bal", "money")) {
            executes { src ->
                val bal = transaction(context.storage.database()) {
                    Wallets.selectAll().where { Wallets.qq eq src.subject.userId }
                        .firstOrNull()?.get(Wallets.balance) ?: 0L
                }
                src.reply("余额：$bal 金币")
                SINGLE_SUCCESS
            }
        }

        commands("pay") {
            argument("target", LongArgumentType.longArg()) {
                argument("amount", LongArgumentType.longArg(1)) {
                    executes { ctx ->
                        val target = LongArgumentType.getLong(ctx, "target")
                        val amount = LongArgumentType.getLong(ctx, "amount")
                        val sender = ctx.source.subject.userId
                        // ... 转账逻辑
                        ctx.source.reply("已转账 $amount 金币给 $target")
                        SINGLE_SUCCESS
                    }
                }
            }
        }
    }
}
```

---

## 7. 调度器

```kotlin
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes

// 延迟执行
context.scheduler.schedule(5.seconds) {
    logger.info("5 秒后执行")
}

// 周期执行
val task = context.scheduler.repeat(1.minutes, 1.minutes) {
    logger.info("每分钟执行一次")
}

// 取消
task.cancel()

// 立即执行（在调度器作用域）
context.scheduler.run {
    // 异步操作
}
```

---

## 8. 跨插件服务

### 提供方（插件 A）

```kotlin
// 定义接口（放在 API 包里让其他插件能引用）
interface EconomyService {
    suspend fun getBalance(userId: Long): Long
    suspend fun transfer(from: Long, to: Long, amount: Long): Boolean
}

// 注册实现
class EconomyPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        registerService<EconomyService>(EconomyServiceImpl())
    }
}
```

### 消费方（插件 B）

```kotlin
class ShopPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        val economy = context.services.getService<EconomyService>()
            ?: run { logger.warn("Economy 服务不可用"); return }

        commands("buy") {
            executes { src ->
                val balance = economy.getBalance(src.subject.userId)
                src.reply("余额：$balance")
                SINGLE_SUCCESS
            }
        }
    }
}
```

---

## 9. 消息模型

### Message

```kotlin
data class Message(val segments: List<MessageSegment>) {
    fun contentToString(): String    // 人类可读（@123 / [图片] / [回复]）
    fun toCQString(): String         // CQ 码格式（[CQ:at,qq=123]）
    fun textOnly(): String           // 仅文本段拼接
    fun toLogString(): String        // 日志友好格式（[At:123] / [Image:url]）

    companion object {
        val EMPTY: Message
        fun text(text: String): Message
    }
}
```

### MessageSegment 类型

| 类型 | 构造 | 说明 |
|------|------|------|
| `Text` | `MessageSegment.Text("内容")` | 纯文本 |
| `At` | `MessageSegment.At(qq)` | @某人 |
| `Image` | `MessageSegment.Image(file, url?)` | 图片 |
| `Reply` | `MessageSegment.Reply(messageId)` | 引用回复 |
| `Face` | `MessageSegment.Face(id)` | 表情 |
| `Record` | `MessageSegment.Record(file)` | 语音 |
| `Forward` | `MessageSegment.Forward(id)` | 合并转发 |
| `Json` | `MessageSegment.Json(data)` | JSON 卡片 |
| `Video` | `MessageSegment.Video(file, url?)` | 视频 |
| `Poke` | `MessageSegment.Poke(pokeType, id)` | 戳一戳 |
| `Music` | `MessageSegment.Music(musicType, id, url?, audio?, title?, image?)` | 音乐分享 |
| `Xml` | `MessageSegment.Xml(data)` | XML 卡片 |
| `Custom` | `MessageSegment.Custom(type, data)` | 自定义/未识别 |

### 构建消息

```kotlin
val msg = Message(listOf(
    MessageSegment.At(12345L),
    MessageSegment.Text(" 你好！"),
    MessageSegment.Image(file = "http://example.com/img.png"),
))
event.reply(msg)
```

---

## 10. BotClient（主动操作）

```kotlin
val bot = context.bot

// 发消息
bot.sendGroupMessage(groupId = 123456L, message = "你好")
bot.sendPrivateMessage(userId = 654321L, message = Message.text("私聊"))

// 群管理
bot.setGroupBan(groupId, userId, durationSeconds = 60)
bot.setGroupKick(groupId, userId)
bot.setGroupWholeBan(groupId, enable = true)
bot.deleteMessage(messageId)

// 查询
val info = bot.getLoginInfo()  // BotLoginInfo(userId, nickname)
val member = bot.getGroupMemberInfo(groupId, userId)
val members = bot.getGroupMemberList(groupId)

// 处理请求
bot.handleFriendRequest(flag, approve = true)
bot.handleGroupRequest(flag, subType = "add", approve = true)
```

### 合并转发消息

```kotlin
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.ForwardNode
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.message

val nodes = listOf(
    ForwardNode(userId = 12345L, nickname = "星空", content = Message.text("第一条消息")),
    ForwardNode(userId = 12345L, nickname = "星空", content = message {
        text("第二条 ")
        image("https://example.com/img.png")
    }),
    ForwardNode(userId = 67890L, nickname = "小明", content = Message.text("第三条消息")),
)

// 方式 1：event.replyForward（推荐，自动判断群聊/私聊）
on<GroupMessageEvent> { event ->
    try {
        event.replyForward(nodes)
    } catch (e: BotActionException) {
        logger.warn("合并转发发送失败", e)
        event.reply("合并转发发送失败：${e.wording ?: e.message}")
    }
}

// 方式 2：手动调 BotClient
context.bot.sendGroupForwardMsg(groupId = 123456L, nodes = nodes)
context.bot.sendPrivateForwardMsg(userId = 654321L, nodes = nodes)
```

合并转发发送失败（例如 OneBot 返回 `status=failed`）时会抛出 `BotActionException`，
可通过 `action` / `retcode` / `wording` 等字段判断原因并做降级处理。连接断开、echo 超时等底层问题仍会抛对应的网络或协程异常。

`ForwardNode` 参数说明：

| 字段 | 说明 |
|------|------|
| `userId` | 显示的发送者 QQ（不需要是真实用户，可以伪造） |
| `nickname` | 显示的发送者昵称 |
| `content` | 该节点的消息内容（支持文本、图片、At 等所有段类型） |

### 引用回复

```kotlin
import top.zoyn.xkbot.api.message.message

// 引用原消息并回复
val msg = message {
    reply(event.messageId)  // 引用
    text("这是回复内容")
}
event.reply(msg)
```

### 获取被引用消息的内容

当收到带引用的消息时，`Reply` 段只包含 `messageId`。要获取被引用消息的完整内容，调用 `Reply.getMessage(bot)`：

```kotlin
import top.zoyn.xkbot.api.message.MessageSegment

on<GroupMessageEvent> { event ->
    val reply = event.message.segments.filterIsInstance<MessageSegment.Reply>().firstOrNull()
    if (reply != null) {
        val detail = reply.getMessage(context.bot)
        if (detail != null) {
            event.reply("引用的内容: ${detail.message.contentToString()}")
            // detail.senderId    — 原消息发送者 QQ
            // detail.time        — 原消息发送时间（Unix 秒）
            // detail.messageType — "group" 或 "private"
        }
    }
}
```

`MessageDetail` 字段：

| 字段 | 类型 | 说明 |
|------|------|------|
| `messageId` | `String` | 消息 ID |
| `senderId` | `Long` | 发送者 QQ |
| `time` | `Long` | 发送时间（Unix 秒） |
| `message` | `Message` | 消息内容 |
| `messageType` | `String` | `"group"` 或 `"private"` |
| `senderNickname` | `String` | 发送者昵称 |

---

## 11. 图片消息渲染

XkBot 内置 `core:image-render` 模块，用 Compose 风格 DSL（基于 Tavolo + Skiko）把"任意布局 + 内置模板"渲染成 PNG 图片消息发送。适合命令菜单、状态卡片、用户信息等结构化图文。

### 最小用法

```kotlin
import top.zoyn.xkbot.image.ImageRenderer
import top.zoyn.xkbot.image.MenuCard
import top.zoyn.xkbot.api.message.Message

public class MyPlugin : XkBotPlugin() {
    private lateinit var renderer: ImageRenderer

    override suspend fun onLoad() {
        renderer = ImageRenderer(dataDir.resolve("rendered"))
    }

    override suspend fun onDisable() {
        renderer.close()
    }

    override suspend fun onEnable() {
        commands("status") {
            executes { ctx ->
                val seg = renderer.renderToImageSegmentCached(
                    namePrefix = "status",
                    cacheKey = "status\u0000v1",
                    keepOnlyLatest = true,            // 旧图自动清理
                    content = MenuCard.keyValue(
                        title = "运行状态",
                        rows = listOf(
                            "版本" to "1.4.0",
                            "运行时长" to "3 天",
                        ),
                    ),
                )
                ctx.source.reply(Message(listOf(seg)))
                SINGLE_SUCCESS
            }
        }
    }
}
```

### build.gradle.kts 依赖

```kotlin
compileOnly("top.zoyn.xkbot:image-render:1.2.0")
```

### 服务器字体

Linux 服务器需要中文字体才能正常渲染。把霞鹜文楷或任意中文 ttf 放到 bot 工作目录的 `data/font/` 即可。

### 完整文档

API 全集 / Tavolo Compose DSL / 缓存机制 / 故障排查见 [`docs/image-rendering.md`](image-rendering.md)。

---

## 12. 完整示例

```kotlin
package com.example.demo

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.config.Config
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import kotlin.time.Duration.Companion.seconds

class DemoPlugin : XkBotPlugin() {

    @Config
    public lateinit var config: DemoConfig

    override suspend fun onEnable() {
        logger.info("DemoPlugin v${description.version} 已启用")

        // 注册跨插件服务
        registerService<DemoService>(object : DemoService {
            override fun getWelcome(): String = config.welcome
        })

        // /demo — 显示信息
        commands("demo") {
            executes { src ->
                src.reply("DemoPlugin v${description.version}")
                SINGLE_SUCCESS
            }

            // /demo greet <name>
            literal("greet") {
                requires { hasPermission("demo.greet") }
                cooldown { user(3.seconds) }
                argument("name", StringArgumentType.word()) {
                    executes { ctx: CommandContext<CommandSource> ->
                        val name = StringArgumentType.getString(ctx, "name")
                        ctx.source.reply("${config.welcome}, $name!")
                        SINGLE_SUCCESS
                    }
                }
            }

            // /demo stats
            literal("stats") {
                executes { src ->
                    val count = readCounter()
                    src.reply("消息计数：$count")
                    SINGLE_SUCCESS
                }
            }
        }

        // 事件：群消息计数
        on<GroupMessageEvent> { event ->
            incrementCounter()
            if (config.keyword in event.message.contentToString()) {
                event.reply(config.welcome)
            }
        }

        // 事件：私聊自动回复
        on<PrivateMessageEvent> { event ->
            event.reply("收到私聊：${event.message.textOnly()}")
        }

        // 定时任务：心跳
        if (config.heartbeatSeconds > 0) {
            val interval = config.heartbeatSeconds.seconds
            context.scheduler.repeat(interval, interval) {
                logger.info("heartbeat: counter={}", readCounter())
            }
        }
    }

    private suspend fun readCounter(): Long {
        val bytes = context.storage.kv().get("demo:msg-count") ?: return 0L
        return String(bytes).toLongOrNull() ?: 0L
    }

    private suspend fun incrementCounter() {
        val current = readCounter()
        context.storage.kv().put("demo:msg-count", (current + 1).toString().toByteArray())
    }
}

data class DemoConfig(
    val welcome: String = "你好",
    val keyword: String = "你好",
    val heartbeatSeconds: Int = 60,
)

interface DemoService {
    fun getWelcome(): String
}
```

对应 `xkbot-plugin.json`：

```json
{
  "id": "demo",
  "name": "Demo Plugin",
  "version": "1.1.0",
  "main": "com.example.demo.DemoPlugin",
  "authors": ["developer"],
  "depends": [],
  "softDepends": [],
  "loadOrder": 0,
  "permissions": [
    { "node": "demo.greet", "description": "允许使用 /demo greet", "default": true }
  ]
}
```

---

## 13. 注意事项

1. **不要在构造器或 init 块中访问 `context` / `logger` / `dataDir`**——此时 context 尚未注入，会抛 `IllegalStateException`。
2. **`@Config` 字段必须是 `public lateinit var`**，类型必须是所有字段都有默认值的 data class。
3. **`LiteralBuilder.executes` 接收 `(CommandSource) -> Int`**；**`ArgBuilder.executes` 接收 `(CommandContext<CommandSource>) -> Int`**——注意区别。
4. **命令返回值**：`SINGLE_SUCCESS`（= 1）表示成功，0 或负数表示失败。
5. **资源回收**：通过基类 helper 注册的资源自动管理；自己 `new` 的资源（如线程池、文件句柄）需要在 `onDisable` 中手动关闭。
6. **跨插件依赖**：在 `xkbot-plugin.json` 的 `depends` 中声明硬依赖，框架会保证加载顺序。
7. **协程安全**：所有 `suspend` 回调都在框架协程作用域内执行，可以安全使用 `delay` / `withContext` 等。
8. **日志**：使用 `logger`（SLF4J），控制台自动彩色，文件日志纯文本。Logger 名称为 `Plugin.<id>`。
9. **`contentToString()` 输出人类可读文本**（`@123` / `[图片]`），不再是 CQ 码。如果需要 CQ 码格式，用 `toCQString()`。
10. **外部插件项目**需要在修改 API 后重新 `./gradlew publishToMavenLocal`（在 XkBot 主仓执行），然后重新编译插件 jar。

---

## 14. 热加载

框架支持运行时加载、卸载和重载插件，无需重启。

### 控制台命令

```
/plugin list              列出已加载插件
/plugin load <id>         加载新插件（从 plugins/ 目录扫描）
/plugin unload <id>       卸载插件
/plugin reload <id>       重载插件（卸载 → 重新加载）
```

### 热加载流程

```
/plugin load <id>
  ├─ 扫描 plugins/ 找到匹配 id 的 jar
  ├─ 检查硬依赖是否已加载
  ├─ 实例化 + 注入 context + 配置注入 + migration
  ├─ 调用 onLoad()
  └─ 调用 onEnable()

/plugin unload <id>
  ├─ 检查是否有其他插件硬依赖该插件（有则拒绝）
  ├─ 调用 onDisable()
  ├─ 框架自动回收所有资源（命令/事件/服务/权限/配置监听）
  └─ 关闭 ClassLoader

/plugin reload <id>
  └─ unload → load（等价于先卸载再加载）
```

### 开发时热重载工作流

1. 修改插件代码
2. 重新编译插件 jar（`./gradlew :samples:echo-plugin:jar`）
3. 在控制台输入 `/plugin reload echo`
4. 插件立即生效，无需重启框架

### 编写热加载友好的插件

1. **不要依赖 static 状态**：卸载后 ClassLoader 被关闭，旧类的 static 字段会随之消失。重载后是全新的类实例，static 状态不会保留。如果需要持久状态，用 KV 存储。

2. **在 `onDisable` 中清理自管资源**：通过框架 helper 注册的资源（命令、事件、服务）会自动回收。但自己创建的线程池、网络连接、文件句柄等必须在 `onDisable` 中手动关闭，否则热重载会泄漏。

3. **避免跨插件持有对象引用**：如果插件 A 持有插件 B 的对象引用，B 被热重载后 A 持有的是旧 ClassLoader 的对象，可能导致 `ClassCastException`。跨插件交互应通过 `ServiceRegistry` 接口。

4. **配置文件不会丢失**：热重载不会删除 `plugins/<id>/` 目录下的配置文件，重载后框架会重新读取。

5. **数据库 migration 是幂等的**：重载时 Flyway 会再次检查 migration，已执行过的不会重复执行。

### 依赖保护

- **硬依赖（`depends`）**：如果插件 B 声明 `"depends": ["A"]`，则卸载 A 时会被拒绝，提示 "被以下插件依赖: B"。
- **软依赖（`softDepends`）**：不阻止卸载，但框架会打 warn 日志提醒。

### 限制

- Windows 上 jar 文件可能被 JVM 锁定，替换 jar 文件前需要先 `/plugin unload`，替换后再 `/plugin load`。或者直接 `/plugin reload`（框架会先关闭 ClassLoader 释放文件锁）。
- 热加载不支持修改 `xkbot-plugin.json` 中的 `id` 字段（id 是插件的唯一标识）。
- 如果插件的硬依赖尚未加载，`/plugin load` 会失败并提示缺少哪些依赖。

---

## 15. 命令描述与菜单

### 自动命令菜单（分层）

当用户输入一个有子命令但没有 `executes` 的命令时，框架自动生成**当前一级**的命令菜单：

```
输入 /xi
→ XkBot > xi 命令菜单
    /xi group ... - 群管理
    /xi user ... - 用户管理
    /xi ban <target> - 封禁

输入 /xi group
→ XkBot > xi group 命令菜单
    /xi group info (i) <target> - 查看群信息
    /xi group set <key> <value> - 设置群配置
    /xi group kick <target> - 踢出成员
```

规则：
- 只显示当前节点的**直接子命令**，不展开更深层级
- `...` 表示该子命令还有下级菜单，用户可以继续输入查看
- 叶子命令直接内联显示参数（如 `<target>`）
- 只显示当前用户有权限的子命令
- 用户也可以直接输入 `/<命令>`（不带子命令 / 参数）查看该命令的菜单——和命令解析失败时的菜单是同一份内容。框架不再提供 `/help <命令>` 子语法，统一用「直接发命令名」的方式展示菜单。

### 给子命令添加描述

在 DSL 的任意层级 `literal()` 块中调用 `description("...")`：

```kotlin
commands("xi") {
    description("管理命令")  // 顶层描述，/help 中显示

    literal("group") {
        description("群管理")  // 中间层描述，/xi 菜单中显示
        literal("info", aliases = listOf("i")) {
            description("查看群信息")  // 叶子描述，/xi group 菜单中显示
            argument("target", word()) {
                executes { ctx -> ... }
            }
        }
        literal("kick") {
            description("踢出成员")
            argument("target", word()) {
                executes { ctx -> ... }
            }
        }
    }

    literal("ban") {
        description("封禁")
        argument("target", word()) {
            executes { ctx -> ... }
        }
    }
}
```

### 子命令别名

`literal()` 支持 `aliases` 参数，别名在菜单中合并显示：

```kotlin
literal("info", aliases = listOf("i", "detail")) {
    description("查看信息")
    executes { ... }
}
// /mycommand info、/mycommand i、/mycommand detail 都能触发
// 菜单显示: /mycommand info (detail, i) - 查看信息
```

### 描述层级

每一级都可以有自己的描述，分别在不同层级的菜单中展示：

| 描述位置 | 展示场景 |
|---------|---------|
| `commands("xi") { description("管理命令") }` | `/help` 总览 |
| `literal("group") { description("群管理") }` | `/xi` 菜单 |
| `literal("info") { description("查看群信息") }` | `/xi group` 菜单 |

---

## 16. 版本兼容性

- **API 版本升级策略**：框架只做新增，不删除/修改已有方法签名
- **二进制兼容**：用旧版 API（如 1.1.0）编译的插件 jar 可以直接在新版框架（如 1.2.0）上运行，无需重新编译
- **原因**：插件用 `compileOnly` 依赖 API，运行时由框架提供实际类；新增的方法/字段老插件不调用，不影响
- **建议**：发布插件时在 `xkbot-plugin.json` 中注明最低框架版本要求，方便用户判断兼容性

---

## 17. Web 控制台页面

插件可以在 Web 控制台注册自己的页面、总览小组件、数据源和动作，生命周期跟随插件（禁用 / 重载时自动回收）：

- **Tier 0 自动页**：不写代码，`/p/{id}/_about` 自动展示插件信息、命令、日志和 `@Config` 配置表单；用 `@WebField(label, help, secret, order)` 补充字段说明与敏感字段打码
- **Tier 1 声明式页面**：在 `onEnable` 里用 `webUi { dataSource(…); action(…); page(…) { stat(…); table(…) } }` 描述，宿主渲染
- **Tier 2 自定义页面**：`webUi { customPage(…) { entryAsset("editor") } }` + 插件自带的 ESM 前端（`@xkbot/plugin-sdk`）

```kotlin
override suspend fun onEnable() {
    webUi {
        dataSource("summary") { mapOf("today" to repo.countToday()) }
        page("dashboard", title = "看板", icon = "chart") {
            stat("今日", bind = "summary.today", unit = "次")
        }
    }
}
```

完整说明（三层能力怎么选、DSL 与 Schema 节点参考、Tier 2 前端工程与调试、权限与审计、生命周期）见 [plugin-web-pages.md](plugin-web-pages.md)，示例见 `samples/echo-plugin` 与 `samples/custom-page-plugin`。
