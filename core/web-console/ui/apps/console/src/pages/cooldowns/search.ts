import { compact, str, type RawSearch } from "@/lib/search";

export interface CooldownsSearch { rule?: string; q?: string }

export function validateSearch(s: RawSearch): CooldownsSearch {
  return compact({ rule: str(s.rule), q: str(s.q) });
}
