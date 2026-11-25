/** 插件状态显示（纯函数，便于单测） */
import type { IconName, Tone } from "@xkbot/ui";
import type { PluginDto, PluginFailure, PluginState, ResourceKind } from "@/api/types";

export type StatusKey = PluginState;

export interface PluginStatus {
  key: StatusKey;
  label: string;
  tone: Tone;
  icon: IconName;
  spin?: boolean;
  /** failed 时的原因 */
  reason?: string | null;
}

/** 事件流推送的最新状态；比列表数据新时覆盖列表 */
export interface LiveState { state: PluginState; at: number }

/** reloading 只通过事件流出现（列表的 state 没有该值），超过这个时长仍无后续事件就回落到列表状态 */
export const RELOADING_TTL_MS = 30_000;

/**
 * 计算显示状态。优先级：事件流 reloading（未超时）> 事件流其他状态（比列表新）> 列表 state > failures 补充。
 * 旧后端没有 state 字段时：列表里的插件即为已启用；出现在 failures 里则为加载失败。
 */
export function pluginStatus(p: PluginDto, failure?: PluginFailure | null, live?: LiveState | null, listAt = 0, now = Date.now()): PluginStatus {
  let state: PluginState = p.state ?? (failure ? "failed" : "enabled");
  if (live) {
    const fresh = live.state === "reloading" ? now - live.at < RELOADING_TTL_MS : live.at >= listAt;
    if (fresh) state = live.state;
  }
  const reason = p.error || failure?.reason || null;
  switch (state) {
    case "reloading":
      return { key: "reloading", label: "重载中", tone: "info", icon: "refresh", spin: true };
    case "failed":
      return { key: "failed", label: "加载失败", tone: "danger", icon: "alert", reason };
    case "unloaded":
      return { key: "unloaded", label: "未加载", tone: "default", icon: "power" };
    default:
      return { key: "enabled", label: "已启用", tone: "ok", icon: "check" };
  }
}

export const RESOURCE_LABELS: Array<[ResourceKind, string]> = [
  ["command", "命令"], ["listener", "事件监听"], ["task", "定时任务"], ["service", "服务"], ["web", "Web 注册项"], ["other", "其他"],
];

export function resourceTotal(p: PluginDto): number {
  return Object.values(p.resources ?? {}).reduce<number>((a, b) => a + (b ?? 0), 0);
}

/** 依赖检查：被谁硬依赖（启用中）、缺少的硬 / 软依赖 */
export function dependencyInfo(p: PluginDto, all: PluginDto[], stateOf: (x: PluginDto) => StatusKey) {
  const byId = new Map(all.map((x) => [x.id, x]));
  const dependents = all.filter((x) => x.id !== p.id && x.depends.includes(p.id) && stateOf(x) === "enabled");
  const missingHard = p.depends.filter((d) => { const x = byId.get(d); return !x || stateOf(x) !== "enabled"; });
  const missingSoft = p.softDepends.filter((d) => { const x = byId.get(d); return !x || stateOf(x) !== "enabled"; });
  return { dependents, missingHard, missingSoft };
}

export function matchesQuery(p: PluginDto, q: string): boolean {
  const s = q.trim().toLowerCase();
  if (!s) return true;
  return [p.id, p.name, p.description, ...p.authors, ...(p.commands ?? [])].some((x) => x?.toLowerCase().includes(s));
}
