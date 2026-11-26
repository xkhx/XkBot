/**
 * Tier 1 声明式页面 Schema v2 类型；渲染器同时兼容 v1 页面。
 * 未知节点只在该节点位置提示升级，未知大版本则整页提示升级。
 */

export type WebRole = "user" | "admin" | "superadmin";
export type SchemaTone = "default" | "ok" | "info" | "warn" | "danger" | "accent";
export type SchemaFormat = "number" | "percent" | "duration" | "bytes" | "datetime" | "relative" | "qq" | "group";

/** 所有节点共有的可选字段 */
export interface NodeBase {
  id?: string;
  /** 最低 Web 角色，低于则不渲染该节点 */
  visibleFor?: WebRole;
}

/**
 * 动作引用：POST /api/plugins/{id}/ui/actions/{action}。
 * `confirm` / `typeToConfirm` / `body` 的字符串值支持 `{row.字段}`、`{form.字段}`、`{query.字段}` 模板。
 */
export interface ActionRef {
  action: string;
  label: string;
  tone?: "default" | "primary" | "danger";
  icon?: string;
  confirm?: string;
  typeToConfirm?: string;
  body?: Record<string, unknown>;
  /** 成功后重新拉取的数据源（与响应里的 refresh 合并） */
  refresh?: string[];
  visibleFor?: WebRole;
}

export interface OverlayActionRef {
  kind: "openOverlay";
  target: string;
  label: string;
  params?: Record<string, unknown>;
  tone?: "default" | "primary" | "danger";
  icon?: string;
  visibleFor?: WebRole;
}
export type UiActionRef = ActionRef | OverlayActionRef;

export interface SchemaSource {
  name: string;
  query?: Record<string, string>;
  /** > 0 时按秒轮询 */
  refreshSec?: number;
  /** 收到这些事件主题时重新拉取（如 plugin.signin.updated） */
  topics?: string[];
}

export interface StackNode extends NodeBase { type: "stack"; gap?: "sm" | "md" | "lg"; children: SchemaNode[] }
export interface GridNode extends NodeBase { type: "grid"; columns: 1 | 2 | 3 | 4 | "2:1" | "1:2"; children: SchemaNode[] }
export interface CardNode extends NodeBase { type: "card"; title?: string; subtitle?: string; actions?: UiActionRef[]; children: SchemaNode[] }
export interface TabsNode extends NodeBase { type: "tabs"; tabs: Array<{ label: string; children: SchemaNode[] }> }
export interface SectionNode extends NodeBase { type: "section"; title: string; description?: string; children: SchemaNode[] }
export interface OverlayNode extends NodeBase {
  type: "dialog" | "drawer"; title: string; subtitle?: string; children: SchemaNode[]; sources?: SchemaSource[];
}
export type FilterFieldKind = "search" | "select" | "multiselect" | "date-range";
export interface FilterField {
  key: string; label: string; kind: FilterFieldKind; placeholder?: string;
  options?: Array<{ value: string; label: string }>; default?: string; endKey?: string; defaultEnd?: string;
}
export interface FiltersNode extends NodeBase { type: "filters"; fields: FilterField[]; clearLabel?: string }
export interface ServerTable {
  totalBind: string; pageParam: string; pageSizeParam: string; defaultPageSize: number;
  pageSizeOptions: number[]; sortParam: string; sortDirParam: string;
}

export interface StatNode extends NodeBase {
  type: "stat"; label: string; bind: string; unit?: string; format?: SchemaFormat;
  hint?: string; hintBind?: string; tone?: SchemaTone; icon?: string;
}
export interface KvNode extends NodeBase { type: "kv"; items: Array<{ label: string; bind: string; format?: SchemaFormat }> }
export interface TableColumn {
  key: string; label: string; format?: SchemaFormat; align?: "left" | "right" | "center";
  /** 次要信息列（时间、模型名等）弱化显示 */
  muted?: boolean;
  /** 超长内容截断，悬浮显示完整值 */
  ellipsis?: boolean;
  /** 以彩色徽标渲染单元格值 */
  badge?: boolean;
  /** 徽标着色映射：值 → 色调；未命中回退默认色调 */
  tones?: Record<string, SchemaTone>;
}
export interface TableNode extends NodeBase {
  type: "table"; bind: string; columns: TableColumn[]; rowKey?: string;
  /** true = 在全部列中搜索；字符串数组 = 只搜这些列 */
  searchable?: boolean | string[];
  pageSize?: number; rowActions?: UiActionRef[]; empty?: string;
  server?: ServerTable; selectable?: boolean; selectionKey?: string; bulkActions?: ActionRef[];
}
export interface ChartNode extends NodeBase { type: "chart"; kind: "bar" | "line"; bind: string; x: string; y: string; height?: number }
export interface BadgeNode extends NodeBase { type: "badge"; text?: string; bind?: string; tone?: SchemaTone; dot?: boolean }
/** 子集：段落、粗斜体、行内代码、链接、无序 / 有序列表；不渲染 HTML */
export interface MarkdownNode extends NodeBase { type: "markdown"; text: string }
export interface AlertNode extends NodeBase { type: "alert"; tone: SchemaTone; title?: string; text: string }
export interface LogViewNode extends NodeBase { type: "log-view"; logger?: string; levels?: string[]; limit?: number }
export interface EmptyNode extends NodeBase { type: "empty"; title: string; description?: string }
export interface TextNode extends NodeBase { type: "text"; text?: string; bind?: string; tone?: SchemaTone; mono?: boolean }

/** password：输入遮挡、编辑时不回填；旧控制台不认识时回退为文本框 */
export type FormFieldKind = "text" | "textarea" | "number" | "switch" | "select" | "multiselect" | "qq" | "group" | "password";
export interface FormField {
  key: string; label: string; kind: FormFieldKind;
  required?: boolean; placeholder?: string; help?: string;
  options?: Array<{ value: string; label: string }>;
  default?: unknown; min?: number; max?: number; minLength?: number; maxLength?: number;
  optionsSource?: { source: string; query?: Record<string, string>; valueBind?: string; labelBind?: string };
}
/**
 * 提交时 body 为表单值对象（与 submit.body 合并，表单值优先）。
 * initial：bind 路径（如 `provider.data`），数据到达后按字段 key 回填，覆盖 default；password 字段不回填。
 */
export interface FormNode extends NodeBase { type: "form"; fields: FormField[]; submit: ActionRef; initial?: string }
export interface ActionsNode extends NodeBase { type: "actions"; items: UiActionRef[] }
export interface LinkNode extends NodeBase { type: "link"; label: string; to: string; icon?: string }
export interface ConfigFormNode extends NodeBase { type: "config-form"; file?: string }

export type SchemaNode =
  | StackNode | GridNode | CardNode | TabsNode | SectionNode | OverlayNode | FiltersNode
  | StatNode | KvNode | TableNode | ChartNode | BadgeNode | MarkdownNode | AlertNode | LogViewNode | EmptyNode | TextNode
  | FormNode | ActionsNode | LinkNode | ConfigFormNode;

export type SchemaNodeType = SchemaNode["type"];

/** 渲染器认识的全部节点类型；v1 页面使用的节点保持支持 */
export const SCHEMA_NODE_TYPES: readonly SchemaNodeType[] = [
  "stack", "grid", "card", "tabs", "section", "dialog", "drawer",
  "stat", "kv", "table", "filters", "chart", "badge", "markdown", "alert", "log-view", "empty", "text",
  "form", "actions", "link", "config-form",
];

/** 当前控制台支持的 schema 大版本 */
export const SCHEMA_VERSION = 2;

export interface PageSchema {
  schema: number;
  title: string;
  sources: SchemaSource[];
  layout: SchemaNode;
}

/** POST …/actions/{action} 的响应 */
export interface ActionResult<T = unknown> {
  ok: boolean;
  message: string;
  data: T;
  /** 需要重新拉取的数据源名 */
  refresh: string[];
}
