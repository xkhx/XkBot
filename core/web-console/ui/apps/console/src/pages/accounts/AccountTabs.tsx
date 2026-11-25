import { RouteTabs } from "@/components/RouteTabs";

export function AccountTabs() {
  return (
    <RouteTabs
      aria-label="账号与安全"
      tabs={[
        { to: "/accounts", label: "账号", icon: "users", minRole: "admin" },
        { to: "/accounts/sessions", label: "我的会话", icon: "eye" },
      ]}
    />
  );
}
