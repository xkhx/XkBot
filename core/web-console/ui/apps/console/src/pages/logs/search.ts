import { compact, oneOf, str, type RawSearch } from "@/lib/search";

export const LOG_LEVELS = ["DEBUG", "INFO", "WARN", "ERROR"] as const;

export interface LogsSearch {
  /** 只看某个 Logger（总览「日志」按钮会带上，如 OneBot） */
  logger?: string;
  /** 最低级别；alert = 只看 WARN / ERROR */
  level?: (typeof LOG_LEVELS)[number] | "alert";
  /** 级别多选（逗号分隔，如 WARN,ERROR）；页面上切换级别 chip 时写这个，优先于 level */
  lv?: string;
  q?: string;
}

export function validateSearch(s: RawSearch): LogsSearch {
  return compact({ logger: str(s.logger), level: oneOf([...LOG_LEVELS, "alert"] as const)(s.level), lv: str(s.lv), q: str(s.q) });
}
