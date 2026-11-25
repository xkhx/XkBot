/**
 * 事件主题 → Query 失效（契约 §3 / §4）。由 AppShell 调用 useEventInvalidation() 一次。
 * 页面若需要额外反应（例如插件页订阅 plugin.{id}.*），直接用 useEvent。
 */
import { useEffect } from "react";
import { useQueryClient, type QueryClient, type QueryKey } from "@tanstack/react-query";
import { qk } from "@/api/queries";
import type { AuditEntry } from "@/api/types";
import { eventStream } from "./events";

export const TOPIC_INVALIDATES: Record<string, QueryKey[]> = {
  "audit.appended": [qk.audit.all],
  "ui.manifest.changed": [qk.ui.all],
  "plugin.state": [qk.plugins.all, qk.overview.all, qk.ui.all, qk.status.all],
  "bot.state": [qk.bots.all, qk.status.all, qk.overview.all, qk.groups.bots],
  "requests.changed": [qk.requests.all, qk.overview.all],
};

/** 审计类型前缀 → 额外失效（审计是「最近变更」的来源，也反映了其他客户端的写操作） */
const AUDIT_PREFIX_INVALIDATES: Array<[string, QueryKey[]]> = [
  ["cooldown.", [qk.cooldowns.all]],
  ["account.", [qk.accounts.all, qk.auth.sessions]],
  ["permission.", [qk.permissions.all]],
  ["plugin.config", [["pluginUi"]]],
];

export function invalidateForTopic(client: QueryClient, topic: string, data?: unknown) {
  for (const key of TOPIC_INVALIDATES[topic] ?? []) void client.invalidateQueries({ queryKey: key });
  if (topic === "audit.appended" && data && typeof data === "object") {
    const type = (data as AuditEntry).type ?? "";
    for (const [prefix, keys] of AUDIT_PREFIX_INVALIDATES) if (type.startsWith(prefix)) keys.forEach((k) => void client.invalidateQueries({ queryKey: k }));
  }
}

export function useEventInvalidation() {
  const client = useQueryClient();
  useEffect(() => {
    const offs = [
      eventStream.on("*", (data, frame) => invalidateForTopic(client, frame.topic, data)),
      // 断线期间可能漏掉事件：重连后让所有活跃查询重新获取
      eventStream.onReconnect(() => void client.invalidateQueries({ refetchType: "active" })),
    ];
    return () => offs.forEach((f) => f());
  }, [client]);
}
