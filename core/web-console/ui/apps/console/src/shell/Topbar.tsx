import { Fragment } from "react";
import { useMatches, useNavigate } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Button as AriaButton } from "react-aria-components";
import { Icon, IconButton, Menu, MenuItem, MenuSeparator, Pulse, cx } from "@xkbot/ui";
import { q } from "@/api/queries";
import { toggleDensity, toggleTheme, usePrefs } from "@/app/prefs";
import { ROLE_LABEL, useRole } from "@/auth/roles";
import { logout } from "@/auth/session";
import { shell, useShell } from "./shellStore";
import s from "./Shell.module.css";

/** 当前面包屑：页面覆盖 > 最深路由的 staticData.crumbs */
export function useCurrentCrumbs(): string[] {
  const override = useShell((st) => st.crumbs);
  const matches = useMatches();
  if (override) return override;
  for (let i = matches.length - 1; i >= 0; i--) {
    const c = matches[i].staticData?.crumbs;
    if (c?.length) return c;
  }
  return ["控制台"];
}

export function Breadcrumbs() {
  const crumbs = useCurrentCrumbs();
  const last = crumbs.length - 1;
  return (
    <nav className={s.crumbs} aria-label="面包屑">
      {crumbs.map((c, i) => {
        if (i === last) return <b key={i} aria-current="page">{c}</b>;
        // 手机宽度只保留「首段 / 末段」
        const mid = i > 0 ? s.crumbMid : undefined;
        return (
          <Fragment key={i}>
            <span className={mid}>{c}</span>
            <span className={cx(s.sep, mid)} aria-hidden>/</span>
          </Fragment>
        );
      })}
    </nav>
  );
}

function BotPill() {
  const navigate = useNavigate();
  const { data: bots } = useQuery(q.bots());
  const total = bots?.length ?? 0;
  const on = bots?.filter((b) => b.connected).length ?? 0;
  const all = total > 0 && on === total;
  const text = !bots ? "连接中…" : total === 0 ? "无 Bot 连接" : all ? "全部在线" : `${on}/${total} 在线`;
  return (
    <button type="button" className={cx(s.botPill, bots && !all && s.warn)} onClick={() => navigate({ to: "/bots" })} title={`Bot 连接：${text}`} aria-label={`Bot 连接：${text}`}>
      <Pulse state={!bots || total === 0 ? "off" : all ? "ok" : "warn"} />
      <span className={s.botText}>{text}</span>
    </button>
  );
}

function AccountMenu() {
  const navigate = useNavigate();
  const { me, role, isAdmin } = useRole();
  const { density } = usePrefs();
  const name = me?.username ?? "";
  return (
    <Menu
      aria-label="账号菜单"
      width={236}
      header={<><div className={s.menuUser}>{name}</div><div className={s.menuRole}>{role ? `${ROLE_LABEL[role]} · ${role}` : ""}</div></>}
      trigger={<AriaButton className={s.avatarBtn} aria-label={`账号菜单：${name}`}>{name.slice(0, 2).toUpperCase() || "?"}</AriaButton>}
    >
      <MenuItem icon="user" onAction={() => navigate({ to: isAdmin ? "/accounts" : "/accounts/sessions" })}>账号与安全</MenuItem>
      <MenuItem icon="lock" onAction={shell.openPassword}>修改密码</MenuItem>
      <MenuItem icon="rows" onAction={toggleDensity}>{density === "compact" ? "切换为舒适密度" : "切换为紧凑密度"}</MenuItem>
      <MenuSeparator />
      <MenuItem icon="logout" danger onAction={() => void logout()}>退出登录</MenuItem>
    </Menu>
  );
}

export function Topbar({ onOpenNav, navOpen, navId }: { onOpenNav: () => void; navOpen: boolean; navId: string }) {
  const { theme } = usePrefs();
  return (
    <header className={s.topbar}>
      <span className={s.onlyM}>
        <IconButton icon="menu" label="打开导航" onPress={onOpenNav} aria-expanded={navOpen} aria-controls={navId} />
      </span>
      <Breadcrumbs />
      <div className={s.spacer} />
      <button type="button" className={s.cmdk} onClick={shell.openPalette} aria-label="打开命令面板（Ctrl+K）" aria-keyshortcuts="Control+K">
        <Icon name="search" />
        <span className={s.cmdkText}>搜索页面、插件，或输入 / 执行命令</span>
        <kbd>Ctrl</kbd><kbd>K</kbd>
      </button>
      <BotPill />
      <IconButton icon={theme === "dark" ? "sun" : "moon"} label={theme === "dark" ? "切换到晨光（浅色）" : "切换到夜空（深色）"} onPress={toggleTheme} />
      <AccountMenu />
    </header>
  );
}
