import { useEffect, useState, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { Icon, LogLevelText, Pulse, format } from "@xkbot/ui";
import { q } from "@/api/queries";
import type { AuditEntry, EventFrame } from "@/api/types";
import { eventStream, useEventStreamState, useLastEvent } from "@/realtime/events";
import s from "./Shell.module.css";

function useNow(intervalMs: number) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => { const id = setInterval(() => setNow(Date.now()), intervalMs); return () => clearInterval(id); }, [intervalMs]);
  return now;
}

/** 状态栏里一条事件的摘要 */
function describe(f: EventFrame): ReactNode {
  const d = f.data as Record<string, unknown> | null;
  switch (f.topic) {
    case "audit.appended": {
      const a = d as unknown as AuditEntry;
      return <><LogLevelText level={a.ok ? "INFO" : "WARN"} /> {a.type} · {a.message || a.target}</>;
    }
    case "plugin.state": return <><b>plugin.state</b> {String(d?.id)} → {String(d?.state)}</>;
    case "bot.state": return <><b>bot.state</b> {String(d?.selfId)} {d?.connected ? "已连接" : "已断开"}</>;
    case "ui.manifest.changed": return <><b>ui.manifest.changed</b> rev {String(d?.rev)}</>;
    case "requests.changed": return <><b>requests.changed</b> 待处理 {String(d?.pending)}</>;
    default: return <><b>{f.topic}</b></>;
  }
}

export function StatusBar() {
  const state = useEventStreamState();
  const last = useLastEvent();
  const now = useNow(1000);
  const status = useQuery(q.status()).data;
  const manifest = useQuery(q.manifest()).data;
  const bots = status?.bots ?? [];
  const on = bots.filter((b) => b.connected).length;

  // 运行时长：以最近一次 status 的 uptime 为基准本地递增
  const [base, setBase] = useState<{ up: number; at: number } | null>(null);
  useEffect(() => { if (status) setBase({ up: status.uptimeMs, at: Date.now() }); }, [status]);
  const uptime = base ? base.up + (now - base.at) : null;

  const retryIn = eventStream.nextRetryAt ? Math.max(0, Math.ceil((eventStream.nextRetryAt - now) / 1000)) : null;
  const down = state === "reconnecting" || state === "closed";

  return (
    <footer className={s.statusbar} aria-label="运行状态" data-state={down ? "down" : "ok"}>
      <span className={s.seg} role="status" aria-live="polite">
        {state === "open" && <><Pulse size={6} />事件流已连接</>}
        {(state === "connecting" || state === "idle") && <><Pulse state="off" size={6} />事件流连接中…</>}
        {down && (
          <>
            <Pulse state="warn" size={6} />
            <span className={s.warnText}>
              {eventStream.rejected ? "事件流连接被拒绝" : `事件流已断开${retryIn != null ? `，${retryIn} 秒后重连` : ""}`}
            </span>
            <button type="button" className={s.segBtn} onClick={() => eventStream.retryNow()}>{eventStream.rejected ? "重试" : "立即重连"}</button>
          </>
        )}
      </span>
      <span className={s.seg}><Icon name="bot" />Bot {on}/{bots.length} 在线</span>
      <span className={`${s.seg} ${s.hideM}`}><Icon name="clock" />{uptime != null ? `已运行 ${format.uptime(uptime)}` : "—"}</span>
      <span className={`${s.seg} ${s.hideM}`}>manifest rev {manifest?.rev ?? 0}</span>
      <span className={`${s.ticker} ${s.hideM}`}>{last ? describe(last) : ""}</span>
      <span className={s.seg} style={{ marginLeft: "auto" }}>{status ? `v${status.version}` : ""}</span>
    </footer>
  );
}
