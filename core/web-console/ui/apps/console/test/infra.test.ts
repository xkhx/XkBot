import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, configureApi, request } from "@/api/client";
import { backoffDelay, ReconnectingSocket } from "@/realtime/socket";
import { eventStream, topicMatches } from "@/realtime/events";
import { hasRole, normalizeRole } from "@/auth/roles";
import { safeNext } from "@/auth/session";
import { buildPluginNav } from "@/shell/pluginNav";
import { validateNewPassword } from "@/shell/ChangePasswordDialog";
import { validateSearch as logsSearch } from "@/pages/logs/search";
import { isNavActive, NAV, ROUTE_META } from "@/app/nav";
import { Toaster, clearToasts } from "@xkbot/ui";
import { render, screen } from "@testing-library/react";
import { createElement } from "react";
import type { UiManifest } from "@/api/types";

const resp = (status: number, body: unknown) => new Response(body === undefined ? "" : JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

describe("API 客户端", () => {
  const fetchMock = vi.fn<typeof fetch>();
  beforeEach(() => { vi.stubGlobal("fetch", fetchMock); fetchMock.mockReset(); clearToasts(); });
  afterEach(() => vi.unstubAllGlobals());

  it("同源 Cookie、JSON body、查询参数", async () => {
    fetchMock.mockResolvedValue(resp(200, [1]));
    await request("/api/audit", { query: { limit: 20, q: "", type: undefined } });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe("/api/audit?limit=20");
    expect(init?.credentials).toBe("same-origin");
    fetchMock.mockResolvedValue(resp(200, { ok: true }));
    await request("/api/exec", { method: "POST", body: { payload: "/help" } });
    expect(fetchMock.mock.calls[1][1]?.body).toBe('{"payload":"/help"}');
  });

  it("401 → onUnauthorized；skipAuthRedirect 时不跳", async () => {
    const onUnauthorized = vi.fn();
    configureApi({ onUnauthorized });
    fetchMock.mockImplementation(async () => resp(401, { error: "Unauthorized" }));
    await expect(request("/api/status")).rejects.toMatchObject({ kind: "unauthorized" });
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    await expect(request("/api/auth/me", { skipAuthRedirect: true })).rejects.toBeInstanceOf(ApiError);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it("403 → 通知「权限不足」（去重）", async () => {
    fetchMock.mockImplementation(async () => resp(403, { error: "Forbidden", message: "需要管理员权限" }));
    render(createElement(Toaster));
    const e1 = await request("/api/plugins/a/reload", { method: "POST", body: {} }).catch((e) => e);
    await request("/api/plugins/b/reload", { method: "POST", body: {} }).catch(() => {});
    expect(e1).toMatchObject({ kind: "forbidden", message: "需要管理员权限", notified: true });
    expect(await screen.findAllByText("权限不足")).toHaveLength(1);
    expect(screen.getByText("需要管理员权限")).toBeInTheDocument();
  });

  it("HTTP 200 + ok:false → 业务错误；429 → rate_limited", async () => {
    fetchMock.mockResolvedValue(resp(200, { ok: false, message: "Bot 不在线" }));
    await expect(request("/api/bots/x/reconnect", { method: "POST", body: {} })).rejects.toMatchObject({ kind: "business", message: "Bot 不在线" });
    fetchMock.mockResolvedValue(resp(200, { ok: false, message: "旧密码错误" }));
    await expect(request("/x", { allowBusinessFailure: true })).resolves.toEqual({ ok: false, message: "旧密码错误" });
    fetchMock.mockResolvedValue(resp(429, { ok: false, message: "短时间内登录失败次数过多，请稍后重试" }));
    await expect(request("/api/auth/login", { method: "POST", body: {}, skipAuthRedirect: true })).rejects.toMatchObject({ kind: "rate_limited" });
  });

  it("网络失败 → network", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));
    await expect(request("/api/status")).rejects.toMatchObject({ kind: "network" });
  });
});

describe("实时通道", () => {
  it("指数退避：递增、封顶", () => {
    const mid = () => 0.5;
    expect(backoffDelay(0, {}, mid)).toBe(1000);
    expect(backoffDelay(1, {}, mid)).toBe(2000);
    expect(backoffDelay(3, {}, mid)).toBe(8000);
    expect(backoffDelay(20, {}, mid)).toBe(30_000);
    expect(backoffDelay(2, {}, () => 1)).toBeLessThanOrEqual(30_000);
  });

  it("主题匹配：末段通配", () => {
    expect(topicMatches("plugin.signin.*", "plugin.signin.updated")).toBe(true);
    expect(topicMatches("plugin.signin.*", "plugin.signing.x")).toBe(false);
    expect(topicMatches("*", "audit.appended")).toBe(true);
    expect(topicMatches("bot.state", "bot.state")).toBe(true);
  });

  it("eventStream 按主题分发", () => {
    const fn = vi.fn(), all = vi.fn();
    const off1 = eventStream.on("plugin.state", fn), off2 = eventStream.on("*", all);
    eventStream.dispatch({ topic: "plugin.state", ts: 1, data: { id: "signin", state: "reloading" } });
    eventStream.dispatch({ topic: "audit.appended", ts: 2, data: {} });
    eventStream.dispatch("not a frame");
    expect(fn).toHaveBeenCalledTimes(1);
    expect(fn.mock.calls[0][0]).toEqual({ id: "signin", state: "reloading" });
    expect(all).toHaveBeenCalledTimes(2);
    off1(); off2();
  });

  it("断线后按退避重连，重连成功回调 reconnected=true", () => {
    vi.useFakeTimers();
    const sockets: Array<{ onopen?: () => void; onclose?: (e: { code: number; reason: string }) => void; close: () => void }> = [];
    const onOpen = vi.fn();
    const s = new ReconnectingSocket({ path: "/ws/events", onOpen, backoff: { minMs: 100, jitter: 0 }, createSocket: () => { const x = { close() {} }; sockets.push(x); return x as unknown as WebSocket; } });
    s.connect();
    sockets[0].onopen!();
    expect(s.state).toBe("open");
    sockets[0].onclose!({ code: 1006, reason: "" });
    expect(s.state).toBe("reconnecting");
    vi.advanceTimersByTime(100);
    expect(sockets).toHaveLength(2);
    sockets[1].onopen!();
    expect(onOpen).toHaveBeenLastCalledWith({ reconnected: true });
    s.close();
    expect(s.state).toBe("closed");
    vi.useRealTimers();
  });
});

describe("鉴权与角色", () => {
  it("safeNext 只接受站内路径", () => {
    expect(safeNext("/logs?logger=OneBot")).toBe("/logs?logger=OneBot");
    expect(safeNext("//evil.com")).toBe("/overview");
    expect(safeNext("https://evil.com")).toBe("/overview");
    expect(safeNext("/\\evil.com")).toBe("/overview");
    expect(safeNext("/login?next=/x")).toBe("/overview");
    expect(safeNext(undefined)).toBe("/overview");
  });
  it("角色等级", () => {
    expect(hasRole("superadmin", "admin")).toBe(true);
    expect(hasRole("user", "admin")).toBe(false);
    expect(hasRole(null, "user")).toBe(false);
    expect(normalizeRole("ADMIN")).toBe("admin");
    expect(normalizeRole("weird")).toBe("user");
  });
  it("新密码校验与后端规则一致", () => {
    expect(validateNewPassword("short")).toMatch(/10/);
    expect(validateNewPassword("aaaaaaaaaaaa")).toMatch(/两类/);
    expect(validateNewPassword("abcdefgh12")).toBeNull();
  });
});

describe("导航与路由约定", () => {
  it("每个导航项都有路由元信息；子路由也算激活", () => {
    for (const g of NAV) for (const it of g.items) expect(ROUTE_META[it.to], it.to).toBeDefined();
    const bots = NAV.flatMap((g) => g.items).find((i) => i.to === "/bots")!;
    expect(isNavActive(bots, "/bots/groups")).toBe(true);
    expect(isNavActive(bots, "/botsx")).toBe(false);
  });
  it("插件导航：按角色过滤页面，固定的自动页", () => {
    const manifest: UiManifest = { rev: 3, isolation: "shadow", plugins: [
      { id: "signin", name: "每日签到", version: "1", widgets: [], pages: [
        { id: "ranking", title: "排行", icon: null, kind: "schema", minRole: "user", navOrder: 1, keywords: [] },
        { id: "dashboard", title: "看板", icon: null, kind: "schema", minRole: "user", navOrder: 0, keywords: [] },
        { id: "admin", title: "管理", icon: null, kind: "custom", minRole: "admin", navOrder: 2, keywords: [] },
      ] },
    ] };
    const plugins = [{ id: "echo", name: "Echo", version: "1", description: "", authors: [], depends: [], softDepends: [], permissions: [] }];
    const nav = buildPluginNav(manifest, plugins, ["echo"], "user", { signin: "reloading" });
    expect(nav.map((p) => p.id)).toEqual(["signin", "echo"]);
    expect(nav[0].pages.map((p) => p.id)).toEqual(["dashboard", "ranking"]);
    expect(nav[0].state).toBe("reloading");
    expect(nav[1].about.title).toBe("Echo");
  });
  it("搜索参数解析容错", () => {
    expect(logsSearch({ logger: "OneBot", level: "alert", q: "" })).toEqual({ logger: "OneBot", level: "alert" });
    expect(logsSearch({ level: "NOPE" })).toEqual({});
  });
});
