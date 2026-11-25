/**
 * 插件页宿主：/p/{pluginId}/{pageId}/{subpath…}（DESIGN §3.5）
 * - /p/{id} → 第一个已注册页面（按 navOrder、按角色过滤），没有则 _about
 * - 插件未加载 / 重载中 → 占位（admin 及以上可就地加载）；重新登记同 id 页面后自动恢复，浏览器不刷新
 * - 页面不存在 → 404；权限不足 → 提示
 * - Tier 0 `_about` 自动页 / Tier 1 schema / Tier 2 自定义页面（SHADOW / IFRAME）
 */
import { useEffect, useRef, useState } from "react";
import { Link, Navigate, getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Badge, Button, Empty, Icon, OwnerTag, PageHeader, PluginAvatar, Spinner, buttonClass } from "@xkbot/ui";
import { m } from "@/api/mutations";
import { q } from "@/api/queries";
import type { PluginState } from "@/api/types";
import { usePrefs, togglePinned } from "@/app/prefs";
import { ROLE_LABEL, hasRole, useRole } from "@/auth/roles";
import { RouteTabs } from "@/components/RouteTabs";
import { useEvent } from "@/realtime/events";
import { useCrumbs, useShell } from "@/shell/shellStore";
import { PagePending } from "@/shell/RouteStates";
import { AboutPage } from "./AboutPage";
import { CustomPage, SchemaPage } from "./TierPages";
import s from "./PluginHost.module.css";

const route = getRouteApi("/_app/p/$pluginId/$");
const KIND_LABEL = { auto: "Tier 0 · 自动页", schema: "Tier 1 · 声明式", custom: "Tier 2 · 自定义" } as const;

/** 插件刚从 重载中 / 未加载 恢复为 enabled 的几秒内，manifest 可能还没重新拉到：显示「恢复中」而不是 404。
 * state 为 null（首次数据未到）时不算恢复。 */
function useRecovering(state: PluginState | null): boolean {
  const prev = useRef(state);
  const [until, setUntil] = useState(0);
  useEffect(() => {
    const was = prev.current;
    prev.current = state;
    if (was !== null && was !== state && state === "enabled") {
      setUntil(Date.now() + 5000);
      const timer = setTimeout(() => setUntil(0), 5000);
      return () => clearTimeout(timer);
    }
  }, [state]);
  return until > Date.now();
}

function NotLoaded({ id, name, state, error }: { id: string; name: string; state: PluginState; error?: string | null }) {
  const load = useMutation({ ...m.pluginLoad() });
  const reload = useMutation({ ...m.pluginReload() });
  const { isAdmin } = useRole();
  if (state === "reloading") {
    return <Empty framed icon="refresh" title={`插件「${name}」正在重载…`}
      description="注册项已随旧实例回收。新实例重新登记同名页面后，本页会自动恢复，无需刷新浏览器。" action={<Spinner label="重载中" />} />;
  }
  const failed = state === "failed";
  return (
    <Empty framed icon="power" title={failed ? `插件「${name}」加载失败` : `插件「${name}」当前未加载`}
      description={failed ? <span style={{ overflowWrap: "anywhere" }}>{error || "最近一次加载失败"}</span>
        : "插件被卸载后，它注册的页面、数据源与动作都已移除。重新加载后可直接回到此地址。"}
      action={
        <span style={{ display: "inline-flex", gap: 8, flexWrap: "wrap", justifyContent: "center" }}>
          {isAdmin && (failed
            ? <Button variant="primary" icon="refresh" loading={reload.isPending} onPress={() => reload.mutate(id)}>重新加载</Button>
            : <Button variant="primary" icon="play" loading={load.isPending} onPress={() => load.mutate(id)}>加载插件</Button>)}
          <Link to="/plugins" search={{ id }} className={buttonClass({ variant: "ghost" })}>插件详情</Link>
        </span>
      } />
  );
}

export function PluginHostPage() {
  const { pluginId, _splat = "" } = route.useParams();
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const updateSchemaQuery = (patch: Record<string, string | undefined>) => {
    void navigate({
      search: (prev) => {
        const next = { ...prev } as Record<string, unknown>;
        for (const [key, value] of Object.entries(patch)) {
          if (value === undefined || value === "") delete next[key];
          else next[key] = value;
        }
        return next as typeof prev;
      },
      replace: true,
    });
  };
  const [pageId = "", ...rest] = _splat.split("/");
  const subpath = rest.join("/");
  const { role } = useRole();
  const client = useQueryClient();
  const prefs = usePrefs();
  const manifest = useQuery(q.manifest());
  const plugins = useQuery(q.plugins());
  const live = useShell((st) => st.pluginStates[pluginId]);

  // 热重载：manifest 变化后让本插件的 schema / 数据缓存失效（manifest 本身由 invalidation.ts 失效）
  useEvent("ui.manifest.changed", () => void client.invalidateQueries({ queryKey: ["pluginUi"] }));

  const mp = manifest.data?.plugins.find((p) => p.id === pluginId);
  const dto = plugins.data?.find((p) => p.id === pluginId);
  const name = mp?.name ?? dto?.name ?? pluginId;
  const version = mp?.version ?? dto?.version ?? "?";
  const pages = (mp?.pages ?? []).filter((p) => hasRole(role, p.minRole)).sort((a, b) => a.navOrder - b.navOrder);
  const page = mp?.pages.find((p) => p.id === pageId);
  const loaded = !manifest.isPending && !plugins.isPending;
  const state: PluginState = live ?? dto?.state ?? (mp ? "enabled" : "unloaded");
  const recovering = useRecovering(loaded ? state : null);
  const isAbout = pageId === "_about";
  const title = isAbout ? (pages.length ? "关于插件" : name) : page?.title ?? pageId;
  useCrumbs(["插件页面", name, ...(pageId && title !== name ? [title] : [])]);

  if (manifest.isPending || plugins.isPending) return <PagePending />;
  if (!dto && !mp) {
    return <Empty framed icon="plugin" title="插件不存在" description={<>没有 id 为 <code>{pluginId}</code> 的插件。</>}
      action={<Link to="/plugins" className={buttonClass()}>查看全部插件</Link>} />;
  }
  if (state !== "enabled") return <NotLoaded id={pluginId} name={name} state={state} error={dto?.error} />;
  // /p/{id} → 第一个已注册页面，没有则 _about
  if (!pageId) {
    if (manifest.isFetching && !pages.length) return <PagePending />;
    return <Navigate to="/p/$pluginId/$" params={{ pluginId, _splat: pages[0]?.id ?? "_about" }} search={search} replace />;
  }
  if (!isAbout && !page) {
    if (recovering || manifest.isFetching) return <Empty framed icon="refresh" title="正在恢复插件页面…" description="插件刚重新登记，正在同步页面列表。" action={<Spinner />} />;
    return <Empty framed icon="search" title="页面不存在" description={<>插件 {name} 没有注册页面 <code>{pageId}</code>，或当前账号的角色无权查看它。</>}
      action={<Link to="/p/$pluginId/$" params={{ pluginId, _splat: "_about" }} className={buttonClass()}>查看关于插件</Link>} />;
  }
  if (page && !hasRole(role, page.minRole)) {
    return <Empty framed icon="lock" title="权限不足" description={`此插件页面需要「${ROLE_LABEL[page.minRole]}」及以上角色。`} />;
  }

  const kind = page?.kind ?? "auto";
  const pinned = prefs.pinned.includes(pluginId);
  const isolation = kind === "custom" ? (manifest.data?.isolation === "iframe" ? "iframe" : page?.isolation ?? "shadow") : null;
  const tabs = pages.length ? [...pages.map((p) => ({ to: `/p/${pluginId}/${p.id}`, label: p.title })), { to: `/p/${pluginId}/_about`, label: "关于插件" }] : [];

  return (
    <>
      <PageHeader
        icon={<PluginAvatar name={name} size="md" />}
        title={title}
        description={isAbout ? dto?.description || <OwnerTag>由插件 {name} 提供</OwnerTag> : <OwnerTag>由插件 {name} 提供</OwnerTag>}
        meta={<>
          <Badge tone="plugin" icon="plugin">{name} v{version}</Badge>
          <Badge outline>{KIND_LABEL[kind]}</Badge>
          <Badge outline mono>/p/{pluginId}/{pageId}{kind === "custom" ? "/*" : ""}</Badge>
          {isolation && <Badge outline icon={isolation === "iframe" ? "lock" : "layers"}>{isolation === "iframe" ? "iframe 隔离" : "Shadow DOM"}</Badge>}
          {page && page.minRole !== "user" && <Badge outline icon="lock">需{ROLE_LABEL[page.minRole]}</Badge>}
        </>}
        actions={<>
          {isAbout && !pages.length && (
            <Button icon="star" variant={pinned ? "primary" : "default"} onPress={() => togglePinned(pluginId)}>{pinned ? "已固定到侧栏" : "固定到侧栏"}</Button>
          )}
          <Link to="/plugins" search={{ id: pluginId }} className={buttonClass({ variant: "ghost" })}><Icon name="more" />插件详情</Link>
        </>}
      />
      {tabs.length > 0 && <div className={s.subnav}><RouteTabs aria-label={`${name} 的页面`} tabs={tabs} /></div>}
      {isAbout && dto ? <AboutPage plugin={dto} />
        : isAbout ? <Empty framed icon="plugin" title="暂无插件信息" description="/api/plugins 中没有该插件的描述。" />
        : page!.kind === "schema" ? <SchemaPage key={`${pluginId}/${page!.id}`} pluginId={pluginId} version={version} page={page!} role={role} query={search} updateQuery={updateSchemaQuery} />
        : <CustomPage key={`${pluginId}/${page!.id}`} pluginId={pluginId} version={version} page={page!} role={role} subpath={subpath} forced={manifest.data?.isolation ?? "shadow"} />}
    </>
  );
}
