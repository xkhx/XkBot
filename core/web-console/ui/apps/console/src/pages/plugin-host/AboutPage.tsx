/**
 * Tier 0 · 自动页 /p/{id}/_about（DESIGN §3.10）：插件不用写任何前端代码，
 * 内容来自 /api/plugins（描述、命令、权限节点、资源）、/api/cooldowns、配置表单与 Plugin.{id} 日志。
 */
import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, CodeBlock, Dialog, Empty, Grid, Icon, Input, KV, LogLine, LogView, Skeleton } from "@xkbot/ui";
import { api } from "@/api/endpoints";
import { q } from "@/api/queries";
import type { ExecCommandResult, PluginDto } from "@/api/types";
import { RequireRole } from "@/auth/roles";
import { PluginConfigForm } from "@/features/plugin-config/PluginConfigForm";
import { InternalLink } from "@/features/plugin-host/nav";
import { matchesPluginLogger, pluginLogsHref } from "@/features/plugin-host/loggerMatch";
import s from "./PluginHost.module.css";

const RES_LABEL: Record<string, string> = { command: "命令", listener: "监听器", task: "任务", service: "服务", web: "Web 注册项", other: "其他" };
const EXEC_LABEL: Record<ExecCommandResult["status"], [string, "ok" | "warn" | "danger" | "default"]> = {
  executed: ["已执行", "ok"], not_matched: ["未匹配命令", "warn"], cooling: ["冷却中", "warn"], failed: ["执行失败", "danger"],
};

function TryRunDialog({ cmd, onClose }: { cmd: string | null; onClose: () => void }) {
  const [text, setText] = useState("");
  const [last, setLast] = useState<string | null>(null);
  if (cmd !== null && last !== cmd) { setLast(cmd); setText(`/${cmd} `); }
  const run = useMutation({ mutationFn: (payload: string) => api.exec(payload), meta: { errorTitle: "试运行失败" } });
  const r = run.data;
  return (
    <Dialog isOpen={cmd !== null} onClose={() => { run.reset(); onClose(); }} title="试运行命令" icon={<Icon name="terminal" />}
      foot={<>
        <Button variant="ghost" onPress={() => { run.reset(); onClose(); }}>关闭</Button>
        <Button variant="primary" icon="play" loading={run.isPending} isDisabled={!text.trim()} onPress={() => run.mutate(text.trim())}>执行</Button>
      </>}>
      <form onSubmit={(e) => { e.preventDefault(); if (text.trim()) run.mutate(text.trim()); }}>
        <Input mono aria-label="命令" value={text} onChange={(e) => setText(e.target.value)} autoFocus />
      </form>
      <div className={s.execOut}>
        <div className={s.execMeta}><Icon name="audit" size="sm" />以控制台身份执行（POST /api/exec），会写入审计日志</div>
        {r && (
          <>
            <div className={s.execMeta}>
              <Badge tone={EXEC_LABEL[r.status][1]}>{EXEC_LABEL[r.status][0]}</Badge>
              <span>{r.elapsedMs} ms</span>
              {r.remainMillis != null && <span>剩余冷却 {Math.ceil(r.remainMillis / 1000)} 秒</span>}
            </div>
            {r.errorMessage && <Callout tone="danger">{r.errorMessage}</Callout>}
            {r.output.length > 0 && <CodeBlock maxHeight={220}>{r.output.join("\n")}</CodeBlock>}
          </>
        )}
      </div>
    </Dialog>
  );
}

function PluginLogs({ pluginId }: { pluginId: string }) {
  const logs = useQuery({ ...q.recentLogs(500), refetchInterval: 5000 });
  const rows = (logs.data ?? [])
    .filter((l) => matchesPluginLogger(l.logger, pluginId))
    .slice(-8)
    .reverse();
  return (
    <Card title="插件日志" icon="logs" sub={<>Logger <code>{`Plugin.${pluginId}`}</code></>} flush
      actions={<InternalLink to={pluginLogsHref(pluginId)} className={s.cardLink}>实时日志<Icon name="chev-r" size="sm" /></InternalLink>}>
      <LogView compact maxHeight={300} aria-label={`${pluginId} 日志`} style={{ margin: "0 var(--pad-card) 10px" }}>
        {logs.isPending ? <Skeleton width="100%" height={60} />
          : rows.length ? rows.map((l, i) => <LogLine key={i} time={l.time} level={l.level} logger={l.logger} message={l.message} />)
          : <Empty icon="logs" title="最近没有该插件的日志" />}
      </LogView>
    </Card>
  );
}

export function AboutPage({ plugin }: { plugin: PluginDto }) {
  const id = plugin.id;
  const cooldowns = useQuery(q.cooldowns());
  const [tryCmd, setTryCmd] = useState<string | null>(null);
  const commands = plugin.commands ?? [];
  const rules = (cooldowns.data ?? []).filter((r) => r.name === id || r.name.startsWith(`${id}.`));
  const resources = Object.entries(plugin.resources ?? {}).filter(([, n]) => (n ?? 0) > 0);

  return (
    <div className={s.body}>
      <Callout tone="info">
        这一页<b>不需要插件写任何前端代码</b>：内容来自 <code>xkbot-plugin.json</code>、资源作用域登记的命令、冷却规则、配置数据类与 <code>Plugin.{id}</code> 日志。
      </Callout>
      <Grid cols={2}>
        <Card title="命令" icon="terminal" sub={`${commands.length} 个`} flush>
          {commands.length ? commands.map((c) => (
            <div key={c} className={s.cmdRow}>
              <span className={`${s.cmdName} ${s.grow}`}>/{c}</span>
              <RequireRole min="admin"><Button size="sm" variant="ghost" icon="play" onPress={() => setTryCmd(c)}>试运行</Button></RequireRole>
            </div>
          )) : <div className={s.listEmpty}>该插件没有注册命令</div>}
        </Card>
        <Card title="权限节点" icon="key" sub={`${plugin.permissions.length} 个`} flush
          actions={<InternalLink to="/permissions" className={s.cardLink}>权限管理<Icon name="chev-r" size="sm" /></InternalLink>}>
          {plugin.permissions.length ? plugin.permissions.map((n) => <div key={n} className={s.cmdRow}><span className={s.cmdName}>{n}</span></div>)
            : <div className={s.listEmpty}>未声明权限节点</div>}
        </Card>
        <Card title="冷却规则" icon="timer" flush actions={<InternalLink to="/cooldowns" className={s.cardLink}>冷却管理<Icon name="chev-r" size="sm" /></InternalLink>}>
          {cooldowns.isPending ? <div className={s.listEmpty}><Skeleton width="60%" /></div>
            : rules.length ? rules.map((r) => (
              <div key={r.name} className={s.cmdRow}>
                <span className={`${s.cmdName} ${s.grow}`}>{r.name}</span>
                <Badge tone={r.activeEntries.length ? "warn" : "default"}>{r.activeEntries.length} 个生效中</Badge>
              </div>
            )) : <div className={s.listEmpty}>未声明冷却规则</div>}
        </Card>
        <Card title="基本信息" icon="info">
          <KV keyWidth="96px" items={[
            { k: "版本", v: <code>{plugin.version}</code> },
            { k: "作者", v: plugin.authors.join("、") || "—" },
            { k: "文件", v: plugin.file ? <code style={{ overflowWrap: "anywhere" }}>{plugin.file}</code> : "—" },
            { k: "硬依赖", v: plugin.depends.length ? plugin.depends.map((d) => <InternalLink key={d} to={`/p/${d}/_about`} className={s.cardLink} style={{ marginRight: 8 }}>{d}</InternalLink>) : "无" },
            { k: "软依赖", v: plugin.softDepends.join("、") || "无" },
            { k: "资源", v: resources.length ? resources.map(([k, n]) => `${RES_LABEL[k] ?? k} ${n}`).join(" · ") : "—" },
          ]} />
        </Card>
      </Grid>
      <Card title="配置" icon="sliders" actions={<InternalLink to={`/config/plugin/${encodeURIComponent(id)}`} className={s.cardLink}>在配置页编辑<Icon name="chev-r" size="sm" /></InternalLink>}>
        <PluginConfigForm pluginId={id} compact />
      </Card>
      <PluginLogs pluginId={id} />
      <TryRunDialog cmd={tryCmd} onClose={() => setTryCmd(null)} />
    </div>
  );
}
