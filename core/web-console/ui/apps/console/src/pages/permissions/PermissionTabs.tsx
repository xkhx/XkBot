import { RouteTabs } from "@/components/RouteTabs";

export function PermissionTabs() {
  return (
    <RouteTabs
      aria-label="权限"
      tabs={[
        { to: "/permissions", label: "用户", icon: "user" },
        { to: "/permissions/group", label: "权限组", icon: "users" },
      ]}
    />
  );
}
