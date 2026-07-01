# XkBot 变更记录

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
