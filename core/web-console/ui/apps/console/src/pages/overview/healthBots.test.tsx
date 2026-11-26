import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { OverviewBot, OverviewDto } from "@/api/types";
import { accountStats, connLabel } from "@/pages/bots/botMeta";
import { HealthCards } from "./sections";

const bot = (p: Partial<OverviewBot>): OverviewBot => ({
  selfId: 0, nickname: "", connected: true, sessionLabel: "", connectionType: "reverse", canReconnect: false,
  app: "", appVersion: "", protocolVersion: "", friendCount: 0, groupCount: 0,
  lastHeartbeatAt: null, offlineSince: null, messagesIn: 0, messagesOut: 0, messagesFailed: 0,
  ...p,
});

const overview = (bots: OverviewBot[]): OverviewDto => ({
  generatedAt: Date.now(),
  attention: [],
  checks: [],
  bots,
  plugins: { enabled: 0, total: 0, loadFailed: [], runtimeErrors1h: 0 },
  resources: { heapUsedMb: 100, heapMaxMb: 1000, cpuPercent: 1, threads: 10, diskFreeGb: 50 },
  security: { authFail24h: 0, bans24h: 0, lastEventAt: null, ackAt: 0, plainHttp24h: 0, missingRealIp24h: 0, defaultToken: false },
  env: { version: "", kotlin: "", jdk: "", os: "", cpuCores: 1, startedAt: 0, db: "", poolActive: 0, poolMax: 0,
    dataDirMb: 0, logsDirMb: 0, publicUrl: "", listen: "", trustedProxies: [], clientIpHeader: "" },
  logs: { warn1h: 0, error1h: 0 },
  requestsPending: 0,
} as OverviewDto);

describe("HealthCards · Bot 连接按账号统计", () => {
  it("2 个在线账号 + 1 个空闲监听器：显示 2 / 2 在线，foot 含「1 个监听器等待接入」", () => {
    render(<HealthCards d={overview([
      bot({ selfId: 111, sessionLabel: "reverse#1@a", role: "inbound" }),
      bot({ selfId: 222, sessionLabel: "reverse#2@b", role: "inbound" }),
      bot({ selfId: 0, connected: false, sessionLabel: "reverse:0.0.0.0:8081:/onebot", role: "listener" }),
    ])} />);
    expect(screen.getByText("/ 2 在线")).toBeInTheDocument();
    expect(screen.getByText("1 个监听器等待接入")).toBeInTheDocument();
    expect(screen.queryByText(/个断开/)).not.toBeInTheDocument();
    expect(screen.getByText(/全部正常/)).toBeInTheDocument();
  });

  it("同一账号多条连接按 selfId 去重，任一在线即在线", () => {
    render(<HealthCards d={overview([
      bot({ selfId: 111, sessionLabel: "forward:x", connectionType: "forward", connected: false }),
      bot({ selfId: 111, sessionLabel: "reverse#1@a", role: "inbound" }),
      bot({ selfId: 333, sessionLabel: "forward:y", connectionType: "forward", connected: false }),
    ])} />);
    expect(screen.getByText("/ 2 在线")).toBeInTheDocument();
    expect(screen.getByText(/1 个断开/)).toBeInTheDocument();
  });
});

describe("botMeta", () => {
  it("accountStats 不把监听器算进账号", () => {
    const r = accountStats(
      [{ id: 1, connected: true }, { id: 1, connected: false }, { id: 2, connected: false }, { id: 0, connected: false, role: "listener" }],
      (b) => b.id,
    );
    expect(r).toEqual({ total: 2, online: 1, listeners: 1 });
  });

  it("connLabel 覆盖 QQ 官方与监听器", () => {
    expect(connLabel("forward")).toBe("正向 WS");
    expect(connLabel("reverse")).toBe("反向 WS");
    expect(connLabel("qq-ws")).toBe("QQ 官方 · WebSocket");
    expect(connLabel("qq-webhook")).toBe("QQ 官方 · Webhook");
    expect(connLabel("reverse", "listener")).toBe("反向 WS · 等待接入");
  });
});