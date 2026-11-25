import { describe, expect, it } from "vitest";
import type { AttentionAction } from "@/api/types";
import { actionKey, actionNeedsAdmin, attentionIcon, parseInternalPath, resolveAction, sortAttention, type Attention } from "./attention";
import { accessChain, clientIpSource } from "./sections";

const item = (id: string, severity: Attention["severity"], at?: number): Attention => ({ id, rule: id, severity, title: id, detail: "", actions: [], at });

describe("待处理排序", () => {
  it("danger → warn → info，同级按 at 倒序", () => {
    const out = sortAttention([item("i1", "info", 5), item("w-old", "warn", 1), item("d", "danger", 2), item("w-new", "warn", 9)]);
    expect(out.map((x) => x.id)).toEqual(["d", "w-new", "w-old", "i1"]);
  });
  it("没有 at 时保持服务端顺序（稳定排序）", () => {
    const out = sortAttention([item("w1", "warn"), item("w2", "warn"), item("d1", "danger"), item("w3", "warn")]);
    expect(out.map((x) => x.id)).toEqual(["d1", "w1", "w2", "w3"]);
  });
  it("未知严重程度排最后，不修改原数组", () => {
    const src = [item("x", "bogus" as never), item("i", "info")];
    const out = sortAttention(src);
    expect(out.map((x) => x.id)).toEqual(["i", "x"]);
    expect(src.map((x) => x.id)).toEqual(["x", "i"]);
  });
});

describe("处理按钮映射", () => {
  const act = (a: Partial<AttentionAction> & Pick<AttentionAction, "kind">): AttentionAction => ({ label: "x", ...a });

  it("navigate：拆出路径与查询参数", () => {
    expect(resolveAction(act({ kind: "navigate", to: "/logs?logger=OneBot" }))).toEqual({ type: "navigate", to: "/logs", search: { logger: "OneBot" } });
    expect(resolveAction(act({ kind: "navigate", to: "/plugins?id=gacha" }))).toEqual({ type: "navigate", to: "/plugins", search: { id: "gacha" } });
    expect(resolveAction(act({ kind: "navigate", to: "/audit?filter=security" }))).toEqual({ type: "navigate", to: "/audit", search: { filter: "security" } });
    expect(resolveAction(act({ kind: "navigate", to: "/bots/requests" }))).toEqual({ type: "navigate", to: "/bots/requests", search: {} });
  });
  it("navigate：拒绝站外与缺失的 to", () => {
    for (const to of ["https://evil.example", "//evil.example/x", "/\\evil.example", "logs", "", undefined]) {
      expect(resolveAction(act({ kind: "navigate", to }))).toEqual({ type: "unsupported" });
    }
    expect(parseInternalPath("/a/../b?x=1")).toEqual({ to: "/b", search: { x: "1" } });
  });
  it("写操作：带 target；缺 target（后端不适用时不输出）则不渲染", () => {
    expect(resolveAction(act({ kind: "bot.reconnect", target: "forward:ws://10.0.0.12:3001" }))).toEqual({ type: "mutate", kind: "bot.reconnect", target: "forward:ws://10.0.0.12:3001" });
    expect(resolveAction(act({ kind: "plugin.load", target: "gacha" }))).toEqual({ type: "mutate", kind: "plugin.load", target: "gacha" });
    expect(resolveAction(act({ kind: "plugin.reload", target: "signin" }))).toEqual({ type: "mutate", kind: "plugin.reload", target: "signin" });
    expect(resolveAction(act({ kind: "plugin.load" }))).toEqual({ type: "unsupported" });
    expect(resolveAction(act({ kind: "bot.reconnect" }))).toEqual({ type: "unsupported" });
    expect(resolveAction(act({ kind: "security.ack" }))).toEqual({ type: "mutate", kind: "security.ack" });
    expect(resolveAction(act({ kind: "something.new" as never }))).toEqual({ type: "unsupported" });
  });
  it("只读账号只保留跳转按钮", () => {
    expect(actionNeedsAdmin(resolveAction(act({ kind: "navigate", to: "/logs" })))).toBe(false);
    expect(actionNeedsAdmin(resolveAction(act({ kind: "security.ack" })))).toBe(true);
  });
  it("按钮键与图标", () => {
    expect(actionKey({ id: "bot:1" }, { kind: "bot.reconnect", target: "f" })).toBe("bot:1|bot.reconnect|f");
    expect(attentionIcon("bot")).toBe("bot");
    expect(attentionIcon("unknown")).toBe("alert");
  });
});

describe("运行环境", () => {
  const env = { publicUrl: "https://bot.example.com", listen: "127.0.0.1:8090", trustedProxies: ["127.0.0.1", "::1"], clientIpHeader: "X-Real-IP" } as never;
  it("访问链路与客户端 IP 来源", () => {
    expect(accessChain(env)).toBe("bot.example.com → 反向代理 → 127.0.0.1:8090");
    expect(clientIpSource(env)).toBe("X-Real-IP · 仅信任 127.0.0.1 / ::1");
    const direct = { publicUrl: "", listen: "0.0.0.0:8090", trustedProxies: [], clientIpHeader: "" } as never;
    expect(accessChain(direct)).toBe("直接访问 0.0.0.0:8090");
    expect(clientIpSource(direct)).toBe("直连对端地址（未配置可信代理）");
  });
  it("访问链路优先读取后端 proxyChain", () => {
    const withChain = { publicUrl: "https://bot.example.com", listen: "127.0.0.1:8090", trustedProxies: ["127.0.0.1"], clientIpHeader: "",
      proxyChain: ["bot.example.com", "反向代理（127.0.0.1）", "127.0.0.1:8090"] } as never;
    expect(accessChain(withChain)).toBe("bot.example.com → 反向代理（127.0.0.1） → 127.0.0.1:8090");
    expect(accessChain({ publicUrl: "", listen: "0.0.0.0:8090", trustedProxies: [], clientIpHeader: "", proxyChain: ["0.0.0.0:8090"] } as never)).toBe("直接访问 0.0.0.0:8090");
  });
});
