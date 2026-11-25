import { useEffect, useRef, type ReactNode } from "react";
import { Link, getRouteApi } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Grid, PageHeader, Skeleton, cx, type IconName } from "@xkbot/ui";
import { q } from "@/api";
import { ConfigTabs } from "./ConfigTabs";
import { flatten, SECTIONS, type Row } from "./model";
import s from "./Config.module.css";

const route = getRouteApi("/_app/config");

export function ConfigPage() {
  const { section } = route.useSearch();
  const config = useQuery(q.config());
  const overrides = Object.entries(config.data?.cooldowns ?? {});

  return (
    <>
      <PageHeader
        title="配置"
        description={<>主配置只读，修改需编辑运行目录下的 <code>config.conf</code> 后重启；插件配置由数据类自动生成表单，保存后经 ConfigStore 写回并热重载。</>}
      />
      <ConfigTabs />
      {config.isError ? (
        <Callout tone="danger" icon="alert" title="主配置加载失败" actions={<Button size="sm" onPress={() => void config.refetch()}>重试</Button>}>{config.error.message}</Callout>
      ) : (
        <Grid cols={2}>
          {SECTIONS.map((sec) => (
            <SectionCard key={sec.id} id={sec.id} title={sec.title} icon={sec.icon} prefix={sec.prefix} highlight={section === sec.id}
              rows={config.data ? flatten(config.data[sec.id]) : null} />
          ))}
          {overrides.length > 0 && (
            <SectionCard id="cooldowns" title="冷却覆盖" icon="timer" prefix="xkbot.cooldowns" highlight={section === "cooldowns"}
              rows={overrides.flatMap(([name, o]) => flatten(o, name))}
              extra={<Link to="/cooldowns" className={s.faint} style={{ fontSize: "var(--fs-xs)" }}>查看活跃冷却 →</Link>} />
          )}
        </Grid>
      )}
    </>
  );
}

function SectionCard({ id, title, icon, prefix, rows, highlight, extra }: {
  id: string; title: string; icon: IconName; prefix: string; rows: Row[] | null; highlight: boolean; extra?: ReactNode;
}) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => { if (highlight && rows) ref.current?.scrollIntoView({ block: "start" }); }, [highlight, rows]);
  const secrets = rows?.filter((r) => r.secret).length ?? 0;
  return (
    <div ref={ref} id={`config-${id}`} className={cx(highlight && s.highlight)} style={{ minWidth: 0 }}>
      <Card
        title={title}
        icon={icon}
        sub={<span className={s.mono}>{prefix}</span>}
        actions={<>{extra}{secrets > 0 && <Badge icon="lock">{secrets} 项已脱敏</Badge>}</>}
      >
        {rows ? (
          <dl className={s.kv}>
            {rows.map((r) => (
              <Pair key={r.key} row={r} />
            ))}
          </dl>
        ) : (
          <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>{[0, 1, 2, 3].map((i) => <Skeleton key={i} width="100%" height={18} />)}</div>
        )}
      </Card>
    </div>
  );
}

function Pair({ row }: { row: Row }) {
  return (
    <>
      <dt>{row.key}</dt>
      <dd><Value row={row} /></dd>
    </>
  );
}

function Value({ row: { value: v, secret } }: { row: Row }) {
  if (secret) {
    const set = typeof v === "string" && v !== "";
    return (
      <span className={s.val}>
        {set ? <span className={s.mono}>{String(v)}</span> : <span className={s.faint}>未设置</span>}
        <Badge icon="lock">已脱敏</Badge>
      </span>
    );
  }
  if (typeof v === "boolean") return <Badge tone={v ? "ok" : "default"} mono>{String(v)}</Badge>;
  if (Array.isArray(v)) return v.length ? <span className={s.badges}>{v.map((x, i) => <Badge key={i} outline mono>{String(x)}</Badge>)}</span> : <span className={s.faint}>（空）</span>;
  if (v === null || v === undefined || v === "") return <span className={s.faint}>未设置</span>;
  if (typeof v === "object") return <span className={s.faint}>（空）</span>;
  return <span className={s.mono}>{String(v)}</span>;
}
