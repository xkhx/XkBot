import { useMemo } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, IconButton, PageHeader, PluginAvatar, Search, Segmented, Table, format, type Column } from "@xkbot/ui";
import { q } from "@/api";
import type { PluginDto } from "@/api/types";
import { RequireRole } from "@/auth/roles";
import { PluginDrawer } from "./PluginDrawer";
import { StatusBadge } from "./StatusBadge";
import { matchesQuery } from "./status";
import { usePluginActions, usePluginStatus } from "./usePluginStatus";
import s from "./Plugins.module.css";

const route = getRouteApi("/_app/plugins");

type Filter = "all" | "enabled" | "unloaded" | "failed";

export function PluginsPage() {
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const { plugins, failures, statusOf, mark, clear } = usePluginStatus();
  const actions = usePluginActions(mark, clear);
  const manifest = useQuery(q.manifest()).data;

  const list = plugins.data ?? [];
  const filter: Filter = search.state ?? "all";
  const bucket = (p: PluginDto): Exclude<Filter, "all"> => {
    const k = statusOf(p).key;
    return k === "reloading" ? "enabled" : k;
  };
  const counts = { all: list.length, enabled: 0, unloaded: 0, failed: 0 };
  for (const p of list) counts[bucket(p)]++;
  const rows = list.filter((p) => (filter === "all" || bucket(p) === filter) && matchesQuery(p, search.q ?? ""));

  const pageCount = useMemo(() => {
    const m = new Map<string, number>();
    for (const mp of manifest?.plugins ?? []) m.set(mp.id, mp.pages.length);
    return m;
  }, [manifest]);
  const pagesOf = (p: PluginDto) => Math.max(p.pages ?? 0, pageCount.get(p.id) ?? 0);

  // 加载失败但列表里没有对应插件的 JAR（描述文件解析失败、id 未知）
  const orphanFailures = (failures.data ?? []).filter((f) => !f.id || !list.some((p) => p.id === f.id));

  const open = (id: string | undefined) => void navigate({ search: (prev) => ({ ...prev, id }), replace: !id });
  const selected = list.find((p) => p.id === search.id) ?? null;

  const columns: Column<PluginDto>[] = [
    {
      key: "name", header: "插件", sortValue: (p) => p.name,
      cell: (p) => (
        <div className={s.chip}>
          <PluginAvatar name={p.name || p.id} />
          <div className={s.chipText}>
            <div className={s.name}>{p.name || p.id}<span className={s.ver}>v{p.version}</span></div>
            <div className={s.sub}>{p.id}{p.authors.length ? ` · ${p.authors.join(", ")}` : ""}</div>
          </div>
        </div>
      ),
    },
    {
      key: "state", header: "状态", sortValue: (p) => statusOf(p).key,
      cell: (p) => {
        const st = statusOf(p);
        return (
          <div>
            <StatusBadge st={st} />
            {st.key === "failed" && st.reason && <div className={s.reason} title={st.reason}>{st.reason}</div>}
          </div>
        );
      },
    },
    {
      key: "commands", header: "命令", hideOnMobile: true, sortValue: (p) => p.commands?.length ?? 0,
      cell: (p) => (p.commands?.length ? <span className={s.cmds}>{p.commands.map((c) => `/${c}`).join(" ")}</span> : <span className={s.faint}>—</span>),
    },
    {
      key: "pages", header: "页面", hideOnMobile: true, sortValue: pagesOf,
      cell: (p) => (pagesOf(p) ? <Badge tone="plugin" icon="layers">{pagesOf(p)} 个页面</Badge> : <span className={s.faint}>自动页</span>),
    },
    {
      key: "depends", header: "硬依赖", hideOnMobile: true,
      cell: (p) => (p.depends.length ? <span className={s.badges}>{p.depends.map((d) => <Badge key={d} outline mono>{d}</Badge>)}</span> : <span className={s.faint}>—</span>),
    },
  ];

  return (
    <>
      <PageHeader
        title="插件"
        description="插件以 JAR 形式热加载，ClassLoader 隔离；卸载时框架自动回收其注册的命令、监听器、服务与 Web 页面。"
        actions={<Button icon="refresh" onPress={() => { void plugins.refetch(); void failures.refetch(); }} loading={plugins.isFetching && !plugins.isPending}>刷新</Button>}
      />

      {orphanFailures.length > 0 && (
        <Callout tone="danger" icon="alert" title={`${orphanFailures.length} 个 JAR 加载失败`} style={{ marginBottom: "var(--gap)" }}>
          <div className={s.failList}>
            {orphanFailures.map((f) => (
              <div key={f.file}><span className="mono">{f.file}</span>{f.id ? `（${f.id}）` : ""}：{f.reason || "未知原因"} <span className={s.faint}>· {format.relative(f.at)}</span></div>
            ))}
          </div>
        </Callout>
      )}

      {plugins.isError ? (
        <Callout tone="danger" icon="alert" title="插件列表加载失败" actions={<Button size="sm" onPress={() => void plugins.refetch()}>重试</Button>}>{plugins.error.message}</Callout>
      ) : (
        <Card flush className={s.tableCard}>
          <div className={s.toolbarWrap}>
            <div className={s.toolbar}>
              <Search value={search.q ?? ""} onChange={(v) => void navigate({ search: (prev) => ({ ...prev, q: v || undefined }), replace: true })} placeholder="搜索插件名、ID、作者、命令…" aria-label="搜索插件" />
              <Segmented<Filter>
                aria-label="按状态筛选"
                value={filter}
                onChange={(v) => void navigate({ search: (prev) => ({ ...prev, state: v === "all" ? undefined : v }), replace: true })}
                options={[
                  { value: "all", label: "全部", count: counts.all },
                  { value: "enabled", label: "已启用", count: counts.enabled },
                  { value: "unloaded", label: "未加载", count: counts.unloaded },
                  { value: "failed", label: "加载失败", count: counts.failed },
                ]}
              />
            </div>
          </div>
          <Table
            aria-label="插件列表"
            rows={rows}
            columns={columns}
            rowKey={(p) => p.id}
            loading={plugins.isPending}
            onRowPress={(p) => open(p.id)}
            selectedKey={search.id ?? null}
            empty={search.q || filter !== "all" ? "没有符合条件的插件" : "plugins/ 目录里还没有插件"}
            rowActions={(p) => {
              const st = statusOf(p);
              return (
                <>
                  <RequireRole min="admin">
                    {st.key === "enabled" ? (
                      <Button size="sm" icon="refresh" onPress={() => actions.reload.mutate(p.id)} loading={actions.busy(p.id)}>重载</Button>
                    ) : st.key === "reloading" ? (
                      <Button size="sm" icon="refresh" isDisabled loading>重载中</Button>
                    ) : (
                      <Button size="sm" variant="primary" icon="play" onPress={() => actions.load.mutate(p.id)} loading={actions.busy(p.id)}>
                        {st.key === "failed" ? "重新加载" : "加载"}
                      </Button>
                    )}
                  </RequireRole>
                  <IconButton icon="chev-r" label={`${p.name} 详情`} size="sm" onPress={() => open(p.id)} className={s.chev} />
                </>
              );
            }}
          />
        </Card>
      )}

      <PluginDrawer plugin={selected} all={list} statusOf={statusOf} actions={actions} onClose={() => open(undefined)} manifest={manifest} />
    </>
  );
}
