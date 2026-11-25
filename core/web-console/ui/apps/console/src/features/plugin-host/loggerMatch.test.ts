import { describe, expect, it } from "vitest";
import { matchesPluginLogger, pluginLogsHref, shortLogger } from "./loggerMatch";

/**
 * 回归用例：插件的 `ctx.logger` 是 `Plugin.{id}`。后端 `/api/logs/recent` 返回完整
 * logger 名，插件「关于」页与 schema `logView` 必须按这个前缀匹配，否则永远显示
 * 「最近没有该插件的日志」。
 */
describe("插件日志匹配", () => {
  it("匹配插件自身的 logger", () => {
    expect(matchesPluginLogger("Plugin.xkchat", "xkchat")).toBe(true);
    expect(matchesPluginLogger("Plugin.draw-image", "draw-image")).toBe(true);
  });

  it("匹配插件声明的子 logger", () => {
    expect(matchesPluginLogger("Plugin.xkchat.Net", "xkchat")).toBe(true);
  });

  it("不把别的插件日志算进来", () => {
    expect(matchesPluginLogger("Plugin.draw-image", "xkchat")).toBe(false);
  });

  it("不误匹配前缀相同的插件 id", () => {
    expect(matchesPluginLogger("Plugin.xkchat-extra", "xkchat")).toBe(false);
    expect(matchesPluginLogger("Plugin.xkchat-extra.Net", "xkchat")).toBe(false);
  });

  it("不匹配无关 logger", () => {
    expect(matchesPluginLogger("WebConsole.LogRoutes", "xkchat")).toBe(false);
    expect(matchesPluginLogger("xkchat", "xkchat")).toBe(false);
  });
});

describe("logger 名显示", () => {
  it("取最后一段", () => {
    expect(shortLogger("Plugin.xkchat")).toBe("xkchat");
    expect(shortLogger("top.zoyn.xkbot.web.route.PluginUiRoutes")).toBe("PluginUiRoutes");
  });

  it("没有点号时原样返回", () => {
    expect(shortLogger("Chat")).toBe("Chat");
  });
});

describe("插件日志链接", () => {
  it("按完整 logger 名过滤，并做 URL 编码", () => {
    expect(pluginLogsHref("draw-image")).toBe("/logs?logger=Plugin.draw-image");
  });
});
