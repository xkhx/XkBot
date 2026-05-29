# XkBot Web 控制台

XkBot 内置的浏览器管理界面，可查看 Bot 状态、实时日志、插件列表与命令统计。

## 特性

- **登录页**: 极简卡片设计，token 写入 localStorage
- **状态面板**: 版本、运行时间、Bot 列表、命令统计 top 5、派发延迟（avg/P95/peak）
- **日志面板**: 实时 WebSocket 推送 + 级别过滤 + 暂停 / 清空 / 自动滚动
- **插件面板**: 插件列表，展示 ID / 名称 / 版本 / 描述 / 作者 / 依赖 / 权限节点
- **深色主题**: 默认深色配色，shadcn/ui radix-nova 风格

## 启用

编辑 `data/config.conf`：

```hocon
xkbot {
  web-console {
    enabled = true
    host = "127.0.0.1"
    port = 8090
    admin-token = "你的强密码"
    allow-remote = false
    enable-log-stream = true
  }
}
```

启动框架后浏览器访问 `http://127.0.0.1:8090`，输入 token 进入控制台。

## 配置项

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `enabled` | Boolean | `false` | 是否启用 Web 控制台 |
| `host` | String | `"127.0.0.1"` | 监听地址 |
| `port` | Int | `8090` | 监听端口 |
| `admin-token` | String | `"change-me"` | 访问令牌（生产务必修改，建议 ≥ 16 字符）|
| `allow-remote` | Boolean | `false` | 是否允许远程访问。`false` 时若 `host = "0.0.0.0"` 会被强制改回 `127.0.0.1` |
| `enable-log-stream` | Boolean | `true` | 是否启用 `/ws/logs` 实时日志推送 |
| `ip-allow-list` | List\<String\> | `[]` | IP 白名单（静态），精确 IP 或 CIDR 网段（IPv4/IPv6）；留空 = 不限制。运行时还可用 `/web` 命令动态增删，见下方 [IP 白名单](#ip-白名单) |

## API 接口

所有 `/api/**` 与 `/ws/**` 都需要 token 鉴权：
- HTTP 请求：`Authorization: Bearer <token>`
- WebSocket：`?token=<token>` query 参数（浏览器原生 WS API 无法自定义请求头）

| 接口 | 方法 | 说明 |
|------|------|------|
| `/api/status` | GET | 框架状态（版本/运行时间/Bot/插件数）|
| `/api/plugins` | GET | 已加载插件列表 |
| `/api/stats` | GET | 命令统计 + 派发延迟 |
| `/api/logs/recent?limit=N` | GET | 最近 N 条日志 |
| `/ws/logs` | WS | 实时日志流 |

## 安全

- 默认仅监听 `127.0.0.1`，不暴露公网
- 启动时若 token 仍是 `change-me` 会日志告警
- 启动时若 `allow-remote = true` 但 token 长度 < 16 会日志告警
- 生产部署如需开放公网，强烈建议放在 HTTPS 反向代理（Nginx + Let's Encrypt）后

## IP 白名单

公网暴露时，白名单是鉴权之前的第一道防线：名单外的来源 IP 直接 403，连登录路径都进不来，把扫描器 / 爆破挡在最外层。

### 语义

- **静态规则**（config 的 `ip-allow-list`）与**动态规则**（命令写入，持久化到 H2）合并生效
- **全空 = 放行所有**（不启用白名单），避免全新部署把人锁死
- 一旦存在任意规则即生效，名单外来源一律 403
- **loopback（`127.0.0.1` / `::1`）永久放行**，保证 SSH 隧道 / 本机访问不被锁死
- **控制台命令不受白名单限制**，是逃生通道：万一把自己的 IP 配错锁在外面，仍可在服务器控制台用 `/web` 救回来

规则支持精确 IP 与 CIDR 网段（IPv4 / IPv6）：

```hocon
web-console {
  ip-allow-list = ["203.0.113.5", "198.51.100.0/24", "2001:db8::/32"]
}
```

### 用命令动态管理

权限节点 `xkbot.web.admin`。**仅控制台与授权私聊可用，群聊里执行直接拒绝**（白名单是访问控制，不应在群里公开操作）。

| 命令 | 说明 |
|------|------|
| `/web list` | 列出当前白名单（区分静态 / 动态规则）|
| `/web allow <ip>` | 添加 IP / CIDR 到动态白名单，写入前校验格式 |
| `/web remove <ip>` | 从动态白名单移除（静态规则不可删，需改配置文件重启）|

动态规则持久化到 H2 表 `xkbot_web_ip_allow`，重启不丢；增删后立即生效，无需重启。

控制台来源天然拥有 `xkbot.web.admin`（`hasPermission` 对控制台永真）；私聊使用需给对应 QQ 显式授权该节点。

## 开发

前端代码在 `core/web-console/frontend/`（React 19 + React Router 7 SPA + Tailwind 4 + shadcn/ui）。

### 开发期热重载

```bash
cd core/web-console/frontend
pnpm install
pnpm run dev    # 启动 Vite dev server (5173)，proxy 到本地框架的 8090 端口
```

修改前端代码自动热重载。后端配置 `web-console.enabled = true` 后，框架的 `/api` 与 `/ws` 接口走 proxy。

### 构建产物

```bash
cd core/web-console/frontend
pnpm run build
```

执行后：
1. React Router 把 SPA 产物打到 `frontend/build/client/`
2. `scripts/copy-to-resources.mjs` 把产物拷到 `core/web-console/src/main/resources/web/`
3. Gradle 后续打包 jar 时自动带上这些静态资源

### 添加 shadcn 组件

```bash
cd core/web-console/frontend
npx shadcn@latest add <组件名>
```

会自动写到 `app/components/ui/<组件>.tsx`。

## 不在第一阶段范围

以下功能留给后续阶段：

- 配置查看 / 修改
- 插件启停 / 重载（按钮 + 确认弹窗）
- 群列表 / 发送测试消息
- LuckPerms 权限查看
- 图像调试
- 操作审计日志
