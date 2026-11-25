/**
 * Schema v1 的数据绑定与模板（API-CONTRACT §7.3）。纯函数，便于单测。
 * - bind：`"源名.路径"`，如 "summary.today"、"ranking.items"、"summary.list.0.name"，只取不算
 * - 模板：`{row.字段}`、`{form.字段}`、`{query.字段}`；整串恰好是一个占位符时保留原值类型（数字仍是数字）
 */
import { format } from "@xkbot/ui";
import type { SchemaFormat } from "@xkbot/plugin-sdk";

/** 按点分路径取值；路径段为数字时也可索引数组。任何一段缺失返回 undefined */
export function getPath(obj: unknown, path: string | undefined | null): unknown {
  if (path == null || path === "") return obj;
  let cur: unknown = obj;
  for (const seg of String(path).split(".")) {
    if (cur == null || typeof cur !== "object") return undefined;
    if (!Object.prototype.hasOwnProperty.call(cur, seg)) return undefined;
    cur = (cur as Record<string, unknown>)[seg];
  }
  return cur;
}

/** bind 的第一段是数据源名 */
export function sourceOf(bind: string | undefined | null): string | null {
  if (!bind) return null;
  const i = bind.indexOf(".");
  return i < 0 ? bind : bind.slice(0, i);
}

/** 从数据源结果集合中按 bind 取值 */
export function resolveBind(data: Record<string, unknown>, bind: string | undefined | null): unknown {
  if (!bind) return undefined;
  return getPath(data, bind);
}

export interface TemplateScope {
  row?: unknown;
  form?: unknown;
  query?: Record<string, string>;
  param?: Record<string, unknown>;
  selection?: string[];
}

const PLACEHOLDER = /\{\s*(row|form|query|param)\.([A-Za-z0-9_.$-]+)\s*\}/g;
const SINGLE = /^\{\s*(row|form|query|param)\.([A-Za-z0-9_.$-]+)\s*\}$/;

const lookup = (scope: TemplateScope, ns: string, path: string) => getPath((scope as Record<string, unknown>)[ns], path);
const stringify = (v: unknown) => (v == null ? "" : typeof v === "object" ? JSON.stringify(v) : String(v));

/** 字符串模板替换；缺失字段替换为空串 */
export function fillTemplate(tpl: string, scope: TemplateScope): string {
  return tpl.replace(PLACEHOLDER, (_m, ns: string, path: string) => stringify(lookup(scope, ns, path)));
}

/**
 * 深度替换（动作 body）：对象 / 数组递归，字符串值做模板替换。
 * 整串恰为一个占位符（"{row.qq}"）时返回原值（保留数字、布尔、对象类型）。
 */
export function fillDeep<T>(value: T, scope: TemplateScope): T {
  if (typeof value === "string") {
    const m = SINGLE.exec(value);
    if (m) {
      const v = lookup(scope, m[1], m[2]);
      return (v === undefined ? "" : v) as T;
    }
    return fillTemplate(value, scope) as T;
  }
  if (Array.isArray(value)) return value.map((v) => fillDeep(v, scope)) as T;
  if (value && typeof value === "object") {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(value as Record<string, unknown>)) out[k] = fillDeep(v, scope);
    return out as T;
  }
  return value;
}

const toNum = (v: unknown): number | null => {
  if (typeof v === "number") return Number.isFinite(v) ? v : null;
  if (typeof v === "string" && v.trim() !== "" && !Number.isNaN(Number(v))) return Number(v);
  return null;
};

/** 按 format 格式化显示值；无 format 时数字加千分位，对象转 JSON */
export function formatValue(v: unknown, fmt?: SchemaFormat | string | null): string {
  if (v === undefined || v === null || v === "") return "—";
  const n = toNum(v);
  switch (fmt) {
    case "number": return n == null ? String(v) : format.number(n);
    case "percent": return n == null ? String(v) : format.percent(n, Number.isInteger(n <= 1 ? Math.round(n * 1e6) / 1e4 : n) ? 0 : 1);
    case "duration": return n == null ? String(v) : format.duration(n);
    case "bytes": return n == null ? String(v) : format.bytes(n);
    case "datetime": return n == null ? String(v) : format.datetime(n);
    case "relative": return n == null ? String(v) : format.relative(n);
    case "qq":
    case "group": return String(v);
    default:
      if (typeof v === "number") return format.number(v);
      if (typeof v === "boolean") return v ? "是" : "否";
      if (typeof v === "object") return JSON.stringify(v);
      return String(v);
  }
}

/** schema 里的 tone → @xkbot/ui Tone（未知值回退 default） */
export function toTone(t: unknown): "default" | "ok" | "info" | "warn" | "danger" | "accent" {
  return t === "ok" || t === "info" || t === "warn" || t === "danger" || t === "accent" ? t : "default";
}
