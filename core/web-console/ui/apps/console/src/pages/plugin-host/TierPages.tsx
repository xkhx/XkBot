/** Tier 1（schema）与 Tier 2（自定义页面）在宿主页里的包装 */
import { useMemo } from "react";
import { useQuery } from "@tanstack/react-query";
import { useRouter } from "@tanstack/react-router";
import type { PageSchema } from "@xkbot/plugin-sdk";
import { errorMessage } from "@/api/client";
import { q } from "@/api/queries";
import type { Isolation, ManifestPage, Role } from "@/api/types";
import { useMe } from "@/auth/roles";
import { SchemaView } from "@/features/plugin-host/schema/SchemaRenderer";
import { IframeHost } from "@/features/plugin-host/tier2/IframeHost";
import { PluginErrorCard } from "@/features/plugin-host/tier2/PluginErrorCard";
import { ShadowHost } from "@/features/plugin-host/tier2/ShadowHost";
import { createHostServices } from "@/features/plugin-host/tier2/services";
import { pluginLogsHref as logsHref } from "@/features/plugin-host/loggerMatch";
import { PagePending } from "@/shell/RouteStates";

interface Common { pluginId: string; version: string; page: ManifestPage; role: Role | null }

export function SchemaPage({ pluginId, version, page, role, query, updateQuery }: Common & {
  query: Record<string, string>;
  updateQuery: (patch: Record<string, string | undefined>) => void;
}) {
  const router = useRouter();
  const schema = useQuery(q.pageSchema(pluginId, page.id));
  if (schema.isPending) return <PagePending />;
  if (schema.isError) {
    return <PluginErrorCard pluginId={pluginId} version={version} title="无法获取页面描述" message={errorMessage(schema.error)}
      onRetry={() => void schema.refetch()} onViewLogs={() => router.history.push(logsHref(pluginId))} />;
  }
  return <SchemaView pluginId={pluginId} schema={schema.data as unknown as PageSchema} role={role} query={query} updateQuery={updateQuery} />;
}

export function CustomPage({ pluginId, version, page, subpath, forced }: Common & { subpath: string; forced: Isolation }) {
  const router = useRouter();
  const me = useMe();
  const username = me?.username ?? "", role = (me?.role ?? "user") as Role;
  const services = useMemo(() => createHostServices({
    pluginId, version, pageId: page.id, user: { username, role },
    go: (href, replace) => (replace ? router.history.replace(href) : router.history.push(href)),
  }), [pluginId, version, page.id, username, role, router]);
  const viewLogs = () => router.history.push(logsHref(pluginId));
  if (!page.entry) return <PluginErrorCard pluginId={pluginId} version={version} message="manifest 中缺少 entry（入口模块地址）" />;
  const isolation = forced === "iframe" ? "iframe" : page.isolation ?? "shadow";
  return isolation === "iframe"
    ? <IframeHost services={services} entry={page.entry} subpath={subpath} onViewLogs={viewLogs} />
    : <ShadowHost services={services} entry={page.entry} subpath={subpath} onViewLogs={viewLogs} />;
}
