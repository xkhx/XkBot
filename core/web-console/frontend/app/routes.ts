import { type RouteConfig, index, route } from "@react-router/dev/routes"

export default [
  index("routes/login.tsx"),
  route("dashboard", "routes/dashboard.tsx", [
    index("routes/dashboard/status.tsx"),
    route("logs", "routes/dashboard/logs.tsx"),
    route("plugins", "routes/dashboard/plugins.tsx"),
    route("groups", "routes/dashboard/groups.tsx"),
    route("permissions", "routes/dashboard/permissions.tsx"),
    route("cooldowns", "routes/dashboard/cooldowns.tsx"),
    route("exec", "routes/dashboard/exec.tsx"),
    route("audit", "routes/dashboard/audit.tsx"),
    route("config", "routes/dashboard/config.tsx"),
    route("account", "routes/dashboard/account.tsx"),
    route("accounts", "routes/dashboard/accounts.tsx"),
  ]),
] satisfies RouteConfig
