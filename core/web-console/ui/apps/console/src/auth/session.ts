/**
 * 会话：Cookie 会话（HttpOnly），前端从不保存 token。
 * - 登录：POST /api/auth/login → 再 GET /api/auth/me 写入缓存
 * - 登出：POST /api/auth/logout → 断开事件流、跳登录页，外壳卸载后再清空缓存
 * - 401：API 客户端调用 handleUnauthorized() → 跳 /login?next=原路径
 *
 * 顺序很重要：缓存必须在跳转之后清。跳转前清，仍挂载的查询会立刻重新请求一次，
 */
import { api } from "@/api/endpoints";
import { qk } from "@/api/queries";
import type { MeDto } from "@/api/types";
import { queryClient } from "@/app/queryClient";
import { eventStream } from "@/realtime/events";

/** 只接受站内路径，防止 ?next=//evil.com 开放重定向 */
export function safeNext(next: unknown): string {
  if (typeof next !== "string" || !next.startsWith("/") || next.startsWith("//") || next.startsWith("/\\")) return "/overview";
  if (next.startsWith("/login")) return "/overview";
  return next;
}

export async function login(username: string, password: string): Promise<MeDto> {
  await api.auth.login({ username, password });
  const me = await api.auth.me();
  queryClient.setQueryData(qk.auth.me, me);
  return me;
}

/** 首次初始化：用安装码创建第一个超级管理员，后端同时建立会话（与 login 相同） */
export async function completeSetup(code: string, username: string, password: string): Promise<MeDto> {
  await api.auth.setup({ code, username, password });
  const me = await api.auth.me();
  queryClient.setQueryData(qk.auth.me, me);
  return me;
}

/** 是否需要首次初始化；接口失败（旧后端没有该接口等）一律当作不需要 */
export async function setupRequired(): Promise<boolean> {
  try { return (await api.auth.setupStatus()).required; } catch { return false; }
}

let navigateToLogin: (next: string | undefined) => void = (next) => {
  location.assign(next ? `/login?next=${encodeURIComponent(next)}` : "/login");
};
/** 由 router 注入（客户端跳转，不刷新页面） */
export function setLoginNavigator(fn: (next: string | undefined) => void) { navigateToLogin = fn; }

/**
 * 「刚刚退出登录 / 被强制下线」标记：登录页守卫据此跳过 /api/auth/me 探测，
 * 少一次注定 401 的请求（服务端也把这条路径当探测，不记审计）。
 */
let justLoggedOut = false;

/** 登录页守卫调用：读取并清掉标记。 */
export function consumeJustLoggedOut(): boolean {
  const v = justLoggedOut;
  justLoggedOut = false;
  return v;
}

function stopClient() {
  eventStream.stop();
  queryClient.cancelQueries();
}

/**
 * 清缓存必须等外壳卸载之后。
 * 缓存被清掉时，仍挂载的查询会被当成「没有数据的新查询」立刻重新请求——登出时正好是
 * 概览外壳的 8 个查询各打一次已失效的会话，审计里就是 8 条假的鉴权失败。
 */
function clearAfterUnmount() {
  requestAnimationFrame(() => queryClient.clear());
}

export async function logout() {
  try { await api.auth.logout(); } catch { /* 会话可能已失效，照常退出 */ }
  justLoggedOut = true;
  stopClient();
  navigateToLogin(undefined);
  clearAfterUnmount();
}

let redirecting = false;
export function handleUnauthorized() {
  if (location.pathname.startsWith("/login") || redirecting) return;
  redirecting = true;
  const next = location.pathname + location.search;
  justLoggedOut = true;
  stopClient();
  navigateToLogin(next);
  clearAfterUnmount();
  setTimeout(() => { redirecting = false; }, 500);
}
