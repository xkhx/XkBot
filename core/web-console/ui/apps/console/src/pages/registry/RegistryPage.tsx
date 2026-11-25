/**
 * 扩展注册表 /registry：三层机制说明、生命周期、实时路由表（内建 + manifest 插件页 + 已固定的自动页）、
 * ui.manifest.changed / plugin.state 事件流、插件 HTTP 命名空间。
 */
import { useEffect, useSyncExternalStore } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { Badge, Card, CodeBlock, Icon, PageHeader, Table, buttonClass, format, type Column } from "@xkbot/ui";
import { q } from "@/api/queries";
import type { EventFrame } from "@/api/types";
import { NAV } from "@/app/nav";
import { usePrefs } from "@/app/prefs";
import { hasRole, useRole } from "@/auth/roles";
import { eventStream } from "@/realtime/events";
import s from "./Registry.module.css";

/* ---- 事件流：首次进入本页后开始收集（模块级环形缓冲，切页回来仍在） ---- */
const MAX_EVENTS = 50;
let events: EventFrame[] = [];
const subs = new Set<() => void>();
let started = false;
function startFeed() {
  if (started) return;
  started = true;
  const push = (_d: unknown, f: EventFrame) => { events = [f, ...events].slice(0, MAX_EVENTS); subs.forEach((fn) => fn()); };
  eventStream.on("ui.manifest.changed", push);
  eventStream.on("plugin.state", push);
}
function useFeed() {
  useEffect(startFeed, []);
  return useSyncExternalStore((f) => { subs.add(f); return () => subs.delete(f); }, () => events, () => events);
}
function describe(f: EventFrame): string {
  const d = (f.data ?? {}) as Record<string, unknown>;
  if (f.topic === "ui.manifest.changed") return `rev → ${String(d.rev)}`;
  return `${String(d.id)} → ${String(d.state)}${d.version ? ` · v${String(d.version)}` : ""}`;
}

type Kind = "builtin" | "auto" | "schema" | "custom";
interface RouteRow { path: string; kind: Kind; provider: string; to: string }
const KIND_BADGE: Record<Kind, [string, "default" | "info" | "plugin" | "ok"]> = {
  builtin: ["内建", "default"], auto: ["Tier 0 自动", "ok"], schema: ["Tier 1 声明式", "info"], custom: ["Tier 2 自定义", "plugin"],
};

const FLOW: Array<[string, string]> = [
  ["onEnable", "webUi { page(…) }"], ["注册表", "登记并 track 到资源作用域"], ["manifest", "rev+1，推送 ui.manifest.changed"],
  ["外壳", "刷新导航、命令面板与路由表"], ["打开页面", "拉 schema / 加载 ESM"], ["onDisable", "closeAll → 注册项移除"],
];

const NAMESPACE = `GET  /api/ui/manifest                               // 插件页面 + 小组件 + rev（按角色过滤）
GET  /api/plugins/{id}/ui/pages/{page}/schema        // Tier 1 页面 schema
GET  /api/plugins/{id}/ui/widgets/{widget}/schema    // 总览小组件 schema
GET  /api/plugins/{id}/ui/data/{source}?…            // 数据源（只读，minRole 默认 user）
POST /api/plugins/{id}/ui/actions/{action}           // 动作（默认 admin，自动写审计 plugin.action）
GET  /api/plugins/{id}/ui/config  |  POST …/config   // Tier 0 配置表单
GET  /plugin-assets/{id}/{version}/{path}            // Tier 2 静态资源（插件 ClassLoader 的 web/ 目录）
WS   /ws/events?topics=ui.manifest.changed,plugin.{id}.*   // manifest 变更、插件自定义推送`;

export function RegistryPage() {
  const { role } = useRole();
  const prefs = usePrefs();
  const manifest = useQuery(q.manifest());
  const plugins = useQuery({ ...q.plugins(), staleTime: 30_000 });
  const feed = useFeed();

  const rows: RouteRow[] = NAV.flatMap((g) => g.items)
    .filter((it) => !it.minRole || hasRole(role, it.minRole))
    .map((it) => ({ path: it.to, kind: "builtin" as const, provider: `${it.label}`, to: it.to }));
  const enabled = (id: string) => (plugins.data?.find((p) => p.id === id)?.state ?? "enabled") === "enabled";
  for (const p of manifest.data?.plugins ?? []) {
    if (!enabled(p.id)) continue;
    for (const pg of [...p.pages].sort((a, b) => a.navOrder - b.navOrder)) {
      if (!hasRole(role, pg.minRole)) continue;
      rows.push({ path: `/p/${p.id}/${pg.id}${pg.kind === "custom" ? "/*" : ""}`, kind: pg.kind, provider: `${p.name} · ${pg.title}`, to: `/p/${p.id}/${pg.id}` });
    }
  }
  for (const id of prefs.pinned) {
    const dto = plugins.data?.find((p) => p.id === id);
    if (dto) rows.push({ path: `/p/${id}/_about`, kind: "auto", provider: `${dto.name} · 自动页（已固定）`, to: `/p/${id}/_about` });
  }
  const pluginRoutes = rows.filter((r) => r.kind !== "builtin").length;

  // 三层说明卡的示例链接：取 manifest 中第一个对应类型的页面
  const firstOf = (k: "schema" | "custom") => {
    for (const p of manifest.data?.plugins ?? []) { const pg = p.pages.find((x) => x.kind === k && hasRole(role, x.minRole)); if (pg) return { to: `/p/${p.id}/${pg.id}`, label: `${p.name} · ${pg.title}` }; }
    return null;
  };
  const autoEx = plugins.data?.find((p) => p.state === "enabled");
  const examples = [autoEx ? { to: `/p/${autoEx.id}/_about`, label: `${autoEx.name} 自动页` } : null, firstOf("schema"), firstOf("custom")];

  const columns: Column<RouteRow>[] = [
    { key: "path", header: "路径", cell: (r) => <Link to={r.to} className={s.path}>{r.path}</Link>, sortValue: (r) => r.path },
    { key: "kind", header: "类型", nowrap: true, cell: (r) => <Badge tone={KIND_BADGE[r.kind][1]} outline={r.kind === "builtin"}>{KIND_BADGE[r.kind][0]}</Badge>, sortValue: (r) => r.kind },
    { key: "provider", header: "提供者", hideOnMobile: true, cell: (r) => <span className="muted">{r.provider}</span> },
  ];

  const TIERS = [
    { n: "TIER 0 · 零代码", h: "自动页", li: ["每个插件都有 /p/{id}/_about", "来源：描述文件、命令、权限、冷却、配置描述符、日志", "可固定到侧栏（存在浏览器本地）"] },
    { n: "TIER 1 · 只写 Kotlin", h: "声明式页面", li: ["Kotlin DSL 描述布局 → 序列化为 Schema v1 JSON", "宿主用同一套组件渲染，主题 / 密度 / 无障碍自动一致", "数据源与动作是插件内的 suspend 函数"] },
    { n: "TIER 2 · 自带前端", h: "自定义页面", li: ["插件 jar 内附 ESM 包，export default definePage({ mount })", "挂进 Shadow DOM 或沙箱 iframe，继承设计令牌", "拥有 /p/{id}/{page}/* 子路由"] },
  ];

  return (
    <>
      <PageHeader title="扩展注册表"
        description={<>插件在 <code>onEnable</code> 中通过 <code>webUi {"{ }"}</code> 登记页面、小组件、数据源与动作；外壳从 <code>/api/ui/manifest</code> 读取并生成导航与路由。插件禁用时注册项随资源作用域一起回收。</>}
        meta={<><Badge mono>manifest rev <b>{manifest.data?.rev ?? "—"}</b></Badge><Badge outline>{rows.length} 条路由 · 插件 {pluginRoutes} 条</Badge></>}
        actions={<Link to="/plugins" className={buttonClass()}><Icon name="plugin" />插件管理</Link>} />
      <div className={s.tiers}>
        {TIERS.map((t, i) => (
          <div key={t.n} className={s.tier}>
            <span className={s.tierN}>{t.n}</span>
            <h3>{t.h}</h3>
            <ul>{t.li.map((x) => <li key={x}>{x}</li>)}</ul>
            {examples[i] && <div className={s.tierFoot}><Link to={examples[i]!.to} className={buttonClass({ size: "sm" })}>查看 {examples[i]!.label}<Icon name="chev-r" size="sm" /></Link></div>}
          </div>
        ))}
      </div>
      <Card title="生命周期" icon="arrow-r" className={s.mt}>
        <div className={s.flow}>
          {FLOW.map(([b, t], i) => (
            <div key={b} style={{ display: "contents" }}>
              {i > 0 && <span className={s.arrow} aria-hidden><Icon name="chev-r" /></span>}
              <div className={s.step}><b>{b}</b><span>{t}</span></div>
            </div>
          ))}
        </div>
      </Card>
      <div className={`${s.mt}`} style={{ display: "grid", gap: "var(--gap)", gridTemplateColumns: "repeat(auto-fit, minmax(min(100%, 420px), 1fr))" }}>
        <Card title="路由表" icon="link" flush sub="内建页 + manifest 插件页 + 已固定的自动页（实时）">
          <Table<RouteRow> aria-label="路由表" rows={rows} columns={columns} rowKey={(r) => r.path} loading={manifest.isPending} maxHeight={480} />
        </Card>
        <Card title="事件流" icon="zap" flush sub={<><code>/ws/events</code> 中与 UI 注册相关的主题</>}>
          <div className={s.feed} role="log" aria-live="polite">
            {feed.length ? feed.map((f, i) => (
              <div key={`${f.ts}-${i}`}><time>{format.clock(f.ts)}</time><b>{f.topic}</b><span>{describe(f)}</span></div>
            )) : <div className={s.feedEmpty}>进入本页后收到的 <code>ui.manifest.changed</code> / <code>plugin.state</code> 会显示在这里。在插件页重载一个插件即可观察。</div>}
          </div>
        </Card>
      </div>
      <Card title="插件 HTTP 命名空间" icon="code" className={s.mt} sub="所有插件接口都在 /api/plugins/{id}/ui 之下，鉴权与审计由宿主统一处理">
        <CodeBlock>{NAMESPACE}</CodeBlock>
      </Card>
    </>
  );
}
