# Web 控制台 v2 · 接口契约（前后端共同遵守）

> 本文件只列**新增或变化**的接口。现有接口（`/api/status`、`/api/plugins`、`/api/audit`、`/api/logs/recent`、`/ws/logs`、`/api/bots`、`/api/groups/**`、`/api/exec`、`/api/config`、`/api/cooldowns/**`、`/api/permissions/**`、`/api/accounts/**`、`/api/auth/**`）以 `core/web-console/src/main/kotlin/top/zoyn/xkbot/web/` 下的 Kotlin DTO 为准，字段只增不删。
> 设计依据见 [DESIGN.md](DESIGN.md)。所有 JSON 时间戳为 Unix 毫秒（`Long`）。新增字段一律给默认值，`encodeDefaults = true` 已开启。

## 0. 已定决策

| 事项 | 结论 |
|---|---|
| 旧前端 | 直接删除 `core/web-console/frontend/` 与旧产物，不保留过渡开关；新 SPA 挂在 `/` |
| 新前端工程 | `core/web-console/ui/`（pnpm workspace），产物输出到 `core/web-console/src/main/resources/web/`（`serveSpa` 读取路径不变） |
| 会话 | HttpOnly Cookie 为主；`Authorization: Bearer` 继续可用（脚本调用）；登录响应仍返回 `token` 字段 |
| Tier 2 默认隔离 | SHADOW；`web-console.plugin-isolation = "iframe"` 全局强制 |
| 总览布局 | 不可自定义；阈值为后端常量 |
| 移动端 | 查看 + 应急操作 |
| IP 白名单 | 不再使用；代码与配置保留，新界面不提供管理 |

## 1. 会话与安全（阶段 D + P2）

### 1.1 Cookie

- 登录成功：`Set-Cookie` 写会话。经 HTTPS 访问（见 1.3）时名称 `__Host-xk_session`，属性 `Secure; HttpOnly; SameSite=Strict; Path=/`；本机 HTTP 时名称 `xk_session`，属性 `HttpOnly; SameSite=Strict; Path=/`。过期时间与现有 session 有效期一致。
- 鉴权读取顺序：`Authorization: Bearer <token>` → `__Host-xk_session` → `xk_session`。
- `POST /api/auth/logout`：吊销当前 session 并下发同名过期 Cookie（`Max-Age=0`）。
- 修改密码 / 管理员重置密码后，原有逻辑会吊销 session；Cookie 随之失效，前端收到 401 回登录页。

### 1.2 Origin 校验

- 适用：所有非 `GET/HEAD/OPTIONS` 的 `/api/**` 请求，以及所有 `/ws/**` 握手。
- 仅对**通过 Cookie 鉴权**的请求强制（Bearer 请求不受影响，脚本不需要带 Origin）。WS 握手无论哪种鉴权都校验。
- 规则：配置了 `web-console.public-url` 时 `Origin` 必须等于其 scheme+host+port；未配置时 `Origin` 的 host[:port] 必须等于请求 `Host` 头。缺少 `Origin` 头 → 403。
- 失败返回 `403 {"error":"Forbidden","message":"Origin 不匹配"}`，并写审计 `auth.origin`（与 TokenAuth 同样做降噪）。

### 1.3 客户端地址与 HTTPS 判断

配置（`XkBotConfig.webConsole`，HOCON 键为 kebab-case）：

```hocon
web-console {
  public-url = ""                 # 可选，如 "https://bot.example.com"
  plugin-isolation = "shadow"     # shadow | iframe
  proxy {
    trusted-proxies = []          # IP 或 CIDR；为空 = 不采信任何转发头（与现状一致）
    client-ip-header = "X-Real-IP"
  }
}
```

- `ClientAddressResolver.resolve(call) -> ClientAddress(ip: String, https: Boolean, viaTrustedProxy: Boolean, missingRealIpHeader: Boolean)`。
- 对端不在 `trusted-proxies` 内：`ip = stripPort(remoteAddress)`，`https = 连接本身是否 TLS`（CIO 下恒为 false），忽略全部转发头。
- 对端可信：读 `client-ip-header`。值为 `X-Forwarded-For`（大小写不敏感）时从右往左跳过可信地址取第一个不可信地址；其他头取首个值并 trim；值不是合法 IPv4/IPv6 → 回退对端地址并置 `missingRealIpHeader = true`；`https = X-Forwarded-Proto 首值 == "https"`。
- `TokenAuth`、`AuthRoutes`、`SessionRoutes`、`serveSpa`、审计、限流、封禁、session 记录**全部**改用解析结果。

### 1.4 响应头（所有响应，由 Ktor 统一设置）

| 路径 | `Cache-Control` |
|---|---|
| `/api/**`、`/ws/**`、SPA 回退的 `index.html`（含 `/`） | `no-store` |
| `/assets/**`（Vite 产物，文件名带 hash） | `public, max-age=31536000, immutable` |
| `/plugin-assets/**` | `public, max-age=31536000, immutable` |
| 其他静态文件（`favicon.ico` 等） | `public, max-age=3600` |

始终发送：`X-Content-Type-Options: nosniff`、`Referrer-Policy: same-origin`、`Content-Security-Policy: frame-ancestors 'none'`（`/plugin-assets/**` 下 iframe 页面例外为 `frame-ancestors 'self'`）。HTTPS 时额外发送 `Strict-Transport-Security: max-age=31536000`。

### 1.5 WebSocket 心跳

`install(WebSockets) { pingPeriod = 30.seconds; timeout = 60.seconds }`。

### 1.6 CSP

- SPA（`index.html` 及其他非插件路径）：`default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'; frame-src 'self'; frame-ancestors 'none'; base-uri 'self'; object-src 'none'`。
- `/plugin-frame.html`（SPA 产物里的静态文件，iframe 隔离用）：只发 `frame-ancestors 'self'`。
- `/plugin-assets/**`：不鉴权（只有代码，数据走带鉴权的接口），额外发送 `Access-Control-Allow-Origin: *`，供无源 iframe 以 module 方式加载。
- v1 **不做** import map 共享 React（内联 importmap 会被 `script-src 'self'` 拦截）。插件前端自行打包依赖或用原生 DOM。

### 1.7 首次初始化（安装码）

账号表为空且 `web-console.admin-token` 为默认值 `change-me`（或空）时，后端不自动建账号，而是生成一次性安装码（16 位，字符表去掉 0 / O / 1 / I，按 4 位分组），在 Web 控制台启动后以 WARN 日志打印初始化地址（优先 `public-url`）和安装码。安装码只存内存，每次启动重新生成，初始化成功后作废。`admin-token` 为其他值时仍自动创建 `admin`（superadmin，密码为该值），不需要初始化。

- `GET /api/auth/setup`（公开）→ `{"required": true|false}`。`required` 为 true 当且仅当有待用安装码且账号表仍为空。
- `POST /api/auth/setup`（公开）body `{"code": "...", "username": "...", "password": "..."}`：
  - 受 IP 白名单与登录限流约束（被限流 429）；
  - 已初始化 → `409 {"ok":false,"message":"控制台已初始化，请直接登录"}`；
  - 安装码错误（比对忽略大小写、横线、空白，常量时间）→ `200 {"ok":false,"message":"安装码错误…"}`，计一次限流失败，审计 `account.setup.fail`；
  - 用户名 / 密码不符合规则（同新建账号）→ `200 {"ok":false,"message":<规则提示>}`，不计入限流，安装码不作废；
  - 成功 → 创建 superadmin，按登录流程建 session 并下发会话 Cookie（见 1.1），响应同 `POST /api/auth/login`：`{"ok":true,"message":"","token":"..."}`；审计 `account.setup`（actor 为新账号）。
- 无会话请求，不做 Origin 校验（同登录）；没有安装码无法利用。
- 前端：`/login` 在未登录时查询 `GET /api/auth/setup`，`required` 则跳 `/setup`；`/setup` 在不需要初始化（或接口不可用）时跳 `/login`。

### 1.8 入口安全码（可选）

`web-console.entry-code` 非空时启用，用于把整个控制台藏在一个只有自己知道的地址后面。控制台**不是**挂在 `/<安全码>/` 子路径下（SPA 不需要配 `base`、换码不用重新构建），而是靠入口 Cookie 解锁。

- 合法值：4–64 位 `[A-Za-z0-9_-]`（URL 里不用转义）。空字符串 = 不启用，行为与没有这个功能完全一致。填了非法值时按「不启用」处理，并在启动日志 WARN 一次，避免把人锁在外面。
- 锁定时（没有有效入口 Cookie）**所有**请求 —— `/`、`/assets/**`、`/api/**`、`/ws/**`、`/setup` —— 一律 `404`，返回最小 HTML（`Not Found`，无控制台痕迹），不返回 SPA、不返回接口 JSON，看起来就是路径不存在。
- 解锁：`GET`（或 `HEAD`）`/<安全码>` → `302 Location: /`，同时下发入口 Cookie：
  - HTTPS（含可信代理转发的 `X-Forwarded-Proto: https`）下名称 `__Host-xk_entry`，属性 `Secure; HttpOnly; SameSite=Lax; Path=/`；本机 HTTP 下名称 `xk_entry`，无 `Secure`；
  - 值 = `SHA-256("xkbot-entry:" + 安全码)`，不含明文，服务端常量时间比较；`Max-Age = 15552000`（180 天），过期后重访 `/<安全码>` 即可；
  - `SameSite=Lax` 而不是 `Strict`：从外站链接点进来时 `Strict` 不发送 Cookie，会把正常用户 404 掉。
- 放行条件（满足其一）：有效入口 Cookie；请求带 `Authorization: Bearer <token>`（脚本按原方式调用，token 有效性仍由 `TokenAuth` 校验，不受入口码影响）。
- 不做 loopback 豁免：本机反向代理没配 `proxy.trusted-proxies` 时解析出的客户端 IP 就是 `127.0.0.1`，豁免等于直接绕过。
- 启动日志 WARN 打印需要访问的入口地址（地址基址优先 `public-url`）。锁定期的 404 不写审计，避免扫描器刷屏。
- 卸载/关闭：把 `entry-code` 改回空串重启即可；已下发的入口 Cookie 留在浏览器里也无害。

## 2. 审计

`AuditEntry` 新增 `actor: String? = null`：Web 写操作填 Web 账号用户名；控制台命令填 `"console"`；系统事件为 `null`。`AuditLogService.record(...)` 增加可选参数 `actor`，路由里从 `TokenAuth` 已认证账号取值。

## 3. 统一事件通道 `WS /ws/events`

- 鉴权同 `/ws/logs`（Cookie 或 Bearer），握手校验 Origin。查询参数 `topics=a,b,plugin.signin.*`（逗号分隔，`*` 只能出现在末段）；省略 = 全部主题。
- 服务端只推送，不处理客户端消息。帧格式：`{"topic": "audit.appended", "ts": 1730000000000, "data": {...}}`。

| topic | data | 发布方 |
|---|---|---|
| `audit.appended` | `AuditEntry` | `AuditLogService.record` |
| `ui.manifest.changed` | `{"rev": 13}` | `WebUiRegistry` |
| `plugin.state` | `{"id":"signin","state":"enabled"\|"reloading"\|"unloaded"\|"failed","version":"2.3.1"}` | 插件加载 / 卸载 / 重载路径 |
| `bot.state` | `{"selfId":3000100001,"connected":false,"sessionLabel":"..."}` | Bot 连接状态变化 |
| `requests.changed` | `{"pending": 3}` | 申请存储 |
| `plugin.{id}.{topic}` | 插件自定义 | `WebUi.publish` |

实现：`core:web-console` 内新增 `EventHub`（`MutableSharedFlow`，`extraBufferCapacity = 256`，`DROP_OLDEST`），`publish(topic, data: JsonElement)`。

## 4. 总览 `GET /api/overview`（任意已登录账号）

```json
{
  "generatedAt": 0,
  "attention": [
    { "id": "bot:3000100002", "rule": "bot", "severity": "danger", "title": "小星·测试号 已断开 32 分钟", "detail": "forward:ws://... · 正向连接每 30 秒自动重试",
      "actions": [ { "label": "日志", "kind": "navigate", "to": "/logs?logger=OneBot" }, { "label": "立即重连", "kind": "bot.reconnect", "target": "<sessionLabel>", "primary": true } ] }
  ],
  "checks": [ { "id": "bot", "rule": "Bot 连接断开", "threshold": "断开超过 1 分钟", "value": "1 个断开", "triggered": true } ],
  "bots": [ { "selfId": 0, "nickname": "", "connected": true, "sessionLabel": "", "connectionType": "reverse", "canReconnect": false,
              "app": "NapCat", "appVersion": "4.8.2", "protocolVersion": "v11", "friendCount": 312, "groupCount": 8,
              "lastHeartbeatAt": 0, "offlineSince": null, "messagesIn": 0, "messagesOut": 0, "messagesFailed": 0 } ],
  "plugins": { "enabled": 5, "total": 7, "loadFailed": [ { "id": "gacha", "file": "gacha-1.0.jar", "reason": "...", "at": 0 } ], "runtimeErrors1h": 0 },
  "resources": { "heapUsedMb": 412, "heapMaxMb": 1024, "cpuPercent": 6.2, "threads": 87, "diskFreeGb": 46.3 },
  "security": { "authFail24h": 7, "bans24h": 1, "lastEventAt": 0, "lastSourceIp": "203.0.113.7", "ackAt": 0, "plainHttp24h": 0, "missingRealIp24h": 0, "defaultToken": false },
  "env": { "version": "1.3.1", "kotlin": "2.3", "jdk": "", "os": "", "cpuCores": 4, "startedAt": 0, "db": "H2 2.3", "poolActive": 2, "poolMax": 10,
           "dataDirMb": 182, "logsDirMb": 64, "publicUrl": "", "listen": "127.0.0.1:8090", "trustedProxies": ["127.0.0.1"], "clientIpHeader": "X-Real-IP",
           "proxyChain": ["反向代理（127.0.0.1）", "127.0.0.1:8090"] },
  "logs": { "warn1h": 0, "error1h": 0 },
  "requestsPending": 4
}
```

- `severity`：`danger` / `warn` / `info`；`attention` 已按 danger → warn → info、再按时间倒序排好。
- `actions[].kind`：`navigate`（`to` 为前端路由）、`bot.reconnect`（`target` = sessionLabel，调 `POST /api/bots/{label}/reconnect`）、`plugin.load` / `plugin.reload`（`target` = 插件 id）、`security.ack`（调下面的接口）。
- 11 条规则与阈值见 DESIGN §2.1，阈值写成后端常量。`messagesIn/Out/Failed` 为当日（服务器本地时区 0 点清零）计数。
- `POST /api/overview/security/ack`（admin）：`ackAt = now`，内存保存；写审计 `overview.ack`。返回 `{"ok": true}`。
- `security.lastSourceIp`：最近一次认证失败或封禁的来源 IP，从审计 target（`<path> from <ip>`、`user=... from=<ip>`）解析，没有为 null。安全待处理项的 `detail` 有 IP 时写「最近来源 <ip>」。
- `env.proxyChain`：只按配置推导的访问链路，依次为 `publicUrl` 的 host、「反向代理（<trustedProxies>）」、`listen`，缺的项省略。CDN、Nginx 等无法从配置得知的环节不出现。前端为空时自行拼装。
- 前端每 10 秒轮询；收到 `plugin.state`、`bot.state`、`requests.changed` 时立即重取。

## 5. 申请 `/api/requests`

- 订阅 `FriendRequestEvent` / `GroupRequestEvent`，内存保存，以 `flag` 去重；每个 Bot 最多 200 条，超过 3 天自动过期（OneBot 的 flag 本身也会过期）。重启丢失可以接受。
- `GET /api/requests`（任意已登录账号）→ `[{ "id": "<flag>", "kind": "friend"|"group-add"|"group-invite", "botId": 0, "userId": 0, "nickname": "", "groupId": null, "groupName": "", "comment": "", "at": 0 }]`，按 `at` 倒序。`nickname` / `groupName` 尽力而为（`getStrangerInfo` / 已缓存的群列表），拿不到为空串。
- `POST /api/requests/{id}`（admin）body `{"approve": true, "reason": "", "remark": ""}` → 调 `handleFriendRequest` / `handleGroupRequest`；成功后移出存储，发布 `requests.changed`，写审计 `request.friend` / `request.group`（target 含 userId、groupId，message 为同意 / 拒绝）。返回 `{"ok": true, "message": "已同意"}`；Bot 不在线或调用失败返回 `ok=false` 并保留条目。
- `POST /api/requests/batch`（admin）body `{"ids": ["..."], "approve": true}` → `{"ok": true, "done": 3, "failed": 0, "message": ""}`。

## 6. 插件列表扩展（`GET /api/plugins` 只增字段）

`PluginDto` 新增：`state: String = "enabled"`（`enabled` / `unloaded` / `failed`；`plugins/` 目录里存在但未加载的 jar 也要列出，`unloaded` 的条目字段尽力从描述文件读取）、`file: String = ""`、`commands: List<String> = []`、`resources: Map<String, Int> = {}`（键：`command` / `listener` / `task` / `service` / `web` / `other`）、`pages: Int = 0`、`error: String? = null`（`failed` 时的原因）、`hasConfig: Boolean = false`（已加载且有 `@Config` 字段时为 true，配置页的插件列表只列这些）。

- `PluginResourceScope.track` 增加可选 `kind` 参数（默认 `other`），框架内的 `commands {}`、`on<E> {}`、任务、服务、`webUi {}` 调用点传入对应 kind；新增 `countsByKind(): Map<String, Int>`。
- `GET /api/plugins/failures` → `[{ "id": "gacha" | null, "file": "gacha-1.0.jar", "reason": "", "at": 0 }]`：每个 jar 最近一次加载失败；该 jar 之后成功加载即清除。`JarPluginManager` 里所有加载失败分支都要记录。
- `PluginErrorEvent.pluginId` 改为真实插件 id（监听器 / 协程异常处理里能拿到所属插件时）；拿不到时保留 `<listener>` / `<runtime>`。总览的 `runtimeErrors1h` 按真实 id 统计。

### 6.1 冷却规则扩展（`GET /api/cooldowns` 只增字段）

`CooldownRuleDto` 新增：`scope: String = ""`（`CooldownScope` 枚举名，如 `USER`）、`strategy: String = ""`（如 `FIXED_WINDOW`）、`windowMs: Long = 0`、`window: String = ""`（展示用，如 `1m30s`）、`capacity: Int = 0`、`persistent: Boolean = false`、`plugin: String? = null`（引擎不记录归属，目前恒为 null）。

- 数据来自 `CooldownEngine.ruleSpec(name)`：规则桶首次构造时记录的生效 spec，已合并配置覆盖；`resetByName` / `resetAll` 后清除，下次触发时重新记录。
- 规则还没构造过时这些字段为默认值，前端退回按配置和规则名兜底。

### 6.2 权限扩展（只增字段和接口）

- 作用域只有 `qq-group` 一种：`NodeRowDto.contexts` / `InheritanceRowDto.contexts` 要么是空对象（全局），要么是 `{"qq-group": "<群号>"}`；其余键会被拒绝（`ok=false`，消息里有说明）。
- `NodeRowDto.expiry` 与新增的 `InheritanceRowDto.expiry`（`Long? = null`）：临时授权 / 继承的到期时刻（epoch 毫秒），永久为 null。
- `SetNodeRequest` / `SetInheritanceRequest` 新增 `expiry: Long? = null`。
- `PermissionGroupDto` 新增 `builtin: Boolean = false`：内置组（`default` / `qq.member` / `qq.admin` / `qq.owner`）不可删除、不能作为父组。
- `GET /api/permissions/users/{qq}` → `{ "qq": 0, "primaryGroup": "default" }`。主组是用户**全局**加入的组里权重最高的一个；一个都没有时为 `default`。鉴权与 `/users/{qq}/nodes` 相同。
- 权限组成员数不提供：只统计直接成员，内置组的隐式成员无法枚举，算出来会偏小。

新增接口（写操作 `verifyAdmin`，读操作 `verify`；业务失败仍 200 + `ok=false`）：

| 方法 | 路径 | 请求 | 响应 |
|---|---|---|---|
| POST | `/api/permissions/groups` | `CreateGroupRequest{name, displayName?, weight?}` | `PermissionActionResult` |
| PUT | `/api/permissions/groups/{name}` | `UpdateGroupRequest{displayName?, weight?}` | `PermissionActionResult` |
| DELETE | `/api/permissions/groups/{name}` | — | `PermissionActionResult` |
| GET | `/api/permissions/groups/{name}/members` | — | `InheritanceRowDto[]`（直接成员，`groupName` 为 `qq=xxx` 形式的持有者） |
| POST | `/api/permissions/check` | `CheckRequest{qq, groupId?, role?, node}` | `CheckResultDto` |

`CheckResultDto{node, result: "TRUE"|"FALSE"|"UNDEFINED", finalAllowed, superuser, decidedBy?, candidates[]}`：`finalAllowed` 已把插件声明的默认值算进去，页面只看这个；`decidedBy` / `candidates` 是判定层、持有者、作用域、命中的模式与继承路径，用于解释「为什么是这个结果」。审计类型新增 `permission.group.create / update / delete`。

## 7. 插件页面（P4 / P5）

### 7.1 `GET /api/ui/manifest`（任意已登录账号，按角色过滤）

```json
{ "rev": 12, "isolation": "shadow",
  "plugins": [ { "id": "signin", "name": "每日签到", "version": "2.3.1",
    "pages": [ { "id": "dashboard", "title": "签到看板", "icon": "chart", "kind": "schema", "minRole": "user", "navOrder": 0, "keywords": ["签到"] },
               { "id": "editor", "title": "词库编辑器", "icon": null, "kind": "custom", "minRole": "admin", "navOrder": 1, "keywords": [],
                 "entry": "/plugin-assets/wordbank/1.4.0/editor-3f9a1c.js", "isolation": "shadow" } ],
    "widgets": [ { "id": "today", "title": "今日签到", "size": "sm", "minRole": "user", "link": "/p/signin/dashboard" } ] } ] }
```

- 只列出**已注册页面或小组件**的插件；Tier 0 自动页由前端根据 `/api/plugins` 生成，不进 manifest。内建导航由前端写死，不进 manifest（与 DESIGN §3.7 的差异：内建页角色守卫在前端 + 后端接口双重校验，manifest 不再承载内建导航）。
- `minRole` / 枚举一律小写：`user` / `admin` / `superadmin`。`kind`：`schema` / `custom`。`isolation`：`shadow` / `iframe`（全局 `plugin-isolation = "iframe"` 时一律返回 `iframe`）。
- `rev` 每次注册 / 注销 +1，同时发布 `ui.manifest.changed`。

### 7.2 插件 UI 接口（均校验条目的 `minRole`，不满足 403；插件或条目不存在 404）

| 接口 | 返回 |
|---|---|
| `GET /api/plugins/{id}/ui/pages/{page}/schema` | `PageSchema`（7.3） |
| `GET /api/plugins/{id}/ui/widgets/{widget}/schema` | `PageSchema` |
| `GET /api/plugins/{id}/ui/data/{source}?k=v` | 数据源返回值的 JSON |
| `POST /api/plugins/{id}/ui/actions/{action}` body 任意 JSON | `{"ok": true, "message": "", "data": null, "refresh": ["ranking"]}` |
| `GET /api/plugins/{id}/ui/config` | 7.5 |
| `POST /api/plugins/{id}/ui/config`（admin） | 7.5 |

- 处理器返回值序列化：`null`、基本类型、`String`、`Map<String, *>`、`List<*>`、`JsonElement` 直接转换；其他对象若带 `@Serializable` 用其序列化器；都不是则 500 并在日志里报出插件 id 与类型名。
- 处理器抛异常：500 `{"error": "...", "plugin": "<id>"}`，不影响其他插件；动作失败也写审计。
- 动作默认写审计 `plugin.action`（`target = "plugin=<id> action=<name>"`，带 `actor`）。

### 7.3 Schema v1

```json
{ "schema": 1, "title": "签到看板",
  "sources": [ { "name": "summary", "query": {}, "refreshSec": 0, "topics": ["plugin.signin.updated"] } ],
  "layout": { "type": "stack", "children": [ ... ] } }
```

- 页面挂载时并行拉取 `sources`；`refreshSec > 0` 时轮询；收到 `topics` 中的事件时重取。节点里的 `bind` 写作 `"源名.路径"`（如 `"summary.today"`、`"ranking.items"`、`"summary.list.0.name"`），只取不算。
- 模板：`confirm`、`typeToConfirm`、`body` 的字符串值支持 `{row.字段}`、`{form.字段}`、`{query.字段}` 替换。
- 所有节点共有可选字段：`id`、`visibleFor`（最低角色，低于则不渲染）。
- 未知 `type`：该位置显示「需要更新版本的控制台」，其余照常渲染。`schema > 1`：整页提示升级。

| type | 字段 |
|---|---|
| `stack` | `gap?: "sm"\|"md"\|"lg"`, `children` |
| `grid` | `columns: 1-4 \| "2:1" \| "1:2"`, `children`（窄屏自动单列） |
| `card` | `title?`, `subtitle?`, `actions?: ActionRef[]`, `children` |
| `tabs` | `tabs: [{ "label", "children" }]` |
| `section` | `title`, `description?`, `children` |
| `stat` | `label`, `bind`, `unit?`, `format?`, `hint?`（或 `hintBind`）, `tone?` |
| `kv` | `items: [{ "label", "bind", "format?" }]` |
| `table` | `bind`（数组）, `columns: [{ "key", "label", "format?", "align?", "muted?", "ellipsis?", "badge?", "tones?: {值: 色调} }]`, `rowKey?`, `searchable?`（`true` 或列名数组）, `pageSize?`, `rowActions?: UiActionRef[]`, `bulkActions?: ActionRef[]`, `selectable?`, `selectionKey?`, `server?: { "totalBind", "pageParam", "pageSizeParam", "defaultPageSize", "pageSizeOptions", "sortParam", "sortDirParam" }`, `empty?` |
| `filters` | `fields: [{ "key", "label", "kind": "search"\|"select"\|"multiselect"\|"date-range", "placeholder?", "options?: [{value,label}]", "default?", "endKey?", "defaultEnd?" }]`, `clearLabel?`；筛选值同步到 URL，并以 `{query.x}` 传给数据源 |
| `dialog` / `drawer` | `title`, `subtitle?`, `children`, `sources`（模板，由 `openOverlay` 按 `params` 实例化） |
| `chart` | `kind: "bar"\|"line"`, `bind`（数组）, `x`, `y`, `height?` |
| `badge` | `text?` 或 `bind`, `tone?` |
| `markdown` | `text`（子集：段落、粗斜体、行内代码、链接、无序 / 有序列表；不渲染 HTML） |
| `alert` | `tone`, `title?`, `text` |
| `log-view` | `logger?`（默认 `Plugin.{id}`）, `levels?`, `limit?` |
| `empty` | `title`, `description?` |
| `text` | `text` 或 `bind`, `tone?`, `mono?` |
| `form` | `fields: [Field]`, `submit: ActionRef`, `initial?`（bind 路径，数据到达后按同名字段回填，见下）；`Field = { "key", "label", "kind": "text"\|"textarea"\|"number"\|"switch"\|"select"\|"multiselect"\|"qq"\|"group"\|"password", "required?", "placeholder?", "help?", "options?: [{value,label}]", "default?", "min?", "max?", "minLength?", "maxLength?", "optionsSource?: { "source", "query", "valueBind", "labelBind" }" }`；提交时 body 为表单值对象 |
| `actions` | `items: ActionRef[]` |
| `link` | `label`, `to`（`/p/...` 或内建路由）, `icon?` |
| `config-form` | `file?`（默认第一个配置文件） |

- `ActionRef = { "action", "label", "tone?": "default"\|"primary"\|"danger", "icon?", "confirm?", "typeToConfirm?", "body?": {..}, "refresh?": ["源名"] }`。
- `UiActionRef = ActionRef | { "kind": "openOverlay", "target": "<dialog/drawer id>", "label", "params?": {..}, "tone?", "icon?", "visibleFor?" }`；`params` 支持 `{row.字段}` 模板，弹窗内以 `{param.名称}` 引用。
- `form.initial`：bind 路径（如 `"provider"`、`"provider.data"`）。数据到达后用该值的同名字段覆盖各字段 `default`（编辑回填）；数据未加载完时提交按钮不会执行；加载失败在表单顶部显示错误。`password` 字段**不参与回填**。`initial` 非空串，否则注册时抛 `IllegalArgumentException`。
- `kind: "password"`：密码框，不参与 `initial` 回填；非必填时留空提交 `null`，插件按「不修改」处理；老版本控制台不认识该 kind 时按普通文本框渲染。
- `format`：`number` / `percent` / `duration`（毫秒）/ `bytes` / `datetime` / `relative`（相对时间）/ `qq` / `group`。`tone`：`default` / `ok` / `info` / `warn` / `danger` / `accent`。
- `icon` 取值来自前端图标集名称（`chart`、`users`、`star`、`trophy`、`list`、`book`、`gift`、`settings`、`bot`、`zap` 等），未知名称显示默认图标。
- 小组件 schema 同结构，`size`：`sm`（1 列）/ `md`（2 列）/ `lg`（整行）。

### 7.4 Tier 2

- 插件 jar 内 `web/` 目录 → `GET /plugin-assets/{id}/{version}/{path}`（只读插件自己的 ClassLoader，拒绝 `..`，MIME 按扩展名）。manifest 里的 `entry` 是完整 URL。
- 前端契约见 DESIGN §3.9（`PageContext` / `PageModule` / `definePage`），由 `@xkbot/plugin-sdk` 提供类型。
- iframe 模式：宿主加载 `/plugin-frame.html?entry=<url>`（`sandbox="allow-scripts"`），`ctx` 经 postMessage 桥接，宿主代发全部请求。

### 7.5 Tier 0 配置表单

- 字段从 `@Config` 字段的类型反射 data class 主构造参数得到（不要求 `@Serializable`）。可选注解 `@WebField(label, help, secret, order)`（`api:config-api`，运行时保留）。
- `GET` → `{ "files": [ { "file": "config.conf", "title": "", "fields": [ { "key": "reward.min", "label": "", "help": "", "kind": "text"|"textarea"|"number"|"switch"|"select"|"list"|"json", "secret": false, "nullable": false, "options": ["A","B"], "value": ... } ] } ] }`。嵌套 data class 展开为点分键；`List<String/Number>` 为 `list`；枚举为 `select`；其他复杂类型为 `json`。`secret` 字段的值返回 `"******"`。
- `POST` body `{ "file": "config.conf", "values": { "reward.min": 5 } }` → 合并到当前对象，`secret` 字段收到 `"******"` 视为不修改；经 `ConfigStore.save` 写回并触发热重载；写审计 `plugin.config`。返回 `{ "ok": true, "message": "", "errors": { "reward.min": "必须是整数" } }`，有 `errors` 时不写入。
