import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { PageContext } from "@xkbot/plugin-sdk";

const toastSpy = vi.fn();
vi.mock("@xkbot/ui", async (orig) => ({ ...(await orig<typeof import("@xkbot/ui")>()), toast: (...a: unknown[]) => toastSpy(...a), confirm: vi.fn(async () => true) }));
const dataSpy = vi.fn(async () => ({ ok: 1 }));
const actionSpy = vi.fn(async () => ({ ok: true, message: "", data: null, refresh: [] }));
vi.mock("@/api/endpoints", () => ({ api: { ui: { data: (...a: unknown[]) => dataSpy(...(a as [])), action: (...a: unknown[]) => actionSpy(...(a as [])) } } }));

const { ShadowHost, retryUrl } = await import("./ShadowHost");
const { createHostServices, dispatchFrameOp } = await import("./services");
const { validateNavPath } = await import("../nav");

function services(go = vi.fn()) {
  return createHostServices({ pluginId: "wordbank", version: "1.8.0", pageId: "editor", user: { username: "mio", role: "admin" }, go });
}

describe("ShadowHost", () => {
  it("只有子路径变化时不重新挂载，只调用 onRoute；entry 变化时清理后重挂", async () => {
    const cleanup = vi.fn();
    const onRoute = vi.fn();
    let ctxSeen: PageContext | null = null;
    const mount = vi.fn((root: ShadowRoot | HTMLElement, ctx: PageContext) => {
      ctxSeen = ctx;
      const p = document.createElement("p");
      p.textContent = "plugin-ui";
      root.appendChild(p);
      return cleanup;
    });
    const loader = vi.fn(async () => ({ default: { mount, onRoute } }));
    const svc = services();
    const { rerender, container, unmount } = render(<ShadowHost services={svc} entry="/plugin-assets/wordbank/1.8.0/editor-a.js" subpath="" loader={loader} />);
    await waitFor(() => expect(mount).toHaveBeenCalledTimes(1));
    expect(mount.mock.calls[0][0]).toBeInstanceOf(ShadowRoot);
    const host = container.querySelector("[data-xkbot-plugin='wordbank']")!;
    expect(host.shadowRoot!.textContent).toContain("plugin-ui");
    // base.css 已注入 Shadow Root
    expect(host.shadowRoot!.adoptedStyleSheets.length + host.shadowRoot!.querySelectorAll("style").length).toBeGreaterThan(0);

    rerender(<ShadowHost services={svc} entry="/plugin-assets/wordbank/1.8.0/editor-a.js" subpath="entry/3" loader={loader} />);
    await waitFor(() => expect(onRoute).toHaveBeenCalledWith("entry/3"));
    expect(mount).toHaveBeenCalledTimes(1);
    expect(loader).toHaveBeenCalledTimes(1);
    expect(cleanup).not.toHaveBeenCalled();
    expect(ctxSeen!.route.subpath).toBe("entry/3");
    expect(container.querySelector("[data-xkbot-plugin='wordbank']")).toBe(host);

    rerender(<ShadowHost services={svc} entry="/plugin-assets/wordbank/1.8.1/editor-b.js" subpath="entry/3" loader={loader} />);
    await waitFor(() => expect(mount).toHaveBeenCalledTimes(2));
    expect(cleanup).toHaveBeenCalledTimes(1);
    unmount();
    expect(cleanup).toHaveBeenCalledTimes(2);
  });

  it("mount 超时显示错误卡片，重试换 URL 重新加载", async () => {
    const loader = vi.fn(async () => ({ default: { mount: () => new Promise(() => {}) } }));
    render(<ShadowHost services={services()} entry="/e.js" subpath="" loader={loader} timeoutMs={60} />);
    expect(await screen.findByText(/0\.1 秒内未完成挂载/)).toBeInTheDocument();
    expect(screen.getByText("wordbank v1.8.0")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /重试/ }));
    await waitFor(() => expect(loader).toHaveBeenLastCalledWith("/e.js?retry=1"));
  });

  it("mount 抛错 / 模块没有页面定义：错误卡片含错误信息，可查看插件日志", async () => {
    const onViewLogs = vi.fn();
    const { unmount } = render(<ShadowHost services={services()} entry="/e.js" subpath="" onViewLogs={onViewLogs}
      loader={async () => ({ default: { mount: () => { throw new Error("词库加载失败：boom"); } } })} />);
    expect(await screen.findByText("词库加载失败：boom")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /查看插件日志/ }));
    expect(onViewLogs).toHaveBeenCalled();
    unmount();
    render(<ShadowHost services={services()} entry="/e.js" subpath="" loader={async () => ({ foo: 1 })} />);
    expect(await screen.findByText(/没有导出页面定义/)).toBeInTheDocument();
  });

  it("重试 URL", () => {
    expect(retryUrl("/a.js", 0)).toBe("/a.js");
    expect(retryUrl("/a.js?v=1", 2)).toBe("/a.js?v=1&retry=2");
  });
});

describe("IframeHost 桥", () => {
  it("sandbox 只有 allow-scripts；init 的信封插件 id 不被载荷覆盖；只认来自本 iframe 的消息", async () => {
    const { IframeHost } = await import("./IframeHost");
    const { container } = render(<IframeHost services={services()} entry="/plugin-assets/wordbank/1.8.0/editor-a.js" subpath="entry/2" />);
    const frame = container.querySelector("iframe")!;
    expect(frame.getAttribute("sandbox")).toBe("allow-scripts");
    expect(frame.getAttribute("src")).toBe("/plugin-frame.html?entry=%2Fplugin-assets%2Fwordbank%2F1.8.0%2Feditor-a.js&plugin=wordbank");
    const win = frame.contentWindow!;
    const posted: Array<Record<string, unknown>> = [];
    win.postMessage = ((m: Record<string, unknown>) => { posted.push(m); }) as typeof win.postMessage;
    // 其他窗口冒充 → 忽略
    window.dispatchEvent(new MessageEvent("message", { data: { source: "xkbot-plugin-frame", plugin: "wordbank", type: "ready" }, source: window }));
    expect(posted).toHaveLength(0);
    window.dispatchEvent(new MessageEvent("message", { data: { source: "xkbot-plugin-frame", plugin: "wordbank", type: "ready" }, source: win }));
    expect(posted[0]).toMatchObject({ type: "init", source: "xkbot-plugin-host", plugin: "wordbank", entry: "/plugin-assets/wordbank/1.8.0/editor-a.js", subpath: "entry/2", info: { id: "wordbank", version: "1.8.0" } });
    // 请求代发：data → res
    window.dispatchEvent(new MessageEvent("message", { data: { source: "xkbot-plugin-frame", plugin: "wordbank", type: "req", id: 7, op: "data", args: ["entries"] }, source: win }));
    await waitFor(() => expect(posted.some((m) => m.type === "res" && m.id === 7 && m.ok === true && m.plugin === "wordbank")).toBe(true));
    // 越权：订阅其他插件 → res ok:false
    window.dispatchEvent(new MessageEvent("message", { data: { source: "xkbot-plugin-frame", plugin: "wordbank", type: "req", id: 8, op: "subscribe", args: ["plugin.signin.updated", 1] }, source: win }));
    await waitFor(() => expect(posted.some((m) => m.type === "res" && m.id === 8 && m.ok === false)).toBe(true));
  });
});

describe("宿主能力只限本插件", () => {
  it("数据源 / 动作名不能逃出命名空间", async () => {
    const svc = services();
    await dispatchFrameOp(svc, "data", ["entries", { q: 1 }]);
    expect(dataSpy).toHaveBeenLastCalledWith("wordbank", "entries", { q: "1" });
    await expect(dispatchFrameOp(svc, "data", ["../../accounts"])).rejects.toThrow(/不合法/);
    await expect(dispatchFrameOp(svc, "action", ["a/b"])).rejects.toThrow(/不合法/);
    await expect(dispatchFrameOp(svc, "fetch", ["/api/accounts"])).rejects.toThrow(/不支持/);
  });
  it("只能订阅 plugin.{id}.*（裸主题会被加上本插件前缀）", async () => {
    const { eventStream } = await import("@/realtime/events");
    const svc = services();
    const fn = vi.fn();
    const off = svc.subscribe("audit.appended", fn);
    const off2 = svc.subscribe("updated", fn);
    eventStream.dispatch({ topic: "audit.appended", ts: 0, data: { secret: 1 } });
    expect(fn).not.toHaveBeenCalled();
    eventStream.dispatch({ topic: "plugin.wordbank.updated", ts: 0, data: { id: 1 } });
    expect(fn).toHaveBeenCalledWith({ id: 1 });
    off(); off2();
    expect(() => svc.subscribe("plugin.wordbank.*", () => {})).not.toThrow();
    expect(() => svc.subscribe("plugin.signin.updated", () => {})).toThrow();
    expect(() => svc.subscribe("plugin.wordbank..x", () => {})).toThrow();
  });
  it("nav.open 经宿主校验；route.navigate 限本页子路径", () => {
    const go = vi.fn();
    const svc = services(go);
    svc.open("/logs?logger=Plugin.wordbank");
    expect(go).toHaveBeenLastCalledWith("/logs?logger=Plugin.wordbank");
    for (const bad of ["https://evil.example", "//evil.example", "javascript:alert(1)", "/api/accounts", "\\\\evil"]) svc.open(bad);
    expect(go).toHaveBeenCalledTimes(1);
    expect(toastSpy).toHaveBeenCalledWith("已拦截插件发起的跳转", expect.any(String), "warn");
    act(() => svc.navigate("entry/3"));
    expect(go).toHaveBeenLastCalledWith("/p/wordbank/editor/entry/3", undefined);
    svc.navigate("../../accounts");
    expect(go).toHaveBeenCalledTimes(2);
    expect(validateNavPath("/p/x/y")).toBe("/p/x/y");
  });
});
