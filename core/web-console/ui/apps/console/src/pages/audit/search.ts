import { compact, num, oneOf, str, type RawSearch } from "@/lib/search";

export interface AuditSearch {
  /** 预设筛选：all / security（安全事件 auth.* / account.*）/ failed（失败） */
  filter?: "all" | "security" | "failed";
  /** 类型前缀，如 plugin. */
  type?: string;
  q?: string;
  /** memory（默认）/ persistent（持久化库） */
  source?: "memory" | "persistent";
  /** 来源筛选（AuditEntry.source，如 web / console） */
  from?: string;
  /** persistent 分页页码，从 0 开始 */
  page?: number;
}

export function validateSearch(s: RawSearch): AuditSearch {
  const page = num(s.page);
  return compact({
    filter: oneOf(["all", "security", "failed"] as const)(s.filter),
    type: str(s.type),
    q: str(s.q),
    source: oneOf(["memory", "persistent"] as const)(s.source),
    from: str(s.from),
    page: page != null && page > 0 ? Math.floor(page) : undefined,
  });
}
