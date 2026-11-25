/**
 * 单个配置文件的表单（不依赖路由，便于单测）。离开提示由外层 PluginConfigForm 负责。
 */
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Badge, Button, Callout, Card, Field, Icon, Input, Select, Switch, Textarea, cx, fieldStyles, toast } from "@xkbot/ui";
import { api, isApiError, qk } from "@/api";
import type { PluginConfigField, PluginConfigFile } from "@/api/types";
import { useRole } from "@/auth/roles";
import { buildValues, dirtyKeys, extractFieldErrors, initialDraft, type Draft, type DraftValue, type FieldErrors } from "./model";
import s from "./PluginConfigForm.module.css";

const NULL_OPTION = "\u0000null";

export interface ConfigFileFormProps {
  pluginId: string;
  file: PluginConfigFile;
  compact?: boolean;
  /** 未保存状态变化时通知外层（离开提示、标签上的未保存标记） */
  onDirtyChange?: (dirty: boolean) => void;
}

/** 保存成功后：secret 字段草稿回到空（= 保持现值），其余以刚提交的草稿为新基线 */
function normalizeAfterSave(fields: PluginConfigField[], draft: Draft): Draft {
  const out: Draft = { ...draft };
  for (const f of fields) if (f.secret) out[f.key] = "";
  return out;
}

export function ConfigFileForm({ pluginId, file, compact, onDirtyChange }: ConfigFileFormProps) {
  const { isAdmin } = useRole();
  const readOnly = !isAdmin;
  const qc = useQueryClient();
  const [base, setBase] = useState<Draft>(() => initialDraft(file.fields));
  const [draft, setDraft] = useState<Draft>(base);
  const [errors, setErrors] = useState<FieldErrors>({});
  const changed = useMemo(() => dirtyKeys(base, draft), [base, draft]);
  const dirty = changed.length > 0;
  const dirtyRef = useRef(dirty);
  dirtyRef.current = dirty;

  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  useEffect(() => () => onDirtyChange?.(false), [onDirtyChange]);

  // 服务端数据刷新（保存后失效、他人修改）：没有未保存修改时同步
  useEffect(() => {
    if (dirtyRef.current) return;
    const d = initialDraft(file.fields);
    setBase(d);
    setDraft(d);
  }, [file]);

  const save = useMutation({
    mutationFn: (values: Record<string, unknown>) => api.ui.saveConfig(pluginId, { file: file.file, values }),
    meta: { silentError: true },
    onSuccess: (res) => {
      const fe = extractFieldErrors(res);
      if (fe) {
        setErrors(fe);
        toast("保存失败", `${Object.keys(fe).length} 个字段未通过校验，未写入`, "danger");
        return;
      }
      const next = normalizeAfterSave(file.fields, draft);
      setBase(next);
      setDraft(next);
      setErrors({});
      toast("配置已保存", res.message || `${file.file} · 已触发热重载`, "ok");
      void qc.invalidateQueries({ queryKey: qk.pluginUi.config(pluginId) });
    },
    onError: (err) => {
      const fe = isApiError(err) ? extractFieldErrors(err.body) : null;
      if (fe) setErrors(fe);
      if (isApiError(err) && err.notified) return;
      toast("保存失败", fe ? `${Object.keys(fe).length} 个字段未通过校验，未写入` : err.message, "danger");
    },
  });

  const set = (key: string, v: DraftValue) => {
    setDraft((d) => ({ ...d, [key]: v }));
    if (errors[key]) setErrors(({ [key]: _gone, ...rest }) => rest);
  };

  const submit = () => {
    if (readOnly || save.isPending) return;
    const { values, errors: local } = buildValues(file.fields, draft);
    if (Object.keys(local).length) {
      setErrors(local);
      toast("请修正表单错误", `${Object.keys(local).length} 个字段格式不正确`, "warn");
      return;
    }
    save.mutate(values);
  };

  const reset = () => { setDraft(base); setErrors({}); };

  const known = new Set(file.fields.map((f) => f.key));
  const orphan = Object.entries(errors).filter(([k]) => !known.has(k));

  const body = (
    <form
      className={cx(s.fields, compact && s.compactFields)}
      onSubmit={(e) => { e.preventDefault(); submit(); }}
      aria-label={`${file.title || file.file} 配置`}
      noValidate
    >
      {readOnly && !compact && <Callout tone="info" icon="lock">只读：修改插件配置需要管理员角色。</Callout>}
      {orphan.length > 0 && (
        <Callout tone="danger" icon="alert" title="保存被拒绝">
          {orphan.map(([k, v]) => <div key={k}><span className="mono">{k}</span>：{v}</div>)}
        </Callout>
      )}
      {file.fields.length === 0 && <div className={s.help}>该配置文件没有可编辑的字段。</div>}
      {file.fields.map((f) => (
        <FieldControl key={f.key} field={f} value={draft[f.key]} error={errors[f.key]} readOnly={readOnly} onChange={(v) => set(f.key, v)} />
      ))}
      {/* 回车提交 */}
      <button type="submit" hidden aria-hidden tabIndex={-1} />
    </form>
  );

  const actions = readOnly ? null : (
    <span className={s.footActions}>
      <Button size="sm" variant="ghost" onPress={reset} isDisabled={!dirty || save.isPending}>还原</Button>
      <Button size="sm" variant="primary" icon="check" onPress={submit} loading={save.isPending} isDisabled={!dirty}>保存</Button>
    </span>
  );

  if (compact) {
    return (
      <div>
        {body}
        {actions && (
          <div className={s.foot} style={{ marginTop: 14 }}>
            {dirty && <span className={s.footHint}>{changed.length} 项未保存</span>}
            <span className={s.footSpacer} />
            {actions}
          </div>
        )}
      </div>
    );
  }

  return (
    <Card
      title={<>{file.title || file.file}{dirty && <span className={s.dirtyDot} aria-label="有未保存的修改" />}</>}
      sub={<span className="mono">{file.file}</span>}
      actions={<Badge tone="info">Tier 0 自动表单</Badge>}
      foot={
        <div className={s.foot}>
          <span className={s.footHint}>{dirty ? `${changed.length} 项未保存 · ` : ""}保存后经 ConfigStore 写回并热重载，无需重启插件</span>
          {actions}
        </div>
      }
    >
      {body}
    </Card>
  );
}

interface FieldControlProps {
  field: PluginConfigField;
  value: DraftValue | undefined;
  error?: string;
  readOnly: boolean;
  onChange: (v: DraftValue) => void;
}

function Label({ f }: { f: PluginConfigField }) {
  return (
    <span className={s.labelRow}>
      {f.label || f.key}
      {f.label && f.label !== f.key && <span className={s.key}>{f.key}</span>}
    </span>
  );
}

function secretHelp(f: PluginConfigField): ReactNode {
  const set = f.value != null && f.value !== "";
  return (
    <>
      <span className={s.secretNote}><Icon name="lock" />{set ? "已设置，留空保持不变" : "未设置"}</span>
      {f.help ? ` · ${f.help}` : ""}
    </>
  );
}

function FieldControl({ field: f, value, error, readOnly, onChange }: FieldControlProps) {
  const str = typeof value === "string" ? value : "";
  const help = f.secret ? secretHelp(f) : f.help || undefined;

  if (f.kind === "switch") {
    return (
      <div className={s.switchRow} data-field={f.key}>
        <div className={s.switchText}>
          <span className={s.switchLabel}><Label f={f} /></span>
          {help && <span className={s.help}>{help}</span>}
          {error && <span className={s.error} role="alert">{error}</span>}
        </div>
        <Switch checked={value === true} onChange={onChange} isDisabled={readOnly} aria-label={f.label || f.key} />
      </div>
    );
  }

  if (f.kind === "select" && !f.secret) {
    const opts = [
      ...(f.nullable ? [{ value: NULL_OPTION, label: "（未设置）" }] : []),
      ...f.options.map((o) => ({ value: o, label: o })),
      // 当前值不在选项里时也要能显示
      ...(str && !f.options.includes(str) ? [{ value: str, label: `${str}（无效）` }] : []),
    ];
    return (
      <div className={s.selectWrap} data-field={f.key}>
        <span className={fieldStyles.label}><Label f={f} /></span>
        <Select
          aria-label={f.label || f.key}
          options={opts}
          value={str === "" ? (f.nullable ? NULL_OPTION : null) : str}
          onChange={(v) => onChange(v === NULL_OPTION ? "" : v)}
          isDisabled={readOnly}
        />
        {error && <span className={s.error} role="alert">{error}</span>}
        {help && <span className={s.help}>{help}</span>}
      </div>
    );
  }

  let control;
  const common = { value: str, readOnly, invalid: !!error, onChange: (e: { target: { value: string } }) => onChange(e.target.value) };
  if (f.secret) {
    control = <Input {...common} type="password" mono autoComplete="new-password" placeholder={f.value ? "******（保持不变）" : "未设置"} />;
  } else if (f.kind === "textarea") {
    control = <Textarea {...common} rows={3} />;
  } else if (f.kind === "list") {
    control = <Textarea {...common} mono rows={Math.min(8, Math.max(3, str.split("\n").length + 1))} placeholder="每行一项" />;
  } else if (f.kind === "json") {
    control = <Textarea {...common} mono rows={Math.min(14, Math.max(4, str.split("\n").length + 1))} spellCheck={false} />;
  } else if (f.kind === "number") {
    control = <Input {...common} mono inputMode="decimal" placeholder={f.nullable ? "留空 = 未设置" : undefined} />;
  } else {
    control = <Input {...common} placeholder={f.nullable ? "留空 = 未设置" : undefined} />;
  }

  return (
    <div data-field={f.key}>
      <Field
        label={<Label f={f} />}
        help={f.kind === "list" ? <>{help}{help ? " · " : ""}每行一项</> : help}
        error={error}
      >
        {control}
      </Field>
    </div>
  );
}
