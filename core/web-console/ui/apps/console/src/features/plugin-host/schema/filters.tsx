import { useEffect, useRef, useState } from "react";
import { Button, Chip, Field, Input, Search, Select } from "@xkbot/ui";
import type { FilterField, FiltersNode } from "@xkbot/plugin-sdk";
import { useSchemaCtx } from "./context";
import s from "./schema.module.css";

function parseMulti(value: string | undefined): string[] {
  if (!value) return [];
  try {
    const parsed: unknown = JSON.parse(value);
    if (Array.isArray(parsed)) return parsed.map(String);
  } catch { /* accept legacy comma-separated values */ }
  return value.split(",").filter(Boolean);
}

/** 搜索输入写入 URL 前的防抖时长：避免每个按键都改 URL、重置页码、重拉数据源 */
export const SEARCH_DEBOUNCE_MS = 300;

/** 筛选栏搜索框：本地即时回显，停止输入 SEARCH_DEBOUNCE_MS 后再写 URL；URL 被外部改动（清空等）时跟随 */
function DebouncedSearch({ label, placeholder, value, onCommit }: { label: string; placeholder?: string; value: string; onCommit: (next: string) => void }) {
  const [draft, setDraft] = useState(value);
  const commitRef = useRef(onCommit);
  commitRef.current = onCommit;
  useEffect(() => { setDraft(value); }, [value]);
  useEffect(() => {
    if (draft === value) return;
    const t = setTimeout(() => commitRef.current(draft), SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(t);
  }, [draft, value]);
  return <Search aria-label={label} placeholder={placeholder ?? label} value={draft} onChange={setDraft} />;
}

function FilterControl({ field }: { field: FilterField }) {
  const ctx = useSchemaCtx();
  const value = ctx.query[field.key] ?? field.default ?? "";
  const set = (key: string, next: string) => ctx.updateQuery?.({ [key]: next || undefined });
  const options = (field.options ?? []).map((o) => ({ value: String(o.value), label: String(o.label ?? o.value) }));
  switch (field.kind) {
    case "search":
      return <DebouncedSearch label={field.label} placeholder={field.placeholder} value={value} onCommit={(next) => set(field.key, next)} />;
    case "select": {
      const all = [{ value: "__all__", label: "全部" }, ...options];
      return <Select aria-label={field.label} options={all} value={value || "__all__"} onChange={(next) => set(field.key, next === "__all__" ? "" : next)} />;
    }
    case "multiselect": {
      const selected = parseMulti(ctx.query[field.key] ?? field.default);
      return (
        <fieldset className={s.filterMulti}>
          <legend>{field.label}</legend>
          <div className={s.filterChips}>
            {options.map((o) => {
              const on = selected.includes(o.value);
              return <Chip key={o.value} selected={on} onClick={() => {
                const next = on ? selected.filter((v) => v !== o.value) : [...selected, o.value];
                set(field.key, next.length ? JSON.stringify(next) : "");
              }}>{o.label}</Chip>;
            })}
          </div>
        </fieldset>
      );
    }
    case "date-range":
      return (
        <div className={s.filterDates}>
          <Field label={`${field.label} 起`}><Input type="date" value={value} onChange={(e) => set(field.key, e.target.value)} /></Field>
          <Field label={`${field.label} 止`}><Input type="date" value={ctx.query[field.endKey ?? ""] ?? field.defaultEnd ?? ""} onChange={(e) => field.endKey && set(field.endKey, e.target.value)} /></Field>
        </div>
      );
    default:
      return null;
  }
}

export function FiltersView({ node }: { node: FiltersNode }) {
  const ctx = useSchemaCtx();
  const fields = Array.isArray(node.fields) ? node.fields : [];
  const clear = () => {
    const patch: Record<string, string | undefined> = {};
    for (const field of fields) {
      patch[field.key] = field.default;
      if (field.endKey) patch[field.endKey] = field.defaultEnd;
    }
    ctx.updateQuery?.(patch);
  };
  return (
    <div className={s.filterBar} role="group" aria-label="筛选条件">
      {fields.map((field) => <div className={s.filterField} key={field.key}><FilterControl field={field} /></div>)}
      <Button size="sm" variant="ghost" icon="x" onPress={clear}>{node.clearLabel ?? "清空"}</Button>
    </div>
  );
}
