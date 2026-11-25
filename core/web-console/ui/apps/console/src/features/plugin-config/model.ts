/**
 * 配置表单的纯函数模型（API-CONTRACT §7.5），与渲染分离便于单测。
 * - 草稿（Draft）里每个字段存「输入框里的样子」：文本 / 数字 / 列表 / JSON 都是字符串，开关是布尔
 * - secret 字段的草稿初始为空串：留空 = 不修改，提交 "******"（后端视为不修改）
 */
import type { PluginConfigField } from "@/api/types";

export const SECRET_MASK = "******";

export type DraftValue = string | boolean;
export type Draft = Record<string, DraftValue>;
export type FieldErrors = Record<string, string>;

function isNumericList(v: unknown): boolean {
  return Array.isArray(v) && v.length > 0 && v.every((x) => typeof x === "number");
}

/** 字段当前值 → 输入框草稿 */
export function toDraftValue(f: PluginConfigField): DraftValue {
  if (f.secret) return "";
  const v = f.value;
  switch (f.kind) {
    case "switch":
      return v === true;
    case "list":
      return Array.isArray(v) ? v.map((x) => (typeof x === "string" ? x : JSON.stringify(x))).join("\n") : "";
    case "json":
      return v === undefined ? "" : JSON.stringify(v, null, 2);
    default:
      return v == null ? "" : String(v);
  }
}

export function initialDraft(fields: PluginConfigField[]): Draft {
  const d: Draft = {};
  for (const f of fields) d[f.key] = toDraftValue(f);
  return d;
}

/** 单个字段：草稿 → 提交值；解析失败返回 error */
export function parseField(f: PluginConfigField, raw: DraftValue | undefined): { value?: unknown; error?: string } {
  if (f.secret) {
    const s = typeof raw === "string" ? raw : "";
    return { value: s === "" ? SECRET_MASK : s };
  }
  if (f.kind === "switch") return { value: raw === true };
  const s = typeof raw === "string" ? raw : "";
  const blank = s.trim() === "";
  switch (f.kind) {
    case "number": {
      if (blank) return f.nullable ? { value: null } : { error: "不能为空" };
      const n = Number(s.trim());
      return Number.isFinite(n) ? { value: n } : { error: "必须是数字" };
    }
    case "list": {
      const items = s.split("\n").map((x) => x.trim()).filter((x) => x !== "");
      if (!isNumericList(f.value)) return { value: items };
      const nums = items.map(Number);
      const bad = items.find((_, i) => !Number.isFinite(nums[i]));
      return bad !== undefined ? { error: `「${bad}」不是数字` } : { value: nums };
    }
    case "json": {
      if (blank) return f.nullable ? { value: null } : { error: "不能为空" };
      try {
        return { value: JSON.parse(s) };
      } catch (e) {
        return { error: `JSON 格式错误：${(e as Error).message}` };
      }
    }
    case "select":
      if (blank && f.nullable) return { value: null };
      if (f.options.length && !f.options.includes(s)) return { error: "请选择有效的选项" };
      return { value: s };
    default:
      if (blank && f.nullable) return { value: null };
      return { value: s };
  }
}

/** 整个文件：草稿 → POST values（包含全部字段，secret 未改的提交 "******"） */
export function buildValues(fields: PluginConfigField[], draft: Draft): { values: Record<string, unknown>; errors: FieldErrors } {
  const values: Record<string, unknown> = {};
  const errors: FieldErrors = {};
  for (const f of fields) {
    const r = parseField(f, draft[f.key]);
    if (r.error) errors[f.key] = r.error;
    else values[f.key] = r.value;
  }
  return { values, errors };
}

export function dirtyKeys(base: Draft, draft: Draft): string[] {
  return Object.keys(draft).filter((k) => draft[k] !== base[k]);
}

/** 从保存结果 / 错误体里取字段级错误 */
export function extractFieldErrors(body: unknown): FieldErrors | null {
  if (!body || typeof body !== "object") return null;
  const e = (body as { errors?: unknown }).errors;
  if (!e || typeof e !== "object" || Array.isArray(e)) return null;
  const out: FieldErrors = {};
  for (const [k, v] of Object.entries(e as Record<string, unknown>)) if (v != null && v !== "") out[k] = String(v);
  return Object.keys(out).length ? out : null;
}
