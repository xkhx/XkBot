# 消息事件可取消（插件间拦截）方案

> 状态：已实施（1.4.0，见 docs/event-system.md「取消事件」章节与 docs/CHANGELOG.md）
> 目标版本：1.4.0

## 1. 场景与目标

一个 AI 聊天插件对**所有**群/私聊消息响应（调模型 → 回复）；另一些插件（关键词回复、
自定义指令、审核拦截等）希望「我先处理了这条消息，后面的插件别再管」。

需求：**插件 A 先收到消息并"认领"后，后续插件收不到这条事件**，从而不再触发 AI 调用。

非目标：

- 不拦截**发出**的消息（`MessageSendObserver` 是事后通知，保持现状）；
- 不做消息内容改写；
- 不改变命令系统的行为（详见 §4.3）。

## 2. 现状（为什么不改一行做不到）

| 位置 | 现状 |
|---|---|
| `api/core-api/.../event/EventBus.kt` | `EventPriority` 只决定**顺序**；`publish` 返回 `Unit`；无取消语义 |
| `core/core-impl/.../bus/SharedFlowEventBus.kt` L47-67 | 按优先级串行调用全部监听器，调用间隙不检查任何状态。类注释 L17 写着「便于实现 cancel / IgnoreCancelled」——预留了意图但未落地 |
| `api/core-api/.../event/Events.kt` | 事件全是不可变 `data class`，没有 `cancel()` / `isCancelled` |
| 插件侧 | 只能自己用 `ServiceRegistry` 约定，要求 AI 插件配合改代码 |

## 3. 推荐方案：`CancellableEvent` + `receiveCancelled`

Bukkit / Forge 的成熟做法，改动面小，且**AI 插件零改动**（默认不再收到已取消的消息）。

### 3.1 API 层（`api:core-api`）

新增接口 `CancellableEvent`：

```kotlin
public interface CancellableEvent : Event {
    public val isCancelled: Boolean
    public fun cancel()
}
```

`GroupMessageEvent` / `PrivateMessageEvent` 实现它。取消状态放在**类体**，不进主构造：

```kotlin
public data class GroupMessageEvent(/* 原主构造不变 */) : MessageEvent, CancellableEvent {
    @Volatile private var cancelled: Boolean = false
    override val isCancelled: Boolean get() = cancelled
    override fun cancel() { cancelled = true }
}
```

- 不加进主构造 → `equals` / `hashCode` / `copy` / `componentN` / 序列化全不受影响；
- `copy()` 出来的新对象取消状态为 `false`（在 KDoc 写明）；
- 事件本来就是「一条消息一个实例」，实例级状态安全。

`EventBus` 新增带开关的重载，**保留旧签名**：

```kotlin
public interface EventBus {
    // 旧签名保留（默认 receiveCancelled = false），老插件二进制不受影响
    public fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority = EventPriority.NORMAL,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration = subscribe(eventType, priority, false, listener)

    public fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority,
        receiveCancelled: Boolean,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration

    public suspend fun publish(event: Event)
}
```

### 3.2 总线行为（`SharedFlowEventBus`）

```kotlin
for (sub in matched) {
    val event = ...
    if (event is CancellableEvent && event.isCancelled && !sub.receiveCancelled) continue
    try { sub.listener(event) } catch (t: Throwable) { /* 现有异常隔离不变 */ }
}
```

- 取消后**跳过其余 `receiveCancelled = false` 的监听器**，`true` 的照常执行；
- 已发生的副作用不回滚（A 已经回复出去的消息就是发出去了）；
- `publish` 签名不变；取消不影响异常隔离。

### 3.3 框架内置订阅的处理（关键决策）

| 订阅 | 优先级 | `receiveCancelled` | 理由 |
|---|---|---|---|
| 历史采集 `recorder.onGroupMessage`（BootstrapMain L336） | HIGHEST | **true** | 「别让别的插件管这条消息」不等于「别记录」 |
| Web 总览消息计数、请求入库（OverviewWiring L156-160） | LOWEST | **true** | 统计不能因业务拦截丢数 |
| 命令分发 `MessageDispatcher`（NORMAL） | NORMAL | **true** | 取消是插件业务层的语义；用户显式打的命令不应因为某个插件认领了关键词而失效。若以后想要「取消后命令也不跑」，改这一处即可 |

> 结论：**取消只影响插件业务监听器**，框架自己的记录/统计/命令链路照常。

### 3.4 插件侧（`api:plugin-api`）

`Plugin.on<T>` 两个重载各加一个 `receiveCancelled: Boolean = false` 参数（inline，老插件字节码已内联，无需重编）。
默认值 `false` 意味着：**AI 插件一行代码都不用改**，只要它是普通监听，被取消后就自然收不到。

## 4. 使用方式

插件 A（拦截方）：

```kotlin
on<GroupMessageEvent>(EventPriority.HIGHEST) { event ->
    if (matches(event)) {
        event.reply("这条我来答")
        event.cancel()   // 后续监听器（AI 插件）不再收到
    }
}
```

插件 B（AI，零改动，普通订阅）：

```kotlin
on<GroupMessageEvent> { event ->   // 只会在事件未取消时被调用
    callAi(event)
}
```

只读观测方（如另一个插件想统计「所有消息」）：

```kotlin
context.eventBus.subscribe<GroupMessageEvent>(EventPriority.LOWEST, receiveCancelled = true) { event -> ... }
```

## 5. 改动清单

| 文件 | 改动 |
|---|---|
| `api/core-api/.../event/EventBus.kt` | `CancellableEvent`；`subscribe` 新增四参重载，旧签名默认委托 |
| `api/core-api/.../event/Events.kt` | `GroupMessageEvent` / `PrivateMessageEvent` 实现 `CancellableEvent` |
| `core/core-impl/.../bus/SharedFlowEventBus.kt` | 分发前检查取消与 `receiveCancelled` |
| `api/plugin-api/.../Plugin.kt` | 两个 `on<T>` 重载加 `receiveCancelled: Boolean = false` |
| `app/.../BootstrapMain.kt` L336 / 339 | 历史采集两处订阅传 `receiveCancelled = true` |
| `app/.../web/OverviewWiring.kt` L156-160 | 统计/入库订阅传 `receiveCancelled = true` |
| `core/command-brigadier/.../MessageDispatcher.kt` L41 | 命令分发订阅传 `receiveCancelled = true` |
| `docs/event-system.md` | 新增「取消事件」章节（语义、适用范围、示例） |
| `docs/CHANGELOG.md` | 1.4.0 加一条 |

## 6. 测试清单

`SharedFlowEventBusTest` 新增：

1. `HIGHEST` 监听器 `cancel()` 后，`NORMAL` 监听器不被调用；
2. `receiveCancelled = true` 的监听器仍被调用（且按优先级顺序）；
3. 不取消时行为与现在逐条一致（把现有用例跑一遍即回归）；
4. 取消后，同优先级后续监听器同样被跳过；更早的监听器已执行不回滚；
5. 监听器抛异常 + 取消的组合：异常仍走 `PluginErrorEvent`，后续照规则跳过；
6. `copy()` 出来的事件取消状态为 `false`（锁死语义）；
7. 同一条消息两次 `publish` 互不影响（实例级状态）。

`plugin-api` 侧：`on<T>(receiveCancelled = true)` 能收到已取消事件、默认 `false` 收不到。

## 7. 兼容性

- **源码兼容**：全默认参数，现有插件代码不改也能编；
- **二进制兼容**：`EventBus.subscribe` 旧三参签名仍在；`on<T>` 是 inline，旧插件字节码里已内联旧调用——旧三参 `subscribe` 也在，故旧插件 jar 直接可用；
- **data class 语义**：取消状态不进主构造，`equals/copy` 不受影响；
- 版本号仍为 `1.4.0`（未发版），改完重新 `publishToMavenLocal` 并重打 `assembleRuntime`；
  部署时只需替换 `framework/xkbot-core-api`、`xkbot-core-impl`、`xkbot-plugin-api`、`xkbot-web-console`、
  `xkbot-app` 这几个 jar —— **建议仍按整目录替换**（见部署文档）。

## 8. 风险与替代方案

- **滥用风险**：任何插件 `HIGHEST` 一取消，别的插件就收不到。建议在 `EventBus` 调试日志（`logger.debug`）里打出取消者类型；不做权限限制（事件是进程内 API）。
- **替代 A（弱版）**：只加 `isCancelled` 字段、不停分发，由各插件自己判断 —— 兼容但不强制，AI 插件要改。
- **替代 B（不改框架）**：`ServiceRegistry` 注册「认领服务」，AI 插件调用前查询 —— 要 AI 插件配合，且是两套约定，不推荐。
- **命名**：`CancellableEvent` / `cancel()` 对齐 Bukkit 习惯；如嫌语义模糊可叫 `HandledEvent` + `markHandled()`。

## 9. 工作量

约 1 人天：API 改动 + 总线逻辑 + 8 处订阅点 + 测试 + 文档 + 重打包。
