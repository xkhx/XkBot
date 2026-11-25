/**
 * 日志 logger 名的匹配与显示。
 *
 * 后端 `/api/logs/recent` 与 `/ws/logs` 返回**完整** logger 名
 * （`Plugin.xkchat`、`top.zoyn.xkbot.web.route.PluginUiRoutes`），
 * 由前端负责缩短显示，这样插件归属仍可按前缀判断。
 */

/** 显示用短名：取最后一段。`Plugin.xkchat` → `xkchat`，`a.b.C` → `C`。 */
export const shortLogger = (full: string): string => full.slice(full.lastIndexOf(".") + 1);

/**
 * 某条日志是否属于该插件。
 * 插件的 `ctx.logger` 是 `Plugin.{id}`，插件自定义的子 logger 形如 `Plugin.{id}.Net`。
 */
export function matchesPluginLogger(logger: string, pluginId: string): boolean {
  const full = `Plugin.${pluginId}`;
  return logger === full || logger.startsWith(full + ".");
}

/** 插件日志页的链接（按完整 logger 名过滤）。 */
export const pluginLogsHref = (pluginId: string): string =>
  `/logs?logger=${encodeURIComponent(`Plugin.${pluginId}`)}`;
