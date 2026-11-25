import { getRouteApi, Link, useNavigate } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Grid, Icon, PageHeader, buttonClass, format } from "@xkbot/ui";
import { errorMessage, isApiError, q } from "@/api";
import { RequireRole } from "@/auth/roles";
import { WidgetSlot } from "@/features/plugin-host/WidgetSlot";
import { AttentionCard } from "./AttentionCard";
import { ChecksDrawer } from "./ChecksDrawer";
import { AlertLogs, BotAccounts, EnvCard, HealthCards, RecentChanges } from "./sections";
import type { Attention } from "./attention";
import s from "./Overview.module.css";

const route = getRouteApi("/_app/overview");

/**
 * 总览：待处理 → 健康卡 → Bot 账号 / 运行环境 → 最近变更 / 告警日志 → 插件小组件。
 * 不展示命令热度与派发延迟（DESIGN §2.1）。数据 10 秒轮询；plugin.state / bot.state / requests.changed
 * 由 realtime/invalidation.ts 立即失效 overview 查询（AppShell 全局订阅，这里不重复订阅）。
 */
export function OverviewPage() {
  const search = route.useSearch();
  const navigate = useNavigate();
  const ov = useQuery(q.overview());
  const d = ov.data;
  const attention = (d?.attention ?? []) as Attention[];
  const setDrawer = (open: boolean) => void navigate({ to: "/overview", search: open ? { drawer: "checks" } : {}, replace: true });
  const missing = isApiError(ov.error) && ov.error.kind === "not_found";

  return (
    <>
      <PageHeader
        title="总览"
        description="先看「待处理」：有问题的排在最上面，并附带处理按钮。下面是各子系统的健康状况与最近变化。"
        meta={d && <>
          <Badge outline>v{d.env.version}</Badge>
          <Badge outline>{d.plugins.enabled} 个插件已启用</Badge>
          <span className="faint" style={{ fontSize: "var(--fs-xs)" }}>快照 {format.clock(d.generatedAt || ov.dataUpdatedAt)} · 每 10 秒刷新</span>
        </>}
        actions={<>
          <RequireRole min="admin"><Link to="/terminal" className={buttonClass()}><Icon name="terminal" />打开终端</Link></RequireRole>
          <Button variant="primary" icon="refresh" loading={ov.isFetching && !ov.isPending} onPress={() => void ov.refetch()}>刷新快照</Button>
        </>}
      />
      {ov.error && !d && (
        <Callout tone={missing ? "warn" : "danger"} title={missing ? "后端尚未提供 /api/overview" : "总览加载失败"} actions={<Button size="sm" onPress={() => void ov.refetch()}>重试</Button>}>
          {missing ? "请升级后端到包含总览接口的版本。" : errorMessage(ov.error)}
        </Callout>
      )}
      {!(ov.error && !d) && (
        <AttentionCard items={attention} checks={d?.checks ?? []} loading={ov.isPending} onOpenChecks={() => setDrawer(true)} />
      )}
      <HealthCards d={d} />
      <Grid cols={2} className={s.section}>
        <BotAccounts d={d} />
        <EnvCard d={d} />
      </Grid>
      <Grid cols={2} className={s.section}>
        <RecentChanges />
        <AlertLogs d={d} onOpen={(l) => void navigate({ to: "/logs", search: { logger: l.logger, level: "alert" } })} />
      </Grid>
      <div className={s.widgets}>
        <WidgetSlot />
      </div>
      <ChecksDrawer isOpen={search.drawer === "checks"} onClose={() => setDrawer(false)} checks={d?.checks ?? []} attention={attention} />
    </>
  );
}
