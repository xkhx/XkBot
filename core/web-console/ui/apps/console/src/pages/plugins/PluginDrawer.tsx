import { Link } from "@tanstack/react-router";
import { Badge, Button, Callout, Drawer, Empty, Icon, PluginAvatar, buttonClass, confirm, isIconName } from "@xkbot/ui";
import type { ManifestPage, PluginDto, UiManifest } from "@/api/types";
import { RequireRole } from "@/auth/roles";
import { StatusBadge } from "./StatusBadge";
import { RESOURCE_LABELS, dependencyInfo, resourceTotal, type PluginStatus } from "./status";
import type { usePluginActions } from "./usePluginStatus";
import s from "./Plugins.module.css";

interface Props {
  plugin: PluginDto | null;
  all: PluginDto[];
  statusOf: (p: PluginDto) => PluginStatus;
  actions: ReturnType<typeof usePluginActions>;
  manifest: UiManifest | undefined;
  onClose: () => void;
}

const TIER: Record<string, { label: string; tone: "default" | "info" | "plugin" }> = {
  auto: { label: "Tier 0 自动", tone: "default" },
  schema: { label: "Tier 1 声明式", tone: "info" },
  custom: { label: "Tier 2 自定义", tone: "plugin" },
};

export function PluginDrawer({ plugin, all, statusOf, actions, manifest, onClose }: Props) {
  // 关闭动画期间保留上一次的内容
  const p = plugin;
  return (
    <Drawer
      isOpen={!!p}
      onClose={onClose}
      title={p?.name || p?.id || ""}
      sub={p ? <><span className="mono">{p.id}</span> · v{p.version}{p.authors.length ? ` · ${p.authors.join(", ")}` : ""}</> : null}
      head={p ? <PluginAvatar name={p.name || p.id} size="lg" /> : null}
      foot={p ? <DrawerFoot p={p} st={statusOf(p)} actions={actions} firstPage={firstPageOf(p, manifest)} /> : null}
    >
      {p && <DrawerBody p={p} all={all} statusOf={statusOf} manifest={manifest} />}
    </Drawer>
  );
}

function pagesOf(p: PluginDto, manifest: UiManifest | undefined): ManifestPage[] {
  return [...(manifest?.plugins.find((x) => x.id === p.id)?.pages ?? [])].sort((a, b) => a.navOrder - b.navOrder);
}
function firstPageOf(p: PluginDto, manifest: UiManifest | undefined): string {
  return pagesOf(p, manifest)[0]?.id ?? "_about";
}

function DrawerBody({ p, all, statusOf, manifest }: { p: PluginDto; all: PluginDto[]; statusOf: Props["statusOf"]; manifest: UiManifest | undefined }) {
  const st = statusOf(p);
  const enabled = st.key === "enabled";
  const pages = enabled ? pagesOf(p, manifest) : [];
  const hidden = Math.max(0, (p.pages ?? 0) - pages.length);
  const deps = dependencyInfo(p, all, (x) => statusOf(x).key);
  const res = p.resources ?? {};

  return (
    <>
      <div className={s.badges}>
        <StatusBadge st={st} />
        {p.depends.map((d) => <Badge key={`h${d}`} outline>硬依赖 <span className="mono">{d}</span></Badge>)}
        {p.softDepends.map((d) => <Badge key={`s${d}`} outline>软依赖 <span className="mono">{d}</span></Badge>)}
      </div>
      {p.description && <p className={s.desc}>{p.description}</p>}
      {p.file && <div className={s.sub} style={{ marginTop: 6 }}>{p.file}</div>}

      <div className={s.callouts}>
        {st.key === "failed" && (
          <Callout tone="danger" icon="alert" title="加载失败">
            <span className="mono">{st.reason || "未知原因"}</span>
          </Callout>
        )}
        {deps.dependents.length > 0 && (
          <Callout tone="warn" icon="alert">
            {deps.dependents.map((d, i) => <span key={d.id}>{i > 0 && "、"}<b>{d.name || d.id}</b></span>)} 硬依赖此插件，卸载会被框架拒绝。
          </Callout>
        )}
        {deps.missingHard.length > 0 && (
          <Callout tone="danger" icon="alert">缺少硬依赖：{deps.missingHard.map((d) => <Badge key={d} outline mono>{d}</Badge>)}，插件无法加载。</Callout>
        )}
        {deps.missingSoft.length > 0 && (
          <Callout tone="info" icon="info">软依赖未启用：{deps.missingSoft.map((d) => <Badge key={d} outline mono>{d}</Badge>)}，相关功能不可用。</Callout>
        )}
      </div>

      <div className={s.section}><Icon name="layers" />Web 页面</div>
      {enabled ? (
        <div className={s.pageList}>
          {pages.map((pg) => (
            <PageRow key={pg.id} pluginId={p.id} id={pg.id} title={pg.title} icon={pg.icon} tier={pg.kind} />
          ))}
          <PageRow pluginId={p.id} id="_about" title="插件概览（自动页）" icon="info" tier="auto" />
        </div>
      ) : (
        <Empty framed icon="layers" title="插件未加载，没有可用页面" />
      )}
      {hidden > 0 && <div className={s.faint} style={{ fontSize: "var(--fs-xs)", marginTop: 6 }}>另有 {hidden} 个页面需要更高角色才能查看</div>}

      <div className={s.section}><Icon name="box" />资源作用域（卸载时自动回收）</div>
      <div className={s.res}>
        {RESOURCE_LABELS.map(([k, label]) => {
          const v = res[k] ?? 0;
          return (
            <div key={k} className={s.resItem}>
              <div className={s.resLabel}>{label}</div>
              <div className={`${s.resValue} ${v ? "" : s.resZero}`}>{v}</div>
            </div>
          );
        })}
      </div>

      <div className={s.section}><Icon name="key" />权限节点</div>
      {p.permissions.length ? (
        <div className={s.badges}>{p.permissions.map((n) => <Badge key={n} outline mono>{n}</Badge>)}</div>
      ) : (
        <span className={s.faint}>未声明权限节点</span>
      )}

      {p.commands && p.commands.length > 0 && (
        <>
          <div className={s.section}><Icon name="terminal" />命令</div>
          <div className={s.cmds}>{p.commands.map((c) => `/${c}`).join("  ")}</div>
        </>
      )}
    </>
  );
}

function PageRow({ pluginId, id, title, icon, tier }: { pluginId: string; id: string; title: string; icon: string | null; tier: string }) {
  const t = TIER[tier] ?? TIER.auto;
  return (
    <Link to="/p/$pluginId/$" params={{ pluginId, _splat: id }} className={s.pageLink}>
      <Icon name={isIconName(icon) ? icon : "layers"} />
      <div className={s.pageMain}>
        <div className={s.pageTitle}>{title}</div>
        <div className={s.sub}>/p/{pluginId}/{id}</div>
      </div>
      <Badge tone={t.tone}>{t.label}</Badge>
      <Icon name="chev-r" />
    </Link>
  );
}

function DrawerFoot({ p, st, actions, firstPage }: { p: PluginDto; st: PluginStatus; actions: Props["actions"]; firstPage: string }) {
  const unload = () =>
    void confirm({
      title: `卸载插件 ${p.name || p.id}`,
      body: (
        <>将调用 onDisable 并回收其命令、监听器、服务与 Web 页面（共 {resourceTotal(p)} 项）。正在查看这些页面的用户会看到「插件已卸载」。</>
      ),
      danger: true,
      typeToConfirm: p.id,
      okText: "卸载",
      onConfirm: () => actions.unload.mutateAsync(p.id),
    });

  const open = (
    <Link to="/p/$pluginId/$" params={{ pluginId: p.id, _splat: firstPage }} className={buttonClass({ variant: "primary" })}>
      <Icon name="external" />打开插件页
    </Link>
  );

  return (
    <div className={s.foot}>
      {st.key === "enabled" ? (
        <>
          <RequireRole min="admin">
            <Button variant="danger" icon="power" onPress={unload}>卸载</Button>
          </RequireRole>
          <span className={s.footSpacer} />
          <RequireRole min="admin">
            <Button icon="refresh" onPress={() => actions.reload.mutate(p.id)} loading={actions.busy(p.id)}>重载</Button>
          </RequireRole>
          {open}
        </>
      ) : st.key === "reloading" ? (
        <>
          <span className={s.footSpacer} />
          <Button icon="refresh" isDisabled loading>重载中</Button>
        </>
      ) : (
        <>
          <span className={s.footSpacer} />
          <RequireRole min="admin" fallback={<span className={s.faint}>插件{st.label}，加载需要管理员角色</span>}>
            <Button variant="primary" icon="play" onPress={() => actions.load.mutate(p.id)} loading={actions.busy(p.id)}>
              {st.key === "failed" ? "重新加载" : "加载插件"}
            </Button>
          </RequireRole>
        </>
      )}
    </div>
  );
}
