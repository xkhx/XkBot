import type { HTMLAttributes, ReactNode } from "react";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./Data.module.css";

/* ============================================================
   Timeline（最近变更、审计）
   ============================================================ */

export interface TimelineItem {
  key: string | number;
  tone?: "default" | "ok" | "danger" | "warn" | "info" | "plugin";
  icon?: IconName;
  title: ReactNode;
  sub?: ReactNode;
  time?: ReactNode;
}

export function Timeline({ items, className }: { items: TimelineItem[]; className?: string }) {
  return (
    <ol className={cx(s.timeline, className)}>
      {items.map((it) => (
        <li key={it.key} className={s.tlItem}>
          <span className={cx(s.tlDot, it.tone && it.tone !== "default" && s[it.tone])}>
            <Icon name={it.icon ?? (it.tone === "danger" ? "x" : "check")} />
          </span>
          <div style={{ minWidth: 0 }}>
            <div className={s.tlTitle}>{it.title}</div>
            {it.sub != null && <div className={s.tlSub}>{it.sub}</div>}
          </div>
          {it.time != null && <span className={s.tlTime}>{it.time}</span>}
        </li>
      ))}
    </ol>
  );
}

/* ============================================================
   LogLine / LogView（日志页、告警日志、插件 log-view）
   ============================================================ */

export type LogLevel = "TRACE" | "DEBUG" | "INFO" | "WARN" | "ERROR";

export interface LogLineProps {
  /** HH:mm:ss（.SSS 会被截掉以对齐） */
  time: string;
  level: LogLevel | (string & {});
  logger: string;
  message: string;
  /** 新到达：淡出高亮 */
  fresh?: boolean;
  onPress?: () => void;
  className?: string;
}

export function LogLine({ time, level, logger, message, fresh, onPress, className }: LogLineProps) {
  const lv = level.toUpperCase();
  return (
    <div
      className={cx(s.logline, (lv === "WARN" || lv === "ERROR") && s[lv], fresh && s.new, onPress && s.press, className)}
      onClick={onPress}
      onKeyDown={onPress ? (e) => { if (e.key === "Enter") onPress(); } : undefined}
      tabIndex={onPress ? 0 : undefined}
      role={onPress ? "button" : undefined}
    >
      <span className={s.ts}>{time.length > 8 ? time.slice(0, 8) : time}</span>
      <span className={cx(s.lv, s.lvText, s[lv])}>{lv}</span>
      <span className={s.lg} title={logger}>{logger}</span>
      <span className={s.msg}>{message}</span>
    </div>
  );
}

/** 级别文字（带色），用于状态栏等 */
export function LogLevelText({ level }: { level: string }) {
  const lv = level.toUpperCase();
  return <span className={cx(s.lv, s.lvText, s[lv])}>{lv}</span>;
}

export interface LogViewProps extends HTMLAttributes<HTMLDivElement> {
  compact?: boolean;
  maxHeight?: number | string;
}

/** 日志容器（等宽、下沉面、可滚动）；大量行请配合 @tanstack/react-virtual */
export function LogView({ compact, maxHeight, className, style, children, ...rest }: LogViewProps) {
  return (
    <div role="log" aria-live="off" {...rest} className={cx(s.logview, compact && s.compact, className)} style={{ maxHeight, ...style }}>
      {children}
    </div>
  );
}

/* ============================================================
   图表：自绘 SVG / div（体积小、风格可控）
   ============================================================ */

export interface BarDatum { label: string; value: number }

export interface BarChartProps {
  data: BarDatum[];
  height?: number;
  /** 底部 X 轴标签：显示首 / 中 / 尾（默认）或全部 */
  axis?: "ends" | "all" | "none";
  format?: (v: number) => string;
  "aria-label": string;
  /** 高亮最后一根（今天）；默认 true */
  highlightLast?: boolean;
}

/** 柱状图 */
export function BarChart({ data, height = 120, axis = "ends", format = (v) => v.toLocaleString("zh-CN"), highlightLast = true, ...aria }: BarChartProps) {
  const max = Math.max(1, ...data.map((d) => d.value));
  const summary = data.map((d) => `${d.label} ${format(d.value)}`).join("，");
  const ticks = axis === "all" ? data.map((d) => d.label) : axis === "ends" && data.length ? [data[0].label, data[Math.floor(data.length / 2)].label, data[data.length - 1].label] : [];
  return (
    <figure style={{ margin: 0 }} role="img" aria-label={`${aria["aria-label"]}：${summary}`}>
      <div className={s.bars} style={{ height }}>
        {data.map((d, i) => (
          <div key={i} className={cx(s.bar, highlightLast && i === data.length - 1 && s.last)} style={{ height: `${(d.value / max) * 100}%` }} title={`${d.label} ${format(d.value)}`} />
        ))}
      </div>
      {ticks.length > 0 && <div className={s.barsX} aria-hidden>{ticks.map((t, i) => <span key={i}>{t}</span>)}</div>}
    </figure>
  );
}

/** 横向条（排行、占比） */
export function HBar({ label, value, max, format = (v) => v.toLocaleString("zh-CN") }: { label: ReactNode; value: number; max: number; format?: (v: number) => string }) {
  const pct = max > 0 ? Math.max(0, Math.min(1, value / max)) * 100 : 0;
  return (
    <div className={s.hbar}>
      <span className={s.hbarLabel}>{label}</span>
      <span className={s.track} role="meter" aria-valuemin={0} aria-valuemax={max} aria-valuenow={value}><i style={{ width: `${pct}%` }} /></span>
      <span className={s.hv}>{format(value)}</span>
    </div>
  );
}

export interface SparklineProps {
  values: number[];
  width?: number;
  height?: number;
  tone?: "accent" | "ok" | "warn" | "danger" | "info" | "plugin" | "text";
  /** 填充折线下方区域 */
  area?: boolean;
  "aria-label"?: string;
}

/** 迷你折线 */
export function Sparkline({ values, width = 96, height = 28, tone = "accent", area = true, ...aria }: SparklineProps) {
  const color = tone === "text" ? "var(--text-2)" : `var(--${tone})`;
  if (values.length < 2) return <svg width={width} height={height} className={s.spark} aria-hidden />;
  const min = Math.min(...values), max = Math.max(...values);
  const span = max - min || 1;
  const pad = 2;
  const pts = values.map((v, i) => [(i / (values.length - 1)) * width, pad + (1 - (v - min) / span) * (height - pad * 2)] as const);
  const line = pts.map(([x, y]) => `${x.toFixed(1)},${y.toFixed(1)}`).join(" ");
  const fill = `M0,${height} ${pts.map(([x, y]) => `L${x.toFixed(1)},${y.toFixed(1)}`).join(" ")} L${width},${height} Z`;
  return (
    <svg width={width} height={height} viewBox={`0 0 ${width} ${height}`} className={s.spark} role={aria["aria-label"] ? "img" : undefined} aria-label={aria["aria-label"]} aria-hidden={aria["aria-label"] ? undefined : true}>
      {area && <path d={fill} style={{ fill: color }} />}
      <polyline points={line} style={{ stroke: color }} />
    </svg>
  );
}
