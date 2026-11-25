import { afterEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { api } from "@/api";
import type { CheckResultDto } from "@/api/types";
import { CheckPanel } from "./shared";

const hit = (over: Partial<CheckResultDto> = {}): CheckResultDto => ({
  node: "fun.dice",
  result: "FALSE",
  finalAllowed: false,
  superuser: false,
  decidedBy: {
    layer: "USER_LOCAL",
    holder: "用户 10001",
    scope: "群 123456",
    pattern: "fun.*",
    value: false,
    distance: 0,
    via: [],
  },
  candidates: [],
  ...over,
});

const bodyText = () => document.body.textContent ?? "";

/** 填表并点「判定」；qid 传 undefined 表示不填群号 */
async function fillAndRun(qq: string, node: string, gid?: string) {
  const user = userEvent.setup();
  render(<CheckPanel />);
  await user.type(screen.getByPlaceholderText("10001"), qq);
  await user.type(screen.getByPlaceholderText("fun.dice"), node);
  if (gid) await user.type(screen.getByPlaceholderText("留空 = 全局"), gid);
  await user.click(screen.getByRole("button", { name: "判定" }));
}

describe("判定测试面板", () => {
  afterEach(() => vi.restoreAllMocks());

  it("QQ 或节点不合法时不发请求", async () => {
    const spy = vi.spyOn(api.permissions, "check");
    const user = userEvent.setup();
    render(<CheckPanel />);

    // qq 少于 4 位、节点含空格 → 都算不合法
    await user.type(screen.getByPlaceholderText("10001"), "12");
    await user.type(screen.getByPlaceholderText("fun.dice"), "fun dice");
    await user.click(screen.getByRole("button", { name: "判定" }));
    expect(spy).not.toHaveBeenCalled();

    await user.clear(screen.getByPlaceholderText("10001"));
    await user.type(screen.getByPlaceholderText("10001"), "10001");
    await user.clear(screen.getByPlaceholderText("fun.dice"));
    await user.type(screen.getByPlaceholderText("fun.dice"), "fun.dice");
    await user.click(screen.getByRole("button", { name: "判定" }));
    await waitFor(() => expect(spy).toHaveBeenCalledTimes(1));
  });

  it("展示判定结果与命中来源，且不把命中项重复列成其他候选", async () => {
    const decided = hit();
    // 后端会把命中项也放进 candidates（内容相同的副本）
    const spy = vi
      .spyOn(api.permissions, "check")
      .mockResolvedValue({ ...decided, candidates: [decided.decidedBy!, decided.decidedBy!] });

    await fillAndRun("10001", "fun.dice", "123456");

    await waitFor(() => expect(spy).toHaveBeenCalled());
    expect(spy).toHaveBeenCalledWith({ qq: 10001, node: "fun.dice", groupId: 123456, role: "member" });
    await waitFor(() => expect(bodyText()).toContain("USER_LOCAL"));
    expect(bodyText()).toContain("拒绝");
    expect(bodyText()).toContain("fun.* = false");
    // 同层候选只有命中项本身 → 去重后显示「无」
    expect(bodyText()).toContain("同层其他候选：无");
  });

  it("超级管理员显示放行标记", async () => {
    vi.spyOn(api.permissions, "check").mockResolvedValue({
      node: "xkbot.perm.manage",
      result: "TRUE",
      finalAllowed: true,
      superuser: true,
      decidedBy: null,
      candidates: [],
    });

    await fillAndRun("99999", "xkbot.perm.manage");

    await waitFor(() => expect(bodyText()).toContain("超级管理员直接放行"));
    expect(bodyText()).toContain("允许");
    expect(bodyText()).toContain("超级管理员");
  });

  it("请求失败时显示错误", async () => {
    vi.spyOn(api.permissions, "check").mockRejectedValue(new Error("当前权限提供者不支持判定解释"));

    await fillAndRun("10001", "fun.dice");

    await waitFor(() => expect(bodyText()).toContain("当前权限提供者不支持判定解释"));
  });
});
