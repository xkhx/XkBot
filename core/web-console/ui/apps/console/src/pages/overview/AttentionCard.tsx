import { useEffect, useRef, useState } from "react";
import { useRouter } from "@tanstack/react-router";
import { useMutation } from "@tanstack/react-query";
import { Button, Card, Icon, Skeleton, cx, format } from "@xkbot/ui";
import { api, m, qk } from "@/api";
import { useRole } from "@/auth/roles";
import type { OverviewCheck } from "@/api/types";
import { actionKey, actionNeedsAdmin, attentionIcon, resolveAction, SEVERITY_LABEL, sortAttention, type Attention, type MutateKind } from "./attention";
import s from "./Overview.module.css";

/** 写操作成功后，按钮保持「处理中」直到该条目从列表消失（等 bot.state / plugin.state 事件），最多 15 秒 */
const HOLD_MS = 15_000;

function useAttentionActions(items: Attention[]) {
  const reconnect = useMutation({ ...m.botReconnect() });
  const load = useMutation({ ...m.pluginLoad() });
  const reload = useMutation({ ...m.pluginReload() });
  const ack = useMutation({
    mutationFn: api.overview.ackSecurity,
    meta: { invalidates: [qk.overview.all], success: () => ({ title: "已标记为知道了", desc: "出现新的安全事件时会再次提醒" }), errorTitle: "操作失败" },
  });
  const [working, setWorking] = useState<Record<string, number>>({});
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  // 条目消失或超时后清掉「处理中」
  const ids = items.map((i) => i.id).join("\u0000");
  useEffect(() => {
    const alive = new Set(items.map((i) => i.id));
    setWorking((w) => {
      const now = Date.now();
      const next = Object.fromEntries(Object.entries(w).filter(([k, t]) => alive.has(k.split("|")[0]) && now - t < HOLD_MS));
      return Object.keys(next).length === Object.keys(w).length ? w : next;
    });
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setWorking((w) => Object.fromEntries(Object.entries(w).filter(([, t]) => Date.now() - t < HOLD_MS))), HOLD_MS + 50);
    return () => { if (timer.current) clearTimeout(timer.current); };
  }, [ids]); // items 引用每次轮询都会变，只在条目增减时重算

  const run = async (key: string, kind: MutateKind, target?: string) => {
    setWorking((w) => ({ ...w, [key]: Date.now() }));
    try {
      if (kind === "bot.reconnect") await reconnect.mutateAsync(target!);
      else if (kind === "plugin.load") await load.mutateAsync(target!);
      else if (kind === "plugin.reload") await reload.mutateAsync(target!);
      else await ack.mutateAsync();
    } catch {
      // 失败通知由 MutationCache 统一弹出；恢复按钮
      setWorking((w) => { const n = { ...w }; delete n[key]; return n; });
    }
  };
  return { working, run };
}

export function AttentionCard({ items: raw, checks, loading, onOpenChecks }: { items: Attention[]; checks: OverviewCheck[]; loading: boolean; onOpenChecks: () => void }) {
  const router = useRouter();
  const { isAdmin } = useRole();
  const items = sortAttention(raw);
  const { working, run } = useAttentionActions(items);
  const triggered = checks.filter((c) => c.triggered).length;

  return (
    <Card
      title="待处理"
      icon="alert"
      sub={loading ? "正在检查…" : items.length ? `${items.length} 项需要关注 · 按严重程度排序` : "所有检查项均正常"}
      actions={<Button size="sm" variant="ghost" icon="sliders" onPress={onOpenChecks}>检查规则 {checks.length || ""} 条</Button>}
      flush
    >
      {loading ? (
        <div className={s.attn}><Skeleton width={30} height={30} radius={9} /><div className={s.attnTxt}><Skeleton width="45%" /><div style={{ height: 6 }} /><Skeleton width="70%" /></div></div>
      ) : items.length ? (
        <div role="list" aria-label="待处理项">
          {items.map((it) => (
            <div key={it.id} role="listitem" className={cx(s.attn, s[it.severity])}>
              <span className={s.attnIc} aria-hidden><Icon name={attentionIcon(it.rule)} /></span>
              <div className={s.attnTxt}>
                <div className={s.attnTitle}><span className="sr-only">{SEVERITY_LABEL[it.severity] ?? ""}：</span>{it.title}</div>
                {(it.detail || it.at) && <div className={s.attnSub}>{[it.detail, it.at ? format.relative(it.at) : ""].filter(Boolean).join(" · ")}</div>}
              </div>
              <div className={s.attnActs}>
                {it.actions.map((a, i) => {
                  const r = resolveAction(a);
                  if (r.type === "unsupported" || (actionNeedsAdmin(r) && !isAdmin)) return null;
                  const key = actionKey(it, a);
                  return (
                    <Button
                      key={`${key}#${i}`}
                      size="sm"
                      variant={a.primary ? "primary" : "default"}
                      loading={key in working}
                      onPress={() => {
                        if (r.type === "navigate") void router.navigate({ to: r.to, search: r.search } as never);
                        else void run(key, r.kind, r.target);
                      }}
                    >
                      {a.label}
                    </Button>
                  );
                })}
              </div>
            </div>
          ))}
        </div>
      ) : (
        <div className={s.ok}>
          <Icon name="check" size="lg" />
          <div>
            <div className={s.okTitle}>一切正常</div>
            <div className={s.okSub}>{triggered ? `没有需要处理的事项 · ${triggered} 项检查已触发但无需操作` : `${checks.length} 项检查全部通过`}</div>
          </div>
        </div>
      )}
    </Card>
  );
}
