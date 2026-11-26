import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { PageSchema } from "@xkbot/plugin-sdk";
import { fillDeep, fillTemplate, formatValue, getPath } from "./bind";
import { buildActionBody, runAction, splitRowActions } from "./actions";
import { parseBlocks, parseInline, safeHref, Markdown } from "./markdown";
import { filterRows } from "./table";
import { initialValues, toSubmitValues, validateForm } from "./form";

/** 测试可控的「慢请求」：paged 源第 2 页要等 gate.release() 才返回 */
const gate: { release: () => void; promise: Promise<void> } = { release: () => {}, promise: Promise.resolve() };
const data = vi.fn(async (_pid: string, src: string, _query?: Record<string, string>) => {
  if (src === "paged") {
    if (_query?.page === "2") await gate.promise;
    return { items: [{ id: `p${_query?.page}`, name: `第${_query?.page}页的行` }], total: 41 };
  }
  if (src === "summary") return { today: 312, list: [{ name: "夜航星" }], secret: "S" };
  if (src === "rank") return [{ qq: 10001, name: "阿柚", points: 2400 }];
  if (src === "pageData") return { items: [{ id: "r1", name: "第一条" }], total: 41 };
  if (src === "groups") return [{ id: "g1", name: "群一" }];
  if (src === "detail") return { name: `详情-${_query?.id ?? "none"}` };
  if (src === "provider") return { data: { name: `供应商-${_query?.id ?? "none"}`, apiKey: "sk-should-not-show", enabled: true } };
  throw new Error("nope");
});
vi.mock("@/api/endpoints", () => ({
  api: { ui: { data: (pid: string, src: string, query?: Record<string, string>) => data(pid, src, query) }, logs: { recent: async () => [] } },
}));

const { SchemaView } = await import("./SchemaRenderer");

function renderSchema(
  schema: PageSchema,
  role: "user" | "admin" | "superadmin" = "admin",
  query: Record<string, string> = {},
  updateQuery?: (patch: Record<string, string | undefined>) => void,
) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(<QueryClientProvider client={client}><SchemaView pluginId="signin" schema={schema} role={role} query={query} updateQuery={updateQuery} /></QueryClientProvider>);
}

describe("bind 取值", () => {
  const d = { summary: { today: 312, list: [{ name: "夜航星" }, { name: "阿柚" }] } };
  it("点分路径与数组下标", () => {
    expect(getPath(d, "summary.today")).toBe(312);
    expect(getPath(d, "summary.list.1.name")).toBe("阿柚");
    expect(getPath(d, "summary.list")).toHaveLength(2);
  });
  it("缺失段返回 undefined，不读原型链", () => {
    expect(getPath(d, "summary.nope.x")).toBeUndefined();
    expect(getPath(d, "summary.today.x")).toBeUndefined();
    expect(getPath(d, "summary.constructor")).toBeUndefined();
  });
  it("format", () => {
    expect(formatValue(3870, "number")).toBe("3,870");
    expect(formatValue(0.42, "percent")).toBe("42%");
    expect(formatValue(1500, "duration")).toBe("2 秒");
    expect(formatValue(10001, "qq")).toBe("10001");
    expect(formatValue(null)).toBe("—");
  });
});

describe("模板替换", () => {
  const scope = { row: { qq: 10001, name: "阿柚" }, form: { days: 3 }, query: { tab: "week" }, param: { id: 42 } };
  it("{row.x} {form.x} {query.x} {param.x}", () => {
    expect(fillTemplate("清零 {row.name}（{row.qq}）{form.days} 天 · {query.tab} · #{param.id}", scope)).toBe("清零 阿柚（10001）3 天 · week · #42");
    expect(fillTemplate("{row.missing}!", scope)).toBe("!");
    expect(fillTemplate("{other.x} 原样", scope)).toBe("{other.x} 原样");
  });
  it("body 深度替换，单一占位符保留类型", () => {
    expect(fillDeep({ qq: "{row.qq}", note: "by {query.tab}", list: ["{form.days}"] }, scope)).toEqual({ qq: 10001, note: "by week", list: [3] });
  });
  it("动作 body：表单值合并；行内动作无 body 时发送整行", () => {
    expect(buildActionBody({ action: "a", label: "A", body: { mode: "x" } }, { form: { q: 1 } })).toEqual({ mode: "x", q: 1 });
    expect(buildActionBody({ action: "a", label: "A" }, { row: { qq: 1 } })).toEqual({ qq: 1 });
    expect(buildActionBody({ action: "archive", label: "归档", body: { reason: "batch" } }, { selection: ["r1", "r2"] })).toEqual({ reason: "batch", selection: ["r1", "r2"] });
  });
  it("行内动作超过 3 个时只平铺 2 个，其余进「更多」", () => {
    const a = (i: number) => ({ action: `a${i}`, label: `A${i}` });
    expect(splitRowActions([a(1), a(2), a(3)])).toEqual({ inline: [a(1), a(2), a(3)], menu: [] });
    const many = splitRowActions([a(1), a(2), a(3), a(4), a(5)]);
    expect(many.inline.map((x) => "action" in x ? x.action : "overlay")).toEqual(["a1", "a2"]);
    expect(many.menu.map((x) => "action" in x ? x.action : "overlay")).toEqual(["a3", "a4", "a5"]);
    expect(splitRowActions(undefined)).toEqual({ inline: [], menu: [] });
  });
  it("runAction：confirm / typeToConfirm 模板 + 刷新集合", async () => {
    const confirmFn = vi.fn(async (o: { onConfirm?: () => unknown }) => { await o.onConfirm?.(); return true; });
    const call = vi.fn(async () => ({ ok: true, message: "已清零", data: null, refresh: ["rank"] }));
    const refresh = vi.fn(async () => {});
    const ok = await runAction(
      { action: "resetUser", label: "清零", tone: "danger", confirm: "清零 {row.name}？", typeToConfirm: "{row.qq}", refresh: ["summary"] },
      { row: { qq: 10001, name: "阿柚" } },
      { pluginId: "signin", query: {}, refresh, call, confirmFn: confirmFn as never },
    );
    expect(ok).toBe(true);
    expect(confirmFn).toHaveBeenCalledWith(expect.objectContaining({ body: "清零 阿柚？", typeToConfirm: "10001", danger: true }));
    expect(call).toHaveBeenCalledWith("signin", "resetUser", { qq: 10001, name: "阿柚" });
    expect(refresh).toHaveBeenCalledWith(["summary", "rank"]);
  });
});

describe("markdown 子集", () => {
  it("段落与列表", () => {
    expect(parseBlocks("第一段\n续行\n\n- a\n- b\n\n1. x\n2. y")).toEqual([
      { kind: "p", text: "第一段 续行" }, { kind: "ul", items: ["a", "b"] }, { kind: "ol", items: ["x", "y"], start: 1 },
    ]);
  });
  it("行内：粗斜体、代码、链接", () => {
    expect(parseInline("**粗** *斜* `c` [l](https://x.dev)").map((n) => n.t)).toEqual(["strong", "text", "em", "text", "code", "text", "link"]);
  });
  it("不渲染 HTML，拒绝 javascript: 链接", () => {
    const { container } = render(<Markdown text={'<img src=x onerror="alert(1)"> [点我](javascript:alert(1)) [外链](https://example.com)'} />);
    expect(container.querySelector("img")).toBeNull();
    expect(container.textContent).toContain("<img src=x");
    const links = container.querySelectorAll("a");
    expect(links).toHaveLength(1);
    expect(links[0].getAttribute("href")).toBe("https://example.com");
    expect(links[0].getAttribute("rel")).toContain("noopener");
    expect(safeHref("//evil.com")).toBeNull();
  });
});

describe("表格 / 表单辅助", () => {
  it("搜索指定列", () => {
    const rows = [{ name: "阿柚", qq: 10001 }, { name: "Kai", qq: 10002 }];
    expect(filterRows(rows, ["name"], [], "kai")).toHaveLength(1);
    expect(filterRows(rows, ["name"], [], "10002")).toHaveLength(0);
    expect(filterRows(rows, true, [{ key: "qq", label: "" }], "10002")).toHaveLength(1);
  });
  it("表单校验与提交值", () => {
    const f = [{ key: "qq", label: "QQ", kind: "qq" as const, required: true }, { key: "n", label: "N", kind: "number" as const }];
    expect(validateForm(f, { qq: "", n: "x" })).toEqual({ qq: "请填写QQ", n: "必须是数字" });
    expect(toSubmitValues(f, { qq: "10001", n: "" })).toEqual({ qq: 10001, n: null });
    const constrained = [
      { key: "name", label: "名称", kind: "text" as const, minLength: 3, maxLength: 5 },
      { key: "count", label: "数量", kind: "number" as const, min: 2, max: 8 },
    ];
    expect(validateForm(constrained, { name: "x", count: "9" })).toEqual({ name: "至少输入 3 个字符", count: "不能大于 8" });
  });
  it("initialValues 用 seed 覆盖 default，password 与缺失键保留默认", () => {
    const f = [
      { key: "name", label: "名称", kind: "text" as const, default: "默认" },
      { key: "port", label: "端口", kind: "number" as const },
      { key: "tags", label: "标签", kind: "multiselect" as const, default: ["a"] },
      { key: "on", label: "启用", kind: "switch" as const, default: true },
      { key: "key", label: "Key", kind: "password" as const },
    ];
    expect(initialValues(f)).toEqual({ name: "默认", port: "", tags: ["a"], on: true, key: "" });
    expect(initialValues(f, { name: "已存", port: 8080, tags: [1, 2], on: false, key: "secret" }))
      .toEqual({ name: "已存", port: "8080", tags: ["1", "2"], on: false, key: "" });
    expect(initialValues(f, { port: 1 })).toMatchObject({ name: "默认", port: "1", on: true });
    expect(initialValues(f, ["not", "object"])).toEqual(initialValues(f));
    expect(validateForm([{ key: "key", label: "Key", kind: "password", maxLength: 3 }], { key: "abcd" })).toEqual({ key: "最多输入 3 个字符" });
    expect(toSubmitValues([{ key: "key", label: "Key", kind: "password" }], { key: "" })).toEqual({ key: null });
  });
});

describe("SchemaView 渲染", () => {
  beforeEach(() => { data.mockClear(); });

  it("并行拉取数据源，bind 取值显示", async () => {
    renderSchema({ schema: 1, title: "t", sources: [{ name: "summary" }, { name: "rank" }], layout: { type: "stack", children: [
      { type: "stat", label: "今日签到", bind: "summary.today", unit: "人" },
      { type: "text", bind: "summary.list.0.name" },
      { type: "table", bind: "rank", columns: [{ key: "name", label: "昵称" }, { key: "points", label: "积分", format: "number" }] },
    ] } });
    expect(await screen.findByText("312")).toBeInTheDocument();
    expect(screen.getByText("夜航星")).toBeInTheDocument();
    expect(await screen.findByText("2,400")).toBeInTheDocument();
    expect(data).toHaveBeenCalledTimes(2);
  });

  it("未知节点降级提示，其余照常渲染", async () => {
    renderSchema({ schema: 1, title: "t", sources: [{ name: "summary" }], layout: { type: "stack", children: [
      { type: "hologram", foo: 1 } as never,
      { type: "stat", label: "今日", bind: "summary.today" },
    ] } });
    expect(screen.getByText("需要更新版本的控制台")).toBeInTheDocument();
    expect(screen.getByText(/hologram/)).toBeInTheDocument();
    expect(await screen.findByText("312")).toBeInTheDocument();
  });

  it("schema > 2 整页提示升级，不拉数据", () => {
    renderSchema({ schema: 3, title: "t", sources: [{ name: "summary" }], layout: { type: "stack", children: [] } });
    expect(screen.getByText("需要更新版本的控制台")).toBeInTheDocument();
    expect(screen.getByText(/当前控制台只支持到 2/)).toBeInTheDocument();
    expect(data).not.toHaveBeenCalled();
  });

  it("visibleFor 按角色过滤（节点与动作）", async () => {
    const schema: PageSchema = { schema: 1, title: "t", sources: [], layout: { type: "stack", children: [
      { type: "text", text: "所有人可见" },
      { type: "text", text: "仅管理员", visibleFor: "admin" },
      { type: "actions", items: [{ action: "a", label: "普通动作" }, { action: "b", label: "超管动作", visibleFor: "superadmin" }] },
    ] } };
    const { unmount } = renderSchema(schema, "user");
    expect(screen.getByText("所有人可见")).toBeInTheDocument();
    expect(screen.queryByText("仅管理员")).toBeNull();
    expect(screen.queryByText("超管动作")).toBeNull();
    unmount();
    renderSchema(schema, "superadmin");
    expect(screen.getByText("仅管理员")).toBeInTheDocument();
    expect(screen.getByText("超管动作")).toBeInTheDocument();
  });

  it("v2 overlay 按参数拉取数据并从按钮打开", async () => {
    renderSchema({ schema: 2, title: "t", sources: [], layout: { type: "stack", children: [
      { type: "drawer", id: "detail", title: "记录详情", sources: [{ name: "detail", query: { id: "{param.id}" } }], children: [
        { type: "text", bind: "detail.name" },
      ] },
      { type: "actions", items: [{ kind: "openOverlay", target: "detail", label: "查看详情", params: { id: "r42" } }] },
    ] } });
    fireEvent.click(screen.getByRole("button", { name: "查看详情" }));
    expect(await screen.findByText("详情-r42")).toBeInTheDocument();
    expect(data).toHaveBeenCalledWith("signin", "detail", { id: "r42" });
  });

  it("弹窗内表单按 initial 回填，password 不回填", async () => {
    renderSchema({ schema: 2, title: "t", sources: [], layout: { type: "stack", children: [
      { type: "dialog", id: "edit", title: "编辑供应商", sources: [{ name: "provider", query: { id: "{param.id}" } }], children: [
        { type: "form", initial: "provider.data", submit: { action: "provider.save", label: "保存", body: { id: "{param.id}" } }, fields: [
          { key: "name", label: "名称", kind: "text", required: true },
          { key: "apiKey", label: "API Key", kind: "password" },
          { key: "enabled", label: "启用", kind: "switch" },
        ] },
      ] },
      { type: "actions", items: [{ kind: "openOverlay", target: "edit", label: "编辑", params: { id: "openai" } }] },
    ] } });
    fireEvent.click(screen.getByRole("button", { name: "编辑" }));
    expect(await screen.findByDisplayValue("供应商-openai")).toBeInTheDocument();
    const key = screen.getByLabelText("API Key") as HTMLInputElement;
    expect(key.type).toBe("password");
    expect(key.value).toBe("");
    expect(screen.getByRole("switch", { name: "启用" })).toBeChecked();
    expect(data).toHaveBeenCalledWith("signin", "provider", { id: "openai" });
  });

  it("URL 筛选重置服务端页码，服务端表格可排序翻页并选择当前页", async () => {
    const updateQuery = vi.fn();
    renderSchema({ schema: 2, title: "t", sources: [{ name: "pageData", query: {
      page: "{query.page}", size: "{query.size}", order: "{query.sort}",
    } }], layout: { type: "stack", children: [
      { type: "filters", fields: [{ key: "keyword", label: "关键词", kind: "search" }] },
      { type: "table", bind: "pageData.items", rowKey: "id", selectionKey: "id", selectable: true,
        server: { totalBind: "pageData.total", pageParam: "page", pageSizeParam: "size", defaultPageSize: 20, pageSizeOptions: [10, 20], sortParam: "sort", sortDirParam: "dir" },
        bulkActions: [{ action: "archive", label: "归档" }], columns: [{ key: "name", label: "名称" }] },
    ] } }, "admin", { page: "2", size: "20" }, updateQuery);

    expect(await screen.findByText("第一条")).toBeInTheDocument();
    expect(data).toHaveBeenCalledWith("signin", "pageData", { page: "2", size: "20", order: "" });
    fireEvent.change(screen.getByRole("searchbox", { name: "关键词" }), { target: { value: "目标" } });
    // 搜索框防抖：输入后不立即写 URL
    expect(updateQuery).not.toHaveBeenCalledWith(expect.objectContaining({ keyword: "目标" }));
    await waitFor(() => expect(updateQuery).toHaveBeenLastCalledWith({ keyword: "目标", page: "1" }));

    fireEvent.click(screen.getByRole("button", { name: /名称/ }));
    expect(updateQuery).toHaveBeenLastCalledWith({ page: "1", sort: "name", dir: "asc" });
    fireEvent.click(screen.getByRole("checkbox", { name: "全选当前页" }));
    expect(screen.getByText("1 项已选")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "下一页" }));
    expect(updateQuery).toHaveBeenLastCalledWith({ page: "3" });
  });

  it("数据源失败只影响绑定它的节点", async () => {
    renderSchema({ schema: 1, title: "t", sources: [{ name: "broken" }, { name: "summary" }], layout: { type: "stack", children: [
      { type: "stat", label: "坏的", bind: "broken.x" },
      { type: "stat", label: "好的", bind: "summary.today" },
    ] } });
    expect(await screen.findByText("312")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByText("数据源加载失败")).toBeInTheDocument());
  });

  it("服务端翻页时保留旧行（不闪骨架屏），新数据到达后替换", async () => {
    let release!: () => void;
    gate.promise = new Promise<void>((r) => { release = r; });
    const schema: PageSchema = { schema: 2, title: "t", sources: [{ name: "paged", query: { page: "{query.page}" } }], layout: {
      type: "table", bind: "paged.items", rowKey: "id",
      server: { totalBind: "paged.total", pageParam: "page", pageSizeParam: "size", defaultPageSize: 20, pageSizeOptions: [20], sortParam: "sort", sortDirParam: "dir" },
      columns: [{ key: "name", label: "名称" }],
    } };
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const view = (page: string) => <QueryClientProvider client={client}><SchemaView pluginId="signin" schema={schema} role="admin" query={{ page }} updateQuery={() => {}} /></QueryClientProvider>;
    const { rerender } = render(view("1"));
    expect(await screen.findByText("第1页的行")).toBeInTheDocument();

    rerender(view("2"));
    // 第 2 页还在路上：旧行仍在，没有被骨架屏替换
    expect(screen.getByText("第1页的行")).toBeInTheDocument();
    await waitFor(() => expect(document.querySelector("[class*=refreshing]")).not.toBeNull());

    release();
    expect(await screen.findByText("第2页的行")).toBeInTheDocument();
    expect(screen.queryByText("第1页的行")).toBeNull();
    gate.promise = Promise.resolve();
  });

  it("筛选搜索框连续输入只在停顿后写一次 URL", async () => {
    const updateQuery = vi.fn();
    renderSchema({ schema: 2, title: "t", sources: [], layout: { type: "filters", fields: [{ key: "kw", label: "关键词", kind: "search" }] } }, "admin", {}, updateQuery);
    const box = screen.getByRole("searchbox", { name: "关键词" });
    for (const v of ["a", "ab", "abc"]) fireEvent.change(box, { target: { value: v } });
    expect(box).toHaveValue("abc");
    expect(updateQuery).not.toHaveBeenCalled();
    await waitFor(() => expect(updateQuery).toHaveBeenCalledTimes(1));
    expect(updateQuery).toHaveBeenCalledWith({ kw: "abc" });
  });
});
