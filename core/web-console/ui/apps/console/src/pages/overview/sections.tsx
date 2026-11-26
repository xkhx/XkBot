import { useState } from "react";
import { Link } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Button, Card, Empty, Icon, KV, LogLine, LogView, Progress, Pulse, Stat, Timeline, buttonClass, format } from "@xkbot/ui";
import { q } from "@/api";
import { useRole } from "@/auth/roles";
import type { OverviewBot, OverviewDto } from "@/api/types";
import { actorLabel, sourceLabel } from "@/pages/audit/auditModel";
import { isAlert, type LogRow } from "@/pages/logs/logModel";
import { useLogStream } from "@/pages/logs/useLogStream";
import { accountStats, connLabel, isListener } from "@/pages/bots/botMeta";
import s from "./Overview.module.css";

const sum = (bots: OverviewBot[], k: "messagesIn" | "messagesOut" | "messagesFailed") => bots.reduce((a, b) => a + (b[k] || 0), 0);

/** 5 张健康卡 */
export function HealthCards({ d }: { d: OverviewDto | undefined }) {
  const loading = !d;
  const bots = d?.bots ?? [];
  // 按账号统计（selfId 去重），监听器占位单独计数，不算断开
  const acc = accountStats(bots, (b) => b.selfId);
  const on = acc.online, off = acc.total - acc.online;
  const idle = acc.listeners;
  const mIn = sum(bots, "messagesIn"), mOut = sum(bots, "messagesOut"), mFail = sum(bots, "messagesFailed");
  const lf = d?.plugins.loadFailed.length ?? 0;
  const R = d?.resources;
  const heap = R && R.heapMaxMb ? R.heapUsedMb / R.heapMaxMb : 0;
  const sec = d?.security;
  return (
    <div className={s.health}>
      <Stat icon="bot" label="Bot 连接" loading={loading} value={on} unit={`/ ${acc.total} 在线`}
        foot={<>
          {off ? <span className={s.warnText}>● {off} 个断开</span> : acc.total ? <span className={s.okText}>● 全部正常</span> : idle ? null : "没有配置连接"}
          {idle > 0 && <span>{idle} 个监听器等待接入</span>}
        </>} />
      <Stat icon="message" label="今日消息" loading={loading} value={format.number(mIn)} unit="收"
        foot={<>发 {format.number(mOut)} · 失败 {format.number(mFail)}（{mOut ? ((mFail / mOut) * 100).toFixed(2) : "0"}%）</>} />
      <Stat icon="plugin" label="插件" loading={loading} value={d?.plugins.enabled ?? 0} unit={`/ ${d?.plugins.total ?? 0} 已启用`}
        foot={<>{lf ? <span className={s.warnText}>● {lf} 个加载失败</span> : <span>无加载失败</span>}<span>近 1 小时运行异常 {d?.plugins.runtimeErrors1h ?? 0} 次</span></>} />
      <Stat icon="zap" label="系统资源" loading={loading} value={format.percent(heap)} unit="堆内存" tone={heap > 0.85 ? "warn" : undefined}
        foot={R && <>
          <Progress className={s.full} value={heap} tone={heap > 0.85 ? "warn" : "accent"} label="JVM 堆使用率" />
          {R.heapUsedMb} / {R.heapMaxMb} MB · CPU {R.cpuPercent.toFixed(0)}% · {R.threads} 线程 · 磁盘剩余 {R.diskFreeGb} GB
        </>} />
      <Stat icon="lock" label="安全（24 小时）" loading={loading} value={sec?.authFail24h ?? 0} unit="次鉴权失败" tone={sec && sec.authFail24h >= 5 ? "warn" : undefined}
        foot={sec && <>封禁 {sec.bans24h} 个 IP · 明文访问 {sec.plainHttp24h} 次{sec.lastEventAt ? ` · 最近 ${format.relative(sec.lastEventAt)}` : ""}</>} />
    </div>
  );
}

/** Bot 账号：昵称、协议端版本、好友 / 群数（离线时为离线前快照；后端拿不到时为 0，显示 —） */
function BotAccount({ b, now }: { b: OverviewBot; now: number }) {
  const noSnapshot = !b.connected && !b.friendCount && !b.groupCount;
  const hb = b.connected && b.lastHeartbeatAt ? now - b.lastHeartbeatAt : null;
  return (
    <div className={s.botRow}>
      <div className={s.ava}><Icon name="bot" size="lg" /><Pulse state={b.connected ? "ok" : "off"} /></div>
      <div className={s.grow}>
        <div className={s.nameLine}>
          <span className={s.name}>{b.nickname || `Bot ${b.selfId}`}</span>
          <span className="mono faint">{b.selfId}</span>
          {b.connected ? <Badge tone="ok" icon="check">在线</Badge>
            : <Badge tone="warn" icon="alert">断开{b.offlineSince ? ` ${format.duration(now - b.offlineSince)}` : ""}</Badge>}
        </div>
        <div className={s.sub}>
          {[b.app && `${b.app} ${b.appVersion}`.trim(), b.protocolVersion && `OneBot ${b.protocolVersion}`, connLabel(b.connectionType, b.role), b.remoteAddress && `来自 ${b.remoteAddress}`, hb != null && `心跳 ${format.duration(Math.max(0, hb))}前`].filter(Boolean).join(" · ")}
        </div>
      </div>
      <div className={s.numsWrap} title={b.connected ? undefined : noSnapshot ? "离线且没有快照" : "离线前最后一次快照"}>
        <div className={`${s.nums} ${b.connected ? "" : s.stale}`}>
          <div><b>{noSnapshot ? "—" : format.number(b.friendCount)}</b><span>好友</span></div>
          <div><b>{noSnapshot ? "—" : format.number(b.groupCount)}</b><span>群</span></div>
        </div>
        {!b.connected && !noSnapshot && <span className={s.staleNote}>离线前快照</span>}
      </div>
    </div>
  );
}

/** 总览里默认最多展示的账号数，超出折叠并提供「查看全部」 */
export const BOT_ACCOUNTS_FOLD = 6;

/** 排序：在线 > 断开（监听器占位单独放在末尾，不参与这里的排序）；同状态内保持后端顺序 */
export function sortBotAccounts(bots: OverviewBot[]): OverviewBot[] {
  return bots.map((b, i) => ({ b, i })).sort((x, y) => Number(y.b.connected) - Number(x.b.connected) || x.i - y.i).map((x) => x.b);
}

export function BotAccounts({ d }: { d: OverviewDto | undefined }) {
  const { isAdmin } = useRole();
  const [expanded, setExpanded] = useState(false);
  const now = d?.generatedAt || Date.now();
  const all = d?.bots ?? [];
  const accounts = sortBotAccounts(all.filter((b) => !isListener(b)));
  const listeners = all.filter(isListener);
  const folded = !expanded && accounts.length > BOT_ACCOUNTS_FOLD;
  const shown = folded ? accounts.slice(0, BOT_ACCOUNTS_FOLD) : accounts;
  return (
    <Card title="Bot 账号" icon="bot" sub="昵称、协议端版本、好友与群数量由后端缓存" flush
      actions={<Link to="/bots" className={buttonClass({ size: "sm", variant: "ghost" })}>连接与群组<Icon name="chev-r" size="sm" /></Link>}>
      {shown.map((b) => <BotAccount key={`${b.selfId}|${b.sessionLabel}`} b={b} now={now} />)}
      {accounts.length > BOT_ACCOUNTS_FOLD && (
        <div className={s.emptyLine}>
          <Button size="sm" variant="ghost" onPress={() => setExpanded((v) => !v)}>
            {folded ? `查看全部 ${accounts.length} 个账号` : "收起"}
          </Button>
        </div>
      )}
      {listeners.length > 0 && (
        <div className={s.emptyLine} title={listeners.map((b) => b.sessionLabel).join("\n")}>
          {listeners.length} 个反向监听器等待协议端接入
        </div>
      )}
      {!all.length && (d
        ? <Empty icon="bot" title="没有 Bot 连接" description="在「连接与群组」中新建 OneBot 连接，或检查 config.conf 的 protocol.onebot"
            action={isAdmin ? <Link to="/bots" className={buttonClass({ size: "sm", variant: "primary" })}>去添加连接</Link> : undefined} />
        : <div className={s.emptyLine}>加载中…</div>)}
    </Card>
  );
}

function hostOf(url: string) { try { return new URL(url).host; } catch { return url; } }

export function accessChain(env: OverviewDto["env"]): string {
  // 优先用后端按配置推出的链路；旧后端没有该字段时按配置自行拼装
  const hops: string[] = env.proxyChain?.length ? [...env.proxyChain] : [];
  if (!hops.length) {
    if (env.publicUrl) hops.push(hostOf(env.publicUrl));
    if (env.trustedProxies.length) hops.push("反向代理");
    hops.push(env.listen || "—");
  }
  return hops.length > 1 ? hops.join(" → ") : `直接访问 ${hops[0]}`;
}

export function clientIpSource(env: OverviewDto["env"]): string {
  if (!env.trustedProxies.length) return "直连对端地址（未配置可信代理）";
  return `${env.clientIpHeader || "X-Forwarded-For"} · 仅信任 ${env.trustedProxies.join(" / ")}`;
}

export function EnvCard({ d }: { d: OverviewDto | undefined }) {
  const E = d?.env, R = d?.resources;
  return (
    <Card title="运行环境" icon="box">
      {E && R ? (
        <KV keyWidth="96px" items={[
          { k: "框架", v: <>XkBot v{E.version} · Kotlin {E.kotlin}</> },
          { k: "运行时", v: E.jdk || "—" },
          { k: "系统", v: <>{E.os || "—"}{E.cpuCores ? ` · ${E.cpuCores} 核` : ""}</> },
          { k: "启动于", v: <>{format.datetime(E.startedAt)} · 已运行 {format.uptime(Math.max(0, (d.generatedAt || Date.now()) - E.startedAt))}</> },
          { k: "数据库", v: <>{E.db} · 连接池 {E.poolActive} / {E.poolMax} 活跃</> },
          { k: "磁盘", v: <>data/ {E.dataDirMb} MB · logs/ {E.logsDirMb} MB · 剩余 {R.diskFreeGb} GB</> },
          { k: "访问地址", v: <span className="mono">{E.publicUrl || `http://${E.listen}`}</span> },
          { k: "访问链路", v: accessChain(E) },
          { k: "客户端 IP", v: clientIpSource(E) },
        ]} />
      ) : <div className={s.emptyLine}>加载中…</div>}
    </Card>
  );
}

export function RecentChanges() {
  const audit = useQuery(q.audit({ limit: 6 }));
  const rows = audit.data ?? [];
  return (
    <Card title="最近变更" icon="audit" sub="来自审计日志的写操作与安全事件" flush
      actions={<Link to="/audit" className={buttonClass({ size: "sm", variant: "ghost" })}>全部<Icon name="chev-r" size="sm" /></Link>}>
      {rows.length ? (
        <Timeline items={rows.map((a) => ({
          key: a.id,
          tone: a.ok ? "ok" : "danger",
          title: <><span className={s.tlType}>{a.type}</span> · {a.message || (a.ok ? "成功" : "失败")}</>,
          sub: <span className="mono">{actorLabel(a)} · {sourceLabel(a.source)} · {a.target}</span>,
          time: format.relative(a.timeMs),
        }))} />
      ) : <div className={s.emptyLine}>{audit.isPending ? "加载中…" : audit.error ? "审计加载失败" : "还没有审计记录"}</div>}
    </Card>
  );
}

/** 告警日志：仅 WARN / ERROR，实时，最新的在上 */
export function AlertLogs({ d, onOpen }: { d: OverviewDto | undefined; onOpen: (row: LogRow) => void }) {
  const { rows } = useLogStream({ recentLimit: 500 });
  const alerts: LogRow[] = [];
  for (let i = rows.length - 1; i >= 0 && alerts.length < 8; i--) if (isAlert(rows[i])) alerts.push(rows[i]);
  return (
    <Card title="告警日志" icon="alert" flush
      sub={d ? `仅 WARN / ERROR · 实时 · 近 1 小时 WARN ${d.logs.warn1h} 条、ERROR ${d.logs.error1h} 条` : "仅 WARN / ERROR · 实时"}
      actions={<Link to="/logs" search={{ level: "alert" }} className={buttonClass({ size: "sm", variant: "ghost" })}>打开日志<Icon name="chev-r" size="sm" /></Link>}>
      <LogView compact className={s.alertLogs} aria-label="告警日志">
        {alerts.length ? alerts.map((l) => <LogLine key={l.seq} time={l.time} level={l.level} logger={l.logger} message={l.message} onPress={() => onOpen(l)} />)
          : <div className={s.emptyLine}>最近没有告警</div>}
      </LogView>
    </Card>
  );
}
