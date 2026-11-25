/**
 * Schema 数据源：页面挂载时并行拉取全部 sources（useQueries），
 * `refreshSec > 0` 轮询，收到 `topics` 中的事件时重取（API-CONTRACT §7.3）。
 * source.query 的值同样支持 {query.x} 模板（取页面 URL 查询参数）。
 */
import { useEffect, useMemo } from "react";
import { useQueries, useQueryClient } from "@tanstack/react-query";
import type { SchemaSource } from "@xkbot/plugin-sdk";
import { api } from "@/api/endpoints";
import { qk } from "@/api/queries";
import { eventStream } from "@/realtime/events";
import { fillTemplate } from "./bind";

export interface SourceStatus { pending: boolean; error: Error | null; fetching: boolean }

export interface SchemaData {
  /** 源名 → 数据（未取到时没有该键） */
  data: Record<string, unknown>;
  status: Record<string, SourceStatus>;
  /** 重新拉取指定数据源；不传 = 全部 */
  refresh: (names?: string[]) => Promise<void>;
}

export function resolveSourceQuery(src: SchemaSource, query: Record<string, string>, param: Record<string, unknown> = {}): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [k, v] of Object.entries(src.query ?? {})) out[k] = fillTemplate(String(v ?? ""), { query, param });
  return out;
}

export function useSchemaData(
  pluginId: string,
  sources: SchemaSource[] | undefined,
  query: Record<string, string>,
  param: Record<string, unknown> = {},
): SchemaData {
  const client = useQueryClient();
  // 同名源只取第一个
  const list = useMemo(() => {
    const seen = new Set<string>();
    return (sources ?? []).filter((s) => s && typeof s.name === "string" && !seen.has(s.name) && (seen.add(s.name), true));
  }, [sources]);
  const resolved = useMemo(() => list.map((s) => ({ src: s, q: resolveSourceQuery(s, query, param) })), [list, query, param]);

  const results = useQueries({
    queries: resolved.map(({ src, q }) => ({
      queryKey: qk.pluginUi.data(pluginId, src.name, q),
      queryFn: () => api.ui.data(pluginId, src.name, q),
      refetchInterval: src.refreshSec && src.refreshSec > 0 ? Math.max(1, src.refreshSec) * 1000 : (false as const),
    })),
  });

  // 事件触发重取
  const topicKey = list.map((s) => `${s.name}:${(s.topics ?? []).join(",")}`).join("|");
  useEffect(() => {
    const offs: Array<() => void> = [];
    for (const s of list) {
      for (const t of s.topics ?? []) {
        if (typeof t !== "string" || !t) continue;
        offs.push(eventStream.on(t, () => void client.invalidateQueries({ queryKey: ["pluginUi", pluginId, "data", s.name] })));
      }
    }
    return () => offs.forEach((f) => f());
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [client, pluginId, topicKey]);

  const data: Record<string, unknown> = {};
  const status: Record<string, SourceStatus> = {};
  resolved.forEach(({ src }, i) => {
    const r = results[i];
    if (r.data !== undefined) data[src.name] = r.data;
    status[src.name] = { pending: r.isPending, error: r.error ?? null, fetching: r.isFetching };
  });

  const refresh = async (names?: string[]) => {
    const targets = names && names.length ? names : list.map((s) => s.name);
    await Promise.all(targets.map((n) => client.invalidateQueries({ queryKey: ["pluginUi", pluginId, "data", n] })));
  };

  return { data, status, refresh };
}
