import { useEffect, useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Checkbox, Dialog, Empty, Field, Grid, Icon, Input, KV, PageHeader, Pulse, Search, Select, Skeleton, Stack, Stat, cx, format, confirm } from "@xkbot/ui";
import { errorMessage, m, q } from "@/api";
import type { BotInfo, BotProfile, BotProfileRequest, BotProfileType, OverviewBot, QqReceiveMode } from "@/api/types";
import { RequireRole } from "@/auth/roles";
import { BotTabs } from "./BotTabs";
import { accountStats, botName, connDirection, connLabel, isInbound, isListener, useNow, useOverviewBots } from "./botMeta";
import s from "./Bots.module.css";

const route = getRouteApi("/_app/bots");

const TYPE_OPTIONS = [
  { value: "all", label: "全部连接方式" },
  ...["forward", "reverse", "qq-ws", "qq-webhook"].map((t) => ({ value: t, label: connLabel(t) })),
];
const STATUS_OPTIONS = [
  { value: "all", label: "全部状态" },
  { value: "online", label: "在线" },
  { value: "offline", label: "断开" },
];

function ProfileDialog({ profile, onClose }: { profile: BotProfile | null; onClose: () => void }) {
  const [name, setName] = useState(profile?.name ?? "");
  const [type, setType] = useState<BotProfileType>(profile?.type ?? "forward");
  const [url, setUrl] = useState(profile?.url ?? "");
  const [host, setHost] = useState(profile?.host ?? "");
  const [port, setPort] = useState(profile?.port ? String(profile.port) : "");
  const [path, setPath] = useState(profile?.path ?? "");
  const [token, setToken] = useState("");
  const [clearToken, setClearToken] = useState(false);
  // -- QQ 官方 Bot --
  const [appId, setAppId] = useState(profile?.appId ?? "");
  const [secret, setSecret] = useState("");
  const [clearSecret, setClearSecret] = useState(false);
  const [receiveMode, setReceiveMode] = useState<QqReceiveMode>(profile?.receiveMode ?? "websocket");
  const [webhookHost, setWebhookHost] = useState(profile?.webhookHost ?? "0.0.0.0");
  const [webhookPort, setWebhookPort] = useState(profile?.webhookPort ? String(profile.webhookPort) : "");
  const [webhookPath, setWebhookPath] = useState(profile?.webhookPath ?? "/qqbot/callback");
  const [memberEvents, setMemberEvents] = useState(profile?.memberEvents ?? false);
  const [interaction, setInteraction] = useState(profile?.interaction ?? false);
  const [allowActiveMessage, setAllowActiveMessage] = useState(profile?.allowActiveMessage ?? false);
  const createMutation = useMutation(m.botProfileCreate());
  const updateMutation = useMutation(m.botProfileUpdate());
  const mutationError = profile ? updateMutation.error : createMutation.error;
  const mutationPending = profile ? updateMutation.isPending : createMutation.isPending;
  useEffect(() => {
    setName(profile?.name ?? ""); setType(profile?.type ?? "forward"); setUrl(profile?.url ?? "");
    setHost(profile?.host ?? ""); setPort(profile?.port ? String(profile.port) : ""); setPath(profile?.path ?? "");
    setToken(""); setClearToken(false);
    setAppId(profile?.appId ?? ""); setSecret(""); setClearSecret(false);
    setReceiveMode(profile?.receiveMode ?? "websocket");
    setWebhookHost(profile?.webhookHost ?? "0.0.0.0");
    setWebhookPort(profile?.webhookPort ? String(profile.webhookPort) : "");
    setWebhookPath(profile?.webhookPath ?? "/qqbot/callback");
    setMemberEvents(profile?.memberEvents ?? false);
    setInteraction(profile?.interaction ?? false);
    setAllowActiveMessage(profile?.allowActiveMessage ?? false);
    createMutation.reset(); updateMutation.reset();
  }, [profile]);
  const isQq = type === "qq-official";
  const submit = () => {
    const body: BotProfileRequest = isQq
      ? {
        name, type, appId,
        ...(secret ? { clientSecret: secret } : {}),
        ...(clearSecret ? { clearClientSecret: true } : {}),
        receiveMode,
        ...(receiveMode === "webhook"
          ? { webhookHost, webhookPort: Number(webhookPort) || 0, webhookPath }
          : {}),
        memberEvents, interaction, allowActiveMessage,
      }
      : {
        name, type,
        ...(type === "forward" ? { url } : { host, port: Number(port), path }),
        ...(token ? { accessToken: token } : {}),
        ...(clearToken ? { clearAccessToken: true } : {}),
      };
    if (profile) updateMutation.mutate({ id: profile.id, body }, { onSuccess: onClose });
    else createMutation.mutate(body, { onSuccess: onClose });
  };
  return <div className={s.profileForm}>
    <Field label="连接名称"><Input value={name} onChange={(e) => setName(e.target.value)} placeholder="例如：生产群机器人" /></Field>
    <Field
      label="连接类型"
      help={isQq
        ? "接入 QQ 官方机器人开放平台（q.qq.com），需要机器人 AppID 与 AppSecret"
        : type === "forward" ? "XkBot 作为客户端主动连接 OneBot 服务端" : "XkBot 启动服务端，等待协议端客户端接入"}
    >
      <Select
        value={type}
        onChange={(v) => setType(v as BotProfileType)}
        options={[
          { value: "forward", label: "正向 WS · 客户端" },
          { value: "reverse", label: "反向 WS · 服务端" },
          { value: "qq-official", label: "QQ 官方 Bot · API v2" },
        ]}
      />
    </Field>
    {isQq
      ? <>
        <Field label="AppID" help="开放平台「开发设置」中的机器人 AppID，必须是纯数字；同时作为框架内的 Bot ID">
          <Input value={appId} onChange={(e) => setAppId(e.target.value)} inputMode="numeric" placeholder="102030405" />
        </Field>
        <Field label="AppSecret" help={profile?.secretConfigured ? "已配置；留空保留原 AppSecret" : "开放平台「开发设置」中的 AppSecret，换发 token 与 Webhook 验签都要用"}>
          <Input type="password" value={secret} onChange={(e) => setSecret(e.target.value)} autoComplete="new-password" placeholder={profile?.secretConfigured ? "留空保持原 AppSecret" : "必填"} />
        </Field>
        {profile?.secretConfigured && <Checkbox checked={clearSecret} onChange={setClearSecret}>清除已保存的 AppSecret</Checkbox>}
        <Field label="事件接收方式" help="WebSocket 无需公网；Webhook 需要公网 HTTPS，端口仅 80/443/8080/8443，通常由 nginx 终止 TLS">
          <Select
            value={receiveMode}
            onChange={(v) => setReceiveMode(v as QqReceiveMode)}
            options={[{ value: "websocket", label: "WebSocket · 主动连接官方网关" }, { value: "webhook", label: "Webhook · 平台回调本机" }]}
          />
        </Field>
        {receiveMode === "webhook" && <>
          <Field label="监听 Host"><Input value={webhookHost} onChange={(e) => setWebhookHost(e.target.value)} placeholder="0.0.0.0" /></Field>
          <Field label="监听 Port" help="对外需由反向代理暴露为 HTTPS"><Input value={webhookPort} onChange={(e) => setWebhookPort(e.target.value)} inputMode="numeric" placeholder="8080" /></Field>
          <Field label="回调 Path" help={`需在开放平台填写回调地址，例如 https://你的域名${webhookPath}`}><Input value={webhookPath} onChange={(e) => setWebhookPath(e.target.value)} placeholder="/qqbot/callback" /></Field>
        </>}
        <Checkbox checked={memberEvents} onChange={setMemberEvents}>接收群成员事件（入群申请、进退群，需平台权限且机器人是群管理员）</Checkbox>
        <Checkbox checked={interaction} onChange={setInteraction}>接收按钮互动事件（需平台权限）</Checkbox>
        <Checkbox checked={allowActiveMessage} onChange={setAllowActiveMessage}>允许发送主动消息（被动回复窗口过期后仍可推送，受官方额度限制）</Checkbox>
        <Callout tone="info">官方 Bot 只能收到 @ 机器人的群消息（群主授权后可收全量消息）；禁言、撤回、入群审批需要机器人是群管理员。</Callout>
      </>
      : <>
        {type === "forward"
          ? <Field label="OneBot 服务端地址" help="XkBot 作为 WS 客户端连接此地址"><Input value={url} onChange={(e) => setUrl(e.target.value)} placeholder="ws://127.0.0.1:6700" /></Field>
          : <>
            <Field label="监听 Host" help="监听 0.0.0.0 时，协议端应连接 XkBot 可达的 IP 或域名"><Input value={host} onChange={(e) => setHost(e.target.value)} placeholder="0.0.0.0" /></Field>
            <Field label="监听 Port"><Input value={port} onChange={(e) => setPort(e.target.value)} inputMode="numeric" placeholder="8080" /></Field>
            <Field label="监听 Path"><Input value={path} onChange={(e) => setPath(e.target.value)} placeholder="/onebot" /></Field>
          </>}
        <Field label="Access Token" help={profile?.tokenConfigured ? "已配置；留空保留原 token" : "可选；反向监听非回环地址时必填"}>
          <Input type="password" value={token} onChange={(e) => setToken(e.target.value)} autoComplete="new-password" placeholder={profile?.tokenConfigured ? "留空保持原 Token" : "留空表示不设置"} />
        </Field>
        {profile?.tokenConfigured && <Checkbox checked={clearToken} onChange={setClearToken}>清除已保存的 token</Checkbox>}
      </>}
    {mutationError && <Callout tone="danger">{errorMessage(mutationError)}</Callout>}
    <div className={s.profileActions}><Button variant="ghost" onPress={onClose}>取消</Button><Button variant="primary" loading={mutationPending} onPress={submit}>保存连接</Button></div>
  </div>;
}

function BotCard({ b, meta, now, agoBase, selected, reconnecting, onReconnect }: { b: BotInfo; meta?: OverviewBot; now: number; agoBase: number; selected: boolean; reconnecting: boolean; onReconnect: () => void }) {
  const hb = b.connected && b.lastHeartbeatAgoMs != null ? b.lastHeartbeatAgoMs + (now - agoBase) : null;
  const isQq = b.connectionType === "qq-ws" || b.connectionType === "qq-webhook";
  const listener = isListener(b);
  const inbound = isInbound(b);

  if (listener) {
    // 端口已监听、还没有协议端连入：弱化的占位卡，不算异常连接
    return (
      <Card flush className={cx(s.botCard, s.listenerCard, selected && s.selected)} id={`bot-${encodeURIComponent(b.sessionLabel)}`}>
        <div className={s.botRow}>
          <div className={s.ava}><Icon name="bot" size="lg" /><Pulse state="off" /></div>
          <div className={s.grow}>
            <div className={s.nameLine}>
              <span className={s.name}>等待协议端连接</span>
              <Badge outline>监听中</Badge>
            </div>
            <div className={s.label} title={b.sessionLabel}>{b.sessionLabel}</div>
          </div>
        </div>
        <div className={s.kvWrap}>
          <KV keyWidth="88px" items={[
            { k: "连接方式", v: <>{connLabel(b.connectionType, b.role)}<span className={s.kvHint}> · {connDirection(b.connectionType, b.role)}</span></> },
            { k: "监听地址", v: <span className="mono">{b.sessionLabel}</span> },
          ]} />
        </div>
      </Card>
    );
  }

  const reconnectPress = () => {
    if (!inbound) return onReconnect();
    void confirm({
      title: "断开入站会话",
      body: `将断开 ${botName(b.id, meta)} 的这条反向会话，协议端通常会自动重连。`,
      okText: "断开",
      onConfirm: async () => onReconnect(),
    });
  };

  return (
    <Card flush className={cx(s.botCard, selected && s.selected)} id={`bot-${encodeURIComponent(b.sessionLabel)}`}>
      <div className={s.botRow}>
        <div className={s.ava}><Icon name="bot" size="lg" /><Pulse state={b.connected ? "ok" : "off"} /></div>
        <div className={s.grow}>
          <div className={s.nameLine}>
            <span className={s.name}>{botName(b.id, meta)}</span>
            {b.id > 0 && <span className={cx(s.qq, "mono")}>{b.id}</span>}
            {b.connected ? <Badge tone="ok" icon="check">在线</Badge> : <Badge tone="warn" icon="alert">断开</Badge>}
          </div>
          <div className={s.label} title={b.sessionLabel}>{b.sessionLabel}</div>
        </div>
        <div className={s.hb}>
          <div className={s.hbK}>心跳</div>
          <div className={s.hbV}>{hb != null ? `${format.duration(hb)}前` : "—"}</div>
        </div>
        {b.canReconnect && (
          <RequireRole min="admin">
            <Button size="sm" icon="refresh" loading={reconnecting} onPress={reconnectPress}>
              {inbound ? "断开（对端会重连）" : b.connected ? "重连" : "立即重连"}
            </Button>
          </RequireRole>
        )}
      </div>
      <div className={s.kvWrap}>
        <KV
          keyWidth="88px"
          items={[
            { k: "平台", v: <>{isQq ? "QQ 官方 Bot" : b.platform || "OneBot 11"}{meta?.app ? `（${meta.app} ${meta.appVersion}）` : ""}</> },
            { k: "连接方式", v: <>{connLabel(b.connectionType, b.role)}<span className={s.kvHint}> · {connDirection(b.connectionType, b.role)}</span></> },
            ...(inbound && b.listenerLabel ? [{ k: "所属监听器", v: <span className="mono">{b.listenerLabel}</span> }] : []),
            ...(inbound && b.remoteAddress ? [{ k: "对端地址", v: <span className="mono">{b.remoteAddress}</span> }] : []),
            { k: "会话标签", v: <span className="mono">{b.sessionLabel}</span> },
            ...(meta ? [{ k: "今日消息", v: <>收 {format.number(meta.messagesIn)} · 发 {format.number(meta.messagesOut)} · 失败 {format.number(meta.messagesFailed)}</> }] : []),
            ...(!b.connected && meta?.offlineSince ? [{ k: "断开于", v: <>{format.datetime(meta.offlineSince)} · {format.relative(meta.offlineSince, now)}</> }] : []),
          ]}
        />
      </div>
    </Card>
  );
}

export function BotsPage() {
  const search = route.useSearch();
  const bots = useQuery(q.bots());
  const profiles = useQuery(q.botProfiles());
  const meta = useOverviewBots();
  // 整页共用一个 1 秒 ticker，传给每张卡片（不再每张卡各开一个定时器）
  const now = useNow(1000);
  const reconnect = useMutation({ ...m.botReconnect() });
  const removeProfile = useMutation({ ...m.botProfileDelete() });
  const [editing, setEditing] = useState<BotProfile | null>(null);
  const [creating, setCreating] = useState(false);
  const [keyword, setKeyword] = useState("");
  const [typeFilter, setTypeFilter] = useState("all");
  const [statusFilter, setStatusFilter] = useState("all");

  useEffect(() => {
    if (!search.selected || !bots.data) return;
    document.getElementById(`bot-${encodeURIComponent(search.selected)}`)?.scrollIntoView({ block: "center" });
  }, [search.selected, bots.data]);

  const all = bots.data ?? [];
  // 监听器占位不是账号：在线率、异常连接都只按账号算
  const accounts = all.filter((b) => !isListener(b));
  const stats = accountStats(all, (b) => b.id);
  const online = stats.online;
  const offline = accounts.filter((b) => !b.connected);
  const profileList = profiles.data ?? [];

  const list = useMemo(() => {
    const kw = keyword.trim().toLowerCase();
    return all.filter((b) => {
      const hit = !kw || [b.sessionLabel, String(b.id), b.platform].some((v) => v.toLowerCase().includes(kw));
      const typeOk = typeFilter === "all" || b.connectionType === typeFilter;
      const statusOk = statusFilter === "all" || (statusFilter === "online" ? b.connected : !b.connected);
      return hit && typeOk && statusOk;
    });
  }, [all, keyword, typeFilter, statusFilter]);

  const onlineRate = stats.total ? Math.round((online / stats.total) * 1000) / 10 : 0;

  return (
    <>
      <PageHeader
        title="连接与群组"
        description="OneBot 连接与 QQ 官方 Bot 并行展示；OneBot 正向由 XkBot 连接服务端，反向由协议端接入 XkBot（一个监听器可同时接入多个账号）。"
        meta={<Badge outline>{online} / {stats.total} 账号在线</Badge>}
      />
      <BotTabs />

      <Grid cols={4} className={s.stats}>
        <Stat
          icon="bot"
          label="连接总数"
          value={<>账号 {stats.total} · 监听器 {stats.listeners}</>}
          foot={<>{accounts.filter((b) => b.connectionType === "forward").length} 正向 · {accounts.filter((b) => b.connectionType === "reverse").length} 反向会话 · {accounts.filter((b) => b.connectionType?.startsWith("qq")).length} 官方</>}
        />
        <Stat icon="check" label="在线账号" value={online} unit={`/ ${stats.total}`} tone={online === stats.total && stats.total > 0 ? "ok" : undefined} foot={<>在线率 {onlineRate}%</>} />
        <Stat icon="sliders" label="已保存配置" value={profileList.length} foot={<>{profileList.filter((p) => (p.type === "qq-official" ? p.secretConfigured : p.tokenConfigured)).length} 个已配置凭据</>} />
        <Stat icon="alert" label="异常连接" value={offline.length} tone={offline.length ? "warn" : undefined} foot={offline.length ? "存在断开连接" : stats.listeners ? `全部正常 · ${stats.listeners} 个监听器等待接入` : "全部正常"} />
      </Grid>

      <Card flush>
        <div className={s.toolbar}>
          <Search value={keyword} onChange={setKeyword} placeholder="搜索会话标签、Bot 账号或平台" wrapClassName={s.search} />
          <Select aria-label="连接方式筛选" value={typeFilter} onChange={setTypeFilter} options={TYPE_OPTIONS} className={s.filter} />
          <Select aria-label="状态筛选" value={statusFilter} onChange={setStatusFilter} options={STATUS_OPTIONS} className={s.filter} />
          <span className={s.toolbarNote}>共 {list.length} 条</span>
        </div>

        {bots.error && <Callout tone="danger" title="加载失败">{errorMessage(bots.error)}</Callout>}
        {bots.isPending ? (
          <Grid cols={2} className={s.listPad}>{[0, 1].map((i) => <Card key={i}><Stack gap={10}><Skeleton width="60%" height={20} /><Skeleton width="90%" /></Stack></Card>)}</Grid>
        ) : list.length ? (
          <Grid cols={2} className={s.listPad}>
            {list.map((b) => (
              <BotCard
                key={b.sessionLabel}
                b={b}
                meta={meta.get(b.id)}
                now={now}
                agoBase={bots.dataUpdatedAt}
                selected={search.selected === b.sessionLabel}
                reconnecting={reconnect.isPending && reconnect.variables === b.sessionLabel}
                onReconnect={() => reconnect.mutate(b.sessionLabel)}
              />
            ))}
          </Grid>
        ) : (
          <Empty icon="bot" title={all.length ? "没有匹配的连接" : "没有 Bot 连接"} description={all.length ? "尝试调整搜索关键词或筛选条件" : "在下方新建连接配置，或检查 config.conf 的 protocol.onebot"} />
        )}
      </Card>

      <RequireRole min="admin">
        <Card title="连接配置" sub="配置会持久化到 data/bot-profiles.json，修改后立即生效" actions={<Button size="sm" variant="primary" icon="plus" onPress={() => setCreating(true)}>新建配置</Button>}>
          {profiles.error && <Callout tone="danger">{errorMessage(profiles.error)}</Callout>}
          {profiles.isPending ? <Skeleton width="60%" height={20} /> : profileList.length === 0 ? <div className={s.profileNote}>暂无保存的连接配置</div> : profileList.map((p) => (
            <div key={p.id} className={s.profileRow}>
              <div className={s.grow}>
                <div className={s.nameLine}>
                  <span className={s.name}>{p.name}</span>
                  <Badge outline>{p.type === "qq-official" ? "QQ 官方" : connLabel(p.type)}</Badge>
                  {p.type === "reverse"
                    ? (p.sessions ?? 0) > 0
                      ? <Badge tone="ok">{p.sessions} 个会话在线</Badge>
                      : <Badge outline>等待协议端连接</Badge>
                    : p.connected ? <Badge tone="ok">在线</Badge> : <Badge tone="warn">断开</Badge>}
                </div>
                <div className={s.label}>
                  {p.type === "forward"
                    ? p.url
                    : p.type === "qq-official"
                      ? `AppID ${p.appId} · ${p.receiveMode === "webhook" ? "Webhook" : "WebSocket"}${p.secretConfigured ? " · AppSecret 已配置" : " · 无 AppSecret"}${p.webhookUrl ? ` · ${p.webhookUrl}` : ""}`
                      : `${p.host}:${p.port}${p.path}`}
                  {p.type !== "qq-official" ? (p.tokenConfigured ? " · Token 已配置" : " · 无 Token") : ""}
                  {p.type === "reverse" && p.botIds?.length ? ` · 账号 ${p.botIds.join("、")}` : ""}
                </div>
              </div>
              <Button size="sm" variant="ghost" icon="sliders" onPress={() => setEditing(p)}>编辑</Button>
              <Button size="sm" variant="danger" icon="trash" onPress={() => void confirm({ title: "删除连接配置", body: p.type === "reverse" ? "删除将断开此监听器的全部入站会话。" : "确定删除此连接配置？", danger: true, typeToConfirm: p.name, okText: "删除", onConfirm: () => removeProfile.mutateAsync(p.id) })}>删除</Button>
            </div>
          ))}
        </Card>
      </RequireRole>

      {(creating || editing) && <Dialog isOpen onClose={() => { setCreating(false); setEditing(null); }} title={editing ? "编辑连接配置" : "新建连接配置"}><ProfileDialog profile={editing} onClose={() => { setCreating(false); setEditing(null); }} /></Dialog>}
    </>
  );
}
