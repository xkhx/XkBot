/** 展示类节点：stat、kv、chart、badge、markdown、alert、log-view、empty、text */
import { useQuery } from "@tanstack/react-query";
import { Badge, BarChart, Callout, Empty, Icon, KV, LogLine, LogView, Skeleton, Stat, cx, isIconName } from "@xkbot/ui";
import type { AlertNode, BadgeNode, ChartNode, EmptyNode, KvNode, LogViewNode, MarkdownNode, StatNode, TextNode } from "@xkbot/plugin-sdk";
import { q } from "@/api/queries";
import { InternalLink } from "../nav";
import { shortLogger } from "../loggerMatch";
import { formatValue, getPath, resolveBind, sourceOf, toTone } from "./bind";
import { useInCard, useSchemaCtx } from "./context";
import { Markdown } from "./markdown";
import s from "./schema.module.css";

/** 读取 bind 的值与所属数据源的状态 */
export function useBound(bind: string | undefined) {
  const ctx = useSchemaCtx();
  const src = sourceOf(bind);
  const st = src ? ctx.status[src] : undefined;
  return { value: resolveBind(ctx.data, bind), pending: !!st?.pending, error: st?.error ?? null, declared: !!st, fetching: !!st?.fetching, stale: !!st?.stale };
}

const iconOf = (n: unknown) => (isIconName(n) ? n : undefined);

export function StatView({ node }: { node: StatNode }) {
  const b = useBound(node.bind);
  const hint = useBound(node.hintBind);
  const inCard = useInCard();
  const foot = b.error ? <span className={s.inlineErr}>数据源加载失败</span>
    : node.hintBind ? formatValue(hint.value) : node.hint;
  return (
    <Stat bare={inCard !== false} label={node.label} icon={iconOf(node.icon)} loading={b.pending}
      value={formatValue(b.value, node.format ?? "number")} unit={node.unit} tone={toTone(node.tone)}
      foot={foot ? <span className={s.statHint}>{foot}</span> : undefined} />
  );
}

export function KvView({ node }: { node: KvNode }) {
  const ctx = useSchemaCtx();
  const items = Array.isArray(node.items) ? node.items : [];
  return (
    <KV items={items.map((it, i) => {
      const src = sourceOf(it.bind);
      const pending = !!(src && ctx.status[src]?.pending);
      return { key: String(i), k: it.label, v: pending ? <Skeleton width={80} /> : formatValue(resolveBind(ctx.data, it.bind), it.format) };
    })} />
  );
}

const xLabel = (v: unknown) => (typeof v === "number" && v > 1e11 ? formatValue(v, "datetime") : formatValue(v));

/** 数组 → 点列：元素是数字时直接用；对象时按 x / y 路径取 */
export function toPoints(rows: unknown, x: string, y: string): Array<{ label: string; value: number }> {
  if (!Array.isArray(rows)) return [];
  return rows.map((r, i) => typeof r === "number" ? { label: String(i + 1), value: r }
    : { label: xLabel(getPath(r, x)), value: Number(getPath(r, y)) || 0 });
}

export function LineChart({ data, height = 140, label }: { data: Array<{ label: string; value: number }>; height?: number; label: string }) {
  const W = 600, pad = 4;
  const vals = data.map((d) => d.value);
  const min = Math.min(...vals), max = Math.max(...vals), span = max - min || 1;
  const pts = data.map((d, i) => [data.length > 1 ? (i / (data.length - 1)) * W : W / 2, pad + (1 - (d.value - min) / span) * (height - pad * 2)] as const);
  const line = pts.map(([x, yy]) => `${x.toFixed(1)},${yy.toFixed(1)}`).join(" ");
  const ticks = data.length ? [data[0], data[Math.floor(data.length / 2)], data[data.length - 1]] : [];
  return (
    <figure className={s.figure} role="img" aria-label={`${label}：${data.map((d) => `${d.label} ${formatValue(d.value)}`).join("，")}`}>
      <svg className={s.line} viewBox={`0 0 ${W} ${height}`} preserveAspectRatio="none" height={height} aria-hidden>
        <path className={s.area} d={`M0,${height} ${pts.map(([x, yy]) => `L${x.toFixed(1)},${yy.toFixed(1)}`).join(" ")} L${W},${height} Z`} />
        <polyline className={s.stroke} points={line} />
      </svg>
      <div className={s.lineX} aria-hidden>{ticks.map((t, i) => <span key={i}>{t.label}</span>)}</div>
    </figure>
  );
}

export function ChartView({ node }: { node: ChartNode }) {
  const b = useBound(node.bind);
  const h = typeof node.height === "number" ? Math.min(Math.max(node.height, 60), 480) : 140;
  if (b.pending) return <Skeleton width="100%" height={h} />;
  if (b.error) return <Callout tone="danger">图表数据加载失败：{b.error.message}</Callout>;
  const pts = toPoints(b.value, node.x, node.y);
  if (!pts.length) return <Empty icon="chart" title="暂无数据" />;
  return node.kind === "line" ? <LineChart data={pts} height={h} label={node.y || "折线图"} /> : <BarChart data={pts} height={h} aria-label={node.y || "柱状图"} />;
}

export function BadgeView({ node }: { node: BadgeNode }) {
  const b = useBound(node.bind);
  const tone = toTone(node.tone);
  const text = node.bind ? formatValue(b.value) : node.text ?? "";
  // 未显式指定 dot 时，状态类色调（ok/warn/danger）自动带圆点，与设计预览一致
  const dot = node.dot ?? (tone === "ok" || tone === "warn" || tone === "danger");
  return <div><Badge tone={tone}>{dot && <span className={s.pdot} />}{b.pending ? "…" : text}</Badge></div>;
}

export function TextView({ node }: { node: TextNode }) {
  const b = useBound(node.bind);
  const tone = toTone(node.tone);
  const text = node.bind ? formatValue(b.value) : node.text ?? "";
  return <div className={cx(s.textWrap, node.mono && s.mono, tone !== "default" && s[`text-${tone}`])}>{b.pending ? <Skeleton width={120} /> : text}</div>;
}

const CALLOUT = { default: "default", ok: "ok", info: "info", warn: "warn", danger: "danger", accent: "info" } as const;
export const AlertView = ({ node }: { node: AlertNode }) => <Callout tone={CALLOUT[toTone(node.tone)]} title={node.title}>{node.text}</Callout>;
export const EmptyView = ({ node }: { node: EmptyNode }) => <Empty title={node.title} description={node.description} />;
export const MarkdownView = ({ node }: { node: MarkdownNode }) => <Markdown text={String(node.text ?? "")} />;

export function LogViewNodeView({ node }: { node: LogViewNode }) {
  const ctx = useSchemaCtx();
  // 显式指定 logger 时按完整名精确匹配；缺省时归到该插件的 `Plugin.{id}` 及其子 logger
  const logger = node.logger ? String(node.logger) : `Plugin.${ctx.pluginId}`;
  const limit = Math.min(Math.max(Number(node.limit) || (ctx.compact ? 6 : 12), 1), 200);
  const logs = useQuery({ ...q.recentLogs(500), refetchInterval: 5000 });
  const levels = Array.isArray(node.levels) && node.levels.length ? node.levels.map((l) => String(l).toUpperCase()) : null;
  const rows = (logs.data ?? [])
    .filter((l) => (l.logger === logger || l.logger.startsWith(logger + ".")) && (!levels || levels.includes(l.level.toUpperCase())))
    .slice(-limit).reverse();
  return (
    <div>
      <LogView compact maxHeight={320} aria-label={`${logger} 日志`}>
        {logs.isPending ? <Skeleton width="100%" height={80} />
          : rows.length ? rows.map((l, i) => <LogLine key={i} time={l.time} level={l.level} logger={shortLogger(l.logger)} message={l.message} />)
          : <Empty icon="logs" title="最近没有该插件的日志" description={<>Logger <code>{logger}</code></>} />}
      </LogView>
      <div className={s.logFoot}><InternalLink to={`/logs?logger=${encodeURIComponent(logger)}`}>在实时日志中查看 <Icon name="chev-r" size="sm" /></InternalLink></div>
    </div>
  );
}
