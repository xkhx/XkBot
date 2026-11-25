# XkPerm 实施规划（替换 LuckPerms）

> 状态：**已实施**（P0–P8；唯一例外是 `vendor/luckperms-upstream` 子模块的移除需要手动执行 git 命令）。
> 本文档写给接手实现的会话，目标是不需要再回头问设计问题。
> 范围：用内置的 `xkperm` 权限 Provider 替换 `:permission-luckperms`，并清除仓库里所有 LuckPerms 相关代码、构建、配置、文档。
> 插件侧的 `requires { hasPermission(...) }`、`xkbot-plugin.json` 的 `permissions` 声明、`PermissionService` 调用方式**保持不变**。

---

## 0. 给实现会话的约定（先读）

1. **行号会漂移**。文中给出的行号来自 2026-11-25 的 `b8b2481`，动手前先用 Grep / StructView 重新定位，别直接按行号改。
2. **代码风格跟随仓库**：所有公开声明写 `public`（仓库开启了 explicit API 风格）；KDoc 用中文；Exposed 用 v1 包名 `org.jetbrains.exposed.v1.*`；写法参照 `core/storage-impl/src/main/kotlin/top/zoyn/xkbot/storage/ExposedQqIdStore.kt`（`suspendTransaction` + `Dispatchers.IO`，`SchemaUtils.create` 建表）。
3. **建表方式**：仓库约定是「DDL 由 Exposed `SchemaUtils.create` 维护，Flyway 只用于跨版本 ALTER」，xkperm 也按这个来，**不要**新增 Flyway 脚本。
4. **不要擅自提交**。每个阶段完成后汇报；用户同意后再 commit，提交信息沿用仓库风格（`feat:` / `chore:` / `fix:` + 中文）。
5. 构建命令在 Git Bash 下执行：`./gradlew ...`。只动后端时可加 `-PskipUi=true`。
6. 每个阶段都有「完成标准」，达不到就停在该阶段，报告原因。
7. **开工前先跑一次** `./gradlew build -PskipUi=true`，记下已有的失败测试，避免后面误判为自己引入的问题。

---

## 1. 已确定的决策

| # | 决策 | 结论 |
|---|---|---|
| Q1 | 判定优先级 | **持有者层级优先**：用户自身 > 用户加入的组 > QQ 身份组 > `default`；同一持有者内「本群作用域 > 全局作用域」；同层内「继承距离近 > 节点更具体 > 组权重高」，仍冲突则 **FALSE 胜** |
| Q2 | 群主自治（`manage.local`） | **不做** |
| Q3 | LuckPerms 数据迁移 | **不做**，用户手动重新授权；旧数据目录不自动删除 |
| Q4 | 按 Bot 账号区分作用域 | **不做**，`bot` 上下文键被忽略 |
| Q5 | 名称 | Provider id = `xkperm`，日志标签 `XkPerm`，模块 `:core:permission-xkperm`，包 `top.zoyn.xkbot.permission.xkperm` |

---

## 2. 概念模型

### 2.1 持有者（Holder）
- `User(qq: Long)`
- `Group(name: String)`：组名规则 `^[a-z0-9_][a-z0-9_.-]{0,63}$`，统一转小写。保留名：`list`（与命令字面量冲突）；`qq.` 前缀只允许内置组使用。

### 2.2 作用域（Scope）
- `Global`：存储为 `0`
- `QqGroup(groupId)`：存储为群号（> 0）
- 私聊只看 `Global`。QQ 官方 Bot 的映射群号（`GROUP_ID_BASE` 起）同样是正数，直接可用。

### 2.3 内置组（启动时自动创建，`builtin = true`，不可删除）

| 组 | 谁自动属于 | 说明 |
|---|---|---|
| `default` | 所有人 | 永远参与判定（最低层） |
| `qq.member` | 群消息中的普通成员 | 仅在群上下文中生效 |
| `qq.admin` | 群管理员 | 同上 |
| `qq.owner` | 群主 | 同上 |

- **身份展开是内置规则，不靠继承数据**：群主 → `[qq.owner(距离0), qq.admin(1), qq.member(2)]`；管理员 → `[qq.admin(0), qq.member(1)]`；成员 → `[qq.member(0)]`。
- 群上下文里身份未知（`UNKNOWN`）按 **成员** 处理；私聊不展开身份组。
- 内置组**可以**加节点、改权重、改显示名、继承自定义组；**不可以**被任何用户或组设为父组（`addParent(*, 内置组)` 直接报错「内置组自动生效，无需手动加入」）。这样可以保证各层互不串味。

### 2.4 继承
- 用户 → 组：可带作用域（全局 / 某群）、可带过期时间。
- 组 → 组：**只允许全局**、可带过期时间。写入时做环检测，有环拒绝。

### 2.5 节点与通配
- 节点统一转小写、去首尾空白。合法形式：`*`，或 `seg(.seg)*`，或 `seg(.seg)*.*`，其中 `seg = [a-z0-9_-]+`。
- `a.b.*` 匹配 `a.b` 本身以及 `a.b.x`、`a.b.x.y`；不匹配 `a.bc`。
- 具体度：精确匹配 = `Int.MAX_VALUE`；`a.b.*` = 前缀段数（2）；`*` = 0。

### 2.6 超级管理员
配置 `permission.superusers = [QQ号...]`，命中直接 `TRUE`，不查库。修改需重启。控制台来源维持现状（`ConsoleCommandSource.hasPermission` 恒为 true）。

---

## 3. 判定算法（`Resolver`，纯函数）

### 3.1 输入
`resolve(snapshot, superusers, qq, gid: Long?, role: GroupRole, node, now, collectTrace)`

调用方（Provider）负责从 subject / ctx 取值：
- `gid` = `ctx["qq-group"]?.toLongOrNull()` ?: `(subject as? GroupMemberSubject)?.groupId` ?: `null`（ctx 显式值优先，和原 LP mapper 语义一致）
- `role` = `(subject as? GroupMemberSubject)?.role`（非 UNKNOWN 时），否则 `GroupRole.fromRaw(ctx["qq-role"])`；`gid != null && role == UNKNOWN` 时按 `MEMBER`
- 其余 ctx 键（`bot`、`channel` 等）忽略

### 3.2 层次（从上到下，某层得出结果立即返回）

```
0. qq ∈ superusers                              → TRUE
L1 USER_LOCAL      用户自身节点 @ gid             （gid 为空则跳过）
L2 USER_GLOBAL     用户自身节点 @ 全局
L3 GROUP_LOCAL     用户加入的组（含继承闭包）的节点 @ gid
L4 GROUP_GLOBAL    同上 @ 全局
L5 ROLE_LOCAL      身份组（含其继承闭包）的节点 @ gid   （仅群上下文）
L6 ROLE_GLOBAL     同上 @ 全局                         （仅群上下文）
L7 DEFAULT_LOCAL   default（含继承闭包）的节点 @ gid
L8 DEFAULT_GLOBAL  同上 @ 全局
全部未命中                                       → UNDEFINED
```
`UNDEFINED` 交给 `DefaultingPermissionService` 回退到插件声明的默认值（已有逻辑，不改）。

**L3/L4 的「用户加入的组」**：用户的父组记录中，作用域为全局或等于 `gid`、且未过期的那些；然后沿组→组继承做 BFS，得到 `组 → (距离, 路径)`。直接加入的组距离为 0，其父组为 1，以此类推；同一组有多条路径取最短。

**L5/L6**：从 2.3 的身份展开列表出发（自带初始距离），再沿各自的组→组继承 BFS。

**L7/L8**：从 `default(距离0)` 出发 BFS。

### 3.3 层内比较
一层内收集所有「持有者在该作用域下、模式能匹配 node、未过期」的候选，按下列顺序取第一名：
1. 继承距离 **小** 优先（子组覆盖父组；L1/L2 距离恒为 0）
2. 具体度 **大** 优先
3. 组权重 **大** 优先
4. 仍并列且值不一致 → **FALSE**

### 3.4 为什么这样排
- 「对某人一刀切」要生效：`/perm user @张三 set fun.* false` 必须压过 `default` 的 `fun.dice = true`（层次先于具体度）。
- 「在本群关掉某插件」要生效：`/perm group default set fun.* false -here` 必须压过 `default` 全局的 `fun.dice = true`（本群作用域先于全局）。
- 「子组覆盖父组」符合直觉：`vip` 继承 `base`，`vip` 的 `fun.* = false` 压过 `base` 的 `fun.dice = true`。

### 3.5 Trace（供 `/perm check` 与 Web 使用）
`collectTrace = true` 时返回命中候选及其所在层、来源持有者、作用域、匹配模式、继承路径（如 `vip → base`）。`check()` 走 `collectTrace = false` 的快速路径。

---

## 4. API 改动（`:api:permission-api`）

### 4.1 `Subjects.kt`
```kotlin
public enum class GroupRole(public val raw: String) {
    OWNER("owner"), ADMIN("admin"), MEMBER("member"), UNKNOWN("");

    public companion object {
        public fun fromRaw(raw: String?): GroupRole {
            val v = raw?.trim()?.lowercase() ?: return UNKNOWN
            return entries.firstOrNull { it != UNKNOWN && it.raw == v } ?: UNKNOWN
        }
    }
}

@Serializable
public data class GroupMemberSubject(
    public val groupId: Long,
    override val userId: Long,
    public val role: GroupRole = GroupRole.UNKNOWN,   // 新增，带默认值，源码兼容
) : PermissionSubject

@Serializable
public data class PermissionGroup(
    public val name: String,
    public val displayName: String = name,
    public val weight: Int = 0,
    public val builtin: Boolean = false,              // 新增
)
```
- `ContextSet` / `Tristate` 的 KDoc 里去掉 LuckPerms 字样。
- 新增上下文键常量：
```kotlin
public object PermissionContextKeys {
    public const val BOT: String = "bot"
    public const val CHANNEL: String = "channel"
    public const val QQ_GROUP: String = "qq-group"
    public const val QQ_ROLE: String = "qq-role"
}
```

### 4.2 新文件 `MessageEventPermissions.kt`（统一 subject / ctx 的构造）
permission-api 已依赖 core-api（`Event` 来自那里），可以直接看到 `MessageEvent`。
```kotlin
/** 消息发送者对应的权限主体；群消息带群号与群身份。 */
public fun MessageEvent.permissionSubject(): PermissionSubject = when (this) {
    is GroupMessageEvent -> GroupMemberSubject(groupId, senderId, GroupRole.fromRaw(senderRole))
    is PrivateMessageEvent -> UserSubject(senderId)
}

/** 默认上下文：bot / channel / qq-group / qq-role（qq-role 仅在身份已知时写入）。 */
public fun MessageEvent.permissionContext(): ContextSet { ... }
```
（已核实：`MessageEvent` 是 `sealed interface`，只有 `GroupMessageEvent` / `PrivateMessageEvent` 两个实现，`when` 无需 `else`；`GroupMessageEvent.senderRole: String?` 已存在；permission-api 已经是 `api(project(":api:core-api"))`，下游可见。）

### 4.3 新文件 `PermissionAdmin.kt`
```kotlin
@Serializable
public sealed interface PermScope {
    @Serializable @SerialName("global") public data object Global : PermScope
    @Serializable @SerialName("qq-group") public data class QqGroup(public val groupId: Long) : PermScope
    public companion object {
        public fun fromRaw(raw: Long): PermScope = if (raw == 0L) Global else QqGroup(raw)
    }
}
public fun PermScope.raw(): Long = when (this) { PermScope.Global -> 0L; is PermScope.QqGroup -> groupId }

public sealed interface Holder {
    public data class User(public val qq: Long) : Holder
    public data class Group(public val name: String) : Holder
}

public data class NodeEntry(
    public val holder: Holder, public val node: String, public val value: Boolean,
    public val scope: PermScope, public val expiresAt: Long?, public val createdAt: Long, public val createdBy: Long?,
)
public data class ParentEntry(
    public val holder: Holder, public val group: String, public val scope: PermScope,
    public val expiresAt: Long?, public val createdAt: Long, public val createdBy: Long?,
)

public enum class ResolveLayer {
    USER_LOCAL, USER_GLOBAL, GROUP_LOCAL, GROUP_GLOBAL, ROLE_LOCAL, ROLE_GLOBAL, DEFAULT_LOCAL, DEFAULT_GLOBAL
}
public data class TraceHit(
    public val layer: ResolveLayer, public val holder: Holder, public val scope: PermScope,
    public val pattern: String, public val value: Boolean, public val distance: Int,
    public val via: List<String>,           // 继承路径，例如 ["vip", "base"]；用户自身节点为空
)
public data class CheckTrace(
    public val node: String,
    public val result: Tristate,
    public val superuser: Boolean,
    public val decidedBy: TraceHit?,        // superuser 或 UNDEFINED 时为 null
    public val candidates: List<TraceHit>,  // 决定层内全部候选，按优先级排序
)

/** 业务性错误（参数非法、组不存在、成环等），消息直接展示给用户。 */
public class PermissionAdminException(message: String) : RuntimeException(message)

public interface PermissionAdmin {
    public suspend fun listNodes(holder: Holder, scope: PermScope? = null): List<NodeEntry>
    public suspend fun setNode(holder: Holder, node: String, value: Boolean,
        scope: PermScope = PermScope.Global, expiresAt: Long? = null, operator: Long? = null)
    public suspend fun unsetNode(holder: Holder, node: String,
        scope: PermScope = PermScope.Global, operator: Long? = null): Boolean

    public suspend fun listParents(holder: Holder, scope: PermScope? = null): List<ParentEntry>
    public suspend fun addParent(holder: Holder, group: String,
        scope: PermScope = PermScope.Global, expiresAt: Long? = null, operator: Long? = null)
    public suspend fun removeParent(holder: Holder, group: String,
        scope: PermScope = PermScope.Global, operator: Long? = null): Boolean
    /** 直接加入该组的用户与组（不含身份组的隐式成员）。 */
    public suspend fun members(group: String): List<ParentEntry>

    public suspend fun groups(): List<PermissionGroup>
    public suspend fun createGroup(name: String, displayName: String = name, weight: Int = 0, operator: Long? = null)
    public suspend fun updateGroup(name: String, displayName: String? = null, weight: Int? = null, operator: Long? = null)
    public suspend fun deleteGroup(name: String, operator: Long? = null): Boolean

    public suspend fun explain(qq: Long, groupId: Long?, role: GroupRole, node: String): CheckTrace
}
```
`scope = null` 表示「所有作用域」。

### 4.4 `PermissionProvider.kt`
- 新增 `public fun admin(): PermissionAdmin? = null`。
- `PermissionCapability` 改为 `GROUPS, INHERITANCE, TEMPORARY_NODES, GROUP_SCOPE`（删除 `TRACKS, META, CONTEXTS, WEB_EDITOR`；先 Grep 确认无其他引用）。
- KDoc 里「LuckPerms 是默认主实现」改为「xkperm 是默认实现」；`logTag` 注释里的 LP 例子换掉；`ProviderEnv.eventBus` 注释去掉 LP。
- `userOf / groupOf / groups / meta` 保留（默认实现不变），减少波及面。

### 4.5 事件：删除 `LuckPermsBridgeEvents.kt`，新增 `PermissionEvents.kt`
```kotlin
@Serializable
public data class PermissionChangedEvent(
    public val kind: Kind,
    public val holderType: HolderType,
    public val holderId: String,      // QQ 号字符串或组名
    public val scope: Long,           // 0 = 全局
    public val node: String? = null,  // 节点类变更
    public val value: Boolean? = null,
    public val parent: String? = null,// 继承类变更
    public val operator: Long? = null,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event {
    public enum class Kind { NODE_SET, NODE_UNSET, PARENT_ADD, PARENT_REMOVE, GROUP_CREATE, GROUP_UPDATE, GROUP_DELETE, EXPIRED }
    public enum class HolderType { USER, GROUP }
}
```
（已确认 `LuckPermsNodeMutateEvent` 只在 LP 模块内被引用。）

### 4.6 `:core:permission-core`
- `DefaultingPermissionService` 补上 `addParent / removeParent`：委托 `activeProvider().admin()`，没有 admin 时返回 false；`subject` 映射为 `Holder.User(subject.userId)`，作用域为全局。
- `NoopPermissionProvider.start()` 里「生产环境请切换到 luckperms」改为 `xkperm`。

### 4.7 修复插件侧群作用域失效（现存 bug）
`api/plugin-api/src/main/kotlin/top/zoyn/xkbot/api/plugin/PermissionExtensions.kt` 目前一律用 `UserSubject(event.senderId)` 且 ctx 为空，导致插件 `event.hasPermission(...)` 看不到群作用域。改为：
- 三个函数统一用 `event.permissionSubject()`，ctx 用 `event.permissionContext()` 与调用方传入的 ctx 合并（调用方同 key 覆盖）。
- `senderSubject()` 改为返回 `permissionSubject()`（保留函数名以兼容）。
- 怪名函数 `MessageEventPermission` 保留但标 `@Deprecated("用 event.hasPermission(node)")`。

### 4.8 命令侧
- `core/command-brigadier/.../MessageDispatcher.kt`：`val subject = event.permissionSubject()`。
- `api/command-api/.../CommandSource.kt` 的 `MessageCommandSource.buildDefaultContext`：改为调用 `event.permissionContext()`（会多出 `qq-role`）；同步 KDoc。

---

## 5. 新模块 `:core:permission-xkperm`

### 5.1 目录
```
core/permission-xkperm/
 ├─ build.gradle.kts
 └─ src/
    ├─ main/kotlin/top/zoyn/xkbot/permission/xkperm/
    │   ├─ XkPermProvider.kt        # PermissionProvider，id="xkperm"
    │   ├─ XkPermAdmin.kt           # PermissionAdmin 实现（写入 + 重载快照 + 发事件）
    │   ├─ model/Model.kt           # NodeRow / ParentRow / GroupRow / Snapshot（internal）
    │   ├─ resolve/NodeMatcher.kt   # 规范化、校验、匹配、具体度
    │   ├─ resolve/InheritanceGraph.kt  # BFS 闭包、距离、路径、环检测
    │   ├─ resolve/Resolver.kt      # §3
    │   ├─ store/XkPermTables.kt    # Exposed 表
    │   ├─ store/XkPermRepository.kt# 建表、种子、全量加载、写入、清理过期
    │   ├─ DecisionCache.kt
    │   ├─ DurationText.kt          # "1h30m" ↔ Duration
    │   └─ command/PermCommand.kt   # /perm 命令树（只依赖 PermissionAdmin）
    └─ test/kotlin/top/zoyn/xkbot/permission/xkperm/...
```

### 5.2 `build.gradle.kts`
```kotlin
plugins { id("xkbot.kotlin-conventions") }

dependencies {
    api(project(":api:permission-api"))
    implementation(project(":api:core-api"))
    implementation(project(":api:command-api"))
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)
    implementation(libs.brigadier)      // 若 command-api 已 api 暴露可删

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.h2)
    testImplementation(project(":core:command-brigadier"))  // /perm 命令测试用真实 dispatcher
    testImplementation(project(":core:core-impl"))          // 事件总线
}
```
`settings.gradle.kts` 的「核心实现层」里加 `"core:permission-xkperm"`。若需要 `@Serializable`，参照 `app/build.gradle.kts` 加 `kotlin("plugin.serialization")`（本模块原则上不需要）。

### 5.3 表结构（Exposed，`SchemaUtils.create`）
```kotlin
internal object XkPermGroupTable : Table("xkperm_group") {
    val name = varchar("name", 64)
    val displayName = varchar("display_name", 64)
    val weight = integer("weight").default(0)
    val builtin = bool("builtin").default(false)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(name)
}
internal object XkPermNodeTable : Table("xkperm_node") {
    val holderType = varchar("holder_type", 8)    // "USER" / "GROUP"
    val holderId = varchar("holder_id", 64)       // QQ 号字符串 / 组名
    val scope = long("scope").default(0)          // 0 = 全局，否则群号
    val node = varchar("node", 255)
    val value = bool("value")
    val expiresAt = long("expires_at").nullable()
    val createdAt = long("created_at")
    val createdBy = long("created_by").nullable()
    override val primaryKey = PrimaryKey(holderType, holderId, scope, node)
}
internal object XkPermParentTable : Table("xkperm_parent") {
    val holderType = varchar("holder_type", 8)
    val holderId = varchar("holder_id", 64)
    val scope = long("scope").default(0)
    val parent = varchar("parent", 64)
    val expiresAt = long("expires_at").nullable()
    val createdAt = long("created_at")
    val createdBy = long("created_by").nullable()
    override val primaryKey = PrimaryKey(holderType, holderId, scope, parent)
}
```
- 不建外键；删除组时在同一事务里手动删掉：该组的节点、该组作为持有者的继承行、所有 `parent = 该组` 的继承行、组本身。
- 「设置」= 同一事务内先 delete 再 insert（避免方言差异，不用 upsert）。

### 5.4 快照与缓存
```kotlin
internal class Snapshot(
    val version: Long,
    val groups: Map<String, GroupRow>,
    val userNodes: Map<Long, Map<Long, List<NodeRow>>>,      // qq -> scope -> rows
    val groupNodes: Map<String, Map<Long, List<NodeRow>>>,   // group -> scope -> rows
    val userParents: Map<Long, List<ParentRow>>,
    val groupParents: Map<String, List<ParentRow>>,          // scope 恒为 0
    val nextExpiryAt: Long?,                                 // 所有行里最小的 expiresAt
)
```
- 快照放在 `AtomicReference<Snapshot>`，读无锁。
- 写操作：`Mutex` 串行 → 写库 → **全量重新加载**生成新快照（数据量千行级，简单可靠）→ 清空判定缓存 → 发 `PermissionChangedEvent`。
- 判定缓存：`ConcurrentHashMap<Key(qq, gid, role, node), Tristate>`，超过 10 000 条直接整体清空。快照替换时清空。
- 过期精度：每次 `check` 先看 `now >= snapshot.nextExpiryAt`，是则（加锁）重建快照（过滤过期行）并清缓存。Resolver 内部也再做一次过期判断，双保险。
- `ExpiryJanitor`：在 `env.coroutineContext` 下 launch 一个子协程，每 10 分钟从库里删除已过期行，删了就发 `EXPIRED` 事件并重建快照；`stop()` 时取消。
- 时钟可注入：构造参数 `clock: () -> Long = System::currentTimeMillis`，测试用。

### 5.5 `XkPermProvider`
```kotlin
public class XkPermProvider(
    private val dataSource: DataSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : PermissionProvider {
    override val id: String = "xkperm"
    override val displayName: String = "XkPerm（内置权限）"
    override val logTag: String = "XkPerm"
    ...
}
```
- `start(env)`：`Database.connect(dataSource)`（与 `ExposedQqIdStore.create` 一样可重复连接同一数据源）→ 建表 → 种子化 4 个内置组（已存在则跳过，并确保 `builtin = true`）→ 加载快照 → 读 `env.configSnapshot["superusers"]`（`List<Number>` 转 `Set<Long>`）→ 启动 janitor → 日志 `已加载 N 个组 / M 条节点 / K 条继承，超级管理员 X 个`。
- `stop()`：取消 janitor，清缓存。
- `check(subject, node, ctx)`：按 §3.1 取 `qq / gid / role` → 规范化 node（非法节点直接返回 `UNDEFINED` 并 debug 日志）→ 查缓存 → `Resolver`。
- `setNode(subject, node, value, ctx)`：持有者 = `User(subject.userId)`；作用域 = ctx 的 `qq-group` ?: `GroupMemberSubject.groupId` ?: 全局；`Tristate.UNDEFINED` → `unsetNode`。
- `userOf(qq)` 返回 `UserSubject(qq)`；`groupOf / groups` 读快照；`admin()` 返回 `XkPermAdmin` 单例；`supports` 对 4 个能力都返回 true。
- 不走 ServiceLoader：由 `BootstrapMain` 直接构造注册（需要数据源）。

### 5.6 `XkPermAdmin` 的校验规则（违反抛 `PermissionAdminException`，中文消息）
- 节点格式非法 → 「权限节点格式不正确：xxx」
- 组不存在（setNode / addParent / updateGroup / 组作为持有者时）→ 「权限组不存在：xxx」
- 创建已存在的组 / 组名非法 / 保留名 / `qq.` 前缀 → 对应提示
- 删除内置组 → 「内置组不可删除」（内置组允许改 displayName 与 weight）
- `addParent` 的父组是内置组 → 「内置组自动生效，无需手动加入」
- 组 → 组继承的作用域不是全局 → 「组之间的继承只能是全局的」
- 组 → 组继承成环或继承自身 → 「会形成循环继承：a → b → a」
- `expiresAt <= now` → 「过期时间必须晚于当前时间」

---

## 6. 管理命令 `/perm`（替代 `/lp` 与 `/perms`）

### 6.1 语法
`<目标>` 用现有 `user()` 参数类型（支持 `@某人`、`@123`、`123`）。
作用域 flag：`-here`（当前群，布尔）/ `-g <群号>`；都不给 = 全局。两者同时给 → 报错。
时长 flag：`-t <时长>`，格式 `30s` / `10m` / `2h` / `7d` / 组合 `1h30m`。

```
/perm                                       帮助
/perm check <节点> [目标] [-here|-g 群号]     解释判定（目标缺省 = 自己；控制台必须给目标）
/perm nodes [前缀]                           列出插件声明的节点（来自 PermissionRegistry）

/perm user <目标> info [-here|-g 群号]
/perm user <目标> set <节点> [true|false] [-here|-g 群号] [-t 时长]     值缺省 true
/perm user <目标> unset <节点> [-here|-g 群号]
/perm user <目标> parent add <组> [-here|-g 群号] [-t 时长]
/perm user <目标> parent remove <组> [-here|-g 群号]

/perm group list
/perm group <组> info
/perm group <组> create [显示名]
/perm group <组> delete
/perm group <组> set <节点> [true|false] [-here|-g 群号] [-t 时长]
/perm group <组> unset <节点> [-here|-g 群号]
/perm group <组> parent add <父组> [-t 时长]
/perm group <组> parent remove <父组>
/perm group <组> weight <整数>
```
- `check` 默认用当前消息的群号/身份；带 `-g` 时以该群、身份按 MEMBER 解释（控制台同理）。
- `-here` 在私聊或控制台使用 → 「私聊中不能使用 -here，请改用 -g <群号>」。
- `info` 不带作用域 flag 时显示所有作用域，按「全局 / 群 xxx」分组。

### 6.2 命令自身的权限（注册进 `PermissionRegistry`，默认均为 false）
| 节点 | 覆盖 |
|---|---|
| `xkbot.perm.view` | `check`、`nodes`、`info`、`group list` |
| `xkbot.perm.manage` | 其余所有写操作 |

根节点 `requires { hasPermission("xkbot.perm.view") || hasPermission("xkbot.perm.manage") }`，写操作子节点再 `requires { hasPermission("xkbot.perm.manage") }`。超级管理员和控制台自然通过。`manage` 视为管理员级权限，不做「不能给自己提权」的限制，在文档里写明。

### 6.3 输出（纯文本，v1 不做图片卡片）
- 列表超过 30 行截断，末尾提示「…共 N 条，完整列表请到 Web 控制台查看」。
- 作用域显示「全局」/「群 123456」；过期显示「永久」或「剩余 1h20m」。
- `check` 示例：
```
节点 fun.dice → 拒绝
命中：L1 用户本群（群 123456）· 用户 10001 · fun.* = false
同层其他候选：无
（未命中时显示「未设置 → 使用插件默认值：允许」）
```
- 写操作成功：「已为 用户 10001 设置 fun.* = false（群 123456，剩余 1h）」。
- `PermissionAdminException` → 原样回复消息；其他异常 → 「操作失败：<message>」并 logger.warn。
- `operator` 取 `MessageCommandSource.sender.id`，控制台为 null。

### 6.4 实现方式
- 放在 `command/PermCommand.kt`：`public object PermCommand { public fun build(admin: PermissionAdmin, registry: PermissionRegistry): LiteralCommandNode<CommandSource> }`，用 `api:command-api` 的 `commands("perm") { ... }` DSL，`flag("g") / booleanFlag("here") / flag("t")`，取值用 `ctx.flag("g")`。
- 子命令描述注册到 `CommandDescriptionRegistry`（`perm`、`perm/check`、`perm/user`、`perm/group`、`perm/nodes`）。
- 已核实 flag 预提取逻辑（`BrigadierCommandRegistry` 约 L690–L735）：按 `declaredByName[tok.substring(1)]` 查表，**多字符名 `-here` 可识别**，且会扫描所有 token 位置；带值 flag 的值若是另一个已声明 flag（如 `-g -here`）则不取值，当普通 token 保留——这种情况应在命令里判为「-g 缺少群号」。仍保留 §12.3-10 的回归测试。
- 参数类型 `user()` 在 `api/command-api/.../dsl/SegmentArgumentTypes.kt`（返回 `ArgumentType<QQUser>`）；`CommandsDsl.kt` L374 的 `user(duration, ...)` 是冷却规则，同名不同义，写 `/perm` 时注意 import / 作用域别混用。
- `group <组>` 参数与 `list` 字面量并存：Brigadier 字面量优先，组名 `list` 已被保留，不冲突。
- 删除旧的 `/perms` 命令：`core/console-impl/.../ConsoleBuiltinCommands.kt` 中的 `perms(...)` 及其测试，以及 `BootstrapMain` 中的注册（约 L1041–L1050）。功能由 `/perm nodes`、`/perm check` 覆盖。

---

## 7. 接入应用（`:app`、配置）

### 7.1 配置
`core/config-impl/.../XkBotConfig.kt`：
```kotlin
public data class PermissionConfig(
    val provider: String = "xkperm",
    val superusers: List<Long> = emptyList(),
    val insufficientMessage: String = "权限不足。",
)
```
删除 `LuckPermsConfig`。`app/src/main/resources/application.conf`：
```hocon
permission {
  provider = "xkperm"
  # 超级管理员 QQ 号，绕过所有权限检查；修改后需重启
  superusers = []
  insufficient-message = "权限不足。"
}
```
Hoplite 未开启 strict，老配置里残留的 `luckperms { }` 段不会报错。

### 7.2 `app/src/main/kotlin/top/zoyn/xkbot/app/BootstrapMain.kt`
- **第 3 步（约 L338–L393）**：
  - `permissionManager.register(XkPermProvider(storage.dataSource()))` 替换 LP 注册（storage 在 2.7 步已可用）。
  - `providerId` 若等于 `luckperms`（忽略大小写）→ `logger.warn("LuckPerms 已移除，permission.provider=luckperms 按 xkperm 处理，请修改配置")` 并改用 `xkperm`。
  - noop 警告文案里的 luckperms 改为 xkperm。
  - `configSnapshot = mapOf("superusers" to config.permission.superusers, "frameworkVersion" to VERSION)`。
  - 删掉 catch 里的 LP 安装指引。
- **第 3.5 步（约 L395–L405）**：
```kotlin
permissionRegistry.register(PermissionDeclaration("xkbot.perm.view", "查看权限信息", false))
permissionRegistry.register(PermissionDeclaration("xkbot.perm.manage", "修改权限", false))
permissionManager.active()?.admin()?.let { admin ->
    permCommandHandle = commandRegistry.register(PermCommand.build(admin, permissionRegistry))
}
```
  字段 `lpCommandHandle`（约 L271）改名 `permCommandHandle`，关闭处（约 L1245）同步。
- **Overview（约 L978–L986）**：`available = active?.admin() != null`。
- **Web（约 L942、L1585 起的 `buildLuckPermsService`）**：见 §8.1。
- **约 L1382**：`授权示例: lp user <id> permission set <权限节点> true` → `授权示例: /perm user <id> set <权限节点>`。
- 删掉所有 `top.zoyn.xkbot.permission.luckperms.*` 引用。

### 7.3 `app/build.gradle.kts`
`implementation(project(":permission-luckperms"))` → `implementation(project(":core:permission-xkperm"))`。

---

## 8. Web 控制台

### 8.1 后端（`:core:web-console`，不引入 permission-api 依赖，维持「BootstrapMain 注入 lambda」的现有模式）
- `service/LuckPermsService.kt` → `service/PermissionWebService.kt`，类名 `PermissionWebService`；`WebConsoleServer`（约 L66、L97、L140、L323）与 `PermissionRoutes` 同步改名。
- DTO 调整（字段名尽量不变，前端少改）：
  - `NodeRowDto.contexts`：只会出现 `{"qq-group": "<群号>"}` 或空 map（= 全局）。`expiry` 保留。
  - `InheritanceRowDto` 同上，新增 `expiry: Long? = null`。
  - `SetNodeRequest` / `SetInheritanceRequest` 新增 `expiry: Long? = null`；`contexts` 中除 `qq-group` 外出现其他键 → `ok=false`，消息「xkperm 只支持 qq-group 作用域」。
  - `PermissionGroupDto` 新增 `builtin: Boolean = false`。
  - `PermissionUserDto.primaryGroup`：用户全局加入的组中权重最高者，没有则 `"default"`。
  - 新增 `CreateGroupRequest(name, displayName?, weight?)`、`UpdateGroupRequest(displayName?, weight?)`、`CheckRequest(qq, groupId?, role?, node)`、`CheckResultDto(result, finalAllowed, superuser, decidedBy?, candidates)`。
- 新增路由（写操作 `verifyAdmin`，读操作 `verify`，业务失败仍 200 + `ok=false`）：
  - `POST /api/permissions/groups` 创建组
  - `PUT /api/permissions/groups/{name}` 修改显示名/权重
  - `DELETE /api/permissions/groups/{name}` 删除组
  - `GET /api/permissions/groups/{name}/members` 直接成员
  - `POST /api/permissions/check` 判定解释（`finalAllowed` 由 BootstrapMain 结合 `permissionRegistry.defaultValue` 算出）
- 审计类型新增 `permission.group.create / update / delete`，沿用现有 `auditLogService.record(...)` 写法。
- `BootstrapMain.buildLuckPermsService` → `buildPermissionWebService`，所有 lambda 基于 `permissionManager.active()?.admin()` 实现；admin 为 null 时只给 `statusProvider`（与现在未接 LP 时行为一致）。
- 配置 DTO：`core/web-console/.../service/ConfigService.kt` 的 `PermissionDto.luckperms` → `superusers: List<Long>`，删除 `LuckPermsDto`；`app/.../ConfigDtoMapper.kt` 同步。
- Overview：`core/web-console/.../overview/OverviewRules.kt` 约 L285–L306 的 `wantsLp` 逻辑改为：`configured != "noop" && !available` 视为问题，标题「权限系统未就绪」，值显示 `active`；有意配置 noop 显示「未启用（noop）」。`OverviewService` 约 L35 注释同步；`app/.../web/OverviewWiring.kt` 约 L318 注释同步。
- 测试同步：`PermissionRoutesTest`、`LuckPermsServiceTest`（改名 `PermissionWebServiceTest`）、`OverviewRulesTest`、`OverviewRoutesTest`、`WebConsoleRoutesTest`、`PluginUiRoutesTest` 中对构造函数/文案的引用。

### 8.2 前端（`core/web-console/ui`，pnpm workspace）
- `apps/console/src/api/types.ts`：配置类型 `permission: { provider: string; superusers: number[]; insufficientMessage: string }`；`PermissionGroupDto.builtin`；`SetNodeRequest.expiry` / `SetInheritanceRequest.expiry`；新增 DTO；注释「权限（LuckPerms）」→「权限」；`PermissionUserDto` 注释去掉 LP。
- `apps/console/src/api/endpoints.ts`：新增 `createGroup / updateGroup / deleteGroup / groupMembers / check`。
- `apps/console/src/pages/permissions/*`：
  - 去掉所有 LuckPerms 文案与「未接入 LP」提示，改为「权限系统未启用（noop）」。
  - 节点/继承编辑表单加「作用域」选择：全局 / 指定群号（映射为 `contexts: {"qq-group": "<gid>"}`），加可选「有效期」（转成 `expiry` 毫秒时间戳）。
  - 组页面加创建、删除（内置组禁用删除按钮并显示「内置」标签）、改权重。
  - 新增「判定测试」面板：输入 QQ、可选群号/身份、节点，展示 `CheckResultDto`。
- 其他引用 LP 的前端文件（`app/nav.ts`、`app/router.tsx`、`auth/roles.tsx`、`pages/terminal/TerminalPage.tsx`、配置页）：Grep `luckperms|LuckPerms|/lp` 逐个改。
- `apps/console/mock/*` 同步 mock 数据与路由。
- 构建：`cd core/web-console/ui && pnpm install && pnpm typecheck && pnpm build`（产物输出到 `core/web-console/src/main/resources/web/`，旧的 hash 文件会被替换）。**若本机没有 pnpm**：完成后端部分，把前端标记为阻塞并告诉用户，不要手改 `resources/web/assets` 下的打包产物。
- `docs/web-ui-v2/API-CONTRACT.md` 权限一节同步。

---

## 9. 清理 LuckPerms

逐项执行，每项做完 Grep 确认：
1. 删除目录 `permission-luckperms/`；`settings.gradle.kts` 删掉 `include("permission-luckperms")` 及其注释、`mavenLocal { ... luckperms ... }` 整段。
2. 根 `build.gradle.kts`：删除 `":permission-luckperms"`（约 L45）、`lpFrameworkArtifacts` 配置及所有使用（约 L81–L105）、`assembleRuntime` 中 LP 就位检查与提示（约 L156–L169）、发布说明文本里的 LP 条目（约 L228–L243）。改完跑 `./gradlew assembleRuntime` 确认正常。
3. `gradle/libs.versions.toml`：删 `luckperms-api / luckperms-common` 版本与三个库条目及注释。**`jansi` 保留**（app 运行期仍在用）。
4. `app/src/main/resources/logback.xml`：删 `LUCKPERMS_FILE` appender 与 `LuckPerms*` logger；同步 `app/src/test/.../LogbackConfigTest.kt`。
5. 子模块：先确认 `git status` 干净，然后执行
   `git submodule deinit -f vendor/luckperms-upstream && git rm -f vendor/luckperms-upstream && rm -rf .git/modules/vendor/luckperms-upstream`；`.gitmodules` 若变空则删除。`vendor/` 若变空也删除。
6. 删除 `scripts/setup-luckperms.cmd`、`scripts/setup-luckperms.sh`、`scripts/luckperms-publish.init.gradle`。
7. 只改注释的地方：`QqBotAdapter.kt` 约 L310、`JarPluginManager.kt` 约 L582、`WebTypes.kt` L4、`CommandSource.kt` 中的 LP 字样。
8. `core/permission-core` 的 `PermissionCoreTest` 检查是否引用 LP 文案。
9. 收尾 Grep（应只剩 CHANGELOG 记录和 §7.2 的兼容提示）：
   `grep -rni "luckperms" --include=*.kt --include=*.kts --include=*.toml --include=*.conf --include=*.xml --include=*.ts --include=*.tsx --include=*.cmd --include=*.sh . | grep -v node_modules | grep -v /build/`

---

## 10. 文档

- 重写 `docs/permission-system.md`：架构、§2 概念、§3 判定顺序（附 3 个典型例子）、`/perm` 用法、配置、插件开发者须知（`event.hasPermission` 现在能看到群作用域）。
- 删除 `docs/luckperms-setup.md`、`docs/LUCKPERMS-LOGGING-INTEGRATION-TASK.md`、`docs/PERMISSION-NATIVE-PLAN.md`（旧草案，已被本文档取代；如仍存在）。
- 更新：`docs/configuration.md`（permission 段）、`docs/command-system.md`（`/lp`、`/perms` → `/perm`）、`docs/deployment-upgrade.md`（升级说明：改配置、重新授权、旧的 LP 数据目录可手动删除）、`docs/plugin-development-guide.md`、`docs/plugin-web-pages.md`、`docs/web-console.md`、`docs/WEB-CONSOLE-NEXT-STAGES.md`、`README.md`（如有 LP 字样）。
- `docs/CHANGELOG.md` 新增条目：移除 LuckPerms；新增 xkperm；`/lp`、`/perms` 移除；配置变更；修复插件事件中群作用域权限不生效。**版本号不改**，由用户决定。
- 历史规划文档（`PLAN.md`、`PLAN-revision-001.md`、`IMPLEMENTATION-TASK-*.md`、`LOGGING-FORMAT-IMPLEMENTATION-TASK.md`、`docs/web-ui-v2/preview*`）**不改**。
- 本文档完成后在顶部状态改为「已实施」。

---

## 11. 实施阶段

| 阶段 | 内容 | 完成标准 |
|---|---|---|
| **P0 基线** | 读本文档涉及的文件；跑 `./gradlew build -PskipUi=true` 记录已有失败 | 有一份已有失败清单 |
| **P1 API** | §4 全部（4.1–4.8） | `./gradlew :api:permission-api:build :api:plugin-api:test :api:command-api:test :core:permission-core:test :core:command-brigadier:test` 通过；新增 `MessageEventPermissionsTest`（群消息 → `GroupMemberSubject` 带 role，ctx 含 `qq-role`） |
| **P2 判定逻辑** | `NodeMatcher`、`InheritanceGraph`、`Resolver`、`Snapshot`（纯函数，无 IO） | §12.1 全部用例通过 |
| **P3 存储与 Provider** | 表、Repository、`XkPermAdmin`、`XkPermProvider`、缓存、过期、事件 | §12.2 全部用例通过（H2 内存库） |
| **P4 接入应用** | §7 全部；app 不再依赖 `:permission-luckperms`（模块目录此时可以先保留） | `./gradlew :app:test -PskipUi=true` 通过；本地启动日志出现 `[XkPerm] 已加载 ...`；`CommandRequiresIntegrationTest` 等通过 |
| **P5 `/perm` 命令** | §6 全部；删除 `/perms` | §12.3 用例通过 |
| **P6 Web** | §8 后端 + 前端 | `./gradlew :core:web-console:test -PskipUi=true` 通过；`pnpm typecheck && pnpm build` 通过 |
| **P7 清理 LP** | §9 全部 | `./gradlew build` 全量通过；`assembleRuntime` 产物里没有 `luckperms-*.jar`；§9-9 的 Grep 干净 |
| **P8 文档与验收** | §10；§12.4 手动验收清单交给用户 | 文档更新完毕，向用户汇报 |

P1–P4 完成后就是一个可用的中间状态（新系统已启用），适合让用户先确认一次再继续。

---

## 12. 测试用例

### 12.1 Resolver（P2，纯内存构造 Snapshot）
记号：`U` 为用户 10001，群 A = 123，群 B = 456。

| # | 数据 | 查询 | 期望 |
|---|---|---|---|
| 1 | 10001 是超级管理员；U 全局 `x=false` | x，任意上下文 | TRUE（superuser） |
| 2 | 空 | x | UNDEFINED |
| 3 | U 全局 `a.b=false`；default 全局 `a.b=true` | a.b | FALSE |
| 4 | U 全局 `fun.*=false`；default 全局 `fun.dice=true` | fun.dice | FALSE（层次先于具体度） |
| 5 | U @A `x=true`；U 全局 `x=false` | 群 A / 群 B / 私聊 | TRUE / FALSE / FALSE |
| 6 | default @A `fun.*=false`；default 全局 `fun.dice=true` | fun.dice 群 A / 群 B | FALSE / TRUE（本群先于全局） |
| 7 | U 全局 `fun.*=false` + `fun.dice=true` | fun.dice / fun.roll | TRUE / FALSE |
| 8 | default `*=true`, `a.*=false` | a.x / b.x | FALSE / TRUE |
| 9 | default `a.b.*=true` | a.b / a.b.c.d / a.bc | TRUE / TRUE / UNDEFINED |
| 10 | U 加入 vip；vip→base；vip `fun.*=false`；base `fun.dice=true` | fun.dice | FALSE（距离优先） |
| 11 | U 加入 g1(权重10) `x=true`、g2(权重1) `x=false` | x | TRUE |
| 12 | 同 11 但权重相同 | x | FALSE |
| 13 | qq.admin `x=true`；qq.owner `x=false`；U 是群主 | x 群 A | FALSE（owner 距离 0） |
| 14 | qq.admin `y=true`；U 是群主 | y 群 A | TRUE（身份展开） |
| 15 | qq.member `x=true`；role=UNKNOWN | 群 A / 私聊 | TRUE / UNDEFINED |
| 16 | qq.admin @A `x=true`；U 是管理员 | 群 A / 群 B | TRUE / UNDEFINED |
| 17 | U @A 加入 vip；vip `x=true` | 群 A / 群 B | TRUE / UNDEFINED |
| 18 | U 加入 muted `fun.*=false`；qq.owner `fun.*=true`；U 是群主 | fun.x 群 A | FALSE（自定义组先于身份组） |
| 19 | U 全局 `x=true` 已过期；default `x=false` | x | FALSE |
| 20 | U 加入 vip 已过期；vip `x=true` | x | UNDEFINED |
| 21 | 节点 `Fun.Dice` 写入 | 查 `fun.dice` | 命中 |
| 22 | explain 用例 10 | — | decidedBy.layer = GROUP_GLOBAL，via = ["vip"]，candidates 含 base 那条 |

`InheritanceGraph`：自继承、两节点环、三节点环都判为成环；菱形继承（a→b, a→c, b→d, c→d）中 d 距离为 2 且只出现一次。
`NodeMatcher`：合法/非法节点各 5 个以上（含空串、`a..b`、`a.*.b`、`*.a`、中文）。

### 12.2 Provider / Admin（P3，H2：`jdbc:h2:mem:xkperm-${UUID};DB_CLOSE_DELAY=-1`，参考 `core/cooldown-impl` 测试写法）
1. 首次启动后 `groups()` 含 4 个内置组且 `builtin=true`；再次启动不重复创建。
2. `setNode` 后立即 `check` 得到新值（缓存已失效）；`unsetNode` 后回到 UNDEFINED。
3. 新建 Provider 实例连同一个库 → 数据仍在。
4. 注入时钟：设置 1h 过期的节点，时钟前进 61 分钟 → `check` 不再命中（无需等 janitor）。
5. 删除自定义组：其节点、成员关系、作为父组的继承行都被删除。
6. 删除内置组、`addParent(用户, "default")`、组继承成环、组继承带群作用域、节点格式非法 → 抛 `PermissionAdminException`，库中无残留。
7. `PermissionProvider.setNode(GroupMemberSubject(123, 10001), "x", TRUE, EMPTY)` → 写入作用域为群 123；ctx 带 `qq-group=456` 时以 456 为准。
8. 写操作发布对应的 `PermissionChangedEvent`（用 core-impl 的事件总线订阅断言）。
9. 超级管理员从 `configSnapshot["superusers"]` 读取（传 `List<Long>` 与 `List<Int>` 都能识别）。
10. `DefaultingPermissionService.addParent` 经 admin 生效。

### 12.3 `/perm` 命令（P5，用 command-brigadier 的真实 dispatcher + 假 `CommandSource`）
1. 无 `xkbot.perm.view` 的用户执行 `/perm check x` → 按现有 requires 行为被拒。
2. `/perm user @10001 set fun.* false -here` 在群 123 → 写入群 123 作用域；私聊执行同命令 → 报错提示。
3. `/perm user 10001 set fun.* false -g 123 -t 1h30m` → 作用域与过期时间正确。
4. `/perm user 10001 set x`（无值）→ true。
5. `-here` 与 `-g` 同时给 → 报错。
6. `/perm group vip create` 后 `/perm group vip parent add base`（base 不存在）→ 报「权限组不存在」。
7. `/perm group list` 显示内置标签；`/perm group default delete` → 报「内置组不可删除」。
8. `/perm check fun.dice` 输出包含层名与来源。
9. `/perm nodes samples.` 只列出前缀匹配的声明。
10. 多字符 flag `-here` 能被识别（见 §6.4）。

### 12.4 手动验收（交给用户在真实群里做）
1. `superusers` 填自己 → 重启 → `/perm check xkbot.perm.manage` 显示超级管理员。
2. `/perm group default set samples.echo.ping false -here` → 本群普通成员 `/ping` 被拒，其他群正常。
3. `/perm user @某人 set samples.echo.ping true -here` → 这个人在本群恢复可用。
4. `/perm group qq.admin set samples.echo.admin true` → 群管理员可用，普通成员不可用。
5. `/perm user @某人 set samples.echo.ping false -t 1m` → 1 分钟后自动恢复。
6. Web 控制台权限页：查看/新增/删除节点、组、继承；判定测试面板结果与命令一致。
7. 重启后以上数据都还在。