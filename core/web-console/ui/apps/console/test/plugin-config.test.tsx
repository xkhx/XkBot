import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { clearToasts } from "@xkbot/ui";
import { qk } from "@/api";
import type { PluginConfigField, PluginConfigFile, Role } from "@/api/types";
import { ConfigFileForm } from "@/features/plugin-config/ConfigFileForm";
import { buildValues, extractFieldErrors, initialDraft, parseField, SECRET_MASK } from "@/features/plugin-config/model";

const fld = (p: Partial<PluginConfigField> & Pick<PluginConfigField, "key" | "kind">): PluginConfigField =>
  ({ label: p.key, help: "", secret: false, nullable: false, options: [], value: null, ...p });

const FILE: PluginConfigFile = {
  file: "config.conf",
  title: "基础设置",
  fields: [
    fld({ key: "enabled", label: "启用", kind: "switch", value: true }),
    fld({ key: "basePoints", label: "基础积分", kind: "number", value: 10 }),
    fld({ key: "resetHour", label: "重置时刻", kind: "select", options: ["0", "4"], value: "4" }),
    fld({ key: "admins", label: "管理员", kind: "list", value: [10001, 10002] }),
    fld({ key: "extra", label: "附加", kind: "json", value: { a: 1 } }),
    fld({ key: "apiKey", label: "API Key", kind: "text", secret: true, nullable: true, value: SECRET_MASK }),
  ],
};

describe("配置表单模型", () => {
  it("secret：不回显，留空提交 ******，填写则提交新值", () => {
    const d = initialDraft(FILE.fields);
    expect(d.apiKey).toBe("");
    expect(buildValues(FILE.fields, d).values.apiKey).toBe(SECRET_MASK);
    expect(buildValues(FILE.fields, { ...d, apiKey: "sk-new" }).values.apiKey).toBe("sk-new");
  });

  it("各类型草稿往返", () => {
    const d = initialDraft(FILE.fields);
    expect(d).toMatchObject({ enabled: true, basePoints: "10", resetHour: "4", admins: "10001\n10002" });
    const { values, errors } = buildValues(FILE.fields, d);
    expect(errors).toEqual({});
    expect(values).toEqual({ enabled: true, basePoints: 10, resetHour: "4", admins: [10001, 10002], extra: { a: 1 }, apiKey: SECRET_MASK });
  });

  it("本地解析错误", () => {
    const num = FILE.fields[1], list = FILE.fields[3], json = FILE.fields[4];
    expect(parseField(num, "abc").error).toBe("必须是数字");
    expect(parseField(num, "").error).toBe("不能为空");
    expect(parseField({ ...num, nullable: true }, "").value).toBeNull();
    expect(parseField(list, "1\nx").error).toContain("不是数字");
    expect(parseField(json, "{bad").error).toContain("JSON 格式错误");
    expect(parseField(fld({ key: "s", kind: "list", value: ["a"] }), " a \n\n b ").value).toEqual(["a", "b"]);
  });

  it("从结果体取字段错误", () => {
    expect(extractFieldErrors({ ok: true, errors: {} })).toBeNull();
    expect(extractFieldErrors({ ok: false, errors: { "reward.min": "必须是整数" } })).toEqual({ "reward.min": "必须是整数" });
    expect(extractFieldErrors("x")).toBeNull();
  });
});

describe("ConfigFileForm", () => {
  const fetchMock = vi.fn<typeof fetch>();
  const resp = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { "Content-Type": "application/json" } });
  beforeEach(() => { vi.stubGlobal("fetch", fetchMock); fetchMock.mockReset(); clearToasts(); });
  afterEach(() => vi.unstubAllGlobals());

  function setup(role: Role = "admin") {
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
    qc.setQueryData(qk.auth.me, { id: 1, username: "t", role, createdAt: 0, lastLoginAt: null });
    const user = userEvent.setup();
    render(<QueryClientProvider client={qc}><ConfigFileForm pluginId="signin" file={FILE} /></QueryClientProvider>);
    return { user };
  }
  const fieldBox = (key: string) => document.querySelector(`[data-field="${key}"]`) as HTMLElement;
  const sentBody = (i = 0) => JSON.parse(String(fetchMock.mock.calls[i][1]?.body));

  it("未修改时保存不可用；修改后提交全部字段，secret 未改提交 ******", async () => {
    const { user } = setup();
    const save = screen.getByRole("button", { name: "保存" });
    expect(save).toBeDisabled();
    const input = within(fieldBox("basePoints")).getByRole("textbox");
    await user.clear(input);
    await user.type(input, "15");
    fetchMock.mockResolvedValue(resp({ ok: true, message: "" }));
    await user.click(save);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(fetchMock.mock.calls[0][0]).toBe("/api/plugins/signin/ui/config");
    expect(sentBody()).toEqual({ file: "config.conf", values: { enabled: true, basePoints: 15, resetHour: "4", admins: [10001, 10002], extra: { a: 1 }, apiKey: SECRET_MASK } });
    // 保存后回到「无修改」
    await waitFor(() => expect(screen.getByRole("button", { name: "保存" })).toBeDisabled());
  });

  it("secret 填写新值后提交新值，且输入框是密码类型", async () => {
    const { user } = setup();
    const input = fieldBox("apiKey").querySelector("input")!;
    expect(input).toHaveAttribute("type", "password");
    expect(input).toHaveValue("");
    expect(fieldBox("apiKey")).toHaveTextContent("已设置，留空保持不变");
    await user.type(input, "sk-123");
    fetchMock.mockResolvedValue(resp({ ok: true, message: "" }));
    await user.click(screen.getByRole("button", { name: "保存" }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect(sentBody().values.apiKey).toBe("sk-123");
  });

  it("本地格式错误就地显示，不发请求", async () => {
    const { user } = setup();
    const input = within(fieldBox("basePoints")).getByRole("textbox");
    await user.clear(input);
    await user.type(input, "十");
    await user.click(screen.getByRole("button", { name: "保存" }));
    expect(within(fieldBox("basePoints")).getByText("必须是数字")).toBeInTheDocument();
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(fetchMock).not.toHaveBeenCalled();
    // 再次编辑清除该字段错误
    await user.type(input, "1");
    expect(within(fieldBox("basePoints")).queryByText("必须是数字")).toBeNull();
  });

  it("后端字段错误（ok:true + errors 或 ok:false + errors）就地显示并保持未保存", async () => {
    const { user } = setup();
    const input = within(fieldBox("basePoints")).getByRole("textbox");
    await user.type(input, "0");
    fetchMock.mockResolvedValueOnce(resp({ ok: true, message: "", errors: { basePoints: "必须小于 1000" } }));
    await user.click(screen.getByRole("button", { name: "保存" }));
    expect(await within(fieldBox("basePoints")).findByText("必须小于 1000")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "保存" })).toBeEnabled();

    fetchMock.mockResolvedValueOnce(resp({ ok: false, message: "校验失败", errors: { resetHour: "不支持的时刻", "nested.unknown": "未知字段" } }));
    await user.click(screen.getByRole("button", { name: "保存" }));
    expect(await within(fieldBox("resetHour")).findByText("不支持的时刻")).toBeInTheDocument();
    // 不属于任何字段的错误在顶部汇总
    expect(screen.getByText("保存被拒绝")).toBeInTheDocument();
    expect(screen.getByText(/未知字段/)).toBeInTheDocument();
  });

  it("user 角色只读：无保存按钮、控件不可编辑", () => {
    setup("user");
    expect(screen.queryByRole("button", { name: "保存" })).toBeNull();
    expect(screen.getByText(/只读/)).toBeInTheDocument();
    expect(within(fieldBox("basePoints")).getByRole("textbox")).toHaveAttribute("readonly");
    expect(within(fieldBox("enabled")).getByRole("switch")).toBeDisabled();
  });
});
