import { describe, expect, it } from "vitest";
import { shell } from "./shellStore";
import { isPluginNavOpen } from "./pluginNav";

/** 读取当前侧栏状态：draw-image 是「当前所在插件」，echo 是别的插件 */
const open = (id: string) => isPluginNavOpen(shell.get().navAccordion, id, id === "draw-image");

describe("侧栏插件分组手风琴开关", () => {
  it("展开一个后，其他分组（包括当前所在插件）全部收起", () => {
    shell.reset();
    shell.toggleNavGroup("echo", false);
    expect(open("echo")).toBe(true);
    expect(open("draw-image")).toBe(false);
  });

  it("再展开另一个时前一个自动收起（不会同时开两个）", () => {
    shell.reset();
    shell.toggleNavGroup("echo", false);
    // 注意 curOpen 由调用方按当前渲染状态传入：echo 此刻是展开的
    shell.toggleNavGroup("signin", false);
    expect(open("signin")).toBe(true);
    expect(open("echo")).toBe(false);
  });

  it("收起自己回到自动模式，当前所在插件继续展开", () => {
    shell.reset();
    shell.toggleNavGroup("echo", false);
    shell.toggleNavGroup("echo", true); // 收掉刚展开的那组
    expect(open("echo")).toBe(false);
    expect(open("draw-image")).toBe(true);
  });

  it("resetNavAccordion 让所有分组回到自动跟随", () => {
    shell.reset();
    shell.toggleNavGroup("echo", false);
    shell.resetNavAccordion();
    expect(open("echo")).toBe(false);
    expect(open("draw-image")).toBe(true);
  });
});
