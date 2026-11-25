import { useCallback, useMemo, useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { m, q } from "@/api";
import type { PluginDto, PluginFailure, PluginState } from "@/api/types";
import { useEvent } from "@/realtime/events";
import { pluginStatus, type LiveState, type PluginStatus } from "./status";

/**
 * 插件列表 + 加载失败 + 事件流实时状态。
 * `plugin.state` 会让插件查询失效（invalidation.ts），这里额外记住最新状态，
 * 让「重载中」这类列表里没有的瞬时状态立即显示。
 */
export function usePluginStatus() {
  const plugins = useQuery(q.plugins());
  const failures = useQuery(q.pluginFailures());
  const [live, setLive] = useState<Record<string, LiveState>>({});

  const mark = useCallback((id: string, state: PluginState) => setLive((l) => ({ ...l, [id]: { state, at: Date.now() } })), []);
  const clear = useCallback((id: string) => setLive(({ [id]: _gone, ...rest }) => rest), []);
  useEvent("plugin.state", (d) => mark(d.id, d.state));

  const failureOf = useMemo(() => {
    const map = new Map<string, PluginFailure>();
    for (const f of failures.data ?? []) if (f.id) map.set(f.id, f);
    return map;
  }, [failures.data]);

  const statusOf = useCallback(
    (p: PluginDto): PluginStatus => pluginStatus(p, failureOf.get(p.id), live[p.id], plugins.dataUpdatedAt),
    [failureOf, live, plugins.dataUpdatedAt],
  );

  return { plugins, failures, failureOf, statusOf, mark, clear };
}

/** 重载 / 加载：发出后立即显示「重载中」，事件流或列表刷新后恢复；请求失败则撤销 */
export function usePluginActions(mark: (id: string, s: PluginState) => void, clear: (id: string) => void) {
  const reload = useMutation({ ...m.pluginReload(), onMutate: (id: string) => mark(id, "reloading"), onError: (_e, id) => clear(id) });
  const load = useMutation({ ...m.pluginLoad(), onMutate: (id: string) => mark(id, "reloading"), onError: (_e, id) => clear(id) });
  const unloadOpts = m.pluginUnload();
  // 卸载失败（被依赖等）在确认框里原样显示，不再额外弹通知
  const unload = useMutation({ ...unloadOpts, meta: { ...unloadOpts.meta, silentError: true } });
  const busy = (id: string) => (reload.isPending && reload.variables === id) || (load.isPending && load.variables === id);
  return { reload, load, unload, busy };
}
