/**
 * 通用 WebSocket 工具：同源 URL、指数退避重连、状态订阅。
 * /ws/events（events.ts）与日志页的 /ws/logs 都用它：
 *
 *   const s = new ReconnectingSocket({ path: "/ws/logs", onMessage: (data) => … });
 *   s.connect(); … s.close();
 *
 * React 里用 useSocket（见下）。浏览器 WebSocket 握手自动携带同源 Cookie 与 Origin，鉴权不需要额外参数。
 */
import { useEffect, useRef, useState, useSyncExternalStore } from "react";

export type SocketState = "idle" | "connecting" | "open" | "reconnecting" | "closed";

export interface BackoffOptions { minMs?: number; maxMs?: number; factor?: number; jitter?: number }

/** 第 attempt 次重连的等待时间（attempt 从 0 开始）：min·factor^n，封顶 max，±jitter 抖动 */
export function backoffDelay(attempt: number, o: BackoffOptions = {}, rand: () => number = Math.random): number {
  const { minMs = 1000, maxMs = 30_000, factor = 2, jitter = 0.25 } = o;
  const base = Math.min(maxMs, minMs * factor ** attempt);
  const j = base * jitter * (rand() * 2 - 1);
  return Math.max(0, Math.round(Math.min(maxMs, base + j)));
}

/** 同源 ws(s):// URL */
export function wsUrl(path: string, query?: Record<string, string | undefined>): string {
  const proto = location.protocol === "https:" ? "wss:" : "ws:";
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(query ?? {})) if (v) qs.set(k, v);
  const s = qs.toString();
  return `${proto}//${location.host}${path}${s ? `?${s}` : ""}`;
}

export interface SocketOptions {
  path: string;
  query?: Record<string, string | undefined>;
  /** 已解析的 JSON（非 JSON 文本原样给出） */
  onMessage?: (data: unknown) => void;
  onOpen?: (info: { reconnected: boolean }) => void;
  /** 服务端以 1008（策略违规，通常是未登录 / Origin 不匹配）关闭时调用 */
  onPolicyClose?: (reason: string) => void;
  /**
   * 收到 1008 后是否继续按退避重连。默认 false：1008 说明鉴权或 Origin 不通过，重连只会一直被拒，
   * 此时停在 `closed`（[ReconnectingSocket.policyClosed] 为 true），等调用方处理后再 `retryNow()`。
   */
  retryOnPolicyClose?: boolean;
  backoff?: BackoffOptions;
  /** 测试注入 */
  createSocket?: (url: string) => WebSocket;
}

export class ReconnectingSocket {
  private ws: WebSocket | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private attempt = 0;
  private everOpened = false;
  private stopped = true;
  private listeners = new Set<() => void>();
  state: SocketState = "idle";
  /** 下次重连的时间戳（reconnecting 时） */
  nextRetryAt: number | null = null;
  lastError: string | null = null;
  /** 最近一次是被服务端以 1008 拒绝而停下（未主动 close）；重新连接后清除 */
  policyClosed = false;

  constructor(private readonly opts: SocketOptions) {}

  subscribe = (fn: () => void) => { this.listeners.add(fn); return () => { this.listeners.delete(fn); }; };
  private set(state: SocketState) { this.state = state; this.listeners.forEach((f) => f()); }

  connect() {
    if (!this.stopped) return;
    this.stopped = false;
    this.policyClosed = false;
    this.open();
  }

  /** 立即重连（跳过等待）；被 1008 拒绝停下后也可用它重新连接 */
  retryNow() {
    if (this.policyClosed) { this.policyClosed = false; this.attempt = 0; this.stopped = false; }
    if (this.stopped) return;
    if (this.timer) { clearTimeout(this.timer); this.timer = null; }
    if (this.state !== "open" && this.state !== "connecting") this.open();
  }

  close() {
    this.stopped = true;
    this.policyClosed = false;
    if (this.timer) { clearTimeout(this.timer); this.timer = null; }
    const ws = this.ws;
    this.ws = null;
    if (ws) {
      ws.onclose = null; ws.onerror = null; ws.onmessage = null;
      // 握手中直接 close() 会让浏览器报「closed before the connection is established」：等握手完成再关
      if (ws.readyState === 0) ws.onopen = () => { try { ws.close(1000); } catch { /* ignore */ } };
      else { ws.onopen = null; try { ws.close(1000); } catch { /* ignore */ } }
    }
    this.attempt = 0;
    this.everOpened = false;
    this.nextRetryAt = null;
    this.set("closed");
  }

  private open() {
    this.set(this.everOpened || this.attempt > 0 ? "reconnecting" : "connecting");
    this.nextRetryAt = null;
    let ws: WebSocket;
    try {
      const url = wsUrl(this.opts.path, this.opts.query);
      ws = this.opts.createSocket ? this.opts.createSocket(url) : new WebSocket(url);
    } catch (e) {
      this.lastError = String(e);
      this.schedule();
      return;
    }
    this.ws = ws;
    ws.onopen = () => {
      const reconnected = this.everOpened;
      this.everOpened = true;
      this.attempt = 0;
      this.lastError = null;
      this.set("open");
      this.opts.onOpen?.({ reconnected });
    };
    ws.onmessage = (ev) => {
      let data: unknown = ev.data;
      if (typeof ev.data === "string") { try { data = JSON.parse(ev.data); } catch { /* 文本帧 */ } }
      this.opts.onMessage?.(data);
    };
    ws.onclose = (ev) => {
      if (this.ws !== ws) return;
      this.ws = null;
      this.lastError = ev.reason || (ev.code !== 1000 ? `连接关闭（${ev.code}）` : null);
      if (ev.code === 1008 && !this.opts.retryOnPolicyClose && !this.stopped) {
        // 鉴权 / Origin 不通过：继续重连只会一直被拒，停下等调用方处理
        this.stopped = true;
        this.policyClosed = true;
        this.nextRetryAt = null;
        this.set("closed");
        this.opts.onPolicyClose?.(ev.reason);
        return;
      }
      if (ev.code === 1008) this.opts.onPolicyClose?.(ev.reason);
      if (!this.stopped) this.schedule();
    };
    ws.onerror = () => { /* onclose 随后触发 */ };
  }

  private schedule() {
    const delay = backoffDelay(this.attempt++, this.opts.backoff);
    this.nextRetryAt = Date.now() + delay;
    this.set("reconnecting");
    this.timer = setTimeout(() => { this.timer = null; if (!this.stopped) this.open(); }, delay);
  }
}

/** 订阅 socket 状态 */
export function useSocketState(s: ReconnectingSocket | null): SocketState {
  return useSyncExternalStore(
    (f) => (s ? s.subscribe(f) : () => {}),
    () => s?.state ?? "idle",
    () => s?.state ?? "idle",
  );
}

/**
 * 在组件生命周期内保持一个 WebSocket 连接。`onMessage` 总是调用最新的回调。
 * path / query / enabled 变化时重建连接。
 * 例：`const { state } = useSocket({ path: "/ws/logs", onMessage: (e) => push(e as LogEvent), enabled: !paused })`
 */
export function useSocket(opts: Omit<SocketOptions, "createSocket"> & { enabled?: boolean }) {
  const cb = useRef(opts);
  cb.current = opts;
  const [socket, setSocket] = useState<ReconnectingSocket | null>(null);
  const key = `${opts.path}?${JSON.stringify(opts.query ?? {})}`;
  const enabled = opts.enabled ?? true;
  useEffect(() => {
    const s = new ReconnectingSocket({
      path: cb.current.path,
      query: cb.current.query,
      backoff: cb.current.backoff,
      onMessage: (d) => cb.current.onMessage?.(d),
      onOpen: (i) => cb.current.onOpen?.(i),
      onPolicyClose: (r) => cb.current.onPolicyClose?.(r),
    });
    setSocket(s);
    if (enabled) s.connect();
    return () => s.close();
  }, [key, enabled]);
  const state = useSocketState(socket);
  /** 被服务端以 1008 拒绝后停下（不会自动重连） */
  const rejected = state === "closed" && !!socket?.policyClosed;
  return { state, socket, rejected, retry: () => socket?.retryNow() };
}
