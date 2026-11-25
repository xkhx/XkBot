/**
 * 侧栏徽标计数与异常红点（接口位）：
 * - 插件：启用数；有加载失败 → 红点
 * - 冷却：活跃桶总数
 * - BOT：有连接断开或待处理申请 → 红点
 * 页面可以用 shellStore.useNavBadge 覆盖。
 */
import { useQuery } from "@tanstack/react-query";
import { q } from "@/api/queries";
import type { NavIndicator } from "@/app/nav";
import { useShell, type NavBadge } from "./shellStore";

export function useNavIndicators(): Record<NavIndicator, NavBadge> {
  const bots = useQuery({ ...q.bots(), refetchInterval: 30_000 }).data;
  const plugins = useQuery({ ...q.plugins(), staleTime: 30_000 }).data;
  const cooldowns = useQuery({ ...q.cooldowns(), staleTime: 30_000, refetchInterval: 60_000 }).data;
  const requests = useQuery({ ...q.requests(), staleTime: 30_000 }).data;
  const overrides = useShell((s) => s.badges);

  const enabled = plugins ? plugins.filter((p) => (p.state ?? "enabled") === "enabled").length : null;
  const failed = plugins?.some((p) => p.state === "failed") ?? false;
  const activeBuckets = cooldowns ? cooldowns.reduce((a, r) => a + r.activeEntries.length, 0) : null;
  const botDown = bots?.some((b) => !b.connected) ?? false;
  const pending = requests?.length ?? 0;

  return {
    plugins: overrides.plugins ?? { count: enabled, dot: failed ? "warn" : null },
    cooldowns: overrides.cooldowns ?? { count: activeBuckets },
    bots: overrides.bots ?? { dot: botDown ? "danger" : pending > 0 ? "warn" : null },
  };
}
