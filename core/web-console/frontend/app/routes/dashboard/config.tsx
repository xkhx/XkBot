import { useEffect, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, Settings, ShieldAlert } from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Separator } from "~/components/ui/separator"
import {
  fetchConfig,
  SENSITIVE_CONFIG_PATHS,
  UnauthorizedError,
  type ConfigDto,
} from "~/lib/api"
import { useRequireAdmin } from "~/lib/useRequireAdmin"
import { ErrorPanel } from "~/components/error-panel"

export function meta() {
  return [{ title: "配置 — XkBot" }]
}

export default function ConfigPage() {
  const navigate = useNavigate()
  const me = useRequireAdmin()
  const [config, setConfig] = useState<ConfigDto | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    if (!me) return
    let cancelled = false
    async function load() {
      try {
        const c = await fetchConfig()
        if (!cancelled) {
          setConfig(c)
          setError(null)
        }
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
          return
        }
        setError((err as Error).message)
      }
    }
    load()
    const id = setInterval(load, 10_000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [navigate, me, reloadKey])

  if (!me) {
    return (
      <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </CardContent>
        </Card>
      </div>
    )
  }

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <Settings className="size-5" /> 主配置（只读）
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          展示 `config.conf` 解析后的内容，敏感字段已脱敏。修改请在文件 + 重启后生效。
        </p>
      </header>

      {config === null ? (
        error ? (
          <ErrorPanel
            message={error}
            onRetry={() => {
              setError(null)
              setReloadKey((k) => k + 1)
            }}
          />
        ) : (
          <Card>
            <CardContent className="flex items-center justify-center gap-2 py-16">
              <Loader2 className="size-4 animate-spin" />
              <span className="text-muted-foreground text-sm">加载中…</span>
            </CardContent>
          </Card>
        )
      ) : (
        <div className="grid gap-4">
          <SectionCard title="数据库" path="database">
            <Row label="driver" value={config.database.driver} path="database.driver" />
            <Row label="url" value={config.database.url} path="database.url" mono />
            <Row label="user" value={config.database.user} path="database.user" />
            <Row label="password" value={config.database.password} path="database.password" />
            <Row label="pool.maxSize" value={config.database.pool.maxSize} path="database.pool.maxSize" />
            <Row
              label="pool.idleTimeoutMillis"
              value={config.database.pool.idleTimeoutMillis}
              path="database.pool.idleTimeoutMillis"
            />
          </SectionCard>

          <SectionCard title="权限" path="permission">
            <Row label="provider" value={config.permission.provider} path="permission.provider" />
            <Row
              label="luckperms.storageMethod"
              value={config.permission.luckperms.storageMethod}
              path="permission.luckperms.storageMethod"
            />
            <Row
              label="luckperms.autoDownloadDeps"
              value={config.permission.luckperms.autoDownloadDeps}
              path="permission.luckperms.autoDownloadDeps"
            />
            <Row
              label="insufficientMessage"
              value={config.permission.insufficientMessage}
              path="permission.insufficientMessage"
            />
          </SectionCard>

          <SectionCard title="命令" path="command">
            <Row
              label="prefixes"
              value={config.command.prefixes.join("  ")}
              path="command.prefixes"
              mono
            />
          </SectionCard>

          <SectionCard title="序列化" path="serialization">
            <Row label="binary" value={config.serialization.binary} path="serialization.binary" />
          </SectionCard>

          <SectionCard title="协议 - OneBot 正向 WS" path="protocol.onebot.forwardWs">
            <Row
              label="enabled"
              value={config.protocol.onebot.forwardWs.enabled}
              path="protocol.onebot.forwardWs.enabled"
            />
            <Row
              label="url"
              value={config.protocol.onebot.forwardWs.url}
              path="protocol.onebot.forwardWs.url"
              mono
            />
            <Row
              label="accessToken"
              value={config.protocol.onebot.forwardWs.accessToken}
              path="protocol.onebot.forwardWs.accessToken"
            />
            <Row
              label="botId"
              value={config.protocol.onebot.forwardWs.botId}
              path="protocol.onebot.forwardWs.botId"
            />
          </SectionCard>

          <SectionCard title="协议 - OneBot 反向 WS" path="protocol.onebot.reverseWs">
            <Row
              label="enabled"
              value={config.protocol.onebot.reverseWs.enabled}
              path="protocol.onebot.reverseWs.enabled"
            />
            <Row
              label="host"
              value={config.protocol.onebot.reverseWs.host}
              path="protocol.onebot.reverseWs.host"
            />
            <Row
              label="port"
              value={config.protocol.onebot.reverseWs.port}
              path="protocol.onebot.reverseWs.port"
            />
            <Row
              label="path"
              value={config.protocol.onebot.reverseWs.path}
              path="protocol.onebot.reverseWs.path"
            />
            <Row
              label="accessToken"
              value={config.protocol.onebot.reverseWs.accessToken}
              path="protocol.onebot.reverseWs.accessToken"
            />
          </SectionCard>

          <SectionCard title="协议 - OneBot 发送限流" path="protocol.onebot.sendRateLimit">
            <Row
              label="enabled"
              value={config.protocol.onebot.sendRateLimit.enabled}
              path="protocol.onebot.sendRateLimit.enabled"
            />
            <Row
              label="perSecond"
              value={config.protocol.onebot.sendRateLimit.perSecond}
              path="protocol.onebot.sendRateLimit.perSecond"
            />
            <Row
              label="burst"
              value={config.protocol.onebot.sendRateLimit.burst}
              path="protocol.onebot.sendRateLimit.burst"
            />
          </SectionCard>

          <SectionCard title="Web 控制台" path="webConsole">
            <Row label="enabled" value={config.webConsole.enabled} path="webConsole.enabled" />
            <Row label="host" value={config.webConsole.host} path="webConsole.host" />
            <Row label="port" value={config.webConsole.port} path="webConsole.port" />
            <Row
              label="adminToken"
              value={config.webConsole.adminToken}
              path="webConsole.adminToken"
            />
            <Row
              label="allowRemote"
              value={config.webConsole.allowRemote}
              path="webConsole.allowRemote"
            />
            <Row
              label="enableLogStream"
              value={config.webConsole.enableLogStream}
              path="webConsole.enableLogStream"
            />
          </SectionCard>

          <Card>
            <CardHeader>
              <CardTitle className="text-sm font-medium">冷却覆盖（cooldowns）</CardTitle>
            </CardHeader>
            <Separator />
            <CardContent className="p-0">
              {Object.keys(config.cooldowns).length === 0 ? (
                <div className="text-muted-foreground py-8 text-center text-sm">
                  暂无覆盖
                </div>
              ) : (
                <ul>
                  {Object.entries(config.cooldowns).map(([name, ov], i) => (
                    <li
                      key={name}
                      className={
                        i > 0
                          ? "border-border flex flex-col gap-1 border-t px-5 py-3"
                          : "flex flex-col gap-1 px-5 py-3"
                      }
                    >
                      <span className="font-mono text-sm">{name}</span>
                      <div className="text-muted-foreground flex flex-wrap gap-3 text-xs">
                        <span>window: {ov.window || "—"}</span>
                        <span>capacity: {ov.capacity || "—"}</span>
                        <span>
                          persistent:{" "}
                          {ov.persistent === null ? "—" : String(ov.persistent)}
                        </span>
                        <span>strategy: {ov.strategy || "—"}</span>
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </CardContent>
          </Card>
        </div>
      )}
    </div>
  )
}

function SectionCard({
  title,
  path: _path,
  children,
}: {
  title: string
  path: string
  children: React.ReactNode
}) {
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-sm font-medium">{title}</CardTitle>
      </CardHeader>
      <Separator />
      <CardContent className="px-5 py-3">
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-[180px_1fr]">{children}</div>
      </CardContent>
    </Card>
  )
}

function Row({
  label,
  value,
  path,
  mono = false,
}: {
  label: string
  value: string | number | boolean
  path: string
  mono?: boolean
}) {
  const isSensitive = SENSITIVE_CONFIG_PATHS.has(path)
  return (
    <>
      <div className="text-muted-foreground flex items-center gap-1.5 text-xs">
        <span>{label}</span>
        {isSensitive && (
          <Badge
            variant="outline"
            className="text-muted-foreground inline-flex h-4 items-center gap-0.5 px-1.5 text-[10px]"
            title="敏感字段，已脱敏"
          >
            <ShieldAlert className="size-2.5" />
            已脱敏
          </Badge>
        )}
      </div>
      <div
        className={
          mono
            ? "text-foreground/90 font-mono text-sm break-all"
            : "text-foreground/90 text-sm break-all"
        }
      >
        {renderValue(value)}
      </div>
    </>
  )
}

function renderValue(v: string | number | boolean): React.ReactNode {
  if (typeof v === "boolean") {
    return (
      <Badge
        variant="outline"
        className={
          v
            ? "border-emerald-500/30 text-emerald-700 dark:text-emerald-300"
            : "text-muted-foreground"
        }
      >
        {String(v)}
      </Badge>
    )
  }
  if (typeof v === "string" && v === "") {
    return <span className="text-muted-foreground italic">（空）</span>
  }
  return String(v)
}
