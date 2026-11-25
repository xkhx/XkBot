import { useMutation, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Icon, PageHeader, Skeleton, confirm, format } from "@xkbot/ui";
import { api, q, qk } from "@/api";
import type { SessionDto } from "@/api/types";
import { AccountTabs } from "./AccountTabs";
import { summarizeUa } from "./model";
import s from "./Accounts.module.css";

export function SessionsPage() {
  const sessions = useQuery(q.sessions());
  const revoke = useMutation({ mutationFn: (id: number) => api.auth.revokeSession(id), meta: { invalidates: [qk.auth.sessions], success: "已吊销会话", silentError: true } });
  const list = sessions.data ?? [];
  const others = list.filter((x) => !x.isCurrent);

  const onRevoke = (x: SessionDto) =>
    void confirm({
      title: "吊销会话",
      body: <>吊销 <b>{summarizeUa(x.userAgent)}</b>（{x.remoteAddr ?? "未知 IP"}）上的登录？该设备需要重新登录。</>,
      danger: true,
      okText: "吊销",
      onConfirm: () => revoke.mutateAsync(x.id),
    });
  const onRevokeOthers = () =>
    void confirm({
      title: "吊销其他设备",
      body: `吊销除当前设备外的 ${others.length} 个会话？`,
      danger: true,
      okText: "全部吊销",
      onConfirm: async () => { for (const x of others) await api.auth.revokeSession(x.id); },
    }).then((ok) => { if (ok) void sessions.refetch(); });

  return (
    <>
      <PageHeader title="账号与安全" description="你的账号在各设备上的登录会话。来源 IP 是经可信代理解析后的真实客户端地址。" />
      <AccountTabs />
      {sessions.isError ? (
        <Callout tone="danger" icon="alert" title="会话加载失败">{sessions.error.message}</Callout>
      ) : (
        <Card
          title="活跃会话"
          sub="吊销后该设备需重新登录；修改密码会吊销其他所有设备"
          flush
          actions={others.length > 1 ? <Button size="sm" variant="danger" onPress={onRevokeOthers}>吊销其他设备</Button> : undefined}
        >
          <div role="list" aria-label="活跃会话">
            {sessions.isPending && [0, 1].map((i) => <div key={i} className={s.session}><Skeleton width="100%" height={36} /></div>)}
            {list.map((x) => (
              <div key={x.id} role="listitem" className={s.session}>
                <span className={s.sessionIcon}><Icon name={/iPhone|Android|iPad/i.test(x.userAgent ?? "") ? "message" : "globe"} size="lg" /></span>
                <div className={s.sessionMain}>
                  <div className={s.sessionTitle} title={x.userAgent ?? undefined}>
                    {summarizeUa(x.userAgent)}
                    {x.isCurrent && <Badge tone="ok">当前设备</Badge>}
                  </div>
                  <div className={s.sessionSub}>
                    {x.remoteAddr ?? "未知 IP"} · 登录于 {format.datetime(x.createdAt)} · 最近活动 {format.relative(x.lastUsedAt)}
                  </div>
                </div>
                {!x.isCurrent && <Button size="sm" variant="danger" onPress={() => onRevoke(x)}>吊销</Button>}
              </div>
            ))}
            {!sessions.isPending && list.length === 0 && <div className={s.session}><span className={s.faint}>没有活跃会话</span></div>}
          </div>
        </Card>
      )}
    </>
  );
}
