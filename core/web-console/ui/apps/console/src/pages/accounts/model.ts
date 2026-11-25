/** 账号页的规则（与后端 AccountRoutes 的 canManage / canCreateRole 一致；最终以后端返回为准） */
import type { Role } from "@/api/types";
import { ROLE_RANK } from "@/auth/roles";

/** 能否操作目标账号（删除 / 改角色 / 重置密码）：角色严格高于对方 */
export const canManage = (me: Role, target: Role) => ROLE_RANK[me] > ROLE_RANK[target];

/** 能赋予的角色：严格低于自己；superadmin 例外，可赋予 superadmin */
export function assignableRoles(me: Role): Role[] {
  return (["user", "admin", "superadmin"] as Role[]).filter((r) => ROLE_RANK[me] > ROLE_RANK[r] || (me === "superadmin" && r === "superadmin"));
}

export const USERNAME_RE = /^[a-zA-Z0-9_-]{3,30}$/;

/** User-Agent → 「Edge 140 · Windows」；无法识别时返回原文 */
export function summarizeUa(ua: string | null | undefined): string {
  if (!ua) return "未知设备";
  // 不像标准 UA（没有 产品/版本）时原样显示
  if (!ua.includes("/")) return ua;
  const browser =
    /Edg\/(\d+)/.exec(ua)?.[1] ? `Edge ${/Edg\/(\d+)/.exec(ua)![1]}` :
    /Firefox\/(\d+)/.exec(ua)?.[1] ? `Firefox ${/Firefox\/(\d+)/.exec(ua)![1]}` :
    /Chrome\/(\d+)/.exec(ua)?.[1] ? `Chrome ${/Chrome\/(\d+)/.exec(ua)![1]}` :
    /Version\/(\d+).*Safari/.exec(ua)?.[1] ? `Safari ${/Version\/(\d+)/.exec(ua)![1]}` :
    /curl\/|okhttp|python-requests|Go-http-client/i.test(ua) ? "脚本 / API 客户端" : null;
  const os =
    /Windows/.test(ua) ? "Windows" : /iPhone|iPad/.test(ua) ? "iOS" : /Android/.test(ua) ? "Android" :
    /Mac OS X|Macintosh/.test(ua) ? "macOS" : /Linux/.test(ua) ? "Linux" : null;
  if (!browser && !os) return ua.length > 60 ? `${ua.slice(0, 60)}…` : ua;
  return [browser, os].filter(Boolean).join(" · ");
}
