import { getRouteApi, useNavigate } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Callout, Card, Grid, List, ListItem, PageHeader, PluginAvatar, Skeleton } from "@xkbot/ui";
import { q } from "@/api";
import { PluginConfigForm } from "@/features/plugin-config/PluginConfigForm";
import { useCrumbs } from "@/shell/shellStore";
import { ConfigTabs } from "./ConfigTabs";
import s from "./Config.module.css";

const route = getRouteApi("/_app/config/plugin/$pluginId");

const STATE_LABEL: Record<string, string> = { unloaded: "未加载", failed: "加载失败", reloading: "重载中" };

export function PluginConfigPage() {
  const { pluginId } = route.useParams();
  const { file } = route.useSearch();
  const navigate = useNavigate();
  const plugins = useQuery(q.plugins());
  const all = plugins.data ?? [];
  // 左侧只列声明了 @Config 配置的插件
  const list = all.filter((p) => p.hasConfig);
  const current = all.find((p) => p.id === pluginId);
  const name = current?.name || pluginId;
  useCrumbs(["治理", "配置", name]);
  const state = current?.state ?? "enabled";

  return (
    <>
      <PageHeader
        title="配置"
        description="插件配置由 @Config 数据类自动生成表单，字段说明来自 @WebField 注解；保存后经 ConfigStore 写回并触发热重载。"
      />
      <ConfigTabs />
      <Grid cols="side">
        <Card flush className={s.side} title="插件" sub={`${list.length} 个`}>
          {plugins.isPending ? (
            <div style={{ padding: 12, display: "flex", flexDirection: "column", gap: 10 }}>{[0, 1, 2].map((i) => <Skeleton key={i} width="100%" height={36} />)}</div>
          ) : !list.length ? (
            <div style={{ padding: 12, color: "var(--text-3)", fontSize: 13 }}>没有声明配置的插件</div>
          ) : (
            <List className={s.pluginList}>
              {list.map((p) => (
                <ListItem
                  key={p.id}
                  selected={p.id === pluginId}
                  onPress={() => void navigate({ to: "/config/plugin/$pluginId", params: { pluginId: p.id } })}
                >
                  <div className={s.pluginItem}>
                    <PluginAvatar name={p.name || p.id} size="sm" />
                    <div className={s.pluginText}>
                      <div className={s.pluginName}>{p.name || p.id}</div>
                      <div className={s.pluginSub}>{p.id}{p.state && p.state !== "enabled" ? ` · ${STATE_LABEL[p.state] ?? p.state}` : ""}</div>
                    </div>
                  </div>
                </ListItem>
              ))}
            </List>
          )}
        </Card>
        <div className={s.main}>
          {plugins.data && !current && <Callout tone="warn" icon="alert">插件 <code>{pluginId}</code> 不在插件列表中。</Callout>}
          {current && state !== "enabled" && (
            <Callout tone="warn" icon="alert">
              插件当前<Badge>{STATE_LABEL[state] ?? state}</Badge>，配置可能无法读取；保存的修改在插件下次加载时生效。
            </Callout>
          )}
          <PluginConfigForm key={pluginId} pluginId={pluginId} file={file} />
        </div>
      </Grid>
    </>
  );
}
