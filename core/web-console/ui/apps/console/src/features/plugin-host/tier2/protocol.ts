/**
 * IFRAME 隔离的 postMessage 协议（宿主 ⇄ /plugin-frame.html）。
 * iframe 是 sandbox="allow-scripts"（无 allow-same-origin），origin 为 "null"：
 * 双方都用 event.source 校验来源窗口，并校验 source 标记与插件 id；宿主代发全部请求。
 *
 * frame → host：ready / req{id,op,args} / mounted / error{message} / resize{height}
 * host → frame：init{info,page,subpath,user,theme,vars,entry} / res{id,ok,value|error} / route{subpath} / theme{theme,vars} / event{sub,payload}
 * 信封字段 source / plugin（插件 id 字符串）总是最后写入，载荷不能覆盖它们。
 */
export const FRAME_SOURCE = "xkbot-plugin-frame";
export const HOST_SOURCE = "xkbot-plugin-host";
export const FRAME_PATH = "/plugin-frame.html";

/** 传给 iframe 的设计令牌（iframe 是独立文档，CSS 变量不会穿透，由宿主读取当前值后下发） */
export const TOKEN_VARS = [
  "--font-sans", "--font-mono", "--r-sm", "--r-md", "--r-lg", "--r-pill", "--ease", "--dur-1", "--dur-2", "--dur-3",
  "--ctl-h", "--row-h", "--pad-card", "--gap", "--fs-xs", "--fs-sm", "--fs-md", "--fs-lg", "--fs-xl", "--fs-2xl",
  "--bg", "--bg-sunken", "--surface-1", "--surface-2", "--surface-3", "--surface-hover", "--border", "--border-strong",
  "--text-1", "--text-2", "--text-3", "--accent", "--accent-hover", "--accent-fg", "--accent-soft", "--accent-line",
  "--ok", "--ok-soft", "--warn", "--warn-soft", "--danger", "--danger-soft", "--info", "--info-soft", "--plugin", "--plugin-soft",
  "--shadow-pop", "--scrim",
] as const;

export function readTokenVars(el: Element = document.documentElement): Record<string, string> {
  const cs = getComputedStyle(el);
  const out: Record<string, string> = {};
  for (const k of TOKEN_VARS) { const v = cs.getPropertyValue(k).trim(); if (v) out[k] = v; }
  return out;
}

export function frameSrc(entry: string, pluginId: string): string {
  return `${FRAME_PATH}?entry=${encodeURIComponent(entry)}&plugin=${encodeURIComponent(pluginId)}`;
}

export interface FrameMessage { source: typeof FRAME_SOURCE; plugin: string; type: string; [k: string]: unknown }

export function isFrameMessage(d: unknown, pluginId: string): d is FrameMessage {
  return !!d && typeof d === "object" && (d as FrameMessage).source === FRAME_SOURCE && (d as FrameMessage).plugin === pluginId && typeof (d as FrameMessage).type === "string";
}
