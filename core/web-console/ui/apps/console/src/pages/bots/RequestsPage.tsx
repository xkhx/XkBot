import { useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Chip, Dialog, Empty, Field, Icon, PageHeader, Skeleton, Textarea, confirm, format, type IconName } from "@xkbot/ui";
import { api, errorMessage, q, qk } from "@/api";
import type { RequestDto, RequestKind } from "@/api/types";
import { useRole } from "@/auth/roles";
import { BotTabs } from "./BotTabs";
import { botName, useNow, useOverviewBots } from "./botMeta";
import s from "./Bots.module.css";

const route = getRouteApi("/_app/bots/requests");

export const REQUEST_KIND: Record<RequestKind, { label: string; icon: IconName }> = {
  friend: { label: "好友申请", icon: "user" },
  "group-add": { label: "加群申请", icon: "users" },
  "group-invite": { label: "邀请入群", icon: "send" },
};
const KINDS = Object.keys(REQUEST_KIND) as RequestKind[];
const INVALIDATES = [qk.requests.all, qk.overview.all, qk.audit.all];

function describe(r: RequestDto) {
  const g = <>「{r.groupName || "未知群"}」{r.groupId != null && <span className="mono"> {r.groupId}</span>}</>;
  if (r.kind === "friend") return <>请求添加 Bot 为好友</>;
  if (r.kind === "group-invite") return <>邀请 Bot 加入{g}</>;
  return <>申请加入{g}</>;
}

export function RequestsPage() {
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const { isAdmin } = useRole();
  const now = useNow(30_000);
  const list = useQuery(q.requests());
  const bots = useOverviewBots();
  const [rejecting, setRejecting] = useState<RequestDto | null>(null);
  const [reason, setReason] = useState("");

  const handle = useMutation({
    mutationFn: ({ r, approve, reason }: { r: RequestDto; approve: boolean; reason?: string }) => api.requests.handle(r.id, { approve, reason: reason || undefined }),
    meta: {
      invalidates: INVALIDATES,
      success: (_d, v) => { const { r, approve } = v as { r: RequestDto; approve: boolean }; return { title: `已${approve ? "同意" : "拒绝"}${REQUEST_KIND[r.kind].label}`, desc: `${r.nickname || r.userId}（${r.userId}）` }; },
      errorTitle: "处理失败",
    },
  });
  const batch = useMutation({
    mutationFn: (ids: string[]) => api.requests.batch({ ids, approve: true }),
    meta: {
      invalidates: INVALIDATES,
      success: (d) => { const r = d as { done: number; failed: number }; return { title: `已同意 ${r.done} 条申请`, desc: r.failed ? `${r.failed} 条失败，已保留` : undefined }; },
      errorTitle: "批量处理失败",
    },
  });

  const all = list.data ?? [];
  const counts = useMemo(() => Object.fromEntries(KINDS.map((k) => [k, all.filter((r) => r.kind === k).length])) as Record<RequestKind, number>, [all]);
  const rows = search.kind ? all.filter((r) => r.kind === search.kind) : all;
  const multiBot = new Set(all.map((r) => r.botId)).size > 1;
  const busy = (r: RequestDto) => (handle.isPending && handle.variables?.r.id === r.id) || batch.isPending;

  const approveAll = () => confirm({
    title: `同意${search.kind ? `全部${REQUEST_KIND[search.kind].label}` : "全部申请"}（${rows.length} 条）`,
    body: "将以 Bot 身份逐条调用 handleFriendRequest / handleGroupRequest。失败的条目会保留在列表中。",
    okText: "全部同意",
    onConfirm: () => batch.mutateAsync(rows.map((r) => r.id)),
  });

  const closeReject = () => { setRejecting(null); setReason(""); };

  return (
    <>
      <PageHeader title="连接与群组" description="好友申请、加群申请与邀请入群。处理前请核对验证信息。" />
      <BotTabs />
      <Callout tone="info" className={s.callout}>
        申请来自 OneBot 上报的 <code>FriendRequestEvent</code> / <code>GroupRequestEvent</code>，由后端暂存至处理或过期（3 天）。同意 / 拒绝会写入审计。
      </Callout>
      <div className={s.chips} role="group" aria-label="申请类型">
        <Chip selected={!search.kind} count={all.length} onClick={() => navigate({ search: {}, replace: true })}>全部</Chip>
        {KINDS.map((k) => (
          <Chip key={k} selected={search.kind === k} icon={REQUEST_KIND[k].icon} count={counts[k]} onClick={() => navigate({ search: { kind: k }, replace: true })}>{REQUEST_KIND[k].label}</Chip>
        ))}
      </div>
      <Card
        title="待处理申请"
        icon="message"
        sub={rows.length ? `${rows.length} 条 · 新的在前` : undefined}
        flush
        actions={isAdmin && rows.length > 1 ? <Button size="sm" variant="primary" icon="check" loading={batch.isPending} onPress={() => void approveAll()}>全部同意</Button> : undefined}
      >
        {list.error && <div style={{ padding: "0 var(--pad-card) 12px" }}><Callout tone="danger" title="加载失败">{errorMessage(list.error)}</Callout></div>}
        {list.isPending ? (
          [0, 1, 2].map((i) => <div key={i} className={s.req}><Skeleton width={30} height={30} radius={9} /><div className={s.reqTxt}><Skeleton width="40%" /><div style={{ height: 6 }} /><Skeleton width="70%" /></div></div>)
        ) : rows.length ? (
          <div role="list">
            {rows.map((r) => {
              const k = REQUEST_KIND[r.kind];
              return (
                <div key={r.id} role="listitem" className={s.req}>
                  <span className={s.reqIc} aria-hidden><Icon name={k.icon} /></span>
                  <div className={s.reqTxt}>
                    <div className={s.nameLine}>
                      <Badge outline>{k.label}</Badge>
                      <span className={s.name}>{r.nickname || "（未知昵称）"}</span>
                      <span className="mono faint">{r.userId}</span>
                    </div>
                    <div className={s.reqSub}>
                      {describe(r)} · <span title={format.datetime(r.at)}>{format.relative(r.at, now)}</span>
                      {multiBot && <> · 由 {botName(r.botId, bots.get(r.botId))} 收到</>}
                    </div>
                    {r.comment ? <div className={s.comment}>验证信息：{r.comment}</div> : <div className={s.noComment}>没有填写验证信息</div>}
                  </div>
                  {isAdmin && (
                    <div className={s.reqActs}>
                      <Button size="sm" isDisabled={busy(r)} onPress={() => setRejecting(r)}>拒绝</Button>
                      <Button size="sm" variant="primary" icon="check" loading={handle.isPending && handle.variables?.r.id === r.id && handle.variables.approve} isDisabled={busy(r)} onPress={() => handle.mutate({ r, approve: true })}>同意</Button>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        ) : (
          <Empty icon="check" title={search.kind ? `没有待处理的${REQUEST_KIND[search.kind].label}` : "没有待处理的申请"} description="新的申请到达时会自动出现在这里" />
        )}
      </Card>
      <Dialog
        isOpen={rejecting != null}
        onClose={closeReject}
        title={rejecting ? `拒绝${REQUEST_KIND[rejecting.kind].label}` : ""}
        foot={<>
          <Button variant="ghost" onPress={closeReject}>取消</Button>
          <Button variant="danger" loading={handle.isPending} onPress={() => rejecting && handle.mutate({ r: rejecting, approve: false, reason: reason.trim() }, { onSuccess: closeReject })}>拒绝</Button>
        </>}
      >
        {rejecting && <p className="muted" style={{ margin: "8px 0 14px" }}>{rejecting.nickname || rejecting.userId}（{rejecting.userId}）：{describe(rejecting)}</p>}
        <Field label="拒绝理由（可选）" help={rejecting?.kind === "friend" ? "好友申请不会把理由发给对方，仅记入审计" : "加群申请会把理由回复给申请人"}>
          <Textarea value={reason} maxLength={100} rows={3} onChange={(e) => setReason(e.target.value)} placeholder="例如：请先阅读群公告" />
        </Field>
      </Dialog>
    </>
  );
}
