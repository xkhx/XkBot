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

function FilterControl({ field }: { field: FilterField }) {
  const ctx = useSchemaCtx();
  const value = ctx.query[field.key] ?? field.default ?? "";
  const set = (key: string, next: string) => ctx.updateQuery?.({ [key]: next || undefined });
  const options = (field.options ?? []).map((o) => ({ value: String(o.value), label: String(o.label ?? o.value) }));
  switch (field.kind) {
    case "search":
      return <Search aria-label={field.label} placeholder={field.placeholder ?? field.label} value={value} onChange={(next) => set(field.key, next)} />;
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
