import { useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore, type KeyboardEvent } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { Badge, Button, Callout, Card, Grid, KV, Kbd, PageHeader, Stack, format, type Tone } from "@xkbot/ui";
import { api, errorMessage } from "@/api";
import type { ExecCommandResult, ExecStatus } from "@/api/types";
import s from "./Terminal.module.css";

const route = getRouteApi("/_app/terminal");

type EntryStatus = ExecStatus | "running";
interface Entry { id: number; payload: string; status: EntryStatus; result?: ExecCommandResult; error?: string; at: number }

export const STATUS_META: Record<EntryStatus, { tone: Tone; label: string }> = {
  executed: { tone: "ok", label: "已执行" },
  not_matched: { tone: "warn", label: "未匹配" },
  cooling: { tone: "info", label: "冷却中" },
  failed: { tone: "danger", label: "失败" },
  running: { tone: "default", label: "执行中" },
};

const QUICK = ["/help", "/plugin list", "/echo say 你好", "/签到", "/抽卡"];
const HISTORY_KEY = "xk.term.history";
const HISTORY_MAX = 50;

/* 本次会话的输出保存在模块里：切到别的页面再回来仍在（刷新页面清空）。命令历史存 localStorage。 */
let entries: Entry[] = [];
let seq = 0;
const subs = new Set<() => void>();
const setEntries = (next: Entry[]) => { entries = next.slice(-200); subs.forEach((f) => f()); };
const useEntries = () => useSyncExternalStore((f) => { subs.add(f); return () => subs.delete(f); }, () => entries, () => entries);

function loadHistory(): string[] {
  try { const v = JSON.parse(localStorage.getItem(HISTORY_KEY) ?? "[]"); return Array.isArray(v) ? v.filter((x) => typeof x === "string").slice(-HISTORY_MAX) : []; } catch { return []; }
}
function saveHistory(h: string[]) {
  try { localStorage.setItem(HISTORY_KEY, JSON.stringify(h.slice(-HISTORY_MAX))); } catch { /* 隐私模式 */ }
}

/** 规范化：去首尾空白，补前导 / */
export const normalizeCommand = (raw: string) => { const t = raw.trim(); return !t ? "" : t.startsWith("/") ? t : `/${t}`; };

async function run(payload: string) {
  const id = ++seq;
  setEntries([...entries, { id, payload, status: "running", at: Date.now() }]);
  const patch = (p: Partial<Entry>) => setEntries(entries.map((e) => (e.id === id ? { ...e, ...p } : e)));
  try {
    const r = await api.exec(payload);
    patch({ status: r.status, result: r });
  } catch (e) {
    patch({ status: "failed", error: errorMessage(e) });
  }
}

function EntryView({ e }: { e: Entry }) {
  const st = STATUS_META[e.status];
  const r = e.result;
  const lines = r?.output ?? [];
  return (
    <div className={s.entry}>
      <div className={s.cmd}>
        <span className={s.prompt} aria-hidden>❯</span>
        <span className={s.cmdText}>{e.payload}</span>
        <span className={s.meta}>
          {e.status === "running" ? <Badge icon="refresh">执行中</Badge> : <Badge tone={st.tone}>{st.label}</Badge>}
          {r && <span>{format.duration(r.elapsedMs)}</span>}
          {r?.exitCode != null && <span>exit {r.exitCode}</span>}
        </span>
      </div>
      {lines.length > 0 && <div className={s.lines}>{lines.join("\n")}</div>}
      {e.status === "cooling" && r?.remainMillis != null && <div className={s.lines}>冷却中，剩余 {format.duration(r.remainMillis)}</div>}
      {e.status === "not_matched" && !lines.length && <div className={`${s.lines} ${s.hint}`}>没有对应的命令节点。输入 /help 查看全部命令</div>}
      {r?.errorMessage && <div className={`${s.lines} ${s.err}`}>{r.errorMessage}</div>}
      {e.error && <div className={`${s.lines} ${s.err}`}>请求失败：{e.error}</div>}
    </div>
  );
}

export function TerminalPage() {
  const search = route.useSearch();
  const list = useEntries();
  const [value, setValue] = useState(search.cmd ?? "");
  const [history, setHistory] = useState<string[]>(loadHistory);
  const idx = useRef(-1);
  const draft = useRef("");
  const outRef = useRef<HTMLDivElement>(null);
  const inRef = useRef<HTMLInputElement>(null);

  useEffect(() => { if (search.cmd) setValue(search.cmd); inRef.current?.focus(); }, [search.cmd]);
  useLayoutEffect(() => { const el = outRef.current; if (el) el.scrollTop = el.scrollHeight; }, [list]);

  const exec = (raw: string) => {
    const payload = normalizeCommand(raw);
    if (!payload) return;
    const next = [...history.filter((h) => h !== payload), payload].slice(-HISTORY_MAX);
    setHistory(next);
    saveHistory(next);
    idx.current = -1;
    setValue("");
    void run(payload);
  };

  const onKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "Enter" && !e.nativeEvent.isComposing) { e.preventDefault(); exec(value); return; }
    if (e.key === "ArrowUp" && history.length) {
      e.preventDefault();
      if (idx.current < 0) { draft.current = value; idx.current = history.length - 1; } else idx.current = Math.max(0, idx.current - 1);
      setValue(history[idx.current]);
    } else if (e.key === "ArrowDown" && idx.current >= 0) {
      e.preventDefault();
      idx.current++;
      if (idx.current >= history.length) { idx.current = -1; setValue(draft.current); } else setValue(history[idx.current]);
    }
  };

  return (
    <>
      <PageHeader
        title="命令终端"
        description="以控制台身份执行 Bot 命令，回复内容作为输出返回。"
        actions={<Button icon="trash" onPress={() => setEntries([])} isDisabled={!list.length}>清空输出</Button>}
      />
      <Callout tone="warn" title="控制台身份永远通过权限校验。" style={{ marginBottom: "var(--gap)" }}>
        这里执行的命令不受 LuckPerms 节点限制，等同 OP；仅管理员可用，每次执行都会以你的账号写入审计（类型 <code>exec</code>）。
      </Callout>
      <Grid cols="main">
        <div className={s.term}>
          <div className={s.out} ref={outRef} role="log" aria-live="polite" aria-label="命令输出">
            {list.length ? list.map((e) => <EntryView key={e.id} e={e} />) : <div className={s.welcome}>输入命令后按 Enter 执行，例如 /help。↑ / ↓ 浏览历史。</div>}
          </div>
          <div className={s.in}>
            <span className={s.prompt} aria-hidden>❯</span>
            <input
              ref={inRef}
              value={value}
              onChange={(e) => { setValue(e.target.value); idx.current = -1; }}
              onKeyDown={onKey}
              placeholder="输入命令，如 /help（↑↓ 历史，Enter 执行）"
              aria-label="命令"
              autoComplete="off"
              spellCheck={false}
            />
            <Kbd>Enter</Kbd>
          </div>
        </div>
        <Stack>
          <Card title="常用命令">
            <div className={s.quick}>
              {QUICK.map((c) => <Button key={c} size="sm" onPress={() => exec(c)}>{c}</Button>)}
            </div>
          </Card>
          <Card title="结果状态">
            <KV
              className={s.legend}
              keyWidth="76px"
              items={[
                { k: <Badge tone="ok">已执行</Badge>, v: "命令匹配并执行，返回 exit code" },
                { k: <Badge tone="warn">未匹配</Badge>, v: "没有对应的命令节点" },
                { k: <Badge tone="info">冷却中</Badge>, v: "命中冷却规则，返回剩余时间" },
                { k: <Badge tone="danger">失败</Badge>, v: "执行抛出异常（已脱敏）或请求失败" },
              ]}
            />
          </Card>
          {history.length > 0 && (
            <Card title="最近执行" actions={<Button size="sm" variant="ghost" onPress={() => { setHistory([]); saveHistory([]); }}>清除历史</Button>}>
              <div className={s.quick}>
                {[...history].reverse().slice(0, 8).map((c) => <Button key={c} size="sm" variant="ghost" onPress={() => { setValue(c); inRef.current?.focus(); }}>{c}</Button>)}
              </div>
            </Card>
          )}
        </Stack>
      </Grid>
    </>
  );
}
