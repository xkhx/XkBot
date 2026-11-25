import { compact, oneOf, type RawSearch } from "@/lib/search";

export interface OverviewSearch {
  /** 打开的抽屉：checks = 检查规则 */
  drawer?: "checks";
}

export function validateSearch(s: RawSearch): OverviewSearch {
  return compact({ drawer: oneOf(["checks"] as const)(s.drawer) });
}
