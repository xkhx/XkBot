import type { CSSProperties, ReactNode } from "react";
import { Button as AriaButton, type ButtonProps as AriaButtonProps } from "react-aria-components";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./Button.module.css";

export type ButtonVariant = "default" | "primary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "md" | "sm";

/** 给非按钮元素（路由 Link、<a>）套用按钮外观 */
export function buttonClass(opts: { variant?: ButtonVariant; size?: ButtonSize; iconOnly?: boolean; block?: boolean; className?: string } = {}) {
  const { variant = "default", size = "md", iconOnly, block, className } = opts;
  return cx(
    s.btn,
    variant === "primary" && s.primary,
    variant === "ghost" && s.ghost,
    variant === "danger" && s.danger,
    variant === "danger-solid" && s.dangerSolid,
    size === "sm" && s.sm,
    iconOnly && s.icon,
    block && s.block,
    className,
  );
}

export interface ButtonProps extends Omit<AriaButtonProps, "children" | "className" | "style"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  /** 左侧图标 */
  icon?: IconName;
  /** 右侧图标 */
  iconRight?: IconName;
  /** 加载中：显示转圈并阻止再次触发 */
  loading?: boolean;
  block?: boolean;
  className?: string;
  style?: CSSProperties;
  children?: ReactNode;
}

/**
 * 按钮（React Aria Button）。事件用 `onPress`（同时支持键盘、触摸、鼠标）。
 * 变体：default / primary（主操作，金色）/ ghost / danger / danger-solid。
 */
export function Button({ variant = "default", size = "md", icon, iconRight, loading, block, className, children, isDisabled, ...rest }: ButtonProps) {
  return (
    <AriaButton
      {...rest}
      isDisabled={isDisabled}
      isPending={loading || undefined}
      className={buttonClass({ variant, size, block, className })}
    >
      {loading ? <Icon name="refresh" spin size={size === "sm" ? "sm" : "md"} /> : icon && <Icon name={icon} size={size === "sm" ? "sm" : "md"} />}
      {children}
      {iconRight && <Icon name={iconRight} size={size === "sm" ? "sm" : "md"} />}
    </AriaButton>
  );
}

export interface IconButtonProps extends Omit<ButtonProps, "icon" | "iconRight" | "children" | "block"> {
  icon: IconName;
  /** 必填：可访问名称（同时作为 title 提示） */
  label: string;
}

/** 只有图标的按钮；`label` 必填，作为 aria-label 与 title */
export function IconButton({ icon, label, variant = "ghost", size = "md", loading, className, ...rest }: IconButtonProps) {
  return (
    <AriaButton
      {...rest}
      aria-label={label}
      isPending={loading || undefined}
      className={buttonClass({ variant, size, iconOnly: true, className })}
    >
      {/* title 放在内部元素上：RAC Button 不透传 title */}
      <span title={label} style={{ display: "contents" }}>
        <Icon name={loading ? "refresh" : icon} spin={loading} size={size === "sm" ? "sm" : "md"} />
      </span>
    </AriaButton>
  );
}
