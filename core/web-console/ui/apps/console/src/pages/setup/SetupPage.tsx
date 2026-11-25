/**
 * 首次初始化 /setup：账号表为空时，用启动日志里的安装码创建第一个超级管理员，成功后直接登录。
 * 已初始化时路由 beforeLoad 会跳回 /login；提交时遇到 409（期间被别人初始化）同样回登录页。
 */
import { useEffect, useRef, useState, type FormEvent } from "react";
import { useRouter } from "@tanstack/react-router";
import { Button, Callout, Field, Icon, Input, toast } from "@xkbot/ui";
import { errorMessage, isApiError } from "@/api/client";
import { completeSetup } from "@/auth/session";
import { USERNAME_RE } from "@/pages/accounts/model";
import { validateNewPassword } from "@/shell/ChangePasswordDialog";
import { useStarfield } from "@/pages/login/starfield";
import s from "@/pages/login/Login.module.css";

export function SetupPage() {
  const router = useRouter();
  const canvas = useRef<HTMLCanvasElement>(null);
  useStarfield(canvas);
  const codeRef = useRef<HTMLInputElement>(null);
  const [code, setCode] = useState("");
  const [username, setUsername] = useState("");
  const [pw, setPw] = useState("");
  const [pw2, setPw2] = useState("");
  const [touched, setTouched] = useState(false);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<{ tone: "danger" | "warn"; text: string } | null>(null);
  const https = location.protocol === "https:";
  const local = location.hostname === "127.0.0.1" || location.hostname === "localhost";

  useEffect(() => { document.title = "初始化 · XkBot 控制台"; codeRef.current?.focus(); }, []);

  const name = username.trim();
  const codeErr = code.trim() ? null : "请输入安装码";
  const userErr = USERNAME_RE.test(name) ? null : "3–30 位字母、数字、_ 或 -";
  const pwErr = validateNewPassword(pw) ?? (pw && pw.toLowerCase() === name.toLowerCase() ? "密码不能与用户名相同" : null);
  const pw2Err = pw2 === pw ? null : "两次输入的密码不一致";

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setTouched(true);
    if (codeErr || userErr || pwErr || pw2Err) return;
    setBusy(true); setErr(null);
    try {
      await completeSetup(code.trim(), name, pw);
      toast("初始化完成", { desc: `已创建超级管理员 ${name}`, kind: "ok" });
      router.history.push("/overview");
    } catch (ex) {
      setBusy(false);
      if (isApiError(ex) && ex.status === 409) {
        toast("控制台已初始化", { desc: "请使用已有账号登录", kind: "info" });
        void router.navigate({ to: "/login" });
        return;
      }
      if (isApiError(ex) && ex.kind === "rate_limited") setErr({ tone: "warn", text: `${ex.message}。该来源已被临时限流。` });
      else setErr({ tone: "danger", text: errorMessage(ex) });
    }
  };

  return (
    <div className={s.login} data-theme="dark">
      <canvas ref={canvas} className={s.stars} aria-hidden />
      <form className={s.card} onSubmit={submit} noValidate>
        <div className={s.brand}>
          <span className={s.mark}><Icon name="star" filled /></span>
          <div><div className={s.name}>XkBot</div><div className={s.sub}>Console</div></div>
        </div>
        <h1>初始化控制台</h1>
        <p className={s.lead}>还没有任何账号。填写 XkBot 启动日志里的安装码，设置超级管理员的用户名和密码。</p>
        <div className={s.fields}>
          <Field label="安装码" help="在启动日志中，形如 ABCD-EFGH-JKLM-NPQR；重启后会重新生成" error={touched ? codeErr : null}>
            <Input ref={codeRef} mono value={code} onChange={(e) => setCode(e.target.value)} placeholder="XXXX-XXXX-XXXX-XXXX"
              autoComplete="off" spellCheck={false} autoCapitalize="characters" />
          </Field>
          <Field label="用户名" error={touched ? userErr : null}>
            <Input autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} spellCheck={false} autoCapitalize="off" />
          </Field>
          <Field label="密码" help="至少 10 位，包含小写 / 大写 / 数字 / 符号中的任两类" error={touched ? pwErr : null}>
            <Input type="password" autoComplete="new-password" value={pw} onChange={(e) => setPw(e.target.value)} />
          </Field>
          <Field label="确认密码" error={touched ? pw2Err : null}>
            <Input type="password" autoComplete="new-password" value={pw2} onChange={(e) => setPw2(e.target.value)} />
          </Field>
          {err && <Callout tone={err.tone}>{err.text}</Callout>}
          <Button type="submit" variant="primary" block loading={busy} className={s.submit}>{busy ? "创建中…" : "创建管理员并登录"}</Button>
        </div>
        <div className={s.foot}>
          {https
            ? <span><Icon name="lock" size="sm" />HTTPS 加密连接</span>
            : <span className={local ? undefined : s.insecure}><Icon name={local ? "info" : "alert"} size="sm" />HTTP · {location.host}</span>}
          <span>XkBot Console v2</span>
        </div>
      </form>
    </div>
  );
}
