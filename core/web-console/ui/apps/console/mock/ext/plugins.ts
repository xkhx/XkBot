/**
 * Mock 扩展：插件页面（manifest、schema、data、actions、plugin-assets）（见 ./types.ts）。
 * 先于 routes.ts 内建逻辑执行，覆盖其中简化版的 manifest / schema；config 交给内建 / governance。
 *
 * 覆盖的示例：
 * - signin（Tier 1）：dashboard 看板、ranking 排行（行内动作 + typeToConfirm）、ops 运营台（Schema v1 全部节点类型）
 * - 小组件：signin/today（sm）、signin/trend（md）、wordbank/hits（sm）
 * - wordbank（Tier 2）：editor（SHADOW）与 editor-iframe（IFRAME），入口读 samples/custom-page-plugin 的构建产物
 * - echo：sandbox（IFRAME 隔离探针：读 localStorage / Cookie）、broken（mount 抛错）、future（schema: 2）
 * - groupguard：只有自动页（用于「固定到侧栏」）
 *
 * /plugin-assets/** 不在 /api 下：由 servePluginAsset() 处理，需要 mock/plugin.ts 在 /api 判断前调用它。
 */
import { existsSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { config, db, randi } from "../data";
import type { ManifestPlugin, Role } from "../../src/api/types";
import type { MockCtx, MockExt } from "./types";

const RANK: Record<Role, number> = { user: 0, admin: 1, superadmin: 2 };
const now = () => Date.now();

/* ---------------- Tier 2 静态资源 ---------------- */
const SAMPLE_WEB = fileURLToPath(new URL("../../../../../../../samples/custom-page-plugin/src/main/resources/web/", import.meta.url));

/** 示例插件构建产物的入口文件名（xkbot-web.json 的 editor 键）；未构建时为 null */
function sampleEntryFile(): string | null {
  try { return (JSON.parse(readFileSync(SAMPLE_WEB + "xkbot-web.json", "utf8")) as Record<string, string>).editor ?? null; } catch { return null; }
}

const ECHO_ASSETS: Record<string, string> = {
  // iframe 隔离探针：在沙箱里尝试读取宿主的 localStorage / Cookie / 父页面，并经桥调用数据源
  "sandbox-probe.js": `
const probes = [
  ["localStorage.getItem('xk.theme')", () => localStorage.getItem("xk.theme")],
  ["document.cookie", () => JSON.stringify(document.cookie)],
  ["window.parent.document.title", () => window.parent.document.title],
  ["self.origin（文档 origin）", () => self.origin, (v) => v === "null"],
  ["fetch('/api/auth/me')（直接请求，无会话）", null],
];
function el(tag, text, cls) { const n = document.createElement(tag); if (text != null) n.textContent = text; if (cls) n.className = cls; return n; }
export default {
  async mount(root, ctx) {
    const css = el("style");
    css.textContent = ".p{border:1px solid var(--border);border-radius:var(--r-lg);background:var(--surface-1);padding:var(--pad-card);display:flex;flex-direction:column;gap:12px}"
      + "table{width:100%;border-collapse:collapse;font-size:13px}td{padding:8px 10px;border-bottom:1px solid var(--border);vertical-align:top;overflow-wrap:anywhere}"
      + "td:first-child{font-family:var(--font-mono);color:var(--text-2);width:40%}.ok{color:var(--ok)}.no{color:var(--danger)}"
      + "button{height:var(--ctl-h);padding:0 12px;border-radius:var(--r-sm);border:1px solid var(--border-strong);background:var(--surface-2);color:var(--text-1)}"
      + ".row{display:flex;gap:8px;flex-wrap:wrap}.muted{color:var(--text-3);font-size:12px}";
    const box = el("div", null, "p");
    box.append(el("b", "沙箱内的插件脚本能读到什么？"), el("div", "iframe sandbox=\\"allow-scripts\\"（无 allow-same-origin），origin 为 null。", "muted"));
    const table = el("table"); const results = {};
    for (const [label, fn, safe] of probes) {
      const tr = el("tr"); tr.append(el("td", label));
      let text, blocked;
      if (fn) { try { const v = fn(); text = "可读：" + String(v); blocked = safe ? safe(v) : false; } catch (e) { text = "已阻止 · " + e.name; blocked = true; } }
      else { try { const r = await fetch("/api/auth/me", { credentials: "include" }); text = "HTTP " + r.status + "（无凭证）"; blocked = r.status === 401; } catch (e) { text = "已阻止 · " + e.name; blocked = true; } }
      results[label] = { text, blocked }; tr.append(el("td", text, blocked ? "ok" : "no")); table.append(tr);
    }
    window.__xkProbe = results;
    const viaHost = el("div", "经宿主桥调用 ctx.api.data(\\"probe\\")…", "muted");
    const sub = el("div", "ctx.route.subpath = \\"" + ctx.route.subpath + "\\"", "muted");
    const row = el("div", null, "row");
    const b1 = el("button", "ctx.ui.toast"); b1.onclick = () => ctx.ui.toast("来自 iframe 的通知", "由宿主代为显示", "info");
    const b2 = el("button", "子路由 → detail/1"); b2.onclick = () => ctx.route.navigate("detail/1");
    const b3 = el("button", "ctx.nav.open(https://evil.example)"); b3.onclick = () => ctx.nav.open("https://evil.example");
    row.append(b1, b2, b3);
    box.append(table, viaHost, sub, row); root.append(css, box);
    ctx.api.data("probe").then((d) => { viaHost.textContent = "经宿主桥：" + JSON.stringify(d); }, (e) => { viaHost.textContent = "桥调用失败：" + e.message; });
    this._sub = sub;
  },
  onRoute(s) { if (this._sub) this._sub.textContent = "ctx.route.subpath = \\"" + s + "\\"（onRoute，未重新挂载）"; },
};
`,
  "broken.js": `export default { mount() { throw new Error("TypeError: Cannot read properties of undefined (reading 'entries')  —  示例：插件初始化失败"); } };`,
};

export interface AssetRes { status: number; body: string | Buffer; headers: Record<string, string> }
const MIME: Record<string, string> = { js: "text/javascript; charset=utf-8", mjs: "text/javascript; charset=utf-8", css: "text/css; charset=utf-8", json: "application/json; charset=utf-8", svg: "image/svg+xml", png: "image/png" };
/**
 * GET /plugin-assets/{id}/{version}/{path}：不鉴权、带 CORS（契约 §1.6，供无源 iframe 以 module 方式加载）、immutable。
 * 返回 null 表示不是插件资源路径。
 */
export function servePluginAsset(pathname: string): AssetRes | null {
  if (!pathname.startsWith("/plugin-assets/")) return null;
  const headers = { "Access-Control-Allow-Origin": "*", "Cache-Control": "public, max-age=31536000, immutable", "X-Content-Type-Options": "nosniff" };
  const seg = pathname.split("/").slice(2).map((x) => { try { return decodeURIComponent(x); } catch { return ".."; } });
  const [pid, , ...rest] = seg;
  const file = rest.join("/");
  const notFound: AssetRes = { status: 404, body: "Not Found", headers: { ...headers, "Content-Type": "text/plain; charset=utf-8" } };
  if (!pid || !file || rest.some((x) => x === ".." || x === "" || x.includes("\\"))) return notFound;
  const type = MIME[file.split(".").pop() ?? ""] ?? "application/octet-stream";
  if (pid === "echo" && ECHO_ASSETS[file]) return { status: 200, body: ECHO_ASSETS[file], headers: { ...headers, "Content-Type": type } };
  if (pid === "wordbank") {
    const p = SAMPLE_WEB + file;
    if (existsSync(p)) return { status: 200, body: readFileSync(p), headers: { ...headers, "Content-Type": type } };
  }
  return notFound;
}

/* ---------------- manifest（覆盖 data.ts 的简化版；直接改 db.manifest，内建的重载逻辑据此 bump rev） ---------------- */
const ENTRY_PLACEHOLDER = "__sample__";
db.manifest = [
  { id: "signin", name: "每日签到", version: "2.3.1",
    pages: [
      { id: "dashboard", title: "签到看板", icon: "calendar", kind: "schema", minRole: "user", navOrder: 0, keywords: ["签到", "统计", "积分"] },
      { id: "ranking", title: "积分排行", icon: "trophy", kind: "schema", minRole: "user", navOrder: 1, keywords: ["排行", "积分", "连签"] },
      { id: "ops", title: "运营台", icon: "settings", kind: "schema", minRole: "admin", navOrder: 2, keywords: ["补签", "发放", "运营"] },
    ],
    widgets: [
      { id: "today", title: "今日签到", size: "sm", minRole: "user", link: "/p/signin/dashboard" },
      { id: "trend", title: "近 14 天签到趋势", size: "md", minRole: "user", link: "/p/signin/dashboard" },
    ] },
  { id: "wordbank", name: "词库问答", version: "1.8.0",
    pages: [
      { id: "editor", title: "词库编辑器", icon: "book", kind: "custom", minRole: "admin", navOrder: 0, keywords: ["词库", "回复", "关键词"], entry: ENTRY_PLACEHOLDER, isolation: "shadow" },
      { id: "editor-iframe", title: "词库编辑器（iframe）", icon: "lock", kind: "custom", minRole: "admin", navOrder: 1, keywords: ["词库", "iframe", "隔离"], entry: ENTRY_PLACEHOLDER, isolation: "iframe" },
    ],
    widgets: [{ id: "hits", title: "词库命中", size: "sm", minRole: "user", link: "/p/wordbank/editor" }] },
  { id: "echo", name: "Echo 示例", version: "1.0.0",
    pages: [
      { id: "sandbox", title: "iframe 隔离探针", icon: "lock", kind: "custom", minRole: "user", navOrder: 0, keywords: ["iframe", "沙箱", "sandbox"], entry: "/plugin-assets/echo/1.0.0/sandbox-probe.js", isolation: "iframe" },
      { id: "broken", title: "挂载失败示例", icon: "alert", kind: "custom", minRole: "user", navOrder: 1, keywords: ["错误", "error"], entry: "/plugin-assets/echo/1.0.0/broken.js", isolation: "shadow" },
      { id: "future", title: "新版 schema 示例", icon: "zap", kind: "schema", minRole: "user", navOrder: 2, keywords: ["schema", "升级"] },
      { id: "overlays", title: "弹窗示例", icon: "settings", kind: "schema", minRole: "admin", navOrder: 3, keywords: ["dialog", "drawer", "弹窗", "抽屉"] },
    ],
    widgets: [] },
] as ManifestPlugin[];
const wb = db.plugins.find((p) => p.id === "wordbank");
if (wb) wb.pages = 2;
const echo = db.plugins.find((p) => p.id === "echo");
if (echo) echo.pages = 4;

function manifestFor(me: { role: Role }) {
  const entryFile = sampleEntryFile();
  const plugins = db.manifest
    .filter((m) => db.plugins.find((p) => p.id === m.id)?.state === "enabled")
    .map((m) => ({
      ...m,
      pages: m.pages.filter((pg) => RANK[me.role] >= RANK[pg.minRole]).map((pg) => pg.entry === ENTRY_PLACEHOLDER
        ? { ...pg, entry: `/plugin-assets/${m.id}/${m.version}/${entryFile ?? "editor-未构建.js"}` } : pg),
      widgets: m.widgets.filter((w) => RANK[me.role] >= RANK[w.minRole]),
    }));
  return { rev: db.manifestRev, isolation: config.webConsole.pluginIsolation === "iframe" ? "iframe" as const : "shadow" as const, plugins };
}
/* ---------------- 插件数据（内存，可被动作修改） ---------------- */
const NAMES = ["夜航星", "阿柚", "Mio", "一只咸鱼", "北极星", "Kai", "小满", "落雪", "Akira", "月下独酌", "柠檬茶", "Rin", "白桃乌龙", "无名氏", "雨宫", "青柠", "Sora", "长夜"];
const signin = {
  summary: { today: 312, yesterday: 288, streak7: 96, points: 3870 },
  history: Array.from({ length: 14 }, (_, i) => ({ day: now() - (13 - i) * 864e5, count: Math.round(250 + Math.sin(i / 2.2) * 40 + i * 3 + randi(0, 30)) })),
  ranking: NAMES.map((name, i) => ({ rank: i + 1, name, qq: 10001 + i * 37, group: 700100001 + (i % 3), streak: Math.max(1, 46 - i * 3 - randi(0, 2)), points: 2400 - i * 131 - randi(0, 40), last: now() - randi(1, 600) * 60e3 })),
};
const rerank = () => { signin.ranking.sort((a, b) => b.points - a.points).forEach((r, i) => { r.rank = i + 1; }); };

interface WbEntry { id: number; pattern: string; replies: string[]; match: "exact" | "contains" | "regex"; enabled: boolean; hits: number; updatedAt: number }
let wbSeq = 6;
let wordbank: WbEntry[] = [
  { id: 1, pattern: "早上好", match: "exact", replies: ["早呀～今天也要元气满满", "早安！记得吃早饭"], hits: 1288, enabled: true, updatedAt: now() - 864e5 },
  { id: 2, pattern: "^(晚安|睡了)$", match: "regex", replies: ["晚安，好梦 🌙"], hits: 964, enabled: true, updatedAt: now() - 3 * 864e5 },
  { id: 3, pattern: "怎么用", match: "contains", replies: ["发送 /help 查看全部命令", "直接发 /命令名 可以看子命令菜单"], hits: 512, enabled: true, updatedAt: now() - 5 * 864e5 },
  { id: 4, pattern: "抽卡概率", match: "contains", replies: ["SSR 2%，90 抽保底"], hits: 233, enabled: true, updatedAt: now() - 9 * 864e5 },
  { id: 5, pattern: "加群", match: "contains", replies: ["入群需回答验证问题，管理员会尽快审核"], hits: 87, enabled: false, updatedAt: now() - 12 * 864e5 },
  { id: 6, pattern: "^/?bot状态$", match: "regex", replies: ["运行中，详情请看 Web 控制台"], hits: 41, enabled: true, updatedAt: now() - 20 * 864e5 },
];

interface Provider { id: string; name: string; baseUrl: string; apiKey: string; model: string; timeout: number; enabled: boolean; note: string }
const providers: Provider[] = [
  { id: "openai", name: "OpenAI", baseUrl: "https://api.openai.com/v1", apiKey: "sk-mock-1", model: "gpt-4o", timeout: 30, enabled: true, note: "主力供应商" },
  { id: "qwen", name: "通义千问", baseUrl: "https://dashscope.aliyuncs.com/compatible-mode/v1", apiKey: "sk-mock-2", model: "qwen-max", timeout: 45, enabled: true, note: "" },
  { id: "deepseek", name: "DeepSeek", baseUrl: "https://api.deepseek.com", apiKey: "sk-mock-3", model: "deepseek-chat", timeout: 60, enabled: false, note: "备用" },
];

/* ---------------- Schema（契约 §7.3） ---------------- */
const S = (title: string, sources: unknown[], layout: unknown) => ({ schema: 1, title, sources, layout });
const SUMMARY = { name: "summary", refreshSec: 30, topics: ["plugin.signin.updated"] };

const SCHEMAS: Record<string, unknown> = {
  "signin/dashboard": S("签到看板", [SUMMARY, { name: "history", topics: ["plugin.signin.updated"] }], { type: "stack", children: [
    { type: "grid", columns: 4, children: [
      { type: "stat", label: "今日签到", icon: "calendar", bind: "summary.today", unit: "人", hintBind: "summary.deltaText", tone: "accent" },
      { type: "stat", label: "昨日签到", icon: "clock", bind: "summary.yesterday", unit: "人" },
      { type: "stat", label: "连签 ≥ 7 天", icon: "zap", bind: "summary.streak7", unit: "人" },
      { type: "stat", label: "今日发放积分", icon: "star", bind: "summary.points", unit: "分", format: "number" },
    ] },
    { type: "grid", columns: "2:1", children: [
      { type: "card", title: "近 14 天签到人数", children: [{ type: "chart", kind: "bar", bind: "history", x: "day", y: "count", height: 140 }] },
      { type: "card", title: "运营操作", subtitle: "写操作需要管理员，执行者记入审计", children: [
        { type: "markdown", text: "补签与发放积分会写入审计 **plugin.action**，执行者为当前 Web 账号。更多操作见 [运营台](/p/signin/ops)。" },
        { type: "actions", items: [
          { action: "grantMakeup", label: "为 10001 补签昨天", icon: "calendar", confirm: "确定为 10001 补签 1 天？", body: { qq: 10001, days: 1 }, refresh: ["summary"], visibleFor: "admin" },
          { action: "recalc", label: "重算排行缓存", icon: "refresh", visibleFor: "admin" },
        ] },
      ] },
    ] },
  ] }),
  "signin/ranking": S("积分排行", [{ name: "ranking", topics: ["plugin.signin.updated"] }], { type: "card", title: "积分排行", subtitle: "按积分降序；清零需要输入对方 QQ 号确认", children: [
    { type: "table", bind: "ranking", rowKey: "qq", searchable: ["name", "qq"], pageSize: 8, empty: "还没有人签到", columns: [
      { key: "rank", label: "#", align: "right" }, { key: "name", label: "昵称" }, { key: "qq", label: "QQ", format: "qq" },
      { key: "streak", label: "连签（天）", align: "right" }, { key: "points", label: "积分", align: "right", format: "number" }, { key: "last", label: "最近签到", format: "relative" },
    ], rowActions: [
      { action: "resetUser", label: "清零", tone: "danger", visibleFor: "admin", confirm: "清零 {row.name}（{row.qq}）的积分与连签？此操作不可撤销。", typeToConfirm: "{row.qq}", body: { qq: "{row.qq}" }, refresh: ["ranking"] },
    ] },
  ] }),
  "echo/future": { schema: 2, title: "新版 schema 示例", sources: [], layout: { type: "stack", children: [{ type: "hologram" }] } },
  /** 弹窗示例：dialog 内编辑表单（initial 回填 + password）、drawer 内详情 + 表单，供 ui-check 截图 */
  "echo/overlays": { schema: 2, title: "弹窗示例", sources: [{ name: "providers" }], layout: { type: "stack", children: [
    { type: "dialog", id: "edit", title: "编辑供应商", subtitle: "修改后立即生效；API Key 留空表示不修改",
      sources: [{ name: "provider", query: { id: "{param.id}" } }], children: [
        { type: "form", initial: "provider", submit: { action: "saveProvider", label: "保存", icon: "check", body: { id: "{param.id}" }, refresh: ["providers"] }, fields: [
          { key: "name", label: "名称", kind: "text", required: true },
          { key: "baseUrl", label: "接口地址", kind: "text", required: true, placeholder: "https://…" },
          { key: "apiKey", label: "API Key", kind: "password", help: "出于安全考虑不回填" },
          { key: "model", label: "默认模型", kind: "select", options: [{ value: "gpt-4o", label: "gpt-4o" }, { value: "qwen-max", label: "qwen-max" }, { value: "deepseek-chat", label: "deepseek-chat" }] },
          { key: "timeout", label: "超时（秒）", kind: "number", default: 30 },
          { key: "enabled", label: "启用", kind: "switch", default: true },
          { key: "note", label: "备注", kind: "textarea", placeholder: "可选" },
        ] },
      ] },
    { type: "drawer", id: "detail", title: "供应商详情", subtitle: "只读信息 + 可编辑备注",
      sources: [{ name: "provider", query: { id: "{param.id}" } }], children: [
        { type: "kv", items: [{ label: "名称", bind: "provider.name" }, { label: "接口地址", bind: "provider.baseUrl" }, { label: "默认模型", bind: "provider.model" }, { label: "超时", bind: "provider.timeout" }] },
        { type: "form", initial: "provider", submit: { action: "saveProvider", label: "保存备注", body: { id: "{param.id}" }, refresh: ["providers"] }, fields: [
          { key: "note", label: "备注", kind: "textarea" },
        ] },
      ] },
    { type: "card", title: "模型供应商", subtitle: "行操作打开 dialog / drawer", children: [
      { type: "table", bind: "providers", rowKey: "id", columns: [{ key: "name", label: "名称" }, { key: "baseUrl", label: "接口地址" }, { key: "model", label: "默认模型" }], rowActions: [
        { kind: "openOverlay", target: "edit", label: "编辑", params: { id: "{row.id}" } },
        { kind: "openOverlay", target: "detail", label: "详情", params: { id: "{row.id}" } },
      ] },
    ] },
  ] } },
};
/** 运营台：覆盖 Schema v1 全部节点类型（含一个未知节点，演示降级） */
SCHEMAS["signin/ops"] = S("运营台", [SUMMARY, { name: "history" }, { name: "ranking" }, { name: "status", refreshSec: 10 }], { type: "stack", gap: "lg", children: [
  { type: "alert", tone: "info", title: "运营台", text: "本页演示 Schema v1 的全部节点：布局、展示、交互与 config-form。所有写操作都经宿主确认并写审计。" },
  { type: "section", title: "概况", description: "stat / kv / badge / text / chart（bar + line）", children: [
    { type: "grid", columns: 3, children: [
      { type: "stat", label: "今日签到", icon: "calendar", bind: "summary.today", unit: "人", hint: "每 30 秒刷新，签到事件推送时立即刷新" },
      { type: "stat", label: "签到率", icon: "chart", bind: "status.rate", format: "percent", tone: "ok", hintBind: "status.rateHint" },
      { type: "stat", label: "平均处理耗时", icon: "clock", bind: "status.avgMs", format: "duration", tone: "info" },
    ] },
    { type: "grid", columns: "1:2", children: [
      { type: "card", title: "运行状态", children: [
        { type: "kv", items: [
          { label: "数据库大小", bind: "status.dbBytes", format: "bytes" }, { label: "上次重算", bind: "status.lastRecalc", format: "datetime" },
          { label: "上次签到", bind: "status.lastSignin", format: "relative" }, { label: "管理员 QQ", bind: "status.ownerQq", format: "qq" },
          { label: "主群", bind: "status.mainGroup", format: "group" },
        ] },
        { type: "badge", bind: "status.mode", tone: "ok" },
        { type: "text", bind: "status.version", mono: true, tone: "accent" },
      ] },
      { type: "card", title: "近 14 天趋势", subtitle: "line 图", children: [{ type: "chart", kind: "line", bind: "history", x: "day", y: "count", height: 160 }] },
    ] },
  ] },
  { type: "tabs", tabs: [
    { label: "发放积分", children: [
      { type: "card", title: "手动发放", subtitle: "form：text / textarea / number / switch / select / multiselect / qq / group", children: [
        { type: "form", fields: [
          { key: "qq", label: "目标 QQ", kind: "qq", required: true, placeholder: "如 10001" },
          { key: "group", label: "所在群", kind: "group", placeholder: "可选，限定群内积分" },
          { key: "points", label: "积分", kind: "number", required: true, default: 10, help: "负数表示扣除" },
          { key: "reason", label: "原因", kind: "select", required: true, options: [{ value: "event", label: "活动奖励" }, { value: "fix", label: "补偿" }, { value: "other", label: "其他" }] },
          { key: "tags", label: "标签", kind: "multiselect", options: [{ value: "vip", label: "VIP" }, { value: "new", label: "新人" }, { value: "admin", label: "管理员" }] },
          { key: "nickname", label: "备注名", kind: "text", placeholder: "可选" },
          { key: "notify", label: "私聊通知对方", kind: "switch", default: true, help: "通过 Bot 私聊发送发放结果" },
          { key: "note", label: "附言", kind: "textarea", placeholder: "将附在通知末尾" },
        ], submit: { action: "grantPoints", label: "发放积分", icon: "gift", confirm: "向 {form.qq} 发放 {form.points} 分？", refresh: ["ranking", "summary"] } },
      ] },
    ] },
    { label: "排行前五", children: [
      { type: "table", bind: "ranking", rowKey: "qq", columns: [{ key: "rank", label: "#" }, { key: "name", label: "昵称" }, { key: "points", label: "积分", align: "right", format: "number" }], empty: "暂无数据" },
    ] },
    { label: "日志", children: [{ type: "log-view", levels: ["INFO", "WARN", "ERROR"], limit: 10 }] },
  ] },
  { type: "grid", columns: 2, children: [
    { type: "card", title: "批量操作", actions: [{ action: "recalc", label: "重算", icon: "refresh" }], children: [
      { type: "markdown", text: "批量操作说明：\n\n- **重算排行**：按积分重排，*约 1 秒*\n- **模拟失败**：演示动作返回 `ok: false` 时的通知\n\n1. 先确认影响范围\n2. 再执行\n\n文档：[XkBot 插件开发](https://example.com/docs)" },
      { type: "actions", items: [
        { action: "broadcast", label: "群发签到提醒", icon: "send", tone: "primary", confirm: "向全部 {query.scope} 群发送签到提醒？", body: { scope: "{query.scope}" } },
        { action: "simulateError", label: "模拟失败", icon: "alert" },
        { action: "wipeAll", label: "清空全部积分", icon: "trash", tone: "danger", confirm: "清空全部用户的积分与连签？", typeToConfirm: "signin", visibleFor: "superadmin" },
      ] },
    ] },
    { type: "card", title: "链接与占位", children: [
      { type: "link", label: "积分排行", to: "/p/signin/ranking", icon: "trophy" },
      { type: "link", label: "签到插件日志", to: "/logs?logger=Plugin.signin", icon: "logs" },
      { type: "empty", title: "暂无待审核的补签申请", description: "empty 节点" },
      { type: "hologram", text: "未来版本的节点类型" },
    ] },
  ] },
  { type: "section", title: "插件配置", description: "config-form：直接嵌入 Tier 0 配置表单", visibleFor: "admin", children: [
    { type: "card", children: [{ type: "config-form" }] },
  ] },
] });

const WIDGETS: Record<string, unknown> = {
  "signin/today": S("今日签到", [SUMMARY, { name: "history" }], { type: "stack", gap: "sm", children: [
    { type: "stat", label: "今日签到", icon: "calendar", bind: "summary.today", unit: "人", hintBind: "summary.deltaText", tone: "accent" },
    { type: "chart", kind: "bar", bind: "history", x: "day", y: "count", height: 56 },
  ] }),
  "signin/trend": S("近 14 天签到趋势", [{ name: "history", topics: ["plugin.signin.updated"] }], { type: "chart", kind: "line", bind: "history", x: "day", y: "count", height: 150 }),
  "wordbank/hits": S("词库命中", [{ name: "stats", topics: ["plugin.wordbank.updated"] }], { type: "stack", gap: "sm", children: [
    { type: "stat", label: "累计命中", icon: "book", bind: "stats.total", unit: "次", hintBind: "stats.hint" },
    { type: "kv", items: [{ label: "最热", bind: "stats.top.0.pattern" }, { label: "次热", bind: "stats.top.1.pattern" }, { label: "第三", bind: "stats.top.2.pattern" }] },
  ] }),
};
/* ---------------- 数据源（GET …/ui/data/{source}） ---------------- */
const DATA: Record<string, { minRole?: Role; get: (c: MockCtx) => unknown }> = {
  "signin/summary": { get: () => ({ ...signin.summary, deltaText: `较昨日 ${signin.summary.today >= signin.summary.yesterday ? "+" : ""}${signin.summary.today - signin.summary.yesterday} 人` }) },
  "signin/history": { get: () => signin.history },
  "signin/ranking": { get: (c) => signin.ranking.slice(0, Number(c.req.query.get("limit")) || 200) },
  "signin/status": { get: () => ({ rate: 0.62, rateHint: `${signin.summary.today} / 503 名活跃成员`, avgMs: 1840 + randi(0, 300), dbBytes: 18_874_368, lastRecalc: now() - 42 * 60e3,
    lastSignin: now() - randi(5, 90) * 1000, ownerQq: 10001, mainGroup: 700100001, mode: "运行中", version: "signin 2.3.1 · schema v1" }) },
  "echo/providers": { minRole: "admin", get: () => providers.map(({ apiKey: _k, ...p }) => p) },
  "echo/provider": { minRole: "admin", get: (c) => { const p = providers.find((x) => x.id === c.req.query.get("id")); if (!p) return null; const { apiKey: _k, ...rest } = p; return rest; } },
  "wordbank/entries": { minRole: "admin", get: () => wordbank },
  "wordbank/stats": { get: () => {
    const top = [...wordbank].sort((a, b) => b.hits - a.hits);
    return { total: wordbank.reduce((a, w) => a + w.hits, 0), hint: `${wordbank.filter((w) => w.enabled).length} 条启用 · 共 ${wordbank.length} 条`, top };
  } },
  "echo/probe": { get: (c) => ({ via: "宿主代发 GET /api/plugins/echo/ui/data/probe", user: c.me.username, serverTime: new Date().toISOString() }) },
};

/* ---------------- 动作（POST …/ui/actions/{action}）：默认 admin；返回 [ok, message, data?] ---------------- */
type ActionOut = [boolean, string, unknown?];
const ACTIONS: Record<string, { minRole?: Role; run: (b: Record<string, unknown>) => ActionOut }> = {
  "signin/resetUser": { run: (b) => {
    const r = signin.ranking.find((x) => x.qq === Number(b.qq));
    if (!r) return [false, `用户 ${String(b.qq)} 不在排行中`];
    r.points = 0; r.streak = 0; rerank();
    return [true, `已清零 ${r.name}（${r.qq}）的积分与连签`];
  } },
  "signin/grantMakeup": { run: (b) => { signin.summary.yesterday += 1; return [true, `已为 ${String(b.qq ?? 10001)} 补签 ${String(b.days ?? 1)} 天`]; } },
  "signin/recalc": { run: () => { rerank(); return [true, `排行缓存已重算（${signin.ranking.length} 人，${randi(300, 900)} ms）`]; } },
  "signin/broadcast": { run: (b) => [true, `已向 ${b.scope ? String(b.scope) : "全部"} 群发送签到提醒（3 个群）`] },
  "signin/simulateError": { run: () => [false, "示例失败：Bot 3000100002 不在线，无法发送"] },
  "signin/grantPoints": { run: (b) => {
    const qq = Number(b.qq), pts = Number(b.points);
    if (!Number.isFinite(pts) || pts === 0) return [false, "积分必须是非 0 整数"];
    let r = signin.ranking.find((x) => x.qq === qq);
    if (!r) { r = { rank: 0, name: String(b.nickname || `用户${qq}`), qq, group: Number(b.group) || 700100001, streak: 0, points: 0, last: now() }; signin.ranking.push(r); }
    r.points += pts; signin.summary.points += Math.max(0, pts); rerank();
    return [true, `已向 ${r.name}（${qq}）发放 ${pts} 分${b.notify ? "，并私聊通知" : ""}`];
  } },
  "signin/wipeAll": { minRole: "superadmin", run: () => { signin.ranking.forEach((r) => { r.points = 0; r.streak = 0; }); return [true, "已清空全部积分"]; } },
  "echo/saveProvider": { run: (b) => {
    const p = providers.find((x) => x.id === b.id);
    if (!p) return [false, `供应商 ${String(b.id)} 不存在`];
    for (const k of ["name", "baseUrl", "model", "note"] as const) if (typeof b[k] === "string") p[k] = b[k] as string;
    if (b.timeout != null && Number.isFinite(Number(b.timeout))) p.timeout = Number(b.timeout);
    if (typeof b.enabled === "boolean") p.enabled = b.enabled;
    if (typeof b.apiKey === "string" && b.apiKey) p.apiKey = b.apiKey;
    return [true, `已保存 ${p.name}`];
  } },
  "wordbank/save": { run: (b) => {
    const pattern = String(b.pattern ?? "").trim();
    const replies = (Array.isArray(b.replies) ? b.replies : []).map(String).map((x) => x.trim()).filter(Boolean);
    const match = b.match === "exact" || b.match === "regex" ? b.match : "contains";
    if (!pattern) return [false, "触发词不能为空"];
    if (!replies.length) return [false, "至少填写一条回复"];
    if (match === "regex") { try { new RegExp(pattern); } catch (e) { return [false, `正则无效：${(e as Error).message}`]; } }
    const id = Number(b.id) || 0;
    const old = wordbank.find((x) => x.id === id);
    if (id && !old) return [false, `词条 #${id} 不存在`];
    const saved: WbEntry = { id: id || ++wbSeq, pattern, replies, match, enabled: b.enabled !== false, hits: old?.hits ?? 0, updatedAt: now() };
    wordbank = old ? wordbank.map((x) => (x.id === id ? saved : x)) : [saved, ...wordbank];
    return [true, old ? "词条已保存" : "已新建词条", saved];
  } },
  "wordbank/delete": { run: (b) => {
    const id = Number(b.id);
    if (!wordbank.some((x) => x.id === id)) return [false, `词条 #${id} 不存在`];
    wordbank = wordbank.filter((x) => x.id !== id);
    return [true, "已删除词条", null];
  } },
};
const HANDLED = new Set(db.manifest.map((m) => m.id));
const enabled = (pid: string) => db.plugins.find((p) => p.id === pid)?.state === "enabled";

export const pluginsExt: MockExt = (c) => {
  const { seg, me, json } = c;
  if (c.req.path === "/api/ui/manifest" && !c.write) return json(manifestFor(me));
  if (seg[0] !== "plugins" || seg[2] !== "ui" || !HANDLED.has(seg[1])) return null;
  const pid = seg[1], kind = seg[3], name = seg[4];
  if (kind === "config") return null; // 配置表单交给 governance / 内建
  if (!enabled(pid)) return json({ error: "Not Found", message: `插件 ${pid} 未加载` }, 404);
  const deny = (min: Role) => (RANK[me.role] < RANK[min] ? json({ error: "Forbidden", message: `需要 ${min} 角色` }, 403) : null);
  const m = db.manifest.find((x) => x.id === pid)!;

  if (kind === "pages" && seg[5] === "schema" && !c.write) {
    const pg = m.pages.find((p) => p.id === name);
    if (!pg || pg.kind !== "schema" || !SCHEMAS[`${pid}/${name}`]) return json({ error: "Not Found" }, 404);
    return deny(pg.minRole) ?? json(SCHEMAS[`${pid}/${name}`]);
  }
  if (kind === "widgets" && seg[5] === "schema" && !c.write) {
    const w = m.widgets.find((x) => x.id === name);
    if (!w || !WIDGETS[`${pid}/${name}`]) return json({ error: "Not Found" }, 404);
    return deny(w.minRole) ?? json(WIDGETS[`${pid}/${name}`]);
  }
  if (kind === "data" && !c.write) {
    const d = DATA[`${pid}/${name}`];
    if (!d) return json({ error: "Not Found", message: `数据源 ${pid}/${name} 未注册` }, 404);
    return deny(d.minRole ?? "user") ?? json(d.get(c));
  }
  if (kind === "actions" && c.write) {
    const a = ACTIONS[`${pid}/${name}`];
    if (!a) return json({ error: "Not Found", message: `动作 ${pid}/${name} 未注册` }, 404);
    const no = deny(a.minRole ?? "admin");
    if (no) return no;
    const [ok, message, data = null] = a.run(c.body);
    c.audit("plugin.action", `plugin=${pid} action=${name}`, ok, message);
    if (ok) c.publish(`plugin.${pid}.updated`, { action: name });
    return json({ ok, message, data, refresh: [] });
  }
  return json({ error: "Not Found" }, 404);
};
