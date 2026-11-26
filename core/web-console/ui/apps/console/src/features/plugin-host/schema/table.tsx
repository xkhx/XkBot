/** table 节点：bind（数组）、列格式、搜索、客户端分页、行内动作、空状态 */
import { useEffect, useState, type ReactNode } from "react";
import { Badge, Button, Callout, Card, Empty, IconButton, Menu, Search, Select, Table, cx, type Column, type SortState } from "@xkbot/ui";
import type { TableNode } from "@xkbot/plugin-sdk";
import { ActionButton, ActionMenuItem, splitRowActions } from "./actions";
import { formatValue, getPath, toTone } from "./bind";
import { useInCard, useSchemaCtx } from "./context";
import { useBound } from "./display";
import s from "./schema.module.css";

type Row = Record<string, unknown>;

/** 搜索：searchable = true 搜全部列；数组 = 只搜这些列。大小写不敏感 */
export function filterRows(rows: Row[], searchable: TableNode["searchable"], columns: TableNode["columns"], q: string): Row[] {
  const needle = q.trim().toLowerCase();
  if (!needle || !searchable) return rows;
  const keys = Array.isArray(searchable) ? searchable : columns.map((c) => c.key);
  return rows.filter((r) => keys.some((k) => String(getPath(r, k) ?? "").toLowerCase().includes(needle)));
}

export function TableView({ node }: { node: TableNode }) {
  const b = useBound(node.bind);
  const ctx = useSchemaCtx();
  const inCard = useInCard();
  const server = node.server;
  const [query, setQuery] = useState("");
  const [page, setPage] = useState(0);
  const [selectedKeys, setSelectedKeys] = useState<Set<string>>(() => new Set());
  const columns = Array.isArray(node.columns) ? node.columns.filter((c) => c && typeof c.key === "string") : [];
  const all: Row[] = Array.isArray(b.value) ? (b.value as Row[]) : [];
  const rows = server ? all : filterRows(all, node.searchable, columns, query);
  const serverPage = server ? Math.max(1, Number.parseInt(ctx.query[server.pageParam] ?? "1", 10) || 1) : page + 1;
  const serverSize = server ? Math.max(1, Number.parseInt(ctx.query[server.pageSizeParam] ?? String(server.defaultPageSize), 10) || server.defaultPageSize) : 0;
  const size = server ? serverSize : node.pageSize && node.pageSize > 0 ? Math.floor(node.pageSize) : 0;
  const totalValue = server ? getPath(ctx.data, server.totalBind) : rows.length;
  const total = server && totalValue != null && Number.isFinite(Number(totalValue)) ? Math.max(0, Number(totalValue)) : rows.length;
  const pages = size ? Math.max(1, Math.ceil((server ? total : rows.length) / size)) : 1;
  const currentPage = Math.min(serverPage, pages);
  const shown = server ? rows : size ? rows.slice(page * size, page * size + size) : rows;
  const index = new Map(shown.map((r, i) => [r, i]));
  const selectionPath = node.selectionKey ?? node.rowKey;
  const getSelectionId = (row: Row): string | null => {
    const value = selectionPath ? getPath(row, selectionPath) : undefined;
    return value == null ? null : String(value);
  };
  const selectionScope = JSON.stringify(Object.entries(ctx.query).filter(([key]) => !key.startsWith("__overlay")).sort(([a], [b]) => a.localeCompare(b)));
  useEffect(() => { setSelectedKeys(new Set()); }, [node.bind, selectionScope]);

  const updateServerQuery = (patch: Record<string, string | undefined>) => ctx.updateQuery?.(patch);
  useEffect(() => {
    // 旧数据（keepPreviousData）的 total 不可信，等新数据到了再判断页码越界
    if (server && !b.pending && !b.stale && !b.error && b.value !== undefined && serverPage > pages) updateServerQuery({ [server.pageParam]: String(pages) });
  }, [server, b.pending, b.stale, b.error, b.value, serverPage, pages]);
  const serverSort: SortState | null = server && columns.some((column) => column.key === ctx.query[server.sortParam]) && ctx.query[server.sortParam] && (ctx.query[server.sortDirParam] === "asc" || ctx.query[server.sortDirParam] === "desc")
    ? { key: ctx.query[server.sortParam], dir: ctx.query[server.sortDirParam] as "asc" | "desc" }
    : null;
  const cols: Column<Row>[] = columns.map((c) => {
    const numeric = c.align === "right" && !c.badge;
    return {
      key: c.key,
      header: c.label,
      align: c.align,
      mono: c.format === "qq" || c.format === "group",
      nowrap: c.format === "datetime" || c.format === "relative" || c.badge,
      cell: (r) => {
        const raw = getPath(r, c.key);
        const text = formatValue(raw, c.format);
        // 徽标列：值决定色调，未命中回退默认色调
        if (c.badge) {
          const tone = toTone(c.tones?.[String(raw ?? "")]);
          return <Badge tone={tone}>{text}</Badge>;
        }
        // 次要信息列：弱化色，与主内容拉开层次
        if (c.muted) return <span className={s.cellMuted}>{text}</span>;
        // 超长内容列：截断，悬浮显示完整值
        if (c.ellipsis) return <span className={s.cellEllipsis} title={text}>{text}</span>;
        return numeric ? <span className={s.cellNum}>{text}</span> : text;
      },
      sortValue: server || size ? undefined : (r) => {
        const v = getPath(r, c.key);
        return typeof v === "number" || typeof v === "string" ? v : v == null ? null : String(v);
      },
    };
  });
  const { inline: inlineActions, menu: menuActions } = splitRowActions(node.rowActions);
  const rowActions = inlineActions.length
    ? (r: Row) => (
        <span className={s.rowActions}>
          {inlineActions.map((a, i) => <ActionButton key={i} action={a} row={r} size="sm" />)}
          {menuActions.length > 0 && (
            <Menu aria-label="更多操作" trigger={<IconButton icon="more" size="sm" label="更多操作" />}>
              {menuActions.map((a, i) => <ActionMenuItem key={i} action={a} row={r} />)}
            </Menu>
          )}
        </span>
      )
    : undefined;

  const emptyNode = query && !server ? <Empty title="没有匹配的记录" description={`搜索「${query}」`} />
    : <Empty icon="rows" title={node.empty || "暂无数据"} />;
  const notArray = !b.pending && !b.error && b.value !== undefined && !Array.isArray(b.value);
  const rowKey = (row: Row) => node.rowKey && getPath(row, node.rowKey) != null ? String(getPath(row, node.rowKey)) : `#${index.get(row) ?? 0}`;
  const selectionEnabled = !!node.selectable && !!selectionPath;
  const updateSelection = (keys: Set<string>) => setSelectedKeys(keys);
  const bulkActions = Array.isArray(node.bulkActions) ? node.bulkActions : [];
  const pageSizeOptions = (server?.pageSizeOptions?.length ? server.pageSizeOptions : [10, 20, 50]).map((n) => ({ value: String(n), label: `${n} 条/页` }));
  const selected = [...selectedKeys];

  const body: ReactNode = (
    <>
      {node.searchable && !server && (
        <div className={s.tableTools}>
          <Search value={query} onChange={(v) => { setQuery(v); setPage(0); }} placeholder={Array.isArray(node.searchable) ? `搜索 ${node.searchable.join(" / ")}…` : "搜索…"} />
        </div>
      )}
      {b.error && <div className={s.tableTools}><Callout tone="danger">数据源加载失败：{b.error.message}</Callout></div>}
      {notArray && <div className={s.tableTools}><Callout tone="warn">绑定 <code>{node.bind}</code> 不是数组</Callout></div>}
      <Table<Row>
        aria-label={node.id ?? node.bind}
        className={b.stale ? s.refreshing : undefined}
        rows={shown}
        columns={cols}
        rowKey={rowKey}
        rowActions={rowActions}
        loading={b.pending}
        empty={emptyNode}
        manualSort={!!server}
        sort={server ? serverSort : undefined}
        onSortChange={(next) => {
          if (!server) return;
          updateServerQuery({ [server.pageParam]: "1", [server.sortParam]: next?.key, [server.sortDirParam]: next?.dir });
        }}
        selectedKeys={selectionEnabled ? selectedKeys : undefined}
        selectionKey={selectionEnabled ? (row) => getSelectionId(row) ?? rowKey(row) : undefined}
        onSelectionChange={selectionEnabled ? updateSelection : undefined}
      />
      {selectionEnabled && selected.length > 0 && bulkActions.length > 0 && (
        <div className={s.bulkBar}>
          <span>{selected.length} 项已选</span>
          {bulkActions.map((action, i) => <ActionButton key={i} action={action} selection={selected} size="sm" onSuccess={() => setSelectedKeys(new Set())} />)}
          <Button size="sm" variant="ghost" onPress={() => setSelectedKeys(new Set())}>取消选择</Button>
        </div>
      )}
      {(server || size > 0) && (server ? total : rows.length) > 0 && (
        <div className={s.pager}>
          <span>共 {server ? total : rows.length} 条 · 第 {server ? currentPage : page + 1}/{pages} 页</span>
          <span className={s.sp} />
          {server && <Select aria-label="每页条数" options={pageSizeOptions} value={String(size)} onChange={(v) => updateServerQuery({ [server.pageParam]: "1", [server.pageSizeParam]: v })} />}
          <Button size="sm" variant="ghost" icon="chev-l" isDisabled={server ? currentPage <= 1 : page <= 0}
            onPress={() => server ? updateServerQuery({ [server.pageParam]: String(currentPage - 1) }) : setPage(page - 1)}>上一页</Button>
          <Button size="sm" variant="ghost" iconRight="chev-r" isDisabled={server ? currentPage >= pages : page >= pages - 1}
            onPress={() => server ? updateServerQuery({ [server.pageParam]: String(currentPage + 1) }) : setPage(page + 1)}>下一页</Button>
        </div>
      )}
    </>
  );
  if (inCard === "flush") return body;
  if (inCard === "padded") return <div className={cx(s.inCard)}>{body}</div>;
  return <Card flush>{body}</Card>;
}
