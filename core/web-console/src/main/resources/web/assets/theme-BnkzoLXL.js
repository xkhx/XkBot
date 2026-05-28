import{t as r}from"./chunk-LFPYN7LY-Ce7ubzbS.js";const s="xkbot.console.theme",k=`
(function() {
  try {
    var stored = localStorage.getItem('${s}');
    var dark = stored === 'dark' ||
      ((!stored || stored === 'system') &&
        window.matchMedia('(prefers-color-scheme: dark)').matches);
    if (dark) document.documentElement.classList.add('dark');
    else document.documentElement.classList.remove('dark');
  } catch (e) {
    /* SSR / 隐私模式下 localStorage 抛 SecurityError，静默 fallback 到默认（dark） */
    document.documentElement.classList.add('dark');
  }
})();
`.trim();function c(e){return e==="system"?typeof window>"u"||window.matchMedia("(prefers-color-scheme: dark)").matches?"dark":"light":e}function d(e){typeof document>"u"||document.documentElement.classList.toggle("dark",e==="dark")}function m(){if(typeof window>"u")return"system";try{const e=localStorage.getItem(s);return e==="light"||e==="dark"?e:"system"}catch{return"system"}}function y(){const[e,l]=r.useState(()=>m()),[i,o]=r.useState(()=>c(m()));r.useEffect(()=>{const t=c(e);o(t),d(t);try{e==="system"?localStorage.removeItem(s):localStorage.setItem(s,e)}catch{}},[e]),r.useEffect(()=>{if(e!=="system"||typeof window>"u")return;const t=window.matchMedia("(prefers-color-scheme: dark)"),n=f=>{const a=f.matches?"dark":"light";o(a),d(a)};return t.addEventListener("change",n),()=>t.removeEventListener("change",n)},[e]);const u=r.useCallback(t=>{l(t)},[]);return{theme:e,resolvedTheme:i,setTheme:u}}export{k as T,y as u};
