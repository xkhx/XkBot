/**
 * 「插件页面」导航模型：由 /api/ui/manifest 生成（按角色过滤），
 * 再加上用户固定到侧栏的 Tier 0 自动页（/p/{id}/_about，存在 localStorage）。
 */
import { useQuery } from "@tanstack/react-query";
import { q } from "@/api/queries";
import type { ManifestPage, PluginDto, PluginState, Role, UiManifest } from "@/api/types";
import { usePrefs } from "@/app/prefs";
import { hasRole, useRole } from "@/auth/roles";
import { useShell, type NavAccordion } from "./shellStore";

export interface PluginNavPage { id: string; title: string; icon: string | null; kind: ManifestPage["kind"] | "auto"; keywords: string[] }
export interface PluginNavEntry {
  id: string;
  name: string;
  version: string;
  /** 已注册页面（不含 _about） */
  pages: PluginNavPage[];
  /** 自动页（每个插件都有） */
  about: PluginNavPage;
  state: PluginState;
}

export function buildPluginNav(manifest: UiManifest | undefined, plugins: PluginDto[] | undefined, pinned: string[], role: Role | null, live: Record<string, PluginState>): PluginNavEntry[] {
  const out: PluginNavEntry[] = [];
  const seen = new Set<string>();
  for (const p of manifest?.plugins ?? []) {
    const pages = p.pages
      .filter((pg) => hasRole(role, pg.minRole))
      .sort((a, b) => a.navOrder - b.navOrder)
      .map((pg) => ({ id: pg.id, title: pg.title, icon: pg.icon, kind: pg.kind, keywords: pg.keywords }));
    if (!pages.length && !pinned.includes(p.id)) continue;
    seen.add(p.id);
    const dto = plugins?.find((x) => x.id === p.id);
    out.push({
      id: p.id, name: p.name, version: p.version, pages,
      about: { id: "_about", title: pages.length ? "关于插件" : p.name, icon: "info", kind: "auto", keywords: ["关于", "about"] },
      state: live[p.id] ?? dto?.state ?? "enabled",
    });
  }
  for (const id of pinned) {
    if (seen.has(id)) continue;
    const dto = plugins?.find((x) => x.id === id);
    if (!dto) continue;
    out.push({
      id, name: dto.name, version: dto.version, pages: [],
      about: { id: "_about", title: dto.name, icon: "info", kind: "auto", keywords: ["关于", "about"] },
      state: live[id] ?? dto.state ?? "enabled",
    });
  }
  return out;
}

/**
 * 侧栏里某个插件的页面是否展开（手风琴）：
 * - 手动展开了某一组 → 只有那一组展开，其他组一律收起（包括当前所在插件）；
 * - 手动收起了当前所在插件 → 该组收起，其余仍按自动规则；
 * - 没有手动动作 → 只展开「当前所在插件」。
 * 手动覆盖只存在内存里，路由一变就清空。
 */
export function isPluginNavOpen(a: NavAccordion, id: string, inPlugin: boolean): boolean {
  if (a.openId) return a.openId === id;
  if (a.closedId === id) return false;
  return inPlugin;
}

export function usePluginNav() {
  const manifest = useQuery(q.manifest()).data;
  const prefs = usePrefs();
  const plugins = useQuery({ ...q.plugins(), staleTime: 30_000, enabled: prefs.pinned.length > 0 }).data;
  const { role } = useRole();
  const live = useShell((s) => s.pluginStates);
  return { rev: manifest?.rev ?? 0, entries: buildPluginNav(manifest, plugins, prefs.pinned, role, live) };
}
