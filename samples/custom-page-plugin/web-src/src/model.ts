/**
 * 词库条目与匹配逻辑（与 Kotlin 侧约定一致）。
 * 数据源 entries → Entry[]；动作 save（body = Entry，id 为 0 表示新建）/ delete（body = { id }）。
 * 命中测试在前端用 JS RegExp 做，仅供预览：服务端以 java.util.regex 为准，两者方言有少量差别。
 */
export type MatchMode = "exact" | "contains" | "regex";

export interface Entry {
  id: number;
  pattern: string;
  replies: string[];
  match: MatchMode;
  enabled: boolean;
  hits: number;
  updatedAt: number;
}

export const MATCH_LABEL: Record<MatchMode, string> = { exact: "精确", contains: "包含", regex: "正则" };

export type TestResult =
  | { kind: "empty" }
  | { kind: "hit"; matched: string; groups: string[] }
  | { kind: "miss" }
  | { kind: "invalid"; message: string };

export function compileRegex(pattern: string): RegExp | Error {
  try { return new RegExp(pattern); } catch (e) { return e instanceof Error ? e : new Error(String(e)); }
}

/** 模拟群友发言是否命中该条目 */
export function testEntry(e: Pick<Entry, "pattern" | "match">, input: string): TestResult {
  if (!input) return { kind: "empty" };
  if (!e.pattern) return { kind: "miss" };
  if (e.match === "exact") return input === e.pattern ? { kind: "hit", matched: input, groups: [] } : { kind: "miss" };
  if (e.match === "contains") return input.includes(e.pattern) ? { kind: "hit", matched: e.pattern, groups: [] } : { kind: "miss" };
  const re = compileRegex(e.pattern);
  if (re instanceof Error) return { kind: "invalid", message: re.message };
  const m = re.exec(input);
  return m ? { kind: "hit", matched: m[0], groups: m.slice(1).map((g) => g ?? "") } : { kind: "miss" };
}

/** 保存前校验；返回错误文案或 null */
export function validateEntry(e: Entry): string | null {
  if (!e.pattern.trim()) return "触发词不能为空";
  if (e.match === "regex") { const re = compileRegex(e.pattern); if (re instanceof Error) return `正则无效：${re.message}`; }
  if (!e.replies.some((r) => r.trim())) return "至少填写一条回复";
  return null;
}

/** 子路由：""（列表）/ "entry/new" / "entry/:id" */
export function parseSubpath(sub: string): number | "new" | null {
  const m = /^entry\/(new|\d+)\/?$/.exec(sub.replace(/^\/+/, ""));
  if (!m) return null;
  return m[1] === "new" ? "new" : Number(m[1]);
}

export const blankEntry = (): Entry => ({ id: 0, pattern: "", replies: [""], match: "contains", enabled: true, hits: 0, updatedAt: 0 });

export function normalizeEntry(raw: unknown): Entry {
  const r = (raw ?? {}) as Partial<Entry>;
  const match: MatchMode = r.match === "exact" || r.match === "regex" ? r.match : "contains";
  return {
    id: Number(r.id) || 0,
    pattern: String(r.pattern ?? ""),
    replies: Array.isArray(r.replies) && r.replies.length ? r.replies.map(String) : [""],
    match,
    enabled: r.enabled !== false,
    hits: Number(r.hits) || 0,
    updatedAt: Number(r.updatedAt) || 0,
  };
}
