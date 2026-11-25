/**
 * 脱离 Bot 独立开发：pnpm dev 打开 http://localhost:5174 。
 * 数据源与动作用本地函数模拟，结构与 Kotlin 侧一致（见 model.ts）。控制台里 host.publish("updated") 可模拟服务端推送。
 */
import { createMockHost } from "@xkbot/plugin-sdk/mock";
import page from "./editor";
import { normalizeEntry, type Entry } from "./model";

let seq = 6;
let entries: Entry[] = [
  { id: 1, pattern: "早上好", match: "exact", replies: ["早呀～今天也要元气满满", "早安！记得吃早饭"], hits: 1288, enabled: true, updatedAt: Date.now() - 864e5 },
  { id: 2, pattern: "^(晚安|睡了)$", match: "regex", replies: ["晚安，好梦 🌙"], hits: 964, enabled: true, updatedAt: Date.now() - 3 * 864e5 },
  { id: 3, pattern: "怎么用", match: "contains", replies: ["发送 /help 查看全部命令"], hits: 512, enabled: true, updatedAt: Date.now() - 7 * 864e5 },
  { id: 4, pattern: "加群", match: "contains", replies: ["入群需回答验证问题"], hits: 87, enabled: false, updatedAt: Date.now() - 20 * 864e5 },
];

const host = createMockHost(page, {
  plugin: { id: "custom-page", version: "dev" },
  page: "editor",
  user: { username: "dev", role: "admin" },
  data: { entries: () => entries },
  actions: {
    save: (body) => {
      const e = normalizeEntry(body);
      if (!e.pattern.trim()) return { ok: false, message: "触发词不能为空" };
      const saved = { ...e, id: e.id || ++seq, updatedAt: Date.now(), hits: entries.find((x) => x.id === e.id)?.hits ?? 0 };
      entries = e.id ? entries.map((x) => (x.id === e.id ? saved : x)) : [saved, ...entries];
      setTimeout(() => host.publish("updated", { id: saved.id }), 50);
      return { ok: true, message: "词条已保存", data: saved, refresh: ["entries"] };
    },
    delete: (body) => {
      const id = Number((body as { id?: unknown })?.id);
      entries = entries.filter((x) => x.id !== id);
      return { ok: true, message: "已删除词条", data: null, refresh: ["entries"] };
    },
  },
});

(window as unknown as { host: typeof host }).host = host;
