/**
 * 展示格式化（与 schema v1 的 format 取值对应：number / percent / duration / bytes / datetime / relative）。
 * 时间戳一律 Unix 毫秒。
 */
const pad2 = (n: number) => String(n).padStart(2, "0");

export const format = {
  number(n: number | null | undefined): string {
    return n == null || Number.isNaN(n) ? "—" : Number(n).toLocaleString("zh-CN");
  },
  /** 0–1 或 0–100（> 1 视为已是百分数） */
  percent(n: number | null | undefined, digits = 0): string {
    if (n == null) return "—";
    const v = n <= 1 ? n * 100 : n;
    return `${v.toFixed(digits)}%`;
  },
  /** 毫秒 → 「412 ms」「12 秒」「3 分 5 秒」「2 小时 4 分」 */
  duration(ms: number | null | undefined): string {
    if (ms == null) return "—";
    if (ms < 1000) return `${Math.max(0, Math.round(ms))} ms`;
    const s = Math.round(ms / 1000);
    if (s < 60) return `${s} 秒`;
    const m = Math.floor(s / 60), r = s % 60;
    if (m < 60) return r ? `${m} 分 ${r} 秒` : `${m} 分钟`;
    const h = Math.floor(m / 60);
    if (h < 48) return `${h} 小时 ${m % 60} 分`;
    return `${Math.floor(h / 24)} 天 ${h % 24} 小时`;
  },
  /** 运行时长：「3 天 7 小时」/「7 小时 42 分」 */
  uptime(ms: number): string {
    const s = Math.floor(ms / 1000), d = Math.floor(s / 86400), h = Math.floor((s % 86400) / 3600), m = Math.floor((s % 3600) / 60);
    return d ? `${d} 天 ${h} 小时` : `${h} 小时 ${m} 分`;
  },
  bytes(n: number | null | undefined): string {
    if (n == null) return "—";
    const u = ["B", "KB", "MB", "GB", "TB"];
    let i = 0, v = n;
    while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
    return `${v < 10 && i ? v.toFixed(1) : Math.round(v)} ${u[i]}`;
  },
  /** 「11/5 17:32」 */
  datetime(t: number | null | undefined): string {
    if (t == null) return "—";
    const d = new Date(t);
    return `${d.getMonth() + 1}/${d.getDate()} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
  },
  /** 「17:32:08」 */
  clock(t: number): string {
    const d = new Date(t);
    return `${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`;
  },
  /** 相对时间：「刚刚」「3 分钟前」 */
  relative(t: number | null | undefined, now = Date.now()): string {
    if (t == null) return "—";
    const d = now - t;
    if (d < 0) return "刚刚";
    if (d < 10e3) return "刚刚";
    if (d < 60e3) return `${Math.floor(d / 1e3)} 秒前`;
    if (d < 3600e3) return `${Math.floor(d / 60e3)} 分钟前`;
    if (d < 86400e3) return `${Math.floor(d / 3600e3)} 小时前`;
    return `${Math.floor(d / 86400e3)} 天前`;
  },
};
