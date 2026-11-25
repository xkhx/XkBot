import type { ReactNode, SVGProps } from "react";
import { cx } from "./cx";
import s from "./Icon.module.css";

/**
 * 图标集：统一 24 网格、1.6 描边、圆角端点的线性图标（移植自 docs/web-ui-v2/preview）。
 * 按名称取用：<Icon name="bot" />。未知名称显示 `box`（插件 schema 的 icon 字段可能写错）。
 */
const P = (d: string) => <path d={d} />;

export const ICONS = {
  home: <>{P("M3 10.5 12 3l9 7.5")}{P("M5 9.5V20h5v-6h4v6h5V9.5")}</>,
  logs: P("M4 6h16M4 10h10M4 14h16M4 18h8"),
  terminal: <><rect x="3" y="4" width="18" height="16" rx="2.5" />{P("m7 9 3 3-3 3M12.5 15H17")}</>,
  audit: <>{P("M12 3 4.5 6v5.5c0 4.6 3.1 8.2 7.5 9.5 4.4-1.3 7.5-4.9 7.5-9.5V6z")}{P("m9 12 2 2 4-4")}</>,
  bot: <><rect x="4" y="8" width="16" height="11" rx="3" />{P("M12 8V4.5M9 13h.01M15 13h.01M9.5 16.5h5")}<circle cx="12" cy="3.6" r=".9" /></>,
  users: <><circle cx="9" cy="8.5" r="3.5" />{P("M2.5 20c.6-3.6 3.2-5.5 6.5-5.5s5.9 1.9 6.5 5.5")}{P("M16 5.2a3.5 3.5 0 0 1 0 6.6M18 14.8c1.9.7 3.1 2.4 3.5 5.2")}</>,
  plugin: P("M9 4h4v2.5a1.8 1.8 0 1 0 3.5 0V4H20v5h-2.5a1.8 1.8 0 1 0 0 3.5H20V20h-5.5v-2.5a1.8 1.8 0 1 0-3.5 0V20H4v-6h2.5a1.8 1.8 0 1 0 0-3.5H4V4z"),
  key: <><circle cx="8" cy="15" r="4.5" />{P("m11.2 11.8 8.3-8.3M16.5 6.5l2.5 2.5M14 9l2 2")}</>,
  timer: <><circle cx="12" cy="13.5" r="7.5" />{P("M12 9.5v4l2.5 2M9.5 2.5h5M19 5.5l1.5 1.5")}</>,
  sliders: <>{P("M4 7h9M17 7h3M4 17h3M11 17h9")}<circle cx="15" cy="7" r="2" /><circle cx="9" cy="17" r="2" /></>,
  user: <><circle cx="12" cy="8.5" r="4" />{P("M4.5 20.5c1-4 3.9-6 7.5-6s6.5 2 7.5 6")}</>,
  layers: <>{P("m12 3 9 5-9 5-9-5z")}{P("m3 13 9 5 9-5")}</>,
  palette: <>{P("M12 3a9 9 0 1 0 0 18c1.2 0 1.8-.8 1.8-1.7 0-1.3-1-1.6-1-2.8 0-.9.7-1.5 1.7-1.5H17a4 4 0 0 0 4-4C21 6.6 17 3 12 3z")}<circle cx="7.5" cy="11" r="1" /><circle cx="10.5" cy="7" r="1" /><circle cx="15.5" cy="7.5" r="1" /></>,
  search: <><circle cx="11" cy="11" r="6.5" />{P("m20 20-4.2-4.2")}</>,
  sun: <><circle cx="12" cy="12" r="4" />{P("M12 2.5v2M12 19.5v2M4.6 4.6 6 6M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4 6 18M18 6l1.4-1.4")}</>,
  moon: P("M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"),
  "chev-r": P("m9 6 6 6-6 6"),
  "chev-l": P("m15 6-6 6 6 6"),
  "chev-d": P("m6 9 6 6 6-6"),
  "chev-u": P("m6 15 6-6 6 6"),
  x: P("M6 6l12 12M18 6 6 18"),
  check: P("m5 12.5 4.5 4.5L19 7.5"),
  alert: <>{P("M10.3 4.2 2.8 17.5A2 2 0 0 0 4.5 20.5h15a2 2 0 0 0 1.7-3L13.7 4.2a2 2 0 0 0-3.4 0z")}{P("M12 9.5v4M12 17h.01")}</>,
  info: <><circle cx="12" cy="12" r="9" />{P("M12 11v5.5M12 7.6h.01")}</>,
  refresh: P("M20 11a8 8 0 0 0-14.7-4.3L4 8.5M4 4v4.5h4.5M4 13a8 8 0 0 0 14.7 4.3l1.3-1.8M20 20v-4.5h-4.5"),
  power: <>{P("M12 3v8.5")}{P("M7 6.2a7.5 7.5 0 1 0 10 0")}</>,
  play: P("M7 4.5v15l12-7.5z"),
  pause: P("M8 5v14M16 5v14"),
  trash: P("M4 7h16M9.5 7V4.5h5V7M6 7l1 13h10l1-13M10 11v5.5M14 11v5.5"),
  download: P("M12 4v11M7.5 11 12 15.5 16.5 11M5 20h14"),
  copy: <><rect x="8.5" y="8.5" width="11.5" height="11.5" rx="2" />{P("M15.5 8.5V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7.5a2 2 0 0 0 2 2h2.5")}</>,
  plus: P("M12 5v14M5 12h14"),
  minus: P("M5 12h14"),
  external: P("M14 4h6v6M20 4l-8.5 8.5M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"),
  menu: P("M4 7h16M4 12h16M4 17h16"),
  sidebar: <><rect x="3" y="4" width="18" height="16" rx="2.5" />{P("M9 4v16")}</>,
  logout: P("M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4M10 16.5 5.5 12 10 7.5M5.5 12H15"),
  star: P("M12 1.5c.7 5.6 4.9 9.8 10.5 10.5-5.6.7-9.8 4.9-10.5 10.5C11.3 16.9 7.1 12.7 1.5 12 7.1 11.3 11.3 7.1 12 1.5z"),
  code: P("m8.5 7-5 5 5 5M15.5 7l5 5-5 5M13.5 4.5l-3 15"),
  eye: <>{P("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z")}<circle cx="12" cy="12" r="3" /></>,
  lock: <><rect x="5" y="10.5" width="14" height="10" rx="2.5" />{P("M8 10.5V8a4 4 0 0 1 8 0v2.5")}</>,
  link: P("M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1 1M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1-1"),
  zap: P("M13 2.5 4.5 13.5H12L11 21.5l8.5-11H12z"),
  calendar: <><rect x="3.5" y="5" width="17" height="15.5" rx="2.5" />{P("M3.5 10h17M8 3v4M16 3v4M9 15l2 2 4-4")}</>,
  book: <>{P("M4 5.5A2.5 2.5 0 0 1 6.5 3H20v15H6.5A2.5 2.5 0 0 0 4 20.5z")}{P("M4 20.5A2.5 2.5 0 0 1 6.5 18H20v3H6.5M9 7.5h7")}</>,
  send: P("M21 3 10 14M21 3l-7 18-4-7-7-4z"),
  clock: <><circle cx="12" cy="12" r="9" />{P("M12 7v5l3 2")}</>,
  rows: P("M4 5h16M4 9.5h16M4 14h16M4 18.5h16"),
  "arrow-r": P("M5 12h14M13 6l6 6-6 6"),
  "arrow-up": P("M12 19V5M6 11l6-6 6 6"),
  "arrow-down": P("M12 5v14M6 13l6 6 6-6"),
  box: <>{P("m12 3 8 4.5v9L12 21l-8-4.5v-9z")}{P("m4 7.5 8 4.5 8-4.5M12 12v9")}</>,
  message: P("M4 5.5h16v11H9l-5 4z"),
  more: <><circle cx="5.5" cy="12" r="1.2" /><circle cx="12" cy="12" r="1.2" /><circle cx="18.5" cy="12" r="1.2" /></>,
  chart: P("M4 20h16M7 16.5V11M12 16.5V6.5M17 16.5v-4"),
  trophy: <>{P("M8 4h8v5a4 4 0 0 1-8 0z")}{P("M8 6H4.5a3 3 0 0 0 3.5 4M16 6h3.5a3 3 0 0 1-3.5 4M12 13v4M8.5 20.5h7M10 17h4")}</>,
  list: P("M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01"),
  gift: <><rect x="4" y="9" width="16" height="11.5" rx="1.5" />{P("M3 9h18M12 9v11.5M12 9C10.5 5 7 4.5 7 7c0 1.5 2 2 5 2zM12 9c1.5-4 5-4.5 5-2 0 1.5-2 2-5 2z")}</>,
  settings: <><circle cx="12" cy="12" r="3" />{P("M12 2.8v2.4M12 18.8v2.4M2.8 12h2.4M18.8 12h2.4M5.5 5.5l1.7 1.7M16.8 16.8l1.7 1.7M5.5 18.5l1.7-1.7M16.8 7.2l1.7-1.7")}</>,
  filter: P("M4 5h16l-6.2 7.5V19l-3.6-1.8v-4.7z"),
  edit: P("M4 20h4L19 9a2.8 2.8 0 0 0-4-4L4 16zM13.5 6.5l4 4"),
  globe: <><circle cx="12" cy="12" r="9" />{P("M3 12h18M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z")}</>,
  hash: P("M5 9h15M4 15h15M10 4 8 20M16 4l-2 16"),
} satisfies Record<string, ReactNode>;

export type IconName = keyof typeof ICONS;
export const iconNames = Object.keys(ICONS) as IconName[];
export const isIconName = (n: unknown): n is IconName => typeof n === "string" && n in ICONS;

export interface IconProps extends Omit<SVGProps<SVGSVGElement>, "name"> {
  /** 图标名；未知名称显示默认图标 box */
  name: IconName | (string & {});
  size?: "sm" | "md" | "lg";
  /** 实心填充（品牌星标等） */
  filled?: boolean;
  spin?: boolean;
  /** 提供时作为可访问名称；否则 aria-hidden */
  label?: string;
}

export function Icon({ name, size = "md", filled, spin, label, className, ...rest }: IconProps) {
  const body = isIconName(name) ? ICONS[name] : ICONS.box;
  return (
    <svg
      viewBox="0 0 24 24"
      className={cx(s.icon, s[size], filled && s.filled, spin && s.spin, className)}
      aria-hidden={label ? undefined : true}
      aria-label={label}
      role={label ? "img" : undefined}
      focusable="false"
      {...rest}
    >
      {body}
    </svg>
  );
}
