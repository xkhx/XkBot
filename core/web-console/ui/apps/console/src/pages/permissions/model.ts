/** 权限页的纯函数：继承链、继承节点合并 */
import type { InheritanceRowDto, NodeRowDto, PermissionGroupDto } from "@/api/types";

export const ctxKey = (c: Record<string, string>) => Object.entries(c).sort(([a], [b]) => a.localeCompare(b)).map(([k, v]) => `${k}=${v}`).join(",");

export interface NodeView extends NodeRowDto {
  /** null = 直接设置在该用户 / 组上；否则为来源组名 */
  from: string | null;
  /** 被更近的同名同上下文节点覆盖 */
  shadowed: boolean;
}

/** 继承链（BFS，按层级），起点为 direct 父组；结果不含起点本身 */
export function inheritanceChain(direct: InheritanceRowDto[], parentsOf: (group: string) => InheritanceRowDto[] | undefined): string[] {
  const out: string[] = [];
  const seen = new Set<string>();
  let frontier = direct.filter((r) => r.value).map((r) => r.groupName);
  while (frontier.length) {
    const next: string[] = [];
    for (const g of frontier) {
      if (seen.has(g)) continue;
      seen.add(g);
      out.push(g);
      for (const r of parentsOf(g) ?? []) if (r.value && !seen.has(r.groupName)) next.push(r.groupName);
    }
    frontier = next;
  }
  return out;
}

/** 合并直接节点与继承节点；越靠前的来源优先，后面同 key 同上下文的标记为被覆盖 */
export function mergeNodes(own: NodeRowDto[], chain: string[], nodesOf: (group: string) => NodeRowDto[] | undefined): NodeView[] {
  const seen = new Set<string>();
  const out: NodeView[] = [];
  const push = (n: NodeRowDto, from: string | null) => {
    const id = `${n.key}|${ctxKey(n.contexts)}`;
    out.push({ ...n, from, shadowed: seen.has(id) });
    seen.add(id);
  };
  for (const n of own) push(n, null);
  for (const g of chain) for (const n of nodesOf(g) ?? []) push(n, g);
  return out;
}

/** 主组：直接父组里权重最高的（全局作用域） */
export function primaryGroup(direct: InheritanceRowDto[], groups: PermissionGroupDto[]): string | null {
  const w = new Map(groups.map((g) => [g.name, g.weight]));
  const cands = direct.filter((r) => r.value && Object.keys(r.contexts).length === 0).map((r) => r.groupName);
  if (!cands.length) return direct.length ? null : "default";
  return cands.sort((a, b) => (w.get(b) ?? 0) - (w.get(a) ?? 0))[0];
}

/**
 * 展示用主组：后端（按组权重计算）有值就用；后端返回 null 或请求失败时才退回本地推算。
 * 请求进行中返回 null，避免先闪出推算值再被替换。
 */
export function resolvePrimaryGroup(
  server: { status: "pending" | "error" | "success"; primaryGroup?: string | null },
  inferred: () => string | null,
): string | null {
  if (server.status === "pending") return null;
  if (server.status === "success" && server.primaryGroup) return server.primaryGroup;
  return inferred();
}

/** 24 小时内到期视为「即将到期」 */
export const EXPIRY_SOON_MS = 24 * 3600e3;

export type ExpiryView =
  | { kind: "permanent"; text: string }
  | { kind: "temporary"; text: string; title: string; soon: boolean; expired: boolean };

/** 到期列：null / 缺省 → 永久；否则「到期时间 · 剩余时长」，24 小时内到期标记 soon */
export function expiryView(expiry: number | null | undefined, fmt: { datetime: (t: number) => string; duration: (ms: number) => string }, now = Date.now()): ExpiryView {
  if (expiry == null) return { kind: "permanent", text: "永久" };
  const left = expiry - now;
  const at = fmt.datetime(expiry);
  if (left <= 0) return { kind: "temporary", text: `${at} · 已过期`, title: `已于 ${at} 过期`, soon: true, expired: true };
  return { kind: "temporary", text: `${at} · 剩 ${fmt.duration(left)}`, title: `${at} 到期`, soon: left < EXPIRY_SOON_MS, expired: false };
}

/** 「group=7001, world=x」→ { group: "7001", world: "x" }；格式错误返回 null */
export function parseContexts(s: string): Record<string, string> | null {
  const out: Record<string, string> = {};
  for (const part of s.split(/[,，\s]+/).filter(Boolean)) {
    const i = part.indexOf("=");
    if (i <= 0 || i === part.length - 1) return null;
    out[part.slice(0, i).trim()] = part.slice(i + 1).trim();
  }
  return out;
}

/** xkperm 只认 `qq-group` 一个作用域键：群号 → contexts；空表示全局 */
export function scopeContexts(gid: string | null): Record<string, string> {
  const id = gid?.trim();
  return id ? { "qq-group": id } : {};
}

/** 从 contexts 里取群号（无则 null = 全局） */
export function scopeGroupId(contexts: Record<string, string> | undefined): string | null {
  return contexts?.["qq-group"] ?? null;
}

/** 「1h30m」/「30m」/「7d」/「120」→ 毫秒；非法返回 null（纯数字按秒） */
export function parseDurationMs(text: string): number | null {
  const t = text.trim();
  if (!t) return null;
  if (/^\d+$/.test(t)) {
    const s = Number(t);
    return s > 0 ? s * 1000 : null;
  }
  let total = 0;
  let i = 0;
  let matched = false;
  while (i < t.length) {
    const start = i;
    while (i < t.length && /\d/.test(t[i])) i++;
    if (start === i || i >= t.length) return null;
    const value = Number(t.slice(start, i));
    const unit = t[i];
    i++;
    const factor = unit === "s" ? 1000 : unit === "m" ? 60_000 : unit === "h" ? 3_600_000 : unit === "d" ? 86_400_000 : null;
    if (factor == null) return null;
    total += value * factor;
    matched = true;
  }
  return matched && total > 0 ? total : null;
}

export const NODE_RE = /^[A-Za-z0-9_.*\-]+$/;
