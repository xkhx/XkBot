import { useMemo } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Callout, Card, Grid, IconButton, KV, PageHeader, Table, type Column } from "@xkbot/ui";
import { q } from "@/api";
import type { PermissionGroupDto } from "@/api/types";
import { PermissionTabs } from "./PermissionTabs";
import { inheritanceChain, mergeNodes } from "./model";
import { groupTarget, InheritanceCard, NodesCard, StatusMeta, UnavailableCallout, useGroupGraph, usePermStatus } from "./shared";
import s from "./Permissions.module.css";

const route = getRouteApi("/_app/permissions/group");

export function PermissionGroupsPage() {
  const { name } = route.useSearch();
  const navigate = route.useNavigate();
  const status = usePermStatus();
  const graph = useGroupGraph();
  const groups = graph.groups.data ?? [];
  const selected = groups.find((g) => g.name === name) ?? null;

  const columns: Column<PermissionGroupDto>[] = [
    { key: "name", header: "名称", sortValue: (g) => g.name, cell: (g) => (
      <div>
        <div className={s.groupName}>{g.name}</div>
        {g.displayName && g.displayName !== g.name && <div className={s.faint} style={{ fontSize: "var(--fs-xs)" }}>{g.displayName}</div>}
      </div>
    ) },
    { key: "weight", header: "权重", align: "right", sortValue: (g) => g.weight, cell: (g) => <span className="mono">{g.weight}</span> },
    { key: "parents", header: "继承自", cell: (g) => {
      const p = graph.parentsOf(g.name);
      return p?.length ? <span className={s.badges}>{p.map((x) => <Badge key={x.groupName} outline mono>{x.groupName}</Badge>)}</span> : <span className={s.faint}>—</span>;
    } },
    { key: "nodes", header: "节点数", align: "right", sortValue: (g) => graph.nodesOf(g.name)?.length ?? 0, cell: (g) => <span className="mono">{graph.nodesOf(g.name)?.length ?? "—"}</span> },
  ];

  return (
    <>
      <PageHeader title="权限" description="权限组：权重越高优先级越高；用户主组由 LuckPerms 按 primary-group-calculation 配置计算。" meta={<StatusMeta />} />
      <PermissionTabs />
      {status.data && !status.data.available ? (
        <UnavailableCallout provider={status.data.provider} />
      ) : graph.groups.isError ? (
        <Callout tone="danger" icon="alert" title="权限组加载失败">{graph.groups.error.message}</Callout>
      ) : (
        <div className={s.stack}>
          <Card title="权限组" flush sub="点击一行查看组节点与继承" className={s.tableCard}>
            <Table
              aria-label="权限组"
              rows={groups}
              columns={columns}
              rowKey={(g) => g.name}
              loading={graph.groups.isPending}
              defaultSort={{ key: "weight", dir: "desc" }}
              selectedKey={name ?? null}
              onRowPress={(g) => void navigate({ search: { name: g.name }, replace: true })}
              empty="没有权限组"
            />
          </Card>
          {selected && <GroupDetail group={selected} weights={new Map(groups.map((g) => [g.name, g.weight]))} graph={graph} onClose={() => void navigate({ search: {}, replace: true })} />}
          {name && !selected && !graph.groups.isPending && <Callout tone="warn" icon="alert">权限组 <code>{name}</code> 不存在。</Callout>}
        </div>
      )}
    </>
  );
}

function GroupDetail({ group, weights, graph, onClose }: { group: PermissionGroupDto; weights: Map<string, number>; graph: ReturnType<typeof useGroupGraph>; onClose: () => void }) {
  const nodes = useQuery(q.groupNodes(group.name));
  const inh = useQuery(q.groupInheritance(group.name));
  const direct = inh.data ?? [];
  const chain = inheritanceChain(direct, graph.parentsOf).filter((g) => g !== group.name);
  const rows = mergeNodes(nodes.data ?? [], chain, graph.nodesOf);
  const target = useMemo(() => groupTarget(group.name), [group.name]);

  return (
    <Grid cols="side">
      <div className={s.stack}>
        <Card title={<span className="mono">{group.name}</span>} icon="users" sub={group.displayName !== group.name ? group.displayName : "权限组"} actions={<IconButton icon="x" label="关闭组详情" size="sm" onPress={onClose} />}>
          <KV items={[
            { k: "权重", v: <span className="mono">{group.weight}</span> },
            { k: "直接节点", v: `${(nodes.data ?? []).length} 条` },
            { k: "继承节点", v: `${rows.filter((r) => r.from).length} 条` },
          ]} />
        </Card>
        <InheritanceCard target={target} direct={direct} chain={chain} weights={weights} />
      </div>
      <NodesCard target={target} rows={rows} loading={nodes.isPending} />
    </Grid>
  );
}
