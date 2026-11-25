/**
 * Query key 约定与 queryOptions 工厂。
 *
 * 约定：
 * - key 第一段是资源域（"auth" | "status" | "bots" | "groups" | "plugins" | "cooldowns" | "audit" | "logs" |
 *   "permissions" | "accounts" | "config" | "stats" | "overview" | "requests" | "ui" | "pluginUi"），
 *   后续段是参数。失效时用前缀：`invalidateQueries({ queryKey: qk.plugins.all })` 会让该域全部失效。
 * - 页面只通过 `qk.*` 生成 key，不手写数组；用 `useQuery(q.plugins())` 取数据。
 * - 事件流（events/invalidation.ts）按主题让对应域失效；写操作用 mutations.ts 的 `invalidates`。
 */
import { queryOptions } from "@tanstack/react-query";
import { api } from "./endpoints";
import { ApiError } from "./client";
import type { AuditQuery, UiManifest } from "./types";

export const qk = {
  auth: { all: ["auth"] as const, me: ["auth", "me"] as const, sessions: ["auth", "sessions"] as const },
  status: { all: ["status"] as const },
  stats: { all: ["stats"] as const },
  config: { all: ["config"] as const },
  bots: { all: ["bots"] as const, profiles: ["bots", "profiles"] as const },
  groups: {
    all: ["groups"] as const,
    bots: ["groups", "bots"] as const,
    list: (botId: number) => ["groups", "list", botId] as const,
  },
  plugins: { all: ["plugins"] as const, list: ["plugins", "list"] as const, failures: ["plugins", "failures"] as const },
  cooldowns: { all: ["cooldowns"] as const },
  audit: { all: ["audit"] as const, list: (q: AuditQuery) => ["audit", "list", q] as const },
  logs: { all: ["logs"] as const, recent: (limit: number) => ["logs", "recent", limit] as const },
  permissions: {
    all: ["permissions"] as const,
    status: ["permissions", "status"] as const,
    groups: ["permissions", "groups"] as const,
    user: (qq: number) => ["permissions", "user", qq, "summary"] as const,
    userNodes: (qq: number) => ["permissions", "user", qq, "nodes"] as const,
    userInheritance: (qq: number) => ["permissions", "user", qq, "inheritance"] as const,
    groupNodes: (name: string) => ["permissions", "group", name, "nodes"] as const,
    groupInheritance: (name: string) => ["permissions", "group", name, "inheritance"] as const,
  },
  accounts: { all: ["accounts"] as const },
  overview: { all: ["overview"] as const },
  requests: { all: ["requests"] as const },
  ui: { all: ["ui"] as const, manifest: ["ui", "manifest"] as const },
  pluginUi: {
    all: (pluginId: string) => ["pluginUi", pluginId] as const,
    page: (pluginId: string, page: string) => ["pluginUi", pluginId, "page", page] as const,
    widget: (pluginId: string, widget: string) => ["pluginUi", pluginId, "widget", widget] as const,
    data: (pluginId: string, source: string, query?: Record<string, string>) => ["pluginUi", pluginId, "data", source, query ?? {}] as const,
    config: (pluginId: string) => ["pluginUi", pluginId, "config"] as const,
  },
};

const EMPTY_MANIFEST: UiManifest = { rev: 0, isolation: "shadow", plugins: [] };
/** 契约新增接口在后端尚未上线时返回 404：按空数据处理，界面照常可用 */
async function orEmpty<T>(p: Promise<T>, empty: T): Promise<T> {
  try { return await p; } catch (e) { if (e instanceof ApiError && e.kind === "not_found") return empty; throw e; }
}

export const q = {
  me: () => queryOptions({ queryKey: qk.auth.me, queryFn: api.auth.me, staleTime: 60_000, retry: false }),
  sessions: () => queryOptions({ queryKey: qk.auth.sessions, queryFn: api.auth.sessions }),
  status: () => queryOptions({ queryKey: qk.status.all, queryFn: api.status, refetchInterval: 15_000 }),
  stats: () => queryOptions({ queryKey: qk.stats.all, queryFn: api.stats }),
  config: () => queryOptions({ queryKey: qk.config.all, queryFn: api.config, staleTime: 60_000 }),
  bots: () => queryOptions({ queryKey: qk.bots.all, queryFn: api.bots.list, refetchInterval: 15_000 }),
  botProfiles: () => queryOptions({ queryKey: qk.bots.profiles, queryFn: api.bots.profiles, refetchInterval: 15_000 }),
  groupBots: () => queryOptions({ queryKey: qk.groups.bots, queryFn: api.groups.bots }),
  groups: (botId: number) => queryOptions({ queryKey: qk.groups.list(botId), queryFn: () => api.groups.list(botId), enabled: botId > 0 }),
  plugins: () => queryOptions({ queryKey: qk.plugins.list, queryFn: api.plugins.list }),
  pluginFailures: () => queryOptions({ queryKey: qk.plugins.failures, queryFn: () => orEmpty(api.plugins.failures(), []) }),
  cooldowns: () => queryOptions({ queryKey: qk.cooldowns.all, queryFn: api.cooldowns.list }),
  audit: (query: AuditQuery = {}) => queryOptions({ queryKey: qk.audit.list(query), queryFn: () => api.audit(query) }),
  recentLogs: (limit = 200) => queryOptions({ queryKey: qk.logs.recent(limit), queryFn: () => api.logs.recent(limit) }),
  permissionStatus: () => queryOptions({ queryKey: qk.permissions.status, queryFn: api.permissions.status, staleTime: 60_000 }),
  permissionGroups: () => queryOptions({ queryKey: qk.permissions.groups, queryFn: api.permissions.groups }),
  permissionUser: (qq: number) => queryOptions({ queryKey: qk.permissions.user(qq), queryFn: () => api.permissions.user(qq), enabled: qq > 0 }),
  userNodes: (qq: number) => queryOptions({ queryKey: qk.permissions.userNodes(qq), queryFn: () => api.permissions.userNodes(qq), enabled: qq > 0 }),
  userInheritance: (qq: number) => queryOptions({ queryKey: qk.permissions.userInheritance(qq), queryFn: () => api.permissions.userInheritance(qq), enabled: qq > 0 }),
  groupNodes: (name: string) => queryOptions({ queryKey: qk.permissions.groupNodes(name), queryFn: () => api.permissions.groupNodes(name), enabled: !!name }),
  groupInheritance: (name: string) => queryOptions({ queryKey: qk.permissions.groupInheritance(name), queryFn: () => api.permissions.groupInheritance(name), enabled: !!name }),
  accounts: () => queryOptions({ queryKey: qk.accounts.all, queryFn: api.accounts.list }),
  /** 总览：每 10 秒轮询（契约 §4），并由 plugin.state / bot.state / requests.changed 立即失效 */
  overview: () => queryOptions({ queryKey: qk.overview.all, queryFn: api.overview.get, refetchInterval: 10_000 }),
  requests: () => queryOptions({ queryKey: qk.requests.all, queryFn: () => orEmpty(api.requests.list(), []) }),
  manifest: () => queryOptions({ queryKey: qk.ui.manifest, queryFn: () => orEmpty(api.ui.manifest(), EMPTY_MANIFEST), staleTime: 5 * 60_000 }),
  pageSchema: (pluginId: string, page: string) => queryOptions({ queryKey: qk.pluginUi.page(pluginId, page), queryFn: () => api.ui.pageSchema(pluginId, page) }),
  widgetSchema: (pluginId: string, widget: string) => queryOptions({ queryKey: qk.pluginUi.widget(pluginId, widget), queryFn: () => api.ui.widgetSchema(pluginId, widget) }),
  pluginData: <R = unknown>(pluginId: string, source: string, query?: Record<string, string>) =>
    queryOptions({ queryKey: qk.pluginUi.data(pluginId, source, query), queryFn: () => api.ui.data<R>(pluginId, source, query) }),
  pluginConfig: (pluginId: string) => queryOptions({ queryKey: qk.pluginUi.config(pluginId), queryFn: () => api.ui.config(pluginId) }),
};
