import type { RawSearch } from "@/lib/search";

/** /accounts */
export type AccountsSearch = Record<never, never>;
export function validateSearch(_s: RawSearch): AccountsSearch {
  return {};
}

/** /accounts/sessions */
export type SessionsSearch = Record<never, never>;
export function validateSessionsSearch(_s: RawSearch): SessionsSearch {
  return {};
}
