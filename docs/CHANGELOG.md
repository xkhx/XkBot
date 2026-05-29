# XkBot 变更记录

## 1.2.0

### 新功能
- **Web 控制台**: 浏览器管理界面，包含状态、实时日志、插件列表三个面板
  - React 19 + React Router 7 (SPA) + Tailwind 4 + shadcn/ui radix-nova 风格
  - Token 鉴权（HTTP Authorization 头 + WebSocket query 参数）
  - 实时日志通过 WebSocket 推送，自定义 logback `MemoryLogAppender` 收集
  - 默认关闭、仅监听本地，配置见 `xkbot.web-console`
  - IP 白名单（`ip-allow-list`）：公网暴露时名单外来源直接 403；可用 `/web allow|list|remove` 命令运行时动态增删并持久化到 H2，loopback 永久放行、控制台命令不受限作为逃生通道，权限节点 `xkbot.web.admin`（群聊禁用）
- **插件 description 字段**: `xkbot-plugin.json` 新增可选 `description` 字段，用于展示插件描述
- **Flag 可选参数**: 命令支持末尾 `-key value` 语法的可选参数，通过 DSL `flag()` / `booleanFlag()` 声明，`ctx.flag()` / `ctx.flagLong()` / `ctx.hasFlag()` 读取
- **命令执行统计**: 记录每个命令的调用次数，持久化到 KV 存储，在 `/status` 中展示 top 10
- **错误信息中文化**: Brigadier 的英文语法错误自动翻译为中文回复用户
- **Unicode 命令参数**: `word()` 参数类型支持中文等 Unicode 字符输入
- **树形命令菜单**: 帮助菜单和子命令菜单改为树形结构展示（K3-A 风格）

### 修复
- 修复命令菜单 `menuPath` 包含无效 token 的 bug（输入不存在的子命令时菜单路径错误）
- 修复 `CommandSyntaxException` 时菜单生成逻辑，向上查找最近有子节点的祖先节点

### 改进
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
