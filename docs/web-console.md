# XkBot Web 控制台

XkBot 内置的浏览器管理界面，后端是 `core/web-console` 模块里的 Ktor（CIO）服务，前端是 `core/web-console/ui/` 下的单页应用，构建产物随 jar 一起分发。

设计与契约：[DESIGN.md](web-ui-v2/DESIGN.md)（视觉、布局、插件页面机制、部署）、[API-CONTRACT.md](web-ui-v2/API-CONTRACT.md)（新增与变化的接口）。

## 功能概览

| 页面 | 内容 |
|------|------|
| 总览 `/overview` | 检查规则给出的待处理问题（11 条：Bot 断开、插件加载失败、插件运行异常、ERROR 日志、派发延迟 P95、堆内存、磁盘空间、权限系统未就绪、待处理申请、鉴权失败、部署安全隐患，阈值为后端常量，见 `overview/OverviewRules.kt`），以及 Bot、插件、环境等概况和插件小组件 |
| 日志 `/logs` | `/ws/logs` 实时推送，按 logger / 级别 / 关键字过滤 |
| 终端 `/terminal` | 在网页上执行框架命令（admin） |
| 审计 `/audit` | 登录、鉴权失败、封禁、写操作等记录，带操作者（actor）与来源 IP |
| Bot `/bots` | Bot 连接状态与重连；群列表与发送测试消息；好友 / 加群申请处理 |
| 插件 `/plugins` | 插件列表与详情（状态、命令、资源、页面数），加载 / 卸载 / 重载，加载失败列表 |
| 权限 `/permissions` | 内置 xkperm：按 QQ 查询节点与继承，节点可限全局/指定群并设有效期；权限组增删改与权重；判定测试面板（解释某节点为什么允许/拒绝） |
| 冷却 `/cooldowns` | 冷却规则与条目查看、重置 |
| 配置 `/config` | 框架配置只读查看（敏感字段打码）；插件配置表单（Tier 0，见下文） |
| 账号 `/accounts` | 账号管理（admin）、我的会话 |
| 插件页面 `/p/<插件 id>/...` | 插件自己注册的页面 |

另有两个面向插件开发者的页面不在侧栏、头像菜单和命令面板里，登录后直接输入地址打开：扩展注册表 `/registry`（路由表、manifest 事件流、插件 HTTP 命名空间）和设计规范 `/design`（设计 token 与组件）。

界面有深色 / 浅色两套主题和舒适 / 紧凑两种密度，支持命令面板，窄屏下可查看和做应急操作。

## 启用与配置

编辑运行目录下的 `config.conf`（启动参数 `--config <路径>` 可指定其他位置；首次启动时自动生成）：

```hocon
xkbot {
  web-console {
    enabled = true
    host = "127.0.0.1"
    port = 8090
  }
}
```

启动后访问 `http://127.0.0.1:8090`。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `enabled` | Boolean | `false` | 是否启用 |
| `host` | String | `"127.0.0.1"` | 监听地址 |
| `port` | Int | `8090` | 监听端口 |
| `admin-token` | String | `"change-me"` | 只在账号表为空（首次启动）时使用。保持 `change-me`（或留空）时不建账号，改为在启动日志打印安装码，在 `/setup` 页自行设置管理员（推荐）；设为其他值则自动创建 `admin` 账号，密码就是这个值（兼容脚本部署） |
| `allow-remote` | Boolean | `false` | 是否允许远程直连。`false` 时若 `host = "0.0.0.0"` 会被强制改回 `127.0.0.1` |
| `entry-code` | String | `""` | 入口安全码，4–64 位字母、数字、`_`、`-`。留空不启用；非空时浏览器必须先访问 `/<安全码>` 解锁，详见 [入口安全码](#入口安全码) |
| `enable-log-stream` | Boolean | `true` | 是否启用 `/ws/logs` |
| `public-url` | String | `""` | 控制台对外地址，如 `"https://bot.example.com"`。配置后写请求与 WebSocket 握手的 `Origin` 必须与它一致；留空则要求 `Origin` 与请求的 `Host` 一致 |
| `plugin-isolation` | String | `"shadow"` | 插件自定义页面（Tier 2）的隔离方式：`shadow`（Shadow DOM，只隔离样式，不是安全边界）或 `iframe`（全局强制 iframe 沙箱，严格 CSP）。装了来源不可信的第三方插件时建议用 `iframe` |
| `proxy.trusted-proxies` | List\<String\> | `[]` | 可信反向代理的 IP 或 CIDR。只有 TCP 对端在列表内时才读取真实 IP 头和 `X-Forwarded-Proto`；为空则不采信任何转发头 |
| `proxy.client-ip-header` | String | `"X-Real-IP"` | 承载真实客户端 IP 的请求头。填 `X-Forwarded-For` 时从右往左跳过可信地址，取第一个不可信地址 |
| `ip-allow-list` | List\<String\> | `[]` | IP 白名单，已不再推荐，保持为空即不生效，见 [IP 白名单（旧部署）](#ip-白名单旧部署) |

## 入口安全码

给控制台加一道「暗号门」：只有知道地址的人才找得到控制台，扫描器和搜索引擎看到的就是普通的 404。

```hocon
xkbot {
  web-console {
    entry-code = "my-private-gate-2026"
  }
}
```

- 合法值 4–64 位字母 / 数字 / `_` / `-`；留空 = 不启用，行为和没有这个功能完全一致。填了非法值会按不启用处理，并在启动日志 WARN 一次（避免把自己锁在外面）。
- 启用后启动日志会 WARN 一行入口地址，例如 `Web 控制台入口安全码已启用，浏览器需先访问 http://127.0.0.1:8090/my-private-gate-2026 解锁`。地址基址优先用 `public-url`。
- **没解锁时一切请求都是 404**：首页、静态资源、`/api/**`、`/ws/**`、`/setup` 都一样，返回最小 HTML 的 404 页，不暴露控制台的存在。
- 例外：插件沙箱 iframe 需要的 `GET/HEAD /plugin-assets/` 与 `/plugin-frame.js` 始终放行（iframe 子请求不一定带入口 Cookie）。它们只是静态资源，不含任何接口。
- 解锁：浏览器访问一次 `/<安全码>`，服务端下发入口 Cookie（HTTPS 下 `__Host-xk_entry`，本机 HTTP 下 `xk_entry`，`HttpOnly; SameSite=Lax`，180 天），随后 302 跳回 `/`。换浏览器 / 清了 Cookie 就再访问一次。
- 脚本调用不受影响：带 `Authorization: Bearer <token>` 的请求直接放行，不要求入口 Cookie。
- 不做本机豁免：反向代理没配 `proxy.trusted-proxies` 时，所有请求看起来都来自 `127.0.0.1`，豁免等于没设防。
- 入口码只防「找不到门」，不替代账号密码；两者一起用最稳妥。关闭时把 `entry-code` 改回 `""` 重启即可。

## 登录与角色

控制台使用账号密码登录，账号存在 H2 表里。

### 首次初始化

账号表为空且 `admin-token` 保持默认值时，启动日志会打印一段 WARN 提示，内容是初始化地址和一次性安装码（形如 `P5SQ-8D8R-23BL-JU2E`）：

```text
================================================================
  XkBot Web 控制台尚未初始化（还没有任何账号）
  在浏览器打开 http://127.0.0.1:8090/setup ，填写下面的安装码，自行设置管理员用户名和密码
  安装码：P5SQ-8D8R-23BL-JU2E
  ...
================================================================
```

打开控制台会自动跳到初始化页 `/setup`。填写安装码、用户名、密码（两次）后创建超级管理员（superadmin）并直接登录。用户名和密码规则与新建账号相同：用户名 3–30 位字母、数字、`_` 或 `-`；密码至少 10 位，包含小写 / 大写 / 数字 / 符号中的任两类。

- 安装码只保存在内存里，每次启动重新生成，初始化完成后作废。安装码不区分大小写，横线和空格可省略。
- 安装码错误计入登录限流（见下文「安全措施」）。
- 初始化完成后 `/setup` 跳回登录页，接口返回 409。
- 安装码的作用是防止别人抢先注册：即使控制台启动时已经能从外网访问，拿不到服务器日志的人也无法创建管理员。
- `admin-token` 设为非默认值时不走初始化页，自动创建 `admin` 账号（角色 superadmin），密码就是这个值。已有账号的部署不受影响。

### 重置为首次初始化

忘记管理员密码、或者想把控制台交给别人重新开始时，用控制台命令（不是网页）重置：

```text
web reset            # 预览：告诉你会删除几个账号
web reset confirm    # 执行：删除全部 Web 账号与会话，重新生成安装码
```

- 只能在**控制台 stdin**（服务器上运行的窗口 / 服务日志输入）里执行，QQ 群里发送会被拒绝。
- 执行后：账号表清空、所有已登录浏览器立即掉线（会话一并删除）、生成新的安装码并打印初始化横幅。
- 接着按 [首次初始化](#首次初始化) 的流程，在浏览器打开 `/setup` 填新安装码，重新设置管理员用户名和密码。
- 重置只影响 Web 账号，不动插件、配置、IP 白名单和历史数据。
- `admin-token` 保持默认值 `change-me` 时，重启后仍停留在初始化状态；设了非默认值的话，**重启会重新自动创建 `admin`**（密码为该 token），不想这样就把 `admin-token` 改回默认值。

### 角色

| 角色 | 能做什么 |
|------|----------|
| `user` | 只读 |
| `admin` | 写操作：插件加载 / 卸载 / 重载、执行命令、处理申请、改权限、重置冷却等；账号方面只能管理 `user` |
| `superadmin` | 可管理任意账号（增删、改角色、重置密码），只有 superadmin 能创建管理员。最后一个 superadmin 不能被删除或降级 |

权限由服务端校验，前端只是隐藏没有权限的入口。

会话：

- 登录成功后服务端下发 HttpOnly Cookie。经 HTTPS 访问时名为 `__Host-xk_session`（`Secure; HttpOnly; SameSite=Strict; Path=/`），本机 HTTP 调试时名为 `xk_session`（去掉 `Secure`）。前端不保存 token。
- 登录响应仍返回 `token` 字段。脚本可以用 `Authorization: Bearer <token>` 调用接口，Bearer 请求不做 Origin 校验。
- 鉴权读取顺序：`Authorization: Bearer` → `__Host-xk_session` → `xk_session` → WebSocket 的 `?token=` 查询参数。
- 会话空闲 30 天过期。修改密码、管理员重置密码后原有会话会被吊销。「我的会话」页可以查看和踢掉自己的会话。
- 退出登录 `POST /api/auth/logout` 吊销当前会话并清除 Cookie。

安全措施：

- 写请求（非 `GET/HEAD/OPTIONS` 的 `/api/**`）在通过 Cookie 鉴权时校验 `Origin`；所有 `/ws/**` 握手都校验 `Origin`。不匹配返回 403 并写审计 `auth.origin`。
- 鉴权失败按真实客户端 IP 限流：60 秒内失败超过 20 次返回 429；累计失败 30 次封禁该 IP 30 分钟（审计 `auth.ban`）。初始化页的安装码错误也计入。两类请求只审计、不计数，避免用户自己掉线时被误伤：一是登录页每次打开都会做的会话探测（`GET /api/auth/me` 未登录返回 401，属正常回答，连审计都不写）；二是**带了会话凭据但已失效**的请求（浏览器里残留的旧 Cookie、过期的 Bearer）。完全不带凭据的探测（扫描器、脚本猜 token）仍照常计数。
- 响应头由 Ktor 统一设置：`/api/**`、`/ws/**` 和 SPA 的 `index.html` 为 `Cache-Control: no-store`，`/assets/**` 与 `/plugin-assets/**` 为 `public, max-age=31536000, immutable`；始终发送 `X-Content-Type-Options: nosniff`、`Referrer-Policy: same-origin`、CSP；HTTPS 下发送 HSTS。
- WebSocket 每 30 秒发一次 ping，60 秒无响应断开；前端断线后指数退避重连（1 秒到 30 秒），重连后重新拉取数据。
- 审计记录操作者（actor）。插件或后台任务在拿不到请求上下文时，actor 为空。
- 启动时 `allow-remote = true` 会打印警告；`proxy.trusted-proxies` 为空却收到带 `X-Forwarded-For` 的请求时，打印一次警告。

## 部署：HTTPS 反向代理 + CDN

公网访问推荐下面的链路，完整说明见 [DESIGN.md §5](web-ui-v2/DESIGN.md#5-部署https--cdn)：

```text
浏览器 ──HTTPS──▶ CDN ──HTTPS 回源──▶ Nginx / Caddy（:443） ──HTTP──▶ Ktor（127.0.0.1:8090）
```

要点：

- Ktor 保持 `host = "127.0.0.1"`、`allow-remote = false`，8090 不对外，只开放反向代理的 443。
- TLS 在反向代理上终止。CDN 回源也要走 HTTPS，否则密码和会话会在回源链路上明文传输。
- 反向代理负责从 CDN 的头里解析真实 IP，写进 `X-Real-IP` 传给 Ktor；Ktor 只信任本机代理：

```hocon
web-console {
  host = "127.0.0.1"
  allow-remote = false
  public-url = "https://bot.example.com"
  proxy {
    trusted-proxies = ["127.0.0.1", "::1"]
    client-ip-header = "X-Real-IP"
  }
}
```

Nginx 示例（`set_real_ip_from` 只列 CDN 的回源 IP 段，`real_ip_header` 填 CDN 提供的客户端 IP 头）：

```nginx
map $http_upgrade $connection_upgrade {
  default upgrade;
  ''      close;
}

server {
  listen 443 ssl http2;
  server_name bot.example.com;
  # ssl_certificate / ssl_certificate_key ...

  # set_real_ip_from <CDN 回源 IP 段>;
  # real_ip_header   <CDN 的客户端 IP 头>;

  location / {
    proxy_pass http://127.0.0.1:8090;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection $connection_upgrade;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-Proto https;
    proxy_read_timeout 120s;
  }
}
```

Caddy 的 `reverse_proxy` 会自动转发 WebSocket，用 `trusted_proxies` 指定 CDN 的 IP 段即可。

CDN 侧需要：回源 HTTPS 并校验证书；开启 WebSocket，空闲超时大于 30 秒；遵循源站 `Cache-Control`，`/api/*`、`/ws/*` 不缓存；回源转发 `Cookie` 与 `Authorization`；关闭会改写 HTML / JS 的功能。源站保护（防火墙只放行 CDN 回源 IP 段，或回源密钥头）见 DESIGN §5.6。

不要把 `host = "0.0.0.0"` + `allow-remote = true` 直接暴露到公网。

## IP 白名单（旧部署）

新部署不再推荐白名单，新界面也不提供白名单管理。代码和配置保留，`ip-allow-list` 与动态规则都为空时不生效。在同机反向代理后面，如果没有配置 `proxy.trusted-proxies`，所有请求的来源都是 `127.0.0.1`，而 loopback 永久放行，白名单实际不起作用。

仍在使用时的语义：

- 静态规则（`ip-allow-list`）与动态规则（H2 表 `xkbot_web_ip_allow`）合并生效；全空时放行所有；非空时名单外来源返回 403（审计 `auth.deny`）。
- 按解析后的真实客户端 IP 判断；loopback（`127.0.0.1` / `::1`）永久放行。
- 规则支持精确 IP 与 CIDR（IPv4 / IPv6）。格式校验是严格的，`1.2.3` 这类不完整写法会被判为非法。
- 命令 `/web list`、`/web allow <ip>`、`/web remove <ip>` 可在服务器控制台或授权私聊里管理动态规则（权限节点 `xkbot.web.admin`，群聊禁用）。控制台命令不受白名单限制，可用来解锁自己。静态规则不能用命令删除。

## 前端开发与构建

前端在 `core/web-console/ui/`，是 pnpm workspace：

```
ui/
├─ apps/console/        控制台 SPA
├─ packages/tokens/     设计令牌（CSS 变量 + TS 常量）
├─ packages/ui/         组件库 @xkbot/ui
└─ packages/plugin-sdk/ 插件前端 SDK 类型
```

技术栈：React 19、TypeScript、Vite、TanStack Router / TanStack Query、React Aria Components、CSS 变量 + CSS Modules、Vitest。需要 Node ≥ 20.19 与 pnpm 10。

```bash
cd core/web-console/ui
pnpm install
pnpm dev        # Vite :5173，/api、/ws、/plugin-assets 代理到 http://127.0.0.1:8090（XK_BACKEND 可改）
pnpm dev:mock   # 不连后端，用内置 mock；账号 xingkong / mio / ops-bot，密码都是 xkbot-mock
pnpm typecheck
pnpm test
pnpm build      # 产物输出到 core/web-console/src/main/resources/web/（先清空）
```

Gradle 构建会自动执行前端：`:core:web-console:uiInstall`（`pnpm install`，有 lockfile 时加 `--frozen-lockfile`）和 `uiBuild`（`pnpm run build`）挂在 `processResources` 之前。只改后端或机器上没有 pnpm 时，用 `-PskipUi=true` 或环境变量 `XKBOT_SKIP_UI=1` 跳过，此时沿用 `resources/web/` 里已有的产物。

目录约定、页面写法、API 客户端、实时事件、组件清单和 mock 说明见 [core/web-console/ui/README.md](../core/web-console/ui/README.md)。

## 插件页面

插件可以通过 `api:web-api` 模块的 `webUi {}` DSL 注册页面、总览小组件、数据源和动作，生命周期跟随插件：

- Tier 0：插件 `@Config` 字段加 `@WebField` 后，控制台自动生成配置表单（`/config/plugin/<id>`）。
- Tier 1：用 Schema 描述页面（表格、表单、图表等），由控制台渲染。示例：[samples/echo-plugin](../samples/echo-plugin)（`/p/echo/dashboard` 看板、`/p/echo/hooks` 可编辑列表）。
  表单支持 `initial` 编辑回填与 `password` 密码字段，`dialog` / `drawer` 可做参数化新增 / 编辑弹窗。
- Tier 2：插件自带前端模块，资源经 `/plugin-assets/` 提供。示例：[samples/custom-page-plugin](../samples/custom-page-plugin)（词库编辑器）。

开发说明见 [plugin-web-pages.md](plugin-web-pages.md)，机制设计见 [DESIGN.md §3](web-ui-v2/DESIGN.md#3-插件自有页面机制)。

## 接口

新增和变化的接口以 [API-CONTRACT.md](web-ui-v2/API-CONTRACT.md) 为准；字段定义以 `core/web-console/src/main/kotlin/top/zoyn/xkbot/web/route/` 下的路由与 DTO 为准。除 `/api/auth/login` 和 `/api/auth/setup` 外都需要登录。

| 分组 | 接口 |
|------|------|
| 会话 | `POST /api/auth/login`、`POST /api/auth/logout`、`GET /api/auth/me`、`POST /api/auth/password`、`GET /api/auth/sessions`、`DELETE /api/auth/sessions/{id}` |
| 首次初始化 | `GET /api/auth/setup`（`{"required": bool}`）、`POST /api/auth/setup`（安装码 + 用户名 + 密码，响应同登录；已初始化 409） |
| 账号 | `GET/POST /api/accounts`、`DELETE /api/accounts/{id}`、`POST /api/accounts/{id}/role`、`POST /api/accounts/{id}/password` |
| 总览 | `GET /api/overview`、`POST /api/overview/security/ack`、`GET /api/status`、`GET /api/stats` |
| 申请 | `GET /api/requests`、`POST /api/requests/{id}`、`POST /api/requests/batch` |
| Bot 与群 | `GET /api/bots`、`POST /api/bots/{label}/reconnect`、`GET /api/groups/bots`、`GET /api/groups`、`POST /api/groups/{botId}/{groupId}/messages` |
| 插件 | `GET /api/plugins`（含 `state`、`file`、`commands`、`resources`、`pages`、`error` 等字段）、`GET /api/plugins/failures`、`POST /api/plugins/{id}/load` / `unload` / `reload` |
| 插件页面 | `GET /api/ui/manifest`、`/api/plugins/{id}/ui/**`（页面 / 小组件 schema、数据源、动作、配置表单）、`GET /plugin-assets/{id}/{version}/...` |
| 其他 | `POST /api/exec`、`GET /api/config`、`/api/cooldowns/**`、`/api/permissions/**`、`GET /api/audit`、`GET /api/logs/recent` |
| WebSocket | `/ws/logs`（实时日志）、`/ws/events`（统一事件通道，可用 `?topics=` 过滤，如 `plugin.state`、`bot.state`、`requests.changed`、`ui.manifest.changed`、`audit.appended`） |

业务失败返回 HTTP 200 + `{"ok": false, "message": "..."}`；未登录 401，角色不足或 Origin 不匹配 403，限流 429。

## 常见问题

**WebSocket 连不上（日志不动、状态栏显示断开）**

- 反向代理没有转发升级头。Nginx 需要 `proxy_http_version 1.1` 和 `Upgrade` / `Connection` 两个头，见上面的示例。
- 代理或 CDN 的空闲超时比 30 秒的心跳间隔短。Nginx `proxy_read_timeout` 建议 120 秒，CDN 需开启 WebSocket 支持。
- 握手的 `Origin` 不匹配时握手直接返回 403（审计 `auth.origin`），处理方法同下面的「Origin 不匹配 403」。未登录或会话失效时服务端以 1008 关闭连接，重新登录即可。前端收到 1008 后不再自动重连（避免无限重试），日志页会显示「连接被拒绝」和「重试」按钮。
- `enable-log-stream = false` 时 `/ws/logs` 不可用。

**审计里的来源 IP 全是 127.0.0.1**

控制台在同机反向代理后面，但没有配置 `proxy.trusted-proxies`，服务端只能看到代理的地址（日志里会有一次相关警告）。配置 `trusted-proxies = ["127.0.0.1", "::1"]`，并确认反向代理把真实 IP 写进 `client-ip-header` 指定的头（默认 `X-Real-IP`）。头的值不是合法 IP 时会回退到对端地址。这个问题还会导致所有人共用一个限流计数，一个人输错密码多次会让所有人被封 30 分钟。

**登录后马上掉线（跳回登录页）**

- 浏览器没有保存或没有带上 Cookie。经代理时服务端按 `X-Forwarded-Proto` 判断 HTTPS 并下发带 `Secure` 的 `__Host-xk_session`；如果用户实际通过 HTTP 访问，浏览器会丢掉这个 Cookie。确保浏览器端始终走 HTTPS，或者不要对 HTTP 访问传 `X-Forwarded-Proto: https`。
- CDN 缓存了带 `Set-Cookie` 的响应，或者回源时没有转发 `Cookie` 头。按上面的 CDN 检查清单调整。
- 修改密码或被管理员重置密码后，旧会话会被吊销，需要重新登录。

**写操作返回 403「Origin 不匹配」**

- 配置了 `public-url` 时，浏览器地址栏的 scheme、域名、端口必须与它完全一致（例如 `https://bot.example.com` 与 `http://bot.example.com`、`https://www.bot.example.com` 都不匹配）。
- 403 消息会写出期望值与实际值（`Origin 不匹配：期望 X，实际 Y`），对照着改 `public-url` 或代理配置即可。
- 走了反向代理（请求带 `X-Forwarded-For`）却没配 `public-url` 时，启动后日志会 WARN 一次，总览「部署安全」检查也会提示。反代部署请务必配置 `public-url`。
- 没配 `public-url` 时，`Origin` 要与请求的 `Host` 一致。反向代理需要 `proxy_set_header Host $host;`，否则 Ktor 看到的 Host 是 `127.0.0.1:8090`。
- 用 `pnpm dev` 开发时，Vite 代理会把 Origin 改写为后端地址；自己搭的代理需要做同样处理。
- 脚本调用改用 `Authorization: Bearer <token>`，Bearer 请求不做 Origin 校验（WebSocket 握手除外）。
