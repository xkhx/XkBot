import { compact, str, type RawSearch } from "@/lib/search";

/** /config：主配置（只读） */
export interface ConfigSearch { section?: string }
export function validateSearch(s: RawSearch): ConfigSearch {
  return compact({ section: str(s.section) });
}

/** /config/plugin/$pluginId：插件配置表单 */
export interface PluginConfigSearch { file?: string }
export function validatePluginSearch(s: RawSearch): PluginConfigSearch {
  return compact({ file: str(s.file) });
}
