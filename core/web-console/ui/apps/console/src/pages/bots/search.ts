import { compact, num, oneOf, str, type RawSearch } from "@/lib/search";

/** /bots */
export interface BotsSearch { selected?: string }
export function validateBotsSearch(s: RawSearch): BotsSearch {
  return compact({ selected: str(s.selected) });
}

/** /bots/groups */
export interface GroupsSearch { bot?: number; q?: string; group?: number }
export function validateGroupsSearch(s: RawSearch): GroupsSearch {
  return compact({ bot: num(s.bot), q: str(s.q), group: num(s.group) });
}

/** /bots/requests */
export interface RequestsSearch { kind?: "friend" | "group-add" | "group-invite" }
export function validateRequestsSearch(s: RawSearch): RequestsSearch {
  return compact({ kind: oneOf(["friend", "group-add", "group-invite"] as const)(s.kind) });
}
