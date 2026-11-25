/**
 * URL 搜索参数解析小工具（各页面 search.ts 的 validateSearch 用）。
 * 解析失败一律返回 undefined，不抛错：搜索参数来自用户可编辑的地址栏。
 */
export type RawSearch = Record<string, unknown>;

export const str = (v: unknown): string | undefined => (typeof v === "string" && v !== "" ? v : typeof v === "number" ? String(v) : undefined);

export const num = (v: unknown): number | undefined => {
  const n = typeof v === "number" ? v : typeof v === "string" && v.trim() !== "" ? Number(v) : NaN;
  return Number.isFinite(n) ? n : undefined;
};

export const bool = (v: unknown): boolean | undefined => (v === true || v === "true" || v === "1" ? true : v === false || v === "false" || v === "0" ? false : undefined);

export function oneOf<T extends string>(values: readonly T[]) {
  return (v: unknown): T | undefined => (typeof v === "string" && (values as readonly string[]).includes(v) ? (v as T) : undefined);
}

/** 去掉值为 undefined 的键，避免地址栏出现 ?a=undefined */
export function compact<T extends Record<string, unknown>>(o: T): T {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(o)) if (v !== undefined) out[k] = v;
  return out as T;
}
