# XkBot 命令系统

XkBot 命令系统基于 Mojang Brigadier 构建，通过 Kotlin DSL 提供声明式的命令定义体验。本文档涵盖命令 DSL 的完整用法。

## 目录

- [基本用法](#基本用法)
- [参数类型](#参数类型)
- [Flag 可选参数](#flag-可选参数)
- [权限声明](#权限声明)
- [冷却声明](#冷却声明)
- [命令别名](#命令别名)
- [命令描述](#命令描述)
- [属性委托读取参数](#属性委托读取参数)
- [用户输入格式](#用户输入格式)
- [错误处理](#错误处理)

---

## 基本用法

使用 `commands()` 函数作为 DSL 入口，构建一棵命令树：

```kotlin
val node = commands("ping") {
    executes { source ->
        source.reply("pong")
        1 // 返回退出码，1 表示成功
    }
}
```

构建完成后通过 `CommandRegistry` 注册：

```kotlin
val handle = registry.register(node)
// 卸载时调用 handle.close() 即可从 dispatcher 中移除
```

### 子命令（literal）

使用 `literal()` 声明子命令节点：

```kotlin
val node = commands("group") {
    literal("add") {
        argument("name", word()) {
            executes { ctx ->
                val name: String = ctx.getArgument("name", String::class.java)
                ctx.source.reply("已添加: $name")
                1
            }
        }
    }
    literal("remove") {
        argument("name", word()) {
            executes { ctx ->
                val name: String = ctx.getArgument("name", String::class.java)
                ctx.source.reply("已移除: $name")
                1
            }
        }
    }
}
```

用户输入：`/group add 猫猫` 或 `/group remove 猫猫`

### 参数节点（argument）

使用 `argument()` 声明需要用户输入的参数：

```kotlin
commands("ban") {
    argument("target", user()) {
        argument("duration", duration()) {
            executes { ctx ->
                val target: QQUser by ctx
                val duration: Duration by ctx
                ctx.source.reply("已封禁 ${target.qq}，时长 $duration")
                1
            }
        }
    }
}
```

### executes 变体

| 方法 | 说明 |
|------|------|
| `executes { source -> ... }` | 任何来源均可执行（LiteralBuilder 中） |
| `executes { ctx -> ... }` | 任何来源均可执行（ArgBuilder 中，可读取参数） |
| `executesUser { source -> ... }` | 仅消息来源可执行，控制台执行时自动回复提示 |
| `executesConsole { source -> ... }` | 仅控制台可执行，用户执行时自动回复提示 |

---

## 参数类型

### 内置基础类型

| 函数 | 返回类型 | 说明 | 输入示例 |
|------|----------|------|----------|
| `word()` | `String` | 读取一个空格分隔的 token，支持中文等 Unicode 字符 | `你好`、`hello` |
| `greedyString()` | `String` | 贪婪读取剩余所有文本 | `这是一段很长的文字` |
| `integer(min, max)` | `Int` | 整数，可指定范围 | `42` |
| `long(min, max)` | `Long` | 长整数，适合 QQ 号/群号 | `123456789` |

### 消息段类型

| 函数 | 返回类型 | 说明 | 输入示例 |
|------|----------|------|----------|
| `user()` | `QQUser` | 解析 @某人 / `@数字` / 纯数字为用户 | `@123456`、直接 at 某人 |
| `group()` | `Long` | 解析纯数字群号 | `123456789` |
| `duration()` | `Duration` | 解析时长简写 | `5s`、`10m`、`2h`、`1d` |
| `messageRest()` | `Message` | 贪婪读取剩余内容（含图片、at 等消息段） | 任意消息内容 |
| `image()` | `MessageSegment.Image` | 解析图片段或图片 URL | 发送图片、`https://example.com/img.png` |

**注意**：`messageRest()` 必须放在命令树的最末端节点，后续不能再追加 argument 或 literal。

### 使用示例

```kotlin
commands("mute") {
    argument("target", user()) {
        argument("time", duration()) {
            executes { ctx ->
                val target: QQUser by ctx
                val time: java.time.Duration by ctx
                ctx.source.reply("已禁言 ${target.qq}，时长 ${time.seconds}s")
                1
            }
        }
    }
}
```

用户输入：`/mute @123456 10m` 或 `/mute @某人 2h`

---

## Flag 可选参数

Flag 是可选的命名参数，用户可以在命令的**任意位置**以 `-name value` 的形式传入。框架在执行前会预提取所有 flag token，不影响正常参数解析。

### 声明 Flag

在 `LiteralBuilder` 中使用 `flag()` 或 `booleanFlag()` 声明：

```kotlin
commands("xi") {
    // 带值 flag：用户输入 -g 123456
    flag("g", "指定群号")
    // 布尔 flag（开关）：用户输入 -f 即启用
    booleanFlag("f", "强制执行")

    literal("group") {
        literal("allow") {
            argument("name", word()) {
                executes { ctx ->
                    val name: String by ctx
                    val groupId: Long? = ctx.flagLong("g")
                    val force: Boolean = ctx.hasFlag("f")
                    ctx.source.reply("允许 $name, group=$groupId, force=$force")
                    1
                }
            }
        }
    }
}
```

### 读取 Flag

在 `executes {}` 中通过 `CommandContext` 扩展函数读取：

| 函数 | 返回类型 | 说明 |
|------|----------|------|
| `ctx.flag("name")` | `String?` | 读取 flag 值，未提供时返回 null |
| `ctx.flagLong("name")` | `Long?` | 读取并转为 Long，格式错误时返回 null |
| `ctx.flagInt("name")` | `Int?` | 读取并转为 Int，格式错误时返回 null |
| `ctx.hasFlag("name")` | `Boolean` | 检查 boolean flag 是否存在 |

### 用户输入语法

Flag 可以出现在命令参数的**末尾**或**中间**任意位置：

```
/xi group allow 猫猫 -g 123456
/xi group allow 猫猫 -g 123456 -f
/xi -f group allow 猫猫 -g 123456
```

- 带值 flag：`-name value`（name 和 value 之间用空格分隔）
- 布尔 flag：`-name`（仅出现即为 true）

**边界规则**：

- **仅识别已声明的 flag**：未声明的 `-X` 视为普通 token 保留，不会被误吞。例如声明了 `flag("size")` 但用户输入 `-5`、`-foo`，这些会原样进入 prompt / argument，不影响业务文本。
- **flag 后面紧跟另一个已声明 flag** 时，前者不消费后者作为值（视为笔误）：`/draw -size -hd 猫` 会把 `-hd` 识别为 boolean flag，`-size` 因为没有合法值则保留为普通 token。
- **`/help` 会显示 flag**：`/help` 总览每行尾部会列出该命令声明的 flag，配 `[-name <描述>]` 格式；用户直接发 `/<命令名>`（不带子命令 / 参数）会展示该命令的子菜单，菜单开头汇总当前节点声明的 flag。

---

## 权限声明

使用 `requires {}` 声明命令的执行前置条件。lambda 接收 `CommandSource`，返回 `Boolean`：

```kotlin
commands("admin") {
    requires { hasPermission("xkbot.admin") }

    literal("reload") {
        executes { source ->
            source.reply("已重载配置")
            1
        }
    }
}
```

`hasPermission()` 是 `CommandSource` 上的挂起函数，会查询权限服务（如 LuckPerms）。控制台来源永远返回 `true`。

### 限制命令源类型

```kotlin
commands("status") {
    // 仅用户可见（控制台在 /help 中看不到）
    requireUser()
    executes { source -> ... }
}

commands("stop") {
    // 仅控制台可见
    requireConsole()
    executes { source -> ... }
}
```

`requires {}` 可以嵌套在任意层级（根节点、子命令、参数节点），不满足条件时该节点对用户不可见，输入时会得到"未知命令"的效果。

---

## 冷却声明

冷却系统支持多维度、多桶串行判定。父子节点的冷却规则会**叠加**：执行命令时框架从根到叶收集所有规则，统一 predict-then-commit。

### 节点级内联冷却

```kotlin
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes

commands("sign") {
    cooldown {
        // 每个用户 60 秒冷却
        user(60.seconds)
        // 每个群 10 秒冷却（私聊场景自动跳过）
        group(10.seconds)
        // 命中冷却时的回调
        onCooling { rule, remainMillis ->
            source.reply("冷却中，还需等待 ${remainMillis / 1000} 秒")
        }
    }
    executes { source ->
        source.reply("签到成功！")
        1
    }
}
```

### 冷却作用域

| 作用域 | 函数 | key 维度 | 说明 |
|--------|------|----------|------|
| USER | `user(duration)` | `(name, botId, userId)` | 防个人疲劳触发 |
| GROUP | `group(duration)` | `(name, botId, groupId)` | 防群内刷屏；私聊自动跳过 |
| GLOBAL | `global(duration)` | `(name)` | 跨 bot 跨群的总闸门 |
| BOT | `bot(duration)` | `(name, botId)` | 多 Bot 场景下单账号节流 |
| CUSTOM | `key(duration) { ... }` | 自定义 | 兜底，返回 null 表示跳过 |

每个作用域函数还支持以下可选参数：

```kotlin
cooldown {
    user(
        duration = 30.seconds,
        capacity = 3,                          // 窗口内允许 3 次
        strategy = CooldownStrategy.TOKEN_BUCKET, // 令牌桶策略
        persistent = false,                    // 是否持久化（仅 FIXED_WINDOW 支持）
        name = "sign-user",                    // 规则名，用于配置覆盖和 bypass 权限
    )
}
```

### 冷却策略

| 策略 | 说明 |
|------|------|
| `FIXED_WINDOW` | 固定窗口，窗口结束时整体重置（默认，唯一支持持久化） |
| `TOKEN_BUCKET` | 经典令牌桶，按 capacity/window 速率连续补充 |
| `SLIDING_WINDOW` | 滑动窗口，记录最近一段时间内的 acquire 时间戳 |

### 具名共享冷却

多个命令可以共享同一个冷却桶：

```kotlin
// 在插件初始化时创建共享冷却
val sharedCd = cooldown("draw-shared") {
    window = 30.seconds
    capacity = 1
    strategy = CooldownStrategy.FIXED_WINDOW
    onCooling { source, remainMillis ->
        source.reply("抽卡冷却中: ${remainMillis / 1000}s")
    }
}

// 多个命令挂载同一个冷却
commands("draw") {
    cooldown(sharedCd)
    executes { source -> ... }
}

commands("gacha") {
    cooldown(sharedCd)
    executes { source -> ... }
}
```

---

## 命令别名

在 `literal()` 中通过 `aliases` 参数声明别名：

```kotlin
commands("help") {
    literal("list", aliases = listOf("ls", "l")) {
        executes { source ->
            source.reply("命令列表...")
            1
        }
    }
}
```

用户输入 `/help list`、`/help ls`、`/help l` 效果相同。

别名会注册为独立的子节点，拥有与原命令完全相同的结构（包括冷却、权限等）。

---

## 命令描述

使用 `description()` 为命令设置描述文本，在 `/help` 中展示：

```kotlin
commands("ping") {
    description("测试机器人是否在线")
    executes { source ->
        source.reply("pong!")
        1
    }
}
```

在 `/help` 中显示为：`/ping - 测试机器人是否在线`

子命令也可以设置独立描述：

```kotlin
commands("config") {
    description("配置管理")
    literal("reload") {
        description("重载配置文件")
        executes { source -> ... }
    }
}
```

---

## 属性委托读取参数

在 `executes {}` 中可以使用 Kotlin 属性委托 `by ctx` 简洁地读取参数，**变量名必须与 argument 注册时的 name 一致**：

```kotlin
commands("ban") {
    argument("target", user()) {
        argument("reason", greedyString()) {
            executes { ctx ->
                // 属性委托：变量名 = argument name
                val target: QQUser by ctx
                val reason: String by ctx
                ctx.source.reply("已封禁 ${target.qq}，原因: $reason")
                1
            }
        }
    }
}
```

### 支持的委托类型

| 类型 | 说明 |
|------|------|
| `QQUser` | 自动回查占位符，还原为真实用户 |
| `MessageSegment.Image` | 自动回查占位符，还原为真实图片段 |
| `Message` | 自动回查占位符，还原消息中的所有段 |
| `String`、`Int`、`Long`、`Duration` 等 | 直接从 Brigadier context 读取 |

### 手动读取（不使用委托）

对于需要回查占位符的类型，也可以使用专用扩展函数：

```kotlin
executes { ctx ->
    val target = ctx.userArg("target")       // QQUser
    val msg = ctx.messageArg("content")      // Message
    val img = ctx.imageArg("pic")            // MessageSegment.Image
    // 普通类型
    val name = ctx.getArgument("name", String::class.java)
    ...
}
```

---

## 用户输入格式

### 基本格式

```
/命令名 子命令 参数1 参数2 -flag值 flagValue
```

- 命令名和子命令是固定的字面量
- 参数按空格分隔（`greedyString()` 和 `messageRest()` 除外，它们会吞掉剩余所有内容）
- Flag 以 `-` 前缀标识，可出现在任意位置

### 各参数类型的输入格式

| 类型 | 格式 | 示例 |
|------|------|------|
| `word()` | 任意非空格字符序列 | `hello`、`你好` |
| `greedyString()` | 剩余所有文本 | `这是一段话 包含空格` |
| `integer()` | 整数 | `42`、`-1` |
| `long()` | 长整数 | `9876543210` |
| `user()` | `@QQ号` / 纯数字 / at 消息段 | `@123456`、`123456`、直接 at |
| `group()` | 纯数字群号 | `123456789` |
| `duration()` | 数字+单位后缀 | `5s`、`10m`、`2h`、`1d` |
| `messageRest()` | 剩余所有内容（含富文本段） | 文字、图片、at 混合 |
| `image()` | 图片消息段 / URL | 发送图片、`https://...` |

### 时长单位

| 后缀 | 含义 |
|------|------|
| `s` | 秒 |
| `m` | 分钟 |
| `h` | 小时 |
| `d` | 天 |

---

## 错误处理

### 解析错误

当用户输入不符合参数类型要求时，Brigadier 会抛出 `CommandSyntaxException`，框架将其包装为 `ExecuteResult.Failed`。各参数类型的错误提示：

| 类型 | 错误提示 |
|------|----------|
| `user()` | "无效的用户标识，需要 @数字 / 数字 或 @某人 段" |
| `group()` | "无效的群号，需要纯数字" |
| `duration()` | "无效的时长，需要形如 5s / 10m / 2h / 1d" |
| `image()` | "需要一张图片" |
| `word()` | "需要一个参数" |
| `integer()` / `long()` | Brigadier 内置的数字范围错误 |

### 执行结果

`CommandRegistry.execute()` 返回 `ExecuteResult` 密封接口：

| 结果 | 说明 |
|------|------|
| `Executed(exitCode)` | 命令成功执行 |
| `NotMatched` | 输入无法匹配到任何已注册命令，调用方通常静默忽略 |
| `Cooling(remainMillis)` | 命中冷却，实现层已触发回执 |
| `Failed(cause)` | 命令执行抛异常或语法解析异常 |

### 权限不足

当 `requires {}` 返回 `false` 时，该命令节点对用户不可见。Brigadier 会将其视为"命令不存在"，用户不会收到"权限不足"的明确提示（这是 Brigadier 的设计行为）。如需显式提示，可在 `executes {}` 内手动检查权限：

```kotlin
executes { ctx ->
    if (!ctx.source.hasPermission("some.perm")) {
        ctx.source.reply("权限不足")
        return@executes 0
    }
    // ...
    1
}
```

### 冷却拒绝

命中冷却时的行为：

1. 如果设置了 `onCooling` 回调，框架调用该回调（仅调用一次，选剩余时间最长的桶）
2. 如果未设置 `onCooling`，框架输出兜底文本
3. 所有桶均不消费（predict-then-commit 语义：任一桶拒绝则全部回滚）
