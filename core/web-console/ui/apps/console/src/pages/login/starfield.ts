import { useEffect, type RefObject } from "react";

/** 登录页星空粒子背景（移植自 preview）：220 颗星闪烁、缓慢右移；尊重 prefers-reduced-motion */
export function useStarfield(ref: RefObject<HTMLCanvasElement | null>, count = 220) {
  useEffect(() => {
    const c = ref.current;
    const g = c?.getContext("2d");
    if (!c || !g) return;
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    const resize = () => { c.width = innerWidth * dpr; c.height = innerHeight * dpr; };
    resize();
    addEventListener("resize", resize);
    const pts = Array.from({ length: count }, () => ({ x: Math.random(), y: Math.random(), r: Math.random() * 1.3 + 0.2, p: Math.random() * 6.28, s: Math.random() * 0.02 + 0.004 }));
    const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
    let raf = 0;
    const frame = () => {
      g.clearRect(0, 0, c.width, c.height);
      for (const st of pts) {
        if (!still) { st.p += st.s; st.x += 0.00002; if (st.x > 1) st.x = 0; }
        g.globalAlpha = 0.25 + Math.abs(Math.sin(st.p)) * 0.75;
        g.fillStyle = st.r > 1.2 ? "#F5C04E" : "#DDE4FF";
        g.beginPath();
        g.arc(st.x * c.width, st.y * c.height, st.r * dpr, 0, 6.283);
        g.fill();
      }
      if (!still) raf = requestAnimationFrame(frame);
    };
    frame();
    return () => { cancelAnimationFrame(raf); removeEventListener("resize", resize); };
  }, [ref, count]);
}
