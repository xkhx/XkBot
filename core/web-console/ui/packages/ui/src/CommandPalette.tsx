import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from "react";
import { Dialog as AriaDialog, Modal, ModalOverlay } from "react-aria-components";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./CommandPalette.module.css";

export interface PaletteItem {
  id: string;
  /** 分组标题：页面 / 插件页面 / 插件 / 操作 */
  group: string;
  title: string;
  hint?: string;
  icon?: IconName | (string & {});
  /** 额外检索词（英文别名、插件 id 等） */
  keywords?: string;
  run: () => void;
}

export interface CommandPaletteProps {
  isOpen: boolean;
  onClose: () => void;
  items: PaletteItem[];
  /** 输入以 / 开头并回车时调用（执行 Bot 命令）；不传则不支持 */
  onCommand?: (command: string) => void;
  placeholder?: string;
  /** 最多显示条数 */
  limit?: number;
}

/** 过滤并排序：标题前缀 > 标题包含 > 提示 / 关键字包含；保持分组内原顺序 */
export function filterPaletteItems(items: PaletteItem[], query: string, limit = 50): PaletteItem[] {
  const q = query.trim().toLowerCase();
  if (!q) return items.slice(0, limit);
  const scored: Array<[number, number, PaletteItem]> = [];
  items.forEach((it, i) => {
    const t = it.title.toLowerCase();
    const rest = `${it.hint ?? ""} ${it.keywords ?? ""} ${it.group}`.toLowerCase();
    let score = -1;
    if (t.startsWith(q)) score = 0;
    else if (t.includes(q)) score = 1;
    else if (rest.includes(q)) score = 2;
    else {
      // 多词：全部命中即可
      const words = q.split(/\s+/).filter(Boolean);
      if (words.length > 1 && words.every((w) => t.includes(w) || rest.includes(w))) score = 3;
    }
    if (score >= 0) scored.push([score, i, it]);
  });
  // 同组保持在一起（否则分组标题会重复出现）：组按其最佳得分排序，组内按得分再按原顺序
  const groupBest = new Map<string, number>();
  const groupFirst = new Map<string, number>();
  for (const [sc, i, it] of scored) {
    groupBest.set(it.group, Math.min(groupBest.get(it.group) ?? 9, sc));
    if (!groupFirst.has(it.group)) groupFirst.set(it.group, i);
  }
  scored.sort((a, b) => {
    const ga = a[2].group, gb = b[2].group;
    if (ga !== gb) return groupBest.get(ga)! - groupBest.get(gb)! || groupFirst.get(ga)! - groupFirst.get(gb)!;
    return a[0] - b[0] || a[1] - b[1];
  });
  return scored.slice(0, limit).map((x) => x[2]);
}

/**
 * 命令面板（Ctrl+K）：跳转页面 / 插件页 / 快捷操作；以 / 开头直接执行 Bot 命令。
 * 输入框是 combobox，列表是 listbox，↑↓ 选择、Enter 打开、Esc 关闭。
 */
export function CommandPalette({ isOpen, onClose, items, onCommand, placeholder = "跳转到页面、搜索插件，或输入 /命令 直接执行…", limit = 50 }: CommandPaletteProps) {
  const [query, setQuery] = useState("");
  const [sel, setSel] = useState(0);
  const listRef = useRef<HTMLDivElement>(null);
  const baseId = useId();
  useEffect(() => { if (isOpen) { setQuery(""); setSel(0); } }, [isOpen]);

  const isCmd = !!onCommand && query.trim().startsWith("/");
  const shown: PaletteItem[] = useMemo(() => {
    if (isCmd) {
      const cmd = query.trim();
      return [{ id: "__exec", group: "执行命令", icon: "terminal", title: `执行 ${cmd}`, hint: "以控制台身份执行，结果以通知显示", run: () => onCommand!(cmd) }];
    }
    return filterPaletteItems(items, query, limit);
  }, [isCmd, query, items, limit, onCommand]);
  const cur = Math.min(sel, Math.max(0, shown.length - 1));

  useEffect(() => {
    listRef.current?.querySelector(`[data-i="${cur}"]`)?.scrollIntoView({ block: "nearest" });
  }, [cur]);

  const run = (i: number) => {
    const it = shown[i];
    if (!it) return;
    onClose();
    // 等对话框卸载、焦点归还后再执行，避免跳转后焦点落回触发器
    setTimeout(() => it.run(), 0);
  };
  const onKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "ArrowDown") { e.preventDefault(); setSel(Math.min(cur + 1, shown.length - 1)); }
    else if (e.key === "ArrowUp") { e.preventDefault(); setSel(Math.max(cur - 1, 0)); }
    else if (e.key === "Home" && e.ctrlKey) { e.preventDefault(); setSel(0); }
    else if (e.key === "End" && e.ctrlKey) { e.preventDefault(); setSel(shown.length - 1); }
    else if (e.key === "Enter") { e.preventDefault(); run(cur); }
  };

  const optId = (i: number) => `${baseId}-opt-${i}`;
  let lastGroup = "";

  return (
    <ModalOverlay isOpen={isOpen} onOpenChange={(o) => !o && onClose()} isDismissable className={s.scrim}>
      <Modal className={s.palette}>
        <AriaDialog aria-label="命令面板" className={s.dialog}>
          <div className={s.inputRow}>
            <Icon name="search" size="lg" />
            <input
              autoFocus
              value={query}
              onChange={(e) => { setQuery(e.target.value); setSel(0); }}
              onKeyDown={onKey}
              placeholder={placeholder}
              role="combobox"
              aria-expanded="true"
              aria-controls={`${baseId}-list`}
              aria-activedescendant={shown.length ? optId(cur) : undefined}
              aria-autocomplete="list"
              aria-label="搜索命令"
              autoComplete="off"
              spellCheck={false}
            />
          </div>
          <div className={s.list} id={`${baseId}-list`} role="listbox" aria-label="结果" ref={listRef}>
            {shown.length === 0 && (
              <div className={s.empty}><Icon name="search" size="lg" />没有匹配项{onCommand ? "，试试以 / 开头执行命令" : ""}</div>
            )}
            {shown.map((it, i) => {
              const head = it.group !== lastGroup ? ((lastGroup = it.group), <div className={s.group} role="presentation">{it.group}</div>) : null;
              return (
                <div key={it.id} role="none">
                  {head}
                  <div
                    id={optId(i)}
                    data-i={i}
                    role="option"
                    aria-selected={i === cur}
                    className={cx(s.item, i === cur && s.sel)}
                    onClick={() => run(i)}
                    onMouseMove={() => i !== cur && setSel(i)}
                  >
                    <Icon name={it.icon ?? "arrow-r"} />
                    <span className={s.t}>{it.title}</span>
                    {it.hint && <span className={s.hint}>{it.hint}</span>}
                  </div>
                </div>
              );
            })}
          </div>
          <div className={s.foot}>
            <span><kbd>↑</kbd><kbd>↓</kbd> 选择</span>
            <span><kbd>Enter</kbd> 打开</span>
            <span className={s.hideM}><kbd>Esc</kbd> 关闭</span>
            {onCommand && <span className={s.right}><kbd>/</kbd> 开头 = 执行命令</span>}
          </div>
        </AriaDialog>
      </Modal>
    </ModalOverlay>
  );
}
