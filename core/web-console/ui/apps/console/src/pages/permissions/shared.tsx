/** 用户页与权限组页共用：目标抽象、组关系图、节点表、继承卡、添加节点对话框 */
import { useState } from "react";
import { useMutation, useQueries, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Dialog, Field, IconButton, Input, Segmented, Select, Switch, Table, confirm, format, type Column } from "@xkbot/ui";
import { api, q, qk } from "@/api";
import type { InheritanceRowDto, NodeRowDto, SetInheritanceRequest, SetNodeRequest } from "@/api/types";
import { RequireRole } from "@/auth/roles";
import { ctxKey, expiryView, NODE_RE, parseContexts, type NodeView } from "./model";
import s from "./Permissions.module.css";

/* ---------------- 目标（用户 / 组） ---------------- */
export interface PermTarget {
  kind: "user" | "group";
  id: string;
  label: string;
  setNode: (b: SetNodeRequest) => Promise<unknown>;
  setInheritance: (b: SetInheritanceRequest) => Promise<unknown>;
}
export const userTarget = (qq: number): PermTarget => ({
  kind: "user", id: String(qq), label: `用户 ${qq}`,
  setNode: (b) => api.permissions.setUserNode(qq, b),
  setInheritance: (b) => api.permissions.setUserInheritance(qq, b),
});
export const groupTarget = (name: string): PermTarget => ({
  kind: "group", id: name, label: `权限组 ${name}`,
  setNode: (b) => api.permissions.setGroupNode(name, b),
  setInheritance: (b) => api.permissions.setGroupInheritance(name, b),
});

/* ---------------- 状态 ---------------- */
export function usePermStatus() {
  return useQuery(q.permissionStatus());
}

export function StatusMeta() {
  const st = usePermStatus().data;
  const groups = useQuery(q.permissionGroups()).data;
  if (!st) return null;
  return (
    <>
      {st.available ? <Badge tone="ok" icon="check">LuckPerms 已连接</Badge> : <Badge tone="warn" icon="alert">权限管理不可用</Badge>}
      <Badge outline>提供者 <span className="mono">{st.provider}</span></Badge>
      {groups && <Badge outline>{groups.length} 个权限组</Badge>}
    </>
  );
}

export function UnavailableCallout({ provider }: { provider: string }) {
  return (
    <Callout tone="warn" icon="alert" title="权限管理不可用">
      当前权限提供者为 <span className="mono">{provider}</span>。Web 端权限管理需要 <code>xkbot.permission.provider = "luckperms"</code> 且 LuckPerms 成功加载。
    </Callout>
  );
}

/* ---------------- 组关系图（组少，全部取回） ---------------- */
export function useGroupGraph() {
  const groups = useQuery(q.permissionGroups());
  const names = (groups.data ?? []).map((g) => g.name);
  const inh = useQueries({ queries: names.map((n) => q.groupInheritance(n)) });
  const nodes = useQueries({ queries: names.map((n) => q.groupNodes(n)) });
  const parents = new Map<string, InheritanceRowDto[]>();
  const nodesBy = new Map<string, NodeRowDto[]>();
  names.forEach((n, i) => {
    if (inh[i]?.data) parents.set(n, inh[i].data!);
    if (nodes[i]?.data) nodesBy.set(n, nodes[i].data!);
  });
  return { groups, parentsOf: (g: string) => parents.get(g), nodesOf: (g: string) => nodesBy.get(g), loading: groups.isPending || inh.some((x) => x.isPending) };
}

/* ---------------- 写操作 ---------------- */
function useSetNode(t: PermTarget) {
  return useMutation({
    mutationFn: (b: SetNodeRequest) => t.setNode(b),
    meta: { invalidates: [qk.permissions.all], silentError: true },
  });
}
function useSetInheritance(t: PermTarget) {
  return useMutation({
    mutationFn: (b: SetInheritanceRequest) => t.setInheritance(b),
    meta: { invalidates: [qk.permissions.all], errorTitle: "修改继承失败" },
  });
}

/* ---------------- 上下文 ---------------- */
export function Contexts({ c }: { c: Record<string, string> }) {
  const e = Object.entries(c);
  if (!e.length) return <span className={s.faint}>全局</span>;
  return <span className={s.badges}>{e.map(([k, v]) => <Badge key={k} outline mono>{k}={v}</Badge>)}</span>;
}

/* ---------------- 到期 ---------------- */
export function Expiry({ expiry }: { expiry?: number | null }) {
  const v = expiryView(expiry, format);
  if (v.kind === "permanent") return <span className={s.muted}>{v.text}</span>;
  if (v.soon) return <Badge tone={v.expired ? "danger" : "warn"} icon="clock" title={v.title}>{v.text}</Badge>;
  return <span className={s.muted} title={v.title}>{v.text}</span>;
}

/* ---------------- 节点表 ---------------- */
export function NodesCard({ target, rows, loading }: { target: PermTarget; rows: NodeView[]; loading?: boolean }) {
  const [showInherited, setShowInherited] = useState(true);
  const [adding, setAdding] = useState(false);
  const del = useSetNode(target);
  const own = rows.filter((r) => !r.from).length;
  const visible = showInherited ? rows : rows.filter((r) => !r.from);

  const remove = (n: NodeView) =>
    void confirm({
      title: "移除权限节点",
      body: <>从{target.label}移除 <code>{n.key}</code>{Object.keys(n.contexts).length ? <>（上下文 <code>{ctxKey(n.contexts)}</code>）</> : null}？</>,
      danger: true,
      okText: "移除",
      onConfirm: () => del.mutateAsync({ node: n.key, value: "UNDEFINED", contexts: n.contexts }),
    });

  const columns: Column<NodeView>[] = [
    { key: "key", header: "节点", mono: true, sortValue: (n) => n.key, cell: (n) => <span className={n.shadowed ? s.shadowed : undefined} title={n.shadowed ? "被更近的同名节点覆盖" : undefined}>{n.key}</span> },
    { key: "value", header: "值", sortValue: (n) => String(n.value), cell: (n) => <Badge tone={n.value ? "ok" : "danger"} mono>{String(n.value)}</Badge> },
    { key: "ctx", header: "上下文", cell: (n) => <Contexts c={n.contexts} /> },
    { key: "exp", header: "到期", hideOnMobile: true, sortValue: (n) => n.expiry ?? Number.MAX_SAFE_INTEGER, cell: (n) => <Expiry expiry={n.expiry} /> },
    { key: "src", header: "来源", sortValue: (n) => n.from ?? "", cell: (n) => (n.from ? <span className={s.muted}>继承 · <span className="mono">{n.from}</span></span> : <span>直接</span>) },
  ];

  return (
    <Card
      className={s.tableCard}
      title="权限节点"
      sub={`true = 允许，false = 显式拒绝；继承来的节点需到对应权限组修改 · 直接 ${own} 条`}
      flush
      actions={
        <div className={s.headActions}>
          <Switch checked={showInherited} onChange={setShowInherited}>显示继承</Switch>
          <RequireRole min="admin"><Button size="sm" variant="primary" icon="plus" onPress={() => setAdding(true)}>添加节点</Button></RequireRole>
        </div>
      }
    >
      <Table
        aria-label="权限节点"
        rows={visible}
        columns={columns}
        loading={loading}
        rowKey={(n) => `${n.from ?? ""}|${n.key}|${ctxKey(n.contexts)}`}
        rowClassName={(n) => (n.from ? s.inheritedRow : undefined)}
        empty="没有权限节点"
        rowActions={(n) => (n.from ? null : (
          <RequireRole min="admin"><IconButton icon="trash" label={`移除 ${n.key}`} size="sm" onPress={() => remove(n)} /></RequireRole>
        ))}
      />
      <AddNodeDialog target={target} isOpen={adding} onClose={() => setAdding(false)} />
    </Card>
  );
}

/* ---------------- 添加节点 ---------------- */
function AddNodeDialog({ target, isOpen, onClose }: { target: PermTarget; isOpen: boolean; onClose: () => void }) {
  const [node, setNode] = useState("");
  const [value, setValue] = useState<"TRUE" | "FALSE">("TRUE");
  const [ctx, setCtx] = useState("");
  const [touched, setTouched] = useState(false);
  const m = useSetNode(target);
  const contexts = parseContexts(ctx);
  const nodeErr = !node.trim() ? "请输入节点" : !NODE_RE.test(node.trim()) ? "节点只能包含字母、数字、. _ - *" : null;
  const ctxErr = contexts ? null : "格式：key=value，多个用逗号分隔";

  const close = () => { setNode(""); setValue("TRUE"); setCtx(""); setTouched(false); m.reset(); onClose(); };
  const submit = () => {
    setTouched(true);
    if (nodeErr || ctxErr) return;
    m.mutate({ node: node.trim(), value, contexts: contexts ?? {} }, { onSuccess: close });
  };

  return (
    <Dialog
      isOpen={isOpen}
      onClose={close}
      title={`为${target.label}添加节点`}
      foot={<><Button variant="ghost" onPress={close}>取消</Button><Button variant="primary" onPress={submit} loading={m.isPending}>添加</Button></>}
    >
      <form className={s.form} onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="节点" error={touched ? nodeErr : null} help="例如 signin.admin、groupguard.*">
          <Input mono autoFocus value={node} onChange={(e) => setNode(e.target.value)} placeholder="plugin.permission" />
        </Field>
        <div className={s.formRow}>
          <span className={s.formLabel}>值</span>
          <Segmented aria-label="节点值" value={value} onChange={setValue} options={[{ value: "TRUE", label: "true 允许" }, { value: "FALSE", label: "false 拒绝" }]} />
        </div>
        <Field label="上下文（可选）" error={touched ? ctxErr : null} help="留空为全局；group=群号 表示只在该群生效">
          <Input mono value={ctx} onChange={(e) => setCtx(e.target.value)} placeholder="group=700100001" />
        </Field>
        {m.error && <Callout tone="danger" icon="alert">{m.error.message}</Callout>}
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

/* ---------------- 继承 ---------------- */
export function InheritanceCard({ target, direct, chain, weights, title = "继承" }: {
  target: PermTarget; direct: InheritanceRowDto[]; chain: string[]; weights: Map<string, number>; title?: string;
}) {
  const groups = useQuery(q.permissionGroups()).data ?? [];
  const [pick, setPick] = useState<string | null>(null);
  const m = useSetInheritance(target);
  const directNames = new Set(direct.map((d) => d.groupName));
  const options = groups.filter((g) => !directNames.has(g.name) && !(target.kind === "group" && g.name === target.id)).map((g) => ({ value: g.name, label: g.displayName && g.displayName !== g.name ? `${g.name}（${g.displayName}）` : g.name }));

  const remove = (r: InheritanceRowDto) =>
    void confirm({
      title: "解除继承",
      body: <>让{target.label}不再继承 <code>{r.groupName}</code>？其继承来的节点会立即失效。</>,
      danger: true,
      okText: "解除",
      onConfirm: () => m.mutateAsync({ parent: r.groupName, add: false, contexts: r.contexts }),
    });

  return (
    <Card title={title} sub="直接父组；下方为完整继承链（按层级）">
      <div className={s.inhList}>
        {direct.length === 0 && <span className={s.faint}>没有直接父组</span>}
        {direct.map((r) => (
          <div key={`${r.groupName}|${ctxKey(r.contexts)}`} className={s.inhRow}>
            <Badge tone="accent" mono>{r.groupName}</Badge>
            {!r.value && <Badge tone="danger">拒绝继承</Badge>}
            {Object.keys(r.contexts).length > 0 && <Contexts c={r.contexts} />}
            <span className={s.faint}>权重 {weights.get(r.groupName) ?? 0}</span>
            <span className={s.spacer} />
            <RequireRole min="admin"><IconButton icon="x" size="sm" label={`解除继承 ${r.groupName}`} onPress={() => remove(r)} /></RequireRole>
          </div>
        ))}
      </div>
      {chain.length > 0 && (
        <div className={s.chain} aria-label="继承链">
          {chain.map((g, i) => (
            <span key={g} className={s.chainItem}>{i > 0 && <span className={s.arrow} aria-hidden>→</span>}<Badge outline mono>{g}</Badge></span>
          ))}
        </div>
      )}
      <RequireRole min="admin">
        {options.length > 0 && (
          <div className={s.addInh}>
            <Select aria-label="选择要继承的权限组" placeholder="选择权限组" options={options} value={pick} onChange={setPick} className={s.addSelect} />
            <Button size="sm" icon="plus" isDisabled={!pick} loading={m.isPending} onPress={() => pick && m.mutate({ parent: pick, add: true }, { onSuccess: () => setPick(null) })}>继承</Button>
          </div>
        )}
      </RequireRole>
    </Card>
  );
}
