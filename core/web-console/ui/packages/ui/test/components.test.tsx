import { act, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import {
  Button, CommandPalette, ConfirmDialog, ConfirmHost, Field, Icon, Input, Search, Segmented, Switch, Table, Toaster,
  clearToasts, confirm, filterPaletteItems, format, iconNames, toast, type PaletteItem,
} from "../src";

describe("Icon", () => {
  it("未知名称回退为默认图标，提供 label 时可访问", () => {
    const { container } = render(<><Icon name="bot" label="Bot" /><Icon name="not-exist" /></>);
    expect(screen.getByRole("img", { name: "Bot" })).toBeInTheDocument();
    expect(container.querySelectorAll("svg")[1].getAttribute("aria-hidden")).toBe("true");
    expect(iconNames).toEqual(expect.arrayContaining(["chart", "trophy", "list", "book", "gift", "settings", "bot", "zap", "users", "star"]));
  });
});

describe("Button", () => {
  it("onPress 响应点击与键盘；loading 时禁用", async () => {
    const fn = vi.fn();
    const { rerender } = render(<Button onPress={fn}>保存</Button>);
    const btn = screen.getByRole("button", { name: "保存" });
    await userEvent.click(btn);
    btn.focus();
    await userEvent.keyboard("{Enter}");
    expect(fn).toHaveBeenCalledTimes(2);
    rerender(<Button onPress={fn} loading>保存</Button>);
    await userEvent.click(screen.getByRole("button", { name: /保存/ }));
    expect(fn).toHaveBeenCalledTimes(2);
  });
});

describe("Field / Search", () => {
  it("Field 关联 label 与说明", () => {
    render(<Field label="用户名" help="登录名"><Input /></Field>);
    const input = screen.getByLabelText("用户名");
    expect(input).toHaveAccessibleDescription("登录名");
  });
  it("Search 可清除，Esc 清空", async () => {
    function T() { const [v, setV] = useState("abc"); return <Search value={v} onChange={setV} placeholder="搜索插件" />; }
    render(<T />);
    const box = screen.getByRole("searchbox", { name: "搜索插件" });
    expect(box).toHaveValue("abc");
    await userEvent.click(screen.getByRole("button", { name: "清除搜索" }));
    expect(box).toHaveValue("");
    await userEvent.type(box, "x{Escape}");
    expect(box).toHaveValue("");
  });
});

describe("Switch / Segmented", () => {
  it("Switch 切换", async () => {
    function T() { const [on, setOn] = useState(false); return <Switch checked={on} onChange={setOn}>启用</Switch>; }
    render(<T />);
    const sw = screen.getByRole("switch", { name: "启用" });
    expect(sw).not.toBeChecked();
    await userEvent.click(sw);
    expect(sw).toBeChecked();
  });
  it("Segmented 单选", async () => {
    function T() {
      const [v, setV] = useState<"a" | "b">("a");
      return <><Segmented aria-label="密度" value={v} onChange={setV} options={[{ value: "a", label: "舒适" }, { value: "b", label: "紧凑" }]} /><output>{v}</output></>;
    }
    render(<T />);
    await userEvent.click(screen.getByRole("radio", { name: "紧凑" }));
    expect(screen.getByRole("status")).toHaveTextContent("b");
  });
});

describe("Table", () => {
  type R = { id: number; name: string; n: number };
  const rows: R[] = [{ id: 1, name: "b", n: 2 }, { id: 2, name: "a", n: 3 }, { id: 3, name: "c", n: 1 }];
  const cols = [
    { key: "name", header: "名称", sortValue: (r: R) => r.name },
    { key: "n", header: "数量", sortValue: (r: R) => r.n, align: "right" as const },
  ];
  const names = () => screen.getAllByRole("row").slice(1).map((r) => within(r).getAllByRole("cell")[0].textContent);

  it("点击表头 升序 → 降序 → 取消", async () => {
    render(<Table aria-label="t" rows={rows} columns={cols} rowKey={(r) => r.id} />);
    const th = screen.getByRole("columnheader", { name: /名称/ });
    await userEvent.click(within(th).getByRole("button"));
    expect(th).toHaveAttribute("aria-sort", "ascending");
    expect(names()).toEqual(["a", "b", "c"]);
    await userEvent.click(within(th).getByRole("button"));
    expect(names()).toEqual(["c", "b", "a"]);
    await userEvent.click(within(th).getByRole("button"));
    expect(th).toHaveAttribute("aria-sort", "none");
    expect(names()).toEqual(["b", "a", "c"]);
  });

  it("行点击与行内动作互不干扰", async () => {
    const onRow = vi.fn(), onAct = vi.fn();
    render(<Table aria-label="t" rows={rows} columns={cols} rowKey={(r) => r.id} onRowPress={onRow} rowActions={(r) => <Button size="sm" onPress={() => onAct(r.id)}>重载</Button>} />);
    await userEvent.click(screen.getAllByRole("button", { name: "重载" })[0]);
    expect(onAct).toHaveBeenCalledWith(1);
    expect(onRow).not.toHaveBeenCalled();
    await userEvent.click(screen.getByText("a"));
    expect(onRow).toHaveBeenCalledWith(rows[1]);
  });

  it("空数据显示占位", () => {
    render(<Table aria-label="t" rows={[]} columns={cols} rowKey={(r: R) => r.id} empty="没有插件" />);
    expect(screen.getByText("没有插件")).toBeInTheDocument();
  });
});

describe("ConfirmDialog", () => {
  it("输入确认：输入正确文本前按钮禁用", async () => {
    const onClose = vi.fn();
    render(<ConfirmDialog isOpen onClose={onClose} title="卸载插件" danger typeToConfirm="wordbank" okText="卸载" />);
    const ok = screen.getByRole("button", { name: "卸载" });
    expect(ok).toBeDisabled();
    expect(screen.getByText("此操作会以你的账号写入审计日志")).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText(/以确认/), "wordbank");
    expect(ok).toBeEnabled();
    await userEvent.click(ok);
    expect(onClose).toHaveBeenCalledWith(true);
  });

  it("onConfirm 抛错时保留对话框并显示错误", async () => {
    const onClose = vi.fn();
    render(<ConfirmDialog isOpen onClose={onClose} title="重置" onConfirm={() => Promise.reject(new Error("Bot 不在线"))} />);
    await userEvent.click(screen.getByRole("button", { name: "确认" }));
    expect(await screen.findByText("Bot 不在线")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });

  it("命令式 confirm() 返回用户选择", async () => {
    render(<ConfirmHost />);
    let p!: Promise<boolean>;
    act(() => { p = confirm({ title: "清空全部冷却", audit: false }); });
    await userEvent.click(await screen.findByRole("button", { name: "取消" }));
    await expect(p).resolves.toBe(false);
  });
});

describe("Toast", () => {
  it("显示、去重、可关闭", async () => {
    clearToasts();
    render(<Toaster />);
    act(() => { toast("权限不足", { kind: "danger", dedupeKey: "403" }); toast("权限不足", { kind: "danger", dedupeKey: "403" }); toast("已保存", "配置已写回", "ok"); });
    expect(screen.getAllByText("权限不足")).toHaveLength(1);
    expect(screen.getByText("配置已写回")).toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent("权限不足");
  });
});

describe("CommandPalette", () => {
  const go = vi.fn();
  const items: PaletteItem[] = [
    { id: "p1", group: "页面", title: "总览", keywords: "dashboard", run: () => go("overview") },
    { id: "p2", group: "页面", title: "实时日志", keywords: "log", run: () => go("logs") },
    { id: "p3", group: "插件页面", title: "签到看板", hint: "每日签到", keywords: "signin", run: () => go("signin") },
  ];

  it("过滤排序：标题优先，关键字其次", () => {
    expect(filterPaletteItems(items, "签到").map((i) => i.id)).toEqual(["p3"]);
    expect(filterPaletteItems(items, "log").map((i) => i.id)).toEqual(["p2"]);
    expect(filterPaletteItems(items, "").length).toBe(3);
    const mixed: PaletteItem[] = [
      { id: "a", group: "插件页面", title: "签到看板", run: () => {} },
      { id: "b", group: "插件", title: "每日签到", run: () => {} },
      { id: "c", group: "插件页面", title: "积分排行", hint: "每日签到", run: () => {} },
    ];
    expect(filterPaletteItems(mixed, "签到").map((i) => i.id)).toEqual(["a", "c", "b"]);
  });

  it("键盘选择并执行；/ 开头执行命令", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const onClose = vi.fn(), onCommand = vi.fn();
    const { rerender } = render(<CommandPalette isOpen onClose={onClose} items={items} onCommand={onCommand} />);
    const input = screen.getByRole("combobox");
    await userEvent.type(input, "日志");
    expect(screen.getAllByRole("option")).toHaveLength(1);
    await userEvent.keyboard("{Enter}");
    act(() => { vi.runAllTimers(); });
    expect(go).toHaveBeenCalledWith("logs");
    expect(onClose).toHaveBeenCalled();

    rerender(<CommandPalette isOpen={false} onClose={onClose} items={items} onCommand={onCommand} />);
    rerender(<CommandPalette isOpen onClose={onClose} items={items} onCommand={onCommand} />);
    await userEvent.type(screen.getByRole("combobox"), "/plugin list{Enter}");
    act(() => { vi.runAllTimers(); });
    expect(onCommand).toHaveBeenCalledWith("/plugin list");
    vi.useRealTimers();
  });
});

describe("format", () => {
  it("时长与相对时间", () => {
    expect(format.duration(412)).toBe("412 ms");
    expect(format.duration(185_000)).toBe("3 分 5 秒");
    expect(format.uptime((3 * 86400 + 7 * 3600) * 1000)).toBe("3 天 7 小时");
    expect(format.relative(Date.now() - 5 * 60e3)).toBe("5 分钟前");
    expect(format.bytes(1536)).toBe("1.5 KB");
  });
});
