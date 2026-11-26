/**
 * Mock 接口实现：鉴权（Cookie xk_session / Bearer）、角色（admin 写接口 403）、Origin 校验、
 * 登录限流（5 次失败 → 429）、业务失败 200 + {ok:false}。路径与返回结构对齐后端与 API-CONTRACT。
 */
import { appendAudit, BOOT_AT, config, db, randi, VERSION, type MockAccount } from "./data";
import type { AttentionItem, OverviewCheck, OverviewDto, PluginState, Role } from "../src/api/types";
import type { MockCtx, MockExt } from "./ext/types";
import { runtimeExt } from "./ext/runtime";
import { governanceExt } from "./ext/governance";
import { pluginsExt } from "./ext/plugins";

const EXTS: MockExt[] = [runtimeExt, governanceExt, pluginsExt];

export interface Req {
  method: string;
  path: string;
  query: URLSearchParams;
  body: unknown;
  cookie: Record<string, string>;
  authorization?: string;
  origin?: string;
  host?: string;
  userAgent?: string;
  ip: string;
}
export interface Res { status: number; body?: unknown; headers?: Record<string, string> }
export type Publish = (topic: string, data: unknown) => void;

const json = (body: unknown, status = 200, headers?: Record<string, string>): Res => ({ status, body, headers });
const ok = (message = "") => json({ ok: true, message });
const fail = (message: string) => json({ ok: false, message });
const RANK: Record<Role, number> = { user: 0, admin: 1, superadmin: 2 };
const loginFails = new Map<string, number[]>();

export function sessionAccount(req: Pick<Req, "cookie" | "authorization">): { account: MockAccount; token: string } | null {
  const token = req.authorization?.startsWith("Bearer ") ? req.authorization.slice(7) : req.cookie["xk_session"];
  if (!token) return null;
  const s = db.sessions.find((x) => x.token === token);
  const account = s && db.accounts.find((a) => a.id === s.accountId);
  if (!s || !account) return null;
  s.lastUsedAt = Date.now();
  return { account, token };
}

function audit(actor: MockAccount | null, type: string, target: string, okv: boolean, message: string, publish: Publish) {
  publish("audit.appended", appendAudit({ source: "web", type, target, ok: okv, message, actor: actor?.username ?? null }));
}

/* ---------------- 总览聚合（11 条检查规则） ---------------- */
export function buildOverview(): OverviewDto {
  const EMPTY_EXTRA = { nickname: "", app: "", appVersion: "", protocolVersion: "", friendCount: 0, groupCount: 0, messagesIn: 0, messagesOut: 0, messagesFailed: 0, offlineSince: null as number | null };
  const bots = db.bots.map((b) => {
    const x = db.botExtra[b.id] ?? EMPTY_EXTRA;
    return { selfId: b.id, connected: b.connected, sessionLabel: b.sessionLabel, connectionType: b.connectionType, canReconnect: b.canReconnect,
      role: b.role, listenerLabel: b.listenerLabel ?? null, profileId: b.profileId ?? null, remoteAddress: b.remoteAddress ?? null,
      lastHeartbeatAt: b.connected ? Date.now() - (b.lastHeartbeatAgoMs ?? 0) : null, ...x, offlineSince: b.connected ? null : x.offlineSince };
  });
  // 监听器占位不是账号，不算断开
  const offline = bots.filter((b) => !b.connected && b.role !== "listener");
  const heapUsedMb = randi(380, 460), heapMaxMb = 1024;
  const errors1h = db.logs.filter((l) => l.level === "ERROR").length;
  const sec = db.security;
  const secOpen = (sec.authFail24h >= 5 || sec.bans24h > 0) && sec.lastEventAt > sec.ackAt;
  const reqF = db.requests.filter((r) => r.kind === "friend").length;
  const attention: AttentionItem[] = [];
  const checks: OverviewCheck[] = [];
  const mins = (t: number | null) => Math.max(1, Math.round((Date.now() - (t ?? Date.now())) / 60e3));

  checks.push({ id: "bot", rule: "Bot 连接断开", threshold: "断开超过 1 分钟", value: offline.length ? `${offline.length} 个断开` : "全部在线", triggered: offline.length > 0 });
  for (const b of offline) attention.push({ id: `bot:${b.selfId}`, rule: "bot", severity: "danger", title: `${b.nickname} 已断开 ${mins(b.offlineSince)} 分钟`,
    detail: `${b.sessionLabel} · ${b.canReconnect ? "正向连接每 30 秒自动重试" : "等待协议端重新连接"}`,
    actions: [{ label: "日志", kind: "navigate", to: "/logs?logger=OneBot" }, ...(b.canReconnect ? [{ label: "立即重连", kind: "bot.reconnect" as const, target: b.sessionLabel, primary: true }] : [])] });
  checks.push({ id: "pluginLoad", rule: "插件加载失败", threshold: "最近一次加载失败", value: db.failures.map((f) => f.id ?? f.file).join("、") || "无", triggered: db.failures.length > 0 });
  for (const f of db.failures) attention.push({ id: `plugin:${f.id}`, rule: "pluginLoad", severity: "warn", title: `插件 ${f.id ?? f.file} 加载失败`, detail: f.reason,
    actions: [{ label: "详情", kind: "navigate", to: `/plugins?id=${f.id}` }, { label: "重新加载", kind: "plugin.load", target: f.id ?? "", primary: true }] });
  checks.push({ id: "pluginErr", rule: "插件运行异常", threshold: "近 1 小时 ≥ 5 次", value: "0 次", triggered: false });
  checks.push({ id: "errLog", rule: "ERROR 日志", threshold: "近 1 小时 ≥ 10 条", value: `${errors1h} 条`, triggered: errors1h >= 10 });
  if (errors1h >= 10) attention.push({ id: "errLog", rule: "errLog", severity: "warn", title: `近 1 小时 ${errors1h} 条 ERROR 日志`, detail: "", actions: [{ label: "查看日志", kind: "navigate", to: "/logs?level=alert" }] });
  checks.push({ id: "latency", rule: "命令派发变慢", threshold: "P95 > 50 ms 持续 5 分钟", value: "P95 13.6 ms", triggered: false });
  checks.push({ id: "heap", rule: "JVM 堆内存", threshold: "使用率 > 85%", value: `${Math.round((heapUsedMb / heapMaxMb) * 100)}%`, triggered: false });
  checks.push({ id: "disk", rule: "磁盘剩余空间", threshold: "数据目录所在盘 < 1 GB", value: "46.3 GB", triggered: false });
  checks.push({ id: "lp", rule: "权限后端", threshold: "权限系统未就绪", value: "已连接", triggered: false });
  checks.push({ id: "req", rule: "待处理申请", threshold: "≥ 1 条", value: `${db.requests.length} 条`, triggered: db.requests.length > 0 });
  if (db.requests.length) attention.push({ id: "req", rule: "req", severity: "info", title: `${db.requests.length} 条申请待处理`,
    detail: [db.requests.length - reqF && `${db.requests.length - reqF} 条入群相关`, reqF && `${reqF} 条好友申请`].filter(Boolean).join(" · "),
    actions: [{ label: "去处理", kind: "navigate", to: "/bots/requests", primary: true }] });
  checks.push({ id: "sec", rule: "安全事件", threshold: "24 小时鉴权失败 ≥ 5 次或有 IP 被封", value: `失败 ${sec.authFail24h} 次 · 封禁 ${sec.bans24h} 个`, triggered: secOpen });
  if (secOpen) attention.push({ id: "sec", rule: "sec", severity: "warn", title: `24 小时内 ${sec.authFail24h} 次鉴权失败，${sec.bans24h} 个 IP 被封禁`, detail: "来源 203.0.113.77（经 CDN 解析的真实 IP）",
    actions: [{ label: "审计", kind: "navigate", to: "/audit?filter=security" }, { label: "知道了", kind: "security.ack" }] });
  const deploy = sec.plainHttp24h > 0 || sec.missingRealIp24h > 0 || !!sec.proxiedWithoutPublicUrl;
  checks.push({ id: "deploy", rule: "部署安全", threshold: "24 小时内有非本机明文 HTTP 请求；或可信代理转发缺少真实 IP 头；或经反代访问但未配置 public-url", value: `明文请求 ${sec.plainHttp24h} 次 · 缺真实 IP 头 ${sec.missingRealIp24h} 次${sec.proxiedWithoutPublicUrl ? " · 未配置 public-url" : ""}`, triggered: deploy });
  const order = { danger: 0, warn: 1, info: 2 } as const;
  attention.sort((a, b) => order[a.severity] - order[b.severity]);

  const enabled = db.plugins.filter((p) => p.state === "enabled").length;
  return {
    generatedAt: Date.now(), attention, checks, bots,
    plugins: { enabled, total: db.plugins.length, loadFailed: db.failures, runtimeErrors1h: 0 },
    resources: { heapUsedMb, heapMaxMb, cpuPercent: +(4 + Math.random() * 5).toFixed(1), threads: randi(84, 92), diskFreeGb: 46.3 },
    security: { ...sec },
    env: { version: VERSION, kotlin: "2.3", jdk: "Eclipse Temurin 21.0.5", os: "Linux 6.8 · x86_64", cpuCores: 4, startedAt: BOOT_AT, db: "H2 2.3（file）", poolActive: 2, poolMax: 10,
      dataDirMb: 182, logsDirMb: 64, publicUrl: "https://bot.example.com", listen: "127.0.0.1:8090", trustedProxies: ["127.0.0.1", "::1"], clientIpHeader: "X-Real-IP" },
    logs: { warn1h: db.logs.filter((l) => l.level === "WARN").length, error1h: errors1h },
    requestsPending: db.requests.length,
  };
}

/** 返回 null 表示该路径不由 mock 处理 */
export async function handle(req: Req, publish: Publish): Promise<Res | null> {
  const { method, path } = req;
  if (!path.startsWith("/api/")) return null;
  const write = method !== "GET" && method !== "HEAD";
  const b = (req.body ?? {}) as Record<string, unknown>;

  /* ---- 首次初始化（不需要会话）：mock 已预置账号，始终视为已初始化 ---- */
  if (path === "/api/auth/setup") {
    if (method === "GET") return json({ required: false });
    return json({ ok: false, message: "控制台已初始化，请直接登录" }, 409);
  }

  /* ---- 登录（不需要会话） ---- */
  if (path === "/api/auth/login" && method === "POST") {
    const fails = (loginFails.get(req.ip) ?? []).filter((t) => Date.now() - t < 5 * 60e3);
    if (fails.length >= 5) return json({ ok: false, message: "短时间内登录失败次数过多，请稍后重试" }, 429);
    const a = db.accounts.find((x) => x.username === b.username);
    if (!a || a.password !== b.password) {
      fails.push(Date.now()); loginFails.set(req.ip, fails);
      audit(null, "account.login.fail", `user=${String(b.username)} from=${req.ip}`, false, "用户名或密码错误", publish);
      return fail("用户名或密码错误");
    }
    loginFails.delete(req.ip);
    const token = `mock-${Math.random().toString(36).slice(2)}${Math.random().toString(36).slice(2)}`;
    db.sessions.unshift({ id: ++db.sessionSeq, token, accountId: a.id, createdAt: Date.now(), lastUsedAt: Date.now(), userAgent: req.userAgent ?? null, remoteAddr: req.ip });
    a.lastLoginAt = Date.now();
    audit(a, "account.login", `user=${a.username} from=${req.ip}`, true, "", publish);
    return json({ ok: true, message: "", token }, 200, { "Set-Cookie": `xk_session=${token}; HttpOnly; SameSite=Strict; Path=/` });
  }

  /* ---- 鉴权 ---- */
  const sess = sessionAccount(req);
  if (!sess) return json({ error: "Unauthorized", path }, 401);
  const me = sess.account;
  // Origin 校验：Cookie 鉴权的写请求必须带同源 Origin（契约 §1.2）
  if (write && !req.authorization && (!req.origin || new URL(req.origin).host !== req.host)) return json({ error: "Forbidden", message: "Origin 不匹配" }, 403);
  const needAdmin = () => (RANK[me.role] < RANK.admin ? json({ error: "Forbidden", message: "需要管理员权限" }, 403) : null);
  const seg = path.split("/").slice(2).map(decodeURIComponent); // ["auth","me"] …

  /* ---- 页面 agent 的扩展（mock/ext/*.ts），先于内建处理 ---- */
  const ctx: MockCtx = { req, me, write, body: b, seg, publish, json, needAdmin, audit: (type, target, okv, message) => audit(me, type, target, okv, message, publish) };
  for (const ext of EXTS) {
    const r = await ext(ctx);
    if (r) return r;
  }

  /* ---- auth / sessions ---- */
  if (path === "/api/auth/me") return json({ id: me.id, username: me.username, role: me.role, createdAt: me.createdAt, lastLoginAt: me.lastLoginAt });
  if (path === "/api/auth/logout" && write) {
    db.sessions = db.sessions.filter((s) => s.token !== sess.token);
    audit(me, "account.logout", `user=${me.username}`, true, "", publish);
    return json({ ok: true, message: "已登出" }, 200, { "Set-Cookie": "xk_session=; Max-Age=0; HttpOnly; SameSite=Strict; Path=/" });
  }
  if (path === "/api/auth/password" && write) {
    if (b.oldPassword !== me.password) return fail("旧密码错误");
    const pw = String(b.newPassword ?? "");
    if (pw.length < 10) return fail("密码长度至少 10 位");
    me.password = pw;
    db.sessions = db.sessions.filter((s) => s.accountId !== me.id || s.token === sess.token);
    audit(me, "account.password.self", `user=${me.username}`, true, "已修改密码并吊销其它设备 session", publish);
    return ok("密码已修改");
  }
  if (path === "/api/auth/sessions") {
    return json(db.sessions.filter((s) => s.accountId === me.id).sort((x, y) => y.lastUsedAt - x.lastUsedAt)
      .map(({ token, accountId: _a, ...s }) => ({ ...s, isCurrent: token === sess.token })));
  }
  if (seg[0] === "auth" && seg[1] === "sessions" && method === "DELETE") {
    const id = Number(seg[2]);
    const target = db.sessions.find((s) => s.id === id && s.accountId === me.id);
    if (!target) return fail("会话不存在");
    if (target.token === sess.token) return fail("不能吊销当前会话，请使用退出登录");
    db.sessions = db.sessions.filter((s) => s !== target);
    return ok("已吊销");
  }
  /* ---- 状态 / Bot / 群 ---- */
  if (path === "/api/status") return json({ running: true, uptimeMs: Date.now() - BOOT_AT, version: VERSION, bots: db.bots, pluginsCount: db.plugins.filter((p) => p.state === "enabled").length });
  if (path === "/api/bots") return json(db.bots);
  if (path === "/api/bots/profiles" && !write) return json(db.botProfiles);
  if (path === "/api/bots/profiles" && write) {
    const deny = needAdmin(); if (deny) return deny;
    const body = JSON.parse(String(req.body ?? "{}"));
    const profile = { id: `bot-${Date.now().toString(36)}`, name: body.name ?? "未命名", type: body.type ?? "forward", url: body.url ?? "", host: body.host ?? "", port: body.port ?? 0, path: body.path ?? "", tokenConfigured: Boolean(body.accessToken), connected: false, botId: null, lastHeartbeatAgoMs: null, sessionLabel: "", canReconnect: body.type !== "reverse" };
    db.botProfiles.push(profile);
    audit(me, "bot.profile.create", profile.name, true, "连接配置已创建", publish);
    return json({ ok: true, message: "连接配置已创建", profile });
  }
  if (seg[0] === "bots" && seg[1] === "profiles" && seg[2] && write) {
    const deny = needAdmin(); if (deny) return deny;
    const target = db.botProfiles.find((p) => p.id === seg[2]);
    if (!target) return fail("找不到连接配置");
    if (req.method === "DELETE") {
      db.botProfiles = db.botProfiles.filter((p) => p !== target);
      audit(me, "bot.profile.delete", target.id, true, "连接配置已删除", publish);
      return json({ ok: true, message: "已删除连接配置", profile: null });
    }
    const body = JSON.parse(String(req.body ?? "{}"));
    Object.assign(target, { name: body.name ?? target.name, type: body.type ?? target.type, url: body.url ?? target.url, host: body.host ?? target.host, port: body.port ?? target.port, path: body.path ?? target.path, tokenConfigured: body.clearAccessToken ? false : (body.accessToken ? true : target.tokenConfigured) });
    audit(me, "bot.profile.update", target.id, true, "连接配置已保存", publish);
    return json({ ok: true, message: "连接配置已保存", profile: target });
  }
  if (seg[0] === "bots" && seg[2] === "reconnect" && write) {
    const deny = needAdmin(); if (deny) return deny;
    const bot = db.bots.find((x) => x.sessionLabel === seg[1]);
    if (!bot) return fail(`连接不存在：${seg[1]}`);
    if (!bot.canReconnect) return fail("反向连接由协议端发起，无法主动重连");
    audit(me, "bot.reconnect", `session=${bot.sessionLabel}`, true, "已发起重连", publish);
    setTimeout(() => {
      bot.connected = true; bot.lastHeartbeatAgoMs = 300; db.botExtra[bot.id].offlineSince = null;
      publish("bot.state", { selfId: bot.id, connected: true, sessionLabel: bot.sessionLabel });
    }, 1200);
    return ok("已发起重连");
  }
  if (path === "/api/groups/bots") return json(db.bots.filter((x) => x.connected).map((x) => x.id));
  if (path === "/api/groups") {
    const bot = Number(req.query.get("bot"));
    if (!bot) return json({ ok: false, message: "缺少 bot 查询参数", groups: [] }, 400);
    const online = db.bots.find((x) => x.id === bot)?.connected;
    return online ? json({ ok: true, message: "", groups: db.groups.filter((g) => g.botId === bot) }) : json({ ok: false, message: "Bot 不在线", groups: [] });
  }
  if (seg[0] === "groups" && seg[3] === "messages" && write) {
    const deny = needAdmin(); if (deny) return deny;
    audit(me, "group.send", `bot=${seg[1]} group=${seg[2]}`, true, "已发送测试消息", publish);
    return json({ ok: true, message: "已发送", messageId: String(randi(100000, 999999)) });
  }

  /* ---- 插件 ---- */
  if (path === "/api/plugins") return json(db.plugins);
  if (path === "/api/plugins/failures") return json(db.failures);
  if (seg[0] === "plugins" && seg.length === 3 && ["load", "unload", "reload"].includes(seg[2]) && write) {
    const deny = needAdmin(); if (deny) return deny;
    const p = db.plugins.find((x) => x.id === seg[1]);
    if (!p) return fail(`插件不存在：${seg[1]}`);
    const act = seg[2];
    const setState = (s: PluginState) => { p.state = s; publish("plugin.state", { id: p.id, state: s, version: p.version }); };
    const bumpManifest = () => { if (db.manifest.some((m) => m.id === p.id)) { db.manifestRev++; publish("ui.manifest.changed", { rev: db.manifestRev }); } };
    if (act === "unload") {
      const dependents = db.plugins.filter((x) => x.state === "enabled" && x.depends.includes(p.id));
      if (dependents.length) return fail(`无法卸载：${dependents.map((x) => x.name).join("、")} 硬依赖 ${p.id}`);
      setState("unloaded"); bumpManifest();
      audit(me, "plugin.unload", `plugin=${p.id}`, true, `已卸载插件 ${p.id}`, publish);
      return ok(`已卸载插件 ${p.id}`);
    }
    if (act === "load" && p.state === "enabled") return fail(`插件 ${p.id} 已经加载`);
    setState("reloading"); bumpManifest();
    setTimeout(() => {
      p.state = "enabled"; p.error = null; db.failures = db.failures.filter((f) => f.id !== p.id);
      setState("enabled"); bumpManifest();
    }, 1600);
    audit(me, `plugin.${act}`, `plugin=${p.id}`, true, `已${act === "load" ? "加载" : "重载"}插件 ${p.id} v${p.version}`, publish);
    return ok(`已${act === "load" ? "加载" : "重载"}插件 ${p.id}`);
  }

  /* ---- 冷却 / 配置 / 统计 / 命令 ---- */
  if (path === "/api/cooldowns") {
    const t = Date.now();
    return json(db.cooldownRules.map((r) => ({ name: r.name, activeEntries: (db.buckets[r.name] ?? []).filter((x) => x.expireAt > t).map((x) => ({ keyEncoded: x.key, remainMillis: x.expireAt - t })) })));
  }
  if (path.startsWith("/api/cooldowns/reset-") && write) {
    const deny = needAdmin(); if (deny) return deny;
    const kind = path.slice("/api/cooldowns/reset-".length);
    if (kind === "all") { const n = Object.values(db.buckets).reduce((a, x) => a + x.length, 0); for (const k of Object.keys(db.buckets)) db.buckets[k] = []; audit(me, "cooldown.reset-all", "*", true, `已清空 ${n} 个冷却桶`, publish); return ok(`已清空 ${n} 个冷却桶`); }
    const rule = String(b.rule ?? "");
    if (!db.buckets[rule]) return fail(`规则不存在：${rule}`);
    if (kind === "rule") { const n = db.buckets[rule].length; db.buckets[rule] = []; audit(me, "cooldown.reset-rule", `rule=${rule}`, true, `已重置 ${n} 个冷却桶`, publish); return ok(`已重置 ${n} 个冷却桶`); }
    db.buckets[rule] = db.buckets[rule].filter((x) => x.key !== b.keyEncoded);
    audit(me, "cooldown.reset-entry", `rule=${rule} key=${String(b.keyEncoded)}`, true, "已重置 1 个冷却桶", publish);
    return ok("已重置 1 个冷却桶");
  }
  if (path === "/api/config") return json(config);
  if (path === "/api/stats") return json({ totalCount: 18234, items: [{ command: "签到", count: 9120, lastExecutedAtMs: Date.now() - 4e3 }, { command: "抽卡", count: 4210, lastExecutedAtMs: Date.now() - 31e3 }, { command: "help", count: 1904, lastExecutedAtMs: Date.now() - 600e3 }], latency: { avgMs: 4.8, p95Ms: 13.6, maxMs: 61.2, sampleCount: 4096 } });
  if (path === "/api/exec" && write) {
    const deny = needAdmin(); if (deny) return deny;
    const cmd = String(b.payload ?? "").trim();
    if (!cmd) return json({ error: "payload 不能为空" }, 400);
    const t0 = randi(2, 18);
    audit(me, "exec", cmd, true, "", publish);
    if (/^\/?(help|帮助)/.test(cmd)) return json({ status: "executed", exitCode: 1, remainMillis: null, errorMessage: null, output: ["可用命令：/help /plugin /echo /签到 /抽卡 /词库", "输入 /<命令> 查看子命令"], elapsedMs: t0 });
    if (/^\/?plugin list/.test(cmd)) return json({ status: "executed", exitCode: 1, remainMillis: null, errorMessage: null, output: db.plugins.map((p) => `${p.state === "enabled" ? "●" : "○"} ${p.id} ${p.version} · ${p.name}`), elapsedMs: t0 });
    if (/^\/?抽卡/.test(cmd)) return json({ status: "cooling", exitCode: null, remainMillis: 41_000, errorMessage: null, output: [], elapsedMs: t0 });
    if (/^\/?echo/.test(cmd)) return json({ status: "executed", exitCode: 1, remainMillis: null, errorMessage: null, output: [cmd.replace(/^\/?echo\s*(say\s*)?/, "") || "(空)"], elapsedMs: t0 });
    if (/^\/?boom/.test(cmd)) return json({ status: "failed", exitCode: null, remainMillis: null, errorMessage: "IllegalStateException: 示例错误（mock）", output: [], elapsedMs: t0 });
    return json({ status: "not_matched", exitCode: null, remainMillis: null, errorMessage: null, output: [], elapsedMs: t0 });
  }

  /* ---- 审计 / 日志 ---- */
  if (path === "/api/audit") {
    const limit = Number(req.query.get("limit") ?? 200), type = req.query.get("type") ?? "", qs = (req.query.get("q") ?? "").toLowerCase();
    return json(db.audit.filter((a) => a.type.startsWith(type) && (!qs || `${a.target} ${a.message}`.toLowerCase().includes(qs))).slice(0, limit));
  }
  if (path === "/api/logs/recent") return json(db.logs.slice(-Number(req.query.get("limit") ?? 200)));
  /* ---- 权限（内置 xkperm） ---- */
  if (seg[0] === "permissions") {
    if (seg[1] === "status") return json({ provider: "xkperm", available: true });
    if (seg[1] === "check") {
      const node = String(b.node ?? "");
      return json({
        node,
        result: "UNDEFINED",
        finalAllowed: false,
        superuser: false,
        decidedBy: null,
        candidates: [],
      });
    }
    if (seg[1] === "groups" && seg.length === 2) {
      if (!write) return json(db.lpGroups);
      const denyC = needAdmin(); if (denyC) return denyC;
      db.lpGroups.push({ name: String(b.name), displayName: String(b.displayName ?? b.name), weight: Number(b.weight ?? 0), builtin: false });
      return ok("已创建权限组");
    }
    if (seg[1] === "groups" && seg.length === 3 && write) {
      const denyD = needAdmin(); if (denyD) return denyD;
      const idx = db.lpGroups.findIndex((g) => g.name === seg[2]);
      if (idx >= 0 && db.lpGroups[idx].builtin) return json({ ok: false, message: "内置组不可删除" }, 200);
      const next = db.lpGroups.filter((g) => g.name !== seg[2]);
      db.lpGroups.splice(0, db.lpGroups.length, ...next);
      return ok("已删除权限组");
    }
    if (seg[1] === "groups" && seg.length === 4 && seg[3] === "members") return json([]);
    const isUser = seg[1] === "users", key = isUser ? Number(seg[2]) : seg[2], what = seg[3];
    const nodes = isUser ? db.lpUserNodes : db.lpGroupNodes, parents = isUser ? db.lpUserParents : db.lpGroupParents;
    const k = key as keyof typeof nodes & keyof typeof parents;
    if (!write) return json(what === "nodes" ? nodes[k] ?? [] : parents[k] ?? []);
    const deny = needAdmin(); if (deny) return deny;
    if (what === "nodes") {
      const list = (nodes[k] ??= []).filter((n) => n.key !== b.node);
      if (b.value !== "UNDEFINED") {
        list.push({
          key: String(b.node),
          value: b.value === "TRUE",
          contexts: (b.contexts as Record<string, string>) ?? {},
          expiry: (b.expiry as number | null | undefined) ?? null,
        });
      }
      nodes[k] = list;
    } else {
      const list = (parents[k] ??= []).filter((p) => p.groupName !== b.parent);
      if (b.add) {
        list.push({
          groupName: String(b.parent),
          value: true,
          contexts: (b.contexts as Record<string, string>) ?? {},
          expiry: (b.expiry as number | null | undefined) ?? null,
        });
      }
      parents[k] = list;
    }
    audit(me, `permission.${isUser ? "user" : "group"}.${what}`, `${isUser ? "qq" : "group"}=${key} ${String(b.node ?? b.parent)}`, true, "已写入", publish);
    return ok("已写入");
  }

  /* ---- 账号（admin；只能操作比自己低的角色） ---- */
  if (seg[0] === "accounts") {
    const deny = needAdmin(); if (deny) return deny;
    const pub = (a: MockAccount) => ({ id: a.id, username: a.username, role: a.role, createdAt: a.createdAt, lastLoginAt: a.lastLoginAt });
    if (seg.length === 1 && !write) return json(db.accounts.map(pub));
    if (seg.length === 1 && method === "POST") {
      const role = (b.role as Role) ?? "user";
      if (RANK[role] >= RANK[me.role]) return json({ ok: false, message: "只能创建比自己角色低的账号", account: null });
      if (db.accounts.some((a) => a.username === b.username)) return json({ ok: false, message: "用户名已存在", account: null });
      const a: MockAccount = { id: db.accountSeq++, username: String(b.username), role, createdAt: Date.now(), lastLoginAt: null, password: String(b.password) };
      db.accounts.push(a);
      audit(me, "account.create", `user=${a.username} role=${role}`, true, "", publish);
      return json({ ok: true, message: "已创建", account: pub(a) });
    }
    const target = db.accounts.find((a) => a.id === Number(seg[1]));
    if (!target) return fail("账号不存在");
    if (RANK[target.role] >= RANK[me.role]) return fail("不能操作同级或更高角色的账号");
    if (method === "DELETE") { db.accounts = db.accounts.filter((a) => a !== target); db.sessions = db.sessions.filter((s) => s.accountId !== target.id); audit(me, "account.delete", `user=${target.username}`, true, "", publish); return ok("已删除"); }
    if (seg[2] === "role") { target.role = b.role as Role; audit(me, "account.role", `user=${target.username} role=${String(b.role)}`, true, "", publish); return ok("已修改角色"); }
    if (seg[2] === "password") { target.password = String(b.newPassword); db.sessions = db.sessions.filter((s) => s.accountId !== target.id); audit(me, "account.password", `user=${target.username}`, true, `已重置账号 ${target.username} 的密码`, publish); return ok("已重置密码"); }
  }
  /* ---- ★ 总览 / 申请 ---- */
  if (path === "/api/overview") return json(buildOverview());
  if (path === "/api/overview/security/ack" && write) {
    const deny = needAdmin(); if (deny) return deny;
    db.security.ackAt = Date.now();
    audit(me, "overview.ack", "security", true, "已确认安全事件", publish);
    return ok();
  }
  if (path === "/api/requests") return json([...db.requests].sort((x, y) => y.at - x.at));
  if (seg[0] === "requests" && write) {
    const deny = needAdmin(); if (deny) return deny;
    const ids = seg[1] === "batch" ? ((b.ids as string[]) ?? []) : [seg[1]];
    const found = db.requests.filter((r) => ids.includes(r.id));
    if (!found.length) return fail("申请不存在或已过期");
    db.requests = db.requests.filter((r) => !ids.includes(r.id));
    const verdict = b.approve ? "同意" : "拒绝";
    for (const r of found) audit(me, r.kind === "friend" ? "request.friend" : "request.group", `user=${r.userId}${r.groupId ? ` group=${r.groupId}` : ""}`, true, verdict, publish);
    publish("requests.changed", { pending: db.requests.length });
    return seg[1] === "batch" ? json({ ok: true, done: found.length, failed: ids.length - found.length, message: "" }) : ok(`已${verdict}`);
  }

  /* ---- ★ 插件页面 ---- */
  if (path === "/api/ui/manifest") {
    const plugins = db.manifest
      .filter((m) => db.plugins.find((p) => p.id === m.id)?.state === "enabled")
      .map((m) => ({ ...m, pages: m.pages.filter((pg) => RANK[me.role] >= RANK[pg.minRole]), widgets: m.widgets.filter((w) => RANK[me.role] >= RANK[w.minRole]) }));
    return json({ rev: db.manifestRev, isolation: config.webConsole.pluginIsolation, plugins });
  }
  if (seg[0] === "plugins" && seg[2] === "ui") {
    const pid = seg[1];
    if (seg[3] === "pages" && seg[5] === "schema") {
      const pg = db.manifest.find((m) => m.id === pid)?.pages.find((x) => x.id === seg[4]);
      if (!pg || pg.kind !== "schema") return json({ error: "Not Found" }, 404);
      return json({ schema: 1, title: pg.title, sources: [{ name: "summary", refreshSec: 0, topics: [`plugin.${pid}.updated`] }],
        layout: { type: "stack", children: [{ type: "grid", columns: 4, children: [{ type: "stat", label: "今日签到", bind: "summary.today", unit: "人" }, { type: "stat", label: "昨日", bind: "summary.yesterday" }, { type: "stat", label: "7 日连签", bind: "summary.streak7" }, { type: "stat", label: "发放积分", bind: "summary.points", format: "number" }] }] } });
    }
    if (seg[3] === "data") return json(seg[4] === "summary" ? { today: 312, yesterday: 288, streak7: 96, points: 3870, history: Array.from({ length: 14 }, (_, i) => 250 + i * 6 + randi(0, 30)) } : {});
    if (seg[3] === "actions" && write) {
      const deny = needAdmin(); if (deny) return deny;
      audit(me, "plugin.action", `plugin=${pid} action=${seg[4]}`, true, "", publish);
      return json({ ok: true, message: "已执行", data: null, refresh: [] });
    }
    if (seg[3] === "config") {
      if (write) { const deny = needAdmin(); if (deny) return deny; audit(me, "plugin.config", `plugin=${pid}`, true, "已保存配置", publish); return json({ ok: true, message: "已保存，插件已热重载" }); }
      return json({ files: [{ file: "config.conf", title: "基础设置", fields: [
        { key: "enabled", label: "启用", help: "关闭后命令直接提示功能维护中", kind: "switch", secret: false, nullable: false, options: [], value: true },
        { key: "basePoints", label: "基础积分", help: "每次签到固定获得", kind: "number", secret: false, nullable: false, options: [], value: 10 },
        { key: "resetHour", label: "每日重置时刻", help: "按服务器时区", kind: "select", secret: false, nullable: false, options: ["0", "4", "6"], value: "4" },
        { key: "greeting", label: "回复模板", help: "可用占位符 {points} {streak}", kind: "textarea", secret: false, nullable: false, options: [], value: "签到成功！今日 +{points} 分，已连签 {streak} 天。" },
        { key: "apiKey", label: "第三方 API Key", help: "", kind: "text", secret: true, nullable: true, options: [], value: "******" },
      ] }] });
    }
  }
  return json({ error: "Not Found", path }, 404);
}
