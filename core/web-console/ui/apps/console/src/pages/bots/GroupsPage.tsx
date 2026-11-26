import { useEffect, useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Drawer, Empty, Field, PageHeader, Progress, Search, Select, Stack, Table, Textarea, format, type Column } from "@xkbot/ui";
import { api, errorMessage, q, qk } from "@/api";
import type { GroupDto } from "@/api/types";
import { RequireRole, useRole } from "@/auth/roles";
import { BotTabs } from "./BotTabs";
import { botName, useOverviewBots } from "./botMeta";
import s from "./Bots.module.css";

const route = getRouteApi("/_app/bots/groups");
const MAX_LEN = 500;
const DEFAULT_TEXT = "这是一条来自 XkBot 控制台的测试消息。";

function SendDrawer({ group, botLabel, onClose }: { group: GroupDto | null; botLabel: string; onClose: () => void }) {
  const [text, setText] = useState(DEFAULT_TEXT);
  // 切换群时恢复默认内容
  useEffect(() => { if (group) setText(DEFAULT_TEXT); }, [group?.groupId]);
  const send = useMutation({
    mutationFn: (g: GroupDto) => api.groups.send(g.botId, g.groupId, text.trim()),
    meta: { invalidates: [qk.audit.all], success: (d) => ({ title: "已发送", desc: (d as { messageId?: string | null }).messageId ? `messageId=${(d as { messageId: string }).messageId}` : undefined }), errorTitle: "发送失败" },
    onSuccess: onClose,
  });
  const empty = !text.trim();
  return (
    <Drawer
      isOpen={group != null}
      onClose={onClose}
      title="发送测试消息"
      sub={group ? <>{group.groupName} · <span className="mono">{group.groupId}</span></> : null}
      foot={<>
        <Button variant="ghost" onPress={onClose}>取消</Button>
        <Button variant="primary" icon="send" loading={send.isPending} isDisabled={empty || !group} onPress={() => group && send.mutate(group)}>发送</Button>
      </>}
    >
      <Stack gap={14}>
        <Callout tone="info">消息会以 Bot <b>{botLabel}</b> 的身份真实发送到群内，并记录审计 <code>group.send</code>。当前仅支持纯文本。</Callout>
        <Field label="消息内容" help={`${text.length} / ${MAX_LEN} 字`} error={empty ? "消息不能为空" : undefined}>
          <Textarea value={text} maxLength={MAX_LEN} rows={5} onChange={(e) => setText(e.target.value)} />
        </Field>
      </Stack>
    </Drawer>
  );
}

export function GroupsPage() {
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const client = useQueryClient();
  const { isAdmin } = useRole();
  const bots = useQuery(q.bots());
  const onlineIds = useQuery(q.groupBots()).data;
  const meta = useOverviewBots();

  const botList = bots.data ?? [];
  const firstOnline = onlineIds?.[0] ?? botList.find((b) => b.connected && b.id > 0)?.id;
  const botId = search.bot ?? firstOnline ?? 0;
  const groups = useQuery(q.groups(botId));
  const [text, setText] = useState(search.q ?? "");
  useEffect(() => setText(search.q ?? ""), [search.q]);

  const setSearch = (patch: Partial<typeof search>, replace = true) => navigate({ search: (p) => ({ ...p, ...patch }), replace });

  const all = groups.data?.groups ?? [];
  const rows = useMemo(() => {
    const t = text.trim().toLowerCase();
    return t ? all.filter((g) => g.groupName.toLowerCase().includes(t) || String(g.groupId).includes(t)) : all;
  }, [all, text]);
  const target = search.group != null ? all.find((g) => g.groupId === search.group) ?? null : null;

  // 同一账号可能有多条连接（例如反向监听下重复接入），按 id 去重；任一在线即在线
  const accountMap = new Map<number, { id: number; connected: boolean; platform: string }>();
  for (const b of botList) {
    if (b.id <= 0) continue;
    const prev = accountMap.get(b.id);
    accountMap.set(b.id, { id: b.id, platform: prev?.platform || b.platform, connected: (prev?.connected ?? false) || b.connected });
  }
  const accounts = [...accountMap.values()];
  const options = accounts.map((b) => ({
    value: String(b.id),
    label: `${botName(b.id, meta.get(b.id))} · ${b.id}${b.connected ? "" : "（离线）"}`,
    disabled: !b.connected,
  }));
  // QQ 官方 Bot 的能力边界与 OneBot 不同，单独提示，避免误解为「一个群都没有」
  const selectedBot = accountMap.get(botId);
  const isQqOfficial = selectedBot?.platform === "qq-official";

  const columns: Column<GroupDto>[] = [
    { key: "groupName", header: "群", sortValue: (g) => g.groupName, cell: (g) => <span style={{ fontWeight: 500 }}>{g.groupName || "（未命名）"}</span> },
    { key: "groupId", header: "群号", mono: true, nowrap: true, sortValue: (g) => g.groupId, hideOnMobile: true },
    { key: "members", header: "成员", align: "right", nowrap: true, sortValue: (g) => g.memberCount, cell: (g) => <span className="num">{format.number(g.memberCount)} / {format.number(g.maxMemberCount)}</span> },
    { key: "cap", header: "容量", width: "28%", hideOnMobile: true, sortValue: (g) => (g.maxMemberCount ? g.memberCount / g.maxMemberCount : 0),
      cell: (g) => {
        const r = g.maxMemberCount ? g.memberCount / g.maxMemberCount : 0;
        return <div className={s.cap}><Progress value={r} tone={r > 0.95 ? "warn" : "accent"} label={`${g.groupName} 成员容量`} /><span className={s.capPct}>{format.percent(r)}</span></div>;
      } },
  ];

  return (
    <>
      <PageHeader title="连接与群组" description="Bot 所在的群；成员数来自协议端缓存。管理员可向群发送测试消息。" />
      <BotTabs />
      {isQqOfficial && (
        <div className={s.pad}>
          <Callout tone="info" title="QQ 官方 Bot 的群列表受限">
            官方接口不提供「机器人所在群列表」，这里只显示<b>与本机器人有过交互</b>的群；
            群名与成员数来自官方接口，可能需要白名单才能获取（成员数缺失时显示 0）。
            群成员管理、踢人、改名片等操作官方未开放，请到 QQ 客户端处理。
          </Callout>
        </div>
      )}
      <Card flush>
        <div className={s.toolbar}>
          <div className={s.botSel}>
            <Select aria-label="选择 Bot" placeholder="没有在线的 Bot" value={botId ? String(botId) : null} options={options} onChange={(v) => setSearch({ bot: Number(v), group: undefined }, false)} isDisabled={!options.length} />
          </div>
          <Search wrapClassName={s.search} value={text} onChange={(v) => { setText(v); setSearch({ q: v || undefined }); }} placeholder="搜索群名或群号…" aria-label="搜索群" />
          <Button icon="refresh" loading={groups.isFetching && !groups.isPending} isDisabled={!botId} onPress={() => void client.invalidateQueries({ queryKey: qk.groups.list(botId) })}>刷新</Button>
          {groups.data?.ok && <Badge outline>{all.length} 个群</Badge>}
        </div>
        {groups.error && <div className={s.pad}><Callout tone="danger" title="加载失败">{errorMessage(groups.error)}</Callout></div>}
        {groups.data && !groups.data.ok && <div className={s.pad}><Callout tone="warn" title="无法获取群列表">{groups.data.message || "Bot 不在线"}</Callout></div>}
        <Table
          aria-label="群列表"
          rows={rows}
          columns={columns}
          rowKey={(g) => g.groupId}
          loading={!!botId && groups.isPending}
          defaultSort={{ key: "members", dir: "desc" }}
          selectedKey={search.group ?? null}
          rowActions={isAdmin ? (g) => <Button size="sm" icon="send" onPress={() => setSearch({ group: g.groupId }, false)}>发测试消息</Button> : undefined}
          empty={!botId ? <Empty icon="bot" title="没有在线的 Bot" description="Bot 上线后可查看群列表" />
            : text ? <Empty icon="search" title="没有匹配的群" description={`没有群名或群号包含「${text}」`} />
            : <Empty icon="users" title="这个 Bot 还没有加入任何群" />}
        />
      </Card>
      <RequireRole min="admin">
        <SendDrawer group={target} botLabel={botName(botId, meta.get(botId))} onClose={() => setSearch({ group: undefined })} />
      </RequireRole>
    </>
  );
}
