# XkBot Web 控制台 v2 · 前端

设计依据：[docs/web-ui-v2/DESIGN.md](../../../docs/web-ui-v2/DESIGN.md)（视觉、布局、阶段计划）与 [API-CONTRACT.md](../../../docs/web-ui-v2/API-CONTRACT.md)（新增接口）。
效果基准：`docs/web-ui-v2/preview.html`。

技术栈：React 19 · TypeScript 5.9 · Vite 8 · TanStack Router（history 模式）· TanStack Query · React Aria Components · CSS 变量令牌 + CSS Modules · @tanstack/react-virtual · Vitest + Testing Library。

## 命令

在 `core/web-console/ui/` 下执行（pnpm 10）：

| 命令 | 作用 |
|---|---|
| `pnpm install` | 安装依赖（Gradle 用 `--frozen-lockfile`） |
| `pnpm dev` | 开发服务器 :5173，`/api`、`/ws`、`/plugin-assets` 代理到 `XK_BACKEND`（默认 `http://127.0.0.1:8090`），并把 Origin 改写为后端地址 |
| `pnpm dev:mock` 或 `XK_MOCK=1 pnpm dev` | 不连后端，使用内置 mock（见下文） |
| `pnpm typecheck` | 全部包 `tsc` |
| `pnpm test` | 全部包 Vitest |
| `pnpm build` | 构建 console 及其依赖包，产物输出到 `core/web-console/src/main/resources/web/`（清空后重写） |

Gradle：`:core:web-console:uiInstall` / `uiBuild` 接在 `processResources` 前；`-PskipUi=true` 跳过。

## 目录

```
ui/
├─ packages/tokens/       设计令牌：tokens.css（夜空 / 晨光 × 舒适 / 紧凑）、base.css（reset）、TS 常量
├─ packages/ui/           组件库 @xkbot/ui（组件清单见下文；示例见控制台 /design）
├─ packages/plugin-sdk/   插件前端 SDK 类型（PageContext / PageModule / definePage），P5 补全
└─ apps/console/
   ├─ index.html          不含内联脚本（CSP script-src 'self'）
   ├─ public/             favicon、theme-init.js（首屏前设主题）、plugin-frame.html/js（iframe 隔离宿主占位）
   ├─ mock/               仅开发期的 mock（vite 插件，不进生产包）
   └─ src/
      ├─ api/             类型化 API 客户端、DTO 类型、Query key、queryOptions、常用 mutation
      ├─ realtime/        通用 WS 工具（socket.ts）、/ws/events（events.ts）、主题 → 失效（invalidation.ts）
      ├─ auth/            会话（登录 / 登出 / 401 回跳）、角色守卫
      ├─ app/             路由表 router.tsx、导航与路由元信息 nav.ts、界面偏好 prefs.ts、RootLayout
      ├─ shell/           外壳：侧栏、顶栏、状态栏、命令面板、修改密码、RouteGate、shellStore
      ├─ components/      控制台内共享组件：PagePlaceholder、RouteTabs
      ├─ lib/             小工具（搜索参数解析）
      └─ pages/<page>/    每个页面一个目录（见下）
```

## 页面约定（多人并行开发）

每个页面目录 `src/pages/<page>/` 里有：

- `<Name>Page.tsx`：导出同名组件（路由按名字懒加载，自动代码分割）
- `search.ts`：导出该页的 `validateSearch`（URL 搜索参数类型 + 容错解析）
- 页面私有的组件、样式（`*.module.css`）、hooks、mutation 都放在本目录

| 路由 | 目录 / 组件 | search.ts 导出 |
|---|---|---|
| `/overview` | `overview/OverviewPage` | `validateSearch`（`drawer`） |
| `/logs` | `logs/LogsPage` | `validateSearch`（`logger`、`level`、`q`） |
| `/terminal`（admin） | `terminal/TerminalPage` | `validateSearch`（`cmd`） |
| `/audit` | `audit/AuditPage` | `validateSearch`（`filter`、`type`、`q`、`source`） |
| `/bots` · `/bots/groups` · `/bots/requests` | `bots/BotsPage` · `GroupsPage` · `RequestsPage`（共用 `BotTabs`） | `validateBotsSearch` · `validateGroupsSearch` · `validateRequestsSearch` |
| `/plugins` | `plugins/PluginsPage` | `validateSearch`（`id` = 打开详情抽屉、`q`、`state`） |
| `/permissions` · `/permissions/group` | `permissions/PermissionsPage` · `PermissionGroupsPage` | `validateUserSearch`（`qq`）· `validateGroupSearch`（`name`） |
| `/cooldowns` | `cooldowns/CooldownsPage` | `validateSearch` |
| `/config` · `/config/plugin/$pluginId` | `config/ConfigPage` · `PluginConfigPage` | `validateSearch` · `validatePluginSearch` |
| `/accounts`（admin）· `/accounts/sessions` | `accounts/AccountsPage` · `SessionsPage` | `validateSearch` · `validateSessionsSearch` |
| `/registry` | `registry/RegistryPage` | `validateSearch` |
| `/design` | `design/DesignPage`（已实现，即组件文档） | — |
| `/p/$pluginId/$` | `plugin-host/PluginHostPage`（P5 宿主占位） | `validateSearch` |
| `/login` | `login/LoginPage`（已实现） | `validateSearch`（`next`） |

**填充一个已有页面只改该页面目录**：替换 `<Name>Page.tsx` 的内容（删掉 `PagePlaceholder`），需要新的搜索参数就改同目录的 `search.ts`（函数名与返回类型保持不变的前提下随意加字段）。不需要改 `router.tsx`、`nav.ts` 或任何共享文件。

**新增一个页面**（少见）才需要改共享文件：在 `app/nav.ts` 的 `AppPath` / `ROUTE_META`（及 `NAV`，如要进侧栏）加一项，在 `app/router.tsx` 加一条 `createRoute` 并放进 `routeTree`。

页面内的写法：

```tsx
import { getRouteApi, useNavigate } from "@tanstack/react-router";
import { useQuery, useMutation } from "@tanstack/react-query";
import { PageHeader, Card, Table, Button, confirm } from "@xkbot/ui";
import { api, q, qk, m } from "@/api";
import { RequireRole, useRole } from "@/auth/roles";
import { useEvent } from "@/realtime/events";

const route = getRouteApi("/_app/logs");          // 路由 id = "/_app" + 路径

export function LogsPage() {
  const search = route.useSearch();                // 类型来自 ./search.ts
  const navigate = route.useNavigate();
  navigate({ search: (s) => ({ ...s, level: "alert" }) });
  …
}
```

- 外壳已提供 `.page` 容器（最大宽 1560、内边距）、面包屑（来自路由 `staticData.crumbs`）、`document.title`。页面输出 `<PageHeader/>` + 内容即可。动态面包屑用 `useCrumbs(["插件页面", name])`（`@/shell/shellStore`）。
- 子路由标签页用 `@/components/RouteTabs`。
- 加载中可以直接渲染 `PagePending`（`@/shell/RouteStates`）。

## 角色

`user`（只读）< `admin`（写操作）< `superadmin`（管理账号）。服务端强制校验，前端只隐藏入口：

```tsx
const { role, isAdmin, can } = useRole();
<RequireRole min="admin"><Button variant="danger">卸载</Button></RequireRole>
```

路由级：`ROUTE_META[...].minRole`（如 `/terminal`、`/accounts`），不满足时 `RouteGate` 显示「权限不足」；侧栏 / 命令面板同时隐藏（账号页对 user 改指向「我的会话」）。

## API 客户端

`@/api` 导出 `api`（全部接口，按资源分组）、`q`（queryOptions 工厂）、`qk`（query key）、`m`（常用 mutationOptions）、类型。

- `credentials: "same-origin"`，会话在 HttpOnly Cookie 里，前端不保存 token。
- **401** → 清空缓存、断开事件流、跳 `/login?next=原路径`；登录后回跳（`next` 只接受站内路径）。
- **403** → 通知「权限不足」（同一时间只弹一次），抛 `ApiError{kind:"forbidden"}`。
- **429** → `kind:"rate_limited"`（登录页显示限流提示）。
- **HTTP 200 + `{ok:false, message}`** → 抛 `ApiError{kind:"business", message}`。`useMutation` 失败会统一弹通知，页面不用 try/catch；需要在表单里就地显示时加 `meta: { silentError: true }` 并读 `mutation.error`。
- 契约新增接口（`/api/overview`、`/api/requests`、`/api/ui/manifest`、`/api/plugins/failures`）后端未上线返回 404 时，`requests` / `manifest` / `failures` 按空数据处理。

Query key 约定：第一段是资源域，后续是参数；失效用前缀。

```ts
qk.plugins.all            // ["plugins"]            → 失效插件域下全部
qk.groups.list(botId)     // ["groups","list",id]
qk.pluginUi.data(id, src) // ["pluginUi",id,"data",src,{}]
useQuery(q.plugins());  useQuery(q.groups(botId));  useQuery(q.overview());  // 总览 10 秒轮询
```

Mutation 约定（`meta`）：

```ts
useMutation({ ...m.pluginReload() });            // 已带 invalidates + 成功 / 失败通知
useMutation({
  mutationFn: api.cooldowns.resetAll,
  meta: { invalidates: [qk.cooldowns.all], success: "已清空全部冷却", errorTitle: "重置失败" },
});
await confirm({ title: "卸载插件", danger: true, typeToConfirm: id, onConfirm: () => unload.mutateAsync(id) });
```

## 实时

- **事件流** `/ws/events`：登录后外壳连接（指数退避 1s → 30s 重连，状态栏显示状态与「立即重连」）。重连成功后让所有活跃 Query 失效（补漏）。主题 → 失效见 `realtime/invalidation.ts`：`audit.appended` → audit（并按审计类型失效 cooldowns / accounts / permissions）；`plugin.state` → plugins、overview、ui、status；`bot.state` → bots、status、overview；`requests.changed` → requests、overview；`ui.manifest.changed` → ui（侧栏与命令面板随之更新）。
- 页面订阅：`useEvent("plugin.state", (d) => …)`、`useEvent("plugin.signin.*", …)`（`*` 只能在末段），组件卸载自动退订。
- **通用 WS**（日志页接 `/ws/logs`）：

```ts
import { useSocket } from "@/realtime/socket";
const { state } = useSocket({ path: "/ws/logs", enabled: !paused, onMessage: (e) => push(e as LogEvent) });
```

`ReconnectingSocket` 也可在 React 外使用；服务端 1008 关闭（未登录 / Origin 不匹配）时触发 `onPolicyClose`。

## 组件（@xkbot/ui）

全部组件的示例在控制台 **/design**（设计规范页，替代 Ladle）。应用根部已渲染 `<OverlayHost/>`（通知 + 命令式确认框）。

| 类别 | 组件 |
|---|---|
| 基础 | `Icon`（60 余个，按名称取用，未知名称显示 box）、`Button`（default / primary / ghost / danger / danger-solid，`onPress`，`loading`）、`IconButton`（`label` 必填）、`buttonClass()`（给 Link 套按钮外观） |
| 表单 | `Input`、`Textarea`、`Search`、`Field`（label / help / error 自动关联）、`Select`、`Combobox`、`Switch`、`Segmented`、`Checkbox` |
| 展示 | `Badge`、`Chip`、`Card`（`pluginOwned` 紫色描边）、`OwnerTag`、`Stat`、`Callout`、`Empty`、`Skeleton`、`Progress`、`KV`、`Timeline`、`LogLine` / `LogView` / `LogLevelText`、`BarChart`、`HBar`、`Sparkline`、`PageHeader`、`CodeBlock`、`Pulse`、`Avatar`、`PluginAvatar`、`Kbd`、`Spinner`、`Divider` |
| 布局 | `Grid`（1–4 / main / side，窄屏自动降列）、`Stack`、`Row`、`Toolbar`、`List` / `ListItem`、`Tabs`（受控或 `href` 路由标签） |
| 表格 | `Table`：排序（`aria-sort`，客户端或 `manualSort`）、行点击（Enter）、行内动作、> 150 行自动虚拟化、骨架加载、空状态、窄屏隐藏列 |
| 浮层 | `Drawer`（右侧检查抽屉）、`Dialog`、`ConfirmDialog` / `confirm()`（`typeToConfirm`、审计提示、`onConfirm` 异步）、`toast()`、`Tooltip`、`Menu` / `MenuItem`、`CommandPalette` |
| 工具 | `format`（number / percent / duration / uptime / bytes / datetime / clock / relative）、`cx` |

令牌（`@xkbot/tokens`）：CSS 变量见 `tokens.css`；`colors`、`density`、`contrastRatio()` 等 TS 常量。测试会校验 CSS 与 TS 取值一致，以及三级文字在页面底 / 卡片 / 浮层上对比度 ≥ 4.5:1。

## Mock（仅开发期）

`pnpm dev:mock`（或 `XK_MOCK=1 pnpm dev`）启用 `apps/console/mock/`：Vite 插件里的 HTTP 中间件 + WebSocket，只在 `vite serve` 时挂载，不会进生产包。

- 账号：`xingkong`（superadmin）、`mio`（admin）、`ops-bot`（user），密码都是 `xkbot-mock`。
- 行为与后端一致：Cookie 会话 `xk_session`、401 / 403（user 调写接口）、Cookie 写请求校验 Origin、登录失败 5 次 429、业务失败 200 + `{ok:false}`、`/ws/events`（支持 `?topics=`）与 `/ws/logs`（先回放 200 条历史，再每 0.7–2.2 秒推一条）。
- 写操作会修改内存数据并发布事件：重载插件（`plugin.state` reloading → enabled、`ui.manifest.changed`）、重连测试号（1.2 秒后 `bot.state`）、处理申请（`requests.changed`）、所有写操作都写审计（`audit.appended`）。
- 数据参考 preview 的示例数据：2 个 Bot（一个断开）、5 个插件（gacha 加载失败）、manifest 中 2 个插件页面、8 个群、4 条冷却规则、4 条申请、LuckPerms 用户 10001 与 4 个权限组、总览 11 条检查规则。
- 端口：`XK_PORT=5199 pnpm dev:mock`。

## 截图检查

`build/ui-check/check.mjs`：无头 Edge + CDP，登录 → 遍历全部路由 → 深 / 浅主题、舒适 / 紧凑、1440 / 1100 / 390 宽截图，检查横向溢出、控制台报错、外部资源请求。先起 `XK_PORT=5199 pnpm dev:mock`，再 `node build/ui-check/check.mjs`。截图在 `build/ui-check/shots/`。
