// ../../../core/web-console/ui/packages/plugin-sdk/src/index.ts
function e(e) {
	return e;
}
// src/dom.ts
function t(e, t = {}, ...n) {
	let r = document.createElement(e);
	for (let [e, n] of Object.entries(t)) n != null && n !== !1 && (typeof n == "function" ? r.addEventListener(e.replace(/^on/, "").toLowerCase(), n) : e === "value" && "value" in r ? r.value = String(n) : e === "checked" && "checked" in r ? r.checked = !!n : r.setAttribute(e, n === !0 ? "" : String(n)));
	for (let e of n) e != null && e !== !1 && r.append(typeof e == "object" ? e : String(e));
	return r;
}
var n = (e) => {
	if (!e) return "—";
	let t = new Date(e), n = (e) => String(e).padStart(2, "0");
	return `${t.getMonth() + 1}/${t.getDate()} ${n(t.getHours())}:${n(t.getMinutes())}`;
}, r = {
	exact: "精确",
	contains: "包含",
	regex: "正则"
};
function i(e) {
	try {
		return new RegExp(e);
	} catch (e) {
		return e instanceof Error ? e : Error(String(e));
	}
}
function a(e, t) {
	if (!t) return { kind: "empty" };
	if (!e.pattern) return { kind: "miss" };
	if (e.match === "exact") return t === e.pattern ? {
		kind: "hit",
		matched: t,
		groups: []
	} : { kind: "miss" };
	if (e.match === "contains") return t.includes(e.pattern) ? {
		kind: "hit",
		matched: e.pattern,
		groups: []
	} : { kind: "miss" };
	let n = i(e.pattern);
	if (n instanceof Error) return {
		kind: "invalid",
		message: n.message
	};
	let r = n.exec(t);
	return r ? {
		kind: "hit",
		matched: r[0],
		groups: r.slice(1).map((e) => e ?? "")
	} : { kind: "miss" };
}
function o(e) {
	if (!e.pattern.trim()) return "触发词不能为空";
	if (e.match === "regex") {
		let t = i(e.pattern);
		if (t instanceof Error) return `正则无效：${t.message}`;
	}
	return e.replies.some((e) => e.trim()) ? null : "至少填写一条回复";
}
function s(e) {
	let t = /^entry\/(new|\d+)\/?$/.exec(e.replace(/^\/+/, ""));
	return t ? t[1] === "new" ? "new" : Number(t[1]) : null;
}
var c = () => ({
	id: 0,
	pattern: "",
	replies: [""],
	match: "contains",
	enabled: !0,
	hits: 0,
	updatedAt: 0
});
function l(e) {
	let t = e ?? {}, n = t.match === "exact" || t.match === "regex" ? t.match : "contains";
	return {
		id: Number(t.id) || 0,
		pattern: String(t.pattern ?? ""),
		replies: Array.isArray(t.replies) && t.replies.length ? t.replies.map(String) : [""],
		match: n,
		enabled: t.enabled !== !1,
		hits: Number(t.hits) || 0,
		updatedAt: Number(t.updatedAt) || 0
	};
}
// src/editor.ts
var u = null;
function d(e, i) {
	let u = [], d = !1, f = "", p = "", m = "", h = null, g = !1, _ = !1, v = i.route.subpath, y = t("style");
	y.textContent = ".wb{border:1px solid var(--border);border-radius:var(--r-lg);background:var(--surface-1);min-height:540px;color:var(--text-1);font-family:var(--font-sans);font-size:var(--fs-md);grid-template-columns:320px minmax(0,1fr);display:grid;overflow:hidden}@media (max-width:900px){.wb{grid-template-columns:minmax(0,1fr);min-height:0}.side{border-bottom:1px solid var(--border);max-height:340px;border-right:0!important}}input,select,textarea{background:var(--bg-sunken);border:1px solid var(--border-strong);border-radius:var(--r-sm);width:100%;min-height:var(--ctl-h);padding:7px 10px}input:focus,select:focus,textarea:focus{border-color:var(--accent-line);box-shadow:0 0 0 3px var(--accent-soft);outline:none}input[aria-invalid=true]{border-color:var(--danger)}button{border-radius:var(--r-sm);border:1px solid var(--border-strong);background:var(--surface-2);color:var(--text-1);height:var(--ctl-h);white-space:nowrap;align-items:center;gap:6px;padding:0 12px;display:inline-flex}button:hover:not(:disabled){background:var(--surface-3)}button:disabled{opacity:.55}button.pri{background:var(--accent);color:var(--accent-fg);border-color:#0000;font-weight:600}button.pri:hover:not(:disabled){background:var(--accent-hover)}button.del{color:var(--danger);border-color:color-mix(in srgb, var(--danger) 45%, transparent);background:0 0}button.ghost{color:var(--text-2);background:0 0;border-color:#0000}button.icon{width:var(--ctl-h);justify-content:center;padding:0}.side{border-right:1px solid var(--border);flex-direction:column;min-width:0;min-height:0;display:flex}.sideTop{border-bottom:1px solid var(--border);gap:8px;padding:12px;display:flex}.list{flex:1;min-height:0;overflow-y:auto}.item{border:0;border-bottom:1px solid var(--border);text-align:left;cursor:pointer;background:0 0;border-radius:0;align-items:center;gap:10px;width:100%;min-width:0;height:auto;padding:10px 14px;display:flex}.item:hover{background:var(--surface-hover)}.item.on{background:var(--accent-soft);box-shadow:inset 3px 0 0 var(--accent)}.item:focus-visible{outline-offset:-2px}.pat{font-family:var(--font-mono);text-overflow:ellipsis;white-space:nowrap;flex:1;min-width:0;font-size:13px;overflow:hidden}.tag{border-radius:var(--r-pill);background:var(--surface-3);color:var(--text-2);flex:none;padding:2px 7px;font-size:11px}.tag.off{background:var(--warn-soft);color:var(--warn)}.hits{color:var(--text-3);font-variant-numeric:tabular-nums;text-align:right;flex:none;min-width:32px;font-size:12px}.listEmpty{color:var(--text-3);font-size:var(--fs-sm);padding:18px 14px}.count{font-size:var(--fs-xs);color:var(--text-3);border-top:1px solid var(--border);padding:8px 14px}.main{flex-direction:column;gap:16px;min-width:0;padding:18px 20px;display:flex}.row{flex-wrap:wrap;gap:12px;display:flex}.row>*{flex:200px;min-width:0}.row>.narrow{flex:0 160px}label,.lbl{font-size:var(--fs-sm);margin-bottom:6px;font-weight:500;display:block}.hint{font-size:var(--fs-xs);color:var(--text-3);margin-top:4px}.err{font-size:var(--fs-xs);color:var(--danger);margin-top:4px}.reply{gap:8px;margin-bottom:8px;display:flex}.reply input{flex:1}.switch{font-size:var(--fs-sm);cursor:pointer;align-items:center;gap:8px;display:inline-flex}.switch input{width:16px;height:16px;min-height:0;accent-color:var(--accent)}.test{border-radius:var(--r-md);background:var(--bg-sunken);border:1px dashed var(--border-strong);padding:12px}.res{overflow-wrap:anywhere;margin-top:8px;font-size:13px}.res.ok{color:var(--ok)}.res.no{color:var(--text-3)}.res.bad{color:var(--danger)}.res code{font-family:var(--font-mono);background:var(--surface-3);color:var(--text-1);border-radius:4px;padding:0 4px}.foot{border-top:1px solid var(--border);flex-wrap:wrap;align-items:center;gap:8px;margin-top:auto;padding-top:12px;display:flex}.route{font-family:var(--font-mono);color:var(--text-3);overflow-wrap:anywhere;min-width:0;margin-right:auto;font-size:11.5px}.empty{text-align:center;color:var(--text-3);margin:auto;padding:48px 12px}.empty b{color:var(--text-2);margin-bottom:4px;font-weight:500;display:block}.loading{text-align:center;color:var(--text-3);grid-column:1/-1;padding:60px 20px}.dirty{font-size:var(--fs-xs);color:var(--warn)}";
	let b = t("input", {
		type: "search",
		placeholder: "搜索触发词或回复…",
		"aria-label": "搜索词条"
	}), x = t("div", {
		class: "list",
		role: "list"
	}), S = t("div", { class: "count" }), C = t("section", {
		class: "main",
		"aria-live": "polite"
	}), w = t("aside", { class: "side" }, t("div", { class: "sideTop" }, b, t("button", {
		type: "button",
		class: "pri",
		onclick: () => i.route.navigate("entry/new")
	}, "＋ 新建")), x, S), T = t("div", { class: "wb" }, t("div", { class: "loading" }, "加载词库…"));
	e.append(y, T), b.addEventListener("input", () => {
		p = b.value.trim(), D();
	});
	let E = () => s(v);
	function D() {
		let e = p.toLowerCase(), n = u.filter((t) => !e || t.pattern.toLowerCase().includes(e) || t.replies.some((t) => t.toLowerCase().includes(e))), a = E();
		x.replaceChildren(...n.length ? n.map((e) => t("button", {
			type: "button",
			class: `item${a === e.id ? " on" : ""}`,
			role: "listitem",
			"aria-current": a === e.id ? "true" : null,
			onclick: () => i.route.navigate(`entry/${e.id}`)
		}, t("span", {
			class: "pat",
			title: e.pattern
		}, e.pattern), t("span", { class: `tag${e.enabled ? "" : " off"}` }, e.enabled ? r[e.match] : "已停用"), t("span", {
			class: "hits",
			title: "命中次数"
		}, e.hits))) : [t("div", { class: "listEmpty" }, p ? "没有匹配的词条" : "词库是空的，点「新建」添加第一条")]), S.textContent = `共 ${u.length} 条 · 启用 ${u.filter((e) => e.enabled).length} 条`;
	}
	function O() {
		if (!h) return t("div");
		let e = a(h, m), n = m ? u.find((e) => e.enabled && e.id !== h.id && a(e, m).kind === "hit") : void 0, r = t("div", { class: `res ${e.kind === "hit" ? "ok" : e.kind === "invalid" ? "bad" : "no"}` });
		if (e.kind === "empty") r.append("输入一句话，实时测试是否命中当前词条");
		else if (e.kind === "invalid") r.append(`正则无效：${e.message}`);
		else if (e.kind === "miss") r.append("✗ 未命中当前词条");
		else {
			let n = h.replies.filter((e) => e.trim());
			r.append("✓ 命中「", t("code", {}, e.matched), "」", e.groups.length ? `，分组：${e.groups.map((e) => `「${e}」`).join(" ")}` : "", n.length ? `，将随机回复 ${n.length} 条之一：「${n[0]}」${n.length > 1 ? " 等" : ""}` : "，但还没有回复内容");
		}
		return n && r.append(t("div", { class: "hint" }, `整库中另有启用的词条 #${n.id}「${n.pattern}」也会命中`)), r;
	}
	function k() {
		let e = E();
		if (!d) return;
		if (e === null) {
			C.replaceChildren(t("div", { class: "empty" }, t("b", {}, "从左侧选择一个词条，或新建"), `子路由 /entry/:id 由插件自己处理 · 共 ${u.length} 条`)), h = null;
			return;
		}
		if (e !== "new" && !u.some((t) => t.id === e)) {
			C.replaceChildren(t("div", { class: "empty" }, t("b", {}, `词条 #${e} 不存在`), "可能已被其他管理员删除")), h = null;
			return;
		}
		(!h || (e === "new" ? h.id !== 0 : h.id !== e)) && (h = e === "new" ? c() : structuredClone(u.find((t) => t.id === e)), g = !1);
		let i = h, o = () => {
			g = !0, D.textContent = "有未保存的修改";
		}, s = t("div", {
			class: "err",
			role: "alert"
		}), l = t("div", {}, O()), f = () => l.replaceChildren(O()), p = () => {
			let e = i.match === "regex" ? a(i, "x") : null;
			s.textContent = e?.kind === "invalid" ? `正则无效：${e.message}` : "", y.setAttribute("aria-invalid", s.textContent ? "true" : "false");
		}, y = t("input", {
			id: "wb-pattern",
			value: i.pattern,
			placeholder: "如：早上好",
			spellcheck: "false",
			oninput: () => {
				i.pattern = y.value, o(), p(), f();
			}
		}), b = t("select", {
			id: "wb-mode",
			onchange: () => {
				i.match = b.value, o(), p(), f();
			}
		}, ...Object.keys(r).map((e) => t("option", {
			value: e,
			selected: i.match === e
		}, e === "regex" ? "正则表达式" : e === "exact" ? "精确匹配" : "包含"))), x = t("div"), S = () => x.replaceChildren(...i.replies.map((e, n) => {
			let r = t("input", {
				value: e,
				"aria-label": `回复 ${n + 1}`,
				placeholder: `回复 ${n + 1}`,
				oninput: () => {
					i.replies[n] = r.value, o(), f();
				}
			});
			return t("div", { class: "reply" }, r, t("button", {
				type: "button",
				class: "icon ghost",
				title: "移除这条回复",
				"aria-label": `移除回复 ${n + 1}`,
				disabled: i.replies.length <= 1,
				onclick: () => {
					i.replies.splice(n, 1), o(), S(), f();
				}
			}, "✕"));
		}));
		S();
		let w = t("input", {
			type: "checkbox",
			checked: i.enabled,
			onchange: () => {
				i.enabled = w.checked, o();
			}
		}), T = t("input", {
			id: "wb-probe",
			value: m,
			placeholder: "模拟群友发言…",
			oninput: () => {
				m = T.value, f();
			}
		}), D = t("span", { class: "dirty" }, g ? "有未保存的修改" : ""), k = t("button", {
			type: "button",
			class: "pri",
			disabled: _,
			onclick: () => void j()
		}, _ ? "保存中…" : "保存");
		C.replaceChildren(t("div", { class: "row" }, t("div", {}, t("label", { for: "wb-pattern" }, "触发词"), y, s), t("div", { class: "narrow" }, t("label", { for: "wb-mode" }, "匹配方式"), b)), t("div", {}, t("span", { class: "lbl" }, "回复（多条时随机选一）"), x, t("button", {
			type: "button",
			onclick: () => {
				i.replies.push(""), o(), S(), (x.lastElementChild?.querySelector("input"))?.focus();
			}
		}, "＋ 添加回复")), t("label", { class: "switch" }, w, "启用该词条"), t("div", { class: "test" }, t("label", { for: "wb-probe" }, "实时命中测试"), T, l, t("div", { class: "hint" }, "预览使用浏览器的 JavaScript 正则；Bot 实际匹配以服务端 java.util.regex 为准。")), t("div", { class: "foot" }, t("span", { class: "route" }, `ctx.route.subpath = "${v}"${i.id ? ` · 命中 ${i.hits} 次 · 更新于 ${n(i.updatedAt)}` : ""}`), D, i.id ? t("button", {
			type: "button",
			class: "del",
			onclick: () => void M()
		}, "删除") : null, k)), p();
	}
	async function A() {
		try {
			u = (await i.api.data("entries")).map(l).sort((e, t) => t.hits - e.hits), d = !0, f = "";
		} catch (e) {
			f = e instanceof Error ? e.message : String(e);
		}
		d ? (T.firstElementChild?.classList.contains("loading") && T.replaceChildren(w, C), D(), k()) : T.replaceChildren(t("div", { class: "loading" }, `词库加载失败：${f}`));
	}
	async function j() {
		if (!h || _) return;
		let e = o(h);
		if (e) i.ui.toast(e, "", "danger");
		else {
			_ = !0, k();
			try {
				let e = {
					...h,
					replies: h.replies.map((e) => e.trim()).filter(Boolean)
				}, t = await i.api.action("save", e), n = l(t.data ?? e), r = !h.id;
				u = r ? [n, ...u] : u.map((e) => e.id === n.id ? n : e), h = structuredClone(n), g = !1, i.ui.toast(t.message || "词条已保存", "", "ok"), r && i.route.navigate(`entry/${n.id}`, { replace: !0 });
			} catch (e) {
				i.ui.toast("保存失败", e instanceof Error ? e.message : String(e), "danger");
			} finally {
				_ = !1, D(), k();
			}
		}
	}
	async function M() {
		if (!h?.id) return;
		let e = h;
		if (await i.ui.confirm({
			title: "删除词条",
			body: `删除「${e.pattern}」？群内将不再自动回复。`,
			danger: !0,
			okText: "删除"
		})) try {
			let t = await i.api.action("delete", { id: e.id });
			u = u.filter((t) => t.id !== e.id), h = null, g = !1, i.ui.toast(t.message || "已删除词条", "", "ok"), i.route.navigate("");
		} catch (e) {
			i.ui.toast("删除失败", e instanceof Error ? e.message : String(e), "danger");
		}
	}
	let N = i.api.subscribe("updated", () => {
		let e = g ? h : null;
		A().then(() => {
			e && (h = e, g = !0, k());
		});
	});
	return A(), {
		async route(e) {
			e !== v && (g && h && !await i.ui.confirm({
				title: "放弃未保存的修改？",
				body: `「${h.pattern || "新词条"}」的修改尚未保存。`,
				okText: "放弃修改",
				danger: !0
			}) ? i.route.navigate(v, { replace: !0 }) : (v = e, g = !1, h = null, D(), k()));
		},
		destroy() {
			N(), e.replaceChildren();
		}
	};
}
var f = e({
	mount(e, t) {
		let n = d(e, t);
		return u = n, () => {
			n.destroy(), u === n && (u = null);
		};
	},
	onRoute(e) {
		u?.route(e);
	}
});
export { f as default };
