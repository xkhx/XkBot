import type { ButtonHTMLAttributes, CSSProperties, HTMLAttributes, ReactNode } from "react";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./Display.module.css";

export type Tone = "default" | "ok" | "warn" | "danger" | "info" | "accent" | "plugin";
const toneClass = (t: Tone | undefined) => (t && t !== "default" ? s[t] : undefined);

/* ---------------- Badge / Chip ---------------- */

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  tone?: Tone;
  icon?: IconName;
  outline?: boolean;
  mono?: boolean;
}

/** 徽标。状态色徽标请同时给图标或文字（颜色不单独表意） */
export function Badge({ tone = "default", icon, outline, mono, className, children, ...rest }: BadgeProps) {
  return (
    <span {...rest} className={cx(s.badge, toneClass(tone), outline && s.outline, mono && s.mono, className)}>
      {icon && <Icon name={icon} size="sm" />}
      {children}
    </span>
  );
}

export interface ChipProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "onChange"> {
  /** 选中态（筛选 chip）；设置后渲染 aria-pressed */
  selected?: boolean;
  icon?: IconName;
  count?: number;
}

/** 可点击的筛选标签 */
export function Chip({ selected, icon, count, className, children, ...rest }: ChipProps) {
  return (
    <button type="button" aria-pressed={selected} {...rest} className={cx(s.chip, selected && s.on, className)}>
      {icon && <Icon name={icon} size="sm" />}
      {children}
      {count != null && <span className={s.chipN}>{count}</span>}
    </button>
  );
}

/* ---------------- Card / Stat ---------------- */

export interface CardProps extends Omit<HTMLAttributes<HTMLElement>, "title"> {
  title?: ReactNode;
  icon?: IconName;
  sub?: ReactNode;
  /** 标题栏右侧（按钮、徽标） */
  actions?: ReactNode;
  foot?: ReactNode;
  /** 内容区不留内边距（表格、列表） */
  flush?: boolean;
  /** 插件提供的内容：紫色描边 */
  pluginOwned?: boolean;
  bodyClassName?: string;
}

export function Card({ title, icon, sub, actions, foot, flush, pluginOwned, className, bodyClassName, children, ...rest }: CardProps) {
  const hasHead = title != null || actions != null;
  return (
    <section {...rest} className={cx(s.card, pluginOwned && s.pluginOwned, className)}>
      {hasHead && (
        <div className={s.cardHead}>
          <div style={{ minWidth: 0 }}>
            {title != null && <h2 className={s.cardTitle}>{icon && <Icon name={icon} />}{title}</h2>}
            {sub != null && <div className={s.cardSub}>{sub}</div>}
          </div>
          <span className={s.spacer} />
          {actions}
        </div>
      )}
      <div className={cx(s.cardBody, flush && s.flush, !hasHead && s.noHead, bodyClassName)}>{children}</div>
      {foot != null && <div className={s.cardFoot}>{foot}</div>}
    </section>
  );
}

/** 插件归属标识（紫色） */
export function OwnerTag({ children }: { children: ReactNode }) {
  return <span className={s.ownerTag}><Icon name="plugin" size="sm" />{children}</span>;
}

export interface StatProps {
  label: ReactNode;
  icon?: IconName;
  value: ReactNode;
  unit?: ReactNode;
  foot?: ReactNode;
  tone?: Tone;
  loading?: boolean;
  className?: string;
  /** 放进 Card 时可省略外框 */
  bare?: boolean;
}

/** 统计数字卡 */
export function Stat({ label, icon, value, unit, foot, tone, loading, className, bare }: StatProps) {
  const inner = (
    <div className={s.stat}>
      <div className={s.statLabel}>{icon && <Icon name={icon} />}{label}</div>
      <div className={cx(s.statValue, tone && tone !== "default" && s[`t-${tone}`])}>
        {loading ? <Skeleton width={90} height={28} /> : <>{value}{unit != null && <small>{unit}</small>}</>}
      </div>
      {foot != null && <div className={s.statFoot}>{loading ? <Skeleton width={120} /> : foot}</div>}
    </div>
  );
  return bare ? inner : <section className={cx(s.card, className)}>{inner}</section>;
}

/* ---------------- Callout / Empty / Skeleton / Progress / KV ---------------- */

export interface CalloutProps extends Omit<HTMLAttributes<HTMLDivElement>, "title"> {
  tone?: "default" | "info" | "warn" | "danger" | "ok" | "plugin";
  icon?: IconName;
  title?: ReactNode;
  /** 右侧操作 */
  actions?: ReactNode;
}

const calloutIcon: Record<string, IconName> = { default: "info", info: "info", warn: "alert", danger: "alert", ok: "check", plugin: "plugin" };

/** 提示条 */
export function Callout({ tone = "default", icon, title, actions, className, children, ...rest }: CalloutProps) {
  return (
    <div role={tone === "danger" || tone === "warn" ? "alert" : "note"} {...rest} className={cx(s.callout, tone !== "default" && s[`c-${tone}`], className)}>
      <Icon name={icon ?? calloutIcon[tone]} />
      <div className={s.grow}>
        {title != null && <b>{title}</b>}
        {title != null && children != null && " "}
        {children}
      </div>
      {actions}
    </div>
  );
}

export interface EmptyProps {
  icon?: IconName;
  title: ReactNode;
  description?: ReactNode;
  action?: ReactNode;
  /** 虚线框占位样式（整页占位） */
  framed?: boolean;
  className?: string;
}

export function Empty({ icon = "search", title, description, action, framed, className }: EmptyProps) {
  return (
    <div className={cx(s.empty, framed && s.framed, className)}>
      <div className={s.emptyIc}><Icon name={icon} size="lg" /></div>
      <div className={s.emptyTitle}>{title}</div>
      {description != null && <div className={s.emptyDesc}>{description}</div>}
      {action}
    </div>
  );
}

export function Skeleton({ width = 80, height, radius, className, style }: { width?: number | string; height?: number | string; radius?: number; className?: string; style?: CSSProperties }) {
  return <span aria-hidden className={cx(s.skeleton, className)} style={{ width, height, borderRadius: radius, ...style }} />;
}

export interface ProgressProps {
  /** 0–1 */
  value: number;
  tone?: Tone;
  label?: string;
  className?: string;
  /** 动画过渡时长（倒计时用 linear 1s） */
  smooth?: boolean;
}

export function Progress({ value, tone = "accent", label, className, smooth = true }: ProgressProps) {
  const pct = Math.max(0, Math.min(1, value)) * 100;
  return (
    <div role="progressbar" aria-label={label} aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(pct)} className={cx(s.progress, className)}>
      <i className={cx(toneClass(tone === "accent" ? undefined : tone), !smooth && s.noAnim)} style={{ width: `${pct}%` }} />
    </div>
  );
}

export interface KVItem { k: ReactNode; v: ReactNode; key?: string }

/** 键值表 */
export function KV({ items, className, keyWidth }: { items: KVItem[]; className?: string; keyWidth?: string }) {
  return (
    <dl className={cx(s.kv, className)} style={keyWidth ? { gridTemplateColumns: `${keyWidth} 1fr` } : undefined}>
      {items.map((it, i) => (
        <div className={s.kvRow} key={it.key ?? i}>
          <dt className={s.k}>{it.k}</dt>
          <dd className={s.v}>{it.v}</dd>
        </div>
      ))}
    </dl>
  );
}

/* ---------------- 小件 ---------------- */

export function Kbd({ children }: { children: ReactNode }) {
  return <kbd>{children}</kbd>;
}

/** 状态脉冲点：ok（呼吸）/ warn / off */
export function Pulse({ state = "ok", size, label }: { state?: "ok" | "warn" | "off" | "danger"; size?: number; label?: string }) {
  return <span role={label ? "img" : undefined} aria-label={label} aria-hidden={label ? undefined : true} className={cx(s.pulse, s[`p-${state}`])} style={size ? { width: size, height: size } : undefined} />;
}

export function Spinner({ label = "加载中" }: { label?: string }) {
  return <span role="status" aria-label={label} className={s.spinner}><Icon name="refresh" spin /></span>;
}

export function Avatar({ name, size = 30, className }: { name: string; size?: number; className?: string }) {
  return <span aria-hidden className={cx(s.avatar, className)} style={{ width: size, height: size, fontSize: size <= 26 ? 11 : 12 }}>{name.slice(0, 2).toUpperCase()}</span>;
}

/** 插件头像（紫色首字） */
export function PluginAvatar({ name, size = "md" }: { name: string; size?: "sm" | "md" | "lg" }) {
  return <span aria-hidden className={cx(s.pluginAva, s[`pa-${size}`])}>{name.slice(0, 1)}</span>;
}

export function Divider() {
  return <div role="separator" className={s.divider} />;
}

export interface PageHeaderProps {
  title: ReactNode;
  icon?: ReactNode;
  description?: ReactNode;
  /** 元信息徽标 */
  meta?: ReactNode;
  actions?: ReactNode;
}

/** 统一页头：标题 / 说明 / 元信息 / 操作 */
export function PageHeader({ title, icon, description, meta, actions }: PageHeaderProps) {
  return (
    <div className={s.pageHead}>
      <div className={s.titles}>
        <h1 className={s.pageTitle}>{icon}{title}</h1>
        {description != null && <p className={s.pageDesc}>{description}</p>}
        {meta != null && <div className={s.pageMeta}>{meta}</div>}
      </div>
      {actions != null && <div className={s.pageActions}>{actions}</div>}
    </div>
  );
}

/** 代码块（等宽、下沉面） */
export function CodeBlock({ children, className, maxHeight }: { children: ReactNode; className?: string; maxHeight?: number }) {
  return <pre className={cx(s.code, className)} style={maxHeight ? { maxHeight } : undefined}>{children}</pre>;
}

export const displayStyles = s;
