import { useEffect, useId, useState, useSyncExternalStore, type ReactElement, type ReactNode } from "react";
import {
  Dialog as AriaDialog,
  Heading,
  Menu as AriaMenu,
  MenuItem as AriaMenuItem,
  MenuTrigger,
  Modal,
  ModalOverlay,
  Popover,
  Separator,
  Tooltip as AriaTooltip,
  TooltipTrigger,
  type MenuItemProps as AriaMenuItemProps,
  type Placement,
} from "react-aria-components";
import { Button, IconButton } from "./Button";
import { cx } from "./cx";
import { Input } from "./Field";
import { Icon, type IconName } from "./icons";
import s from "./Overlay.module.css";

/* ============================================================
   Drawer：右侧检查抽屉。列表点击默认打开它，保留列表上下文。
   ============================================================ */

export interface DrawerProps {
  isOpen: boolean;
  onClose: () => void;
  title: ReactNode;
  sub?: ReactNode;
  /** 标题左侧（头像、图标） */
  head?: ReactNode;
  foot?: ReactNode;
  wide?: boolean;
  children: ReactNode;
}

export function Drawer({ isOpen, onClose, title, sub, head, foot, wide, children }: DrawerProps) {
  return (
    <ModalOverlay isOpen={isOpen} onOpenChange={(o) => !o && onClose()} isDismissable className={cx(s.scrim, s.drawerScrim)}>
      <Modal className={cx(s.drawer, wide && s.wide)}>
        <AriaDialog className={s.dialogInner}>
          <div className={s.drawerHead}>
            {head}
            <div style={{ flex: 1, minWidth: 0 }}>
              <Heading slot="title" level={3}>{title}</Heading>
              {sub != null && <div className={s.drawerSub}>{sub}</div>}
            </div>
            <IconButton icon="x" label="关闭" onPress={onClose} />
          </div>
          <div className={s.drawerBody}>{children}</div>
          {foot != null && <div className={s.drawerFoot}>{foot}</div>}
        </AriaDialog>
      </Modal>
    </ModalOverlay>
  );
}

/* ============================================================
   Dialog：通用模态对话框
   ============================================================ */

export interface DialogProps {
  isOpen: boolean;
  onClose: () => void;
  title: ReactNode;
  icon?: ReactNode;
  children?: ReactNode;
  foot?: ReactNode;
  role?: "dialog" | "alertdialog";
  wide?: boolean;
  /** 点击遮罩是否关闭（默认 true；alertdialog 默认 false） */
  dismissable?: boolean;
  /** 标题下方的说明文字 */
  sub?: ReactNode;
  /** 标题区右侧显示关闭按钮（默认 false） */
  closable?: boolean;
}

/** 标题区固定，正文超出视口高度时在框内滚动，底部操作栏始终可见 */
export function Dialog({ isOpen, onClose, title, icon, children, foot, role = "dialog", wide, dismissable, sub, closable }: DialogProps) {
  return (
    <ModalOverlay isOpen={isOpen} onOpenChange={(o) => !o && onClose()} isDismissable={dismissable ?? role !== "alertdialog"} className={cx(s.scrim, s.dialogScrim)}>
      <Modal className={cx(s.dialog, wide && s.wideDialog)}>
        <AriaDialog role={role} className={s.dialogInner}>
          <div className={s.dialogHead}>
            <div className={s.dialogTitle}>
              <Heading slot="title" level={3}>{icon}{title}</Heading>
              {sub != null && <div className={s.dialogSub}>{sub}</div>}
            </div>
            {closable && <IconButton icon="x" label="关闭" onPress={onClose} />}
          </div>
          <div className={s.dialogBody}>{children}</div>
          {foot != null && <div className={s.dialogFoot}>{foot}</div>}
        </AriaDialog>
      </Modal>
    </ModalOverlay>
  );
}

/* ============================================================
   ConfirmDialog：危险操作的二次确认；typeToConfirm 用于影响面大的操作
   ============================================================ */

export interface ConfirmOptions {
  title: ReactNode;
  body?: ReactNode;
  okText?: string;
  cancelText?: string;
  danger?: boolean;
  /** 需要逐字输入该文本才能确认 */
  typeToConfirm?: string;
  /** 显示「此操作会以你的账号写入审计日志」，默认 true */
  audit?: boolean;
  /** 确认时执行；返回 Promise 时按钮显示加载，抛错则在框内显示错误并保持打开 */
  onConfirm?: () => unknown | Promise<unknown>;
}

export interface ConfirmDialogProps extends ConfirmOptions {
  isOpen: boolean;
  onClose: (confirmed: boolean) => void;
}

export function ConfirmDialog({ isOpen, onClose, title, body, okText = "确认", cancelText = "取消", danger, typeToConfirm, audit = true, onConfirm }: ConfirmDialogProps) {
  const [typed, setTyped] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const inputId = useId();
  useEffect(() => { if (isOpen) { setTyped(""); setErr(null); setBusy(false); } }, [isOpen]);
  const canOk = !typeToConfirm || typed.trim() === typeToConfirm;

  const ok = async () => {
    if (!canOk || busy) return;
    if (onConfirm) {
      setBusy(true); setErr(null);
      try { await onConfirm(); } catch (e) { setBusy(false); setErr(e instanceof Error ? e.message : String(e)); return; }
      setBusy(false);
    }
    onClose(true);
  };

  return (
    <Dialog
      isOpen={isOpen}
      onClose={() => !busy && onClose(false)}
      role="alertdialog"
      title={title}
      icon={danger ? <span className={s.dangerIc}><Icon name="alert" size="lg" /></span> : undefined}
      foot={
        <>
          <Button variant="ghost" onPress={() => onClose(false)} isDisabled={busy}>{cancelText}</Button>
          <Button variant={danger ? "danger-solid" : "primary"} onPress={ok} isDisabled={!canOk} loading={busy} autoFocus={!typeToConfirm}>{okText}</Button>
        </>
      }
    >
      {body != null && <div className={s.dialogText}>{body}</div>}
      {typeToConfirm && (
        <form className={s.typeField} onSubmit={(e) => { e.preventDefault(); void ok(); }}>
          <label htmlFor={inputId} style={{ fontSize: "var(--fs-sm)", fontWeight: 500, display: "block", marginBottom: 6 }}>
            输入 <code>{typeToConfirm}</code> 以确认
          </label>
          <Input id={inputId} mono autoComplete="off" autoFocus value={typed} onChange={(e) => setTyped(e.target.value)} />
        </form>
      )}
      {err && <div className={s.dlgError} role="alert">{err}</div>}
      {audit && <div className={s.auditNote}><Icon name="audit" />此操作会以你的账号写入审计日志</div>}
    </Dialog>
  );
}

/* 命令式 confirm()：在 <OverlayHost/> 中渲染，任何地方（含非 React 代码）都可调用 */
type ConfirmReq = ConfirmOptions & { id: number; resolve: (v: boolean) => void };
let confirmSeq = 0;
let confirmQueue: ConfirmReq[] = [];
const confirmSubs = new Set<() => void>();
const emitConfirm = () => confirmSubs.forEach((f) => f());

/** 打开确认框，用户确认后 resolve(true)。若传 onConfirm，会等它完成后才关闭 */
export function confirm(opts: ConfirmOptions): Promise<boolean> {
  return new Promise((resolve) => {
    confirmQueue = [...confirmQueue, { ...opts, id: ++confirmSeq, resolve }];
    emitConfirm();
  });
}

export function ConfirmHost() {
  const queue = useSyncExternalStore(
    (f) => { confirmSubs.add(f); return () => confirmSubs.delete(f); },
    () => confirmQueue,
    () => confirmQueue,
  );
  const cur = queue[0];
  if (!cur) return null;
  const { id, resolve, ...opts } = cur;
  return (
    <ConfirmDialog
      key={id}
      isOpen
      {...opts}
      onClose={(v) => {
        confirmQueue = confirmQueue.filter((q) => q.id !== id);
        emitConfirm();
        resolve(v);
      }}
    />
  );
}

/* ============================================================
   Tooltip：子元素须可聚焦（Button / IconButton 或 RAC Focusable）
   ============================================================ */

export function Tooltip({ content, children, placement = "top", delay = 500 }: { content: ReactNode; children: ReactElement; placement?: Placement; delay?: number }) {
  return (
    <TooltipTrigger delay={delay} closeDelay={100}>
      {children}
      <AriaTooltip placement={placement} offset={6} className={s.tooltip}>{content}</AriaTooltip>
    </TooltipTrigger>
  );
}

/* ============================================================
   Menu：触发按钮 + 弹出菜单（方向键、类型选择、Esc 关闭）
   ============================================================ */

export interface MenuProps {
  /** 触发器：Button / IconButton（必须是 React Aria 按钮） */
  trigger: ReactElement;
  /** 菜单顶部的静态信息（账号名等） */
  header?: ReactNode;
  children: ReactNode;
  placement?: Placement;
  "aria-label": string;
  width?: number;
}

export function Menu({ trigger, header, children, placement = "bottom end", width, ...aria }: MenuProps) {
  return (
    <MenuTrigger>
      {trigger}
      <Popover placement={placement} offset={6} className={s.popover} style={width ? { width } : undefined}>
        {header != null && <div className={s.menuHead}>{header}</div>}
        <AriaMenu aria-label={aria["aria-label"]} className={s.menu}>
          {children}
        </AriaMenu>
      </Popover>
    </MenuTrigger>
  );
}

export interface MenuItemProps extends Omit<AriaMenuItemProps, "className" | "children"> {
  icon?: IconName;
  danger?: boolean;
  shortcut?: string;
  children: ReactNode;
}

export function MenuItem({ icon, danger, shortcut, children, textValue, ...rest }: MenuItemProps) {
  return (
    <AriaMenuItem {...rest} textValue={textValue ?? (typeof children === "string" ? children : undefined)} className={cx(s.menuItem, danger && s.danger)}>
      {icon && <Icon name={icon} />}
      <span style={{ flex: 1, minWidth: 0 }}>{children}</span>
      {shortcut && <span className={s.kbd}>{shortcut}</span>}
    </AriaMenuItem>
  );
}

export function MenuSeparator() {
  return <Separator className={s.menuSep} />;
}

export const overlayStyles = s;
