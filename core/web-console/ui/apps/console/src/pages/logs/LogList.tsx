import { useCallback, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { Button, cx } from "@xkbot/ui";
import { shortLogger } from "@/features/plugin-host/loggerMatch";
import { normLevel, type LogRow } from "./logModel";
import { LevelText } from "./LogDetailDrawer";
import s from "./Logs.module.css";

export const ROW_H = 26;
const OVERSCAN = 20;
/** 距底部小于该值视为「在底部」，新行到来时自动跟随 */
const STICK_PX = 40;

export interface LogListProps {
  rows: LogRow[];
  selectedSeq?: number | null;
  onOpen: (row: LogRow) => void;
  /** 页面首次挂载之后到达的行（seq 大于该值）带淡出高亮 */
  freshAfter: number;
  empty?: ReactNode;
}

/**
 * 定高行虚拟列表：只渲染可视区 ± OVERSCAN 行。
 * 跟随：在底部时新行到来自动滚到底；用户上滚后不强制跟随，右下角出现「N 条新日志」按钮。
 */
export function LogList({ rows, selectedSeq, onOpen, freshAfter, empty }: LogListProps) {
  const ref = useRef<HTMLDivElement>(null);
  const [scrollTop, setScrollTop] = useState(0);
  const [height, setHeight] = useState(600);
  const [follow, setFollow] = useState(true);
  const followRef = useRef(true);
  const lastSeqAtUnfollow = useRef(0);
  const lastSeq = rows.length ? rows[rows.length - 1].seq : 0;

  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(() => setHeight(el.clientHeight));
    ro.observe(el);
    setHeight(el.clientHeight);
    return () => ro.disconnect();
  }, []);

  const toBottom = useCallback(() => {
    const el = ref.current;
    if (!el) return;
    el.scrollTop = el.scrollHeight;
    setScrollTop(el.scrollTop);
    followRef.current = true;
    setFollow(true);
  }, []);

  // 新行 / 筛选变化：跟随中则贴底
  useLayoutEffect(() => {
    if (followRef.current) {
      const el = ref.current;
      if (el) { el.scrollTop = el.scrollHeight; setScrollTop(el.scrollTop); }
    }
  }, [rows]);

  const onScroll = () => {
    const el = ref.current;
    if (!el) return;
    setScrollTop(el.scrollTop);
    const atBottom = el.scrollHeight - el.scrollTop - el.clientHeight < STICK_PX;
    if (atBottom !== followRef.current) {
      followRef.current = atBottom;
      setFollow(atBottom);
      if (!atBottom) lastSeqAtUnfollow.current = lastSeq;
    }
  };

  // 卸载前不需要清理；行数清零（清空视图）时恢复跟随
  useEffect(() => { if (!rows.length) { followRef.current = true; setFollow(true); } }, [rows.length]);

  const total = rows.length * ROW_H;
  const start = Math.max(0, Math.floor(scrollTop / ROW_H) - OVERSCAN);
  const end = Math.min(rows.length, Math.ceil((scrollTop + height) / ROW_H) + OVERSCAN);
  const pending = follow ? 0 : rows.filter((r) => r.seq > lastSeqAtUnfollow.current).length;

  const keyNav = (e: KeyboardEvent<HTMLDivElement>, row: LogRow, i: number) => {
    if (e.key === "Enter" || e.key === " ") { e.preventDefault(); onOpen(row); }
    else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      const next = i + (e.key === "ArrowDown" ? 1 : -1);
      if (next < 0 || next >= rows.length) return;
      const el = ref.current;
      if (el) {
        const top = next * ROW_H;
        if (top < el.scrollTop) el.scrollTop = top;
        else if (top + ROW_H > el.scrollTop + el.clientHeight) el.scrollTop = top + ROW_H - el.clientHeight;
      }
      requestAnimationFrame(() => ref.current?.querySelector<HTMLElement>(`[data-i="${next}"]`)?.focus());
    }
  };

  return (
    <div className={s.viewWrap}>
      <div ref={ref} className={s.view} onScroll={onScroll} role="log" aria-live="off" aria-label="日志" tabIndex={rows.length ? -1 : 0}>
        <div className={s.inner} style={{ height: total }}>
          {rows.slice(start, end).map((r, k) => {
            const i = start + k;
            const lv = normLevel(r.level);
            return (
              <div
                key={r.seq}
                data-i={i}
                role="button"
                tabIndex={0}
                aria-label={`${r.time} ${lv} ${r.logger} ${r.message}`}
                className={cx(s.row, s[lv], selectedSeq === r.seq && s.sel, r.seq > freshAfter && s.fresh)}
                style={{ top: i * ROW_H }}
                onClick={() => onOpen(r)}
                onKeyDown={(e) => keyNav(e, r, i)}
                title={r.message.length > 80 ? r.message : undefined}
              >
                <span className={s.ts}>{r.time.length > 8 ? r.time.slice(0, 8) : r.time}</span>
                <LevelText level={r.level} />
                <span className={s.lg} title={r.logger}>{shortLogger(r.logger)}</span>
                <span className={s.msg}>{r.message}</span>
              </div>
            );
          })}
        </div>
      </div>
      {!rows.length && empty && <div className={s.empty}>{empty}</div>}
      {!follow && rows.length > 0 && (
        <Button size="sm" variant="primary" icon="arrow-down" className={s.jump} onPress={toBottom}>
          {pending > 0 ? `${pending} 条新日志` : "回到底部"}
        </Button>
      )}
    </div>
  );
}
