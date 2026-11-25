# XkBot 权限系统（xkperm）

XkBot 内置权限系统 `xkperm`：数据存在框架自己的数据库里（H2），判定走纯函数 Resolver，
管理入口是 `/perm` 命令与 Web 控制台权限页。LuckPerms 已在 1.3.x 移除，老的
`LuckPermsBridgeEvent` 等 public 类型仍以 `@Deprecated` 保留，避免老插件加载失败。

## 架构

```
┌───────────────────────────────────────────────────────────────┐
│ 命令 / 插件 / Web：hasPermission(subject, node, ctx = ContextSet) │
├───────────────────────────────────────────────────────────────┤
│ PermissionService（组合 Provider 结果与 Registry 声明的默认值）    │
├───────────────────────────────────────────────────────────────┤
│ PermissionManager（注册 + 激活 Provider；本期只有 xkperm / noop）  │
├───────────────────────┬───────────────────────────────────────┤
│ XkPermProvider        │ NoopPermissionProvider                │
│ 快照 + 缓存 + 管理能力  │ 永远 UNDEFINED（只看默认值，不可写）      │
└───────────────────────┴───────────────────────────────────────┘
```

| 接口 | 职责 |
|------|------|
| `PermissionProvider` | SPI：`check` / `setNode` / `admin()` / `logTag` 等 |
| `PermissionAdmin` | 写操作与解释：节点、组、继承、成员、`explain` |
| `PermissionService` | 业务层：判定 + `PermissionRegistry` 默认值兜底 |
| `PermissionManager` | Provider 注册、激活、切换 |
| `PermissionRegistry` | 节点元信息（描述 + `defaultValue`），插件声明节点时写入 |

## 概念

- **Holder**：`Holder.User(qq)` 或 `Holder.Group(名字)`。
- **Scope**：`PermScope.Global`（存 `0`）或 `PermScope.QqGroup(群号)`。**没有其他上下文键**——
  群身份（群主/管理/成员）不是 scope，而是内置身份组，见下。
- **内置组**：启动时自动创建、`builtin = true`，不可删除、不能当父组：
  - `default` — L7/L8 的默认组，对所有人生效
  - `qq.owner` / `qq.admin` / `qq.member` — 按群身份自动展开，继承方向是
    「群主 ⊃ 管理 ⊃ 成员」：给 `qq.member` 配的节点对群管理、群主同样生效，
    反过来不成立（这是内置规则，不依赖继承表数据）。
- **继承**：组 → 组只能是全局的；用户 → 组可以全局或本群。成环会被拒绝。
- **通配**：`fun.*` 匹配 `fun.a`、`fun.a.b`；`*` 匹配一切。
- **超级管理员**：配置 `permission.superusers` 里的 QQ 号，判定直接返回允许（不查库、不看 scope）。

## 判定顺序

从上到下，某一层得出结果立即返回；同层内比较规则是
**继承距离 → 模式具体度 → 组权重 → 并列时 FALSE 胜**。

| 层 | 说明 |
|---|---|
| L1 | 用户在本群的节点 |
| L2 | 用户在全局的节点 |
| L3 | 用户加入的组（含继承闭包）在本群的节点 |
| L4 | 用户加入的组在全局的节点 |
| L5 | 群身份组（`qq.owner` / `qq.admin` / `qq.member`）在本群的节点 |
| L6 | 同上，全局 |
| L7 | `default` 组在本群的节点 |
| L8 | `default` 组在全局的节点 |

都没命中 → `UNDEFINED` → 用插件声明的 `defaultValue`（没声明就是拒绝）。

### 三个例子

1. **`/perm user @小明 set fun.dice false -here`（群 123）**
   → 小明在群 123 掷骰被拒；他在别的群、私聊都仍然走 L2/L4/…，不受影响。

2. **`/perm group qq.admin set fun.mute true`**
   → 所有群的群管理可用 `fun.mute`，普通成员不行（L5 命中）。

3. **`/perm group default set samples.echo.ping false -here`（群 123）**
   → 群 123 里没人能 `/ping`（L7 命中），除非某人/某组在更靠前的层显式 `true`。

判定解释（哪个层、哪个持有者、命中哪个模式、经由哪条继承路径）用
`/perm check <节点> [目标] [-here|-g 群号]` 或 Web 权限页的「判定测试」面板查看。

## 命令

`/perm` 统一替代旧的 `/lp` 与 `/perms`：

```
/perm                                       帮助
/perm check <节点> [目标] [-here|-g 群号]     解释判定（目标缺省 = 自己）
/perm nodes [前缀]                           列出插件声明的节点

/perm user <目标> info [-here|-g 群号]
/perm user <目标> set <节点> [true|false] [-here|-g 群号] [-t 时长]
/perm user <目标> unset <节点> [-here|-g 群号]
/perm user <目标> parent add|remove <组> [-here|-g 群号] [-t 时长]

/perm group list
/perm group <组> info | <组> create [显示名] | <组> delete
/perm group <组> set|unset <节点> [true|false] [-here|-g 群号] [-t 时长]
/perm group <组> parent add|remove <父组> [-t 时长]
/perm group <组> weight <整数>
```

- `-here` = 当前群（私聊/控制台不可用，会提示改用 `-g`）；`-g <群号>` = 指定群；都不给 = 全局；
  两个同时给会报错。`-t` 支持 `30s` / `10m` / `2h` / `7d` / `1h30m`，到期自动失效。
- 权限：`xkbot.perm.view`（check / nodes / info / group list）与 `xkbot.perm.manage`（其余写操作），
  默认都拒绝；控制台与超级管理员天然通过。`manage` 等同于管理员，**不做「不能给自己提权」限制**。

## 配置

```hocon
xkbot {
  permission {
    provider = "xkperm"        # 可选 "noop"
    superusers = [10001, 10002]
    insufficient-message = "权限不足。"
  }
}
```

- 老配置写 `provider = "luckperms"` 时按 `xkperm` 处理并打一条警告——数据不会自动迁移，
  需要在新系统里重新授权（旧的 LP 数据目录可以手动删掉）。
- `provider = "noop"`：所有判定只按插件声明的默认值，且无法写入/管理。

## 存储

三张表（`xkperm_group` / `xkperm_node` / `xkperm_parent`），启动时 `SchemaUtils.create` 建表。
**只建不改**：以后加列必须走 Flyway 迁移，不要改现有列定义。

Provider 的运行方式：读走不可变快照（无锁）+ 判定缓存（约 1 万条）；写用互斥锁串行 →
写库 → 重建快照 → 清缓存 → 广播 `PermissionChangedEvent`。过期授权由两张保险处理
（快照到期时刻触发重建 + Resolver 内部再判一次），另有 janitor 每 10 分钟清理过期行。

## 插件开发者须知

- `event.hasPermission(node)` 现在带群作用域与群身份：群消息里自动带 `qq-group` 与 `qq-role`，
  私聊只有 `channel=private`。以前插件侧一律按 `UserSubject(senderId)` 且上下文为空的问题已修。
- **群身份兜底**：网关没下发 `sender.role` 时，框架会调一次 `getGroupMemberInfo` 补上身份，
  结果按 (bot, 群, 用户) 缓存 10 分钟；查不到时缓存 1 分钟再重试。所以 `qq.owner` / `qq.admin`
  身份组不依赖具体 OneBot 实现是否带这个字段。需要「不查接口」的场景用
  `event.permissionSubject()`（只用事件自带身份），需要兜底用 `event.resolvedPermissionSubject()`。
- 想声明节点（出现在 `/perm nodes` 与 Web 列表里）：在 `xkbot-plugin.json` 的 `permissions`
  数组里写 `{ "node": "samples.echo.ping", "description": "允许 /ping", "default": false }`，
  加载时自动注册进 `PermissionRegistry`；没声明的节点 `UNDEFINED` 时按拒绝处理。

- 想在权限变更时做缓存失效：订阅 `PermissionChangedEvent`。
- `LuckPermsBridgeEvent` / `LuckPermsNodeMutateEvent` 仅为二进制兼容保留，**不会再被发布**。

## Web 控制台

权限页（`/permissions`）提供：按 QQ 查询节点与继承、添加上下文（全局/指定群）与有效期的节点、
组的增删改与权重、继承关系图、以及「判定测试」面板。接口见
[web-ui-v2/API-CONTRACT.md](web-ui-v2/API-CONTRACT.md) 的「权限扩展」一节。
