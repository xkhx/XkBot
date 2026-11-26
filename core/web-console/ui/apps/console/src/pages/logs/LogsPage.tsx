import { useMemo, useRef, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { Button, Card, Chip, Empty, PageHeader, Pulse, Search, Select, cx, format, toast } from "@xkbot/ui";
import { LOG_LEVELS } from "./search";
import { countLevels, filterLogs, formatLine, levelsFromSearch, levelsToSearch, loggersOf, type Level, type LogRow } from "./logModel";
import { useLogStream } from "./useLogStream";
import { LogList } from "./LogList";
import { LevelText, LogDetailDrawer } from "./LogDetailDrawer";
import s from "./Logs.module.css";

const route = getRouteApi("/_app/logs");
const ALL = "__all__";

function download(name: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: "text/plain;charset=utf-8" }));
  const a = document.createElement("a");
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function LogsPage() {
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const [paused, setPaused] = useState(false);
  const { rows, state, rejected, retry, queued, clear, loading, error } = useLogStream({ paused });
  const [selected, setSelected] = useState<LogRow | null>(null);
  // 首屏回放不做高亮，只有之后到达的行才淡出
  const freshAfter = useRef<number | null>(null);
  if (freshAfter.current == null && !loading) freshAfter.current = rows.length ? rows[rows.length - 1].seq : 0;

  const levels = useMemo(() => levelsFromSearch(search.level, search.lv), [search.level, search.lv]);
  const logger = search.logger;
  const qText = search.q ?? "";
  const visible = useMemo(() => filterLogs(rows, { levels, logger, q: qText }), [rows, levels, logger, qText]);
  const counts = useMemo(() => countLevels(rows, logger, qText), [rows, logger, qText]);
  const loggers = useMemo(() => {
    const list = loggersOf(rows);
    if (logger && !list.includes(logger)) list.unshift(logger);
    return list;
  }, [rows, logger]);

  const setSearch = (patch: Partial<typeof search>) => navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true });
  const toggleLevel = (lv: Level) => {
    const next = new Set(levels);
    if (next.has(lv)) { if (next.size === 1) return; next.delete(lv); } else next.add(lv);
    setSearch({ level: undefined, lv: levelsToSearch(next) });
  };
  const onlyLogger = (l: string) => { setSelected(null); setSearch({ logger: l, level: undefined, lv: undefined }); };

  const near = useMemo(() => {
    if (!selected) return [];
    const out: LogRow[] = [];
    for (let i = rows.length - 1; i >= 0 && out.length < 6; i--) if (rows[i].logger === selected.logger && rows[i].seq !== selected.seq) out.push(rows[i]);
    return out;
  }, [selected, rows]);

  const exportLogs = () => {
    if (!visible.length) { toast("没有可导出的日志", "当前筛选下视图为空", "info"); return; }
    const d = new Date();
    const stamp = `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, "0")}${String(d.getDate()).padStart(2, "0")}-${format.clock(d.getTime()).replace(/:/g, "")}`;
    download(`xkbot-logs-${stamp}.log`, visible.map(formatLine).join("\n") + "\n");
    toast(`已导出 ${visible.length} 行日志`, "导出的是当前筛选下的视图", "ok");
  };

  const live = paused
    ? <span className={cx(s.live, s.paused)}><Pulse state="warn" />已暂停{queued ? ` · 缓冲 ${queued} 条` : ""}</span>
    : state === "open"
      ? <span className={s.live}><Pulse />实时接收中</span>
      : rejected
        ? <span className={cx(s.live, s.down)}><Pulse state="off" />连接被拒绝<Button size="sm" variant="ghost" icon="refresh" onPress={retry}>重试</Button></span>
        : <span className={cx(s.live, s.down)}><Pulse state="off" />{state === "reconnecting" ? "连接中断，正在重连…" : "正在连接…"}</span>;

  const filtered = levels.size < LOG_LEVELS.length || !!logger || !!qText;

  return (
    <>
      <PageHeader
        title="实时日志"
        description={<>通过 <code>/ws/logs</code> 推送。暂停后缓冲继续累积，继续时一次补齐；向上滚动时不会被新日志拉回底部；点击任意行查看详情。</>}
        meta={live}
        actions={
          <>
            <Button icon={paused ? "play" : "pause"} onPress={() => setPaused((p) => !p)}>{paused ? "继续" : "暂停"}</Button>
            <Button icon="trash" onPress={() => { clear(); toast("已清空当前视图", "服务器端缓冲不受影响", "info"); }}>清空视图</Button>
            <Button icon="download" onPress={exportLogs}>导出</Button>
          </>
        }
      />
      <Card flush>
        <div className={s.toolbar}>
          <Search wrapClassName={s.search} value={qText} onChange={(v) => setSearch({ q: v || undefined })} placeholder="搜索消息或 Logger…" aria-label="搜索日志" />
          <div className={s.levels} role="group" aria-label="级别筛选">
            {LOG_LEVELS.map((lv) => (
              <Chip key={lv} selected={levels.has(lv)} count={counts[lv]} onClick={() => toggleLevel(lv)} aria-label={`${lv}（${counts[lv]} 条）`}>
                <LevelText level={lv} />
              </Chip>
            ))}
          </div>
          <div className={s.logger}>
            <Select
              aria-label="Logger 筛选"
              value={logger ?? ALL}
              onChange={(v) => setSearch({ logger: v === ALL ? undefined : v })}
              options={[{ value: ALL, label: "全部 Logger" }, ...loggers.map((l) => ({ value: l, label: l }))]}
            />
          </div>
          {filtered && <Button size="sm" variant="ghost" icon="x" onPress={() => navigate({ search: {}, replace: true })}>清除筛选</Button>}
        </div>
        <LogList
          rows={visible}
          selectedSeq={selected?.seq}
          onOpen={setSelected}
          freshAfter={freshAfter.current ?? Number.MAX_SAFE_INTEGER}
          empty={
            loading ? <Empty icon="logs" title="正在加载最近日志…" />
            : error ? <Empty icon="alert" title="加载日志失败" description={error.message} />
            : rows.length ? <Empty icon="filter" title="没有匹配的日志" description="调整搜索、级别或 Logger 筛选" />
            : <Empty icon="logs" title="视图为空" description="新日志到达后会出现在这里" />
          }
        />
        <div className={s.foot}>
          <span>{format.number(visible.length)} 行匹配{filtered ? ` · 共 ${format.number(rows.length)} 行` : ""}</span>
          {logger && <span>Logger：<span className="mono">{logger}</span></span>}
          <span className={s.spacer} />
          <span>缓冲上限 2,000 行 · 超出丢弃最旧</span>
        </div>
      </Card>
      <LogDetailDrawer
        row={selected}
        near={near}
        onClose={() => setSelected(null)}
        onOpen={setSelected}
        onOnlyLogger={onlyLogger}
        loggerActive={!!selected && logger === selected.logger}
      />
    </>
  );
}
