import { describe, expect, it } from "vitest";
import type { LogEvent } from "@/api/types";
import { countLevels, filterLogs, formatLine, levelsFromSearch, levelsToSearch, loggersOf, mergeLogs, normLevel, type LogRow } from "./logModel";
import { validateSearch } from "./search";
import { filterAudit, isSecurityType, prependAudit } from "@/pages/audit/auditModel";

const ev = (time: string, level: string, logger: string, message: string, thread = "t"): LogEvent => ({ time, level, logger, message, thread });
const LOGS = [
  ev("10:00:00.001", "INFO", "Command", "用户 10001 执行 /签到"),
  ev("10:00:01.002", "DEBUG", "OneBot", "← heartbeat"),
  ev("10:00:02.003", "WARN", "OneBot", "发送速率接近上限"),
  ev("10:00:03.004", "ERROR", "OneBot", "发送群消息失败：retcode=1200"),
  ev("10:00:04.005", "TRACE", "EventBus", "派发完成"),
  ev("10:00:05.006", "WARN", "Cooldown", "用户 10001 触发冷却 gacha.draw"),
];

function seq() { let n = 0; return () => ++n; }

describe("日志合并", () => {
  it("按 key 去重（WS 重连回放与已有缓冲重叠）", () => {
    const seen = new Set<string>();
    const next = seq();
    let buf: LogRow[] = mergeLogs([], LOGS.slice(0, 4), seen, next);
    buf = mergeLogs(buf, LOGS, seen, next);
    expect(buf.map((r) => r.time)).toEqual(LOGS.map((l) => l.time));
    expect(buf.map((r) => r.seq)).toEqual([1, 2, 3, 4, 5, 6]);
    expect(mergeLogs(buf, LOGS, seen, next)).toBe(buf);
  });
  it("超过上限丢弃最旧，并从已见集合删除", () => {
    const seen = new Set<string>();
    const buf = mergeLogs([], LOGS, seen, seq(), 4);
    expect(buf.map((r) => r.time.slice(0, 8))).toEqual(["10:00:02", "10:00:03", "10:00:04", "10:00:05"]);
    expect(seen.size).toBe(4);
  });
  it("忽略非日志帧", () => {
    const buf = mergeLogs([], [{ foo: 1 } as never, null as never, LOGS[0]], new Set(), seq());
    expect(buf).toHaveLength(1);
  });
});

describe("日志筛选", () => {
  const all = new Set(["DEBUG", "INFO", "WARN", "ERROR"] as const);
  it("级别（TRACE 并入 DEBUG）、Logger、搜索组合", () => {
    expect(filterLogs(LOGS, { levels: all })).toHaveLength(6);
    expect(filterLogs(LOGS, { levels: new Set(["DEBUG"] as const) }).map((l) => l.logger)).toEqual(["OneBot", "EventBus"]);
    expect(filterLogs(LOGS, { levels: all, logger: "OneBot" })).toHaveLength(3);
    expect(filterLogs(LOGS, { levels: new Set(["WARN", "ERROR"] as const), logger: "OneBot" }).map((l) => l.level)).toEqual(["WARN", "ERROR"]);
    expect(filterLogs(LOGS, { levels: all, q: "10001" })).toHaveLength(2);
    expect(filterLogs(LOGS, { levels: all, q: "cooldown" }).map((l) => l.logger)).toEqual(["Cooldown"]);
  });
  it("计数不受级别筛选影响，只受 Logger / 搜索影响", () => {
    expect(countLevels(LOGS)).toEqual({ DEBUG: 2, INFO: 1, WARN: 2, ERROR: 1 });
    expect(countLevels(LOGS, "OneBot")).toEqual({ DEBUG: 1, INFO: 0, WARN: 1, ERROR: 1 });
    expect(countLevels(LOGS, undefined, "用户")).toEqual({ DEBUG: 0, INFO: 1, WARN: 1, ERROR: 0 });
  });
  it("URL 参数 ↔ 级别集合", () => {
    expect([...levelsFromSearch()]).toEqual(["DEBUG", "INFO", "WARN", "ERROR"]);
    expect([...levelsFromSearch("alert")]).toEqual(["WARN", "ERROR"]);
    expect([...levelsFromSearch("INFO")]).toEqual(["INFO", "WARN", "ERROR"]);
    expect([...levelsFromSearch("alert", "DEBUG,ERROR")]).toEqual(["DEBUG", "ERROR"]);
    expect([...levelsFromSearch(undefined, "nope")]).toEqual(["DEBUG", "INFO", "WARN", "ERROR"]);
    expect(levelsToSearch(new Set(["ERROR", "WARN"] as const))).toBe("WARN,ERROR");
    expect(levelsToSearch(new Set(["DEBUG", "INFO", "WARN", "ERROR"] as const))).toBeUndefined();
    expect(validateSearch({ lv: "WARN,ERROR", logger: "OneBot" })).toEqual({ lv: "WARN,ERROR", logger: "OneBot" });
  });
  it("其他小工具", () => {
    expect(normLevel("warn")).toBe("WARN");
    expect(normLevel("FATAL")).toBe("INFO");
    expect(loggersOf(LOGS)).toEqual(["Command", "Cooldown", "EventBus", "OneBot"]);
    expect(formatLine(LOGS[3])).toBe("10:00:03.004 ERROR [OneBot] (t) 发送群消息失败：retcode=1200");
  });
});

describe("审计筛选", () => {
  const a = (id: number, type: string, ok: boolean, source = "web") => ({ id, timeMs: id, source, type, target: "", ok, message: "", actor: null });
  const rows = [a(1, "auth.fail", false), a(2, "account.login", true), a(3, "plugin.reload", true, "console"), a(4, "exec", false)];
  it("安全事件 / 失败 / 来源", () => {
    expect(filterAudit(rows, { filter: "security" }).map((r) => r.id)).toEqual([1, 2]);
    expect(filterAudit(rows, { filter: "failed" }).map((r) => r.id)).toEqual([1, 4]);
    expect(filterAudit(rows, { from: "console" }).map((r) => r.id)).toEqual([3]);
    expect(filterAudit(rows, {})).toHaveLength(4);
    expect(isSecurityType("web.ip.ban")).toBe(true);
  });
  it("实时追加按 id 去重并限长", () => {
    expect(prependAudit(rows, a(5, "x", true), 3).map((r) => r.id)).toEqual([5, 1, 2]);
    expect(prependAudit(rows, rows[0], 10)).toBe(rows);
  });
});
