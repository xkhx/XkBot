import type { RawSearch } from "@/lib/search";

/** 插件页的查询参数原样交给插件（schema 模板里的 {query.字段}） */
export type PluginHostSearch = Record<string, string>;

export function validateSearch(s: RawSearch): PluginHostSearch {
  const out: Record<string, string> = {};
  for (const [k, v] of Object.entries(s)) if (typeof v === "string" || typeof v === "number") out[k] = String(v);
  return out;
}
