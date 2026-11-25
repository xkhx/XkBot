import { useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Dialog, Field, Grid, IconButton, Input, KV, PageHeader, Table, confirm, type Column } from "@xkbot/ui";
import { api, q, qk } from "@/api";
import type { PermissionGroupDto } from "@/api/types";
import { RequireRole } from "@/auth/roles";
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
        <div className={s.groupName}>{g.name}{g.builtin && <Badge outline>内置</Badge>}</div>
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
      <PageHeader title="权限" description="权限组：权重越高优先级越高；内置组（default / qq.*）自动生效，不可删除，也不能作为父组。" meta={<StatusMeta />} />
      <PermissionTabs />
      {status.data && !status.data.available ? (
        <UnavailableCallout provider={status.data.provider} />
      ) : graph.groups.isError ? (
        <Callout tone="danger" icon="alert" title="权限组加载失败">{graph.groups.error.message}</Callout>
      ) : (
        <div className={s.stack}>
          <Card
            title="权限组"
            flush
            sub="点击一行查看组节点与继承"
            className={s.tableCard}
            actions={<RequireRole min="admin"><CreateGroupButton /></RequireRole>}
          >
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
  const [weight, setWeight] = useState(String(group.weight));

  const upd = useMutation({
    mutationFn: () => api.permissions.updateGroup(group.name, { weight: Number(weight) }),
    meta: { invalidates: [qk.permissions.all], errorTitle: "修改权重失败" },
  });
  const del = useMutation({
    mutationFn: () => api.permissions.deleteGroup(group.name),
    meta: { invalidates: [qk.permissions.all], errorTitle: "删除权限组失败" },
  });

  const remove = () =>
    void confirm({
      title: "删除权限组",
      body: <>删除 <code>{group.name}</code>？组上的节点与继承会一并消失，且不可恢复。</>,
      danger: true,
      okText: "删除",
      onConfirm: async () => {
        await del.mutateAsync();
        onClose();
      },
    });

  return (
    <Grid cols="side">
      <div className={s.stack}>
        <Card title={<span className="mono">{group.name}</span>} icon="users" sub={group.displayName !== group.name ? group.displayName : "权限组"} actions={<IconButton icon="x" label="关闭组详情" size="sm" onPress={onClose} />}>
          <KV items={[
            {
              k: "权重",
              v: (
                <span className={s.badges}>
                  <Input mono inputMode="numeric" aria-label="组权重" value={weight} onChange={(e) => setWeight(e.target.value)} style={{ width: "6rem" }} />
                  <Button size="sm" isDisabled={weight === String(group.weight)} loading={upd.isPending} onPress={() => upd.mutate()}>保存</Button>
                </span>
              ),
            },
            { k: "类型", v: group.builtin ? <Badge outline>内置组</Badge> : <span className={s.faint}>自定义组</span> },
            { k: "直接节点", v: `${(nodes.data ?? []).length} 条` },
            { k: "继承节点", v: `${rows.filter((r) => r.from).length} 条` },
          ]} />
          <RequireRole min="admin">
            <Button
              size="sm"
              variant="danger"
              icon="trash"
              isDisabled={group.builtin}
              loading={del.isPending}
              onPress={remove}
            >
              {group.builtin ? "内置组不可删除" : "删除权限组"}
            </Button>
          </RequireRole>
          {del.error && <Callout tone="danger" icon="alert">{del.error.message}</Callout>}
          {upd.error && <Callout tone="danger" icon="alert">{upd.error.message}</Callout>}
        </Card>
        <InheritanceCard target={target} direct={direct} chain={chain} weights={weights} />
      </div>
      <NodesCard target={target} rows={rows} loading={nodes.isPending} />
    </Grid>
  );
}

/* ---------------- 新建组 ---------------- */
function CreateGroupButton() {
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [weight, setWeight] = useState("0");
  const [touched, setTouched] = useState(false);
  const m = useMutation({
    mutationFn: () =>
      api.permissions.createGroup({
        name: name.trim(),
        displayName: displayName.trim() || null,
        weight: Number(weight) || 0,
      }),
    meta: { invalidates: [qk.permissions.all], errorTitle: "创建权限组失败" },
  });

  const nameErr = !/^[a-z0-9_][a-z0-9_.\-]{0,63}$/.test(name.trim())
    ? "组名需小写字母/数字/下划线开头，允许 . - ，最长 64（list 与 qq. 前缀保留）"
    : null;

  const close = () => { setOpen(false); setName(""); setDisplayName(""); setWeight("0"); setTouched(false); m.reset(); };
  const submit = () => {
    setTouched(true);
    if (nameErr) return;
    m.mutate(undefined, { onSuccess: close });
  };

  return (
    <>
      <Button size="sm" variant="primary" icon="plus" onPress={() => setOpen(true)}>新建组</Button>
      <Dialog
        isOpen={open}
        onClose={close}
        title="新建权限组"
        foot={<><Button variant="ghost" onPress={close}>取消</Button><Button variant="primary" onPress={submit} loading={m.isPending}>创建</Button></>}
      >
        <form className={s.form} onSubmit={(e) => { e.preventDefault(); submit(); }}>
          <Field label="组名" error={touched ? nameErr : null} help="例如 vip、media.uploader">
            <Input mono autoFocus value={name} onChange={(e) => setName(e.target.value)} placeholder="vip" />
          </Field>
          <Field label="显示名（可选）">
            <Input value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder="VIP 会员" />
          </Field>
          <Field label="权重（可选）" help="权重越高优先级越高">
            <Input mono inputMode="numeric" value={weight} onChange={(e) => setWeight(e.target.value)} placeholder="0" />
          </Field>
          {m.error && <Callout tone="danger" icon="alert">{m.error.message}</Callout>}
          <button type="submit" hidden aria-hidden tabIndex={-1} />
        </form>
      </Dialog>
    </>
  );
}
