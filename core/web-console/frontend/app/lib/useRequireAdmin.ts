import { useEffect, useState } from "react"
import { useNavigate } from "react-router"

import { fetchMe, UnauthorizedError, type MeDto } from "~/lib/api"
import { clearToken } from "~/lib/auth"

/**
 * 页面级 admin 路由守卫。
 *
 * - 拉一次 `/api/auth/me`：未登录 → 跳登录页；非 admin / 非 superadmin → 跳回 /dashboard
 * - 返回 `me`：为 null 时表示尚未确认身份，页面应渲染 loading 占位，避免非 admin 内容闪现
 *
 * 后端对应路由已用 `verifyAdmin` 强校验（403），本守卫只是体验层，避免普通用户
 * 看到点了会报错的纯 admin 页面。superadmin 自动满足 admin 权限要求。
 */
export function useRequireAdmin(): MeDto | null {
  const navigate = useNavigate()
  const [me, setMe] = useState<MeDto | null>(null)

  useEffect(() => {
    let cancelled = false
    ;(async () => {
      try {
        const m = await fetchMe()
        if (cancelled) return
        if (m.role !== "admin" && m.role !== "superadmin") {
          navigate("/dashboard", { replace: true })
          return
        }
        setMe(m)
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          clearToken()
          navigate("/", { replace: true })
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [navigate])

  return me
}
