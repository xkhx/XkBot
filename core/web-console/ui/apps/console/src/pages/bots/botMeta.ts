import { useMemo } from "react";
import { useQuery } from "@tanstack/react-query";
import { q } from "@/api";
import type { OverviewBot } from "@/api/types";

/** 共享 ticker（所有卡片共用一个定时器），保留从这里导出以兼容旧引用 */
export { useNow } from "@/lib/now";

/**
 * Bot 昵称、协议端等来自总览缓存（/api/bots 只有连接信息）。
 * 这里不参与总览的 10 秒轮询（refetchInterval: false），只复用缓存或取一次；总览接口未上线时为空。
 */
export function useOverviewBots(): Map<number, OverviewBot> {
  const data = useQuery({ ...q.overview(), refetchInterval: false, staleTime: 30_000, retry: false }).data;
  return useMemo(() => new Map((data?.bots ?? []).map((b) => [b.selfId, b])), [data]);
}

export const botName = (id: number, meta?: OverviewBot) => meta?.nickname || (id ? `Bot ${id}` : "未握手的连接");

const CONN_LABELS: Record<string, string> = {
  forward: "正向 WS",
  reverse: "反向 WS",
  "qq-ws": "QQ 官方 · WebSocket",
  "qq-webhook": "QQ 官方 · Webhook",
};

/**
 * 连接方式文案。**所有页面都用它**，不要再写散落的三元表达式。
 * 传 role = listener 时显示「反向 WS · 等待接入」。
 */
export const connLabel = (type: string, role?: string | null): string => {
  if (role === "listener") return "反向 WS · 等待接入";
  return CONN_LABELS[type] ?? (type || "未知");
};

/** 连接方向副文案：说明谁连谁，配合 [connLabel] 使用。 */
export const connDirection = (type: string, role?: string | null): string => {
  if (role === "listener") return "端口已监听，等待协议端连接";
  switch (type) {
    case "forward": return "XkBot 主动连接协议端";
    case "reverse": return "协议端接入 XkBot";
    case "qq-ws": return "XkBot 连接 QQ 官方网关";
    case "qq-webhook": return "QQ 平台回调 XkBot";
    default: return "";
  }
};

/** 只是监听器占位（端口已监听、没有任何协议端连入），不是一个账号。 */
export const isListener = (b: { role?: string | null }) => b.role === "listener";

/** 反向监听器下的某一条上游会话。 */
export const isInbound = (b: { role?: string | null }) => b.role === "inbound";

/**
 * 按账号统计：只算有 selfId 的记录，同一账号多条连接按 id 去重（任一在线即在线）。
 * 返回 `{ total, online, listeners }`，listeners 为等待接入的监听器数。
 */
export function accountStats<T extends { role?: string | null; connected: boolean }>(
  items: T[],
  idOf: (b: T) => number,
): { total: number; online: number; listeners: number } {
  const byId = new Map<number, boolean>();
  let listeners = 0;
  for (const b of items) {
    if (isListener(b)) {
      listeners++;
      continue;
    }
    const id = idOf(b);
    if (!id) continue;
    byId.set(id, (byId.get(id) ?? false) || b.connected);
  }
  let online = 0;
  for (const v of byId.values()) if (v) online++;
  return { total: byId.size, online, listeners };
}
