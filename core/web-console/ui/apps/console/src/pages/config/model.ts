/** 主配置只读视图：分节、展开为点分键、敏感字段识别 */
import type { ConfigDto } from "@/api/types";
import type { IconName } from "@xkbot/ui";

export interface Section { id: keyof ConfigDto; title: string; icon: IconName; prefix: string }

export const SECTIONS: Section[] = [
  { id: "database", title: "数据库", icon: "box", prefix: "xkbot.database" },
  { id: "protocol", title: "协议", icon: "link", prefix: "xkbot.protocol" },
  { id: "webConsole", title: "Web 控制台", icon: "layers", prefix: "xkbot.web-console" },
  { id: "permission", title: "权限", icon: "key", prefix: "xkbot.permission" },
  { id: "command", title: "命令", icon: "terminal", prefix: "xkbot.command" },
];

/** 后端打码的字段（ConfigService 注入前已脱敏） */
const SECRET_LEAF = new Set(["password", "accesstoken", "admintoken", "token", "secret", "apikey"]);
export const isSecretKey = (key: string) => SECRET_LEAF.has(key.split(".").pop()!.toLowerCase());

export interface Row { key: string; value: unknown; secret: boolean }

/** 嵌套对象 → 点分键；数组保留为值 */
export function flatten(obj: unknown, prefix = ""): Row[] {
  if (obj === null || typeof obj !== "object" || Array.isArray(obj)) return [{ key: prefix, value: obj, secret: isSecretKey(prefix) }];
  const out: Row[] = [];
  for (const [k, v] of Object.entries(obj as Record<string, unknown>)) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (v !== null && typeof v === "object" && !Array.isArray(v) && Object.keys(v).length) out.push(...flatten(v, key));
    else out.push({ key, value: v, secret: isSecretKey(key) });
  }
  return out;
}
