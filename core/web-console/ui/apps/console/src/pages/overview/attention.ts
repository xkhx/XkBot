/**
 * 总览「待处理」的纯逻辑：排序、处理按钮映射。
 * 后端已按 danger → warn → info、同级按时间倒序排好（契约 §4；实际实现多了 `at` 字段作为排序依据）。
 * 前端再做一次稳定排序，防止旧后端或合并数据时顺序被打乱；没有 `at` 时保持服务端顺序。
 */
import type { IconName } from "@xkbot/ui";
import type { AttentionAction, AttentionActionKind, AttentionItem, Severity } from "@/api/types";

/** 后端实际返回的条目：多了可选的 at（毫秒） */
export type Attention = AttentionItem & { at?: number | null };

export const SEVERITY_ORDER: Record<Severity, number> = { danger: 0, warn: 1, info: 2 };
export const SEVERITY_LABEL: Record<Severity, string> = { danger: "危险", warn: "警告", info: "提示" };
const sevRank = (s: string) => (s in SEVERITY_ORDER ? SEVERITY_ORDER[s as Severity] : 3);

export function sortAttention<T extends Attention>(items: readonly T[]): T[] {
  return items
    .map((it, i) => ({ it, i }))
    .sort((a, b) => {
      const d = sevRank(a.it.severity) - sevRank(b.it.severity);
      if (d) return d;
      const ta = a.it.at ?? null, tb = b.it.at ?? null;
      if (ta != null && tb != null && ta !== tb) return tb - ta;
      return a.i - b.i;
    })
    .map((x) => x.it);
}

export const ATTENTION_ICON: Record<string, IconName> = {
  bot: "bot", pluginLoad: "plugin", pluginErr: "plugin", errLog: "logs", latency: "clock",
  heap: "zap", disk: "box", lp: "key", req: "users", sec: "lock", deploy: "lock",
};
export const attentionIcon = (rule: string): IconName => ATTENTION_ICON[rule] ?? "alert";

export type MutateKind = Exclude<AttentionActionKind, "navigate">;
export type ResolvedAction =
  | { type: "navigate"; to: string; search: Record<string, string> }
  | { type: "mutate"; kind: MutateKind; target?: string }
  | { type: "unsupported" };

/** 只接受站内路径：以单个 / 开头，不允许 //host 或 /\host（防开放重定向） */
export function parseInternalPath(to: string | undefined | null): { to: string; search: Record<string, string> } | null {
  if (!to || typeof to !== "string" || !to.startsWith("/") || to.startsWith("//") || to.startsWith("/\\")) return null;
  let u: URL;
  try { u = new URL(to, "http://local.invalid"); } catch { return null; }
  if (u.origin !== "http://local.invalid") return null;
  const search: Record<string, string> = {};
  u.searchParams.forEach((v, k) => { search[k] = v; });
  return { to: u.pathname, search };
}

/**
 * 处理按钮 → 前端动作。字段不全（后端「不适用时不输出」）或未知 kind 返回 unsupported，界面不渲染该按钮。
 * - navigate：`to` 为前端路由，可带查询串（如 /plugins?id=gacha → { to: "/plugins", search: { id: "gacha" } }）
 * - bot.reconnect：target = sessionLabel；plugin.load / plugin.reload：target = 插件 id；security.ack：无 target
 */
export function resolveAction(a: AttentionAction): ResolvedAction {
  switch (a.kind) {
    case "navigate": {
      const p = parseInternalPath(a.to);
      return p ? { type: "navigate", ...p } : { type: "unsupported" };
    }
    case "bot.reconnect":
    case "plugin.load":
    case "plugin.reload":
      return a.target ? { type: "mutate", kind: a.kind, target: a.target } : { type: "unsupported" };
    case "security.ack":
      return { type: "mutate", kind: "security.ack" };
    default:
      return { type: "unsupported" };
  }
}

/** 写操作需要 admin（服务端同样校验）；只读账号只显示跳转类按钮 */
export const actionNeedsAdmin = (r: ResolvedAction) => r.type === "mutate";

/** 同一条待处理项内按钮的唯一键（跟踪「处理中」状态） */
export const actionKey = (item: Pick<AttentionItem, "id">, a: Pick<AttentionAction, "kind" | "target">) => `${item.id}|${a.kind}|${a.target ?? ""}`;
