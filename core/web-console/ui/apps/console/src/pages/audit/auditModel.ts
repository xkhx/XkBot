import type { AuditEntry } from "@/api/types";

/** 安全事件：auth.* 与 account.*（设计 §2 审计筛选；持久化库只保存这类事件） */
export const isSecurityType = (type: string) => type.startsWith("auth.") || type.startsWith("account.") || type.startsWith("web.ip.");

export interface AuditFilter { filter?: "all" | "security" | "failed"; from?: string }

export function filterAudit(rows: readonly AuditEntry[], f: AuditFilter): AuditEntry[] {
  return rows.filter((a) =>
    (f.filter !== "security" || isSecurityType(a.type)) &&
    (f.filter !== "failed" || !a.ok) &&
    (!f.from || a.source === f.from));
}

/** 实时追加：把新条目插到最前（按 id 去重），保持长度上限 */
export function prependAudit(rows: readonly AuditEntry[] | undefined, e: AuditEntry, max: number): AuditEntry[] {
  const base = rows ?? [];
  if (base.some((x) => x.id === e.id)) return base as AuditEntry[];
  return [e, ...base].slice(0, max);
}

const SOURCE_LABEL: Record<string, string> = { web: "Web", console: "控制台", system: "系统" };
export const sourceLabel = (s: string) => SOURCE_LABEL[s] ?? s;

/** 执行者显示：null = 系统事件 */
export const actorLabel = (a: AuditEntry) => (a.actor == null || a.actor === "" ? "系统" : a.actor === "console" ? "控制台" : a.actor);
