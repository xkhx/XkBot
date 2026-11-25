import { useQuery } from "@tanstack/react-query";
import { q } from "@/api/queries";
import { RouteTabs } from "@/components/RouteTabs";

/** 连接与群组的三个子页共用的标签页 */
export function BotTabs() {
  const pending = useQuery(q.requests()).data?.length;
  return (
    <RouteTabs
      aria-label="连接与群组"
      tabs={[
        { to: "/bots", label: "连接", icon: "bot" },
        { to: "/bots/groups", label: "群组", icon: "users" },
        { to: "/bots/requests", label: "申请", icon: "send", count: pending || undefined },
      ]}
    />
  );
}
