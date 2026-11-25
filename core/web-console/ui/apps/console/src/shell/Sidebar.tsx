import { Link, useRouterState } from "@tanstack/react-router";
import { Badge, Icon, PluginAvatar, cx } from "@xkbot/ui";
import { NAV, isNavActive, type NavGroup, type NavItem } from "@/app/nav";
import { useRole } from "@/auth/roles";
import { isPluginNavOpen, usePluginNav, type PluginNavEntry } from "./pluginNav";
import { shell, useShell } from "./shellStore";
import { useNavIndicators } from "./useNavIndicators";
import s from "./Shell.module.css";

export function Sidebar({ rail, onToggleRail, id }: { rail: boolean; onToggleRail: () => void; id: string }) {
  const pathname = useRouterState({ select: (st) => st.location.pathname });
  const { can } = useRole();
  const indicators = useNavIndicators();
  const { rev, entries } = usePluginNav();

  const item = (it: NavItem) => {
    const allowed = !it.minRole || can(it.minRole);
    if (!allowed && !it.fallbackTo) return null;
    const to = allowed ? it.to : it.fallbackTo!;
    const ind = it.indicator ? indicators[it.indicator] : undefined;
    const active = isNavActive(it, pathname);
    return (
      <Link key={it.to} to={to} className={cx(s.navItem, active && s.active)} title={it.label} aria-current={active ? "page" : undefined}>
        <Icon name={it.icon} />
        <span className={s.label}>{it.label}</span>
        {ind?.dot ? <span className={cx(s.dot, ind.dot === "danger" && s.danger)} role="img" aria-label="有异常" /> : ind?.count != null ? <span className={s.count}>{ind.count}</span> : null}
      </Link>
    );
  };
  const group = (g: NavGroup) => {
    const items = g.items.map(item).filter(Boolean);
    if (!items.length) return null;
    return (
      <div className={s.navGroup} key={g.id} role="group" aria-label={g.title}>
        <div className={s.navGroupTitle}><span>{g.title}</span></div>
        {items}
      </div>
    );
  };

  return (
    <aside className={s.sidebar} id={id} aria-label="主导航">
      <Link to="/overview" className={s.brand} aria-label="XkBot 控制台首页">
        <span className={s.brandMark}><Icon name="star" filled /></span>
        <span className={s.brandText}>
          <div className={s.brandName}>XkBot</div>
          <div className={s.brandSub}>Console</div>
        </span>
      </Link>
      <nav className={s.nav}>
        {NAV.slice(0, 4).map(group)}
        <div className={s.navGroup} role="group" aria-label="插件页面">
          <div className={s.navGroupTitle}>
            <span>插件页面</span>
            <Badge mono outline className={s.revBadge} title="manifest revision">rev {rev}</Badge>
          </div>
          {entries.length === 0 && <div className={s.navHint}>暂无插件页面</div>}
          {entries.map((p) => <PluginItems key={p.id} p={p} pathname={pathname} />)}
        </div>
        {NAV.slice(4).map(group)}
      </nav>
      <div className={s.sideFoot}>
        <button type="button" className={s.navItem} onClick={onToggleRail} title="收起 / 展开侧栏（[）" aria-pressed={rail}>
          <Icon name="sidebar" />
          <span className={s.label}>{rail ? "展开侧栏" : "收起侧栏"}</span>
        </button>
      </div>
    </aside>
  );
}

function PluginItems({ p, pathname }: { p: PluginNavEntry; pathname: string }) {
  const accordion = useShell((st) => st.navAccordion);
  const base = `/p/${p.id}/`;
  const inPlugin = pathname === `/p/${p.id}` || pathname.startsWith(base);
  const pageOf = (pg: string) => pathname === base + pg || pathname.startsWith(base + pg + "/");
  const busy = p.state === "reloading";
  const dim = p.state !== "enabled";
  const trailing = busy ? <span className={s.count}><Icon name="refresh" spin size="sm" /></span> : p.state === "failed" ? <span className={cx(s.dot, s.danger)} role="img" aria-label="加载失败" /> : null;

  if (p.pages.length <= 1) {
    const first = p.pages[0] ?? p.about;
    const active = inPlugin;
    return (
      <Link to="/p/$pluginId/$" params={{ pluginId: p.id, _splat: first.id }} className={cx(s.navItem, active && s.active, dim && s.dim)} title={p.name} aria-current={active ? "page" : undefined}>
        <PluginAvatar name={p.name} size="sm" />
        <span className={s.label}>{p.pages.length ? first.title : p.name}</span>
        {trailing}
      </Link>
    );
  }

  // 手风琴：默认只展开当前所在插件；手动展开一个就收起其他所有，按钮再点一次回到自动
  const open = isPluginNavOpen(accordion, p.id, inPlugin);
  const groupId = `nav-plugin-${p.id}`;
  return (
    <>
      <div className={cx(s.navItem, s.pluginRow, inPlugin && s.active, dim && s.dim)} title={p.name}>
        <Link to="/p/$pluginId/$" params={{ pluginId: p.id, _splat: p.pages[0].id }} className={s.pluginLink}>
          <PluginAvatar name={p.name} size="sm" />
          <span className={s.label}>{p.name}</span>
          {trailing}
        </Link>
        {open ? null : <span className={s.count} title={`${p.pages.length} 个页面`}>{p.pages.length}</span>}
        <button
          type="button"
          className={s.caretBtn}
          onClick={() => shell.toggleNavGroup(p.id, open)}
          aria-expanded={open}
          aria-controls={groupId}
          aria-label={open ? `收起 ${p.name} 的页面` : `展开 ${p.name} 的页面`}
          title={open ? "收起页面" : "展开页面"}
        >
          <Icon name={open ? "chev-d" : "chev-r"} size="sm" />
        </button>
      </div>
      {open && (
        <div id={groupId} role="group" aria-label={`${p.name} 的页面`}>
          {p.pages.map((pg) => {
            const active = pageOf(pg.id);
            return (
              <Link key={pg.id} to="/p/$pluginId/$" params={{ pluginId: p.id, _splat: pg.id }} className={cx(s.navItem, s.sub, active && s.active, dim && s.dim)} aria-current={active ? "page" : undefined} title={pg.title}>
                <span className={s.label}>{pg.title}</span>
              </Link>
            );
          })}
        </div>
      )}
    </>
  );
}
