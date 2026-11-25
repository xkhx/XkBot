/** 冷却页的纯函数 */
import type { ConfigDto, CooldownRuleDto } from "@/api/types";

/**
 * 后端 CooldownRuleDto 下发规则元信息（作用域、策略、窗口、容量、持久化、所属插件）；
 * 规则未构造过或字段拿不到时为空串 / 0 / null，这时用配置覆盖项（/api/config cooldowns）和规则名 / 键前缀兜底。
 */
export interface CooldownRuleView extends Omit<CooldownRuleDto, "persistent" | "plugin"> {
  scope?: string;
  strategy?: string;
  window?: string;
  windowMs?: number;
  capacity?: number;
  persistent?: boolean | null;
  plugin?: string;
}

export const SCOPE_LABEL: Record<string, string> = { USER: "按用户", GROUP: "按群", GLOBAL: "全局", BOT: "按 Bot", CUSTOM: "自定义键", MEMBER: "按群成员" };
export const STRATEGY_LABEL: Record<string, string> = { FIXED_WINDOW: "固定窗口", TOKEN_BUCKET: "令牌桶", SLIDING_WINDOW: "滑动窗口" };

/** 「24h」「1m」「30s」「1h30m」「500ms」「PT10S」→ 毫秒；无法解析返回 null */
export function parseWindow(s: string | null | undefined): number | null {
  if (!s) return null;
  const t = s.trim().toLowerCase();
  if (/^\d+$/.test(t)) return Number(t);
  const iso = /^pt(?:(\d+)h)?(?:(\d+)m)?(?:(\d+(?:\.\d+)?)s)?$/.exec(t);
  if (iso && (iso[1] || iso[2] || iso[3])) return ((Number(iso[1] ?? 0) * 60 + Number(iso[2] ?? 0)) * 60 + Number(iso[3] ?? 0)) * 1000;
  const unit: Record<string, number> = { ms: 1, s: 1e3, m: 60e3, h: 3600e3, d: 864e5 };
  let total = 0, matched = "";
  for (const m of t.matchAll(/(\d+(?:\.\d+)?)\s*(ms|s|m|h|d)/g)) { total += Number(m[1]) * unit[m[2]]; matched += m[0]; }
  return matched.replace(/\s/g, "") === t.replace(/\s/g, "") && total > 0 ? total : null;
}

function scopeFromKey(k: string | undefined): string | undefined {
  if (!k) return undefined;
  const p = k.split(":")[0];
  return ({ u: "USER", g: "GROUP", b: "BOT", m: "MEMBER", global: "GLOBAL" } as Record<string, string>)[p];
}

/** 后端用空串 / 0 表示「未知」，这里统一视为缺失 */
const str = (v: string | null | undefined) => (v ? v : undefined);
const pos = (v: number | null | undefined) => (v && v > 0 ? v : undefined);

export function ruleView(r: CooldownRuleDto | CooldownRuleView, config?: ConfigDto): CooldownRuleView {
  const o = config?.cooldowns?.[r.name];
  // 后端能给出作用域 / 策略时，说明拿到了规则真实 spec，persistent 也是真实值
  const known = !!(r.scope || r.strategy);
  const window = str(r.window) ?? o?.window;
  return {
    ...r,
    window,
    windowMs: pos(r.windowMs) ?? parseWindow(window) ?? undefined,
    strategy: str(r.strategy) ?? o?.strategy,
    capacity: pos(r.capacity) ?? o?.capacity,
    persistent: (known ? r.persistent : undefined) ?? o?.persistent ?? null,
    scope: str(r.scope)?.toUpperCase() ?? scopeFromKey(r.activeEntries[0]?.keyEncoded),
    plugin: str(r.plugin) ?? (r.name.includes(".") ? r.name.split(".")[0] : undefined),
  };
}

/** 剩余毫秒（按取数时刻推算） */
export const remainAt = (remainMillis: number, fetchedAt: number, now: number) => Math.max(0, remainMillis - (now - fetchedAt));

/** 进度条：剩余 / 窗口；窗口未知时以首次看到的剩余为分母 */
export function remainRatio(remain: number, windowMs: number | undefined, initial: number): number {
  const total = windowMs && windowMs >= initial ? windowMs : initial;
  return total > 0 ? remain / total : 0;
}

/** 键的可读说明：u:10001 → 用户 10001 */
export function describeKey(k: string): string {
  const [p, ...rest] = k.split(":");
  const v = rest.join(":");
  const label = ({ u: "用户", g: "群", b: "Bot", m: "成员" } as Record<string, string>)[p];
  return label && v ? `${label} ${v}` : k;
}
