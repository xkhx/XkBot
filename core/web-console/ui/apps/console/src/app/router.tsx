/**
 * 路由表（TanStack Router，history 模式；Ktor serveSpa 对无扩展名路径返回 index.html）。
 *
 * 约定：每个页面在 src/pages/<page>/ 下有两个文件——
 *   <Name>Page.tsx  导出同名组件（这里按名字懒加载，代码分割）
 *   search.ts       导出 validateSearch（该页的 URL 搜索参数）
 * 填充 / 修改页面只改该目录，不需要改本文件。新增页面才需要在这里加一条路由，并在 app/nav.ts 加元信息。
 *
 * 页面里读取搜索参数：`getRouteApi("/_app/logs").useSearch()`（见 README）。
 */
import { createRootRouteWithContext, createRoute, createRouter, lazyRouteComponent, redirect } from "@tanstack/react-router";
import type { QueryClient } from "@tanstack/react-query";
import { isApiError } from "@/api/client";
import { q } from "@/api/queries";
import type { Role } from "@/api/types";
import { ROUTE_META, type AppPath } from "@/app/nav";
import { queryClient } from "@/app/queryClient";
import { RootLayout } from "@/app/RootLayout";
import { consumeJustLoggedOut, setLoginNavigator, setupRequired } from "@/auth/session";
import { AppShell } from "@/shell/AppShell";
import { PageError, PagePending } from "@/shell/RouteStates";
import { NotFoundPage } from "@/pages/not-found/NotFoundPage";

import * as overviewSearch from "@/pages/overview/search";
import * as logsSearch from "@/pages/logs/search";
import * as terminalSearch from "@/pages/terminal/search";
import * as auditSearch from "@/pages/audit/search";
import * as botsSearch from "@/pages/bots/search";
import * as pluginsSearch from "@/pages/plugins/search";
import * as permissionsSearch from "@/pages/permissions/search";
import * as cooldownsSearch from "@/pages/cooldowns/search";
import * as configSearch from "@/pages/config/search";
import * as accountsSearch from "@/pages/accounts/search";
import * as registrySearch from "@/pages/registry/search";
import * as pluginHostSearch from "@/pages/plugin-host/search";
import * as loginSearch from "@/pages/login/search";

declare module "@tanstack/react-router" {
  interface Register { router: typeof router }
  interface StaticDataRouteOption {
    /** 面包屑（最后一段同时用于 document.title） */
    crumbs?: string[];
    /** 页面最低角色；不足时显示「权限不足」（shell/RouteGate） */
    minRole?: Role;
  }
}

export interface RouterContext { queryClient: QueryClient }

const rootRoute = createRootRouteWithContext<RouterContext>()({
  component: RootLayout,
  notFoundComponent: NotFoundPage,
});

/* ---------------- 公开路由 ---------------- */

const loginRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/login",
  validateSearch: loginSearch.validateSearch,
  beforeLoad: async ({ context, search }) => {
    // 刚退出登录 / 被 401 踢下线：直接显示登录页，不再探测 /api/auth/me（一定是 401）
    if (consumeJustLoggedOut()) return;
    // 已登录直接回跳；未登录且控制台尚未初始化（没有任何账号）时去初始化页
    try { await context.queryClient.ensureQueryData(q.me()); } catch {
      if (await setupRequired()) throw redirect({ to: "/setup" });
      return;
    }
    throw redirect({ href: loginSearch.safeTarget(search.next) });
  },
  component: lazyRouteComponent(() => import("@/pages/login/LoginPage"), "LoginPage"),
});

/** 首次初始化：已初始化（或接口不可用）时回登录页 */
const setupRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/setup",
  beforeLoad: async () => {
    if (!(await setupRequired())) throw redirect({ to: "/login" });
  },
  component: lazyRouteComponent(() => import("@/pages/setup/SetupPage"), "SetupPage"),
});

const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/",
  beforeLoad: () => { throw redirect({ to: "/overview" }); },
});

/* ---------------- 需要登录的区域（外壳） ---------------- */

const appRoute = createRoute({
  getParentRoute: () => rootRoute,
  id: "_app",
  beforeLoad: async ({ context, location }) => {
    try {
      await context.queryClient.ensureQueryData(q.me());
    } catch (e) {
      if (isApiError(e) && e.kind === "unauthorized") throw redirect({ to: "/login", search: { next: location.href } });
      throw e;
    }
  },
  component: AppShell,
  errorComponent: PageError,
  notFoundComponent: NotFoundPage,
});

const meta = (p: AppPath) => ROUTE_META[p];

const overviewRoute = createRoute({ getParentRoute: () => appRoute, path: "/overview", staticData: meta("/overview"), validateSearch: overviewSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/overview/OverviewPage"), "OverviewPage") });
const logsRoute = createRoute({ getParentRoute: () => appRoute, path: "/logs", staticData: meta("/logs"), validateSearch: logsSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/logs/LogsPage"), "LogsPage") });
const terminalRoute = createRoute({ getParentRoute: () => appRoute, path: "/terminal", staticData: meta("/terminal"), validateSearch: terminalSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/terminal/TerminalPage"), "TerminalPage") });
const auditRoute = createRoute({ getParentRoute: () => appRoute, path: "/audit", staticData: meta("/audit"), validateSearch: auditSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/audit/AuditPage"), "AuditPage") });

const botsRoute = createRoute({ getParentRoute: () => appRoute, path: "/bots", staticData: meta("/bots"), validateSearch: botsSearch.validateBotsSearch,
  component: lazyRouteComponent(() => import("@/pages/bots/BotsPage"), "BotsPage") });
const botGroupsRoute = createRoute({ getParentRoute: () => appRoute, path: "/bots/groups", staticData: meta("/bots/groups"), validateSearch: botsSearch.validateGroupsSearch,
  component: lazyRouteComponent(() => import("@/pages/bots/GroupsPage"), "GroupsPage") });
const botRequestsRoute = createRoute({ getParentRoute: () => appRoute, path: "/bots/requests", staticData: meta("/bots/requests"), validateSearch: botsSearch.validateRequestsSearch,
  component: lazyRouteComponent(() => import("@/pages/bots/RequestsPage"), "RequestsPage") });

const pluginsRoute = createRoute({ getParentRoute: () => appRoute, path: "/plugins", staticData: meta("/plugins"), validateSearch: pluginsSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/plugins/PluginsPage"), "PluginsPage") });
const permissionsRoute = createRoute({ getParentRoute: () => appRoute, path: "/permissions", staticData: meta("/permissions"), validateSearch: permissionsSearch.validateUserSearch,
  component: lazyRouteComponent(() => import("@/pages/permissions/PermissionsPage"), "PermissionsPage") });
const permissionGroupRoute = createRoute({ getParentRoute: () => appRoute, path: "/permissions/group", staticData: meta("/permissions/group"), validateSearch: permissionsSearch.validateGroupSearch,
  component: lazyRouteComponent(() => import("@/pages/permissions/PermissionGroupsPage"), "PermissionGroupsPage") });
const cooldownsRoute = createRoute({ getParentRoute: () => appRoute, path: "/cooldowns", staticData: meta("/cooldowns"), validateSearch: cooldownsSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/cooldowns/CooldownsPage"), "CooldownsPage") });
const configRoute = createRoute({ getParentRoute: () => appRoute, path: "/config", staticData: meta("/config"), validateSearch: configSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/config/ConfigPage"), "ConfigPage") });
const pluginConfigRoute = createRoute({ getParentRoute: () => appRoute, path: "/config/plugin/$pluginId", staticData: { crumbs: ["治理", "配置", "插件配置"] }, validateSearch: configSearch.validatePluginSearch,
  component: lazyRouteComponent(() => import("@/pages/config/PluginConfigPage"), "PluginConfigPage") });

const accountsRoute = createRoute({ getParentRoute: () => appRoute, path: "/accounts", staticData: meta("/accounts"), validateSearch: accountsSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/accounts/AccountsPage"), "AccountsPage") });
const sessionsRoute = createRoute({ getParentRoute: () => appRoute, path: "/accounts/sessions", staticData: meta("/accounts/sessions"), validateSearch: accountsSearch.validateSessionsSearch,
  component: lazyRouteComponent(() => import("@/pages/accounts/SessionsPage"), "SessionsPage") });
const registryRoute = createRoute({ getParentRoute: () => appRoute, path: "/registry", staticData: meta("/registry"), validateSearch: registrySearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/registry/RegistryPage"), "RegistryPage") });
const designRoute = createRoute({ getParentRoute: () => appRoute, path: "/design", staticData: meta("/design"),
  component: lazyRouteComponent(() => import("@/pages/design/DesignPage"), "DesignPage") });

/** 插件页宿主：/p/{pluginId}/{pageId}/{subpath…}；splat 第一段是 pageId（为空 → 第一个已注册页面或 _about） */
const pluginHostRoute = createRoute({ getParentRoute: () => appRoute, path: "/p/$pluginId/$", staticData: { crumbs: ["插件页面"] }, validateSearch: pluginHostSearch.validateSearch,
  component: lazyRouteComponent(() => import("@/pages/plugin-host/PluginHostPage"), "PluginHostPage") });

/** 外壳内的兜底 404（保证 404 也带侧栏且经过登录检查） */
const appNotFoundRoute = createRoute({ getParentRoute: () => appRoute, path: "$", staticData: { crumbs: ["控制台", "404"] }, component: NotFoundPage });

const routeTree = rootRoute.addChildren([
  loginRoute,
  setupRoute,
  indexRoute,
  appRoute.addChildren([
    overviewRoute, logsRoute, terminalRoute, auditRoute,
    botsRoute, botGroupsRoute, botRequestsRoute,
    pluginsRoute, permissionsRoute, permissionGroupRoute, cooldownsRoute, configRoute, pluginConfigRoute,
    accountsRoute, sessionsRoute, registryRoute, designRoute,
    pluginHostRoute, appNotFoundRoute,
  ]),
]);

export const router = createRouter({
  routeTree,
  context: { queryClient },
  defaultPreload: "intent",
  defaultPreloadStaleTime: 0,
  defaultPendingComponent: PagePending,
  defaultPendingMs: 150,
  defaultErrorComponent: PageError,
  scrollRestoration: false,
});

setLoginNavigator((next) => { void router.navigate({ to: "/login", search: { next } }); });
