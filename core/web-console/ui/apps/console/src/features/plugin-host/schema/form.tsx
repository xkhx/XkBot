/** form 节点：text / textarea / number / switch / select / multiselect / qq / group；提交时 body 为表单值对象 */
import { useEffect, useMemo, useState } from "react";
import { useQueries } from "@tanstack/react-query";
import { Chip, Callout, Field, Input, Select, Switch, Textarea } from "@xkbot/ui";
import type { FormField, FormNode } from "@xkbot/plugin-sdk";
import { api } from "@/api/endpoints";
import { qk } from "@/api/queries";
import { ActionButton } from "./actions";
import { fillTemplate, getPath } from "./bind";
import { useSchemaCtx } from "./context";
import s from "./schema.module.css";

export type FormValues = Record<string, unknown>;

export function initialValues(fields: FormField[]): FormValues {
  const out: FormValues = {};
  for (const f of fields) {
    const d = f.default;
    switch (f.kind) {
      case "switch": out[f.key] = d === true || d === "true"; break;
      case "multiselect": out[f.key] = Array.isArray(d) ? d.map(String) : []; break;
      default: out[f.key] = d == null ? "" : String(d);
    }
  }
  return out;
}

/** 字段级校验；返回 键 → 错误文案 */
export function validateForm(fields: FormField[], v: FormValues): Record<string, string> {
  const errs: Record<string, string> = {};
  for (const f of fields) {
    const x = v[f.key];
    const raw = x == null ? "" : String(x);
    const empty = x == null || raw.trim() === "" || (Array.isArray(x) && x.length === 0);
    if (f.required && f.kind !== "switch" && empty) { errs[f.key] = `请填写${f.label}`; continue; }
    if (empty) continue;
    const str = raw.trim();
    if (f.kind === "number") {
      const n = Number(str);
      if (!Number.isFinite(n)) errs[f.key] = "必须是数字";
      else if (f.min != null && n < f.min) errs[f.key] = `不能小于 ${f.min}`;
      else if (f.max != null && n > f.max) errs[f.key] = `不能大于 ${f.max}`;
    }
    if ((f.kind === "text" || f.kind === "textarea") && f.minLength != null && raw.length < f.minLength) errs[f.key] = `至少输入 ${f.minLength} 个字符`;
    if ((f.kind === "text" || f.kind === "textarea") && f.maxLength != null && raw.length > f.maxLength) errs[f.key] = `最多输入 ${f.maxLength} 个字符`;
    if (f.kind === "qq" && !/^[1-9]\d{4,11}$/.test(str)) errs[f.key] = "QQ 号为 5–12 位数字";
    if (f.kind === "group" && !/^[1-9]\d{4,11}$/.test(str)) errs[f.key] = "群号为 5–12 位数字";
  }
  return errs;
}

/** 提交值：number / qq / group 转为数字，空串转为 null */
export function toSubmitValues(fields: FormField[], v: FormValues): FormValues {
  const out: FormValues = {};
  for (const f of fields) {
    const x = v[f.key];
    if (f.kind === "number" || f.kind === "qq" || f.kind === "group") out[f.key] = x === "" || x == null ? null : Number(String(x).trim());
    else if (f.kind === "switch" || f.kind === "multiselect") out[f.key] = x;
    else out[f.key] = x === "" ? (f.required ? "" : null) : x;
  }
  return out;
}

export function FormView({ node }: { node: FormNode }) {
  const ctx = useSchemaCtx();
  const fields = Array.isArray(node.fields) ? node.fields.filter((f) => f && typeof f.key === "string") : [];
  const [values, setValues] = useState<FormValues>(() => initialValues(fields));
  const [errors, setErrors] = useState<Record<string, string>>({});
  const dynamicFields = useMemo(() => fields.filter((f) => !!f.optionsSource), [fields]);
  const optionQueries = useQueries({
    queries: dynamicFields.map((field) => {
      const source = field.optionsSource!;
      const query = Object.fromEntries(Object.entries(source.query ?? {}).map(([key, value]) => [
        key,
        fillTemplate(String(value ?? ""), { form: values, query: ctx.query, param: ctx.params }),
      ]));
      return {
        queryKey: qk.pluginUi.data(ctx.pluginId, source.source, query),
        queryFn: () => api.ui.data(ctx.pluginId, source.source, query),
      };
    }),
  });
  const dynamicOptions = useMemo(() => {
    const out: Record<string, Array<{ value: string; label: string }>> = {};
    dynamicFields.forEach((field, index) => {
      const source = field.optionsSource!;
      const data = optionQueries[index]?.data;
      const list = Array.isArray(data) ? data : Array.isArray(getPath(data, "items")) ? getPath(data, "items") as unknown[] : [];
      out[field.key] = list.map((item) => {
        const value = item && typeof item === "object" ? getPath(item, source.valueBind ?? "value") : item;
        const label = item && typeof item === "object" ? getPath(item, source.labelBind ?? "label") : item;
        return { value: String(value ?? ""), label: String(label ?? value ?? "") };
      }).filter((option) => option.value !== "");
    });
    return out;
  }, [dynamicFields, optionQueries]);
  const optionToken = JSON.stringify(dynamicFields.map((field, index) => [
    field.key,
    optionQueries[index]?.dataUpdatedAt,
    (dynamicOptions[field.key] ?? []).map((option) => option.value),
  ]));

  const set = (key: string, value: unknown) => {
    const invalidated = new Set([key]);
    let grew = true;
    while (grew) {
      grew = false;
      for (const field of dynamicFields) {
        if (invalidated.has(field.key)) continue;
        const templates = Object.values(field.optionsSource?.query ?? {});
        const depends = templates.some((template) => {
          const matches = String(template).matchAll(/\{\s*form\.([A-Za-z0-9_.$-]+)\s*\}/g);
          for (const match of matches) for (const parent of invalidated) {
            if (match[1] === parent || match[1].startsWith(`${parent}.`) || parent.startsWith(`${match[1]}.`)) return true;
          }
          return false;
        });
        if (depends) { invalidated.add(field.key); grew = true; }
      }
    }
    setValues((prev) => {
      const next = { ...prev, [key]: value };
      for (const dependent of invalidated) {
        if (dependent === key) continue;
        const field = fields.find((candidate) => candidate.key === dependent);
        next[dependent] = field?.kind === "multiselect" ? [] : "";
      }
      return next;
    });
    setErrors((prev) => {
      const next = { ...prev };
      for (const dependent of invalidated) delete next[dependent];
      return next;
    });
  };

  useEffect(() => {
    setValues((prev) => {
      let changed = false;
      const next = { ...prev };
      dynamicFields.forEach((field, index) => {
        const result = optionQueries[index];
        if (!result || result.isPending || result.isFetching || result.error) return;
        const allowed = new Set((dynamicOptions[field.key] ?? []).map((option) => option.value));
        const value = prev[field.key];
        if (Array.isArray(value)) {
          const kept = value.map(String).filter((item) => allowed.has(item));
          if (kept.length !== value.length) { next[field.key] = kept; changed = true; }
        } else if (value !== "" && value != null && !allowed.has(String(value))) {
          next[field.key] = "";
          changed = true;
        }
      });
      return changed ? next : prev;
    });
  }, [optionToken]);

  const control = (field: FormField) => {
    const value = values[field.key];
    const error = errors[field.key];
    const sourceIndex = dynamicFields.findIndex((candidate) => candidate.key === field.key);
    const sourceState = sourceIndex >= 0 ? optionQueries[sourceIndex] : undefined;
    const opts = (dynamicOptions[field.key] ?? field.options ?? []).map((option) => ({ value: String(option.value), label: String(option.label ?? option.value) }));
    switch (field.kind) {
      case "switch":
        return (
          <div key={field.key}>
            <Switch checked={value === true} onChange={(checked) => set(field.key, checked)}>{field.label}</Switch>
            {field.help && <div className={s.statHint} style={{ fontSize: "var(--fs-xs)", marginTop: 4 }}>{field.help}</div>}
          </div>
        );
      case "select":
        return (
          <div key={field.key}>
            <Select label={field.label} help={field.help} options={opts} value={value ? String(value) : null}
              onChange={(next) => set(field.key, next)} placeholder={sourceState?.isPending ? "加载选项…" : field.placeholder}
              isDisabled={!!sourceState?.isPending || !!sourceState?.isFetching || !!sourceState?.error} />
            {error && <div className={s.formErr} role="alert">{error}</div>}
            {sourceState?.error && <Callout tone="danger">选项加载失败：{sourceState.error.message}</Callout>}
          </div>
        );
      case "multiselect": {
        const selected = Array.isArray(value) ? (value as string[]) : [];
        return (
          <fieldset key={field.key} style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}>
            <legend style={{ fontSize: "var(--fs-sm)", fontWeight: 500, marginBottom: 6, padding: 0 }}>{field.label}{field.required && " *"}</legend>
            <div className={s.chips}>
              {opts.map((option) => <Chip key={option.value} selected={selected.includes(option.value)} onClick={() => set(field.key, selected.includes(option.value) ? selected.filter((item) => item !== option.value) : [...selected, option.value])}>{option.label}</Chip>)}
            </div>
            {sourceState?.error && <Callout tone="danger">选项加载失败：{sourceState.error.message}</Callout>}
            {error && <div className={s.formErr} role="alert">{error}</div>}
            {field.help && <div className={s.statHint} style={{ fontSize: "var(--fs-xs)", marginTop: 4 }}>{field.help}</div>}
          </fieldset>
        );
      }
      case "textarea":
        return <Field key={field.key} label={field.label} help={field.help} error={error} required={field.required}><Textarea rows={4} value={String(value ?? "")} placeholder={field.placeholder} minLength={field.minLength} maxLength={field.maxLength} onChange={(e) => set(field.key, e.target.value)} /></Field>;
      default: {
        const numeric = field.kind === "number" || field.kind === "qq" || field.kind === "group";
        return (
          <Field key={field.key} label={field.label} help={field.help} error={error} required={field.required}>
            <Input type={field.kind === "number" ? "number" : "text"} min={field.min} max={field.max} minLength={field.minLength} maxLength={field.maxLength}
              value={String(value ?? "")} placeholder={field.placeholder ?? (field.kind === "qq" ? "QQ 号" : field.kind === "group" ? "群号" : undefined)}
              inputMode={numeric ? "numeric" : undefined} mono={field.kind === "qq" || field.kind === "group"} onChange={(e) => set(field.key, e.target.value)} />
          </Field>
        );
      }
    }
  };

  return (
    <form className={s.form} onSubmit={(e) => e.preventDefault()} noValidate>
      <div className={s.formRow}>{fields.map(control)}</div>
      {node.submit && (
        <div className={s.formFoot}>
          <ActionButton
            action={{ tone: "primary", ...node.submit }}
            form={toSubmitValues(fields, values)}
            beforeRun={() => { const nextErrors = validateForm(fields, values); setErrors(nextErrors); return Object.keys(nextErrors).length === 0; }}
          />
        </div>
      )}
    </form>
  );
}
