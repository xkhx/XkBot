/**
 * Ctrl+K 命令面板：内建页面 + 插件页面（manifest）+ 插件 + 快捷操作；
 * 以 / 开头回车 → POST /api/exec（仅 admin），结果用通知显示。
 */
import { useMemo } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { CommandPalette, toast, type PaletteItem } from "@xkbot/ui";
import { api } from "@/api/endpoints";
import { errorMessage } from "@/api/client";
import { q } from "@/api/queries";
import type { ExecCommandResult } from "@/api/types";
import { NAV } from "@/app/nav";
import { toggleDensity, toggleTheme, usePrefs } from "@/app/prefs";
import { useRole } from "@/auth/roles";
import { logout } from "@/auth/session";
import { usePluginNav } from "./pluginNav";
import { shell, useShell } from "./shellStore";

export async function runConsoleCommand(cmd: string) {
  try {
    const r: ExecCommandResult = await api.exec(cmd);
    const out = r.output.slice(0, 3).join("\n") + (r.output.length > 3 ? `\n…（共 ${r.output.length} 行）` : "");
    switch (r.status) {
      case "executed": toast(`已执行 ${cmd}`, `${out ? out + "\n" : ""}exit ${r.exitCode ?? 0} · ${r.elapsedMs} ms`, "ok"); break;
      case "not_matched": toast("未匹配到命令", `${cmd} · 输入 /help 查看可用命令`, "warn"); break;
      case "cooling": toast("命令冷却中", `剩余 ${Math.ceil((r.remainMillis ?? 0) / 1000)} 秒`, "warn"); break;
      default: toast("命令执行失败", r.errorMessage ?? cmd, "danger");
    }
  } catch (e) {
    toast("命令执行失败", errorMessage(e), "danger");
  }
}

export function Palette({ onToggleRail }: { onToggleRail: () => void }) {
  const open = useShell((s) => s.paletteOpen);
  const navigate = useNavigate();
  const { can, isAdmin } = useRole();
  const { theme } = usePrefs();
  const { entries } = usePluginNav();
  const plugins = useQuery({ ...q.plugins(), enabled: open, staleTime: 30_000 }).data;

  const items = useMemo<PaletteItem[]>(() => {
    const out: PaletteItem[] = [];
    for (const g of NAV) for (const it of g.items) {
      const allowed = !it.minRole || can(it.minRole);
      if (!allowed && !it.fallbackTo) continue;
      const to = allowed ? it.to : it.fallbackTo!;
      out.push({ id: `nav:${it.to}`, group: "页面", icon: it.icon, title: it.label, hint: g.title, keywords: `${it.keywords} ${to}`, run: () => void navigate({ to }) });
    }
    for (const p of entries) {
      for (const pg of [...p.pages, p.about]) {
        out.push({
          id: `pp:${p.id}/${pg.id}`, group: "插件页面", icon: pg.icon ?? "plugin", title: pg.title, hint: `${p.name} · /p/${p.id}/${pg.id}`,
          keywords: `${p.id} ${p.name} ${pg.keywords.join(" ")}`, run: () => void navigate({ to: "/p/$pluginId/$", params: { pluginId: p.id, _splat: pg.id } }),
        });
      }
    }
    for (const p of plugins ?? []) {
      out.push({
        id: `pl:${p.id}`, group: "插件", icon: "plugin", title: `${p.name}（${p.id}）`, hint: (p.state ?? "enabled") === "enabled" ? "查看详情" : "未加载",
        keywords: `${p.id} plugin 插件`, run: () => void navigate({ to: "/plugins", search: { id: p.id } }),
      });
    }
    out.push(
      { id: "act:theme", group: "操作", icon: theme === "dark" ? "sun" : "moon", title: "切换主题", hint: "夜空 / 晨光", keywords: "theme dark light 深色 浅色", run: toggleTheme },
      { id: "act:density", group: "操作", icon: "rows", title: "切换信息密度", hint: "舒适 / 紧凑", keywords: "density compact comfortable", run: toggleDensity },
      { id: "act:rail", group: "操作", icon: "sidebar", title: "收起 / 展开侧栏", hint: "[", keywords: "sidebar rail", run: onToggleRail },
      { id: "act:pw", group: "操作", icon: "lock", title: "修改密码", keywords: "password", run: shell.openPassword },
      { id: "act:logout", group: "操作", icon: "logout", title: "退出登录", keywords: "logout signout", run: () => void logout() },
    );
    return out;
  }, [can, entries, plugins, theme, navigate, onToggleRail]);

  return (
    <CommandPalette
      isOpen={open}
      onClose={shell.closePalette}
      items={items}
      onCommand={isAdmin ? (cmd) => void runConsoleCommand(cmd) : undefined}
      placeholder={isAdmin ? undefined : "跳转到页面或搜索插件…"}
    />
  );
}
