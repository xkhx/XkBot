import type { CSSProperties, HTMLAttributes, ReactNode } from "react";
import { cx } from "./cx";
import s from "./Layout.module.css";

export type GridCols = 1 | 2 | 3 | 4 | "main" | "side";

export interface GridProps extends HTMLAttributes<HTMLDivElement> {
  /** 列数；main = 1.65:1 主辅布局；side = 300px 侧栏 + 内容。窄屏自动降列 */
  cols?: GridCols;
  gap?: number;
}

/** 栅格：≤1180px 时 4 列 → 2 列、主辅布局 → 单列；≤860px 全部单列 */
export function Grid({ cols = 2, gap, className, style, children, ...rest }: GridProps) {
  return (
    <div {...rest} className={cx(s.grid, s[`c-${cols}`], className)} style={gap != null ? { gap, ...style } : style}>
      {children}
    </div>
  );
}

export function Stack({ gap, className, style, children, ...rest }: HTMLAttributes<HTMLDivElement> & { gap?: number }) {
  return <div {...rest} className={cx(s.stack, className)} style={gap != null ? { gap, ...style } : style}>{children}</div>;
}

export interface RowProps extends HTMLAttributes<HTMLDivElement> {
  wrap?: boolean;
  between?: boolean;
  gap?: number;
  align?: CSSProperties["alignItems"];
}

export function Row({ wrap, between, gap, align, className, style, children, ...rest }: RowProps) {
  return (
    <div {...rest} className={cx(s.row, wrap && s.wrap, between && s.between, className)} style={{ ...(gap != null ? { gap } : null), ...(align ? { alignItems: align } : null), ...style }}>
      {children}
    </div>
  );
}

/** 卡片内的工具栏（搜索、筛选） */
export function Toolbar({ className, children }: { className?: string; children: ReactNode }) {
  return <div className={cx(s.toolbar, className)}>{children}</div>;
}

/** 列表（卡片内） */
export function List({ className, children }: { className?: string; children: ReactNode }) {
  return <div role="list" className={cx(s.list, className)}>{children}</div>;
}

export interface ListItemProps extends HTMLAttributes<HTMLDivElement> {
  selected?: boolean;
  /** 可点击：渲染为 button 语义（Enter / Space 触发） */
  onPress?: () => void;
}

export function ListItem({ selected, onPress, className, children, ...rest }: ListItemProps) {
  const clickable = !!onPress;
  return (
    <div
      role="listitem"
      {...rest}
      tabIndex={clickable ? 0 : rest.tabIndex}
      onClick={onPress}
      onKeyDown={clickable ? (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); onPress(); } } : undefined}
      className={cx(s.listItem, clickable && s.clickable, selected && s.on, className)}
      aria-current={selected || undefined}
    >
      {children}
    </div>
  );
}
