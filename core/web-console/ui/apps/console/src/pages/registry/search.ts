import type { RawSearch } from "@/lib/search";

export type RegistrySearch = Record<never, never>;

export function validateSearch(_s: RawSearch): RegistrySearch {
  return {};
}
