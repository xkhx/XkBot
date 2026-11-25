/**
 * 动作执行（API-CONTRACT §7.3 ActionRef）：
 * 模板替换 → 宿主确认框（confirm / typeToConfirm）→ POST …/actions/{action} → 通知 → 刷新数据源。
 * 刷新集合 = ActionRef.refresh ∪ 响应 refresh；两者都为空时刷新本页全部数据源。
 */
import { useState } from "react";
import { Button, MenuItem, confirm, isIconName, toast } from "@xkbot/ui";
import type { ActionRef, OverlayActionRef, UiActionRef } from "@xkbot/plugin-sdk";
import { api } from "@/api/endpoints";
import { ApiError, errorMessage } from "@/api/client";
import type { PluginActionResponse } from "@/api/types";
import { hasRole, normalizeRole } from "@/auth/roles";
import { fillDeep, fillTemplate, type TemplateScope } from "./bind";
import { useSchemaCtx, type SchemaRenderCtx } from "./context";

export interface RunActionDeps {
  pluginId: string;
  query: Record<string, string>;
  refresh: SchemaRenderCtx["refresh"];
  /** 便于测试注入 */
  call?: (pluginId: string, action: string, body: unknown) => Promise<PluginActionResponse>;
  confirmFn?: typeof confirm;
}

/** 组装请求体：body 模板替换；表单提交时与表单值合并（表单值优先）；行内动作未声明 body 时发送整行 */
export function buildActionBody(ref: ActionRef, scope: TemplateScope): unknown {
  const body = ref.body ? fillDeep(ref.body, scope) : undefined;
  if (scope.form && typeof scope.form === "object") {
    return { ...(body && typeof body === "object" ? body : {}), ...(scope.form as object), ...(scope.selection ? { selection: scope.selection } : {}) };
  }
  if (scope.selection) return { ...(body && typeof body === "object" ? body : {}), selection: scope.selection };
  if (body !== undefined) return body;
  if (scope.row !== undefined) return scope.row;
  return {};
}

function isOverlayAction(action: UiActionRef): action is OverlayActionRef {
  return "kind" in action && action.kind === "openOverlay" && typeof action.target === "string";
}

/** 执行动作；返回 true 表示已执行成功（取消或失败为 false） */
export async function runAction(ref: ActionRef, scope: Omit<TemplateScope, "query">, deps: RunActionDeps): Promise<boolean> {
  const full: TemplateScope = { ...scope, query: deps.query };
  const call = deps.call ?? ((id, a, b) => api.ui.action(id, a, b));
  const exec = async () => {
    const res = await call(deps.pluginId, ref.action, buildActionBody(ref, full));
    toast(res?.message || `${ref.label}：已完成`, undefined, "ok");
    const names = [...new Set([...(ref.refresh ?? []), ...(res?.refresh ?? [])])];
    await deps.refresh(names.length ? names : undefined);
  };
  if (ref.confirm || ref.typeToConfirm) {
    const typed = ref.typeToConfirm ? fillTemplate(ref.typeToConfirm, full) : undefined;
    return (deps.confirmFn ?? confirm)({
      title: ref.label,
      body: ref.confirm ? fillTemplate(ref.confirm, full) : undefined,
      okText: ref.label,
      danger: ref.tone === "danger",
      typeToConfirm: typed || undefined,
      onConfirm: exec,
    });
  }
  try {
    await exec();
    return true;
  } catch (e) {
    if (!(e instanceof ApiError && (e.notified || e.kind === "unauthorized"))) toast(`${ref.label}失败`, errorMessage(e), "danger");
    return false;
  }
}

const VARIANT = { default: "default", primary: "primary", danger: "danger" } as const;

/** 行内动作最多平铺几个；超过就把剩下的收进「更多」菜单，免得一列按钮糊满单元格 */
export const MAX_INLINE_ACTIONS = 3;
export const MAX_INLINE_ACTIONS_CROWDED = 2;

/** 拆分行内动作：数量不多时全平铺，多了只留前几个，其余进菜单 */
export function splitRowActions(actions: UiActionRef[] | undefined): { inline: UiActionRef[]; menu: UiActionRef[] } {
  const list = (actions ?? []).filter((a) => a && (isOverlayAction(a) || typeof a.action === "string"));
  if (list.length <= MAX_INLINE_ACTIONS) return { inline: list, menu: [] };
  return { inline: list.slice(0, MAX_INLINE_ACTIONS_CROWDED), menu: list.slice(MAX_INLINE_ACTIONS_CROWDED) };
}

/** 一个动作按钮（自带加载态）；visibleFor 不满足时不渲染 */
export function ActionButton({ action, row, form, selection, size, beforeRun, onSuccess }: { action: UiActionRef; row?: unknown; form?: unknown; selection?: string[]; size?: "sm" | "md"; beforeRun?: () => boolean; onSuccess?: () => void }) {
  const ctx = useSchemaCtx();
  const [busy, setBusy] = useState(false);
  if (!action || !(isOverlayAction(action) || typeof action.action === "string")) return null;
  if (action.visibleFor && !hasRole(ctx.role, normalizeRole(action.visibleFor))) return null;
  const icon = action.icon && isIconName(action.icon) ? action.icon : undefined;
  return (
    <Button
      size={size}
      variant={VARIANT[action.tone ?? "default"] ?? "default"}
      icon={icon}
      loading={busy}
      onPress={async () => {
        if (beforeRun && !beforeRun()) return;
        if (isOverlayAction(action)) {
          ctx.openOverlay?.(action.target, fillDeep(action.params ?? {}, { row, form, query: ctx.query, param: ctx.params }));
          return;
        }
        setBusy(true);
        try {
          if (await runAction(action, { row, form, selection, param: ctx.params }, { pluginId: ctx.pluginId, query: ctx.query, refresh: ctx.refresh })) onSuccess?.();
        } finally { setBusy(false); }
      }}
    >
      {action.label}
    </Button>
  );
}

/** 收进「更多」菜单的动作：执行链路与 [ActionButton] 完全一致（确认框、模板替换、刷新） */
export function ActionMenuItem({ action, row, form }: { action: UiActionRef; row?: unknown; form?: unknown }) {
  const ctx = useSchemaCtx();
  const [busy, setBusy] = useState(false);
  if (!action || !(isOverlayAction(action) || typeof action.action === "string")) return null;
  if (action.visibleFor && !hasRole(ctx.role, normalizeRole(action.visibleFor))) return null;
  const icon = action.icon && isIconName(action.icon) ? action.icon : undefined;
  return (
    <MenuItem
      icon={busy ? "refresh" : icon}
      danger={action.tone === "danger"}
      isDisabled={busy}
      onAction={async () => {
        if (isOverlayAction(action)) {
          ctx.openOverlay?.(action.target, fillDeep(action.params ?? {}, { row, form, query: ctx.query, param: ctx.params }));
          return;
        }
        setBusy(true);
        try { await runAction(action, { row, form, param: ctx.params }, { pluginId: ctx.pluginId, query: ctx.query, refresh: ctx.refresh }); }
        finally { setBusy(false); }
      }}
    >
      {action.label}
    </MenuItem>
  );
}
