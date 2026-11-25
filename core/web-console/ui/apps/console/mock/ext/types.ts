/**
 * Mock 扩展点：页面 agent 在各自的文件里补充 / 覆盖接口，避免多人同时改 routes.ts。
 * - runtime.ts：总览、日志、终端、审计、连接与群组、申请
 * - governance.ts：插件、权限、冷却、配置、账号与安全
 * - plugins.ts：插件页面（manifest、schema、data、actions、config、plugin-assets）
 * 扩展在鉴权与 Origin 校验之后、内建处理之前执行；返回 null 表示不处理，交给内建逻辑。
 */
import type { MockAccount } from "../data";
import type { Publish, Req, Res } from "../routes";

export interface MockCtx {
  req: Req;
  me: MockAccount;
  /** 当前请求是否为写请求（非 GET / HEAD） */
  write: boolean;
  /** 请求体（JSON 对象，缺省为 {}） */
  body: Record<string, unknown>;
  /** /api 之后的路径段，已 decodeURIComponent，例如 ["plugins","signin","ui","data","summary"] */
  seg: string[];
  publish: Publish;
  json: (body: unknown, status?: number, headers?: Record<string, string>) => Res;
  /** 角色不足 admin 时返回 403 响应，否则 null */
  needAdmin: () => Res | null;
  /** 写审计并发布 audit.appended */
  audit: (type: string, target: string, ok: boolean, message: string) => void;
}

export type MockExt = (ctx: MockCtx) => Res | null | Promise<Res | null>;
