import type { Key, ReactNode } from "react";
import { Checkbox as AriaCheckbox, Switch as AriaSwitch, ToggleButton, ToggleButtonGroup } from "react-aria-components";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./Toggle.module.css";

export interface SwitchProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  /** 可见文字；省略时请给 aria-label */
  children?: ReactNode;
  "aria-label"?: string;
  isDisabled?: boolean;
  className?: string;
}

/** 开关（role=switch，空格切换） */
export function Switch({ checked, onChange, children, isDisabled, className, ...aria }: SwitchProps) {
  return (
    <AriaSwitch isSelected={checked} onChange={onChange} isDisabled={isDisabled} className={cx(s.switchRoot, className)} aria-label={aria["aria-label"]}>
      <span className={s.track} aria-hidden />
      {children}
    </AriaSwitch>
  );
}

export interface SegmentedOption<K extends string = string> {
  value: K;
  label: ReactNode;
  icon?: IconName;
  /** 右侧计数（如级别筛选） */
  count?: number;
  disabled?: boolean;
  /** 只有图标时的可访问名称 */
  "aria-label"?: string;
}

export interface SegmentedProps<K extends string = string> {
  options: SegmentedOption<K>[];
  value: K;
  onChange: (value: K) => void;
  "aria-label": string;
  className?: string;
}

/** 分段控件：单选，方向键在选项间移动 */
export function Segmented<K extends string = string>({ options, value, onChange, className, ...aria }: SegmentedProps<K>) {
  return (
    <ToggleButtonGroup
      selectionMode="single"
      disallowEmptySelection
      selectedKeys={[value]}
      onSelectionChange={(keys: Set<Key>) => {
        const k = [...keys][0];
        if (k != null) onChange(String(k) as K);
      }}
      aria-label={aria["aria-label"]}
      className={cx(s.seg, className)}
    >
      {options.map((o) => (
        <ToggleButton key={o.value} id={o.value} isDisabled={o.disabled} className={s.segBtn} aria-label={o["aria-label"]}>
          {o.icon && <Icon name={o.icon} size="sm" />}
          {o.label}
          {o.count != null && <span className={s.segN}>{o.count}</span>}
        </ToggleButton>
      ))}
    </ToggleButtonGroup>
  );
}

export interface CheckboxProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  indeterminate?: boolean;
  children?: ReactNode;
  "aria-label"?: string;
  isDisabled?: boolean;
  className?: string;
}

export function Checkbox({ checked, onChange, indeterminate, children, isDisabled, className, ...aria }: CheckboxProps) {
  return (
    <AriaCheckbox isSelected={checked} isIndeterminate={indeterminate} onChange={onChange} isDisabled={isDisabled} className={cx(s.cb, className)} aria-label={aria["aria-label"]}>
      <span className={s.box} aria-hidden>
        <Icon name={indeterminate ? "minus" : "check"} />
      </span>
      {children}
    </AriaCheckbox>
  );
}
