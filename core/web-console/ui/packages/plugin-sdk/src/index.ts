/**
 * @xkbot/plugin-sdk —— 插件前端 SDK（DESIGN §3.9、API-CONTRACT §7）。
 *
 * - Tier 2 自定义页面：入口模块 `export default definePage({ mount(root, ctx) { … }, onRoute(subpath) { … } })`
 * - Tier 1 Schema v1 的 TS 类型：`import type { PageSchema, SchemaNode } from "@xkbot/plugin-sdk"`
 * - `@xkbot/plugin-sdk/base.css`：Shadow DOM 内的 reset（宿主会自动注入一份，iframe / 独立开发时自行引入）
 * - `@xkbot/plugin-sdk/mock`：脱离 Bot 独立开发用的 mock 宿主
 * - `@xkbot/plugin-sdk/vite`：Vite 预设（library 模式、ESM、文件名带 hash、输出到 src/main/resources/web/）
 *
 * v1 不做 import map 共享 React（CSP 禁止内联 importmap）：插件自行打包依赖，或用原生 DOM。
 */
import type { ActionResult, WebRole } from "./schema";

export type * from "./schema";
export { SCHEMA_NODE_TYPES, SCHEMA_VERSION } from "./schema";
export { normalizeTopic, assertName } from "./topics";

export type ToastKind = "ok" | "info" | "warn" | "danger";
export type ThemeMode = "dark" | "light";
export type Density = "comfortable" | "compact";

export interface ConfirmOptions {
  title: string;
  /** 纯文本（不渲染 HTML） */
  body?: string;
  okText?: string;
  cancelText?: string;
  danger?: boolean;
  /** 需要用户逐字输入该文本才能确认（影响面大的操作） */
  typeToConfirm?: string;
}

export interface PageContext {
  plugin: { id: string; version: string };
  page: { id: string };
  route: {
    /** 页面路径之后的部分：/p/wordbank/editor/entry/3 → "entry/3"（无前导斜杠） */
    readonly subpath: string;
    /** 在本页内切换子路径（不重新挂载，宿主随后调用 onRoute） */
    navigate(subpath: string, opts?: { replace?: boolean }): void;
  };
  /** 只能访问本插件的 /api/plugins/{id}/ui/**；鉴权、审计由宿主处理 */
  api: {
    /** GET …/ui/data/{source}?query → 数据源返回值 */
    data<T = unknown>(source: string, query?: Record<string, string>): Promise<T>;
    /**
     * POST …/ui/actions/{name} → 完整响应 `{ ok, message, data, refresh }`。
     * `ok: false`、403、500 时 reject（Error.message 为后端文案）。
     */
    action<T = ActionResult>(name: string, body?: unknown): Promise<T>;
    /**
     * 订阅本插件发布的事件（Kotlin `webUi.publish(topic)` → `plugin.{id}.{topic}`）。
     * 传 "updated" 或 "plugin.{id}.updated" 均可；末段可用 *。返回退订函数。
     */
    subscribe(topic: string, fn: (payload: unknown) => void): () => void;
  };
  ui: {
    toast(title: string, desc?: string, kind?: ToastKind): void;
    /** 宿主统一样式的确认框；用户确认 → true */
    confirm(opts: ConfirmOptions): Promise<boolean>;
  };
  /** 打开控制台内其他页面（/logs、/p/other/page …），目标路径由宿主校验，只允许站内路径 */
  nav: { open(path: string): void };
  user: { username: string; role: WebRole };
  theme: {
    readonly mode: ThemeMode;
    readonly density: Density;
    /** 主题 / 密度变化时回调；返回退订函数 */
    onChange(fn: () => void): () => void;
  };
}

/** mount 的返回值：卸载清理函数（切页、插件重载、重试时调用） */
export type Cleanup = void | (() => void);

export interface PageModule {
  /**
   * 挂载页面。SHADOW 模式下 root 是 ShadowRoot（宿主已注入 base.css，样式不外泄）；
   * IFRAME 模式下是 iframe 文档里的容器元素。
   * 可以返回 Promise：宿主等待其完成，抛错或 10 秒未完成会显示错误卡片。
   */
  mount(root: ShadowRoot | HTMLElement, ctx: PageContext): Cleanup | Promise<Cleanup>;
  /** 只有子路径变化时调用（宿主不重新挂载） */
  onRoute?(subpath: string): void;
}

export function definePage(m: PageModule): PageModule {
  return m;
}

/** 取 ESM 模块的页面定义：default 导出或命名导出 page */
export function resolvePageModule(mod: unknown): PageModule | null {
  const m = mod as { default?: unknown; page?: unknown } | null;
  const cand = (m && (m.default ?? m.page)) ?? m;
  return cand && typeof (cand as PageModule).mount === "function" ? (cand as PageModule) : null;
}
