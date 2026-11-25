/**
 * 插件发起的跳转校验（schema link 节点、Tier 2 ctx.nav.open）：只允许站内路径。
 * 拒绝：协议相对 //host、反斜杠、javascript: 等任何带协议的地址、/api/ 与 /ws/（插件不能借宿主发请求）。
 */
import type { AnchorHTMLAttributes, MouseEvent, ReactNode } from "react";
import { useRouter } from "@tanstack/react-router";

export function validateNavPath(path: unknown): string | null {
  if (typeof path !== "string") return null;
  const p = path.trim();
  if (!p.startsWith("/") || p.startsWith("//") || p.includes("\\")) return null;
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u001f]/.test(p)) return null;
  let u: URL;
  try { u = new URL(p, "http://xkbot.local"); } catch { return null; }
  if (u.origin !== "http://xkbot.local") return null;
  if (/^\/(api|ws|plugin-assets)(\/|$)/.test(u.pathname)) return null;
  return u.pathname + u.search + u.hash;
}

/** 本插件页面内的子路径规范化：去掉前导斜杠，拒绝 .. 段 */
export function normalizeSubpath(sub: unknown): string | null {
  if (typeof sub !== "string") return null;
  const s = sub.trim().replace(/^\/+/, "");
  if (s.includes("\\") || s.split(/[/?#]/)[0].split("/").some((x) => x === "..")) return null;
  return s;
}

/** 字符串目标的站内链接（不受路由类型约束），点击走客户端路由 */
export function InternalLink({ to, children, onClick, ...rest }: { to: string; children: ReactNode } & Omit<AnchorHTMLAttributes<HTMLAnchorElement>, "href">) {
  const router = useRouter();
  const href = validateNavPath(to);
  if (!href) return <span {...(rest as object)}>{children}</span>;
  const go = (e: MouseEvent<HTMLAnchorElement>) => {
    onClick?.(e);
    if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    e.preventDefault();
    router.history.push(href);
  };
  return <a {...rest} href={href} onClick={go}>{children}</a>;
}
