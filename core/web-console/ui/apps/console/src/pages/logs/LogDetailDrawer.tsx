import { Button, CodeBlock, Drawer, KV, cx, toast } from "@xkbot/ui";
import { formatLine, normLevel, type LogRow } from "./logModel";
import s from "./Logs.module.css";

/** 复制到剪贴板；非安全上下文（http + 非本机）没有 navigator.clipboard 时退回 execCommand */
export async function copyText(text: string): Promise<boolean> {
  try {
    if (navigator.clipboard && window.isSecureContext) { await navigator.clipboard.writeText(text); return true; }
  } catch { /* 退回旧方案 */ }
  const ta = document.createElement("textarea");
  ta.value = text;
  ta.setAttribute("readonly", "");
  ta.style.position = "fixed";
  ta.style.opacity = "0";
  document.body.appendChild(ta);
  ta.select();
  let ok = false;
  try { ok = document.execCommand("copy"); } catch { ok = false; }
  ta.remove();
  return ok;
}

export function LevelText({ level }: { level: string }) {
  const lv = normLevel(level);
  return <span className={s[`lv${lv}`]}>{level.toUpperCase()}</span>;
}

export interface LogDetailDrawerProps {
  row: LogRow | null;
  /** 同 Logger 的最近记录（不含当前行，新的在前） */
  near: LogRow[];
  onClose: () => void;
  onOpen: (row: LogRow) => void;
  onOnlyLogger: (logger: string) => void;
  /** 当前已在只看该 Logger */
  loggerActive: boolean;
}

export function LogDetailDrawer({ row, near, onClose, onOpen, onOnlyLogger, loggerActive }: LogDetailDrawerProps) {
  const copy = async () => {
    if (!row) return;
    const ok = await copyText(formatLine(row));
    toast(ok ? "已复制到剪贴板" : "复制失败", ok ? undefined : "浏览器不允许访问剪贴板，请手动选择文本", ok ? "info" : "danger");
  };
  return (
    <Drawer
      isOpen={row != null}
      onClose={onClose}
      title="日志详情"
      sub={row ? <><LevelText level={row.level} /> · {row.logger}</> : null}
      foot={row ? (
        <>
          <Button icon="filter" onPress={() => onOnlyLogger(row.logger)} isDisabled={loggerActive}>{loggerActive ? "已在只看此 Logger" : "只看此 Logger"}</Button>
          <Button variant="primary" icon="copy" onPress={copy}>复制</Button>
        </>
      ) : null}
    >
      {row && (
        <>
          <KV
            keyWidth="90px"
            items={[
              { k: "时间", v: <span className="mono">{row.time}</span> },
              { k: "级别", v: <LevelText level={row.level} /> },
              { k: "Logger", v: <span className="mono">{row.logger}</span> },
              { k: "线程", v: <span className="mono">{row.thread || "—"}</span> },
            ]}
          />
          <div className={s.codeLabel}>消息</div>
          <CodeBlock maxHeight={320}><span className={s.message}>{row.message}</span></CodeBlock>
          <div className={s.codeLabel}>同一 Logger 的最近记录</div>
          <div className={s.near}>
            {near.length ? near.map((x) => {
              const lv = normLevel(x.level);
              return (
                <button key={x.seq} type="button" className={cx(s.nearRow, s[lv])} onClick={() => onOpen(x)} title={x.message}>
                  <span className={s.ts}>{x.time.slice(0, 8)}</span>
                  <LevelText level={x.level} />
                  <span className={s.msg}>{x.message}</span>
                </button>
              );
            }) : <div className={s.nearEmpty}>缓冲中没有其他记录</div>}
          </div>
        </>
      )}
    </Drawer>
  );
}
