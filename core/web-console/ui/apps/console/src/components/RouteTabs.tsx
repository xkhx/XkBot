import { useRouterState } from "@tanstack/react-router";
import { Tabs, type IconName } from "@xkbot/ui";
import { useRole } from "@/auth/roles";
import type { Role } from "@/api/types";

export interface RouteTab {
  /** 站内路径（同时作为标签 id） */
  to: string;
  label: string;
  icon?: IconName;
  count?: number;
  minRole?: Role;
}

/**
 * 子路由标签页（/bots ↔ /bots/groups ↔ /bots/requests 等）。
 * 点击走客户端路由（React Aria RouterProvider 已在 RootLayout 接到 TanStack Router）。
 */
export function RouteTabs({ tabs, "aria-label": label }: { tabs: RouteTab[]; "aria-label": string }) {
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const { can } = useRole();
  const visible = tabs.filter((t) => !t.minRole || can(t.minRole));
  // 最长前缀匹配，避免 /bots 吞掉 /bots/groups
  const selected = [...visible].sort((a, b) => b.to.length - a.to.length).find((t) => pathname === t.to || pathname.startsWith(t.to + "/"))?.to ?? visible[0]?.to ?? "";
  return <Tabs aria-label={label} selected={selected} items={visible.map((t) => ({ id: t.to, href: t.to, label: t.label, icon: t.icon, count: t.count }))} />;
}
