/**
 * 角色守卫（Web 账号角色，与 LuckPerms 无关）：user（只读）< admin（写操作）< superadmin（管理账号）。
 * 服务端会强制校验；前端只负责让无权限的人看不到写操作入口。
 *
 *   const { role, can } = useRole();  can("admin") → boolean
 *   <RequireRole min="admin">…写操作按钮…</RequireRole>
 *   <RequireRole min="admin" fallback={<Badge>只读</Badge>}>…</RequireRole>
 */
import type { ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { q } from "@/api/queries";
import type { MeDto, Role } from "@/api/types";

export const ROLE_RANK: Record<Role, number> = { user: 0, admin: 1, superadmin: 2 };
export const ROLE_LABEL: Record<Role, string> = { user: "只读成员", admin: "管理员", superadmin: "超级管理员" };

export function normalizeRole(r: string | null | undefined): Role {
  const v = (r ?? "").toLowerCase();
  return v === "superadmin" || v === "admin" ? v : "user";
}

/** a 是否至少为 min */
export function hasRole(a: Role | null | undefined, min: Role): boolean {
  return a != null && ROLE_RANK[a] >= ROLE_RANK[min];
}

/** 当前登录账号（已登录区域内必定有值；登录页为 undefined） */
export function useMe(): MeDto | undefined {
  return useQuery(q.me()).data;
}

export function useRole() {
  const me = useMe();
  const role = me ? normalizeRole(me.role) : null;
  return {
    me,
    role,
    isAdmin: hasRole(role, "admin"),
    isSuperadmin: hasRole(role, "superadmin"),
    can: (min: Role) => hasRole(role, min),
  };
}

export function RequireRole({ min, children, fallback = null }: { min: Role; children: ReactNode; fallback?: ReactNode }) {
  const { can } = useRole();
  return <>{can(min) ? children : fallback}</>;
}
