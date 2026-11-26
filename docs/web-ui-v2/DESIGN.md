# XkBot Web 控制台 v2 · 重设计方案

> 效果展示：[preview.html](preview.html)（单文件，双击用浏览器打开，无任何外部依赖，数据为前端模拟）

## 0. 范围与前提

- **前端完全重写**：视觉、组件、页面结构、前端工程均从零开始，不复用也不参照 `core/web-console/frontend/` 的任何代码与样式。
- **后端契约沿用**：现有 `/api/**`、`/ws/logs` 的 DTO（`StatusDto`、`BotInfo`、`PluginDto`、`AuditEntry`、`LogEvent` 等）、TokenAuth、登录限流与封禁、三级账号角色（`user` / `admin` / `superadmin`）保持不变。新界面需要的能力以**新增接口**的方式补齐，见 §3.7 与 §4。
- **新增能力**：插件自有页面（§3），是本次重写中唯一需要改动框架 API 的部分。
- **公网访问方式**：HTTPS + CDN（§5）。不再使用 IP 访问白名单，新界面不提供白名单管理；后端现有的白名单代码与配置项保留不动，`ip-allow-list` 保持为空即不生效。

---

## 1. 设计方向：「星图 Starmap」

### 1.1 定位

使用者是自托管 Bot 的运营者和插件作者。打开控制台的典型目的依次是：确认 Bot 是否正常 → 出问题时定位（日志 / 审计 / 连接） → 管理插件、权限、冷却与配置。界面因此按**值班台**设计：信息密、层级清楚、状态一眼可辨；品牌感只出现在登录页和少量点缀上。

命名取自项目名「星空」：冷调墨蓝的夜空承载信息，一种暖色「星光金」只标记你此刻关注和要操作的东西。

### 1.2 视觉语言

**色彩**：两套主题共用同一组语义令牌，组件只引用令牌，不写死色值。

| 令牌 | 夜空（默认深色） | 晨光（浅色） | 用途 |
|---|---|---|---|
| `--bg` / `--bg-sunken` | `#0A0D16` / `#070910` | `#F6F5F1` / `#EEEDE7` | 页面底 / 侧栏、日志、输入框等下沉面 |
| `--surface-1/2/3` | `#10141F` `#161B29` `#1D2335` | `#FFFFFF` `#F8F7F3` `#EFEDE6` | 卡片 → 浮层 → 控件底 |
| `--text-1/2/3` | `#E7EAF3` `#A9B0C4` `#7D87A3` | `#191C25` `#4B5163` `#656B7D` | 主文 / 次要 / 辅助（在页面底、卡片、浮层上均 ≥ 4.5:1） |
| `--accent` | `#F5C04E` | `#9A6A07` | **唯一强调色**：选中态、主按钮、焦点环 |
| `--ok` `--warn` `--danger` `--info` | `#3DD6A0` `#FF9F43` `#FF6B7A` `#7AA2FF` | 对应加深值 | 状态，永远配图标或文字 |
| `--plugin` | `#B794F6` | `#7A4CC9` | **插件归属标识**：插件页徽标、插件小组件描边 |

规则：
- 金色只表示「选中 / 主操作」，不用于状态。警告用橙，与金色明确区分。
- `--plugin` 紫色是插件内容的专用标识。用户随时能分清哪些是框架内建、哪些由插件提供。
- 浅色主题的金色加深到 `#9A6A07`，保证白底上的文字对比度。

**字体**：系统中文栈（HarmonyOS Sans SC → MiSans → 苹方 → 微软雅黑）+ 等宽栈（JetBrains Mono → Cascadia Code → Consolas）。不从网络加载字体，内网可用。数字统一 `tabular-nums`；QQ 号、群号、节点名、Logger、路由一律等宽。

**字号**：12 / 13 / 14（正文）/ 16 / 20 / 26。紧凑密度下正文降为 13。

**形状与层级**：圆角 6（控件）/ 10（浮层）/ 14（卡片）。层级靠 1px 边框和表面明度区分，阴影只用于浮层（抽屉、对话框、命令面板、通知）。

**图标**：一套 24 网格、1.6 描边、圆角端点的线性图标。展示页内置了约 50 个，正式版可换成同风格的开源图标库，前提是只用一套。

**动效**：120 / 200 / 320 ms 三档，单一缓动曲线 `cubic-bezier(.2,.7,.2,1)`。只用于状态变化：页面进入、抽屉滑出、新日志行高亮淡出。尊重 `prefers-reduced-motion`。

**密度**：舒适 / 紧凑两档，改变控件高（34 → 28）、表格行高（44 → 34）和卡片内边距，在账号菜单或命令面板切换。

### 1.3 布局结构

```
┌──────────┬──────────────────────────────────────────────────────────────┐
│ ✦ XkBot  │ 面包屑            [ 🔍 搜索 / 执行命令  Ctrl K ] ●1/2在线 ☀ XK │ ← 顶栏 56px
│          ├──────────────────────────────────────────────────────────────┤
│ 总览     │  页面标题                                   [次要] [主操作]   │
│ 运行  ▸  │  说明 · 元信息徽标                                            │
│ BOT   ▸  │  ┌ 待处理（有问题的条目 + 处理按钮；没有问题时显示一切正常）┐  │
│ 治理  ▸  │  └─────────────────────────────────────────────────────────┘  │
│ 插件页面 │  ┌ 卡片 ┐ ┌ 卡片 ┐ ┌ 卡片 ┐ ┌ 卡片 ┐   12 列栅格，最大宽 1560 │
│  每日签到│  └──────┘ └──────┘ └──────┘ └──────┘                        │
│   ├ 看板 │  ┌ 主内容 ───────────────────┐ ┌ 辅助 ─────────┐             │
│   └ 排行 │  │                          │ │               │  详情 → 右侧 │
│  词库编辑│  └──────────────────────────┘ └───────────────┘  检查抽屉    │
│ 系统  ▸  │                                                              │
├──────────┴──────────────────────────────────────────────────────────────┤
│ ● 事件流已连接  Bot 1/2  已运行 3 天   manifest rev 42  最新日志…   v1.3.1 │ ← 状态栏 28px
└─────────────────────────────────────────────────────────────────────────┘
```

- **侧栏**（236px）：按任务分组。「插件页面」分组完全由后端 manifest 动态生成。≥1280px 展开；861–1279px 默认收起为 64px 图标轨道（`[` 键切换）；<860px 变为抽屉。
- **顶栏**：面包屑、命令面板入口、Bot 在线状态胶囊（断开时变橙）、主题切换、账号菜单。
- **内容区**：统一的页头（标题 / 说明 / 元信息 / 操作）+ 栅格。点击列表项默认打开**右侧检查抽屉**，不跳页，保留列表上下文。
- **状态栏**：常驻，显示事件流连接、Bot 在线数、运行时长、manifest 版本、最新一条日志。任何页面都能感知全局状态。

### 1.4 设计原则

1. **状态优先**：每页第一屏回答「现在是否正常」。总览把需要处理的问题集中在顶部的「待处理」列表里，每条附带下一步操作（如「立即重连」「去处理」）。
2. **一页一类任务，细节进抽屉**：列表页不跳转详情页，抽屉承载详情和就地操作。
3. **键盘可达**：`Ctrl+K` 命令面板可跳转任意页面或插件页；输入 `/` 开头直接执行 Bot 命令；所有控件有可见焦点环。
4. **危险操作有摩擦**：卸载、清零、全部重置等需要确认；影响面大的要输入名称确认；确认框注明「会写入审计」。
5. **颜色不单独表意**：状态 = 图标 + 文字 + 颜色。
6. **实时但安静**：WebSocket 推送只做原地数字更新和新行淡出高亮，不弹窗打断。日志在用户上滚时不强制跟随。
7. **插件是一等公民**：插件页面与内建页面共用组件、路由、权限和审计，只靠紫色归属标识区分来源。
8. **零外部依赖**：页面不从公共 CDN 或网络字体服务加载任何资源，全部资源随 jar 发布，离线 / 内网部署可用。这与 §5 用 CDN 加速访问控制台本身不冲突：后者缓存的是控制台自己的静态资源。

### 1.5 技术选型（建议，P0 以 ADR 定稿）

| 层 | 选择 | 理由 |
|---|---|---|
| 框架 | React 19 + TypeScript + Vite（SPA） | 团队熟悉，生态全；SPA 由 Ktor 静态托管，与现状一致 |
| 路由 | TanStack Router | 类型安全的路由与搜索参数；插件页走一条通配路由 `/p/$pluginId/$pageId/$` |
| 数据 | TanStack Query + 原生 WebSocket 封装 | 缓存、轮询、失效统一；事件流驱动失效 |
| 无障碍原语 | React Aria Components | 组合框、表格键盘导航、对话框焦点管理开箱即用，视觉完全由我们定义 |
| 样式 | CSS 变量令牌 + CSS Modules | 零运行时；插件（含 Shadow DOM）直接消费同一组变量 |
| 虚拟化 | @tanstack/react-virtual | 日志、大表 |
| 图表 | 自绘 SVG（条形、迷你折线）；高频时序再引入 uPlot | 体积小，风格可控 |
| 测试 | Vitest + Testing Library；Playwright（E2E + 截图对比）；axe-core | |
| 组件文档 | 应用内 `/design`「设计规范」页 | 组件示例即文档，也是截图回归的来源 |

工程目录（旧前端 `core/web-console/frontend/` 已直接删除，不设过渡期）：

```
core/web-console/ui/                 pnpm workspace
├─ apps/console/                     控制台 SPA
├─ packages/tokens/                  设计令牌（CSS 变量 + TS 常量）
├─ packages/ui/                      组件库
└─ packages/plugin-sdk/              插件前端 SDK：类型、definePage、base.css、mock 宿主
```

---

## 2. 效果展示页的模块与内容

[preview.html](preview.html) 使用 hash 路由，可直接访问 `preview.html#/logs` 等地址。下表列出所有模块；「后端」一列标注真实实现时对接的接口（★ 为需新增）。

| 模块 | 路由 | 展示内容 | 后端 |
|---|---|---|---|
| 登录 | 首次打开 | 星空粒子背景（唯一的品牌时刻，强制夜空主题）、账号密码、限流说明、「跳过登录看预览」 | `POST /api/auth/login` |
| 外壳 | 全局 | 分组侧栏（含徽标计数、异常红点、插件页面分组与 manifest rev）、面包屑、命令面板、Bot 状态胶囊、主题 / 密度、账号菜单、状态栏、通知 | `/api/auth/me`、★`/api/ui/manifest`、★`/ws/events` |
| 总览 | `#/overview` | 「待处理」列表（按严重程度排序，每条带处理按钮；可打开「检查规则」抽屉查看 11 条规则的阈值与当前值）→ 5 张健康卡（Bot 连接、今日消息收 / 发 / 失败、插件启用与加载失败、系统资源、24 小时安全事件）→ Bot 账号（昵称、协议端版本、好友 / 群数）与运行环境（JDK、系统、数据库连接池、磁盘）→ 最近变更 → 告警日志（仅 WARN / ERROR）→ **插件小组件插槽**。**不展示**命令热度和派发延迟，详见 §2.1 | ★`/api/overview`、`/api/audit`、`/ws/logs`、★widgets |
| 实时日志 | `#/logs` | 实时流 / 暂停 / 清空视图 / 导出；搜索、级别筛选（带计数）、Logger 筛选；WARN / ERROR 左侧色条；点击行打开详情抽屉（同 Logger 近期记录、只看此 Logger、复制） | `/api/logs/recent`、`/ws/logs` |
| 命令终端 | `#/terminal` | 输入 / 历史（↑↓）、常用命令、四种结果状态（已执行 / 未匹配 / 冷却中 / 失败）带耗时与 exit code；控制台身份权限警示 | `POST /api/exec` |
| 操作审计 | `#/audit` | 筛选：全部 / 安全事件 / 失败 / 来源；时间、来源、类型、对象、结果、说明 | `/api/audit` |
| 连接与群组 | `#/bots`、`/groups`、`/requests` | 每个物理连接一张卡（正向 / 反向、会话标签、心跳、仅正向可重连）；群表（成员容量条、搜索、发测试消息抽屉）；**申请**：好友申请、加群申请、邀请入群，显示验证信息，可同意 / 拒绝 | `/api/bots`、`/api/groups`、`POST …/messages`、★`/api/requests` |
| 插件 | `#/plugins` | 插件表（状态、命令、页面数、硬依赖、重载 / 加载）；详情抽屉：Web 页面列表与 Tier、**资源作用域计数**、权限节点、依赖警告、卸载（输入 id 确认） | `/api/plugins`、`POST …/load·unload·reload` |
| 权限 | `#/permissions`、`/group` | LuckPerms 状态；按 QQ 查用户：主组、继承链、节点表（值、上下文、到期、来源，继承项不可直接删）；权限组表 | `/api/permissions/**` |
| 冷却 | `#/cooldowns` | 每条规则一张卡（作用域、策略、窗口、容量、持久化、所属插件）；活跃桶实时倒计时进度条；单桶 / 整条规则 / 全部重置 | `/api/cooldowns`、`POST …/reset-*` |
| 配置 | `#/config`、`/plugin/{id}` | 主配置只读分节卡片，敏感字段打码并标「已脱敏」；插件配置**自动表单**（开关、数字、下拉、多行文本，字段说明来自注解） | `/api/config`、★`/api/plugins/{id}/ui/config` |
| 账号与安全 | `#/accounts`、`/sessions` | 账号表与角色徽标；我的会话（当前设备、来源 IP、吊销）。来源 IP 是经 §5 解析后的真实客户端地址。不提供 IP 白名单管理 | `/api/accounts`、`/api/auth/sessions` |
| 扩展注册表 | `#/registry` | 三层机制说明卡、生命周期流程、实时路由表、`ui.manifest.changed` 事件流、插件 HTTP 命名空间；「模拟热重载」与「固定自动页」 | ★`/api/ui/manifest`、★`/ws/events` |
| 设计规范 | `#/design` | 颜色令牌色块、字号阶梯、按钮 / 徽标 / 输入 / 开关 / 分段 / 提示条、对话框与通知示例、快捷键 | — |
| 插件页 · Tier 1 | `#/p/signin/dashboard`、`/ranking` | 由 schema 渲染的统计卡（骨架屏加载）、柱图、操作按钮；排行表（搜索、分页、行内「清零」需输入 QQ 确认并写审计） | ★schema / data / actions |
| 插件页 · Tier 2 | `#/p/wordbank/editor/entry/2` | 插件自带的词库编辑器挂载在 Shadow DOM 中：列表、编辑、多回复、**实时命中测试**（支持正则）；内部子路由 `entry/:id`；「隔离边界」按钮标出 shadow-root 范围 | ★plugin-assets / data / actions |
| 插件页 · Tier 0 | `#/p/echo/_about` | 零代码自动页：命令（可试运行）、权限节点、冷却规则、配置摘要、插件日志 | 既有数据聚合 |
| 不可用占位 | `#/p/gacha/_about` | 插件未加载 / 重载中的占位与「加载插件」按钮 | — |

可以试的交互：

- 在总览把「待处理」逐条处理掉：重连测试号、重新加载 gacha、到「申请」页同意全部申请、对安全事件点「知道了」，列表会变成「一切正常」。
- 在「扩展注册表」点「模拟热重载 signin」：侧栏签到项变灰并转圈 → 事件流出现 `plugin.state` / `ui.manifest.changed` → 1.6 秒后恢复，rev +2，正在看的签到页自动回来。
- 在插件详情里卸载「词库问答」：被拒绝，因为「群管助手」硬依赖它（对应 `PluginUnloadResult.DependedBy`）。
- 任意插件页点「查看注册方式」：插件侧 Kotlin / TypeScript 代码、宿主拿到的 manifest 条目、Tier 1 的 schema JSON 并排对照。
- `Ctrl+K` 输入「签到」可跳到插件页；输入 `/plugin list` 回车直接在终端执行。
- 右上角切换主题；账号菜单切换紧凑密度；把窗口缩到 1100px 看图标轨道，缩到手机宽度看抽屉导航。

### 2.1 总览：展示什么、不展示什么

总览只回答两个问题：现在是否正常，有什么需要处理。

**不展示**：命令热度、调用时段分布、派发延迟（平均 / P95 / 峰值）。这些是分析类数据，平时不需要看，放在首屏会挤占异常信息的位置。派发延迟只作为一条检查规则的输入：P95 持续超标时才在「待处理」里出现。后端 `/api/stats` 保留，不删除。

**检查规则**（在后端计算，`GET /api/overview` 直接返回触发的待处理项，前端只负责渲染）：

| 检查项 | 默认触发条件 | 严重程度 | 处理按钮 |
|---|---|---|---|
| Bot 连接断开 | 断开超过 1 分钟 | 危险 | 日志 / 立即重连（仅正向） |
| 插件加载失败 | 最近一次加载失败 | 警告 | 详情 / 重新加载 |
| 插件运行异常 | 近 1 小时 ≥ 5 次 | 警告 | 查看日志 |
| ERROR 日志 | 近 1 小时 ≥ 10 条 | 警告 | 查看日志 |
| 命令派发变慢 | P95 > 50 ms 持续 5 分钟 | 警告 | 查看日志 |
| JVM 堆内存 | 使用率 > 85% | 警告 | — |
| 磁盘剩余空间 | 数据目录所在盘 < 1 GB | 危险 | — |
| 权限后端 | LuckPerms 未连接 | 危险 | 查看权限页 |
| 待处理申请 | ≥ 1 条 | 提示 | 去处理 |
| 安全事件 | 24 小时鉴权失败 ≥ 5 次或有 IP 被封 | 警告 | 审计 / 知道了 |
| 部署安全 | `admin-token` 为默认值；或 24 小时内有非本机来源的明文 HTTP 请求；或可信代理转发的请求缺少真实 IP 头（§5.3） | 危险 | 查看配置 |

「知道了」只用于安全事件这类事件型提醒，确认后要等出现新事件才会再次提醒。断连、加载失败这类状态型问题不能忽略，只能修复后消失。

**已定事项**：

- **总览不支持自定义布局**：去掉统计数据后，总览剩下的内容是每个人都需要看的，没有必要按人定制，做了还要引入卡片注册表、布局持久化和多设备同步。唯一会因人而异的是插件小组件，以后插件小组件多起来，可以只给这一块加显示 / 隐藏开关。
- **阈值先作为后端常量**：规则和阈值只在后端实现一份，检查规则抽屉以只读方式展示。以后要让阈值可配置，只需在 `config.conf` 增加 `web-console.overview` 配置节，前端不用改。
展示页由 `preview-src/` 下的片段按序号拼接生成（便于编辑）。修改片段后执行 `bash docs/web-ui-v2/build-preview.sh` 重新生成。

---

## 3. 插件自有页面机制

### 3.1 目标

- 插件作者**不必懂前端**也能给自己的功能做管理页；需要复杂交互时，也可以自带前端。
- 页面的生命周期**跟随插件**：插件启用时出现，禁用 / 卸载时随资源作用域自动回收；热重载时浏览器不刷新，导航自动更新。
- 鉴权、审计、主题、错误隔离由**宿主统一负责**，插件绕不过去，也不需要自己实现。

### 3.2 三层能力

| | Tier 0 · 自动页 | Tier 1 · 声明式页面 | Tier 2 · 自定义页面 |
|---|---|---|---|
| 插件要写什么 | 什么都不写 | Kotlin DSL：布局 + 数据源 + 动作 | Kotlin 注册 + 一个 ESM 前端入口 |
| 谁来渲染 | 宿主 | 宿主（用控制台自己的组件库） | 插件（任意框架或原生 DOM） |
| 适合 | 每个插件都有的「关于 / 配置 / 日志」 | 看板、排行、表单、批量操作（多数场景） | 编辑器、可视化、拖拽等复杂交互 |
| 主题 / 密度 / 无障碍 | 自动 | 自动 | 继承 CSS 令牌，其余自理 |
| 路由 | `/p/{id}/_about` | `/p/{id}/{page}` | `/p/{id}/{page}/*`（子路径归插件） |

### 3.3 后端 API（新增 `api:web-api` 模块）

纯接口模块，不依赖 Ktor。`plugin-api` 以 `api(...)` 依赖它，插件仍只需 `compileOnly(plugin-api)`。

```kotlin
package top.zoyn.xkbot.api.web

enum class WebRole { USER, ADMIN, SUPERADMIN }          // 对应 Web 账号角色，与 LuckPerms 无关

interface WebUi {
    /** Web 控制台未启用时为 false；此时所有注册调用为 no-op，插件无需判断 */
    val available: Boolean
    fun page(page: WebPage): AutoCloseable
    fun widget(widget: WebWidget): AutoCloseable
    fun dataSource(name: String, minRole: WebRole = WebRole.USER, handler: suspend (WebCall) -> Any?): AutoCloseable
    fun action(name: String, minRole: WebRole = WebRole.ADMIN, audit: Boolean = true, handler: suspend (WebCall) -> ActionResult): AutoCloseable
    /** 推送到 /ws/events 的 plugin.{id}.{topic}，用于让页面刷新数据 */
    fun publish(topic: String, payload: Any? = null)
}

sealed interface WebPage {
    val id: String; val title: String; val icon: String?; val minRole: WebRole; val navOrder: Int; val keywords: List<String>
    data class Schema(…, val layout: UiNode) : WebPage                    // Tier 1
    data class Custom(…, val entry: String, val isolation: Isolation = Isolation.SHADOW) : WebPage   // Tier 2
}
enum class Isolation { SHADOW, IFRAME }

interface WebCall {
    val account: WebAccount                          // 当前登录的 Web 账号（用户名、角色）
    fun query(name: String): String?
    suspend fun <T : Any> body(klass: KClass<T>): T
}
```

接入点：

- `PluginContext` 新增 `val web: WebUi`。`JarPluginManager.loadOne` 为每个插件创建一个绑定了插件 id 与 `PluginClassLoader` 的门面并注入；`StubPluginContext` 提供 no-op 实现，现有测试不受影响。
- `XkBotPlugin` 新增 `webUi { … }` 构建器（展示页「查看注册方式」里有完整示例）。其中每次注册返回的 `AutoCloseable` 都自动 `resourceScope.track(...)`，与 `commands {}`、`on<E> {}` 一致。
- 实现放在 `core:web-console` 的 `WebUiRegistry`，由 `BootstrapMain` 注入插件管理器。

**为什么在代码里注册，而不是写进 `xkbot-plugin.json`**：页面离不开数据源和动作处理器，二者都是运行时对象。放在代码里，页面与处理器同生同灭，不会出现「声明了页面但处理器没注册」的不一致。

### 3.4 注册与生命周期

1. `onEnable` 中调用 `webUi { page(…); dataSource(…); action(…) }`。
2. 注册表登记条目，校验页面 id（`[a-z0-9-]{1,32}`，`_` 开头保留给宿主）与插件内唯一性，冲突时 fail-fast 并报出插件 id。
3. `manifestRev += 1`，向 `/ws/events` 推送 `ui.manifest.changed`。
4. 已打开的控制台重新拉取 `/api/ui/manifest`，刷新侧栏、命令面板索引与路由表，浏览器不刷新。
5. 插件禁用：框架先 cancel 插件作用域，再 `resourceScope.closeAll()`，注册项随之移除，rev 再次 +1。正在查看该插件页面的用户看到「插件正在重载 / 已卸载」占位；同一插件重新登记同 id 页面后自动恢复。
6. 注册表不缓存插件 `ClassLoader` 的强引用，条目关闭即释放，避免触发现有的 ClassLoader 泄漏检测告警。

### 3.5 路由

| 路径 | 归属 | 说明 |
|---|---|---|
| `/`、`/logs`、`/plugins`、`/config` … | 内建 | `/plugins` 是框架的**插件管理**页 |
| `/p/{pluginId}` | 插件 | 重定向到该插件第一个已注册页面，没有则到 `_about` |
| `/p/{pluginId}/_about` | 宿主 | Tier 0 自动页 |
| `/p/{pluginId}/{pageId}` | 插件 | Tier 1 / Tier 2 页面 |
| `/p/{pluginId}/{pageId}/{subpath…}` | 插件 | 仅 Tier 2：子路径原样交给 `ctx.route.subpath`；只有子路径变化时宿主**不重新挂载**，只调用 `onRoute(subpath)` |

- 插件页面集中在 `/p/` 命名空间下，插件 id 全局唯一，插件之间、插件与内建页之间都不会撞路由。
- 深链可分享：未登录先跳登录页，登录后回跳。页面不存在显示 404；插件未加载显示占位，admin 及以上可就地点「加载」。

### 3.6 调用入口

| 入口 | 机制 |
|---|---|
| 侧栏「插件页面」分组 | 由 manifest 生成：单页插件一项，多页插件展开为子项；用户可把只有自动页的插件「固定」到侧栏（存在浏览器本地） |
| 命令面板 | 自动索引页面 `title`、`keywords` 与插件名 |
| 插件详情抽屉 | 列出该插件的全部页面及其 Tier |
| 总览小组件 | `widget(...)` 登记到总览插槽，底部链接跳转到插件页 |
| 页面间跳转 | Tier 1 用 `link` 节点；Tier 2 用 `ctx.route.navigate()`（限本页子路径）或 `ctx.nav.open(path)`（由宿主校验目标路径） |

### 3.7 HTTP 与事件接口

所有接口沿用现有 TokenAuth 与登录限流；插件的接口一律位于 `/api/plugins/{id}/ui` 之下，插件无法注册任意路径。缓存头按 §5.3 统一设置。

| 接口 | 说明 |
|---|---|
| `GET /api/ui/manifest` | 插件页面 + 小组件 + `rev`，按当前账号角色过滤。内建导航由前端写死，不进 manifest |
| `GET /api/plugins/{id}/ui/pages/{page}/schema` | Tier 1 页面的 schema JSON |
| `GET /api/plugins/{id}/ui/data/{source}?…` | 数据源，只读；校验 `minRole` |
| `POST /api/plugins/{id}/ui/actions/{action}` | 动作；校验 `minRole`（默认 admin），默认写审计 `plugin.action` |
| `GET` / `POST /api/plugins/{id}/ui/config` | Tier 0 配置表单：字段描述 + 当前值 / 写回 |
| `GET /plugin-assets/{id}/{version}/{path}` | Tier 2 静态资源，从插件 ClassLoader 的 `web/` 目录读取；路径带内容 hash，`Cache-Control: immutable` |
| `WS /ws/events?topics=…` | 统一事件通道：`ui.manifest.changed`、`plugin.state`、`audit.appended`、`plugin.{id}.*` |

### 3.8 Tier 1：Schema

节点类型是白名单，v1 控制在约 20 种：

- 布局：`stack`、`grid`（列数或 `"2:1"` 比例）、`card`、`tabs`、`section`
- 展示：`stat`、`kv`、`table`（搜索、分页、列格式、行内动作）、`chart`（bar / line）、`badge`、`markdown`（受限子集）、`alert`、`log-view`（按插件 Logger 过滤）、`empty`
- 交互：`form`（text / textarea / number / switch / select / multiselect / qq / group）、`actions`、`link`
- 特殊：`config-form`（直接嵌入插件配置表单）

数据绑定：节点用 `bind: "source.path"` 引用数据源；页面挂载时并行拉取用到的数据源，可设 `refresh` 轮询；插件 `publish(topic)` 后，订阅该主题的页面自动重新拉取。

动作：`confirm` / `typeToConfirm` 支持 `{field}` 模板，由宿主统一弹确认框；执行结果用宿主通知展示。

兼容：每个 schema 带 `schema: 1`。遇到未知节点类型，只在该节点位置显示「需要更新版本的控制台」，页面其余部分照常渲染；大版本更高时整页提示升级。好处是控制台视觉升级时，所有 Tier 1 插件页面自动跟着升级。

### 3.9 Tier 2：自定义页面

前端契约（`@xkbot/plugin-sdk`）：

```ts
export interface PageContext {
  plugin: { id: string; version: string };
  page: { id: string };
  route: { subpath: string; navigate(subpath: string): void };
  api: {                                                     // 只能访问本插件的 /api/plugins/{id}/ui/**
    data<T>(source: string, query?: Record<string, string>): Promise<T>;
    action<T>(name: string, body?: unknown): Promise<T>;
    subscribe(topic: string, fn: (payload: unknown) => void): () => void;
  };
  ui: { toast(title: string, desc?: string, kind?: "ok" | "info" | "warn" | "danger"): void; confirm(opts: ConfirmOptions): Promise<boolean> };
  nav: { open(path: string): void };
  user: { username: string; role: "user" | "admin" | "superadmin" };
  theme: { mode: "dark" | "light"; density: "comfortable" | "compact"; onChange(fn: () => void): () => void };
}
export interface PageModule {
  mount(root: ShadowRoot | HTMLElement, ctx: PageContext): void | (() => void);   // 返回值为卸载清理函数
  onRoute?(subpath: string): void;
}
export function definePage(m: PageModule): PageModule;
```

隔离：

- **SHADOW（默认）**：宿主动态 `import()` 入口模块，挂进一个 Shadow Root。插件样式不外泄，宿主样式不侵入；CSS 自定义属性能穿透 Shadow DOM，所以插件直接使用 `var(--accent)` 等令牌。宿主的全局重置（`box-sizing` 等）**不会**穿透，SDK 提供 `base.css` 供插件引入。展示页的词库编辑器曾因缺少这条重置导致输入框撑出容器，已在预览中修正。
- **IFRAME**：`sandbox="allow-scripts"`（不含 `allow-same-origin`），`ctx` 通过 postMessage 桥接，宿主代理全部请求。用于来源不完全可信的插件；可通过配置 `web-console.plugin-isolation = "iframe"` 对所有插件强制启用。

安全取舍：安装插件本身就是在服务端运行它的代码，因此默认使用体验更好的 SHADOW。同源脚本的风险主要在于读取凭证，所以 P2 会把会话 token 从 `localStorage` 改为 `HttpOnly; SameSite=Strict` Cookie（经 HTTPS 访问时再加 `Secure`，见 §5.3），插件脚本拿不到 token；同时启用 CSP，禁止内联脚本。

**SHADOW 模式不做接口隔离**：`ctx.api` 只限定本插件命名空间，但插件脚本与控制台同源，可以直接 `fetch` 任意 `/api`，拥有当前登录者的全部前端权限。不完全可信的插件请用 IFRAME，或全局设置 `plugin-isolation = "iframe"`。IFRAME 宿主页 `/plugin-frame.html` 的 CSP 为 `default-src 'self'; script-src 'self'; connect-src 'none'; object-src 'none'; base-uri 'none'`，插件只能经 postMessage 通信。

> 待办（未排期）：后端识别插件脚本发起的请求（例如宿主代发时附带插件标识），从而对 SHADOW 插件做接口级限制。

共享依赖：宿主通过 import map 暴露 `react`、`react-dom/client`、`@xkbot/ui`。插件构建时把它们标为 external，就能复用宿主的组件且不重复打包。这一点需要 P5 先做技术验证；不用 React 的插件不受影响。

插件工程：`web-src/` 用 Vite library 模式构建，产物输出到 `src/main/resources/web/`，由 Gradle 任务串进 `jar`（与现在 web-console 的前端构建方式相同）。SDK 附带 mock 宿主，插件前端可以脱离 Bot 独立开发；开发期可配置 `web-console.dev-overrides.{pluginId} = "http://localhost:5174"`，让控制台从本地 dev server 加载该插件的入口（规划中，后端尚未实现；实现时需在 `/plugin-frame.html` 的 CSP `script-src` 中追加对应 origin）。

错误边界：`mount` 抛错或 10 秒内未完成，显示错误卡片（插件 id、版本、错误信息、「查看插件日志」「重试」），外壳与其他页面不受影响。

### 3.10 Tier 0：自动页与配置表单

自动页聚合框架已有的数据：`PluginDescription`（名称、版本、作者、依赖、权限节点）、`PluginResourceScope.commandNames`、该插件的冷却规则、`Plugin.{id}` Logger 的日志。

配置表单需要两处新增：

- `ConfigInjector` 记录每个 `@Config` 字段的 `KClass` 与文件名；宿主从 kotlinx.serialization 的 `SerialDescriptor` 推导字段列表（类型、可空、默认值、枚举取值）。
- 新增 `@WebField(label, help, secret)` 注解（`@SerialInfo`），用于补充展示文案和敏感字段打码。

保存流程：解码校验 → `ConfigStore.save(...)` → 现有文件监听触发 `ConfigReloadEvent` 热重载 → 写审计 `plugin.config`。校验失败时返回字段级错误，表单就地显示。

### 3.11 权限

- 页面、数据源、动作各自声明 `minRole`，使用的是 **Web 账号角色**，与 LuckPerms 节点无关。默认值：页面 / 数据源 `USER`，动作 `ADMIN`。
- 服务端强制校验；manifest 按角色过滤只是为了让用户看不到无权访问的入口。
- 动作默认写审计。现在的 `AuditEntry` 没有执行者字段，P2 要补上 `actor`（Web 账号名），让插件动作能追溯到人。

---

## 4. 分阶段实施计划

```mermaid
flowchart LR
  D[D HTTPS + CDN 部署]
  P0[P0 决策与工程骨架] --> P1[P1 设计系统与组件库]
  P0 --> P4[P4 插件页面后端]
  P1 --> P2[P2 应用外壳与基础设施]
  P2 --> P3[P3 内建页面重写]
  P2 --> P5[P5 插件页面前端与 SDK]
  P4 --> P5
  P3 --> P6[P6 收尾]
  P5 --> P6
  D -. HTTPS 判断 .-> P2
```

阶段 D 修的是现有控制台放到代理后面就会出现的问题（§5.2），与前端重写无关，可以最先做，也可以与任何阶段并行。

### P0 · 决策与工程骨架

- **目标**：冻结设计方向与技术选型，删除旧前端，新工程能构建并由 Ktor 托管。
- **交付物**
  - 本方案定稿；ADR：路由、无障碍原语库、样式方案、图表、Tier 2 默认隔离方式
  - `core/web-console/ui/` pnpm workspace（`apps/console`、`packages/tokens`、`packages/ui`、`packages/plugin-sdk` 空壳）
  - Gradle 任务 `uiInstall` / `uiBuild`，产物输出到 `src/main/resources/web/`，接入 `processResources`；`-PskipUi=true` 可跳过
  - 删除 `core/web-console/frontend/` 与旧产物；新 SPA 直接挂在 `/`
  - CI：类型检查、lint、构建
- **验收**：`./gradlew assembleRuntime` 后，`/` 显示新版。
- **依赖**：无。

### P1 · 设计系统与组件库

- **目标**：把 §1 落成可复用的令牌和组件。
- **交付物**
  - `packages/tokens`：夜空 / 晨光 × 舒适 / 紧凑，导出 CSS 变量与 TS 常量
  - `packages/ui`：Button、IconButton、Input、Search、Textarea、Select、Combobox、Switch、Segmented、Badge、Chip、Card、Stat、Table（排序、虚拟化、行内动作）、Tabs、Drawer、Dialog / ConfirmDialog（含输入确认）、Toast、Tooltip、Menu、CommandPalette、Callout、Empty、Skeleton、Progress、KV、Timeline、LogLine、BarChart、Sparkline
  - 图标集；应用内 `/design` 设计规范页；截图回归（2 主题 × 2 密度）
- **验收**：每个组件四种组合都有截图基线；可完全用键盘操作；axe 无严重问题；三级文字对比度 ≥ 4.5:1。
- **依赖**：P0。

### P2 · 应用外壳与基础设施

- **目标**：能登录、能导航、数据层和实时通道就位。
- **交付物**
  - 前端：路由（含 `/p/$pluginId/$pageId/$` 占位）、登录 / 登出 / 回跳、角色守卫、类型化 API 客户端（覆盖现有全部 DTO）、TanStack Query 约定、事件流客户端（断线重连、状态栏提示）、外壳（侧栏、顶栏、状态栏、命令面板、检查抽屉、通知、主题与密度持久化）
  - 后端：`GET /api/ui/manifest`（本阶段返回空插件列表）、`/ws/events`、会话改为 HttpOnly Cookie（保留 Bearer 头兼容脚本调用；`Secure` 与 Origin 校验沿用阶段 D 的 HTTPS 判断）、`AuditEntry` 增加 `actor`
- **验收**：登录 → 导航 → 登出全流程；断开后端后状态栏变色并自动重连；`user` 角色看不到写操作入口，直接调写接口返回 403。
- **依赖**：P1 组件；后端部分可在 P0 后与 P1 并行。

### P3 · 内建页面重写

- **目标**：新版覆盖旧版全部功能，并补齐 §2 中的新增交互。
- **交付物**
  - 批次 A（运行）：总览、实时日志（虚拟化）、命令终端、操作审计、连接与群组
  - 批次 B（治理）：插件、权限、冷却、配置（主配置只读）、账号与安全（账号、会话）
  - 后端（总览）：`GET /api/overview` 聚合接口与 §2.1 的检查规则；消息收 / 发 / 失败计数（订阅 `MessageEvent`，在发送路径统计成功与 `BotActionException`）；插件加载失败记录；`PluginErrorEvent` 按插件归因（现在发布处的 `pluginId` 是 `<listener>` / `<runtime>`）；JVM、磁盘、连接池指标；日志 appender 按级别累计计数；Bot 昵称、协议端版本、好友与群数量缓存（来自 `getLoginInfo` / `getVersionInfo` / `getFriendList` / `getGroupList`）
  - 后端（申请）：保存 `FriendRequestEvent` / `GroupRequestEvent` 直到处理或过期；`GET /api/requests`、`POST /api/requests/{id}`（调 `handleFriendRequest` / `handleGroupRequest`，写审计）
  - 每页的 Playwright E2E；旧版功能对照清单（逐项打勾）
- **验收**：对照清单 100% 覆盖；所有写操作都写入审计且带 `actor`；§2.1 每条检查规则都有「触发」和「恢复」两个测试；在 390px 宽度下所有页面无横向溢出，能完成查看与应急操作（重连、重载插件、重置冷却、处理申请）。
- **依赖**：P2。两个批次之间互不依赖，可以并行。

### P4 · 插件页面后端

- **目标**：插件可以注册页面、小组件、数据源、动作，并随生命周期自动回收。
- **交付物**
  - `api:web-api` 模块（§3.3），`plugin-api` 以 `api(...)` 依赖它
  - `PluginContext.web` 与 `XkBotPlugin.webUi {}` DSL；`StubPluginContext` 提供 no-op 实现
  - `core:web-console` 的 `WebUiRegistry`；§3.7 全部接口；`/plugin-assets` 静态资源服务
  - Schema v1 的 Kotlin 模型与 JSON 序列化；**schema v1 冻结**，作为 P5 前端开发的契约
  - Tier 0 配置描述符：`ConfigInjector` 记录字段类型、`@WebField` 注解、配置写回接口
  - 测试：注册、校验、角色拦截、审计、disable 后回收、重载后 manifest rev 递增、ClassLoader 无泄漏告警
- **验收**：`echo-plugin` 登记一个 Tier 1 页面后，`/api/ui/manifest` 能看到它；卸载插件后条目消失，且现有的 ClassLoader 泄漏检测无告警；`user` 角色调用 admin 动作返回 403。
- **依赖**：P0。与 P1、P2、P3 并行；manifest 结构需与 P2 对齐（P2 定义内建部分，P4 填充插件部分）。

### P5 · 插件页面前端与 SDK

- **目标**：外壳能渲染三种插件页，插件作者有完整的工具链和文档。
- **交付物**
  - 外壳：manifest 驱动的「插件页面」导航与命令面板索引、Tier 0 自动页、Tier 1 Schema 渲染器（v1 全部节点 + 未知节点降级）、Tier 2 宿主（动态 import、Shadow DOM / iframe、错误边界、子路由、mount 超时）、总览小组件插槽、重载 / 卸载占位
  - `@xkbot/plugin-sdk`：类型、`definePage`、`base.css`、mock 宿主、Vite 插件预设
  - 示例：`echo-plugin` 增加一个 Tier 1 页面；新增 `samples/custom-page-plugin` 演示 Tier 2
  - `docs/plugin-web-pages.md` 插件页面开发指南
- **验收**：热重载示例插件时浏览器不刷新，2 秒内导航与页面恢复；Tier 2 页面 mount 抛错时只影响该页面；iframe 模式下插件脚本读不到宿主的 `localStorage` 与 Cookie。
- **依赖**：P2（外壳与路由）、P4（接口与 schema v1）、P1（组件）。

### P6 · 收尾

- **目标**：新版功能完整，文档与实际一致。
- **交付物**
  - 旧前端已在 P0 删除；清理残留引用（`docs/WEB-CONSOLE-NEXT-STAGES.md` 等）
  - 性能预算：首屏 JS ≤ 200 KB gzip，在开发机上从打开到可交互 < 1.5 s
  - 无障碍终检；重写 `docs/web-console.md`；更新 `README.md` 技术栈与 `docs/CHANGELOG.md`
- **验收**：默认访问即新版；仓库内没有对旧前端的引用；文档与实际界面一致。
- **依赖**：P3、P5。

### D · HTTPS + CDN 部署

- **目标**：控制台可以安全地放在 CDN 和反向代理后面，限流、封禁、审计和会话记录看到的都是真实客户端 IP。
- **交付物**
  - §5.3 的全部后端改动：可信代理与客户端 IP 解析、缓存头、WebSocket 心跳、安全响应头、启动自检
  - `ClientAddressResolver` 单元测试：不可信来源伪造 `X-Real-IP` / `X-Forwarded-For`、多级 `X-Forwarded-For`、IPv6、头值非法时回退
  - `application.conf` 的 `web-console` 注释改为推荐 HTTPS 反向代理 + CDN，新增 `proxy {}` 配置节（默认为空，行为与现在一致）
  - `docs/deployment-https-cdn.md`：访问链路图、完整 Nginx 与 Caddy 配置、CDN 检查清单（§5.5）、源站保护、常见问题（日志页 WebSocket 连不上、审计来源全是 `127.0.0.1`、登录后马上掉线）
- **验收**
  - 经 CDN 访问时，审计与「我的会话」显示的是真实客户端 IP
  - 一个 IP 连续登录失败被封禁后，另一个 IP 仍能正常登录
  - 绕过 CDN 直连反向代理并伪造 `X-Real-IP` / `X-Forwarded-For`，后端记录的仍是真实来源
  - 日志页 WebSocket 经 CDN 空闲 10 分钟不断开
  - CDN 不缓存任何 `/api/**` 响应；前端发布新版本后，浏览器正常刷新就能拿到新版，不用手动清 CDN 缓存
- **依赖**：无，可以最先做，也可以与任何阶段并行。P2 的 Cookie 会话复用本阶段的 HTTPS 判断。

### 依赖与并行一览

| 阶段 | 依赖 | 可并行 |
|---|---|---|
| P0 | — | — |
| P1 | P0 | P4 |
| P2 | P1（后端部分仅需 P0） | P4 |
| P3 | P2 | P4、P5 |
| P4 | P0 | P1、P2、P3 |
| P5 | P1、P2、P4 | P3 |
| P6 | P3、P5 | — |
| D | — | 全部阶段 |

关键路径是 P0 → P1 → P2 → P5 → P6。P4 的 schema v1 冻结点决定 P5 什么时候能对着真实契约开发；在此之前，P5 可以先对着 mock 数据实现渲染器。

---

## 5. 部署：HTTPS + CDN

公网访问统一走 HTTPS + CDN，不再使用 IP 访问白名单。后端的白名单代码和 `ip-allow-list` 配置项保留不动，列表为空时不生效；§3.7 原计划补充的白名单 HTTP 接口取消，新界面也不提供白名单管理。

### 5.1 访问链路

```text
浏览器 ──HTTPS──▶ CDN ──HTTPS 回源──▶ Nginx / Caddy（:443） ──HTTP──▶ Ktor（127.0.0.1:8090）
```

- Ktor 保持 `host = "127.0.0.1"`、`allow-remote = false`，对外只开放反向代理的 443 端口，8090 不对外。
- 两段都要加密。CDN 到浏览器用 CDN 上配置的域名证书；CDN 回源到反向代理需要源站证书（Let's Encrypt 或 CDN 签发的源站证书）。如果回源走 HTTP，密码和会话 token 会在 CDN 到源站这一段明文传输。
- TLS 在反向代理上终止，Ktor 不处理证书。证书续期、HTTP/2 都交给反向代理。

### 5.2 为什么后端必须改

现在有三处直接把 TCP 对端地址当成客户端 IP：`TokenAuth.clientIp`、登录接口（`AuthRoutes`）和 `WebConsoleServer.serveSpa`，都调用 `stripPort(call.request.local.remoteAddress)`，不读任何转发头。放到同机反向代理后面，所有请求的来源都会变成 `127.0.0.1`，后果如下：

- **一人输错密码，所有人被锁**：`LoginRateLimiter` 按 IP 计数，对回环地址没有豁免。任何人累计失败 30 次，`127.0.0.1` 就会被封禁 30 分钟，管理员自己也登录不了。
- **审计与会话失去来源**：`account.login`、`auth.fail`、`auth.ban` 和「我的会话」里的 IP 全部是 `127.0.0.1`。
- **白名单失效**：`IpAllowStore` 对回环地址永久放行，就算配置了白名单，所有请求也都能通过。也就是说，在代理后面，现有的白名单实现本来就不起作用。

### 5.3 后端改动

| 改动 | 说明 |
|---|---|
| 真实客户端 IP | 新增配置 `web-console.proxy { trusted-proxies, client-ip-header }`。只有当 TCP 对端在 `trusted-proxies`（IP 或 CIDR）内时才读 `client-ip-header`，否则忽略所有转发头，直接用对端地址。头为 `X-Forwarded-For` 时从右往左跳过可信地址，取第一个不可信地址；其他头只取单个值；解析失败时回退到对端地址。三处读取 IP 的代码统一改走新的 `ClientAddressResolver`，限流、封禁、审计和会话记录都用解析结果 |
| HTTPS 判断 | 对端可信时读 `X-Forwarded-Proto`，否则看连接本身是否为 TLS。HSTS、Cookie 的 `Secure` 属性和「部署安全」检查规则都用这个结果 |
| 缓存头 | `/api/**`、`/ws/**` 和 SPA 的 `index.html` 回退：`Cache-Control: no-store`；带内容 hash 的构建产物（Vite 输出的 `assets/*`）和 `/plugin-assets/**`：`public, max-age=31536000, immutable`。现在的 `serveSpa` 和接口都不设缓存头，CDN 会按自己的默认规则缓存 |
| WebSocket 心跳 | `install(WebSockets)` 现在没有设置心跳。改为 `pingPeriod = 30s`、`timeout = 60s`，避免 `/ws/logs`、`/ws/events` 空闲时被 CDN 或反向代理断开。前端断线重连后按游标补拉期间漏掉的数据 |
| Cookie 会话（P2） | 经 HTTPS 访问时使用 `__Host-xk_session; Secure; HttpOnly; SameSite=Strict; Path=/`；本机 HTTP 调试时去掉 `Secure` 和 `__Host-` 前缀，保证本地仍能登录 |
| Origin 校验（P2） | 写操作和 WebSocket 握手校验 `Origin`：配置了 `public-url` 时必须与它一致，未配置时必须与请求的 `Host` 一致。WebSocket 握手不受 `SameSite` 约束，需要这条防跨站劫持 |
| 安全响应头 | HTTPS 下发送 `Strict-Transport-Security: max-age=31536000`；始终发送 `X-Content-Type-Options: nosniff`、`Referrer-Policy: same-origin`、CSP `frame-ancestors 'none'`。由 Ktor 统一设置，不依赖每个部署者的反向代理配置 |
| 启动自检 | `trusted-proxies` 为空但收到带 `X-Forwarded-For` 的请求时，打印一次警告，说明控制台可能在代理后面，但所有来源都会被识别为代理地址 |

推荐配置（反向代理与 Ktor 在同一台机器）：

```hocon
web-console {
  host = "127.0.0.1"
  allow-remote = false
  public-url = "https://bot.example.com"   # 可选，用于 Origin 校验
  proxy {
    trusted-proxies = ["127.0.0.1", "::1"]  # 只信任本机的反向代理
    client-ip-header = "X-Real-IP"
  }
}
```

### 5.4 反向代理

- **真实 IP 交给反向代理解析**。Nginx 用 `real_ip_header` 读取 CDN 提供的客户端 IP 头，`set_real_ip_from` 只列 CDN 的回源 IP 段，再把结果写进 `X-Real-IP` 传给 Ktor。这样 CDN 的 IP 段只在 Nginx 里维护一份，Ktor 只信任本机。
- **WebSocket 需要显式转发升级头**，并把读超时设得比心跳间隔长：

```nginx
location / {
  proxy_pass http://127.0.0.1:8090;
  proxy_http_version 1.1;
  proxy_set_header Upgrade $http_upgrade;
  proxy_set_header Connection $connection_upgrade;  # map $http_upgrade → upgrade / close
  proxy_set_header Host $host;
  proxy_set_header X-Real-IP $remote_addr;           # realip 模块处理后的真实 IP
  proxy_set_header X-Forwarded-Proto https;
  proxy_read_timeout 120s;
}
```

- Caddy 的 `reverse_proxy` 会自动转发 WebSocket，用 `trusted_proxies` 指定 CDN 的 IP 段即可。

### 5.5 CDN 检查清单

- 回源协议为 HTTPS，并校验源站证书；浏览器端 HTTP 自动跳转 HTTPS。
- 开启 WebSocket 支持，确认 CDN 对 WebSocket 的空闲超时大于 30 秒的心跳间隔。
- 缓存规则：遵循源站的 `Cache-Control`；`/api/*`、`/ws/*` 设为不缓存；带 `Set-Cookie` 的响应不缓存。
- 回源时转发 `Cookie` 与 `Authorization` 头。
- 关闭会改写内容的功能（自动压缩混淆 HTML / JS、注入脚本、页面加速改写），它们会破坏 CSP 和资源 hash。
- 登录接口 `/api/auth/login` 可以在 CDN 上再加一层频率限制或 WAF 规则，与后端的按 IP 限流叠加。

### 5.6 源站保护

只靠 CDN 时，攻击者仍可以绕过 CDN 直接访问源站的 443 端口。二选一：

- 防火墙只放行 CDN 回源 IP 段访问 443；
- 让 CDN 回源时带一个密钥头，由 Nginx 校验，不匹配直接返回 444。

源站保护针对的是 CDN 的回源节点，与已经放弃的「用户 IP 白名单」是两回事，不需要维护用户自己的 IP。

---

## 6. 待确认事项

| 事项 | 默认建议 | 影响 |
|---|---|---|
| Tier 2 默认隔离方式 | SHADOW，可配置全局强制 IFRAME | 插件开发体验与安全边界 |
| 会话改为 HttpOnly Cookie | 改，同时保留 Bearer 头兼容 | 依赖 Bearer 的外部脚本需要确认 |
| 插件通过 import map 共享 React | v1 不做：内联 importmap 会被 CSP `script-src 'self'` 拦截，插件自行打包依赖 | 插件包体积略大，但与宿主版本解耦 |
| 移动端范围 | 查看 + 应急操作，不做复杂编辑 | P3 的工作量 |
| 前端框架是否保留 React | 保留 | 选型 ADR；换框架会影响 SDK 的共享依赖方案 |
| CDN 服务商 | 待定 | 境内节点要求域名完成 ICP 备案；各家传真实 IP 的头名称、WebSocket 支持和空闲超时不同，决定 §5.4 的具体配置 |
| 源站保护方式 | 防火墙只放行 CDN 回源 IP 段 | 回源 IP 段由 CDN 公布、会变动，需要定期同步；密钥头方式不用同步 IP，但要求 CDN 支持自定义回源头 |
