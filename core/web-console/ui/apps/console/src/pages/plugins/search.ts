import { compact, oneOf, str, type RawSearch } from "@/lib/search";

export interface PluginsSearch {
  /** 打开详情抽屉的插件 id（命令面板「插件」项、总览「详情」会带上）；也接受别名 `open` */
  id?: string;
  q?: string;
  state?: "enabled" | "unloaded" | "failed";
}

export function validateSearch(s: RawSearch): PluginsSearch {
  return compact({ id: str(s.id) ?? str(s.open), q: str(s.q), state: oneOf(["enabled", "unloaded", "failed"] as const)(s.state) });
}
