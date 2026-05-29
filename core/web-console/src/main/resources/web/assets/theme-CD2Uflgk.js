import{t as a}from"./chunk-LFPYN7LY-Ce7ubzbS.js";const c="xkbot.console.theme",m="theme-transition",y=320,g=`
(function() {
  try {
    var stored = localStorage.getItem('${c}');
    if (stored !== 'light' && stored !== 'dark') {
      stored = window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
      localStorage.setItem('${c}', stored);
    }
    if (stored === 'dark') document.documentElement.classList.add('dark');
    else document.documentElement.classList.remove('dark');
  } catch (e) {
    /* SSR / 隐私模式下 localStorage 抛 SecurityError，静默 fallback 到深色 */
    document.documentElement.classList.add('dark');
  }
})();
`.trim();function u(t){typeof document>"u"||document.documentElement.classList.toggle("dark",t==="dark")}function w(){if(typeof window>"u")return"dark";try{const t=localStorage.getItem(c);if(t==="light"||t==="dark")return t;const n=window.matchMedia("(prefers-color-scheme: dark)").matches?"dark":"light";try{localStorage.setItem(c,n)}catch{}return n}catch{return"dark"}}function T(t){const e=document.documentElement;e.style.setProperty("--theme-vt-x",`${t.x}px`),e.style.setProperty("--theme-vt-y",`${t.y}px`);const n=window.innerWidth,s=window.innerHeight,r=Math.hypot(Math.max(t.x,n-t.x),Math.max(t.y,s-t.y));e.style.setProperty("--theme-vt-radius",`${r}px`)}function E(){const[t,e]=a.useState(()=>w()),[n,s]=a.useState(!1),r=a.useRef(!1);a.useEffect(()=>{try{localStorage.setItem(c,t)}catch{}},[t]);const l=a.useCallback((o,f)=>{if(r.current)return;if(typeof document>"u"){e(o);return}const i=document.documentElement;if(!("startViewTransition"in document&&typeof document.startViewTransition=="function")){r.current=!0,s(!0),i.classList.add(m),u(o),e(o),window.setTimeout(()=>{i.classList.remove(m),r.current=!1,s(!1)},y);return}const h=f??{x:window.innerWidth/2,y:window.innerHeight/2};T(h),r.current=!0,s(!0);const p=document.startViewTransition(()=>{u(o),e(o)}),d=()=>{r.current=!1,s(!1)};p.finished.then(d,d)},[]);return{theme:t,resolvedTheme:t,setTheme:l,isAnimating:n}}export{g as T,E as u};
