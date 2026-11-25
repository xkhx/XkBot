/**
 * Tier 2 · IFRAME 隔离：<iframe sandbox="allow-scripts" src="/plugin-frame.html?entry=…">。
 * 无 allow-same-origin → iframe 的 origin 是 "null"：插件脚本读不到宿主的 localStorage 与 Cookie，
 * 也不能直接请求带鉴权的接口；全部请求经 postMessage 交给宿主代发（只限本插件命名空间）。
 * 只有子路径变化时不重建 iframe，只发 route 消息（frame 内调用 onRoute）。
 */
import { useEffect, useRef, useState } from "react";
import { Spinner } from "@xkbot/ui";
import { errorMessage } from "@/api/client";
import { FRAME_SOURCE, HOST_SOURCE, frameSrc, isFrameMessage, readTokenVars } from "./protocol";
import { PluginErrorCard } from "./PluginErrorCard";
import { MOUNT_TIMEOUT_MS, retryUrl } from "./ShadowHost";
import { dispatchFrameOp, type HostServices } from "./services";
import s from "./tier2.module.css";

export interface IframeHostProps {
  services: HostServices;
  entry: string;
  subpath: string;
  timeoutMs?: number;
  onViewLogs?: () => void;
}

type Phase = { phase: "loading" } | { phase: "ready" } | { phase: "error"; message: string };
const clampH = (h: unknown) => Math.min(Math.max(Math.ceil(Number(h) || 0), 160), 20_000);

export function IframeHost({ services, entry, subpath, timeoutMs = MOUNT_TIMEOUT_MS, onViewLogs }: IframeHostProps) {
  const frame = useRef<HTMLIFrameElement>(null);
  const [state, setState] = useState<Phase>({ phase: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [height, setHeight] = useState(480);
  const subRef = useRef(subpath);
  subRef.current = subpath;
  const notified = useRef(subpath);
  const url = retryUrl(entry, attempt);
  const pid = services.pluginId;

  useEffect(() => {
    let alive = true;
    const win = () => frame.current?.contentWindow ?? null;
    const post = (msg: Record<string, unknown>) => {
      try { win()?.postMessage({ ...msg, source: HOST_SOURCE, plugin: pid }, "*"); }
      catch (e) { console.error(`[plugin ${pid}] postMessage 失败`, e); }
    };
    const reply = (id: unknown, ok: boolean, value: unknown) => post(ok ? { type: "res", id, ok, value } : { type: "res", id, ok, error: String(value) });
    const subs = new Map<number, () => void>();
    setState({ phase: "loading" });
    const fail = (message: string) => { if (!alive) return; clearTimeout(timer); setState({ phase: "error", message }); };
    const timer = setTimeout(() => fail(`入口模块在 ${Math.round(timeoutMs / 100) / 10} 秒内未完成挂载（超时）`), timeoutMs);

    const onMessage = (e: MessageEvent) => {
      if (!alive || !win() || e.source !== win() || !isFrameMessage(e.data, pid)) return;
      const m = e.data;
      switch (m.type) {
        case "ready":
          notified.current = subRef.current;
          post({ type: "init", entry: url, info: { id: pid, version: services.version }, page: { id: services.pageId }, subpath: subRef.current,
            user: { ...services.user }, theme: services.theme(), vars: readTokenVars() });
          break;
        case "mounted": clearTimeout(timer); setState({ phase: "ready" }); break;
        case "error": fail(String(m.message ?? "未知错误").slice(0, 2000)); break;
        case "resize": setHeight(clampH(m.height)); break;
        case "req": {
          const op = String(m.op ?? ""), args = Array.isArray(m.args) ? m.args : [];
          if (op === "subscribe") {
            try {
              const sid = Number(args[1]);
              subs.get(sid)?.();
              subs.set(sid, services.subscribe(String(args[0] ?? ""), (payload) => post({ type: "event", sub: sid, payload })));
              reply(m.id, true, null);
            } catch (err) { reply(m.id, false, errorMessage(err)); }
            break;
          }
          if (op === "unsubscribe") { const sid = Number(args[0]); subs.get(sid)?.(); subs.delete(sid); reply(m.id, true, null); break; }
          dispatchFrameOp(services, op, args).then((v) => alive && reply(m.id, true, v), (err) => alive && reply(m.id, false, errorMessage(err)));
          break;
        }
      }
    };
    window.addEventListener("message", onMessage);
    const offTheme = services.onTheme(() => post({ type: "theme", theme: services.theme(), vars: readTokenVars() }));
    return () => {
      alive = false;
      clearTimeout(timer);
      window.removeEventListener("message", onMessage);
      offTheme();
      subs.forEach((f) => f());
    };
  }, [services, url, pid, timeoutMs]);

  useEffect(() => {
    if (state.phase !== "ready" || notified.current === subpath) return;
    notified.current = subpath;
    frame.current?.contentWindow?.postMessage({ source: HOST_SOURCE, plugin: pid, type: "route", subpath }, "*");
  }, [subpath, state.phase, pid]);

  if (state.phase === "error") {
    return <PluginErrorCard pluginId={pid} version={services.version} message={state.message} onRetry={() => setAttempt((a) => a + 1)} onViewLogs={onViewLogs} />;
  }
  return (
    <div className={s.frame} data-isolation="iframe" data-frame-source={FRAME_SOURCE}>
      {state.phase === "loading" && <div className={s.loading}><Spinner /><span>正在加载隔离页面 <code>{entry}</code></span></div>}
      <iframe
        key={url}
        ref={frame}
        className={s.iframe}
        title={`${pid} 插件页面（iframe 隔离）`}
        sandbox="allow-scripts"
        referrerPolicy="no-referrer"
        src={frameSrc(url, pid)}
        style={state.phase === "ready" ? { height } : { height: 1, position: "absolute", opacity: 0, pointerEvents: "none" }}
      />
    </div>
  );
}
