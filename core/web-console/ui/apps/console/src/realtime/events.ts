/**
 * 统一事件通道 /ws/events（契约 §3）。整个应用只有一条连接（登录后由 AppShell 启动，登出时断开）。
 *
 *   useEvent("plugin.state", (data, frame) => …)          // 已知主题有类型
 *   useEvent("plugin.signin.*", (data) => …)               // * 只能在末段
 *   useEventStreamState()                                   // "open" | "reconnecting" | …（状态栏指示）
 *
 * 断线重连后会让所有活跃 Query 失效（期间可能漏掉事件）。主题 → Query 失效映射见 invalidation.ts。
 */
import { useEffect, useRef, useSyncExternalStore } from "react";
import type { EventFrame, EventPayloads, KnownTopic } from "@/api/types";
import { ReconnectingSocket, type SocketState } from "./socket";

/** 主题匹配：pattern 末段可为 *（匹配一个或多个后续段），"*" 匹配全部 */
export function topicMatches(pattern: string, topic: string): boolean {
  if (pattern === "*" || pattern === topic) return true;
  if (pattern.endsWith(".*")) return topic.startsWith(pattern.slice(0, -1));
  return false;
}

type Handler = (data: unknown, frame: EventFrame) => void;

class EventStream {
  private socket: ReconnectingSocket | null = null;
  private handlers = new Map<string, Set<Handler>>();
  private stateSubs = new Set<() => void>();
  private reconnectSubs = new Set<() => void>();
  private policySubs = new Set<() => void>();
  /** 最近一条帧（状态栏显示） */
  last: EventFrame | null = null;
  state: SocketState = "idle";

  start() {
    if (this.socket) return;
    const s = new ReconnectingSocket({
      path: "/ws/events",
      onMessage: (d) => this.dispatch(d),
      onOpen: ({ reconnected }) => { if (reconnected) this.reconnectSubs.forEach((f) => f()); },
      onPolicyClose: () => this.policySubs.forEach((f) => f()),
      backoff: { minMs: 1000, maxMs: 30_000 },
    });
    s.subscribe(() => { this.state = s.state; this.stateSubs.forEach((f) => f()); });
    this.socket = s;
    s.connect();
  }

  stop() {
    this.socket?.close();
    this.socket = null;
    this.state = "idle";
    this.last = null;
    this.stateSubs.forEach((f) => f());
  }

  retryNow() { this.socket?.retryNow(); }
  get nextRetryAt() { return this.socket?.nextRetryAt ?? null; }
  /** 被服务端以 1008 拒绝后停下，不会自动重连 */
  get rejected() { return !!this.socket?.policyClosed; }

  on(pattern: string, fn: Handler): () => void {
    let set = this.handlers.get(pattern);
    if (!set) this.handlers.set(pattern, (set = new Set()));
    set.add(fn);
    return () => { set!.delete(fn); if (!set!.size) this.handlers.delete(pattern); };
  }
  onState(fn: () => void) { this.stateSubs.add(fn); return () => { this.stateSubs.delete(fn); }; }
  onReconnect(fn: () => void) { this.reconnectSubs.add(fn); return () => { this.reconnectSubs.delete(fn); }; }
  onPolicyClose(fn: () => void) { this.policySubs.add(fn); return () => { this.policySubs.delete(fn); }; }

  /** 本地派发（测试、mock） */
  dispatch(raw: unknown) {
    if (!raw || typeof raw !== "object" || typeof (raw as EventFrame).topic !== "string") return;
    const frame = raw as EventFrame;
    this.last = frame;
    for (const [pattern, set] of this.handlers) {
      if (!topicMatches(pattern, frame.topic)) continue;
      for (const fn of set) {
        try { fn(frame.data, frame); } catch (e) { console.error(`[events] ${frame.topic} 处理失败`, e); }
      }
    }
    this.stateSubs.forEach((f) => f());
  }
}

export const eventStream = new EventStream();

type DataOf<P extends string> = P extends KnownTopic ? EventPayloads[P] : unknown;

/** 订阅事件主题；回调总是最新的，组件卸载自动退订 */
export function useEvent<P extends string>(pattern: P, fn: (data: DataOf<P>, frame: EventFrame<DataOf<P>>) => void, enabled = true) {
  const ref = useRef(fn);
  ref.current = fn;
  useEffect(() => {
    if (!enabled) return;
    return eventStream.on(pattern, (d, f) => ref.current(d as DataOf<P>, f as EventFrame<DataOf<P>>));
  }, [pattern, enabled]);
}

export function useEventStreamState(): SocketState {
  return useSyncExternalStore((f) => eventStream.onState(f), () => eventStream.state, () => eventStream.state);
}

/** 最近一帧事件（每来一帧刷新） */
export function useLastEvent(): EventFrame | null {
  return useSyncExternalStore((f) => eventStream.onState(f), () => eventStream.last, () => eventStream.last);
}
