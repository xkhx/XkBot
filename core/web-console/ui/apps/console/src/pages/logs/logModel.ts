/**
 * 日志页的纯逻辑（无 React）：去重合并、筛选、计数、导出格式。总览的告警日志也复用这里。
 *
 * 去重：后端 /ws/logs 每次（重）连接都会先回放最近 N 条，再推实时；回放与已有缓冲重叠，
 * 所以按 time + level + logger + thread + message 去重。毫秒级时间戳下真实日志几乎不会撞键。
 */
import type { LogEvent } from "@/api/types";
import { LOG_LEVELS } from "./search";

export type Level = (typeof LOG_LEVELS)[number];

/** 缓冲中的一行：seq 单调递增，用作 React key 与「清空视图」分界 */
export interface LogRow extends LogEvent { seq: number; key: string }

export const BUFFER_MAX = 2000;

export const logKey = (e: LogEvent) => `${e.time}|${e.level}|${e.logger}|${e.thread}|${e.message}`;

/** 规范化级别：TRACE 并入 DEBUG，未知级别按 INFO */
export function normLevel(level: string): Level {
  const u = level.toUpperCase();
  if (u === "TRACE") return "DEBUG";
  return (LOG_LEVELS as readonly string[]).includes(u) ? (u as Level) : "INFO";
}

export function isLogEvent(v: unknown): v is LogEvent {
  if (!v || typeof v !== "object") return false;
  const o = v as Record<string, unknown>;
  return typeof o.time === "string" && typeof o.level === "string" && typeof o.logger === "string" && typeof o.message === "string";
}

/**
 * 把新到的事件并入缓冲（返回新数组；没有新行时返回原数组）。
 * `seen` 是缓冲内全部 key 的集合，会被原地更新（丢弃最旧行时同步删除）。
 */
export function mergeLogs(buf: LogRow[], incoming: LogEvent[], seen: Set<string>, nextSeq: () => number, max = BUFFER_MAX): LogRow[] {
  const add: LogRow[] = [];
  for (const e of incoming) {
    if (!isLogEvent(e)) continue;
    const key = logKey(e);
    if (seen.has(key)) continue;
    seen.add(key);
    add.push({ ...e, thread: e.thread ?? "", seq: nextSeq(), key });
  }
  if (!add.length) return buf;
  const out = buf.concat(add);
  if (out.length <= max) return out;
  const drop = out.length - max;
  for (let i = 0; i < drop; i++) seen.delete(out[i].key);
  return out.slice(drop);
}

export interface LogFilter {
  levels: ReadonlySet<Level>;
  logger?: string;
  q?: string;
}

/** 搜索：消息或 Logger 包含（大小写不敏感） */
export function matchesText(e: LogEvent, logger?: string, q?: string): boolean {
  if (logger && e.logger !== logger) return false;
  if (q) {
    const s = q.toLowerCase();
    if (!e.message.toLowerCase().includes(s) && !e.logger.toLowerCase().includes(s)) return false;
  }
  return true;
}

export function filterLogs<T extends LogEvent>(rows: readonly T[], f: LogFilter): T[] {
  return rows.filter((e) => f.levels.has(normLevel(e.level)) && matchesText(e, f.logger, f.q));
}

/** 级别计数：只受 Logger / 搜索影响，不受级别筛选影响（看得到切换后会出现多少行） */
export function countLevels(rows: readonly LogEvent[], logger?: string, q?: string): Record<Level, number> {
  const c: Record<Level, number> = { DEBUG: 0, INFO: 0, WARN: 0, ERROR: 0 };
  for (const e of rows) if (matchesText(e, logger, q)) c[normLevel(e.level)]++;
  return c;
}

/** URL 参数 → 级别集合。`lv=WARN,ERROR` 优先；`level=alert` = WARN + ERROR；`level=INFO` = INFO 及以上 */
export function levelsFromSearch(level?: string, lv?: string): Set<Level> {
  if (lv) {
    const picked = lv.split(",").map((x) => x.trim().toUpperCase()).filter((x): x is Level => (LOG_LEVELS as readonly string[]).includes(x));
    if (picked.length) return new Set(picked);
  }
  if (level === "alert") return new Set<Level>(["WARN", "ERROR"]);
  if (level && (LOG_LEVELS as readonly string[]).includes(level)) return new Set(LOG_LEVELS.slice(LOG_LEVELS.indexOf(level as Level)));
  return new Set(LOG_LEVELS);
}

/** 级别集合 → URL 参数（全选时返回 undefined，保持地址栏干净） */
export function levelsToSearch(levels: ReadonlySet<Level>): string | undefined {
  if (levels.size === LOG_LEVELS.length || levels.size === 0) return undefined;
  return LOG_LEVELS.filter((l) => levels.has(l)).join(",");
}

export const loggersOf = (rows: readonly LogEvent[]): string[] => [...new Set(rows.map((r) => r.logger))].sort((a, b) => a.localeCompare(b));

export const formatLine = (e: LogEvent) => `${e.time} ${normLevel(e.level).padEnd(5)} [${e.logger}]${e.thread ? ` (${e.thread})` : ""} ${e.message}`;

export const isAlert = (e: LogEvent) => { const l = normLevel(e.level); return l === "WARN" || l === "ERROR"; };
