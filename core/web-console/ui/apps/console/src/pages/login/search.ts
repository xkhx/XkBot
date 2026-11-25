import { compact, str, type RawSearch } from "@/lib/search";
import { safeNext } from "@/auth/session";

export interface LoginSearch {
  /** 登录后回跳的站内路径 */
  next?: string;
}

export function validateSearch(s: RawSearch): LoginSearch {
  return compact({ next: str(s.next) });
}

export const safeTarget = safeNext;
