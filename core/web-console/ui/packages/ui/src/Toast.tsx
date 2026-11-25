import { useEffect, useSyncExternalStore, type ReactNode } from "react";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./Toast.module.css";

export type ToastKind = "ok" | "info" | "warn" | "danger";

export interface ToastItem {
  id: number;
  title: ReactNode;
  desc?: ReactNode;
  kind: ToastKind;
  /** 自动消失毫秒数；0 = 不自动消失 */
  duration: number;
  /** 正在退出（动画中） */
  leaving?: boolean;
  /** 去重键：同键的通知在显示期间不会重复弹出（如「权限不足」） */
  dedupeKey?: string;
}

export interface ToastOptions {
  desc?: ReactNode;
  kind?: ToastKind;
  duration?: number;
  dedupeKey?: string;
}

let seq = 0;
let items: ToastItem[] = [];
const subs = new Set<() => void>();
const emit = () => subs.forEach((f) => f());
const MAX = 5;

/**
 * 显示一条通知。可在任意位置调用（React 之外也可以，例如 API 客户端）。
 * `toast("已重载", "signin v2.3.1", "ok")` 或 `toast("已重载", { desc, kind })`
 */
export function toast(title: ReactNode, descOrOpts?: ReactNode | ToastOptions, kind?: ToastKind): number {
  const opts: ToastOptions =
    descOrOpts && typeof descOrOpts === "object" && !isNode(descOrOpts) ? (descOrOpts as ToastOptions) : { desc: descOrOpts as ReactNode, kind };
  if (opts.dedupeKey && items.some((t) => t.dedupeKey === opts.dedupeKey && !t.leaving)) return -1;
  const k = opts.kind ?? kind ?? "ok";
  const item: ToastItem = { id: ++seq, title, desc: opts.desc, kind: k, duration: opts.duration ?? (k === "danger" ? 6000 : 3600), dedupeKey: opts.dedupeKey };
  items = [...items, item].slice(-MAX);
  emit();
  return item.id;
}
function isNode(v: unknown): boolean {
  return typeof v === "object" && v !== null && "$$typeof" in (v as object);
}

export function dismissToast(id: number) {
  if (!items.some((t) => t.id === id && !t.leaving)) return;
  items = items.map((t) => (t.id === id ? { ...t, leaving: true } : t));
  emit();
  setTimeout(() => { items = items.filter((t) => t.id !== id); emit(); }, 220);
}

/** 测试用：清空 */
export function clearToasts() { items = []; emit(); }

export function useToasts(): ToastItem[] {
  return useSyncExternalStore((f) => { subs.add(f); return () => subs.delete(f); }, () => items, () => items);
}

/** 便捷 hook：返回 toast 函数（与直接 import toast 等价） */
export function useToast() { return toast; }

const ICON: Record<ToastKind, IconName> = { ok: "check", info: "info", warn: "alert", danger: "alert" };

function ToastView({ t }: { t: ToastItem }) {
  useEffect(() => {
    if (!t.duration) return;
    const id = setTimeout(() => dismissToast(t.id), t.duration);
    return () => clearTimeout(id);
  }, [t.id, t.duration]);
  return (
    <div className={cx(s.toast, s[t.kind], t.leaving && s.out)} role={t.kind === "danger" ? "alert" : "status"}>
      <Icon name={ICON[t.kind]} />
      <div className={s.body}>
        <div className={s.t}>{t.title}</div>
        {t.desc != null && t.desc !== "" && <div className={s.d}>{t.desc}</div>}
      </div>
      <button type="button" className={s.close} aria-label="关闭通知" onClick={() => dismissToast(t.id)}><Icon name="x" size="sm" /></button>
    </div>
  );
}

/** 通知容器：放在应用根部一次（OverlayHost 已包含） */
export function Toaster() {
  const list = useToasts();
  return (
    <div className={s.toasts} aria-live="polite" aria-label="通知">
      {list.map((t) => <ToastView key={t.id} t={t} />)}
    </div>
  );
}
