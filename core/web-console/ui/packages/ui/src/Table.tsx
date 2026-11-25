import { useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import { cx } from "./cx";
import { Icon } from "./icons";
import { Skeleton } from "./Display";
import s from "./Table.module.css";

export type SortDir = "asc" | "desc";
export interface SortState { key: string; dir: SortDir }

export interface Column<T> {
  key: string;
  header: ReactNode;
  /** 单元格内容；省略时读取 row[key] */
  cell?: (row: T, index: number) => ReactNode;
  /** 提供后该列可排序（客户端排序取值） */
  sortValue?: (row: T) => string | number | null | undefined;
  align?: "left" | "right" | "center";
  width?: number | string;
  nowrap?: boolean;
  mono?: boolean;
  /** 窄屏（≤860px）隐藏该列 */
  hideOnMobile?: boolean;
  className?: string;
}

export interface TableProps<T> {
  rows: T[];
  columns: Column<T>[];
  rowKey: (row: T) => string | number;
  "aria-label": string;
  /** 受控排序；不传则内部管理（配合 defaultSort） */
  sort?: SortState | null;
  defaultSort?: SortState | null;
  onSortChange?: (s: SortState | null) => void;
  /** 服务端排序时设为 true：只改变 sort 状态，不在客户端重排 */
  manualSort?: boolean;
  /** 点击行（默认打开右侧检查抽屉）；Enter 同样触发 */
  onRowPress?: (row: T) => void;
  /** 行内动作（右侧最后一列，点击不会触发 onRowPress） */
  rowActions?: (row: T) => ReactNode;
  selectedKey?: string | number | null;
  /** 可选多选；以 rowKey 生成的稳定字符串标识 */
  selectedKeys?: ReadonlySet<string>;
  /** 默认使用 rowKey；Schema 可单独指定 selectionKey */
  selectionKey?: (row: T) => string;
  onSelectionChange?: (keys: Set<string>) => void;
  /** 虚拟化：auto（> 150 行时启用）/ true / false */
  virtual?: boolean | "auto";
  /** 虚拟化或滚动时的最大高度（px），默认 560 */
  maxHeight?: number;
  /** 行高估计（虚拟化），默认读密度令牌 */
  estimateRowHeight?: number;
  loading?: boolean;
  empty?: ReactNode;
  className?: string;
  rowClassName?: (row: T) => string | undefined;
}

function compare(a: unknown, b: unknown): number {
  if (a == null && b == null) return 0;
  if (a == null) return 1;
  if (b == null) return -1;
  if (typeof a === "number" && typeof b === "number") return a - b;
  return String(a).localeCompare(String(b), "zh-CN", { numeric: true });
}

/**
 * 数据表：可排序表头（aria-sort）、可点击行、行内动作、可选虚拟化（@tanstack/react-virtual）。
 * 排序：点击表头在 升序 → 降序 → 取消 之间循环。
 */
export function Table<T>(props: TableProps<T>) {
  const { rows, columns, rowKey, sort: sortProp, defaultSort = null, onSortChange, manualSort, onRowPress, rowActions, selectedKey, selectedKeys, selectionKey, onSelectionChange, virtual = "auto", maxHeight = 560, estimateRowHeight, loading, empty, className, rowClassName } = props;
  const [innerSort, setInnerSort] = useState<SortState | null>(defaultSort);
  const sort = sortProp !== undefined ? sortProp : innerSort;
  const setSort = (next: SortState | null) => {
    if (sortProp === undefined) setInnerSort(next);
    onSortChange?.(next);
  };

  const sorted = useMemo(() => {
    if (!sort || manualSort) return rows;
    const col = columns.find((c) => c.key === sort.key);
    if (!col?.sortValue) return rows;
    const sv = col.sortValue;
    const out = [...rows].sort((a, b) => compare(sv(a), sv(b)));
    return sort.dir === "desc" ? out.reverse() : out;
  }, [rows, columns, sort, manualSort]);

  const useVirtual = virtual === true || (virtual === "auto" && sorted.length > 150);
  const scrollRef = useRef<HTMLDivElement>(null);
  const rowH = estimateRowHeight ?? 44;
  const virtualizer = useVirtualizer({
    count: useVirtual ? sorted.length : 0,
    getScrollElement: () => scrollRef.current,
    estimateSize: () => rowH,
    overscan: 12,
  });

  const toggleSort = (key: string) => {
    if (!sort || sort.key !== key) setSort({ key, dir: "asc" });
    else if (sort.dir === "asc") setSort({ key, dir: "desc" });
    else setSort(null);
  };

  const multiSelect = !!selectedKeys && !!onSelectionChange;
  const colCount = columns.length + (rowActions ? 1 : 0) + (multiSelect ? 1 : 0);

  const renderRow = (row: T, index: number, measure?: (el: HTMLTableRowElement | null) => void) => {
    const key = rowKey(row);
    const stringKey = String(key);
    const selectKey = selectionKey ? selectionKey(row) : stringKey;
    const press = onRowPress ? () => onRowPress(row) : undefined;
    return (
      <tr
        key={key}
        ref={measure}
        data-index={index}
        className={cx(press && s.clickable, selectedKey != null && selectedKey === key && s.selected, rowClassName?.(row))}
        onClick={press}
        tabIndex={press ? 0 : undefined}
        onKeyDown={press ? (e: KeyboardEvent) => { if (e.key === "Enter" && e.target === e.currentTarget) { e.preventDefault(); press(); } } : undefined}
        aria-selected={selectedKey != null ? selectedKey === key : undefined}
      >
        {multiSelect && (
          <td className={s.checkCell} onClick={(e) => e.stopPropagation()} onKeyDown={(e) => e.stopPropagation()}>
            <input
              type="checkbox"
              aria-label={`选择第 ${index + 1} 行`}
              checked={selectedKeys!.has(selectKey)}
              onChange={(e) => {
                const next = new Set(selectedKeys);
                if (e.target.checked) next.add(selectKey); else next.delete(selectKey);
                onSelectionChange?.(next);
              }}
            />
          </td>
        )}
        {columns.map((c) => (
          <td key={c.key} className={cx(c.align === "right" && s.r, c.align === "center" && s.c, c.nowrap && s.nowrap, c.mono && s.mono, c.hideOnMobile && s.hideM, c.className)}>
            {c.cell ? c.cell(row, index) : String((row as Record<string, unknown>)[c.key] ?? "")}
          </td>
        ))}
        {rowActions && (
          <td className={cx(s.r, s.nowrap, s.actions)} onClick={(e) => e.stopPropagation()} onKeyDown={(e) => e.stopPropagation()}>
            {rowActions(row)}
          </td>
        )}
      </tr>
    );
  };

  let body: ReactNode;
  if (loading) {
    body = Array.from({ length: 4 }, (_, i) => (
      <tr key={`sk${i}`}>
        {Array.from({ length: colCount }, (_, j) => <td key={j}><Skeleton width={j === 0 ? 120 : 64} /></td>)}
      </tr>
    ));
  } else if (sorted.length === 0) {
    body = (
      <tr className={s.emptyRow}>
        <td colSpan={colCount}>{empty ?? <div className={s.empty}><Icon name="search" size="lg" />暂无数据</div>}</td>
      </tr>
    );
  } else if (useVirtual) {
    const items = virtualizer.getVirtualItems();
    const top = items.length ? items[0].start : 0;
    const bottom = items.length ? virtualizer.getTotalSize() - items[items.length - 1].end : 0;
    body = (
      <>
        {top > 0 && <tr aria-hidden style={{ height: top }}><td colSpan={colCount} className={s.pad} /></tr>}
        {items.map((vi) => renderRow(sorted[vi.index], vi.index, virtualizer.measureElement))}
        {bottom > 0 && <tr aria-hidden style={{ height: bottom }}><td colSpan={colCount} className={s.pad} /></tr>}
      </>
    );
  } else {
    body = sorted.map((r, i) => renderRow(r, i));
  }

  return (
    <div ref={scrollRef} className={cx(s.wrap, className)} style={useVirtual ? { maxHeight, overflowY: "auto" } : undefined}>
      <table className={s.tbl} aria-label={props["aria-label"]} aria-rowcount={useVirtual ? sorted.length + 1 : undefined}>
        <thead className={useVirtual ? s.sticky : undefined}>
          <tr>
            {multiSelect && (
              <th scope="col" className={s.checkCell}>
                <input
                  type="checkbox"
                  aria-label="全选当前页"
                  checked={rows.length > 0 && rows.every((row) => selectedKeys!.has(selectionKey ? selectionKey(row) : String(rowKey(row))))}
                  onChange={(e) => {
                    const next = new Set(selectedKeys);
                    for (const row of rows) {
                      const key = selectionKey ? selectionKey(row) : String(rowKey(row));
                      if (e.target.checked) next.add(key); else next.delete(key);
                    }
                    onSelectionChange?.(next);
                  }}
                />
              </th>
            )}
            {columns.map((c) => {
              const active = sort?.key === c.key;
              const ariaSort = active ? (sort!.dir === "asc" ? "ascending" : "descending") : c.sortValue || manualSort ? "none" : undefined;
              return (
                <th key={c.key} scope="col" aria-sort={ariaSort} style={c.width != null ? { width: c.width } : undefined} className={cx(c.align === "right" && s.r, c.align === "center" && s.c, c.hideOnMobile && s.hideM)}>
                  {c.sortValue || manualSort ? (
                    <button type="button" className={cx(s.sortBtn, active && s.sortOn)} onClick={() => toggleSort(c.key)}>
                      {c.header}
                      <Icon name={active ? (sort!.dir === "asc" ? "arrow-up" : "arrow-down") : "chev-d"} size="sm" className={s.sortIc} />
                    </button>
                  ) : c.header}
                </th>
              );
            })}
            {rowActions && <th scope="col" className={s.r}><span className="sr-only">操作</span></th>}
          </tr>
        </thead>
        <tbody>{body}</tbody>
      </table>
    </div>
  );
}
