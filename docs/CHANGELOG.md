# XkBot 变更记录

## 1.4.0（权限系统重做）

### 移除：LuckPerms，改为内置 `xkperm`

- 删除 `permission-luckperms` 模块、LuckPerms 依赖与 `framework/luckperms-*.jar`、
  `scripts/setup-luckperms.*`、`vendor/luckperms-upstream` 子模块、`logs/luckperms.log` 分流。
- 配置改为：

  ```hocon
  permission {
    provider = "xkperm"       # 可选 noop
    superusers = [10001]      # 超级管理员 QQ，直接放行
    insufficient-message = "权限不足。"
  }
  ```

  老配置写 `provider = "luckperms"` 时会按 `xkperm` 处理并打一条警告。**LP 的数据不会自动迁移**，
  需要在新系统里重新授权；旧 `data/` 下的 LP 存储目录可以手动删。

### 新增：内置权限系统 `xkperm`

- **概念**：`Holder`（用户 / 组）、`PermScope`（全局 / 指定群）、内置组
  （`default` / `qq.member` / `qq.admin` / `qq.owner`）、组与用户继承、通配 `fun.*`、超级管理员。
- **判定**：按 L1 用户本群 → L2 用户全局 → L3 组本群 → L4 组全局 → L5 身份本群 → L6 身份全局
  → L7 default 本群 → L8 default 全局；层内比较「继承距离 → 模式具体度 → 组权重 → 并列 FALSE 胜」。
- **存储**：三张表 `xkperm_group` / `xkperm_node` / `xkperm_parent`；读走不可变快照 + 判定缓存，
  写串行、重建快照、广播 `PermissionChangedEvent`；过期授权双重兜底 + 每 10 分钟清理。
- **事件**：新增 `PermissionChangedEvent`、`MessageEventPermissions`。`LuckPermsBridgeEvent` 与
  相关类型以 `@Deprecated` 保留（老插件仍能加载，事件不再发布）。

### 命令：`/perm` 取代 `/lp` 与 `/perms`

```
/perm check <节点> [目标] [-here|-g 群号]
/perm nodes [前缀]
/perm user <目标> info|set|unset|parent …
/perm group list|<组> info|create|delete|set|unset|parent|weight …
```

权限节点 `xkbot.perm.view`（只读）与 `xkbot.perm.manage`（写），默认拒绝；`-t` 支持
`30s` / `2h` / `1h30m` 这类时长。旧的 `/perms` 已删除（`/perm nodes`、`/perm check` 覆盖其功能）。

### Web 控制台：权限页按新模型重做

- 后端 `LuckPermsService` → `PermissionWebService`，新增组 CRUD、成员列表、判定解释接口，
  节点/继承支持 `expiry`，`contexts` 只接受 `{"qq-group": ...}`。
- 前端：去掉 LP 文案；节点与继承表单改成「作用域（全局/指定群）+ 有效期」；
  权限组页支持新建、删除（内置组禁用并标「内置」）、改权重；用户页新增「判定测试」面板。

### 修复：插件事件里的群作用域权限不生效

插件侧 `event.hasPermission()` 之前一律构造 `UserSubject(senderId)` 且上下文为空，
导致「仅本群生效」的授权在插件里被忽略。现在统一走 `permissionSubject()` / `permissionContext()`，
群消息自动带 `qq-group` 与 `qq-role`。

### 修复：Web 控制台多 Bot、入口安全码与反代相关问题

- **多 Bot 只显示一个**：反向 WS 一个监听器接入多个账号时按会话分别展示；总览与 `/bots` 统一聚合，
  并纳入 QQ 官方 Bot。
- **入口安全码 + IFRAME 插件页 404**：安全码开启时放行沙箱 iframe 需要的 `GET/HEAD /plugin-assets/`
  与 `/plugin-frame.js`，其余路径仍要求入口 Cookie。
- **WebSocket 1008 无限重连**：收到策略关闭（1008）后不再自动重连，转入登录失效流程；
  日志页显示「连接被拒绝」并提供手动重试。
- **反代未配 `public-url` 导致 403**：收到带 `X-Forwarded-For` 的请求但没配 `public-url` 时，
  启动后 WARN 一次，并在总览「部署安全」检查里提示；Origin 校验失败的 403 消息带上期望值与实际值。
- **插件 iframe CSP**：`/plugin-frame.html` 改用严格 CSP（`connect-src 'none'`、`frame-ancestors 'self'` 等）；
  文档补充 SHADOW 模式不是安全隔离，第三方插件建议 `plugin-isolation = "iframe"`。

### 改进：Web 控制台前端

- 心跳、相对时间、冷却倒计时改用同一间隔共享一个定时器（`useNow`），卡片多时不再每卡一个 interval。
- 连接方式文案统一（正向 / 反向 WS、谁连谁）；「已配置凭据」把 QQ 官方 Bot 的 AppSecret 也算进去。
- 总览「Bot 账号」：没有连接时显示空状态，管理员可直接「去添加连接」；在线账号排在断开账号前；
  超过 6 个账号默认折叠，可「查看全部」。
- `/bots` 连接配置列表：反向接入的账号列表移到副行并可截断，窄屏下不再压住「编辑」按钮。
- 骨架屏与抽屉里的空白占位 div、插件表单的内联样式改为 `Stack` / CSS Module；删除未使用的 `PagePlaceholder`。
- 登录页固定夜空主题（有意设计），不随浅色主题切换。

### 新增：消息事件可取消（插件间拦截）

- 新增 `CancellableEvent` 接口，`GroupMessageEvent` / `PrivateMessageEvent` 实现：监听器调用 `event.cancel()`
  后，**后续未声明 `receiveCancelled = true` 的监听器不再收到这条消息**。典型场景：关键词/自定义插件
  在 `HIGHEST` 认领消息，AI 聊天插件（普通订阅，**零改动**）不再触发。
- `EventBus.subscribe` 新增带 `receiveCancelled` 的重载（**默认 `false`**），`Plugin.on<T>` 同步加参数；
  旧三参签名保留，老插件 jar 不用重编。取消只影响尚未执行的监听器，与优先级无关；已发出的回复不会撤回；
  取消状态是事件实例级的（`copy()` 得到的新事件为未取消），不影响 `equals` / `hashCode`。
- 框架内置订阅全部声明 `receiveCancelled = true`，不受插件取消影响：历史采集（`HIGHEST`）、Web 总览
  消息计数与请求入库（`LOWEST`）、命令分发（`NORMAL`，用户打的命令不会因插件认领消息而失效）。
- 说明见 [事件系统](event-system.md)，设计与测试清单见 [EVENT-CANCELLATION-PLAN.md](EVENT-CANCELLATION-PLAN.md)。

### 改进：Tier 1 插件页面支持编辑回填与密码字段

- 表单新增 `initial`：写数据源 bind 路径后，数据到达时按**同名字段**回填，用于「列表 → 编辑弹窗」场景；
  数据未加载完时提交按钮不执行，避免用默认值覆盖原记录。老控制台忽略该字段，表单行为不变。
- 表单新增 `password` 字段：输入遮挡，**不参与 `initial` 回填**；非必填时留空提交 `null`，插件按「不修改」处理。
  老控制台不认识该 kind 时按普通文本框渲染，因此老插件升级后仍兼容。
- `dialog` / `drawer` 标题区支持副标题与关闭按钮，正文区改为框内滚动；弹窗内表单占满宽度、提交按钮落在底部操作栏。
- 服务端表格（`server = ServerTable(...)`）翻页 / 排序时沿用上一页数据并淡化显示，不再闪骨架屏；
  筛选框输入 300ms 防抖后才更新 URL 参数。
- echo 示例新增 `/p/echo/hooks`「推送目标」页，完整演示列表 + 新增 + 编辑回填 + 删除与 `password` 字段；
  文档补 [plugin-web-pages.md §3.6](plugin-web-pages.md#36-可编辑列表弹窗编辑回填与密码字段)、
  [plugin-web-pages-v2.md §4](plugin-web-pages-v2.md) 与 [API 契约 §7.3](web-ui-v2/API-CONTRACT.md)。

## 1.3.1

### 新增：新版本新增的配置项会自动追加到你的 `config.conf`

以前框架加了新配置块（例如这次的 `history { }`），老部署的 `config.conf` 里没有这些键，
运行时靠代码默认值兜底——用户根本不知道有这个配置项，也没法改。现在启动时会自动补齐：

- 启动时对比"内置默认配置"与"你的 `config.conf`"，把**缺失的键追加到文件末尾**，
  附一段说明注释（追加了几项、为什么、可自行修改或删除），并打一条 INFO 日志：
  `已把 N 项新配置追加到 …/config.conf 末尾（不覆盖任何已有内容，可按需修改）`；
- **只追加、绝不重写**：原有内容（含注释、`${?ENV}` 占位、自定义缩进）按字节保留。
  这是刻意的——HOCON 没有可靠的 round-trip 写，重写会丢注释与占位，自动改写用户改过的值更是灾难；
- **不动你已有的值**：键存在就不追加，你把它改小/关掉不会被框架改回去；
- **幂等**：追加过的键下次启动识别为已存在，不会重复写；
- **无法解析的占位值跳过**（如 `access-token = ${?ONEBOT_TOKEN}` 缺环境变量时），
  宁可少补一项也不往文件里写坏字面量；
- **可关闭**：`-Dxkbot.config.autoAppend=false` 或环境变量 `XKBOT_CONFIG_AUTO_APPEND=false`。

仍然保留原有的 `data/reference.conf`（内置默认配置快照）与缺失键 WARN 报告，方便 `diff` 对照。
实现见 `core:config-impl` 的 `ConfigDiffReporter.appendMissingKeys`，新增 4 条测试
（追加保原文、幂等、不覆盖已有值、占位跳过）。

### 文档

- 新增 [聊天历史 API 教程](chat-history-tutorial.md)：按任务组织的 13 节用法（最近 N 条、翻页复用快照、
  增量同步位点、时间窗、按发送者、关键词性能、上下文、撤回/统计/完整性、异常处理、完整播报示例、坑位清单、
  本地自测），并在 [聊天历史](chat-history.md)、[插件开发指南](plugin-development-guide.md) 与开发技能中互相链接。
- 新增 [部署与升级](deployment-upgrade.md)：整目录替换原则、jar 版本混搭的症状对照表、非 H2 处置、验证与回滚。

### 修复：Web 总览页报 `zip file closed`（插件描述解析）

**症状**（线上，每次刷新 Web 总览都会刷一条）：

```
[WARN ] [JarPluginManager] 解析插件描述失败: jar=Hitokoto-1.0.0.jar
java.lang.IllegalStateException: zip file closed
    at java.base/java.util.zip.ZipFile.ensureOpen
    at java.base/sun.net.www.protocol.jar.JarURLConnection.getInputStream
    at java.base/java.net.URLClassLoader.getResourceAsStream
    at top.zoyn.xkbot.plugin.JarPluginManager.parseDescriptor(JarPluginManager.kt:502)
    ...
    at top.zoyn.xkbot.app.web.OverviewWiring.pluginSummary
```

**原因**：`parseDescriptor` 用 `URLClassLoader.getResourceAsStream("xkbot-plugin.json")` 读 jar。
`JarURLConnection` 会**按 URL 共享缓存 `JarFile`**，只要这个 jar 的某个 classloader 被关闭过
（插件卸载、重载、加载失败后收尾），缓存里就留下已关闭的句柄，之后每次读取都抛 `zip file closed`——
表现为"插件列表里这个 jar 永远没有描述，且日志每次刷新都报一次"，与插件本身无关。

**修复**（`core:plugin-loader`）：改成用 `java.util.zip.ZipFile` 直接打开 jar 读条目，
读完即 `use {}` 关闭；每次调用自带独立句柄，线程安全，也不受别人关闭动作影响。
错误信息与缓存键（文件名 + mtime + 大小）保持不变。

**测试**：新增 `jar 句柄被关闭后仍能读出插件描述` —— 先对同一 jar 打开并关闭两次 `URLClassLoader`
（复现线上那句柄失效的状态），再断言 `availableJars()` 仍能解析出描述且不产生失败记录。

### 新增能力：`MenuCard.markdown`（Tavolo 2.10.0 的 Markdown 渲染）

Tavolo 2.10.0 带来 CommonMark/GFM 静态排版（表格、任务列表、代码高亮、静态 HTML 子集）。按**只做加法**接入：

```kotlin
MenuCard.markdown(text, width = 640f, theme = Theme.DARK)
```

- 新增函数，**未改动任何已有模板/接口**：`menu` / `keyValue` / `codeBlock` / `commandTree` 与
  `ImageRenderer` 的签名一律不变，老插件 jar 无需重编；
- 解析结构后排版（标题/列表/引用/任务列表/GFM 表格/代码块高亮/脚注），与 `codeBlock`（原样保留换行）并存；
- 测试：新增两条渲染用例（含表格 + 任务列表 + Kotlin 代码块的完整文档、空文本），
  `core:image-render` 全部 12 条渲染测试通过；
- 文档：[图片渲染 §4.4](image-rendering.md) 增加使用说明与选型建议。

**未接入的部分（有意留白）**：Tavolo 2.10.0 的结构化图表（折线/柱状/饼/环/雷达）与 `/render/*` HTTP 入口
本次不封装——前者 API 面大（主题类在 2.8/2.9 有过构造参数变更），后者与我们"进程内渲染"的用法无关；
插件如需图表可直接用已透传的 `tavolo-graphics`。

### 依赖升级：Tavolo 2.6.4 → 2.10.0（图片渲染）

- **API 无破坏**：`core:image-render` 用到的 `draw.compose`（`Composable`/`render`/`modifier` 系列）与
  `util.FontManager` 在 2.10.0 里签名未变，框架代码零改动即编译通过；
- **Skiko 保持 0.9.30**：2.10.0 的 `tavolo-graphics` POM 仍声明 `skiko-awt-runtime-{windows,linux}-x64:0.9.30`，
  因此 `skiko` 版本不动（升级 Tavolo 必须核对这一点，否则图形后端会撞版本）；
- **运行时依赖变多**：2.10.0 新增传递依赖 —— `icu4j 78.3`、`commonmark 0.32.0` 及其 7 个扩展、
  `jsoup 1.22.1`、`highlights-jvm 1.0.0`。`libs.json` 由 79 项增至 90 项，**首次启动会多下载约 11 个 jar**
  （离线部署请预置 `libs/`，否则图片渲染相关类会在运行期缺类）；
- **许可澄清**：Tavolo 以 Apache-2.0 分发（以 `tavolo-graphics` POM 为准），版本目录里原先记的 “GPL-3.0” 注释有误，已改正；
- **验证**：`core:image-render` 全部渲染测试通过（菜单卡片 / 键值卡片 / 命令总览 / 子命令树 / 缓存与文件名清理），
  全量 `./gradlew build` 通过；`image-render` 已重新 `publishToMavenLocal`，其 POM 指向 `tavolo-graphics:2.10.0`。

### 改进：`/history status` 顺带显示当前会话

以前它只给全局摘要（会话数、队列计数、保留策略），要看某个群开没开、覆盖范围、缺口得自己写插件调
`ChatHistoryService.status()`。现在：

- **群里执行**：自动带上当前群，追加三行——`作用域：onebot11 / bot=… / 群 …`、
  `采集：开启；服务状态：AVAILABLE；可读：是`、`覆盖：FULL；已知缺口：0；开始采集：11-20 22:31`；
- **控制台执行**：`/history status <平台> <BotID> <群ID>` 同样输出；不带参数仍只看全局；
- 任一段读取失败只影响该段（显示 `采集状态读取失败：…`），其它字段照常输出。

### 性能优化（聊天历史）

1. **写入批：去重从"逐行查"改为"批内聚合查"**。旧实现一批 200 行要 200 次 `SELECT` + 200 次 `INSERT`；
   现在每个作用域一条 `message_id IN (...)` 查出已存在集合，插入走 JDBC batch（一批 2 次往返）。
2. **翻页：覆盖范围不再每页查两次库**。`collectingSince` / `gapCount` / `kind` 加 2 秒 TTL 缓存，
   `note`（快照上界）仍每页现算；翻 200 页少 400 次查询。
3. **清理：新增 `effective_at` 索引**（V2 迁移）。保留期清理与总量淘汰的条件是 `effective_at < cutoff`，
   而 V1 的三个索引都以 `platform` 打头用不上 → 现在由 `ix_history_effective` 兜底，从全表扫变范围扫。
4. **统计：一条 SQL 取两个数**。`COUNT(*)` 与 `COUNT(DISTINCT sender_id)` 合并为一次扫表（原来扫两遍）。
5. **提交屏障：轮询改信号**。`awaitCommit` 不再每 5ms 空转，改为批次提交后用 conflated channel 唤醒。
6. **关键词检索必须限定时间窗（行为变更）**：`keyword` 现在**必须带 `fromInclusive`**，
   且窗口不得超过新增配置 `history.keyword-max-lookback-days`（默认 30 天），否则抛 `InvalidQuery`。
   原因：`text` 是 CLOB，`LIKE '%…%'` 无法走索引，不设窗口等于允许扫整库。**用到关键词查询的插件需要补窗口参数。**

### 修复：含自定义段的消息写不进历史

**症状**（线上）：

```
[WARN ] [HistoryWriteWorker] 历史批次写入失败，第 1 次重试：Class 'top.zoyn.xkbot.api.message.MessageSegment.Custom'
  cannot be serialized as base class 'top.zoyn.xkbot.api.message.MessageSegment' because it has property name
  that conflicts with JSON class discriminator 'type'
[ERROR] [HistoryWriteWorker] 历史批次写入失败（1 条，已放弃并记录缺口）：…
```

**原因**：`MessageSegment` 是多态 sealed 类型，kotlinx.serialization 默认用 `type` 作为类型判别键；
而 `MessageSegment.Custom`（承载未识别段，如 QQ 官方的 markdown/按钮、OneBot 的自定义 CQ 段）恰好有一个
**带后备字段的 `type` 属性**，与判别键同名 → 序列化直接抛异常。其它段的 `type` 是计算属性（无字段），所以只有它炸。
后果比"少一条记录"更糟：一条含自定义段的消息会**让整批（最多 200 条）写入失败**，重试 3 次后放弃并记缺口。

**修复**（`api:core-api`）：给该属性加 `@SerialName("custom_type")`。
序列化后判别键仍是 `type`（值为段的类名），自定义段的原始类型落在 `custom_type`，两者不再冲突；
Kotlin 侧仍是 `segment.type`，**源码与二进制都不受影响**（不加参数的旧插件代码无需重编）。

**测试**：新增 `MessageSerializationTest`（含自定义段的消息往返、常见段类型往返）与
`HistoryRuntimeTest > 含自定义段的消息也能入库`，锁死这条路径。

### 修复：历史表在已有数据库上根本没建出来

**症状**（线上实际报错，启动 1 分钟后出现）：

```
[WARN ] [HistoryRuntime] 保留期清理失败：org.h2.jdbc.JdbcSQLSyntaxErrorException:
Table "XKBOT_HISTORY_MESSAGES" not found; SQL statement:
SELECT XKBOT_HISTORY_MESSAGES.RECORD_ID FROM XKBOT_HISTORY_MESSAGES WHERE ... EFFECTIVE_AT < ? LIMIT 500
```

**原因**：历史表与框架其它表共用同一个 schema，而线上库已经非空。Flyway 的 `baselineOnMigrate`
在非空 schema 上会打一个基线并**跳过基线版本及更早的迁移**，默认基线版本正是 1，而本模块的
`V1__history.sql` 就是建表 DDL —— 于是基线记录写进去了、表一张没建。
（框架主库也有 `baselineOnMigrate`，但它的 `V1__baseline.sql` 是故意空的，DDL 交给 Exposed，所以一直没暴露。）
自动化测试用的是全新建库，schema 为空时 V1 会正常执行，因此没提前发现。

**修复**（`core:history-impl`）：

- Flyway 显式 `baselineVersion("0")`，让 V1 在任何情况下都会执行；
- 启动时自愈：若迁移记录表存在、但 `xkbot_history_messages` 不存在（即被旧版错误基线跳过的库），
  删除本模块自己的迁移记录表后重新迁移。只动 `xkbot_history_schema_history`，不碰任何业务表。
- 新增两条回归用例：`库中已有其它表时 历史表照样建起来`、`已存在空的迁移记录表时 启动会自愈并补建历史表`。

**升级注意**：`1.3.0` 的产物在已有数据库上不可用，请直接用 `1.3.1`（整体替换 `framework/` 与
`xkbot-bootstrap-1.3.1.jar`，见 [部署与升级](deployment-upgrade.md)）。重启后日志应出现
`历史消息表缺失但迁移记录存在…已重置` 的 WARN（旧库自愈），随后 `/history status` 可用。

## 1.3.0

### 版本号 1.2.0 → 1.3.0

本次存在**运行时 jar 集合变化**（新增两个模块、`plugin-api` / `core-api` / `config-impl` / `app` 与两个协议模块都有改动），
且此前所有模块共用 `1.2.0`，只替换部分 jar 时新旧同名同版本、无法分辨，实际已发生过
`NoSuchMethodError: XkBotConfig.getHistory()` 的启动失败。因此升版本号，让 `ls framework | grep 1.2.0` 能直接暴露漏换。

- **升级方式**：整体替换 `framework/` 目录 + `xkbot-bootstrap-1.3.0.jar`，不要按需挑单个 jar。
  完整步骤、skew 症状对照表、非 H2 处置、验证清单与回滚见 [部署与升级](deployment-upgrade.md)。
- **已编译的插件 jar 不需要重新编译**：只做加法，`PluginContext.history` / `web` 都带默认实现，
  `PluginResourceScope.track` 保留旧单参数签名，未往 sealed 层级加子类，也没给已有 data class 构造函数加参数。
  只有想**使用** `context.history`、`webUi` 的插件才需要把 `plugin-api` 升到 `1.3.0` 重编一次。
- **mavenLocal 已发布 1.3.0**：`plugin-api`（透传 `history-api`）、`core-api`、`command-api`、`config-api`、
  `permission-api`、`storage-api`、`web-api`、`qqbot-api`、`history-api`、`image-render`。

### 聊天记录（历史）服务

新增 `api:history-api` 与 `core:history-impl` 两个模块：框架自己采集、持久化、清理聊天记录，插件通过 `PluginContext.history` 只读查询（详见[聊天历史](chat-history.md)）。总结类插件不必自己存消息，插件重载也不丢数据。

- **只读注入、不可替换**：`PluginContext.history` 直接给出 `ChatHistoryService`，不走 `ServiceRegistry`；功能关闭时是 `NoopChatHistoryService`（`status()` 为 `DISABLED`，其余方法抛 `HistoryException.Disabled`），不返回空列表冒充成功。
- **二级开关**：`history.enabled` 默认 `true`，但**会话必须手动开启**（`/history enable`、`/history enable all`）才会采集，默认不记录任何群；会话三态为未配置 / 启用 / 停用，停用后已存历史仍可读。零会话启用时启动会打 WARN。
- **数据与语义**：三张表（消息、会话状态、缺口）由本模块自己的 Flyway location 维护（独立 schema history 表，不与 `qqbot_id_map` 那套建表+补列混用）。作用域键含 `platform` + `botId`，避免不同协议/不同机器人下相同数字 ID 串数据；同作用域内平台消息 ID 唯一去重；入站消息不伪造平台时间（`sentAt=null` + `TimeSource.LOCAL_RECEIVE`）；撤回只打 `recalledAt` 标记、**正文与消息段保留**（撤回不等于删除，是否展示由消费插件按 `recalled` 决定），且与采集开关解耦；消息段复用 `Message`/`MessageSegment` 序列化并另存 `segments_version`。
- **写入路径**：事件回调只入队，单协程批处理写库，队列满有界等待后记 `QUEUE_FULL` 缺口而非静默丢弃；批次失败有限重试，最终放弃时记 `WRITE_FAILED` 缺口并继续后续批次。
- **查询**：`status` / `snapshot` / `query` / `get` / `context` / `statistics`，支持时间区间、发送者、方向、字面量关键词、升降序与不透明游标。快照把分页上界钉在 `(effectiveAt, recordId)`，翻页期间新消息不会造成重复或遗漏；快照创建前等**提交屏障**（不是 sleep），超时明确报 `Unavailable`。`statistics` 忽略分页、拒绝游标。
- **覆盖范围诚实标注**：`HistoryCoverage.kind` 区分 `FULL` / `MENTION_ONLY` / `OBSERVED_ONLY` / `UNKNOWN`。OneBot 记 `FULL`；官方 Bot 读平台侧 `bot_state.recv_msg_setting` 判定（`all` → `FULL`、`only_mention` → `MENTION_ONLY`、`mention_and_context` → `OBSERVED_ONLY`，查不到 → `UNKNOWN`），按会话缓存 5 分钟。判定只看平台给出的设置，不从"收到过非 @ 消息"反推。
- **出站观察复用已有通道**：OneBot 的 `SendObserver` 升级为框架级 `MessageSendObserver`（富字段 `SentMessage`：平台、Bot、会话、消息段、消息 ID、分片序号），官方 Bot 因为整体调用只返回首个 `message_id` 而**按物理分片逐条上报**。状态区分 `CONFIRMED` / `FAILED` / `UNKNOWN`：超时或网络中断标 `UNKNOWN`（可能已送达，不自动重发），服务端明确业务失败标 `FAILED`，两者都只用于诊断、**不写入聊天历史**。观察器异常不影响发送结果，也不诱发重复发送。
- **控制台**：新增 `/history status|enable|disable` 与 `/history enable all`（整棵树需权限 `xkbot.history`，`enable all` 仅控制台来源可用，仅作用于已知会话）。
- **已知限制**：首版只验证 H2（其他驱动启动即报错）；只有群聊；`messageTypes` 过滤未实现；不下载媒体，附件地址可能失效；绕过框架直接请求协议服务的发送不计入历史。

### QQ 官方 Bot（API v2）接入

新增 `protocol:protocol-qqbot` 与 `api:qqbot-api` 两个模块，XkBot 可与 OneBot 并行接入 QQ 官方机器人（[接入说明](qqbot-official.md)）。

- **两种事件接收方式**：WebSocket 网关（默认，无需公网，含心跳、Resume、指数退避重连）与 Webhook（`op 13` 回调地址验证自动应答、`X-Signature-Ed25519` 验签、`op 12` ACK、按推送 ID 去重）。AppSecret 只落 `data/bot-profiles.json` 明文，不进 DTO、审计与日志。
- **老插件零改动可用**：官方只给字符串 `openid`，框架把它映射成稳定的数字 ID（用户从 `1e12`、群从 `2e12` 起，持久化在 `qqbot_id_map` 表），因此事件、权限、冷却、消息计数都沿用原有 `Long` 通道。新增 `QqOfficialIds` 服务供插件反查 openid / union openid / 昵称。
- **`event.reply()` 自动变成合法被动回复**：发送时按「协程上下文 → 最近入站消息 → 事件 ID → 主动消息」四级解析要挂的 `msg_id`，并按次递增 `msg_seq`；窗口（群 5 分钟 5 次、单聊 60 分钟 4 次）用尽时抛带中文提示的 `BotActionException`，除非连接配置开启「允许主动消息」。服务端判定过期（`40034005` / `304103` / `40034128`）时以错误码为准作废该 `msg_id`，开启主动消息则自动降级重发——官方单聊窗口时长文档自相矛盾（页头 60 分钟、`msg_id` 字段 5 分钟），这样无论实际是哪个都不会卡死。
- **群管理**：`setGroupBan`（禁言 / 改期 / 解禁，最长 30 天）、`deleteMessage`（2 分钟内，管理员可撤回普通成员消息）、`handleGroupRequest`（入群审批）通过官方接口实现；`setGroupWholeBan` 明确抛出不支持异常并指引改用按成员禁言（官方变更记录只提供「查询/设置用户禁言」，无全员禁言写入接口）；群成员列表、踢人、群黑名单需平台白名单（无权限时错误码 `11253` 转成中文提示）；官方无接口的能力（设管理员、改名片、改群名、退群）继续抛 `UnsupportedOperationException`。
- **新事件**：入群申请同时发布既有的 `GroupRequestEvent`（`flag` 里编码群 / 成员 / 申请 ID，`accept()`/`reject()` 直接可用）与携带风险提示、验证问答的 `QqGroupJoinRequestEvent`；另有 `QqJoinAutoApprovedEvent`、`QqFriendRemoveEvent`、`QqGroupReceiveSwitchEvent`、`QqC2cReceiveSwitchEvent`、`QqInteractionEvent`（按钮互动，未应答时自动兜底 ACK）。这些新事件直接实现 `BotEvent`，不进入 sealed 层级，不影响已有插件的穷举 `when`。
- **专有能力服务**：`QqGroupAdmin`（禁言状态、批量禁言、入群申请列表、群黑名单、机器人群内状态）与 `QqSegments`（原生 Markdown、按钮 keyboard、群文件段，以 `Custom` 段承载，不修改 `MessageSegment` sealed 层级）。
- **控制台**：连接配置新增「QQ 官方 Bot · API v2」类型（AppID / AppSecret / 接收方式 / 群成员事件 / 按钮互动 / 主动消息），连接与群组页显示「QQ 官方」卡片；新增 `/qqid` 命令（`bots` / `user` / `group`，服务器终端与 Web 命令框可用，QQ 群与私聊来源拒绝）用于 openid ↔ 数字 ID 对照。
- **默认 Bot 选择**：插件默认 `BotClient` 优先取 OneBot 的 Bot，避免老插件拿到官方 Bot 后用映射 ID 主动发送失败。
- **已知限制**：官方推送的群消息不含「@机器人」片段，命令前缀必须位于消息开头，因此不额外插入 `@` 段；依赖 `@` 判断的插件建议改用 `GroupMessageEvent.subType`（`normal` / `all_message`）。全量群消息模式会推送群里所有消息，副作用见接入说明。

- **传输引擎统一为 CIO**：OneBot 与 QQ 官方 Bot 的 Ktor 客户端都改用 CIO 引擎，运行期不再引入 `ktor-client-okhttp`。原因是 LuckPerms 自带 OkHttp 3.14.9，而 Ktor 3.4 的 OkHttp 引擎需要 5.3.2，两者同处一个隔离类加载器会把 `okhttp3.*` 包撕成两半，表现为关闭 WebSocket 时 `NoClassDefFoundError: okhttp3/internal/http2/StreamResetException`。OkHttp 现仅供 LuckPerms 自己使用。部署时需替换 `xkbot-bootstrap-*.jar`（`libs.json` 变更）与两个协议模块 jar。
- **QQ 官方 Bot 关停更干净**：`shutdown()` 现在会显式停止 QQ 适配器（关闭 WS 连接、Webhook 监听与独占的 HttpClient），网关循环把协程取消视为正常退出，不再打印 `Job was cancelled` 的 WARN。

### Web 控制台重写

前端与大部分后端接口按 [DESIGN.md](web-ui-v2/DESIGN.md) / [API-CONTRACT.md](web-ui-v2/API-CONTRACT.md) 重写，使用说明见 [web-console.md](web-console.md)。

- **新前端**：`core/web-console/ui/`（pnpm workspace：`apps/console`、`packages/tokens`、`packages/ui`、`packages/plugin-sdk`），React 19 + TypeScript + Vite + TanStack Router / Query + React Aria Components + CSS Modules。产物输出到 `core/web-console/src/main/resources/web/`，Gradle 任务 `uiInstall` / `uiBuild` 接入 `processResources`，`-PskipUi=true` 或 `XKBOT_SKIP_UI=1` 跳过。开发用 `pnpm dev`（代理到 8090）或 `pnpm dev:mock`（内置 mock）。
- **会话与安全**：登录后下发 HttpOnly Cookie 会话（HTTPS 下 `__Host-xk_session`，本机 HTTP 下 `xk_session`），`Authorization: Bearer` 仍可用；Cookie 鉴权的写请求和全部 WebSocket 握手校验 `Origin`（新配置 `web-console.public-url`）；统一设置缓存头与安全响应头（`no-store` / `immutable`、nosniff、Referrer-Policy、CSP、HTTPS 下 HSTS）。
- **真实客户端 IP**：新配置 `web-console.proxy { trusted-proxies, client-ip-header }`，只有对端是可信代理时才读转发头；限流、封禁、审计、会话记录都用解析后的 IP。`trusted-proxies` 为空却收到 `X-Forwarded-For` 时打印一次警告。
- **实时**：WebSocket 心跳（30 秒 ping、60 秒超时）；新增 `/ws/events` 统一事件通道（`plugin.state`、`bot.state`、`requests.changed`、`ui.manifest.changed`、`audit.appended` 等）。
- **审计**：记录操作者（actor）；新增 `auth.origin` 类型。
- **新接口**：`/api/overview`（11 条检查规则：Bot 断开、插件加载失败 / 运行异常、ERROR 日志、派发 P95、堆内存、磁盘、LuckPerms、待处理申请、鉴权失败、部署安全）；`/api/requests`（好友 / 加群申请列表与处理，支持批量）；`/api/plugins` 增加 `state`、`file`、`commands`、`resources`、`pages`、`error` 字段，新增 `/api/plugins/failures`（加载失败列表）。
- **插件页面**：新增 `api:web-api` 模块与 `webUi {}` DSL，插件可注册页面、总览小组件、数据源与动作；接口 `/api/ui/manifest`、`/api/plugins/{id}/ui/**`、`/plugin-assets/**`；`@Config` 字段加 `@WebField` 自动生成配置表单（Tier 0）；Tier 2 自定义页面默认 Shadow DOM 隔离，`web-console.plugin-isolation = "iframe"` 可全局改为 iframe。示例 `samples/echo-plugin`（Tier 1 页面与小组件）、`samples/custom-page-plugin`（Tier 2 词库编辑器），开发说明见 [plugin-web-pages.md](plugin-web-pages.md)。
- **部署建议**：公网访问改为推荐 HTTPS 反向代理 + CDN（DESIGN §5），不再推荐 IP 白名单。白名单代码、`ip-allow-list` 配置和 `/web` 命令保留，保持为空即不生效；新界面不提供白名单管理。
- **配置表单自动打码密钥**：插件配置表单对任意已登录账号可读。没标 `@WebField(secret = true)` 的字段，名称像密钥时（`apiKey`、`botToken`、`password` 等）也会打码；`list` / `json` 字段内部的密钥（如供应商列表的 `apiKey`、`headers.Authorization`）同样打码，保存时按 `id` / `name` / `key` 还原。
- **插件升级与仓库外项目**：[plugin-web-pages.md](plugin-web-pages.md) 新增 §8 给现有插件加页面（含仓库外项目的 Gradle 与 Tier 2 前端配置）、§9 旧插件升级须知、§10 常见问题。升级时整体替换 `framework/` 目录（新增 `xkbot-web-api-1.2.0.jar`，版本号未变）。
- **表格行内动作不再堆成竖排**：插件 Schema 表格的 `rowActions` 超过 3 个时只平铺前 2 个，其余收进「⋯」菜单（执行链路与按钮完全一致：确认框、模板替换、刷新）。此前动作一多就在窄列里逐行折行，看起来像一排表单按钮。
- **表格列支持弱化 / 截断 / 徽标**：`TableBuilder` 新增 `mutedColumn`（次要信息用弱化色，适合「2 分钟前」这类时间列）、`ellipsisColumn`（超长内容截断并悬浮显示完整值）、`badgeColumn`（值渲染为彩色徽标，`tones` 映射「值 → 色调」，如成功→ok、失败→danger）。`column()` 签名与行为完全未变，未使用新方法的页面 schema 与旧版逐字段一致。见 [plugin-web-pages.md §3.5](plugin-web-pages.md)。
- **徽标自动带状态圆点**：`badge` 节点在 `ok` / `warn` / `danger` 色调下自动渲染前置圆点（与设计规范的状态指示一致），其余色调不带；需要显式控制时用 `dot` 字段覆盖。
- **`table` 恢复旧签名重载**：`UiBuilder.table` 增加了 `DeprecationLevel.HIDDEN` 的旧参数表重载，使按旧版 `web-api` 编译、调用 `table(bind, rowKey, searchable, search, pageSize, empty, id, visibleFor) { … }` 的插件不再抛 `NoSuchMethodError`。新增 `api:web-api` 的 `BinaryCompatibilityTest` 锁定 `table$default` / `column$default` / `TableColumn` 四参构造的精确 JVM 签名，防止再次被无意改动。
- **连接与群组页重做**：概览统计卡（连接总数 / 在线 / 已保存配置 / 异常）、搜索与连接方式、状态筛选工具栏、demo 风格 Bot 卡片；「连接 / 群组 / 申请」三个子页标签恢复。管理员可在页面内新建、编辑、删除连接配置（正向填 URL，反向填监听 host/port/path），改动持久化到 `data/bot-profiles.json` 并立即生效，Token 只写不回显。
- **侧栏插件页面折叠**：页面数 ≥2 的插件在「插件页面」分组里默认折叠，只自动展开当前所在的那个；每行右侧有展开/收起按钮，收起时行尾显示页面数，图标轨道模式下不显示展开按钮。
- **插件分组展开改为手风琴**：手动展开某一组时其他组（包括当前所在插件）自动收起，同一时刻只展开一组；切换页面后回到「只展开当前所在插件」。此前手动选择会逐插件写入 localStorage 永久记住，被手动收起过的插件再也不会自动展开，表现为有的插件能展开、有的永远不展开，且能同时展开多个。
- **插件页「插件日志」不再永远为空**：`MemoryLogAppender` 曾把 logger 名截成末段（`Plugin.xkchat` → `xkchat`）后存入内存缓冲，而插件「关于」页、schema `logView` 与错误卡片的「查看插件日志」都按 `Plugin.{id}` 前缀匹配，永远命中不到，表现为单个插件页看不到日志、但全量实时日志里能看到。现在缓冲保留完整 logger 名，缩短显示改由前端负责（新增 `features/plugin-host/loggerMatch.ts` 统一匹配与显示规则），同时修掉「只看此 Logger」跳转也带截断名的问题。
- **内容区改为定位容器**：`.main` 加 `position: relative`，让表单里 `position: absolute` 的 visually-hidden 元素相对内容区定位并被其 `overflow` 裁掉；`.app` 同时加 `overflow: hidden` 收口。此前这类元素的包含块是文档，会把文档撑到内容总高（实测 698 的视口被撑到 3882），表现为整页能滚、顶栏被滚走。
- **旧内核浏览器的布局兜底**：`100dvh` 相关高度规则改为「`100vh` 兜底 + `@supports` 覆盖」。此前两条声明被压缩器合并成一条，不支持 `dvh` 的浏览器（部分国产 Chromium 内核）整条失效，外壳高度退化成内容高度，表现为整个界面能滚、顶栏被滚走、页面底部留黑。涉及外壳高度、日志视图与终端的高度计算。
- **登出不再产生假鉴权失败**：登出（或被 401 踢下线）时改为先跳转登录页、外壳卸载后再清查询缓存。此前先清缓存会让仍挂载的 8 个查询各自重发一次，审计里就是一批 `auth.fail`；登录页打开时的会话探测（`/api/auth/me` 未登录 401）也不再写审计。
- **鉴权失败限流只惩罚真正的探测**：带会话凭据但已失效（残留 Cookie / 过期 Bearer）的 401 只审计、不计入限流，避免用户掉线后反复切窗口把自己 429 / 封禁；完全不带凭据的请求照常计数与封禁。
- **入口安全码（可选）**：新配置 `web-console.entry-code`（4–64 位字母 / 数字 / `_` / `-`，空 = 不启用）。启用后浏览器必须先访问 `/<安全码>` 换入口 Cookie（HTTPS 下 `__Host-xk_entry`，本机 HTTP 下 `xk_entry`，180 天），未解锁时首页、静态资源、`/api/**`、`/ws/**`、`/setup` 一律 404（最小 HTML，不暴露控制台存在）；`Authorization: Bearer` 调用不受影响。启动日志 WARN 打印入口地址，非法值按未启用处理。见 [web-console.md](web-console.md#入口安全码)、API-CONTRACT §1.8。
- **重置 Web 账号**：新增控制台命令 `web reset`（预览删除数量）与 `web reset confirm`（执行；QQ 群内为 `/web reset`，群聊拒绝执行）。删除全部 Web 账号与登录会话、重新生成安装码并打印初始化横幅，控制台回到 `/setup` 首次初始化流程重新设置管理员。
- **首次初始化**：账号表为空且 `admin-token` 保持默认值时，启动日志打印一次性安装码，打开控制台自动进入初始化页 `/setup`，填写安装码后自行设置超级管理员的用户名和密码并直接登录。新接口 `GET/POST /api/auth/setup`（API-CONTRACT §1.7）。总览「部署安全」检查不再把 `admin-token` 为默认值算作隐患。
- **导航精简**：扩展注册表 `/registry` 和设计规范 `/design` 从侧栏、命令面板、头像菜单和总览小组件区移除，页面保留，手动输入地址可打开。

### 破坏性变化
- **旧前端删除**：`core/web-console/frontend/`（React Router 7 + Tailwind + shadcn/ui）及旧产物已删除，没有过渡开关。
- **会话改为 Cookie**：浏览器端不再把 token 存 localStorage。脚本用 `Authorization: Bearer <token>` 调用不受影响（登录响应仍返回 `token`），WebSocket `?token=` 仍兼容；但通过 Cookie 鉴权的写请求和所有 WebSocket 握手必须带匹配的 `Origin`，否则 403。
- **`IpAllowList` 校验更严格**：IP 必须是完整的 IPv4 / IPv6 字面量，`1.2.3` 这类不完整写法判为非法（以前会被 `InetAddress` 按旧式写法解析成 `1.2.0.3`）。已有配置或动态规则里如有这类写法，需要改成完整地址。
- **`handleFriendRequest` / `handleGroupRequest` 上游失败时抛 `BotActionException`**：以前失败只打 warn 日志，调用方需要 `try/catch`。
- **`scheduler.repeat` 周期任务随插件卸载取消**：插件通过 `scheduler.repeat` 创建的周期任务会登记到插件资源作用域，卸载 / 重载时自动取消。以前依赖任务在卸载后继续运行的插件需要调整。
- **首次启动不再生成 admin 随机密码**：账号表为空且 `admin-token` 为默认值时，日志里打印的是安装码而不是 `admin` 的初始密码，需要到 `/setup` 页设置管理员。依赖从日志抓随机密码的部署脚本，请把 `admin-token` 设为非默认值（自动创建 `admin`，密码为该值）。已有账号的部署不受影响。
- **OneBot 连接改由控制台管理**：连接配置持久化到 `data/bot-profiles.json`，首次启动会从 `config.conf` 里已启用的 `protocol.onebot.forward-ws` / `reverse-ws` 导入一次，此后以该文件为准——再改 `config.conf` 的 onebot 段不会影响运行中的连接，需要在控制台「连接与群组」里增删改。`send-rate-limit` 仍每次从配置读取。注意导入时 `forward-ws.access-token`（含 `${?ONEBOT_TOKEN}` 环境变量值）会以明文写入该文件。

---

## 1.2.0

### 新功能
- **插件配置写回 API（ConfigStore）**：`PluginContext` / `XkBotPlugin` 新增 `configStore`，支持插件在运行时对自己的 HOCON 配置做整体对象级 `load/save/update`。
  - 推荐写法：`config = configStore.update<MyConfig> { it.copy(enabled = false) }`，写盘后立即返回新对象，避免等待异步热重载。
  - 文件路径限制在 `plugins/<id>/` 数据目录内，并使用临时文件 + atomic move 写入，降低热重载读到半截文件的风险。
  - 本版暂不提供 `set("a.b", value)` 局部 path 写入，优先保证 data class 配置模型的类型安全。
- **配置 schema 升级辅助（ConfigDiffReporter）**：解决"框架升级带来新配置项 → 用户已存在的 config.conf 不会自动得到这些键"的对账问题
  - 启动时把内置 `application.conf` 完整快照写到 `data/reference.conf`，作为始终与当前框架版本对齐的"权威范例"，可直接 `diff config.conf data/reference.conf` 看差异
  - 同步对用户 `config.conf` 与内置默认做叶子键级别 diff，把缺失键以单条 WARN 列出（含内置默认值），不动用户文件、不影响启动；HOCON 没有可靠的 round-trip 写（自动覆盖会丢注释 / `${?ENV}` 占位），所以只警告不改写
  - `${?ENV}` 占位（如 `access-token = ${?ONEBOT_TOKEN}`）通过 `setAllowUnresolved=true` 容错；用户 `cooldowns."admin-ops"` 这类自定义额外键不反向报警（diff 单向）
- **图片消息渲染（image-render 模块）**: 基于 Tavolo（Apache-2.0）+ Skiko 的 headless 图片渲染
  - `ImageRenderer`：单线程串行渲染，强制 headless，支持写本地文件返回 `MessageSegment.Image`（同机部署免 base64）
  - `MenuCard`：内置 `menu` 命令菜单 / `keyValue` 状态卡片 / `codeBlock` 代码块三个模板，深色主题
  - `FontProvider`：字体优雅降级（`data/font/` → 系统中文字体 → Skiko 默认）
  - `renderToImageSegmentCached(cacheKey, keepOnlyLatest)`：按内容 SHA-256 命名缓存复用，相同输入永远复用同一文件；`keepOnlyLatest` 让每个逻辑菜单只保留最新一张，避免输出目录无限堆积
  - 详见 [`docs/image-rendering.md`](image-rendering.md)
- **/help 命令菜单支持图片**: `help.render = "image"` 配置开启后 `/help` 总览渲染成图片发送；用户直接发 `/<命令名>` 触发的子命令菜单同样渲染成图，渲染失败自动回退文字
  - command-api 新增 `MenuRenderer` 接口 + `MenuEntry`，核心命令模块不直接依赖图片渲染栈，由 app 层装配 `TavoloMenuRenderer` 注入
- **Web 控制台**: 浏览器管理界面，包含状态、实时日志、插件列表三个面板
  - React 19 + React Router 7 (SPA) + Tailwind 4 + shadcn/ui radix-nova 风格
  - Token 鉴权（HTTP Authorization 头 + WebSocket query 参数）
  - 实时日志通过 WebSocket 推送，自定义 logback `MemoryLogAppender` 收集
  - 默认关闭、仅监听本地，配置见 `xkbot.web-console`
  - IP 白名单（`ip-allow-list`）：公网暴露时名单外来源直接 403；可用 `/web allow|list|remove` 命令运行时动态增删并持久化到 H2，loopback 永久放行、控制台命令不受限作为逃生通道，权限节点 `xkbot.web.admin`（群聊禁用）
  - 三级账号角色（user / admin / superadmin）：superadmin 唯一可创建管理员，防止管理员互踢锁死
  - 审计区分白名单拒绝（`auth.deny`）与 token 鉴权失败（`auth.fail`），便于运营在审计页过滤扫描器流量
  - 控制台 UI：侧栏可折叠（仅图标态）+ 状态持久化、主题切换二态化（light/dark）+ 圆形扩散动画 + 按钮点击旋转特效、HTTP 部署的复制按钮加 execCommand fallback
- **插件 description 字段**: `xkbot-plugin.json` 新增可选 `description` 字段，用于展示插件描述
- **Flag 可选参数**: 命令支持末尾 `-key value` 语法的可选参数，通过 DSL `flag()` / `booleanFlag()` 声明，`ctx.flag()` / `ctx.flagLong()` / `ctx.hasFlag()` 读取
- **命令执行统计**: 记录每个命令的调用次数，持久化到 KV 存储，在 `/status` 中展示 top 10
- **错误信息中文化**: Brigadier 的英文语法错误自动翻译为中文回复用户
- **Unicode 命令参数**: `word()` 参数类型支持中文等 Unicode 字符输入
- **树形命令菜单**: 帮助菜单和子命令菜单改为树形结构展示（K3-A 风格）

### 修复
- **合并转发失败可被插件感知**：OneBot `send_group_forward_msg` / `send_private_forward_msg` 以前收到 `status=failed` 只打 warn，`BotClient.send*ForwardMsg` 返回 `Unit` 导致插件误判成功。新增 `BotActionException`，合并转发响应非 JsonObject、缺少 `status` 或 `status != ok` 时抛出，保留 `action` / `status` / `retcode` / `message` / `wording` 字段，插件可 `try/catch` 后降级提示或重试；普通消息发送和查询动作暂不改变行为。
- **控制台执行 /help 不应走图片菜单**：`help.render = "image"` 模式下控制台 `/help` 拿到 `MessageSegment.Image`，`ConsoleCommandSource.reply` 通过 `Message.contentToString` 渲染图片段为 `[图片]` 字面量打到控制台，对运维毫无用处还易被误认为 bug。`BrigadierCommandRegistry` 新增 `shouldUseImageMenu(source)` 判定，控制台源（`ConsoleCommandSource`）总是走纯文字菜单；`replyOverview` 与 `replyMenuTextOrImage` 都接入该判定。
- **Flag 真正支持任意位置**：`extractFlags` 之前实际只在 payload 末尾匹配，与 `docs/command-system.md` 承诺的"任意位置"不一致；改为基于 token 的全局扫描，仅消费已声明的 flag，未声明的 `-X` 保留原样。开头/中间/末尾/混排都能正确提取，对贪婪参数（`messageRest` / `greedyString`）友好。
- **/help 显示 flag**：`/help` 总览每行尾部追加 `[-name <描述>]` 格式的 flag 提示；用户直接发 `/<命令名>` 触发的子命令菜单开头新增 `flags:` 汇总行；图片菜单（`MenuRenderer`）的 `MenuEntry` 加 `flags` 字段，`TavoloMenuRenderer` 同步在描述行下方展示。
- **事件分派与 WS 读循环线程隔离**: 事件 dispatch 改用独立线程池（每连接一个，CPU×2 取 4~16），与 `Dispatchers.IO` 物理隔离。修复"插件用阻塞调用（如 `HttpURLConnection` 同步请求）饿死 WS 读循环 → echo 路由瘫痪 → 整个 bot 失去响应"的卡死问题
- **修复插件 `context.bot` 启动早期固化为 `NoopBotClient`**: 改用 `LazyBotClient` 透传代理，每次方法调用现取真实 BotClient。之前在 OneBot 连接前注入的 NoopBotClient 会被永久持有，导致插件保存的 `context.bot` 引用无法在 Bot 上线后切换
- **修复账号页 superadmin 被踢回 dashboard**: 改用 `useRequireAdmin` hook 统一放行 admin/superadmin
- **修复账号「我的账号」页 superadmin 角色显示为"普通用户"**: 补三态分支
- **修复主题按钮 spin timer 卸载未清理**: 加 useEffect cleanup + 回调判空
- 修复命令菜单 `menuPath` 包含无效 token 的 bug（输入不存在的子命令时菜单路径错误）
- 修复 `CommandSyntaxException` 时菜单生成逻辑，向上查找最近有子节点的祖先节点

### 改进
- **子命令菜单视觉重做**：原来用单一深色框 + ASCII 树形（`├─ ╰─`）拼接，子命令、参数、描述、flag 全挤一行，视觉密度高。新版按"标题 + 全局选项区 + 子命令卡片"分组排版，每个子命令独立 surface，flag 用 `MenuFlag` 结构化（name / valueLabel / description）替代字符串拼接，避免字体 trim 导致的间距挤压
  - `MenuRenderer` 新增 `renderCommandTree(title, items, subtitle, flags)`；旧 `renderTree(treeText)` 保留兼容
  - `MenuCard` 新增 `commandTree` 模板 + `CommandTreeItem` / `FlagOption` 数据类
  - `BrigadierCommandRegistry.replyMenuTextOrImage` 优先调结构化接口，失败回退 codeBlock，再失败回退文字
- **删除 `/help <name>` 子语法**：与「直接发 `/<命令>` 自动展示菜单」功能重复，统一只保留后者；`/help` 仅保留无参总览。"直接发 /name" 路径同步接入图片菜单（之前只有 `/help` 系列才走图片渲染）
- **ClassLoader 泄漏检测改进**: 单次 5s + `System.gc()` 在 G1 / ZGC 下不可靠且 Kotlin 反射 SoftReference 短暂持有插件类常导致误报，改为 5/10/20 秒三轮检测，每轮 `System.gc()` + `runFinalization()`，三轮都未回收才 warn
- `/status` 输出重新排版：运行时间显示天/时/分，边框分区，新增命令统计区
- `MessageDispatcher` 仅允许 Reply（引用消息）段触发命令前缀跳过，其他非文本段不再跳过

---

## 1.1.0

### 新功能
- LuckPerms v5.5 完整适配（独立 ClassLoader 隔离、check/setNode/unsetNode/listNodes）
- `/lp` 命令路由
- LP EventBus → 框架 EventBus 桥接（NodeAdd/Remove/Clear）
- 冷却系统: 节点级 DSL + 三策略 + KV 持久化 + 管理员豁免 + 自动埋点
- 配置驱动冷却覆盖（`xkbot.cooldowns` HOCON 段）
- 插件配置热重载（NIO WatchService + debounce）

---

## 1.0.0

### 初始版本
- Brigadier 命令系统 + Kotlin DSL
- OneBot v11 正向/反向 WebSocket
- 插件系统（JAR 载体、ClassLoader 隔离、热加载/卸载/重载）
- 权限系统 SPI + noop provider
- 存储系统（HikariCP + Exposed + Flyway + KV）
- 事件系统（SharedFlow、优先级、异常隔离）
- JLine 控制台（Tab 补全、命令历史）
- Bootstrap 启动器（依赖下载 + SHA-256 校验）
