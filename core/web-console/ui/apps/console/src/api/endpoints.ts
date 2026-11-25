/**
 * 全部后端接口的类型化调用。页面优先用 queries.ts 的 queryOptions / mutations.ts，
 * 需要直接调用时用这里的 `api.xxx`。路径参数一律 encodeURIComponent。
 */
import { http, request } from "./client";
import type * as T from "./types";

const e = encodeURIComponent;

export const api = {
  auth: {
    login: (body: T.LoginRequest) => http.post<T.LoginResponse>("/api/auth/login", body, { skipAuthRedirect: true }),
    logout: () => http.post<T.AuthActionResult>("/api/auth/logout", {}, { skipAuthRedirect: true }),
    me: () => http.get<T.MeDto>("/api/auth/me", undefined, { skipAuthRedirect: true }),
    setupStatus: () => http.get<T.SetupStatusDto>("/api/auth/setup", undefined, { skipAuthRedirect: true }),
    setup: (body: T.SetupRequest) => http.post<T.LoginResponse>("/api/auth/setup", body, { skipAuthRedirect: true }),
    changePassword: (body: T.ChangePasswordRequest) => http.post<T.AuthActionResult>("/api/auth/password", body),
    sessions: () => http.get<T.SessionDto[]>("/api/auth/sessions"),
    revokeSession: (id: number) => http.del<T.RevokeSessionResult>(`/api/auth/sessions/${id}`),
  },
  accounts: {
    list: () => http.get<T.AccountDto[]>("/api/accounts"),
    create: (body: T.CreateAccountRequest) => http.post<T.CreateAccountResponse>("/api/accounts", body),
    remove: (id: number) => http.del<T.AccountActionResult>(`/api/accounts/${id}`),
    setRole: (id: number, role: T.Role) => http.post<T.AccountActionResult>(`/api/accounts/${id}/role`, { role } satisfies T.UpdateRoleRequest),
    resetPassword: (id: number, newPassword: string) => http.post<T.AccountActionResult>(`/api/accounts/${id}/password`, { newPassword } satisfies T.ResetPasswordRequest),
  },
  status: () => http.get<T.StatusDto>("/api/status"),
  stats: () => http.get<T.CommandStatsDto>("/api/stats"),
  config: () => http.get<T.ConfigDto>("/api/config"),
  bots: {
    list: () => http.get<T.BotInfo[]>("/api/bots"),
    profiles: () => http.get<T.BotProfile[]>("/api/bots/profiles"),
    createProfile: (body: T.BotProfileRequest) => http.post<T.BotProfileActionResult>("/api/bots/profiles", body),
    updateProfile: (id: string, body: T.BotProfileRequest) => request<T.BotProfileActionResult>(`/api/bots/profiles/${e(id)}`, { method: "PUT", body }),
    deleteProfile: (id: string) => http.del<T.BotProfileActionResult>(`/api/bots/profiles/${e(id)}`),
    reconnect: (sessionLabel: string) => http.post<T.BotReconnectResult>(`/api/bots/${e(sessionLabel)}/reconnect`),
  },
  groups: {
    bots: () => http.get<number[]>("/api/groups/bots"),
    list: (botId: number) => http.get<T.GroupListResult>("/api/groups", { bot: botId }),
    send: (botId: number, groupId: number, text: string) => http.post<T.SendGroupMessageResult>(`/api/groups/${botId}/${groupId}/messages`, { text } satisfies T.SendGroupMessageRequest),
  },
  plugins: {
    list: () => http.get<T.PluginDto[]>("/api/plugins"),
    failures: () => http.get<T.PluginFailure[]>("/api/plugins/failures"),
    load: (id: string) => http.post<T.PluginActionResult>(`/api/plugins/${e(id)}/load`),
    unload: (id: string) => http.post<T.PluginActionResult>(`/api/plugins/${e(id)}/unload`),
    reload: (id: string) => http.post<T.PluginActionResult>(`/api/plugins/${e(id)}/reload`),
  },
  cooldowns: {
    list: () => http.get<T.CooldownRuleDto[]>("/api/cooldowns"),
    resetEntry: (body: T.ResetCooldownEntryRequest) => http.post<T.CooldownActionResult>("/api/cooldowns/reset-entry", body),
    resetRule: (rule: string) => http.post<T.CooldownActionResult>("/api/cooldowns/reset-rule", { rule } satisfies T.ResetCooldownRuleRequest),
    resetAll: () => http.post<T.CooldownActionResult>("/api/cooldowns/reset-all"),
  },
  exec: (payload: string) => http.post<T.ExecCommandResult>("/api/exec", { payload } satisfies T.ExecCommandRequest),
  audit: (q: T.AuditQuery = {}) => http.get<T.AuditEntry[]>("/api/audit", { ...q }),
  logs: { recent: (limit = 200) => http.get<T.LogEvent[]>("/api/logs/recent", { limit }) },
  permissions: {
    status: () => http.get<T.PermissionStatusDto>("/api/permissions/status"),
    user: (qq: number) => http.get<T.PermissionUserDto>(`/api/permissions/users/${qq}`),
    userNodes: (qq: number) => http.get<T.NodeRowDto[]>(`/api/permissions/users/${qq}/nodes`),
    setUserNode: (qq: number, body: T.SetNodeRequest) => http.post<T.PermissionActionResult>(`/api/permissions/users/${qq}/nodes`, body),
    userInheritance: (qq: number) => http.get<T.InheritanceRowDto[]>(`/api/permissions/users/${qq}/inheritance`),
    setUserInheritance: (qq: number, body: T.SetInheritanceRequest) => http.post<T.PermissionActionResult>(`/api/permissions/users/${qq}/inheritance`, body),
    groups: () => http.get<T.PermissionGroupDto[]>("/api/permissions/groups"),
    createGroup: (body: T.CreateGroupRequest) => http.post<T.PermissionActionResult>("/api/permissions/groups", body),
    updateGroup: (name: string, body: T.UpdateGroupRequest) =>
      request<T.PermissionActionResult>(`/api/permissions/groups/${e(name)}`, { method: "PUT", body }),
    deleteGroup: (name: string) => http.del<T.PermissionActionResult>(`/api/permissions/groups/${e(name)}`),
    groupMembers: (name: string) => http.get<T.InheritanceRowDto[]>(`/api/permissions/groups/${e(name)}/members`),
    groupNodes: (name: string) => http.get<T.NodeRowDto[]>(`/api/permissions/groups/${e(name)}/nodes`),
    setGroupNode: (name: string, body: T.SetNodeRequest) => http.post<T.PermissionActionResult>(`/api/permissions/groups/${e(name)}/nodes`, body),
    groupInheritance: (name: string) => http.get<T.InheritanceRowDto[]>(`/api/permissions/groups/${e(name)}/inheritance`),
    setGroupInheritance: (name: string, body: T.SetInheritanceRequest) => http.post<T.PermissionActionResult>(`/api/permissions/groups/${e(name)}/inheritance`, body),
    check: (body: T.CheckRequest) => http.post<T.CheckResultDto>("/api/permissions/check", body),
  },
  /* ---------- ★ 契约新增 ---------- */
  overview: {
    get: () => http.get<T.OverviewDto>("/api/overview"),
    ackSecurity: () => http.post<T.OkResult>("/api/overview/security/ack"),
  },
  requests: {
    list: () => http.get<T.RequestDto[]>("/api/requests"),
    handle: (id: string, body: T.HandleRequestBody) => http.post<T.OkResult>(`/api/requests/${e(id)}`, body),
    batch: (body: T.BatchRequestBody) => http.post<T.BatchRequestResult>("/api/requests/batch", body),
  },
  ui: {
    manifest: () => http.get<T.UiManifest>("/api/ui/manifest"),
    pageSchema: (pluginId: string, page: string) => http.get<T.PageSchema>(`/api/plugins/${e(pluginId)}/ui/pages/${e(page)}/schema`),
    widgetSchema: (pluginId: string, widget: string) => http.get<T.PageSchema>(`/api/plugins/${e(pluginId)}/ui/widgets/${e(widget)}/schema`),
    data: <R = unknown>(pluginId: string, source: string, query?: Record<string, string>) => http.get<R>(`/api/plugins/${e(pluginId)}/ui/data/${e(source)}`, query),
    action: (pluginId: string, action: string, body?: unknown) => http.post<T.PluginActionResponse>(`/api/plugins/${e(pluginId)}/ui/actions/${e(action)}`, body ?? {}),
    config: (pluginId: string) => http.get<T.PluginConfigDto>(`/api/plugins/${e(pluginId)}/ui/config`),
    saveConfig: (pluginId: string, body: T.PluginConfigSaveBody) => http.post<T.PluginConfigSaveResult>(`/api/plugins/${e(pluginId)}/ui/config`, body),
  },
};
