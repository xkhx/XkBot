import { describe, expect, it } from "vitest";
import { isPluginNavOpen } from "./pluginNav";

const auto = { openId: null, closedId: null };

describe("侧栏插件页面展开状态", () => {
  it("没手动操作时，只展开当前所在插件", () => {
    expect(isPluginNavOpen(auto, "draw-image", true)).toBe(true);
    expect(isPluginNavOpen(auto, "echo", false)).toBe(false);
  });

  it("手动展开一个插件时，其他插件全部收起（含当前所在插件）", () => {
    const a = { openId: "echo", closedId: null };
    expect(isPluginNavOpen(a, "echo", false)).toBe(true);
    expect(isPluginNavOpen(a, "draw-image", true)).toBe(false);
  });

  it("手动收起当前所在插件只影响它自己，别的插件照旧", () => {
    const a = { openId: null, closedId: "draw-image" };
    expect(isPluginNavOpen(a, "draw-image", true)).toBe(false);
    expect(isPluginNavOpen(a, "echo", true)).toBe(true);
  });

  it("被手动收起的插件离开后（不在当前路由）仍保持收起", () => {
    const a = { openId: null, closedId: "draw-image" };
    expect(isPluginNavOpen(a, "draw-image", false)).toBe(false);
  });
});
