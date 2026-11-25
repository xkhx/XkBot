import { useEffect, useRef, useState, type FormEvent } from "react";
import { getRouteApi, useRouter } from "@tanstack/react-router";
import { Button, Callout, Field, Icon, Input } from "@xkbot/ui";
import { errorMessage, isApiError } from "@/api/client";
import { login, safeNext } from "@/auth/session";
import { useStarfield } from "./starfield";
import s from "./Login.module.css";

const route = getRouteApi("/login");

export function LoginPage() {
  const { next } = route.useSearch();
  const router = useRouter();
  const canvas = useRef<HTMLCanvasElement>(null);
  useStarfield(canvas);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<{ tone: "danger" | "warn"; text: string } | null>(null);
  const userRef = useRef<HTMLInputElement>(null);
  const passRef = useRef<HTMLInputElement>(null);
  const https = location.protocol === "https:";

  useEffect(() => { document.title = "登录 · XkBot 控制台"; userRef.current?.focus(); }, []);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!username.trim() || !password) { setErr({ tone: "danger", text: "请输入用户名和密码" }); return; }
    setBusy(true); setErr(null);
    try {
      await login(username.trim(), password);
      router.history.push(safeNext(next));
    } catch (ex) {
      setBusy(false);
      setPassword("");
      if (isApiError(ex) && ex.kind === "rate_limited") setErr({ tone: "warn", text: `${ex.message}。该来源已被临时限流，请稍后再试。` });
      else setErr({ tone: "danger", text: errorMessage(ex) });
      passRef.current?.focus();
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
        <h1>登录控制台</h1>
        <p className={s.lead}>使用 Web 账号登录。连续失败会被限流，异常来源会被临时封禁。</p>
        <div className={s.fields}>
          <Field label="用户名">
            <Input ref={userRef} autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} spellCheck={false} autoCapitalize="off" />
          </Field>
          <Field label="密码">
            <Input ref={passRef} type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
          </Field>
          {err && <Callout tone={err.tone}>{err.text}</Callout>}
          <Button type="submit" variant="primary" block loading={busy} className={s.submit}>{busy ? "验证中…" : "登录"}</Button>
        </div>
        <div className={s.foot}>
          {https
            ? <span><Icon name="lock" size="sm" />HTTPS 加密连接</span>
            : <span className={location.hostname === "127.0.0.1" || location.hostname === "localhost" ? undefined : s.insecure}><Icon name={location.hostname === "127.0.0.1" || location.hostname === "localhost" ? "info" : "alert"} size="sm" />HTTP · {location.host}</span>}
          <span>XkBot Console v2</span>
        </div>
      </form>
    </div>
  );
}
