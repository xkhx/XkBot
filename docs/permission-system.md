# XkBot 权限系统

## 架构概览

XkBot 权限系统采用 SPI（Service Provider Interface）架构，核心由以下组件构成：

```
┌─────────────────────────────────────────────────────┐
│  命令层 (CommandSource.hasPermission)                │
├─────────────────────────────────────────────────────┤
│  PermissionService（高层服务，组合 Provider + Registry）│
├─────────────────────────────────────────────────────┤
│  PermissionManager（注册中心，管理 Provider 生命周期）  │
├──────────────────┬──────────────────────────────────┤
│  NoopProvider    │  LuckPermsPermissionProvider      │
│  (内置兜底)       │  (生产实现)                        │
└──────────────────┴──────────────────────────────────┘
```

### 核心接口

| 接口 | 职责 |
|------|------|
| `PermissionProvider` | SPI 接口，定义 `check` / `setNode` / `supports` 等方法 |
| `PermissionService` | 业务层高层服务，组合 Provider 查询结果与 Registry 默认值兜底 |
| `PermissionManager` | Provider 注册中心，负责发现、激活、切换 Provider |
| `PermissionRegistry` | 权限节点元信息注册表，记录节点描述与默认值 |

### 判定流程

1. 命令系统调用 `PermissionService.hasPermission(subject, node, ctx)`
2. Service 委托当前活跃的 `PermissionProvider.check(subject, node, ctx)`
3. Provider 返回三态值 `Tristate`：
   - `TRUE` → 允许
   - `FALSE` → 拒绝
   - `UNDEFINED` → 未设置，回退到 `PermissionRegistry` 中声明的 `defaultValue`

## 权限节点命名规范

权限节点使用 **点分层级** 命名，遵循以下约定：

```
<命名空间>.<功能>.<子功能>
```

- 框架内置节点以 `xkbot.` 开头
- 插件节点以插件 ID 或自定义前缀开头（如 `samples.echo.ping`）
- 冷却豁免节点使用 `cooldown.bypass.<name>` 格式
- 通配符 `*` 仅在特定场景使用（如 `cooldown.bypass.*` 匹配所有匿名冷却规则）

示例：

| 节点 | 含义 |
|------|------|
| `xkbot.plugin` | 允许使用 `/plugin` 命令 |
| `xkbot.lp` | 允许使用 `/lp` 命令 |
| `xkbot.web.admin` | 允许使用 `/web` 命令管理 IP 白名单 |
| `cooldown.bypass.ping` | 豁免名为 `ping` 的冷却规则 |
| `cooldown.bypass.*` | 豁免所有匿名冷却规则 |
| `samples.echo.ping` | 允许使用 echo 插件的 `/ping` 命令 |
| `samples.echo.say` | 允许使用 `/echo say` 子命令 |
| `samples.echo.admin` | 允许使用 `/echo reload` 管理命令 |

## 在命令中使用权限

### 基本用法

在命令 DSL 中通过 `requires { hasPermission("node") }` 声明权限要求：

```kotlin
commands("ping") {
    requires { hasPermission("myplugin.ping") }
    executes { src ->
        src.reply("pong")
        SINGLE_SUCCESS
    }
}
```

### 子命令级权限

可以在子命令树的不同层级分别设置权限：

```kotlin
commands("echo") {
    // /echo — 无权限要求
    executes { src -> src.reply("hello"); SINGLE_SUCCESS }

    literal("say") {
        requires { hasPermission("samples.echo.say") }
        argument("message", StringArgumentType.greedyString()) {
            executes { ctx ->
                val msg = StringArgumentType.getString(ctx, "message")
                ctx.source.reply(msg)
                SINGLE_SUCCESS
            }
        }
    }

    literal("reload") {
        requires { hasPermission("samples.echo.admin") }
        executes { src -> src.reply("已重载"); SINGLE_SUCCESS }
    }
}
```

### 声明权限默认值

插件可通过 `PermissionRegistry` 注册权限节点的元信息与默认值。当 Provider 返回 `UNDEFINED` 时，框架使用声明的 `defaultValue` 兜底：

```kotlin
// 在插件 onEnable 中注册
permissionRegistry.register(
    PermissionDeclaration(
        node = "myplugin.use",
        description = "允许使用 myplugin 基础功能",
        defaultValue = true,  // 默认所有人可用
    )
)
```

### ConsoleCommandSource

控制台命令源（`ConsoleCommandSource`）的 `hasPermission` 始终返回 `true`，无需额外配置。

## 上下文系统（ContextSet）

`ContextSet` 是 LuckPerms 风格的键值对集合，用于限定权限节点的生效范围。

### 自动派生的上下文

`MessageCommandSource` 会根据消息事件自动派生 `defaultContext`：

| 上下文键 | 值 | 说明 |
|----------|-----|------|
| `bot` | Bot 账号 ID（如 `"999"`） | 标识消息来自哪个 Bot |
| `channel` | `"group"` / `"private"` / `"console"` | 消息渠道类型 |
| `qq-group` | 群号（如 `"12345"`） | 仅群消息时存在 |

### 上下文合并规则

调用 `hasPermission(node, ctx)` 时，显式传入的 `ctx` 会与 `defaultContext` 合并：
- 相同 key 时，用户传入的值覆盖默认值
- 不同 key 取并集

```kotlin
// 默认上下文已包含 bot=999, channel=group, qq-group=12345
// 显式传入会覆盖 channel，并添加 custom
source.hasPermission(
    "some.node",
    ContextSet.EMPTY.with("channel", "override").with("custom", "x")
)
// 最终查询上下文: bot=999, channel=override, qq-group=12345, custom=x
```

### 在 LuckPerms 中配置带上下文的权限

```
/lp user <qq> permission set some.node true channel=group
/lp user <qq> permission set some.node true qq-group=12345
```

这样可以实现"某权限仅在特定群生效"等精细控制。

## LuckPerms 集成

XkBot 使用 LuckPerms 作为生产环境的权限后端，通过 `LuckPermsPermissionProvider` 实现。

### 能力支持

| 能力 | 状态 |
|------|------|
| `GROUPS` | ✅ 支持（LP runtime attach 后） |
| `INHERITANCE` | ✅ 支持 |
| `CONTEXTS` | ✅ 支持 |
| `META` | ❌ 尚未桥接 |
| `TEMPORARY_NODES` | ❌ 尚未暴露 |
| `TRACKS` | ❌ 尚未包装 |
| `WEB_EDITOR` | ❌ 尚未挂入 |

### 事件桥接

LP 的 `NodeAddEvent` / `NodeRemoveEvent` / `NodeClearEvent` 会自动桥接到框架 `EventBus`，发布为 `LuckPermsNodeMutateEvent`。插件可订阅该事件而无需直接依赖 LP API：

```kotlin
eventBus.subscribe<LuckPermsNodeMutateEvent> { event ->
    logger.info("权限变更: ${event.changeKind} target=${event.targetIdentifier}")
}
```

### 安装与配置

详细的 LuckPerms 环境搭建步骤请参阅 [LuckPerms 接入指南](luckperms-setup.md)。

简要流程：

1. 初始化 submodule 并运行 setup 脚本发布 LP 到本地 Maven
2. 在 `config.conf` 中设置 `permission.provider = luckperms`
3. 首次启动时 LP 会自动下载传递依赖到 `data/luckperms/libs/`

配置切换：

```hocon
permission {
    provider = luckperms   # 生产环境
    # provider = noop      # 开发/测试环境
}
```

## 内置权限节点列表

| 节点 | 默认值 | 说明 |
|------|--------|------|
| `xkbot.plugin` | — | 允许使用 `/plugin` 命令（list / load / unload / reload） |
| `xkbot.lp` | — | 允许使用 `/lp` 命令（LuckPerms 管理） |
| `xkbot.web.admin` | — | 允许使用 `/web` 命令管理 Web 控制台 IP 白名单（allow / list / remove；仅控制台与私聊，群聊禁用） |
| `cooldown.bypass.<name>` | — | 豁免指定具名冷却规则 |
| `cooldown.bypass.*` | — | 豁免所有匿名冷却规则（name 以 `anon-` 开头的规则） |

> 插件自行注册的权限节点不在此列出。可通过 `PermissionRegistry.all()` 在运行时查询所有已注册节点。

## Noop Provider 行为

当 `permission.provider = noop` 或 LuckPerms attach 失败时，框架回退到内置的 `NoopPermissionProvider`：

| 操作 | 行为 |
|------|------|
| `check(subject, node, ctx)` | 始终返回 `Tristate.UNDEFINED` |
| `setNode(...)` | 抛出 `UnsupportedOperationException` |
| `supports(任何能力)` | 返回 `false` |

**实际效果**：所有权限判定完全依赖 `PermissionRegistry` 中声明的 `defaultValue`：
- 声明了 `defaultValue = true` 的节点 → 所有人可用
- 声明了 `defaultValue = false` 或未声明的节点 → 所有人不可用
- 无法通过命令动态授权/撤权

启动时框架会输出警告日志：

```
[WARN] 权限提供者为 noop: 所有需要权限的命令仅依据声明的默认值生效，
且无法 setPermission；生产环境请把 permission.provider 切换到 luckperms 或注册自定义 provider
```

## 自定义 Provider

实现 `PermissionProvider` 接口并在插件 `onLoad` 阶段注册：

```kotlin
class MyPermissionProvider : PermissionProvider {
    override val id = "my-provider"
    override val displayName = "My Custom Provider"

    override suspend fun start(env: ProviderEnv) {
        // 初始化存储连接等
    }

    override suspend fun stop() {
        // 清理资源
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate {
        // 自定义查询逻辑
        return Tristate.UNDEFINED
    }

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        // 自定义写入逻辑
    }
}

// 注册
permissionManager.register(MyPermissionProvider())
```

然后在配置中激活：

```hocon
permission {
    provider = my-provider
}
```
