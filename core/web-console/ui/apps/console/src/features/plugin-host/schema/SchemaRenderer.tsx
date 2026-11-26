/**
 * Tier 1 Schema v1 渲染器（API-CONTRACT §7.3）：全部节点用 @xkbot/ui 组件渲染。
 * - 白名单节点；未知 type 只在该位置提示「需要更新版本的控制台」
 * - schema > 1 整页提示升级
 * - visibleFor（最低 Web 角色）不满足则不渲染该节点
 * - 每个节点包一层错误边界：插件给出畸形节点时只影响该节点
 */
import { Component, useMemo, useState, type ErrorInfo, type ReactNode } from "react";
import { Callout, Card, Dialog, Drawer, Empty, Grid, Icon, Row, Tabs, buttonClass, isIconName } from "@xkbot/ui";
import { SCHEMA_VERSION, type OverlayNode, type PageSchema, type SchemaNode } from "@xkbot/plugin-sdk";
import type { Role } from "@/api/types";
import { hasRole, normalizeRole } from "@/auth/roles";
import { PluginConfigForm } from "@/features/plugin-config/PluginConfigForm";
import { InternalLink, validateNavPath } from "../nav";
import { ActionButton } from "./actions";
import { InCardCtx, SchemaCtx, useSchemaCtx, type InCard } from "./context";
import { AlertView, BadgeView, ChartView, EmptyView, KvView, LogViewNodeView, MarkdownView, StatView, TextView } from "./display";
import { FormView } from "./form";
import { FiltersView } from "./filters";
import { TableView } from "./table";
import { useSchemaData } from "./useSchemaData";
import s from "./schema.module.css";

type AnyNode = SchemaNode & Record<string, unknown>;
const kids = (n: { children?: unknown }): SchemaNode[] => (Array.isArray(n.children) ? (n.children as SchemaNode[]) : []);
const Children = ({ nodes }: { nodes: SchemaNode[] }) => <>{nodes.map((c, i) => <SchemaNodeView key={(c as AnyNode)?.id as string ?? i} node={c} />)}</>;

function collectOverlays(root: SchemaNode): OverlayNode[] {
  const out: OverlayNode[] = [];
  const walk = (value: unknown) => {
    if (!value || typeof value !== "object") return;
    const n = value as AnyNode;
    if (n.type === "dialog" || n.type === "drawer") out.push(n as unknown as OverlayNode);
    if (Array.isArray(n.children)) n.children.forEach(walk);
    if (Array.isArray(n.tabs)) for (const tab of n.tabs as Array<{ children?: unknown }>) if (Array.isArray(tab.children)) tab.children.forEach(walk);
  };
  walk(root);
  return out;
}

function filterDefaults(root: SchemaNode): Record<string, string> {
  const out: Record<string, string> = {};
  const walk = (value: unknown) => {
    if (!value || typeof value !== "object") return;
    const n = value as AnyNode;
    if (n.type === "dialog" || n.type === "drawer") return;
    if (n.type === "filters" && Array.isArray(n.fields)) {
      for (const field of n.fields as Array<{ key?: unknown; default?: unknown; endKey?: unknown; defaultEnd?: unknown }>) {
        if (typeof field.key === "string" && typeof field.default === "string") out[field.key] ??= field.default;
        if (typeof field.endKey === "string" && typeof field.defaultEnd === "string") out[field.endKey] ??= field.defaultEnd;
      }
    }
    const server = n.type === "table" && n.server && typeof n.server === "object" ? n.server as unknown as Record<string, unknown> : null;
    if (server && typeof server.pageParam === "string") out[server.pageParam] ??= "1";
    if (server && typeof server.pageSizeParam === "string" && typeof server.defaultPageSize === "number") out[server.pageSizeParam] ??= String(server.defaultPageSize);
    if (Array.isArray(n.children)) n.children.forEach(walk);
    if (Array.isArray(n.tabs)) for (const tab of n.tabs as Array<{ children?: unknown }>) if (Array.isArray(tab.children)) tab.children.forEach(walk);
  };
  walk(root);
  return out;
}

function overlayParams(query: Record<string, string>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(query)) if (key.startsWith("__overlay.")) out[key.slice("__overlay.".length)] = value;
  return out;
}

function serverQueryNames(root: SchemaNode): { pages: string[]; all: Set<string> } {
  const pages = new Set<string>();
  const all = new Set<string>();
  const walk = (value: unknown) => {
    if (!value || typeof value !== "object") return;
    const n = value as AnyNode;
    if (n.type === "dialog" || n.type === "drawer") return;
    if (n.type === "table" && n.server && typeof n.server === "object") {
      const server = n.server as unknown as Record<string, unknown>;
      if (typeof server.pageParam === "string") { pages.add(server.pageParam); all.add(server.pageParam); }
      for (const key of ["pageSizeParam", "sortParam", "sortDirParam"]) if (typeof server[key] === "string") all.add(server[key] as string);
    }
    if (Array.isArray(n.children)) n.children.forEach(walk);
    if (Array.isArray(n.tabs)) for (const tab of n.tabs as Array<{ children?: unknown }>) if (Array.isArray(tab.children)) tab.children.forEach(walk);
  };
  walk(root);
  return { pages: [...pages], all };
}

/** 节点是否对当前角色可见 */
export function isVisible(node: { visibleFor?: unknown }, role: Role | null): boolean {
  return !node.visibleFor || hasRole(role, normalizeRole(String(node.visibleFor)));
}

class NodeBoundary extends Component<{ type: string; children: ReactNode }, { error: Error | null }> {
  state = { error: null as Error | null };
  static getDerivedStateFromError(error: Error) { return { error }; }
  componentDidCatch(e: Error, info: ErrorInfo) { console.error(`[schema] 节点 ${this.props.type} 渲染失败`, e, info.componentStack); }
  render() {
    return this.state.error
      ? <Callout tone="danger" title={`节点 ${this.props.type} 渲染失败`}>{this.state.error.message}</Callout>
      : this.props.children;
  }
}

export function UnknownNode({ type }: { type: string }) {
  return (
    <Callout tone="warn" title="需要更新版本的控制台">
      不认识的组件类型 <code>{type || "（空）"}</code>，该插件需要更新版本的控制台，页面其余部分照常显示。
    </Callout>
  );
}

function CardView({ node }: { node: Extract<SchemaNode, { type: "card" }> }) {
  const children = kids(node);
  const mode: InCard = children.length > 0 && children.every((c) => c?.type === "table") ? "flush" : "padded";
  const actions = Array.isArray(node.actions) && node.actions.length
    ? <Row wrap gap={6}>{node.actions.map((a, i) => <ActionButton key={i} action={a} size="sm" />)}</Row> : undefined;
  return (
    <Card title={node.title} sub={node.subtitle} actions={actions} flush={mode === "flush"}>
      <InCardCtx.Provider value={mode}>
        {mode === "flush" ? <Children nodes={children} /> : <div className={s.cardStack}><Children nodes={children} /></div>}
      </InCardCtx.Provider>
    </Card>
  );
}

function TabsView({ node }: { node: Extract<SchemaNode, { type: "tabs" }> }) {
  const tabs = Array.isArray(node.tabs) ? node.tabs : [];
  const [sel, setSel] = useState("0");
  if (!tabs.length) return null;
  return (
    <Tabs aria-label={node.id ?? "标签页"} selected={sel} onChange={setSel}
      items={tabs.map((t, i) => ({ id: String(i), label: t.label, content: <div className={`${s.tabPanel} ${s.stack} ${s["gap-md"]}`}><Children nodes={kids(t)} /></div> }))} />
  );
}

function LinkView({ node }: { node: Extract<SchemaNode, { type: "link" }> }) {
  const icon = isIconName(node.icon) ? node.icon : "arrow-r";
  const inner = <><Icon name={icon} size="sm" />{node.label}</>;
  if (validateNavPath(node.to)) return <div><InternalLink to={node.to} className={buttonClass({ size: "sm" })}>{inner}</InternalLink></div>;
  if (/^https?:\/\//i.test(String(node.to))) return <div><a href={node.to} target="_blank" rel="noopener noreferrer nofollow" className={buttonClass({ size: "sm" })}>{inner}<Icon name="external" size="sm" /></a></div>;
  return <span className="faint">{node.label}（链接无效）</span>;
}

function dispatch(n: SchemaNode, pluginId: string): ReactNode {
  switch (n.type) {
    case "stack": return <div className={`${s.stack} ${s[`gap-${n.gap ?? "md"}`] ?? s["gap-md"]}`}><Children nodes={kids(n)} /></div>;
    case "grid": {
      const c = n.columns;
      if (c === "2:1" || c === "1:2") return <div className={`${s.ratio} ${c === "2:1" ? s["r-2-1"] : s["r-1-2"]}`}><Children nodes={kids(n)} /></div>;
      const cols = c === 1 || c === 2 || c === 3 || c === 4 ? c : 2;
      return <Grid cols={cols}><Children nodes={kids(n)} /></Grid>;
    }
    case "card": return <CardView node={n} />;
    case "tabs": return <TabsView node={n} />;
    case "section":
      return (
        <section className={s.section}>
          <div className={s.sectionHead}><h3>{n.title}</h3>{n.description && <p>{n.description}</p>}</div>
          <div className={`${s.stack} ${s["gap-md"]}`}><Children nodes={kids(n)} /></div>
        </section>
      );
    case "dialog":
    case "drawer": return null;
    case "filters": return <FiltersView node={n} />;
    case "stat": return <StatView node={n} />;
    case "kv": return <KvView node={n} />;
    case "table": return <TableView node={n} />;
    case "chart": return <ChartView node={n} />;
    case "badge": return <BadgeView node={n} />;
    case "markdown": return <MarkdownView node={n} />;
    case "alert": return <AlertView node={n} />;
    case "log-view": return <LogViewNodeView node={n} />;
    case "empty": return <EmptyView node={n} />;
    case "text": return <TextView node={n} />;
    case "form": return <FormView node={n} />;
    case "actions": return <Row wrap gap={8}>{(Array.isArray(n.items) ? n.items : []).map((a, i) => <ActionButton key={i} action={a} />)}</Row>;
    case "link": return <LinkView node={n} />;
    case "config-form": return <PluginConfigForm pluginId={pluginId} file={n.file} compact />;
    default: return <UnknownNode type={String((n as { type?: unknown }).type ?? "")} />;
  }
}

export function SchemaNodeView({ node }: { node: SchemaNode }) {
  const ctx = useSchemaCtx();
  if (!node || typeof node !== "object") return null;
  if (!isVisible(node, ctx.role)) return null;
  const type = String((node as { type?: unknown }).type ?? "");
  return <NodeBoundary type={type}>{dispatch(node, ctx.pluginId)}</NodeBoundary>;
}

function OverlayInstance({ overlay, params, close }: { overlay: OverlayNode; params: Record<string, unknown>; close: () => void }) {
  const parent = useSchemaCtx();
  const sd = useSchemaData(parent.pluginId, overlay.sources, parent.query, params);
  const refresh = async (names?: string[]) => {
    await Promise.all([parent.refresh(names), sd.refresh(names)]);
  };
  const content = (
    <SchemaCtx.Provider value={{
      ...parent,
      data: { ...parent.data, ...sd.data },
      status: { ...parent.status, ...sd.status },
      params,
      refresh,
    }}>
      <div className={`${s.stack} ${s["gap-md"]} ${s.overlayBody}`}><Children nodes={kids(overlay)} /></div>
    </SchemaCtx.Provider>
  );
  // 含表格或字段较多的表单时用宽版对话框，避免字段挤压
  const wide = kids(overlay).some((c) => {
    const n = c as AnyNode;
    return n?.type === "table" || (n?.type === "form" && Array.isArray(n.fields) && n.fields.length > 4);
  });
  return overlay.type === "drawer"
    ? <Drawer isOpen onClose={close} title={overlay.title} sub={overlay.subtitle}>{content}</Drawer>
    : <Dialog isOpen onClose={close} title={overlay.title} sub={overlay.subtitle} closable wide={wide}>{content}</Dialog>;
}

export interface SchemaViewProps {
  pluginId: string;
  schema: PageSchema;
  role: Role | null;
  query?: Record<string, string>;
  updateQuery?: (patch: Record<string, string | undefined>) => void;
  /** 小组件：根节点按「卡片内」渲染（stat 无外框、日志行数收紧） */
  compact?: boolean;
}

const EMPTY_Q: Record<string, string> = {};
const OVERLAY_KEY = "__overlay";

export function SchemaView({ pluginId, schema, role, query = EMPTY_Q, updateQuery, compact }: SchemaViewProps) {
  const supported = typeof schema?.schema === "number" && schema.schema <= SCHEMA_VERSION;
  const defaults = useMemo(() => schema?.layout ? filterDefaults(schema.layout) : {}, [schema?.layout]);
  const effectiveQuery = useMemo(() => ({ ...defaults, ...query }), [defaults, query]);
  const sd = useSchemaData(pluginId, supported && Array.isArray(schema.sources) ? schema.sources : undefined, effectiveQuery);
  const overlays = useMemo(() => schema?.layout ? collectOverlays(schema.layout) : [], [schema?.layout]);
  const [localOverlay, setLocalOverlay] = useState<{ target: string; params: Record<string, unknown> } | null>(null);
  const serverParams = useMemo(() => schema?.layout ? serverQueryNames(schema.layout) : { pages: [], all: new Set<string>() }, [schema?.layout]);
  const syncQuery = (patch: Record<string, string | undefined>) => {
    if (!updateQuery) return;
    const next = { ...patch };
    const changesFilter = Object.keys(patch).some((key) => !key.startsWith("__overlay") && !serverParams.all.has(key));
    if (changesFilter) for (const pageParam of serverParams.pages) next[pageParam] = "1";
    updateQuery(next);
  };
  const target = query[OVERLAY_KEY] ?? localOverlay?.target;
  const params = query[OVERLAY_KEY] ? overlayParams(query) : localOverlay?.params ?? {};
  const openOverlay = (id: string, values: Record<string, unknown> = {}) => {
    if (!updateQuery) { setLocalOverlay({ target: id, params: values }); return; }
    const patch: Record<string, string | undefined> = {};
    for (const key of Object.keys(query)) if (key === OVERLAY_KEY || key.startsWith(`${OVERLAY_KEY}.`)) patch[key] = undefined;
    patch[OVERLAY_KEY] = id;
    for (const [key, value] of Object.entries(values)) if (value != null) patch[`${OVERLAY_KEY}.${key}`] = typeof value === "string" ? value : JSON.stringify(value);
    updateQuery(patch);
  };
  const closeOverlay = () => {
    setLocalOverlay(null);
    if (!updateQuery) return;
    const patch: Record<string, undefined> = {};
    for (const key of Object.keys(query)) if (key === OVERLAY_KEY || key.startsWith(`${OVERLAY_KEY}.`)) patch[key] = undefined;
    if (Object.keys(patch).length > 0) updateQuery(patch); // 没有打开的弹窗时不必触发一次空的查询同步
  };

  if (!supported) {
    return (
      <Empty framed icon="alert" title="需要更新版本的控制台"
        description={<>该页面使用 schema 版本 <code>{String(schema?.schema)}</code>，当前控制台只支持到 {SCHEMA_VERSION}。请升级 XkBot 后再打开。</>} />
    );
  }
  if (!schema.layout || typeof schema.layout !== "object") return <Callout tone="danger" title="schema 缺少 layout">插件返回的页面描述不完整。</Callout>;
  const active = overlays.find((o) => o.id === target && isVisible(o, role));
  return (
    <SchemaCtx.Provider value={{ pluginId, role, data: sd.data, status: sd.status, query: effectiveQuery, updateQuery: syncQuery, openOverlay, closeOverlay, refresh: sd.refresh, compact }}>
      <InCardCtx.Provider value={compact ? "padded" : false}>
        <div className={s.root}><SchemaNodeView node={schema.layout} /></div>
        {active && <OverlayInstance key={active.id} overlay={active} params={params} close={closeOverlay} />}
      </InCardCtx.Provider>
    </SchemaCtx.Provider>
  );
}
