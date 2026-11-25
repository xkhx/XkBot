import { useEffect, useRef, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Grid, Icon, IconButton, PageHeader, Progress, Search, Skeleton, confirm, cx, format } from "@xkbot/ui";
import { api, q, qk } from "@/api";
import { RequireRole } from "@/auth/roles";
import { describeKey, remainAt, remainRatio, ruleView, SCOPE_LABEL, STRATEGY_LABEL, type CooldownRuleView } from "./model";
import s from "./Cooldowns.module.css";

const route = getRouteApi("/_app/cooldowns");
const MAX_ROWS = 50;

function useNow(ms = 1000) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => { const t = setInterval(() => setNow(Date.now()), ms); return () => clearInterval(t); }, [ms]);
  return now;
}

const invalidates = [qk.cooldowns.all];

export function CooldownsPage() {
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const rules = useQuery({ ...q.cooldowns(), refetchInterval: 15_000 });
  const config = useQuery(q.config()).data;
  const now = useNow();

  const resetAll = useMutation({ mutationFn: api.cooldowns.resetAll, meta: { invalidates, success: "已清空全部冷却", errorTitle: "重置失败", silentError: true } });
  const resetRule = useMutation({ mutationFn: api.cooldowns.resetRule, meta: { invalidates, success: "已重置规则", errorTitle: "重置失败", silentError: true } });
  const resetEntry = useMutation({ mutationFn: api.cooldowns.resetEntry, meta: { invalidates, success: "已重置冷却桶", errorTitle: "重置失败" } });

  const views = (rules.data ?? []).map((r) => ruleView(r, config));
  const qs = (search.q ?? "").trim().toLowerCase();
  const shown = views.filter((r) => !qs || r.name.toLowerCase().includes(qs) || r.plugin?.toLowerCase().includes(qs) || r.activeEntries.some((e) => e.keyEncoded.toLowerCase().includes(qs)));
  const active = views.reduce((a, r) => a + r.activeEntries.length, 0);

  const onResetAll = () =>
    void confirm({
      title: "重置全部冷却",
      body: `所有用户与群的冷却（当前 ${active} 个活跃桶）将立即清空，可能导致短时间内命令刷屏。`,
      danger: true,
      typeToConfirm: "reset-all",
      okText: "全部重置",
      onConfirm: () => resetAll.mutateAsync(),
    });

  return (
    <>
      <PageHeader
        title="冷却"
        description="活跃冷却桶实时倒计时。重置会让对应用户 / 群立即可再次触发命令，请谨慎操作。"
        meta={rules.data && <><Badge outline>{views.length} 条规则</Badge><Badge outline>{active} 个活跃桶</Badge></>}
        actions={<RequireRole min="admin"><Button variant="danger" icon="refresh" onPress={onResetAll} isDisabled={!active}>全部重置</Button></RequireRole>}
      />
      <div className={s.toolbar}>
        <Search value={search.q ?? ""} onChange={(v) => void navigate({ search: (p) => ({ ...p, q: v || undefined }), replace: true })} placeholder="搜索规则名、插件或键（u:10001）" aria-label="搜索冷却规则" />
        {rules.dataUpdatedAt > 0 && <span className={s.summary}>每 15 秒同步 · 上次 {format.clock(rules.dataUpdatedAt)}</span>}
      </div>

      {rules.isError ? (
        <Callout tone="danger" icon="alert" title="冷却数据加载失败" actions={<Button size="sm" onPress={() => void rules.refetch()}>重试</Button>}>{rules.error.message}</Callout>
      ) : rules.isPending ? (
        <Grid cols={2}>{[0, 1].map((i) => <Card key={i} title={<Skeleton width={140} />}><Skeleton width="100%" height={60} /></Card>)}</Grid>
      ) : shown.length === 0 ? (
        <Callout icon="info">{qs ? "没有匹配的冷却规则。" : "没有注册任何冷却规则。插件通过命令 DSL 的 cooldown {} 声明规则。"}</Callout>
      ) : (
        <Grid cols={2}>
          {shown.map((r) => (
            <RuleCard
              key={r.name}
              rule={r}
              now={now}
              fetchedAt={rules.dataUpdatedAt}
              highlight={search.rule === r.name}
              onResetRule={() => void confirm({
                title: "重置整条规则",
                body: <>清空 <code>{r.name}</code> 的全部 {r.activeEntries.length} 个活跃冷却桶？</>,
                danger: true,
                okText: "重置",
                onConfirm: () => resetRule.mutateAsync(r.name),
              })}
              onResetEntry={(keyEncoded) => resetEntry.mutate({ rule: r.name, keyEncoded })}
              pendingKey={resetEntry.isPending && resetEntry.variables?.rule === r.name ? resetEntry.variables.keyEncoded : null}
            />
          ))}
        </Grid>
      )}
    </>
  );
}

interface RuleCardProps {
  rule: CooldownRuleView;
  now: number;
  fetchedAt: number;
  highlight: boolean;
  onResetRule: () => void;
  onResetEntry: (key: string) => void;
  pendingKey: string | null;
}

function RuleCard({ rule: r, now, fetchedAt, highlight, onResetRule, onResetEntry, pendingKey }: RuleCardProps) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => { if (highlight) ref.current?.scrollIntoView({ block: "center" }); }, [highlight]);
  // 记住每个键第一次看到时的剩余（窗口未知时作为进度条分母）
  const initial = useRef(new Map<string, number>());
  for (const e of r.activeEntries) if (!initial.current.has(e.keyEncoded) || initial.current.get(e.keyEncoded)! < e.remainMillis) initial.current.set(e.keyEncoded, e.remainMillis);

  const sub = [
    r.scope && (SCOPE_LABEL[r.scope] ?? r.scope),
    r.strategy && (STRATEGY_LABEL[r.strategy] ?? r.strategy),
    r.window && `窗口 ${r.window}`,
    r.capacity != null && `容量 ${r.capacity}`,
    r.persistent && "持久化",
  ].filter(Boolean).join(" · ") || "规则参数未下发";

  const entries = [...r.activeEntries].sort((a, b) => a.remainMillis - b.remainMillis);
  const head = entries.slice(0, MAX_ROWS);

  return (
    <div ref={ref} style={{ minWidth: 0 }}>
    <Card
      className={cx(highlight && s.highlight)}
      title={<span className={s.title}>{r.name}</span>}
      sub={sub}
      flush
      actions={
        <div className={s.actions}>
          {r.plugin && <Badge tone="plugin">{r.plugin}</Badge>}
          {entries.length > 0 && <RequireRole min="admin"><Button size="sm" variant="ghost" onPress={onResetRule}>重置规则</Button></RequireRole>}
        </div>
      }
    >
      {entries.length === 0 ? (
        <div className={s.empty}><Icon name="check" />暂无活跃冷却桶</div>
      ) : (
        <div className={s.entries} role="list" aria-label={`${r.name} 活跃冷却桶`}>
          {head.map((e) => {
            const left = remainAt(e.remainMillis, fetchedAt, now);
            const ratio = remainRatio(left, r.windowMs, initial.current.get(e.keyEncoded) ?? e.remainMillis);
            const label = describeKey(e.keyEncoded);
            return (
              <div key={e.keyEncoded} role="listitem" className={cx(s.entry, !left && s.expired)}>
                <div className={s.key}>
                  <div className={s.keyMain}>{e.keyEncoded}</div>
                  {label !== e.keyEncoded && <div className={s.keySub}>{label}</div>}
                </div>
                <div className={s.bar}><Progress value={ratio} tone={ratio < 0.15 ? "ok" : "accent"} label={`${e.keyEncoded} 剩余`} /></div>
                <div className={s.left}>{left ? format.duration(left) : "已过期"}</div>
                <div>
                  <RequireRole min="admin">
                    <IconButton icon="x" size="sm" label={`重置 ${e.keyEncoded}`} onPress={() => onResetEntry(e.keyEncoded)} loading={pendingKey === e.keyEncoded} isDisabled={!left} />
                  </RequireRole>
                </div>
              </div>
            );
          })}
          {entries.length > MAX_ROWS && <div className={s.more}>还有 {entries.length - MAX_ROWS} 个活跃桶未显示（按剩余时间排序，只显示前 {MAX_ROWS} 个）</div>}
        </div>
      )}
    </Card>
    </div>
  );
}
