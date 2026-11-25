import { useEffect, useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { q } from "@/api";
import type { OverviewBot } from "@/api/types";

/** 每 intervalMs 刷新一次的当前时间（心跳、相对时间） */
export function useNow(intervalMs = 1000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), intervalMs);
    return () => clearInterval(t);
  }, [intervalMs]);
  return now;
}

/**
 * Bot 昵称、协议端等来自总览缓存（/api/bots 只有连接信息）。
 * 这里不参与总览的 10 秒轮询（refetchInterval: false），只复用缓存或取一次；总览接口未上线时为空。
 */
export function useOverviewBots(): Map<number, OverviewBot> {
  const data = useQuery({ ...q.overview(), refetchInterval: false, staleTime: 30_000, retry: false }).data;
  return useMemo(() => new Map((data?.bots ?? []).map((b) => [b.selfId, b])), [data]);
}

export const botName = (id: number, meta?: OverviewBot) => meta?.nickname || (id ? `Bot ${id}` : "未握手的连接");
export const connLabel = (type: string) => (type === "reverse" ? "反向 WS" : type === "forward" ? "正向 WS" : type);
