import { compact, num, str, type RawSearch } from "@/lib/search";

/** /permissions：按 QQ 查用户 */
export interface PermissionUserSearch { qq?: number }
export function validateUserSearch(s: RawSearch): PermissionUserSearch {
  return compact({ qq: num(s.qq) });
}

/** /permissions/group：权限组 */
export interface PermissionGroupSearch { name?: string }
export function validateGroupSearch(s: RawSearch): PermissionGroupSearch {
  return compact({ name: str(s.name) });
}
