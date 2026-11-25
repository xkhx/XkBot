import { describe, expect, it } from "vitest";
import { format } from "@xkbot/ui";
import type { InheritanceRowDto, PermissionGroupDto } from "@/api/types";
import { EXPIRY_SOON_MS, expiryView, parseDurationMs, primaryGroup, resolvePrimaryGroup, scopeContexts } from "./model";

const NOW = new Date(2025, 0, 10, 12, 0, 0).getTime();

describe("到期列格式化", () => {
  it("expiry 为 null / 缺省时显示永久", () => {
    expect(expiryView(null, format, NOW)).toEqual({ kind: "permanent", text: "永久" });
    expect(expiryView(undefined, format, NOW)).toEqual({ kind: "permanent", text: "永久" });
  });

  it("超过 24 小时：显示到期时间与剩余时长，不标记即将到期", () => {
    const t = NOW + 3 * 86400e3;
    const v = expiryView(t, format, NOW);
    expect(v).toMatchObject({ kind: "temporary", soon: false, expired: false });
    expect(v.text).toBe(`${format.datetime(t)} · 剩 3 天 0 小时`);
  });

  it("24 小时内到期标记 soon，用于警告色", () => {
    const v = expiryView(NOW + 5 * 3600e3, format, NOW);
    expect(v).toMatchObject({ kind: "temporary", soon: true, expired: false });
    expect(v.text).toContain("剩 5 小时 0 分");
  });

  it("正好 24 小时不算即将到期", () => {
    expect(expiryView(NOW + EXPIRY_SOON_MS, format, NOW)).toMatchObject({ soon: false });
  });

  it("已过期", () => {
    const v = expiryView(NOW - 1000, format, NOW);
    expect(v).toMatchObject({ kind: "temporary", soon: true, expired: true });
    expect(v.text).toContain("已过期");
  });
});

describe("主组取值与回退", () => {
  const groups: PermissionGroupDto[] = [
    { name: "default", displayName: "default", weight: 0, builtin: true },
    { name: "vip", displayName: "VIP", weight: 10, builtin: false },
    { name: "groupadmin", displayName: "群管理", weight: 50, builtin: false },
  ];
  const direct: InheritanceRowDto[] = [
    { groupName: "vip", value: true, contexts: {} },
    { groupName: "groupadmin", value: true, contexts: {} },
  ];
  const inferred = () => primaryGroup(direct, groups);

  it("后端有值时直接用后端，不调用本地推算", () => {
    let called = false;
    expect(resolvePrimaryGroup({ status: "success", primaryGroup: "vip" }, () => { called = true; return "x"; })).toBe("vip");
    expect(called).toBe(false);
  });

  it("后端返回 null 时退回按父组权重推算", () => {
    expect(resolvePrimaryGroup({ status: "success", primaryGroup: null }, inferred)).toBe("groupadmin");
  });

  it("请求失败（如旧后端 404）时退回推算", () => {
    expect(resolvePrimaryGroup({ status: "error" }, inferred)).toBe("groupadmin");
  });

  it("请求进行中不显示推算值", () => {
    expect(resolvePrimaryGroup({ status: "pending" }, inferred)).toBeNull();
  });

  it("本地推算：没有父组时为 default", () => {
    expect(primaryGroup([], groups)).toBe("default");
  });
});

describe("作用域与有效期映射", () => {
  it("群号 → contexts；空值 → 全局", () => {
    expect(scopeContexts("123456")).toEqual({ "qq-group": "123456" });
    expect(scopeContexts(" 123456 ")).toEqual({ "qq-group": "123456" });
    expect(scopeContexts(null)).toEqual({});
    expect(scopeContexts("")).toEqual({});
  });

  it("时长解析支持单段与组合，纯数字按秒", () => {
    expect(parseDurationMs("30s")).toBe(30_000);
    expect(parseDurationMs("10m")).toBe(600_000);
    expect(parseDurationMs("2h")).toBe(7_200_000);
    expect(parseDurationMs("7d")).toBe(604_800_000);
    expect(parseDurationMs("1h30m")).toBe(5_400_000);
    expect(parseDurationMs("120")).toBe(120_000);
  });

  it("非法时长返回 null", () => {
    expect(parseDurationMs("")).toBeNull();
    expect(parseDurationMs("abc")).toBeNull();
    expect(parseDurationMs("1x")).toBeNull();
    expect(parseDurationMs("0")).toBeNull();
    expect(parseDurationMs("1h30")).toBeNull();
  });
});
