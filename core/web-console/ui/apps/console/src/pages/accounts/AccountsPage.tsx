import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Avatar, Badge, Button, Callout, Card, Dialog, Field, IconButton, Input, Menu, MenuItem, MenuSeparator, PageHeader, Segmented, Table, confirm, format, type Column, type Tone } from "@xkbot/ui";
import { api, q, qk } from "@/api";
import type { AccountDto, Role } from "@/api/types";
import { ROLE_LABEL, normalizeRole, useRole } from "@/auth/roles";
import { validateNewPassword } from "@/shell/ChangePasswordDialog";
import { AccountTabs } from "./AccountTabs";
import { assignableRoles, canManage, USERNAME_RE } from "./model";
import s from "./Accounts.module.css";

const ROLE_TONE: Record<Role, Tone> = { superadmin: "accent", admin: "info", user: "default" };
export const RoleBadge = ({ role }: { role: Role }) => <Badge tone={ROLE_TONE[role]}>{ROLE_LABEL[role]}</Badge>;

type DialogState = { kind: "create" } | { kind: "role" | "password"; account: AccountDto } | null;

const invalidates = [qk.accounts.all];

export function AccountsPage() {
  const { me, role } = useRole();
  const myRole: Role = role ?? "user";
  const accounts = useQuery(q.accounts());
  const [dlg, setDlg] = useState<DialogState>(null);
  const remove = useMutation({ mutationFn: (id: number) => api.accounts.remove(id), meta: { invalidates, success: "账号已删除", silentError: true } });

  const onDelete = (a: AccountDto) =>
    void confirm({
      title: "删除账号",
      body: <>删除 <b>{a.username}</b>（{ROLE_LABEL[normalizeRole(a.role)]}）并吊销其全部会话？</>,
      danger: true,
      typeToConfirm: a.username,
      okText: "删除",
      onConfirm: () => remove.mutateAsync(a.id),
    });

  const columns: Column<AccountDto>[] = [
    { key: "username", header: "用户名", sortValue: (a) => a.username, cell: (a) => (
      <div className={s.user}>
        <Avatar name={a.username} size={26} />
        <span className={s.name}>{a.username}</span>
        {a.id === me?.id && <Badge outline>你</Badge>}
      </div>
    ) },
    { key: "role", header: "角色", sortValue: (a) => ["user", "admin", "superadmin"].indexOf(normalizeRole(a.role)), cell: (a) => <RoleBadge role={normalizeRole(a.role)} /> },
    { key: "createdAt", header: "创建于", hideOnMobile: true, sortValue: (a) => a.createdAt, cell: (a) => <span className={s.muted}>{format.datetime(a.createdAt)}</span> },
    { key: "lastLoginAt", header: "最近登录", sortValue: (a) => a.lastLoginAt ?? 0, cell: (a) => <span className={s.muted} title={a.lastLoginAt ? format.datetime(a.lastLoginAt) : undefined}>{a.lastLoginAt ? format.relative(a.lastLoginAt) : "从未"}</span> },
  ];

  return (
    <>
      <PageHeader title="账号与安全" description={<>三级角色：<b>只读成员</b>可查看，<b>管理员</b>可执行写操作，<b>超级管理员</b>额外管理账号。只能操作角色比自己低的账号。</>} />
      <AccountTabs />
      {accounts.isError ? (
        <Callout tone="danger" icon="alert" title="账号列表加载失败">{accounts.error.message}</Callout>
      ) : (
        <Card
          title="Web 账号"
          className={s.tableCard}
          sub={myRole === "superadmin" ? "超级管理员可创建任意角色账号" : "管理员只能管理只读成员"}
          flush
          actions={<Button size="sm" variant="primary" icon="plus" onPress={() => setDlg({ kind: "create" })}>新建账号</Button>}
        >
          <Table
            aria-label="Web 账号"
            rows={accounts.data ?? []}
            columns={columns}
            rowKey={(a) => a.id}
            loading={accounts.isPending}
            defaultSort={{ key: "role", dir: "desc" }}
            empty="没有账号"
            rowActions={(a) => {
              if (a.id === me?.id || !canManage(myRole, normalizeRole(a.role))) return null;
              return (
                <Menu aria-label={`${a.username} 操作`} trigger={<IconButton icon="more" size="sm" label={`${a.username} 操作`} />}>
                  <MenuItem icon="users" onAction={() => setDlg({ kind: "role", account: a })}>修改角色</MenuItem>
                  <MenuItem icon="key" onAction={() => setDlg({ kind: "password", account: a })}>重置密码</MenuItem>
                  <MenuSeparator />
                  <MenuItem icon="trash" danger onAction={() => onDelete(a)}>删除账号</MenuItem>
                </Menu>
              );
            }}
          />
        </Card>
      )}
      <CreateDialog isOpen={dlg?.kind === "create"} myRole={myRole} onClose={() => setDlg(null)} />
      {dlg?.kind === "role" && <RoleDialog account={dlg.account} myRole={myRole} onClose={() => setDlg(null)} />}
      {dlg?.kind === "password" && <PasswordDialog account={dlg.account} onClose={() => setDlg(null)} />}
    </>
  );
}

function RolePicker({ value, onChange, myRole }: { value: Role; onChange: (r: Role) => void; myRole: Role }) {
  const roles = assignableRoles(myRole);
  return (
    <div className={s.formRow}>
      <span className={s.formLabel}>角色</span>
      <Segmented<Role> aria-label="角色" value={value} onChange={onChange} options={roles.map((r) => ({ value: r, label: ROLE_LABEL[r] }))} />
      <span className={s.note}>只读成员只能查看；管理员可执行写操作；超级管理员额外管理账号。</span>
    </div>
  );
}

function CreateDialog({ isOpen, myRole, onClose }: { isOpen: boolean; myRole: Role; onClose: () => void }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [role, setRole] = useState<Role>("user");
  const [touched, setTouched] = useState(false);
  const m = useMutation({ mutationFn: api.accounts.create, meta: { invalidates, success: "账号已创建", silentError: true } });
  const userErr = USERNAME_RE.test(username) ? null : "3–30 位字母、数字、_ 或 -";
  const pwErr = validateNewPassword(password) ?? (password && password.toLowerCase() === username.toLowerCase() ? "密码不能与用户名相同" : null);
  const close = () => { setUsername(""); setPassword(""); setRole("user"); setTouched(false); m.reset(); onClose(); };
  const submit = () => { setTouched(true); if (userErr || pwErr) return; m.mutate({ username, password, role }, { onSuccess: close }); };
  return (
    <Dialog isOpen={isOpen} onClose={close} title="新建账号" foot={<><Button variant="ghost" onPress={close}>取消</Button><Button variant="primary" loading={m.isPending} onPress={submit}>创建</Button></>}>
      <form className={s.form} onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="用户名" error={touched ? userErr : null}><Input autoFocus autoComplete="off" value={username} onChange={(e) => setUsername(e.target.value)} /></Field>
        <Field label="初始密码" error={touched ? pwErr : null} help="至少 10 位，含小写 / 大写 / 数字 / 符号中的任两类"><Input type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} /></Field>
        <RolePicker value={role} onChange={setRole} myRole={myRole} />
        {m.error && <Callout tone="danger" icon="alert">{m.error.message}</Callout>}
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}

function RoleDialog({ account, myRole, onClose }: { account: AccountDto; myRole: Role; onClose: () => void }) {
  const current = normalizeRole(account.role);
  const [role, setRole] = useState<Role>(current);
  const m = useMutation({ mutationFn: (r: Role) => api.accounts.setRole(account.id, r), meta: { invalidates, success: "角色已更新", silentError: true } });
  return (
    <Dialog isOpen onClose={onClose} title={`修改 ${account.username} 的角色`}
      foot={<><Button variant="ghost" onPress={onClose}>取消</Button><Button variant="primary" isDisabled={role === current} loading={m.isPending} onPress={() => m.mutate(role, { onSuccess: onClose })}>保存</Button></>}>
      <div className={s.form}>
        <div className={s.note}>当前：<RoleBadge role={current} /></div>
        <RolePicker value={role} onChange={setRole} myRole={myRole} />
        {m.error && <Callout tone="danger" icon="alert">{m.error.message}</Callout>}
      </div>
    </Dialog>
  );
}

function PasswordDialog({ account, onClose }: { account: AccountDto; onClose: () => void }) {
  const [pw, setPw] = useState("");
  const [touched, setTouched] = useState(false);
  const m = useMutation({ mutationFn: (p: string) => api.accounts.resetPassword(account.id, p), meta: { invalidates: [qk.accounts.all, qk.auth.sessions], success: () => ({ title: "密码已重置", desc: `${account.username} 的全部会话已被吊销` }), silentError: true } });
  const err = validateNewPassword(pw);
  const submit = () => { setTouched(true); if (!err) m.mutate(pw, { onSuccess: onClose }); };
  return (
    <Dialog isOpen onClose={onClose} title={`重置 ${account.username} 的密码`}
      foot={<><Button variant="ghost" onPress={onClose}>取消</Button><Button variant="danger-solid" loading={m.isPending} onPress={submit}>重置密码</Button></>}>
      <form className={s.form} onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="新密码" error={touched ? err : null} help="重置后该账号所有设备上的会话都会被吊销"><Input type="password" autoFocus autoComplete="new-password" value={pw} onChange={(e) => setPw(e.target.value)} /></Field>
        {m.error && <Callout tone="danger" icon="alert">{m.error.message}</Callout>}
        <button type="submit" hidden aria-hidden tabIndex={-1} />
      </form>
    </Dialog>
  );
}
