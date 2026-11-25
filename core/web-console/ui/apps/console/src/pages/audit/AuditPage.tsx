import { useEffect, useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Chip, Empty, PageHeader, Search, Segmented, Table, format, type Column } from "@xkbot/ui";
import { q, qk, errorMessage } from "@/api";
import type { AuditEntry, AuditQuery } from "@/api/types";
import { useEvent } from "@/realtime/events";
import { actorLabel, filterAudit, prependAudit, sourceLabel } from "./auditModel";
import s from "./Audit.module.css";

const route = getRouteApi("/_app/audit");
const MEMORY_LIMIT = 500;
const PAGE_SIZE = 50;

export function AuditPage() {
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const client = useQueryClient();
  const persistent = search.source === "persistent";
  const page = search.page ?? 0;
  const [text, setText] = useState(search.q ?? "");
  const [fresh, setFresh] = useState<Set<number>>(() => new Set());

  const setSearch = (patch: Partial<typeof search>, replace = false) => navigate({ search: (prev) => ({ ...prev, ...patch }), replace });

  // 搜索走服务端（target / message 包含匹配）：输入停顿 300 ms 后写进地址栏
  useEffect(() => { setText(search.q ?? ""); }, [search.q]);
  useEffect(() => {
    const v = text.trim() || undefined;
    if (v === search.q) return;
    const t = setTimeout(() => setSearch({ q: v, page: undefined }, true), 300);
    return () => clearTimeout(t);
  }, [text]); // 只随输入变化；search.q 变化由上一个 effect 回填

  const query: AuditQuery = persistent
    ? { source: "persistent", limit: PAGE_SIZE, offset: page * PAGE_SIZE, type: search.type, q: search.q }
    : { limit: MEMORY_LIMIT, type: search.type, q: search.q };
  const res = useQuery({ ...q.audit(query), placeholderData: keepPreviousData });

  // 实时追加（内存来源）：先插入缓存立即显示，随后事件失效触发的重取会对齐服务端
  useEvent("audit.appended", (e) => {
    if (persistent || !e) return;
    if (search.type && !e.type.startsWith(search.type)) return;
    if (search.q && !`${e.target} ${e.message}`.toLowerCase().includes(search.q.toLowerCase())) return;
    client.setQueryData<AuditEntry[]>(qk.audit.list(query), (prev) => prependAudit(prev, e, MEMORY_LIMIT));
    setFresh((f) => new Set(f).add(e.id));
  });

  const all = res.data ?? [];
  const rows = useMemo(() => filterAudit(all, { filter: search.filter, from: search.from }), [all, search.filter, search.from]);
  const sources = useMemo(() => [...new Set(["web", "console", ...all.map((a) => a.source)])], [all]);
  const hasNext = persistent && all.length === PAGE_SIZE;

  const columns: Column<AuditEntry>[] = [
    { key: "time", header: "时间", nowrap: true, width: 128, sortValue: (a) => a.timeMs,
      cell: (a) => <><span className="num">{format.datetime(a.timeMs)}</span><div className={s.sub}>{format.relative(a.timeMs)}</div></> },
    { key: "source", header: "来源", nowrap: true, hideOnMobile: true, cell: (a) => <Badge outline>{sourceLabel(a.source)}</Badge> },
    { key: "actor", header: "执行者", nowrap: true, sortValue: (a) => actorLabel(a),
      cell: (a) => a.actor ? <span className="mono">{actorLabel(a)}</span> : <span className="faint">系统</span> },
    { key: "type", header: "类型", mono: true, nowrap: true, sortValue: (a) => a.type,
      cell: (a) => <button type="button" className={s.typeBtn} title={`只看 ${a.type.split(".")[0]}.*`} onClick={(ev) => { ev.stopPropagation(); setSearch({ type: a.type.split(".")[0] + ".", page: undefined }); }}>{a.type}</button> },
    { key: "target", header: "对象", mono: true, hideOnMobile: true, cell: (a) => <span className={s.clip} title={a.target}>{a.target}</span> },
    { key: "ok", header: "结果", nowrap: true, sortValue: (a) => (a.ok ? 1 : 0),
      cell: (a) => a.ok ? <Badge tone="ok" icon="check">成功</Badge> : <Badge tone="danger" icon="x">失败</Badge> },
    { key: "message", header: "说明", cell: (a) => <span className={s.msg} title={a.message}>{a.message || "—"}</span> },
  ];

  const chip = (label: string, selected: boolean, patch: Partial<typeof search>) => (
    <Chip key={label} selected={selected} onClick={() => setSearch({ filter: undefined, from: undefined, ...patch })}>{label}</Chip>
  );
  const filterKey = search.from ? `from:${search.from}` : search.filter ?? "all";

  return (
    <>
      <PageHeader
        title="操作审计"
        description={<>记录所有写操作的执行结果与安全事件。内存保留最近 1000 条；<code>auth.*</code> / <code>account.*</code> 等安全事件另存数据库，重启不丢。来源 IP 是经反向代理解析后的真实客户端地址。</>}
        actions={<Button icon="refresh" loading={res.isFetching && !res.isPending} onPress={() => void res.refetch()}>刷新</Button>}
      />
      <Card flush>
        <div className={s.toolbar}>
          <Segmented
            aria-label="数据来源"
            value={persistent ? "persistent" : "memory"}
            onChange={(v) => setSearch({ source: v === "persistent" ? "persistent" : undefined, page: undefined })}
            options={[{ value: "memory", label: "内存（最近）", icon: "zap" }, { value: "persistent", label: "持久化（安全事件）", icon: "box" }]}
          />
          <Search wrapClassName={s.search} value={text} onChange={setText} placeholder="搜索对象或说明…" aria-label="搜索审计" />
        </div>
        <div className={s.chips} role="group" aria-label="筛选">
          {chip("全部", filterKey === "all", {})}
          {chip("安全事件", filterKey === "security", { filter: "security" })}
          {chip("失败", filterKey === "failed", { filter: "failed" })}
          {sources.map((src) => chip(`来自${sourceLabel(src)}`, filterKey === `from:${src}`, { from: src }))}
          {search.type && <Chip selected icon="x" onClick={() => setSearch({ type: undefined, page: undefined })} aria-label={`移除类型筛选 ${search.type}`}>类型 {search.type}*</Chip>}
        </div>
        {res.error && <div className={s.pad}><Callout tone="danger" title="加载失败">{errorMessage(res.error)}</Callout></div>}
        <Table
          aria-label="审计记录"
          rows={rows}
          columns={columns}
          rowKey={(a) => a.id}
          loading={res.isPending}
          maxHeight={640}
          rowClassName={(a) => (fresh.has(a.id) ? s.fresh : undefined)}
          empty={<Empty icon="audit" title="没有符合条件的记录" description={persistent ? "持久化库只保存安全事件" : "调整筛选或搜索条件"} />}
        />
        <div className={s.foot}>
          <span>{persistent ? `第 ${page + 1} 页 · 本页 ${all.length} 条` : `内存中 ${all.length} 条`}{rows.length !== all.length ? ` · 筛选后 ${rows.length} 条` : ""}</span>
          <span className={s.spacer} />
          {persistent && (
            <>
              <Button size="sm" icon="chev-l" isDisabled={page === 0} onPress={() => setSearch({ page: page - 1 || undefined })}>上一页</Button>
              <Button size="sm" iconRight="chev-r" isDisabled={!hasNext} onPress={() => setSearch({ page: page + 1 })}>下一页</Button>
            </>
          )}
        </div>
      </Card>
    </>
  );
}
