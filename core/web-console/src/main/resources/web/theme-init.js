// 首屏前应用主题与密度，避免闪烁。CSP `script-src 'self'` 禁止内联脚本，所以是独立文件。
// 键与 src/app/prefs.ts 一致（值为 JSON 字符串）。
(function () {
  try {
    var el = document.documentElement;
    var t = JSON.parse(localStorage.getItem("xk.theme") || '"dark"');
    var d = JSON.parse(localStorage.getItem("xk.density") || '"comfortable"');
    el.setAttribute("data-theme", t === "light" ? "light" : "dark");
    el.setAttribute("data-density", d === "compact" ? "compact" : "comfortable");
  } catch (e) {
    /* localStorage 不可用时保持默认夜空主题 */
  }
})();
