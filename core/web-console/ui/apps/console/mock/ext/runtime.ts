/**
 * Mock 扩展：总览、日志、终端、审计、连接与群组、申请（见 ./types.ts）。
 * 在内建 routes.ts 之前执行，只覆盖内建逻辑不够用的地方：
 * - GET /api/audit：source=persistent（只含安全事件，支持 limit / offset 分页，另有 3 天的示例历史）；memory 不支持 offset（与后端一致）
 * - GET /api/overview：ERROR 日志按近 1 小时窗口计数（内建按全部缓冲计数，dev server 开久了会一直触发）
 * - POST /api/requests/{id}：拒绝理由写进审计说明；Bot 不在线时返回 ok=false 并保留条目（契约 §5）
 * - POST /api/exec：补「签到」示例（控制台身份）
 */
import { appendAudit, db, randi } from "../data";
import { buildOverview } from "../routes";
import type { AuditEntry, LogEvent } from "../../src/api/types";
import type { MockExt } from "./types";

/** 与后端 AuditPersistence.SECURITY_EVENT_PREFIXES 一致 */
const SECURITY_PREFIXES = ["auth.", "account.login", "account.password", "account.create", "account.delete", "account.role", "account.session.revoke", "web.ip."];
const isSecurity = (type: string) => SECURITY_PREFIXES.some((p) => type.startsWith(p));
const MAX_LIMIT = 500;

/** 持久化库里比内存更早的安全事件（重启不丢的那部分） */
const persistedHistory: AuditEntry[] = (() => {
  const out: AuditEntry[] = [];
  const t0 = Date.now() - 3 * 3600e3;
  const ips = ["203.0.113.77", "198.51.100.24", "192.0.2.147", "203.0.113.9"];
  for (let i = 0; i < 86; i++) {
    const t = t0 - i * randi(20, 70) * 60e3;
    const r = i % 7;
    const ip = ips[i % ips.length];
    const [type, target, ok, message, actor] =
      r === 0 ? ["account.login", `user=mio from=${ip}`, true, "登录成功", "mio"]
      : r === 1 ? ["auth.fail", `/api/auth/login from ${ip}`, false, "用户名或密码错误", null]
      : r === 2 ? ["account.login", `user=xingkong from=${ip}`, true, "登录成功", "xingkong"]
      : r === 3 ? ["auth.fail", `/ws/logs from ${ip}`, false, "Token 鉴权失败", null]
      : r === 4 ? ["account.session.revoke", `session=${100 + i}`, true, "已吊销会话", "xingkong"]
      : r === 5 ? ["web.ip.ban", `ip=${ip}`, false, "鉴权失败累计超阈值，已临时封禁该 IP", null]
      : ["account.role", `user=ops-bot role=user`, true, "已修改角色", "xingkong"];
    out.push({ id: 100 + (86 - i), timeMs: t, source: "web", type, target, ok, message, actor } as AuditEntry);
  }
  return out;
})();

function auditQuery(query: URLSearchParams): AuditEntry[] {
  const limit = Math.min(MAX_LIMIT, Number(query.get("limit")) > 0 ? Number(query.get("limit")) : 200);
  const offset = Math.max(0, Number(query.get("offset")) || 0);
  const type = query.get("type") ?? "";
  const qs = (query.get("q") ?? "").toLowerCase();
  const match = (a: AuditEntry) => a.type.startsWith(type) && (!qs || `${a.target} ${a.message}`.toLowerCase().includes(qs));
  if (query.get("source") === "persistent") {
    const all = [...db.audit.filter((a) => isSecurity(a.type)), ...persistedHistory].sort((x, y) => y.timeMs - x.timeMs);
    return all.filter(match).slice(offset, offset + limit);
  }
  return db.audit.filter(match).slice(0, limit);
}

/** LogEvent.time 是服务器本地时间 HH:mm:ss.SSS：换算成今天（或昨天）的时间戳 */
function logTs(l: LogEvent, now: number): number {
  const [h, m, s] = l.time.split(":").map((x) => parseFloat(x));
  const d = new Date(now);
  d.setHours(h || 0, m || 0, 0, 0);
  let t = d.getTime() + (s || 0) * 1000;
  if (t > now + 60e3) t -= 86400e3;
  return t;
}

export const runtimeExt: MockExt = (ctx) => {
  const { req, seg, write, body, json, needAdmin, publish } = ctx;
  const path = req.path;

  if (path === "/api/audit" && !write) return json(auditQuery(req.query));

  if (path === "/api/overview" && !write) {
    const ov = buildOverview();
    const now = Date.now();
    const recent = db.logs.filter((l) => now - logTs(l, now) < 3600e3);
    const err1h = recent.filter((l) => l.level === "ERROR").length;
    const warn1h = recent.filter((l) => l.level === "WARN").length;
    ov.logs = { warn1h, error1h: err1h };
    const chk = ov.checks.find((c) => c.id === "errLog");
    if (chk) { chk.value = `${err1h} 条`; chk.triggered = err1h >= 10; }
    ov.attention = ov.attention.filter((a) => a.id !== "errLog");
    // 访问链路与安全来源 IP：与后端一样从配置 / 审计推出，不写 CDN 等无法得知的名称
    const e = ov.env;
    ov.env = { ...e, proxyChain: [
      ...(e.publicUrl ? [new URL(e.publicUrl).host] : []),
      ...(e.trustedProxies.length ? [`反向代理（${e.trustedProxies.join(", ")}）`] : []),
      ...(e.listen ? [e.listen] : []),
    ] };
    const lastSourceIp = "203.0.113.77";
    ov.security = { ...ov.security, lastSourceIp };
    for (const a of ov.attention) if (a.id === "sec") a.detail = `最近来源 ${lastSourceIp}`;
    if (err1h >= 10) {
      const at = ov.attention.findIndex((a) => a.severity === "info");
      const item = { id: "errLog", rule: "errLog", severity: "warn" as const, title: `近 1 小时 ${err1h} 条 ERROR 日志`, detail: "多数来自 OneBot 发送失败", actions: [{ label: "查看日志", kind: "navigate" as const, to: "/logs?level=alert" }] };
      if (at < 0) ov.attention.push(item); else ov.attention.splice(at, 0, item);
    }
    return json(ov);
  }

  if (seg[0] === "requests" && seg.length === 2 && seg[1] !== "batch" && write) {
    const deny = needAdmin(); if (deny) return deny;
    const r = db.requests.find((x) => x.id === seg[1]);
    if (!r) return json({ ok: false, message: "申请不存在或已过期" });
    if (!db.bots.find((b) => b.id === r.botId)?.connected) return json({ ok: false, message: `Bot ${r.botId} 不在线，申请已保留` });
    const approve = !!body.approve;
    const reason = typeof body.reason === "string" ? body.reason.trim() : "";
    db.requests = db.requests.filter((x) => x !== r);
    const verdict = approve ? "同意" : "拒绝";
    publish("audit.appended", appendAudit({
      source: "web", type: r.kind === "friend" ? "request.friend" : "request.group",
      target: `user=${r.userId}${r.groupId ? ` group=${r.groupId}` : ""}`, ok: true,
      message: reason && !approve ? `${verdict} · 理由：${reason}` : verdict, actor: ctx.me.username,
    }));
    publish("requests.changed", { pending: db.requests.length });
    return json({ ok: true, message: `已${verdict}` });
  }

  if (path === "/api/exec" && write && /^\/?签到/.test(String(body.payload ?? "").trim())) {
    const deny = needAdmin(); if (deny) return deny;
    const cmd = String(body.payload).trim();
    ctx.audit("exec", cmd, true, "executed");
    return json({ status: "executed", exitCode: 1, remainMillis: null, errorMessage: null, elapsedMs: randi(3, 12),
      output: ["控制台来源没有 QQ 身份，按测试用户 10001 处理", `签到成功！今日 +${randi(10, 24)} 分，已连签 23 天。`] });
  }

  return null;
};
