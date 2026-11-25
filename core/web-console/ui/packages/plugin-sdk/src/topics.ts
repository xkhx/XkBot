/**
 * 插件事件主题规范化：插件只能订阅自己的命名空间 plugin.{id}.*（宿主与 mock 宿主共用）。
 *   normalizeTopic("signin", "updated")               → "plugin.signin.updated"
 *   normalizeTopic("signin", "plugin.signin.*")       → "plugin.signin.*"
 *   normalizeTopic("signin", "plugin.other.x")        → 抛错
 */
const SEG = /^[A-Za-z0-9_-]+$/;

export function normalizeTopic(pluginId: string, topic: string): string {
  const t = String(topic ?? "").trim();
  const prefix = `plugin.${pluginId}.`;
  const rest = t.startsWith(prefix) ? t.slice(prefix.length) : t;
  const segs = rest.split(".");
  const ok = rest.length > 0 && segs.every((s, i) => SEG.test(s) || (s === "*" && i === segs.length - 1));
  if (!ok || rest.startsWith("plugin.")) throw new Error(`只能订阅本插件的事件 plugin.${pluginId}.*，收到「${t}」`);
  return prefix + rest;
}

/** 数据源 / 动作名校验：不能含 / 或 ..（只能落在 /api/plugins/{id}/ui/{data|actions}/{name}） */
export function assertName(kind: "数据源" | "动作", name: string): string {
  const n = String(name ?? "");
  if (!/^[A-Za-z0-9_.-]{1,64}$/.test(n) || n.includes("..")) throw new Error(`${kind}名不合法：「${n}」`);
  return n;
}
