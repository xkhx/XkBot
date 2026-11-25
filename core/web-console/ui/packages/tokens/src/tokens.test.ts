import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { colors, contrastRatio, density, type ThemeMode } from "./index";

const css = readFileSync(new URL("./tokens.css", import.meta.url), "utf8");

function block(selector: string): string {
  const i = css.indexOf(selector);
  if (i < 0) throw new Error(`missing ${selector}`);
  return css.slice(css.indexOf("{", i) + 1, css.indexOf("}", i));
}
const read = (body: string, name: string) => new RegExp(`--${name}:\\s*([^;]+);`).exec(body)?.[1].trim();

describe("tokens.css 与 TS 常量一致", () => {
  const blocks: Record<ThemeMode, string> = { dark: block('[data-theme="dark"]'), light: block('[data-theme="light"]') };
  for (const mode of ["dark", "light"] as const) {
    it(`${mode} 颜色`, () => {
      for (const [k, v] of Object.entries(colors[mode])) expect(read(blocks[mode], k)?.toUpperCase(), k).toBe(v.toUpperCase());
    });
  }
  it("紧凑密度", () => {
    const b = block('[data-density="compact"]');
    for (const [k, v] of Object.entries(density.compact)) expect(read(b, k)).toBe(`${v}px`);
  });
});

describe("文字对比度 ≥ 4.5:1（页面底 / 卡片 / 浮层 / 控件底）", () => {
  for (const mode of ["dark", "light"] as const) {
    const c = colors[mode];
    for (const text of ["text-1", "text-2", "text-3"] as const) {
      for (const surface of ["bg", "surface-1", "surface-2"] as const) {
        it(`${mode} ${text} on ${surface}`, () => {
          expect(contrastRatio(c[text], c[surface])).toBeGreaterThanOrEqual(4.5);
        });
      }
    }
    it(`${mode} 主按钮文字`, () => expect(contrastRatio(c["accent-fg"], c.accent)).toBeGreaterThanOrEqual(4.5));
  }
});
