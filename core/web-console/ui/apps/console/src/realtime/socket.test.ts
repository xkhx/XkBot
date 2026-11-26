import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ReconnectingSocket } from "./socket";

/** 手动驱动的假 WebSocket：测试里调用 open() / closeWith(code) */
class FakeWs {
  readyState = 0;
  onopen: ((ev: unknown) => void) | null = null;
  onclose: ((ev: { code: number; reason: string }) => void) | null = null;
  onerror: ((ev: unknown) => void) | null = null;
  onmessage: ((ev: { data: unknown }) => void) | null = null;
  open() { this.readyState = 1; this.onopen?.({}); }
  closeWith(code: number, reason = "") { this.readyState = 3; this.onclose?.({ code, reason }); }
  close() { this.readyState = 3; }
}

describe("ReconnectingSocket · 1008", () => {
  let sockets: FakeWs[];
  const createSocket = vi.fn((_url: string) => {
    const ws = new FakeWs();
    sockets.push(ws);
    return ws as unknown as WebSocket;
  });

  beforeEach(() => {
    vi.useFakeTimers();
    sockets = [];
    createSocket.mockClear();
  });
  afterEach(() => vi.useRealTimers());

  it("收到 1008 默认不再重连，停在 closed 并通知 onPolicyClose", () => {
    const onPolicyClose = vi.fn();
    const s = new ReconnectingSocket({ path: "/ws/events", createSocket, onPolicyClose, backoff: { minMs: 10, maxMs: 10, jitter: 0 } });
    s.connect();
    sockets[0].open();
    sockets[0].closeWith(1008, "unauthorized");

    vi.advanceTimersByTime(60_000);
    expect(createSocket).toHaveBeenCalledTimes(1);
    expect(s.state).toBe("closed");
    expect(s.policyClosed).toBe(true);
    expect(s.nextRetryAt).toBeNull();
    expect(onPolicyClose).toHaveBeenCalledWith("unauthorized");
  });

  it("被拒绝后 retryNow 能重新连接", () => {
    const s = new ReconnectingSocket({ path: "/ws/logs", createSocket });
    s.connect();
    sockets[0].closeWith(1008);
    expect(createSocket).toHaveBeenCalledTimes(1);

    s.retryNow();
    expect(createSocket).toHaveBeenCalledTimes(2);
    expect(s.policyClosed).toBe(false);
    sockets[1].open();
    expect(s.state).toBe("open");
  });

  it("retryOnPolicyClose = true 时保持旧行为按退避重连", () => {
    const s = new ReconnectingSocket({ path: "/ws/logs", createSocket, retryOnPolicyClose: true, backoff: { minMs: 10, maxMs: 10, jitter: 0 } });
    s.connect();
    sockets[0].closeWith(1008);
    vi.advanceTimersByTime(20);
    expect(createSocket).toHaveBeenCalledTimes(2);
  });

  it("其他关闭码仍按退避重连；主动 close 后 retryNow 不会重连", () => {
    const s = new ReconnectingSocket({ path: "/ws/logs", createSocket, backoff: { minMs: 10, maxMs: 10, jitter: 0 } });
    s.connect();
    sockets[0].closeWith(1006);
    vi.advanceTimersByTime(20);
    expect(createSocket).toHaveBeenCalledTimes(2);

    s.close();
    s.retryNow();
    vi.advanceTimersByTime(60_000);
    expect(createSocket).toHaveBeenCalledTimes(2);
  });
});