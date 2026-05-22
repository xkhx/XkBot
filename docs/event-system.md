# XkBot 事件系统

XkBot 采用基于优先级排序的事件总线（`EventBus`）实现插件间解耦通信。所有事件在调用 `publish` 的协程中按优先级串行分发，单个监听器异常不会影响后续监听器执行。

## 事件总线接口

```kotlin
public interface EventBus {
    fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority = EventPriority.NORMAL,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration

    suspend fun publish(event: Event)
}
```

返回的 `ListenerRegistration` 可调用 `unregister()` 取消订阅。

## 事件优先级

| 优先级 | 枚举值 | order 值 | 说明 |
|--------|--------|----------|------|
| 最高 | `HIGHEST` | -200 | 最先执行 |
| 高 | `HIGH` | -100 | |
| 普通 | `NORMAL` | 0 | 默认值 |
| 低 | `LOW` | 100 | |
| 最低 | `LOWEST` | 200 | 最后执行 |

同优先级的监听器按注册顺序执行。

## 可订阅事件一览

### 消息事件（MessageEvent）

所有消息事件继承 `MessageEvent`，提供 `reply()`、`replyForward()` 便捷方法。

| 事件类 | 说明 | 关键字段 |
|--------|------|----------|
| `GroupMessageEvent` | 群消息 | `groupId`, `senderId`, `senderNickname`, `message`, `messageId` |
| `PrivateMessageEvent` | 私聊消息 | `senderId`, `senderNickname`, `message`, `messageId` |

### 通知事件（NoticeEvent）

对应 OneBot v11 `post_type=notice`。未知子类型落入 `UNKNOWN`，不抛异常。

| 事件类 | 说明 | 关键字段 |
|--------|------|----------|
| `GroupIncreaseEvent` | 群成员增加（入群） | `groupId`, `userId`, `operatorId`, `subType`（APPROVE/INVITE） |
| `GroupDecreaseEvent` | 群成员减少（退群/被踢） | `groupId`, `userId`, `operatorId`, `subType`（LEAVE/KICK/KICK_ME） |
| `GroupMessageRecallEvent` | 群消息撤回 | `groupId`, `userId`, `operatorId`, `messageId` |
| `PrivateMessageRecallEvent` | 私聊消息撤回 | `userId`, `messageId` |
| `GroupMuteEvent` | 群禁言/解禁 | `groupId`, `userId`（0=全员）, `operatorId`, `durationSeconds`（0=解禁） |
| `GroupAdminChangeEvent` | 群管理员变动 | `groupId`, `userId`, `subType`（SET/UNSET） |

### 请求事件（RequestEvent）

提供 `accept()` / `reject()` 方法直接处理请求，无需关心底层 OneBot 动作名。

| 事件类 | 说明 | 关键字段 |
|--------|------|----------|
| `FriendRequestEvent` | 加好友请求 | `userId`, `comment`, `flag` |
| `GroupRequestEvent` | 加群请求/邀请 | `groupId`, `userId`, `subType`（ADD/INVITE）, `comment`, `flag` |

### 元事件（MetaEvent）

| 事件类 | 说明 | 关键字段 |
|--------|------|----------|
| `BotLifecycleEvent` | Bot 连接生命周期 | `subType`（ENABLE/DISABLE/CONNECT） |

> 注：OneBot 心跳事件（`heartbeat`）由协议层 fast-path 丢弃，不发布到 EventBus。

### 框架事件

| 事件类 | 说明 | 关键字段 |
|--------|------|----------|
| `PluginErrorEvent` | 插件抛出未处理异常 | `pluginId`, `cause` |
| `CooldownPassEvent` | 命令冷却 predict 通过 | `ruleName`, `scope`, `botId`, `command` |
| `CooldownHitEvent` | 命令冷却 predict 命中拒绝 | `ruleName`, `scope`, `botId`, `command`, `remainMillis` |

## 订阅示例

### 在插件中使用 `on<T>` 便捷方法

```kotlin
class MyPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        // 使用 reified 泛型便捷订阅
        on<GroupMessageEvent> { event ->
            if ("你好" in event.message.contentToString()) {
                event.reply("你好！")
            }
        }

        // 指定优先级
        on<GroupMessageEvent>(EventPriority.HIGH) { event ->
            logger.info("收到群消息: ${event.message.contentToString()}")
        }
    }
}
```

### 直接使用 EventBus

```kotlin
val bus: EventBus = context.eventBus

// reified 泛型方式
val reg = bus.subscribe<PrivateMessageEvent>(EventPriority.LOW) { event ->
    println("私聊: ${event.senderId} -> ${event.message.contentToString()}")
}

// 取消订阅
reg.unregister()
```

### 处理请求事件

```kotlin
on<FriendRequestEvent> { event ->
    // 自动同意好友请求
    event.accept()
}

on<GroupRequestEvent> { event ->
    if (event.subType == GroupRequestEvent.SubType.INVITE) {
        event.accept()
    } else {
        event.reject("暂不接受主动加群")
    }
}
```

### 监听冷却埋点

```kotlin
on<CooldownHitEvent> { event ->
    logger.info("命令 ${event.command} 被冷却拦截，剩余 ${event.remainMillis}ms")
}
```

## 异常隔离机制

EventBus 实现（`SharedFlowEventBus`）对每个监听器的调用进行 try-catch 隔离：

1. 单个监听器抛出异常时，**不会中断**后续监听器的执行。
2. 异常会通过 `logger.error` 记录日志，包含事件类型和监听器优先级信息。
3. 如果抛异常的事件本身不是 `PluginErrorEvent`，框架会额外发布一个 `PluginErrorEvent`，供监控插件订阅。
4. 为防止级联错误，`PluginErrorEvent` 的监听器再次抛异常时不会再发布新的 `PluginErrorEvent`。

```
publish(event)
  └─ for each listener (按优先级排序):
       try { listener(event) }
       catch (t) {
           logger.error(...)
           if (event !is PluginErrorEvent) {
               publish(PluginErrorEvent(pluginId="<listener>", cause=t))
           }
       }
```

这种设计确保了：
- 插件之间互不影响，一个插件的 bug 不会导致其他插件收不到事件
- 所有异常都有迹可循（日志 + PluginErrorEvent）
- 不会出现无限递归发布错误事件的情况
