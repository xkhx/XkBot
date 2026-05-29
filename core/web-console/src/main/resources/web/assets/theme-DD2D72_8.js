import{t as a}from"./chunk-LFPYN7LY-Ce7ubzbS.js";const t="xkbot.console.theme",n="theme-transition",d=320,f=`
(function() {
  try {
    var stored = localStorage.getItem('${t}');
    if (stored !== 'light' && stored !== 'dark') {
      stored = window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
      localStorage.setItem('${t}', stored);
    }
    if (stored === 'dark') document.documentElement.classList.add('dark');
    else document.documentElement.classList.remove('dark');
  } catch (e) {
    /* SSR / 隐私模式下 localStorage 抛 SecurityError，静默 fallback 到深色 */
    document.documentElement.classList.add('dark');
  }
})();
`.trim();function l(e){typeof document>"u"||document.documentElement.classList.toggle("dark",e==="dark")}function m(){if(typeof window>"u")return"dark";try{const e=localStorage.getItem(t);if(e==="light"||e==="dark")return e;const r=window.matchMedia("(prefers-color-scheme: dark)").matches?"dark":"light";try{localStorage.setItem(t,r)}catch{}return r}catch{return"dark"}}let o=null;function i(){if(typeof document>"u")return;const e=document.documentElement;e.classList.add(n),o!==null&&clearTimeout(o),o=setTimeout(()=>{e.classList.remove(n),o=null},d)}function h(){const[e,c]=a.useState(()=>m());a.useEffect(()=>{l(e);try{localStorage.setItem(t,e)}catch{}},[e]);const r=a.useCallback(s=>{i(),c(s)},[]);return{theme:e,resolvedTheme:e,setTheme:r}}export{f as T,h as u};
