/**
 * 总览页的插件小组件插槽（API-CONTRACT §7.1 widgets、§7.3）。
 * 归属：插件页面 agent 实现；总览页 agent 只负责在页面底部放置 <WidgetSlot />。
 * 没有可显示的小组件时渲染 null（总览不留空白区块）。
 * - manifest.widgets 按角色过滤；插件未启用（含重载中）时不显示
 * - size：sm 1 列 / md 2 列 / lg 整行（窄屏自动降列）
 * - 内容用 schema 渲染器渲染 GET /api/plugins/{id}/ui/widgets/{widget}/schema；底部链接到插件页
 * - 每个小组件单独错误边界：一个出错不影响其他
 */
import { Component, type ErrorInfo, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { Callout, Card, Icon, OwnerTag, Skeleton, cx } from "@xkbot/ui";
import type { PageSchema } from "@xkbot/plugin-sdk";
import { errorMessage } from "@/api/client";
import { q } from "@/api/queries";
import type { ManifestWidget, Role } from "@/api/types";
import { hasRole, useRole } from "@/auth/roles";
import { useShell } from "@/shell/shellStore";
import { InternalLink } from "./nav";
import { SchemaView } from "./schema/SchemaRenderer";
import s from "./WidgetSlot.module.css";

class WidgetBoundary extends Component<{ id: string; children: ReactNode }, { error: Error | null }> {
  state = { error: null as Error | null };
  static getDerivedStateFromError(error: Error) { return { error }; }
  componentDidCatch(e: Error, info: ErrorInfo) { console.error(`[widget ${this.props.id}] 渲染失败`, e, info.componentStack); }
  render() { return this.state.error ? <Callout tone="danger" title="小组件渲染失败">{this.state.error.message}</Callout> : this.props.children; }
}

function WidgetBody({ pluginId, widget, role }: { pluginId: string; widget: ManifestWidget; role: Role | null }) {
  const schema = useQuery(q.widgetSchema(pluginId, widget.id));
  if (schema.isPending) return <><Skeleton width={90} /><div style={{ height: 10 }} /><Skeleton width={120} height={28} /></>;
  if (schema.isError) return <Callout tone="warn" title="小组件加载失败">{errorMessage(schema.error)}</Callout>;
  return <SchemaView pluginId={pluginId} schema={schema.data as unknown as PageSchema} role={role} compact />;
}

export function WidgetSlot() {
  const { role } = useRole();
  const manifest = useQuery(q.manifest());
  const live = useShell((st) => st.pluginStates);
  const items = (manifest.data?.plugins ?? []).flatMap((p) =>
    live[p.id] && live[p.id] !== "enabled" ? [] : (p.widgets ?? []).filter((w) => hasRole(role, w.minRole)).map((w) => ({ p, w })));
  if (!items.length) return null;
  return (
    <section className={s.slot} aria-labelledby="xk-widget-slot-title">
      <div className={s.head}>
        <div>
          <h2 className={s.title} id="xk-widget-slot-title"><Icon name="plugin" />插件小组件</h2>
          <div className={s.sub}>插件通过 <code>widget(…)</code> 注册到总览插槽，由宿主统一排版</div>
        </div>
      </div>
      <div className={s.grid}>
        {items.map(({ p, w }) => {
          const link = w.link || `/p/${p.id}`;
          return (
            <div key={`${p.id}/${w.id}`} className={cx(s[w.size] ?? s.sm)}>
              <Card pluginOwned className={s.card} title={w.title} actions={<OwnerTag>{p.id}</OwnerTag>}
                foot={<div className={s.foot}><InternalLink to={link}>打开{p.name}<Icon name="arrow-r" size="sm" /></InternalLink></div>}>
                <WidgetBoundary id={`${p.id}/${w.id}`}><WidgetBody pluginId={p.id} widget={w} role={role} /></WidgetBoundary>
              </Card>
            </div>
          );
        })}
      </div>
    </section>
  );
}
