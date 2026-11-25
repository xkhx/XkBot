/**
 * 登出 / 强制下线时的客户端顺序：先跳转、外壳卸载后再清缓存。
 *
 * 顺序反了（先 clear）会让仍挂载的查询各自重新请求一次，带着已吊销的会话就是一批 401。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const state = vi.hoisted(() => ({ calls: [] as string[], frames: [] as FrameRequestCallback[] }));

vi.mock("@/api/endpoints", () => ({
  api: { auth: { logout: async () => { state.calls.push("logout"); } } },
}));
vi.mock("@/app/queryClient", () => ({
  queryClient: {
    cancelQueries: () => { state.calls.push("cancel"); },
    clear: () => { state.calls.push("clear"); },
  },
}));
vi.mock("@/realtime/events", () => ({
  eventStream: { stop: () => { state.calls.push("stop"); } },
}));

import { consumeJustLoggedOut, handleUnauthorized, logout, setLoginNavigator } from "./session";

const flushFrames = () => {
  const pending = state.frames.splice(0);
  pending.forEach((cb) => cb(0));
};

describe("登出", () => {
  beforeEach(() => {
    state.calls.length = 0;
    state.frames.length = 0;
    consumeJustLoggedOut(); // 标记是模块级状态，跨用例先清掉
    vi.stubGlobal("requestAnimationFrame", (cb: FrameRequestCallback) => {
      state.frames.push(cb);
      return state.frames.length;
    });
    setLoginNavigator((next) => { state.calls.push(`navigate:${next ?? ""}`); });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it("先停流 + 跳转，帧回调里才清缓存", async () => {
    await logout();

    expect(state.calls).toEqual(["logout", "stop", "cancel", "navigate:"]);
    expect(state.calls).not.toContain("clear");

    flushFrames();
    expect(state.calls.at(-1)).toBe("clear");
  });

  it("置上「刚登出」标记，登录页据此跳过 me 探测", async () => {
    expect(consumeJustLoggedOut()).toBe(false);
    await logout();
    expect(consumeJustLoggedOut()).toBe(true);
    // 只生效一次：后续手动刷新登录页照常探测
    expect(consumeJustLoggedOut()).toBe(false);
  });
});

describe("强制下线", () => {
  beforeEach(() => {
    state.calls.length = 0;
    state.frames.length = 0;
    consumeJustLoggedOut();
    vi.stubGlobal("requestAnimationFrame", (cb: FrameRequestCallback) => {
      state.frames.push(cb);
      return state.frames.length;
    });
    setLoginNavigator((next) => { state.calls.push(`navigate:${next ?? ""}`); });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
    history.pushState({}, "", "/");
  });

  it("已经在登录页时不做事（避免循环跳转）", () => {
    history.pushState({}, "", "/login");
    handleUnauthorized();
    expect(state.calls).toEqual([]);
  });

  it("带上原路径跳转，缓存留到帧回调再清", () => {
    history.pushState({}, "", "/overview?tab=1");
    handleUnauthorized();

    expect(state.calls).toEqual(["stop", "cancel", "navigate:/overview?tab=1"]);
    expect(consumeJustLoggedOut()).toBe(true);

    flushFrames();
    expect(state.calls.at(-1)).toBe("clear");
  });
});
