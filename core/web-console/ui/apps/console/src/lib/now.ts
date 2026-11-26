/**
 * 共享的「当前时间」ticker：同一间隔的所有订阅者共用一个 setInterval。
 *
 * 之前每张 Bot 卡片、状态栏、冷却页各自 `useState + setInterval`，卡片一多每秒就有 N 次 setState
 * 和 N 个定时器。这里按间隔分桶：首个订阅者启动 interval，最后一个退订时清掉。
 *
 *   const now = useNow(1000);
 */
import { useCallback, useSyncExternalStore } from "react";

interface Ticker {
  now: number;
  subs: Set<() => void>;
  timer: ReturnType<typeof setInterval> | null;
}

const tickers = new Map<number, Ticker>();

function tickerFor(intervalMs: number): Ticker {
  let t = tickers.get(intervalMs);
  if (!t) tickers.set(intervalMs, (t = { now: Date.now(), subs: new Set(), timer: null }));
  return t;
}

function subscribe(intervalMs: number, fn: () => void): () => void {
  const t = tickerFor(intervalMs);
  t.subs.add(fn);
  if (!t.timer) {
    t.now = Date.now();
    t.timer = setInterval(() => {
      t.now = Date.now();
      t.subs.forEach((f) => f());
    }, intervalMs);
  }
  return () => {
    t.subs.delete(fn);
    if (!t.subs.size && t.timer) {
      clearInterval(t.timer);
      t.timer = null;
      // 不删除 tickers 条目：保留最后一次 now，避免重新订阅时快照立刻变化引发额外渲染
    }
  };
}

/** 每 intervalMs 刷新一次的当前时间（心跳、相对时间、倒计时） */
export function useNow(intervalMs = 1000): number {
  // subscribe 必须引用稳定：否则 useSyncExternalStore 每次渲染都会退订再订阅，
  // 唯一订阅者退订时清掉 ticker、重订阅又写入新的 Date.now()，快照变化 → 再渲染 → 无限循环
  const sub = useCallback((fn: () => void) => subscribe(intervalMs, fn), [intervalMs]);
  const snap = useCallback(() => tickerFor(intervalMs).now, [intervalMs]);
  return useSyncExternalStore(sub, snap, snap);
}

/** 测试用：当前活跃的定时器数 */
export function activeTickerCount(): number {
  let n = 0;
  for (const t of tickers.values()) if (t.timer) n++;
  return n;
}