/**
 * Tier 2 示例：词库编辑器（原生 DOM，不引 React）。
 * 子路由由插件自己处理：/p/custom-page/editor → 列表；…/entry/new → 新建；…/entry/:id → 编辑。
 * 宿主只在子路径变化时调用 onRoute，不会重新挂载。
 */
import { definePage, type PageContext } from "@xkbot/plugin-sdk";
import css from "./editor.css?inline";
import { fmtTime, h } from "./dom";
import { MATCH_LABEL, blankEntry, normalizeEntry, parseSubpath, testEntry, validateEntry, type Entry, type MatchMode } from "./model";

interface Editor { route(sub: string): void; destroy(): void }
let current: Editor | null = null;

function createEditor(root: ShadowRoot | HTMLElement, ctx: PageContext): Editor {
  let entries: Entry[] = [];
  let loaded = false;
  let loadError = "";
  let query = "";
  let probe = "";
  let draft: Entry | null = null;
  let dirty = false;
  let saving = false;
  let sub = ctx.route.subpath;

  const style = h("style");
  style.textContent = css;
  const search = h("input", { type: "search", placeholder: "搜索触发词或回复…", "aria-label": "搜索词条" });
  const list = h("div", { class: "list", role: "list" });
  const count = h("div", { class: "count" });
  const main = h("section", { class: "main", "aria-live": "polite" });
  const side = h("aside", { class: "side" },
    h("div", { class: "sideTop" }, search, h("button", { type: "button", class: "pri", onclick: () => ctx.route.navigate("entry/new") }, "＋ 新建")),
    list, count);
  const wb = h("div", { class: "wb" }, h("div", { class: "loading" }, "加载词库…"));
  root.append(style, wb);
  search.addEventListener("input", () => { query = search.value.trim(); renderList(); });

  const selected = () => parseSubpath(sub);

  function renderList() {
    const q = query.toLowerCase();
    const rows = entries.filter((e) => !q || e.pattern.toLowerCase().includes(q) || e.replies.some((r) => r.toLowerCase().includes(q)));
    const sel = selected();
    list.replaceChildren(...(rows.length ? rows.map((e) => h("button", {
      type: "button", class: `item${sel === e.id ? " on" : ""}`, role: "listitem", "aria-current": sel === e.id ? "true" : null,
      onclick: () => ctx.route.navigate(`entry/${e.id}`),
    }, h("span", { class: "pat", title: e.pattern }, e.pattern), h("span", { class: `tag${e.enabled ? "" : " off"}` }, e.enabled ? MATCH_LABEL[e.match] : "已停用"),
      h("span", { class: "hits", title: "命中次数" }, e.hits))) : [h("div", { class: "listEmpty" }, query ? "没有匹配的词条" : "词库是空的，点「新建」添加第一条")]));
    count.textContent = `共 ${entries.length} 条 · 启用 ${entries.filter((e) => e.enabled).length} 条`;
  }

  function probeResult(): HTMLElement {
    if (!draft) return h("div");
    const r = testEntry(draft, probe);
    const first = probe ? entries.find((e) => e.enabled && e.id !== draft!.id && testEntry(e, probe).kind === "hit") : undefined;
    const box = h("div", { class: `res ${r.kind === "hit" ? "ok" : r.kind === "invalid" ? "bad" : "no"}` });
    if (r.kind === "empty") box.append("输入一句话，实时测试是否命中当前词条");
    else if (r.kind === "invalid") box.append(`正则无效：${r.message}`);
    else if (r.kind === "miss") box.append("✗ 未命中当前词条");
    else {
      const replies = draft.replies.filter((x) => x.trim());
      box.append("✓ 命中「", h("code", {}, r.matched), "」", r.groups.length ? `，分组：${r.groups.map((g) => `「${g}」`).join(" ")}` : "",
        replies.length ? `，将随机回复 ${replies.length} 条之一：「${replies[0]}」${replies.length > 1 ? " 等" : ""}` : "，但还没有回复内容");
    }
    if (first) box.append(h("div", { class: "hint" }, `整库中另有启用的词条 #${first.id}「${first.pattern}」也会命中`));
    return box;
  }

  function renderMain() {
    const sel = selected();
    if (!loaded) return;
    if (sel === null) {
      main.replaceChildren(h("div", { class: "empty" }, h("b", {}, "从左侧选择一个词条，或新建"), `子路由 /entry/:id 由插件自己处理 · 共 ${entries.length} 条`));
      draft = null;
      return;
    }
    if (sel !== "new" && !entries.some((e) => e.id === sel)) {
      main.replaceChildren(h("div", { class: "empty" }, h("b", {}, `词条 #${sel} 不存在`), "可能已被其他管理员删除"));
      draft = null;
      return;
    }
    if (!draft || (sel === "new" ? draft.id !== 0 : draft.id !== sel)) {
      draft = sel === "new" ? blankEntry() : structuredClone(entries.find((e) => e.id === sel)!);
      dirty = false;
    }
    const d = draft;
    const touch = () => { dirty = true; dirtyEl.textContent = "有未保存的修改"; };
    const patErr = h("div", { class: "err", role: "alert" });
    const res = h("div", {}, probeResult());
    const refreshProbe = () => res.replaceChildren(probeResult());
    const checkPattern = () => { const e = d.match === "regex" ? testEntry(d, "x") : null; patErr.textContent = e?.kind === "invalid" ? `正则无效：${e.message}` : ""; pattern.setAttribute("aria-invalid", patErr.textContent ? "true" : "false"); };
    const pattern = h("input", { id: "wb-pattern", value: d.pattern, placeholder: "如：早上好", spellcheck: "false", oninput: () => { d.pattern = pattern.value; touch(); checkPattern(); refreshProbe(); } });
    const mode = h("select", { id: "wb-mode", onchange: () => { d.match = mode.value as MatchMode; touch(); checkPattern(); refreshProbe(); } },
      ...(Object.keys(MATCH_LABEL) as MatchMode[]).map((m) => h("option", { value: m, selected: d.match === m }, m === "regex" ? "正则表达式" : m === "exact" ? "精确匹配" : "包含")));
    const replies = h("div");
    const drawReplies = () => replies.replaceChildren(...d.replies.map((r, i) => {
      const inp = h("input", { value: r, "aria-label": `回复 ${i + 1}`, placeholder: `回复 ${i + 1}`, oninput: () => { d.replies[i] = inp.value; touch(); refreshProbe(); } });
      return h("div", { class: "reply" }, inp, h("button", { type: "button", class: "icon ghost", title: "移除这条回复", "aria-label": `移除回复 ${i + 1}`, disabled: d.replies.length <= 1,
        onclick: () => { d.replies.splice(i, 1); touch(); drawReplies(); refreshProbe(); } }, "✕"));
    }));
    drawReplies();
    const enabled = h("input", { type: "checkbox", checked: d.enabled, onchange: () => { d.enabled = enabled.checked; touch(); } });
    const probeIn = h("input", { id: "wb-probe", value: probe, placeholder: "模拟群友发言…", oninput: () => { probe = probeIn.value; refreshProbe(); } });
    const dirtyEl = h("span", { class: "dirty" }, dirty ? "有未保存的修改" : "");
    const saveBtn = h("button", { type: "button", class: "pri", disabled: saving, onclick: () => void save() }, saving ? "保存中…" : "保存");
    main.replaceChildren(
      h("div", { class: "row" },
        h("div", {}, h("label", { for: "wb-pattern" }, "触发词"), pattern, patErr),
        h("div", { class: "narrow" }, h("label", { for: "wb-mode" }, "匹配方式"), mode)),
      h("div", {}, h("span", { class: "lbl" }, "回复（多条时随机选一）"), replies,
        h("button", { type: "button", onclick: () => { d.replies.push(""); touch(); drawReplies(); (replies.lastElementChild?.querySelector("input") as HTMLInputElement | null)?.focus(); } }, "＋ 添加回复")),
      h("label", { class: "switch" }, enabled, "启用该词条"),
      h("div", { class: "test" }, h("label", { for: "wb-probe" }, "实时命中测试"), probeIn, res,
        h("div", { class: "hint" }, "预览使用浏览器的 JavaScript 正则；Bot 实际匹配以服务端 java.util.regex 为准。")),
      h("div", { class: "foot" },
        h("span", { class: "route" }, `ctx.route.subpath = "${sub}"${d.id ? ` · 命中 ${d.hits} 次 · 更新于 ${fmtTime(d.updatedAt)}` : ""}`),
        dirtyEl,
        d.id ? h("button", { type: "button", class: "del", onclick: () => void remove() }, "删除") : null,
        saveBtn),
    );
    checkPattern();
  }

  async function load() {
    try {
      entries = (await ctx.api.data<unknown[]>("entries")).map(normalizeEntry).sort((a, b) => b.hits - a.hits);
      loaded = true; loadError = "";
    } catch (e) {
      loadError = e instanceof Error ? e.message : String(e);
    }
    if (!loaded) { wb.replaceChildren(h("div", { class: "loading" }, `词库加载失败：${loadError}`)); return; }
    if (wb.firstElementChild?.classList.contains("loading")) wb.replaceChildren(side, main);
    renderList();
    renderMain();
  }

  async function save() {
    if (!draft || saving) return;
    const err = validateEntry(draft);
    if (err) { ctx.ui.toast(err, "", "danger"); return; }
    saving = true; renderMain();
    try {
      const body = { ...draft, replies: draft.replies.map((r) => r.trim()).filter(Boolean) };
      const res = await ctx.api.action<{ message: string; data: unknown }>("save", body);
      const saved = normalizeEntry(res.data ?? body);
      const isNew = !draft.id;
      entries = isNew ? [saved, ...entries] : entries.map((e) => (e.id === saved.id ? saved : e));
      draft = structuredClone(saved); dirty = false;
      ctx.ui.toast(res.message || "词条已保存", "", "ok");
      if (isNew) ctx.route.navigate(`entry/${saved.id}`, { replace: true });
    } catch (e) {
      ctx.ui.toast("保存失败", e instanceof Error ? e.message : String(e), "danger");
    } finally { saving = false; renderList(); renderMain(); }
  }

  async function remove() {
    if (!draft?.id) return;
    const target = draft;
    const ok = await ctx.ui.confirm({ title: "删除词条", body: `删除「${target.pattern}」？群内将不再自动回复。`, danger: true, okText: "删除" });
    if (!ok) return;
    try {
      const res = await ctx.api.action<{ message: string }>("delete", { id: target.id });
      entries = entries.filter((e) => e.id !== target.id);
      draft = null; dirty = false;
      ctx.ui.toast(res.message || "已删除词条", "", "ok");
      ctx.route.navigate("");
    } catch (e) { ctx.ui.toast("删除失败", e instanceof Error ? e.message : String(e), "danger"); }
  }

  // 其他管理员保存 / 删除后服务端 publish("updated")：重新拉取；正在编辑的草稿不被覆盖
  const off = ctx.api.subscribe("updated", () => {
    const keep = dirty ? draft : null;
    void load().then(() => { if (keep) { draft = keep; dirty = true; renderMain(); } });
  });
  void load();

  return {
    async route(next: string) {
      if (next === sub) return;
      if (dirty && draft && !(await ctx.ui.confirm({ title: "放弃未保存的修改？", body: `「${draft.pattern || "新词条"}」的修改尚未保存。`, okText: "放弃修改", danger: true }))) {
        ctx.route.navigate(sub, { replace: true });
        return;
      }
      sub = next; dirty = false; draft = null;
      renderList();
      renderMain();
    },
    destroy() { off(); root.replaceChildren(); },
  };
}

export default definePage({
  mount(root, ctx) {
    const ed = createEditor(root, ctx);
    current = ed;
    return () => { ed.destroy(); if (current === ed) current = null; };
  },
  onRoute(subpath) { current?.route(subpath); },
});
