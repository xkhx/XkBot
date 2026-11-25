import { useQuery } from "@tanstack/react-query";
import { useRouterState } from "@tanstack/react-router";
import { Tabs } from "@xkbot/ui";
import { q } from "@/api";

/** 主配置 ↔ 插件配置。插件配置标签指向第一个插件（RouteTabs 的前缀匹配不适合带参数的子路由，这里自己判断选中项） */
export function ConfigTabs() {
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const plugins = useQuery(q.plugins()).data ?? [];
  const first = plugins.find((p) => p.hasConfig) ?? plugins.find((p) => (p.state ?? "enabled") === "enabled") ?? plugins[0];
  const onPlugin = pathname.startsWith("/config/plugin/");
  const pluginHref = onPlugin ? pathname : first ? `/config/plugin/${encodeURIComponent(first.id)}` : undefined;
  return (
    <Tabs
      aria-label="配置"
      selected={onPlugin ? "plugin" : "main"}
      items={[
        { id: "main", label: "主配置（只读）", icon: "lock", href: "/config" },
        { id: "plugin", label: "插件配置", icon: "plugin", href: pluginHref, disabled: !pluginHref },
      ]}
    />
  );
}
