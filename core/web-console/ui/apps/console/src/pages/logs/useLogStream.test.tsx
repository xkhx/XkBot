import { StrictMode, createElement, type ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, renderHook, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { LogEvent } from "@/api/types";

// 截获 /ws/logs 的 onMessage，测试里手动推消息
const socket = vi.hoisted(() => ({ onMessage: null as null | ((d: unknown) => void), enabled: false }));
vi.mock("@/realtime/socket", () => ({
  useSocket: (o: { onMessage?: (d: unknown) => void; enabled?: boolean }) => {
    socket.onMessage = o.onMessage ?? null;
    socket.enabled = !!o.enabled;
    return { state: o.enabled ? "open" : "idle", socket: null };
  },
}));

import { useLogStream } from "./useLogStream";

const ev = (i: number, level = "INFO"): LogEvent => ({ time: `10:00:${String(i).padStart(2, "0")}.000`, level, logger: "Test", message: `m${i}`, thread: "t" });

function wrapper({ children }: { children: ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return createElement(StrictMode, null, createElement(QueryClientProvider, { client }, children));
}

describe("useLogStream（StrictMode）", () => {
  beforeEach(() => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify([ev(1), ev(2)]), { status: 200, headers: { "Content-Type": "application/json" } })));
    vi.stubGlobal("requestAnimationFrame", (cb: FrameRequestCallback) => setTimeout(() => cb(0), 0) as unknown as number);
    vi.stubGlobal("cancelAnimationFrame", (h: number) => clearTimeout(h));
  });
  afterEach(() => vi.unstubAllGlobals());

  it("回放 + 实时推送都会进入缓冲，并去重", async () => {
    const { result } = renderHook(() => useLogStream(), { wrapper });
    await waitFor(() => expect(result.current.rows).toHaveLength(2));
    expect(socket.enabled).toBe(true);
    // WS 连接时的回放与 REST 回放重叠，再加一条新的
    act(() => { socket.onMessage?.(ev(1)); socket.onMessage?.(ev(2)); socket.onMessage?.(ev(3, "WARN")); });
    await waitFor(() => expect(result.current.rows.map((r) => r.message)).toEqual(["m1", "m2", "m3"]));
    act(() => socket.onMessage?.(ev(4)));
    await waitFor(() => expect(result.current.rows).toHaveLength(4));
  });

  it("暂停时累积，继续时一次补齐；清空视图后回放不会带回旧行", async () => {
    const { result, rerender } = renderHook(({ paused }) => useLogStream({ paused }), { wrapper, initialProps: { paused: false } });
    await waitFor(() => expect(result.current.rows).toHaveLength(2));
    rerender({ paused: true });
    act(() => { socket.onMessage?.(ev(5)); socket.onMessage?.(ev(6)); });
    await waitFor(() => expect(result.current.queued).toBe(2));
    expect(result.current.rows).toHaveLength(2);
    rerender({ paused: false });
    await waitFor(() => expect(result.current.rows).toHaveLength(4));
    act(() => result.current.clear());
    act(() => { socket.onMessage?.(ev(1)); socket.onMessage?.(ev(7)); });
    await waitFor(() => expect(result.current.rows.map((r) => r.message)).toEqual(["m7"]));
  });
});
