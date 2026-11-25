import { useEffect, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { Button, Callout, Dialog, Field, Input, Stack } from "@xkbot/ui";
import { errorMessage } from "@/api/client";
import { m } from "@/api/mutations";
import { shell, useShell } from "./shellStore";

/** 后端规则（AccountStore.validatePassword）：≥ 10 位，至少两类字符，不能包含用户名 */
export function validateNewPassword(pw: string): string | null {
  if (pw.length < 10) return "密码长度至少 10 位";
  const classes = [/[a-z]/, /[A-Z]/, /\d/, /[^a-zA-Z0-9]/].filter((r) => r.test(pw)).length;
  if (classes < 2) return "需包含小写 / 大写 / 数字 / 符号中的任两类";
  return null;
}

export function ChangePasswordDialog() {
  const open = useShell((s) => s.passwordOpen);
  const [oldPw, setOld] = useState("");
  const [pw, setPw] = useState("");
  const [pw2, setPw2] = useState("");
  const [touched, setTouched] = useState(false);
  const mut = useMutation({ ...m.changePassword(), meta: { ...m.changePassword().meta, silentError: true } });
  useEffect(() => { if (open) { setOld(""); setPw(""); setPw2(""); setTouched(false); mut.reset(); }   }, [open]);

  const pwErr = touched ? validateNewPassword(pw) ?? (pw === oldPw && pw ? "新密码不能与旧密码相同" : null) : null;
  const pw2Err = touched && pw2 !== pw ? "两次输入不一致" : null;
  const submit = () => {
    setTouched(true);
    if (!oldPw || validateNewPassword(pw) || pw !== pw2 || pw === oldPw) return;
    mut.mutate({ oldPassword: oldPw, newPassword: pw }, { onSuccess: () => shell.closePassword() });
  };

  return (
    <Dialog
      isOpen={open}
      onClose={shell.closePassword}
      title="修改密码"
      foot={<><Button variant="ghost" onPress={shell.closePassword}>取消</Button><Button variant="primary" onPress={submit} loading={mut.isPending}>保存</Button></>}
    >
      <form onSubmit={(e) => { e.preventDefault(); submit(); }} style={{ marginTop: 14 }}>
        <Stack gap={14}>
          <Field label="当前密码" error={touched && !oldPw ? "请输入当前密码" : null}>
            <Input type="password" autoComplete="current-password" value={oldPw} onChange={(e) => setOld(e.target.value)} autoFocus />
          </Field>
          <Field label="新密码" help="至少 10 位，包含小写 / 大写 / 数字 / 符号中的任两类" error={pwErr}>
            <Input type="password" autoComplete="new-password" value={pw} onChange={(e) => setPw(e.target.value)} />
          </Field>
          <Field label="确认新密码" error={pw2Err}>
            <Input type="password" autoComplete="new-password" value={pw2} onChange={(e) => setPw2(e.target.value)} />
          </Field>
          {mut.isError && <Callout tone="danger">{errorMessage(mut.error)}</Callout>}
          <div style={{ fontSize: 12, color: "var(--text-3)" }}>保存后本设备保持登录，其他设备上的会话会被吊销。</div>
          <button type="submit" hidden />
        </Stack>
      </form>
    </Dialog>
  );
}
