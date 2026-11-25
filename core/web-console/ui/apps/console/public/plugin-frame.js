// iframe 隔离插件页的静态宿主（API-CONTRACT §7.4）。
// 控制台以 <iframe sandbox="allow-scripts" src="/plugin-frame.html?entry=<url>&plugin=<id>"> 加载本页：
// 没有 allow-same-origin，本文档的 origin 是 "null"，插件脚本读不到控制台的 localStorage 与 Cookie，
// 也无法直接调用带鉴权的接口；PageContext 的全部能力经 postMessage 由宿主代发。
// 流程：frame → ready；host → init（校验 entry 与插件 id）；frame import(entry) → mount(root, ctx) → mounted / error。
(function () {
  "use strict";
  var FRAME = "xkbot-plugin-frame";
  var HOST = "xkbot-plugin-host";
  var params = new URLSearchParams(location.search);
  var entry = params.get("entry") || "";
  var pluginId = params.get("plugin") || "";
  var root = document.getElementById("root");
  var parentWin = window.parent;

  var seq = 0;
  var pending = new Map();
  var handlers = new Map();
  var themeSubs = new Set();
  var state = { subpath: "", theme: { mode: "dark", density: "comfortable" } };
  var page = null;
  var started = false;

  function post(msg) {
    msg.source = FRAME;
    msg.plugin = pluginId;
    try { parentWin.postMessage(msg, "*"); } catch (e) { /* 父页面不可达 */ }
  }

  function call(op, args) {
    return new Promise(function (resolve, reject) {
      var id = ++seq;
      pending.set(id, { resolve: resolve, reject: reject });
      post({ type: "req", id: id, op: op, args: args || [] });
    });
  }

  function showError(err) {
    var msg = err && err.message ? err.message : String(err);
    if (root) {
      var box = document.createElement("div");
      box.className = "xk-frame-err";
      box.textContent = "插件页面加载失败：" + msg;
      root.replaceChildren(box);
    }
    post({ type: "error", message: msg });
  }

  /** 只接受 http(s) 地址（/plugin-assets/… 或开发期 dev-overrides 的本地 dev server） */
  function safeEntry(raw) {
    try {
      var u = new URL(raw, location.href);
      return u.protocol === "http:" || u.protocol === "https:" ? u.href : null;
    } catch (e) { return null; }
  }

  function applyTheme(theme, vars) {
    if (theme) state.theme = { mode: theme.mode === "light" ? "light" : "dark", density: theme.density === "compact" ? "compact" : "comfortable" };
    var el = document.documentElement;
    el.dataset.theme = state.theme.mode;
    el.dataset.density = state.theme.density;
    el.style.colorScheme = state.theme.mode;
    if (vars && typeof vars === "object") {
      Object.keys(vars).forEach(function (k) { if (/^--[a-z0-9-]+$/.test(k)) el.style.setProperty(k, String(vars[k])); });
    }
  }

  function makeCtx(init) {
    return {
      plugin: { id: String(init.info && init.info.id), version: String(init.info && init.info.version) },
      page: { id: String(init.page && init.page.id) },
      route: {
        get subpath() { return state.subpath; },
        navigate: function (sub, opts) { call("navigate", [String(sub == null ? "" : sub), { replace: !!(opts && opts.replace) }]); },
      },
      api: {
        data: function (source, query) { return call("data", [source, query || {}]); },
        action: function (name, body) { return call("action", [name, body === undefined ? {} : body]); },
        subscribe: function (topic, fn) {
          var sid = ++seq;
          handlers.set(sid, fn);
          call("subscribe", [String(topic), sid]).catch(function (e) { handlers.delete(sid); console.error("[plugin-frame] 订阅失败", e); });
          return function () { if (handlers.delete(sid)) call("unsubscribe", [sid]).catch(function () {}); };
        },
      },
      ui: {
        toast: function (title, desc, kind) { call("toast", [title, desc, kind]).catch(function () {}); },
        confirm: function (opts) { return call("confirm", [opts || {}]).then(Boolean); },
      },
      nav: { open: function (path) { call("open", [String(path)]).catch(function () {}); } },
      user: { username: String(init.user && init.user.username), role: String(init.user && init.user.role) },
      theme: {
        get mode() { return state.theme.mode; },
        get density() { return state.theme.density; },
        onChange: function (fn) { themeSubs.add(fn); return function () { themeSubs.delete(fn); }; },
      },
    };
  }

  function start(init) {
    if (started) return;
    started = true;
    // 宿主下发的 entry 必须与地址栏里的一致：防止被其他页面嵌入后换成任意脚本
    if (init.entry !== entry) { showError(new Error("入口地址校验失败")); return; }
    var url = safeEntry(entry);
    if (!url) { showError(new Error("入口地址不合法：" + entry)); return; }
    state.subpath = String(init.subpath || "");
    applyTheme(init.theme, init.vars);
    var ctx = makeCtx(init);
    import(url)
      .then(function (mod) {
        var m = mod && (mod.default || mod.page);
        if (!m || typeof m.mount !== "function") throw new Error("入口模块没有导出页面定义：需要 export default definePage({ mount(root, ctx) { … } })");
        page = m;
        return m.mount(root, ctx);
      })
      .then(function () { post({ type: "mounted" }); })
      .catch(showError);
  }

  window.addEventListener("message", function (e) {
    if (e.source !== parentWin) return;
    var m = e.data;
    if (!m || m.source !== HOST || m.plugin !== pluginId) return;
    switch (m.type) {
      case "init": start(m); break;
      case "res": {
        var p = pending.get(m.id);
        if (!p) return;
        pending.delete(m.id);
        if (m.ok) p.resolve(m.value); else p.reject(new Error(m.error || "请求失败"));
        break;
      }
      case "event": { var fn = handlers.get(m.sub); if (fn) { try { fn(m.payload); } catch (err) { console.error(err); } } break; }
      case "route":
        state.subpath = String(m.subpath || "");
        if (page && typeof page.onRoute === "function") { try { page.onRoute(state.subpath); } catch (err) { console.error("[plugin-frame] onRoute 失败", err); } }
        break;
      case "theme":
        applyTheme(m.theme, m.vars);
        themeSubs.forEach(function (f) { try { f(); } catch (err) { console.error(err); } });
        break;
    }
  });

  // 高度随内容变化，宿主据此调整 iframe 高度（避免双滚动条）
  var lastH = 0;
  function reportSize() {
    var h = Math.ceil(root ? root.getBoundingClientRect().height : document.body.scrollHeight);
    if (h !== lastH) { lastH = h; post({ type: "resize", height: h }); }
  }
  if (typeof ResizeObserver === "function" && root) new ResizeObserver(reportSize).observe(root);
  window.addEventListener("load", reportSize);

  if (!entry || !pluginId) { showError(new Error("缺少 entry 或 plugin 参数")); return; }
  post({ type: "ready", entry: entry });
})();
