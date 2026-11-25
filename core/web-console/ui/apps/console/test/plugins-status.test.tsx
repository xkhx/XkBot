import { describe, expect, it } from "vitest";
import { render, screen } from "@testing-library/react";
import type { PluginDto } from "@/api/types";
import { dependencyInfo, matchesQuery, pluginStatus, RELOADING_TTL_MS } from "@/pages/plugins/status";
import { StatusBadge } from "@/pages/plugins/StatusBadge";
import { validateSearch } from "@/pages/plugins/search";

const pl = (p: Partial<PluginDto> & { id: string }): PluginDto =>
  ({ name: p.id, version: "1.0.0", description: "", authors: [], depends: [], softDepends: [], permissions: [], ...p });

describe("插件状态显示", () => {
  it("列表 state → 徽标", () => {
    expect(pluginStatus(pl({ id: "a", state: "enabled" }))).toMatchObject({ key: "enabled", label: "已启用", tone: "ok" });
    expect(pluginStatus(pl({ id: "a", state: "unloaded" }))).toMatchObject({ key: "unloaded", label: "未加载" });
    expect(pluginStatus(pl({ id: "a", state: "failed", error: "缺少 rarity" }))).toMatchObject({ key: "failed", label: "加载失败", tone: "danger", reason: "缺少 rarity" });
  });

  it("旧后端没有 state：默认已启用；出现在 failures 里为加载失败并带原因", () => {
    expect(pluginStatus(pl({ id: "a" })).key).toBe("enabled");
    expect(pluginStatus(pl({ id: "a" }), { id: "a", file: "a.jar", reason: "NoClassDefFoundError", at: 0 })).toMatchObject({ key: "failed", reason: "NoClassDefFoundError" });
  });

  it("事件流：reloading 在超时前覆盖列表；其他状态只在比列表新时覆盖", () => {
    const p = pl({ id: "a", state: "enabled" });
    expect(pluginStatus(p, null, { state: "reloading", at: 1000 }, 5000, 2000)).toMatchObject({ key: "reloading", label: "重载中", spin: true });
    expect(pluginStatus(p, null, { state: "reloading", at: 1000 }, 5000, 1000 + RELOADING_TTL_MS).key).toBe("enabled");
    expect(pluginStatus(p, null, { state: "unloaded", at: 6000 }, 5000).key).toBe("unloaded");
    expect(pluginStatus(p, null, { state: "unloaded", at: 4000 }, 5000).key).toBe("enabled");
  });

  it("StatusBadge 渲染文字", () => {
    render(<StatusBadge st={pluginStatus(pl({ id: "a", state: "failed" }))} />);
    expect(screen.getByText("加载失败")).toBeInTheDocument();
  });

  it("依赖检查：被硬依赖、缺少依赖", () => {
    const wb = pl({ id: "wordbank", state: "enabled" });
    const gg = pl({ id: "groupguard", state: "enabled", depends: ["wordbank"], softDepends: ["gacha"] });
    const ga = pl({ id: "gacha", state: "failed" });
    const all = [wb, gg, ga];
    const st = (x: PluginDto) => pluginStatus(x).key;
    expect(dependencyInfo(wb, all, st).dependents.map((x) => x.id)).toEqual(["groupguard"]);
    expect(dependencyInfo(gg, all, st)).toMatchObject({ missingHard: [], missingSoft: ["gacha"] });
    expect(dependencyInfo(pl({ id: "x", depends: ["nope"] }), all, st).missingHard).toEqual(["nope"]);
  });

  it("搜索与 URL 参数", () => {
    expect(matchesQuery(pl({ id: "signin", name: "每日签到", commands: ["签到"] }), "签到")).toBe(true);
    expect(matchesQuery(pl({ id: "signin" }), "gacha")).toBe(false);
    expect(validateSearch({ open: "gacha" })).toEqual({ id: "gacha" });
    expect(validateSearch({ id: "a", state: "bogus" })).toEqual({ id: "a" });
  });
});
