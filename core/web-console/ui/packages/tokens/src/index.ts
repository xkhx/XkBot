/**
 * @xkbot/tokens：设计令牌的 TS 常量。CSS 变量定义在 tokens.css，这里是同一份取值的镜像，
 * 供需要在 JS 中读取颜色的场景（canvas、图表、测试）使用。tokens.test.ts 校验两边一致。
 */
export type ThemeMode = "dark" | "light";
export type Density = "comfortable" | "compact";

export const THEMES: readonly ThemeMode[] = ["dark", "light"];
export const DENSITIES: readonly Density[] = ["comfortable", "compact"];

export const THEME_LABEL: Record<ThemeMode, string> = { dark: "夜空", light: "晨光" };
export const DENSITY_LABEL: Record<Density, string> = { comfortable: "舒适", compact: "紧凑" };

export interface ColorTokens {
  bg: string; "bg-sunken": string;
  "surface-1": string; "surface-2": string; "surface-3": string; "surface-hover": string;
  border: string; "border-strong": string;
  "text-1": string; "text-2": string; "text-3": string;
  accent: string; "accent-hover": string; "accent-fg": string;
  ok: string; warn: string; danger: string; info: string; plugin: string;
}

export const colors: Record<ThemeMode, ColorTokens> = {
  dark: {
    bg: "#0A0D16", "bg-sunken": "#070910",
    "surface-1": "#10141F", "surface-2": "#161B29", "surface-3": "#1D2335", "surface-hover": "#1A2031",
    border: "#232A3D", "border-strong": "#323B54",
    "text-1": "#E7EAF3", "text-2": "#A9B0C4", "text-3": "#7D87A3",
    accent: "#F5C04E", "accent-hover": "#FFD173", "accent-fg": "#1A1405",
    ok: "#3DD6A0", warn: "#FF9F43", danger: "#FF6B7A", info: "#7AA2FF", plugin: "#B794F6",
  },
  light: {
    bg: "#F6F5F1", "bg-sunken": "#EEEDE7",
    "surface-1": "#FFFFFF", "surface-2": "#F8F7F3", "surface-3": "#EFEDE6", "surface-hover": "#F3F1EB",
    border: "#E3E0D7", "border-strong": "#CFCABD",
    "text-1": "#191C25", "text-2": "#4B5163", "text-3": "#656B7D",
    accent: "#9A6A07", "accent-hover": "#845A04", "accent-fg": "#FFFFFF",
    ok: "#0E8A60", warn: "#C2560A", danger: "#CC2B3E", info: "#2F5FD0", plugin: "#7A4CC9",
  },
};

export interface DensityTokens { "ctl-h": number; "row-h": number; "pad-card": number; gap: number; "fs-md": number }
export const density: Record<Density, DensityTokens> = {
  comfortable: { "ctl-h": 34, "row-h": 44, "pad-card": 18, gap: 16, "fs-md": 14 },
  compact: { "ctl-h": 28, "row-h": 34, "pad-card": 14, gap: 12, "fs-md": 13 },
};

export const radius = { sm: 6, md: 10, lg: 14, pill: 999 } as const;
export const fontSize = { xs: 12, sm: 13, md: 14, lg: 16, xl: 20, "2xl": 26 } as const;
export const motion = { ease: "cubic-bezier(.2, .7, .2, 1)", dur1: 120, dur2: 200, dur3: 320 } as const;
export const layout = { sidebarW: 236, railW: 64, topbarH: 56, statusH: 28, contentMax: 1560, railBreakpoint: 1280, drawerBreakpoint: 860 } as const;

/** 读取运行时 CSS 变量（例如 canvas 绘图需要真实颜色时） */
export function cssVar(name: string, el: Element = document.documentElement): string {
  return getComputedStyle(el).getPropertyValue(name.startsWith("--") ? name : `--${name}`).trim();
}

/** WCAG 相对亮度对比度（#RRGGBB） */
export function contrastRatio(fg: string, bg: string): number {
  const lum = (hex: string) => {
    const n = parseInt(hex.replace("#", ""), 16);
    const ch = [(n >> 16) & 255, (n >> 8) & 255, n & 255].map((v) => {
      const s = v / 255;
      return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2];
  };
  const [a, b] = [lum(fg), lum(bg)].sort((x, y) => y - x);
  return (a + 0.05) / (b + 0.05);
}
