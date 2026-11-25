# XkBot

基于 Kotlin/JVM 的 QQ 机器人框架，采用 OneBot v11 协议，支持插件热加载、权限管理、命令冷却等特性。

## 特性

- **命令系统** — 基于 Brigadier 的 Kotlin DSL，支持中文参数、Flag 可选参数、自动帮助菜单生成
- **插件系统** — JAR 热加载/卸载/重载，ClassLoader 隔离，依赖拓扑排序
- **权限系统** — SPI 架构，内置 LuckPerms v5.5 完整适配
- **冷却系统** — 节点级 DSL，5 种作用域，3 种策略，KV 持久化，管理员豁免
- **配置系统** — HOCON 格式，插件配置热重载，`@Config` 注解自动注入
- **存储系统** — HikariCP + Exposed ORM + Flyway 迁移，插件 schema 隔离
- **事件系统** — 优先级排序，异常隔离，丰富的框架事件
- **协议层** — OneBot v11 正向/反向 WebSocket，消息段完整支持
- **Web 控制台** — 浏览器管理界面（可选启用）：总览检查、实时日志、插件管理、Bot 与申请处理、权限、冷却、账号与审计；插件可注册自己的页面

## 环境要求

- JDK 21+
- OneBot v11 实现（NapCat、Lagrange 等）
- 构建 Web 控制台前端需要 Node.js 20.19+ 与 pnpm 10（只改后端时可跳过，见下）

## 快速开始

```bash
# 构建（会自动执行 pnpm install / pnpm build 构建 Web 控制台前端）
./gradlew assembleRuntime

# 没装 pnpm 或只改后端时跳过前端构建，沿用已有产物
./gradlew assembleRuntime -PskipUi=true   # 或设置环境变量 XKBOT_SKIP_UI=1

# 启动
cd build/runtime
./run-xkbot.sh        # Linux/macOS
run-xkbot.cmd         # Windows
```

首次启动会自动下载依赖，并在运行目录生成 `config.conf` 配置文件（可用 `--config <路径>` 指定其他位置），编辑后重启生效。

## 项目结构

```
api/                  API 层（command/core/permission/config/plugin/storage/web）
core/                 核心实现（brigadier/config/console/cooldown/plugin-loader/storage/web-console）
core/web-console/ui/  Web 控制台前端（pnpm workspace，产物输出到 core/web-console/src/main/resources/web/）
protocol/             协议层（onebot11）
permission-luckperms/ LuckPerms 适配器
bootstrap/            启动器（依赖下载 + ClassLoader 隔离）
app/                  框架入口
samples/              示例插件
docs/                 文档
```

## 文档

- [插件开发指南](docs/plugin-development-guide.md)
- [命令系统](docs/command-system.md)
- [配置参考](docs/configuration.md)
- [权限系统](docs/permission-system.md)
- [事件系统](docs/event-system.md)
- [存储系统](docs/storage-system.md)
- [Web 控制台](docs/web-console.md)
- [插件 Web 页面](docs/plugin-web-pages.md)
- [LuckPerms 安装](docs/luckperms-setup.md)
- [变更记录](docs/CHANGELOG.md)

## 技术栈

- Kotlin 2.3 + Coroutines
- Brigadier (命令解析)
- Hoplite (配置加载)
- HikariCP + Exposed + Flyway (存储)
- Ktor (WebSocket / Web 控制台后端)
- React 19 + TypeScript + Vite + TanStack Router / Query + React Aria Components + CSS Modules (Web 控制台前端)
- LuckPerms v5.5 (权限)
- JLine (控制台)
- Logback + Jansi (日志)

## 许可证

私有项目，未经授权不得使用。
