import { cloneElement, isValidElement, useId, type InputHTMLAttributes, type ReactElement, type ReactNode, type Ref, type TextareaHTMLAttributes } from "react";
import { cx } from "./cx";
import { Icon } from "./icons";
import s from "./Field.module.css";

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  mono?: boolean;
  invalid?: boolean;
  ref?: Ref<HTMLInputElement>;
}

/** 单行输入框（原生 input，随密度改变高度） */
export function Input({ mono, invalid, className, ...rest }: InputProps) {
  return <input {...rest} aria-invalid={invalid || rest["aria-invalid"] || undefined} className={cx(s.input, mono && s.mono, className)} />;
}

export interface TextareaProps extends TextareaHTMLAttributes<HTMLTextAreaElement> {
  mono?: boolean;
  invalid?: boolean;
  ref?: Ref<HTMLTextAreaElement>;
}

export function Textarea({ mono, invalid, className, ...rest }: TextareaProps) {
  return <textarea {...rest} aria-invalid={invalid || undefined} className={cx(s.input, s.textarea, mono && s.mono, className)} />;
}

export interface SearchProps extends Omit<InputProps, "value" | "onChange" | "type"> {
  value: string;
  onChange: (value: string) => void;
  /** 外层容器 className（控制宽度 / flex） */
  wrapClassName?: string;
}

/** 搜索框：左侧放大镜，有内容时显示清除按钮；Esc 清空 */
export function Search({ value, onChange, wrapClassName, placeholder = "搜索", onKeyDown, ...rest }: SearchProps) {
  return (
    <div className={cx(s.search, wrapClassName)}>
      <Icon name="search" />
      <Input
        type="search"
        role="searchbox"
        aria-label={rest["aria-label"] ?? placeholder}
        placeholder={placeholder}
        {...rest}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === "Escape" && value) { e.stopPropagation(); onChange(""); }
          onKeyDown?.(e);
        }}
      />
      {value && (
        <button type="button" className={s.clear} aria-label="清除搜索" onClick={() => onChange("")}>
          <Icon name="x" size="sm" />
        </button>
      )}
    </div>
  );
}

export interface FieldProps {
  label: ReactNode;
  help?: ReactNode;
  error?: ReactNode;
  required?: boolean;
  className?: string;
  /** 单个表单控件；会自动注入 id / aria-describedby / aria-invalid */
  children: ReactElement<{ id?: string; "aria-describedby"?: string; "aria-invalid"?: boolean | "true" | "false" }>;
}

/** 表单字段：标签 + 控件 + 说明 / 错误，自动关联 label 与 aria 属性 */
export function Field({ label, help, error, required, className, children }: FieldProps) {
  const auto = useId();
  const id = (isValidElement(children) && children.props.id) || auto;
  const helpId = help ? `${id}-help` : undefined;
  const errId = error ? `${id}-err` : undefined;
  const describedBy = [errId, helpId].filter(Boolean).join(" ") || undefined;
  return (
    <div className={cx(s.field, className)}>
      <label htmlFor={id} className={s.label}>
        {label}
        {required && <span className={s.required} aria-hidden>*</span>}
      </label>
      {cloneElement(children, { id, "aria-describedby": describedBy, ...(error ? { "aria-invalid": true } : {}) })}
      {error && <div id={errId} className={s.error}>{error}</div>}
      {help && <div id={helpId} className={s.help}>{help}</div>}
    </div>
  );
}

export const fieldStyles = s;
