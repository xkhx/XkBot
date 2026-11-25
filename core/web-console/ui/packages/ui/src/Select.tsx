import type { Key, ReactNode } from "react";
import {
  Button as AriaButton,
  ComboBox as AriaComboBox,
  Input as AriaInput,
  Label,
  ListBox,
  ListBoxItem,
  Popover,
  Select as AriaSelect,
  SelectValue,
  Text,
} from "react-aria-components";
import { cx } from "./cx";
import { Icon } from "./icons";
import s from "./Field.module.css";

export interface SelectOption<K extends string = string> {
  value: K;
  label: string;
  description?: string;
  disabled?: boolean;
}

interface CommonProps<K extends string> {
  options: SelectOption<K>[];
  /** 可见标签；省略时必须提供 aria-label */
  label?: ReactNode;
  "aria-label"?: string;
  help?: ReactNode;
  placeholder?: string;
  isDisabled?: boolean;
  className?: string;
}

function Options<K extends string>({ options }: { options: SelectOption<K>[] }) {
  return (
    <ListBox className={s.listbox} items={options.map((o) => ({ ...o, id: o.value }))} renderEmptyState={() => <div className={s.emptyOpt}>无匹配项</div>}>
      {(o) => (
        <ListBoxItem id={o.value} textValue={o.label} isDisabled={o.disabled} className={s.option}>
          <div style={{ minWidth: 0 }}>
            <Text slot="label">{o.label}</Text>
            {o.description && <Text slot="description" className={s.optionDesc} style={{ display: "block" }}>{o.description}</Text>}
          </div>
          <Icon name="check" className={s.check} />
        </ListBoxItem>
      )}
    </ListBox>
  );
}

export interface SelectProps<K extends string = string> extends CommonProps<K> {
  value: K | null;
  onChange: (value: K) => void;
}

/** 下拉选择（React Aria Select：键盘、类型选择、焦点管理） */
export function Select<K extends string = string>({ options, value, onChange, label, help, placeholder = "请选择", isDisabled, className, ...aria }: SelectProps<K>) {
  return (
    <AriaSelect
      className={cx(s.field, className)}
      selectedKey={value}
      onSelectionChange={(k: Key | null) => k != null && onChange(String(k) as K)}
      isDisabled={isDisabled}
      placeholder={placeholder}
      aria-label={aria["aria-label"]}
    >
      {label && <Label className={s.label}>{label}</Label>}
      <AriaButton className={cx(s.input, s.trigger)}>
        <SelectValue className={s.value} />
        <Icon name="chev-d" />
      </AriaButton>
      {help && <Text slot="description" className={s.help}>{help}</Text>}
      <Popover className={s.popover} offset={4}>
        <Options options={options} />
      </Popover>
    </AriaSelect>
  );
}

export interface ComboboxProps<K extends string = string> extends CommonProps<K> {
  /** 选中的值（选择模式） */
  value?: K | null;
  onChange?: (value: K | null) => void;
  /** 输入文本（受控）；允许自由输入时配合 allowsCustomValue */
  inputValue?: string;
  onInputChange?: (text: string) => void;
  allowsCustomValue?: boolean;
  mono?: boolean;
}

/** 组合框：输入过滤 + 下拉候选（React Aria ComboBox） */
export function Combobox<K extends string = string>({ options, value, onChange, inputValue, onInputChange, allowsCustomValue, label, help, placeholder, isDisabled, mono, className, ...aria }: ComboboxProps<K>) {
  return (
    <AriaComboBox
      className={cx(s.field, className)}
      selectedKey={value === undefined ? undefined : value}
      onSelectionChange={(k: Key | null) => onChange?.(k == null ? null : (String(k) as K))}
      inputValue={inputValue}
      onInputChange={onInputChange}
      allowsCustomValue={allowsCustomValue}
      isDisabled={isDisabled}
      aria-label={aria["aria-label"]}
      menuTrigger="focus"
      defaultItems={options.map((o) => ({ ...o, id: o.value }))}
    >
      {label && <Label className={s.label}>{label}</Label>}
      <div className={s.combo}>
        <AriaInput className={cx(s.input, mono && s.mono)} placeholder={placeholder} />
        <AriaButton className={s.comboBtn} aria-label="展开候选">
          <Icon name="chev-d" />
        </AriaButton>
      </div>
      {help && <Text slot="description" className={s.help}>{help}</Text>}
      <Popover className={s.popover} offset={4}>
        <ListBox className={s.listbox} renderEmptyState={() => <div className={s.emptyOpt}>无匹配项</div>}>
          {(o: SelectOption<K> & { id: K }) => (
            <ListBoxItem id={o.id} textValue={o.label} isDisabled={o.disabled} className={s.option}>
              <div style={{ minWidth: 0 }}>
                <Text slot="label">{o.label}</Text>
                {o.description && <Text slot="description" className={s.optionDesc} style={{ display: "block" }}>{o.description}</Text>}
              </div>
              <Icon name="check" className={s.check} />
            </ListBoxItem>
          )}
        </ListBox>
      </Popover>
    </AriaComboBox>
  );
}
