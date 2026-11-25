import { useEffect, useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Empty, Grid, Input, KV, PageHeader } from "@xkbot/ui";
import { q } from "@/api";
import { PermissionTabs } from "./PermissionTabs";
import { inheritanceChain, mergeNodes, primaryGroup, resolvePrimaryGroup } from "./model";
import { InheritanceCard, NodesCard, StatusMeta, UnavailableCallout, useGroupGraph, usePermStatus, userTarget } from "./shared";
import s from "./Permissions.module.css";

const route = getRouteApi("/_app/permissions");

export function PermissionsPage() {
  const { qq } = route.useSearch();
  const navigate = route.useNavigate();
  const status = usePermStatus();
  const [input, setInput] = useState(qq ? String(qq) : "");
  useEffect(() => { setInput(qq ? String(qq) : ""); }, [qq]);
  const valid = /^\d{4,12}$/.test(input.trim());

  return (
    <>
      <PageHeader
        title="权限"
        description={<>LuckPerms 用户与权限组管理。修改立即生效并写入审计；带上下文（如 <code>group=群号</code>）的节点只在对应群内生效。</>}
        meta={<StatusMeta />}
      />
      <PermissionTabs />
      {status.data && !status.data.available ? (
        <UnavailableCallout provider={status.data.provider} />
      ) : (
        <>
          <form className={s.query} onSubmit={(e) => { e.preventDefault(); if (valid) void navigate({ search: { qq: Number(input.trim()) } }); }}>
            <Input mono inputMode="numeric" value={input} onChange={(e) => setInput(e.target.value)} placeholder="输入 QQ 号查询" aria-label="QQ 号" />
            <Button variant="primary" icon="search" type="submit" isDisabled={!valid}>查询</Button>
          </form>
          {qq ? <UserDetail qq={qq} /> : <Empty framed icon="user" title="按 QQ 号查询用户权限" description="显示主组、继承链和全部节点（含继承来的节点）。" />}
        </>
      )}
    </>
  );
}

function UserDetail({ qq }: { qq: number }) {
  const user = useQuery(q.permissionUser(qq));
  const nodes = useQuery(q.userNodes(qq));
  const inh = useQuery(q.userInheritance(qq));
  const graph = useGroupGraph();
  const groups = graph.groups.data ?? [];
  const weights = useMemo(() => new Map(groups.map((g) => [g.name, g.weight])), [groups]);
  const direct = inh.data ?? [];
  const chain = inheritanceChain(direct.length ? direct : [{ groupName: "default", value: true, contexts: {} }], graph.parentsOf);
  const rows = mergeNodes(nodes.data ?? [], chain, graph.nodesOf);
  const target = useMemo(() => userTarget(qq), [qq]);
  // 主组以后端（LuckPerms 按 primary-group-calculation 计算）为准；后端返回 null 或请求失败才按父组权重推算
  const primary = resolvePrimaryGroup(
    { status: user.status, primaryGroup: user.data?.primaryGroup },
    () => (inh.data ? primaryGroup(direct, groups) : null),
  );

  if (nodes.isError || inh.isError) {
    return <Callout tone="danger" icon="alert" title="查询失败">{(nodes.error ?? inh.error)?.message}</Callout>;
  }

  return (
    <Grid cols="side">
      <div className={s.stack}>
        <Card title={<span className="mono">{qq}</span>} icon="user" sub="LuckPerms 用户">
          <KV items={[
            { k: "主组", v: primary ? <Badge tone="accent" mono>{primary}</Badge> : <span className={s.faint}>—</span> },
            { k: "直接父组", v: direct.length ? <span className={s.badges}>{direct.map((d) => <Badge key={d.groupName} outline mono>{d.groupName}</Badge>)}</span> : <span className={s.faint}>无（默认 default）</span> },
            { k: "直接节点", v: `${(nodes.data ?? []).length} 条` },
            { k: "继承节点", v: `${rows.filter((r) => r.from).length} 条` },
          ]} />
        </Card>
        <InheritanceCard target={target} direct={direct} chain={chain} weights={weights} title="继承链" />
      </div>
      <NodesCard target={target} rows={rows} loading={nodes.isPending || graph.loading} />
    </Grid>
  );
}
