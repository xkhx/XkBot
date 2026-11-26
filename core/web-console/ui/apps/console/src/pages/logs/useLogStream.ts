import { useCallback, useEffect, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { q } from "@/api";
import type { LogEvent } from "@/api/types";
import { useSocket } from "@/realtime/socket";
import { BUFFER_MAX, mergeLogs, type LogRow } from "./logModel";

/**
 * 日志缓冲：先取 /api/logs/recent 回放，取到后再连 /ws/logs（它每次连接也会回放，按 key 去重）。
 * - 实时消息按帧合并（requestAnimationFrame），回放 200 条时只渲染一次
 * - 暂停时连接保持，消息进待合并队列；继续时一次补齐
 * - clear 只清当前视图，已见过的 key 保留，重连回放不会把清掉的行带回来
 */
export function useLogStream({ paused = false, recentLimit = 500, max = BUFFER_MAX }: { paused?: boolean; recentLimit?: number; max?: number } = {}) {
  const [rows, setRows] = useState<LogRow[]>([]);
  // 缓冲以 ref 为准：mergeLogs 会改写 seen，不能放进 setState 的更新函数（StrictMode 会调用两次）
  const rowsRef = useRef<LogRow[]>([]);
  const [queued, setQueued] = useState(0);
  const seen = useRef(new Set<string>());
  const seq = useRef(0);
  const queue = useRef<LogEvent[]>([]);
  const raf = useRef<number | null>(null);
  const pausedRef = useRef(paused);
  pausedRef.current = paused;
  const nextSeq = useCallback(() => ++seq.current, []);
  const append = useCallback((events: LogEvent[]) => {
    const next = mergeLogs(rowsRef.current, events, seen.current, nextSeq, max);
    if (next === rowsRef.current) return;
    rowsRef.current = next;
    setRows(next);
  }, [max, nextSeq]);

  const flush = useCallback(() => {
    raf.current = null;
    if (pausedRef.current) { setQueued(queue.current.length); return; }
    const batch = queue.current;
    queue.current = [];
    setQueued(0);
    if (batch.length) append(batch);
  }, [append]);

  const schedule = useCallback(() => {
    if (raf.current != null) return;
    raf.current = requestAnimationFrame(flush);
  }, [flush]);

  // 卸载（含 StrictMode 的模拟卸载）时取消并清空句柄，否则 schedule() 会一直以为已排队
  useEffect(() => () => { if (raf.current != null) { cancelAnimationFrame(raf.current); raf.current = null; } }, []);
  // 继续：把暂停期间累积的消息一次补齐
  useEffect(() => { if (!paused && queue.current.length) schedule(); }, [paused, schedule]);

  const recent = useQuery({ ...q.recentLogs(recentLimit), staleTime: Infinity, refetchOnWindowFocus: false });
  useEffect(() => {
    if (recent.data) append(recent.data);
  }, [recent.data, append]);

  const { state, rejected, retry } = useSocket({
    path: "/ws/logs",
    enabled: recent.isFetched,
    onMessage: (d) => {
      const list = Array.isArray(d) ? d : [d];
      queue.current.push(...(list as LogEvent[]));
      if (queue.current.length > max) queue.current.splice(0, queue.current.length - max);
      schedule();
    },
  });

  const clear = useCallback(() => {
    rowsRef.current = [];
    setRows([]);
    // 防止已见集合无限增长：太大时只保留待合并队列之外最近的 key
    if (seen.current.size > max * 3) seen.current = new Set();
  }, [max]);

  return { rows, state, rejected: !!rejected, retry, queued, clear, loading: recent.isPending, error: recent.error };
}
