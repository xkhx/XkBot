import { useEffect, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, Terminal } from "lucide-react"

import { Button } from "~/components/ui/button"
import { Input } from "~/components/ui/input"
import { Label } from "~/components/ui/label"
import { ThemeToggle } from "~/components/theme-toggle"
import { getToken, setToken, clearToken } from "~/lib/auth"
import { login, verifyToken, UnauthorizedError } from "~/lib/api"

export function meta() {
  return [{ title: "登录 — XkBot" }]
}

export default function Login() {
  const [username, setUsername] = useState("")
  const [password, setPassword] = useState("")
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const navigate = useNavigate()

  // 已有有效 token 直接跳转
  useEffect(() => {
    const existing = getToken()
    if (!existing) return
    let cancelled = false
    ;(async () => {
      try {
        const ok = await verifyToken()
        if (cancelled) return
        if (ok) navigate("/dashboard", { replace: true })
        else clearToken()
      } catch {
        // 网络错误等：让用户在登录页重试
      }
    })()
    return () => {
      cancelled = true
    }
  }, [navigate])

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault()
    if (!username.trim() || !password) {
      setError("请输入用户名和密码")
      return
    }
    setPending(true)
    setError(null)
    try {
      const resp = await login(username.trim(), password)
      if (!resp.ok || !resp.token) {
        setError(resp.message || "登录失败")
        setPending(false)
        return
      }
      setToken(resp.token)
      // 二次确认 token 真能访问 me；防御后端短暂不一致状态
      const ok = await verifyToken()
      if (!ok) {
        clearToken()
        setError("登录后会话校验失败，请重试")
        setPending(false)
        return
      }
      navigate("/dashboard", { replace: true })
    } catch (err) {
      clearToken()
      setError(
        err instanceof UnauthorizedError
          ? "用户名或密码错误"
          : `连接失败: ${(err as Error).message}`,
      )
      setPending(false)
    }
  }

  return (
    <div className="bg-background relative flex min-h-svh items-center justify-center px-6">
      {/* 右上角主题切换 */}
      <div className="absolute top-4 right-4 z-10">
        <ThemeToggle />
      </div>

      {/* 背景装饰：极淡的同心圆光晕 + 1px 网格 */}
      <div
        aria-hidden
        className="pointer-events-none absolute inset-0 overflow-hidden"
      >
        <div className="absolute top-1/2 left-1/2 size-[640px] -translate-x-1/2 -translate-y-1/2 rounded-full bg-[radial-gradient(circle_at_center,oklch(0.3_0_0/0.6),transparent_70%)] dark:bg-[radial-gradient(circle_at_center,oklch(0.4_0_0/0.4),transparent_70%)]" />
        <div className="absolute inset-0 bg-[linear-gradient(to_right,oklch(0_0_0/0.04)_1px,transparent_1px),linear-gradient(to_bottom,oklch(0_0_0/0.04)_1px,transparent_1px)] bg-[size:40px_40px] dark:bg-[linear-gradient(to_right,oklch(1_0_0/0.04)_1px,transparent_1px),linear-gradient(to_bottom,oklch(1_0_0/0.04)_1px,transparent_1px)]" />
      </div>

      <form
        onSubmit={handleSubmit}
        className="bg-card relative w-full max-w-sm rounded-2xl border p-8 shadow-2xl shadow-black/5 dark:shadow-black/30"
      >
        <div className="mb-8 flex flex-col items-center gap-3">
          <div className="bg-primary text-primary-foreground flex size-10 items-center justify-center rounded-xl">
            <Terminal className="size-5" />
          </div>
          <div className="text-center">
            <h1 className="text-foreground text-xl font-semibold tracking-tight">
              XkBot
            </h1>
            <p className="text-muted-foreground mt-1 text-sm">管理控制台</p>
          </div>
        </div>

        <div className="space-y-4">
          <div className="space-y-2">
            <Label htmlFor="username">用户名</Label>
            <Input
              id="username"
              type="text"
              autoComplete="username"
              autoFocus
              placeholder="admin"
              value={username}
              onChange={(e) => {
                setUsername(e.target.value)
                setError(null)
              }}
              disabled={pending}
              aria-invalid={error ? true : undefined}
            />
          </div>

          <div className="space-y-2">
            <Label htmlFor="password">密码</Label>
            <Input
              id="password"
              type="password"
              autoComplete="current-password"
              placeholder="账号密码"
              value={password}
              onChange={(e) => {
                setPassword(e.target.value)
                setError(null)
              }}
              disabled={pending}
              aria-invalid={error ? true : undefined}
            />
          </div>

          {error && (
            <p className="text-destructive text-xs" role="alert">
              {error}
            </p>
          )}

          <Button type="submit" size="lg" disabled={pending} className="w-full">
            {pending && <Loader2 className="size-4 animate-spin" />}
            {pending ? "登录中…" : "登录"}
          </Button>
        </div>

        <p className="text-muted-foreground mt-6 text-center text-xs">
          首次登录请用 admin 账号；启动日志中会打印初始密码
        </p>
      </form>
    </div>
  )
}
