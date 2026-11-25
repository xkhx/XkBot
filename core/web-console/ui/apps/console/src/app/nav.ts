/**
 * 内建导航与路由元信息（侧栏、面包屑、命令面板、角色守卫共用这一份）。
 * 「插件页面」分组不在这里：由 /api/ui/manifest 动态生成（shell/Sidebar.tsx）。
 */
import type { IconName } from "@xkbot/ui";
import type { Role } from "@/api/types";

/** 全部内建路由路径（与 router.tsx 一致） */
export type AppPath =
  | "/overview" | "/logs" | "/terminal" | "/audit"
  | "/bots" | "/bots/groups" | "/bots/requests"
  | "/plugins" | "/permissions" | "/permissions/group" | "/cooldowns"
  | "/config" | "/accounts" | "/accounts/sessions" | "/registry" | "/design";

/** 侧栏徽标来源（shell/useNavIndicators.ts 计算） */
export type NavIndicator = "plugins" | "cooldowns" | "bots";

export interface NavItem {
  to: AppPath;
  label: string;
  icon: IconName;
  /** 命令面板检索词 */
  keywords: string;
  /** 低于此角色时隐藏 */
  minRole?: Role;
  /** 低于 minRole 时改去这个地址（账号页：普通成员只能看「我的会话」） */
  fallbackTo?: AppPath;
  indicator?: NavIndicator;
}

export interface NavGroup { id: string; title: string; items: NavItem[] }

export const NAV: NavGroup[] = [
  { id: "overview", title: "总览", items: [{ to: "/overview", label: "总览", icon: "home", keywords: "dashboard 首页 状态 overview" }] },
  {
    id: "runtime", title: "运行", items: [
      { to: "/logs", label: "实时日志", icon: "logs", keywords: "log 日志 logs" },
      { to: "/terminal", label: "命令终端", icon: "terminal", keywords: "exec 执行 console terminal 命令", minRole: "admin" },
      { to: "/audit", label: "操作审计", icon: "audit", keywords: "audit 审计 安全" },
    ],
  },
  { id: "bot", title: "BOT", items: [{ to: "/bots", label: "连接与群组", icon: "bot", keywords: "bot 连接 群 group 发送消息 申请 request", indicator: "bots" }] },
  {
    id: "governance", title: "治理", items: [
      { to: "/plugins", label: "插件", icon: "plugin", keywords: "plugin 插件 重载 卸载", indicator: "plugins" },
      { to: "/permissions", label: "权限", icon: "key", keywords: "luckperms 权限 节点 permission" },
      { to: "/cooldowns", label: "冷却", icon: "timer", keywords: "cooldown 冷却", indicator: "cooldowns" },
      { to: "/config", label: "配置", icon: "sliders", keywords: "config 配置" },
    ],
  },
  {
    id: "system", title: "系统", items: [
      { to: "/accounts", label: "账号与安全", icon: "user", keywords: "account 账号 角色 会话 session", minRole: "admin", fallbackTo: "/accounts/sessions" },
    ],
  },
];
// /registry（扩展注册表）与 /design（设计规范）面向插件开发者，不放进导航和命令面板；
// 路由仍保留，手动输入地址可打开（见 ROUTE_META）。

export interface RouteMeta {
  /** 面包屑；最后一段也是 document.title */
  crumbs: string[];
  /** 进入页面所需的最低角色（服务端同样校验） */
  minRole?: Role;
}

/** 路由元信息：router.tsx 把它放进每条路由的 staticData */
export const ROUTE_META: Record<AppPath, RouteMeta> = {
  "/overview": { crumbs: ["总览"] },
  "/logs": { crumbs: ["运行", "实时日志"] },
  "/terminal": { crumbs: ["运行", "命令终端"], minRole: "admin" },
  "/audit": { crumbs: ["运行", "操作审计"] },
  "/bots": { crumbs: ["BOT", "连接与群组"] },
  "/bots/groups": { crumbs: ["BOT", "连接与群组", "群组"] },
  "/bots/requests": { crumbs: ["BOT", "连接与群组", "申请"] },
  "/plugins": { crumbs: ["治理", "插件"] },
  "/permissions": { crumbs: ["治理", "权限"] },
  "/permissions/group": { crumbs: ["治理", "权限", "权限组"] },
  "/cooldowns": { crumbs: ["治理", "冷却"] },
  "/config": { crumbs: ["治理", "配置"] },
  "/accounts": { crumbs: ["系统", "账号与安全"], minRole: "admin" },
  "/accounts/sessions": { crumbs: ["系统", "账号与安全", "我的会话"] },
  "/registry": { crumbs: ["系统", "扩展注册表"] },
  "/design": { crumbs: ["系统", "设计规范"] },
};

/** 路径是否属于该导航项（子路由也算） */
export function isNavActive(item: NavItem, pathname: string): boolean {
  if (item.fallbackTo && pathname.startsWith(item.fallbackTo)) return true;
  return pathname === item.to || pathname.startsWith(item.to + "/");
}
