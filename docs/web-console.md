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
