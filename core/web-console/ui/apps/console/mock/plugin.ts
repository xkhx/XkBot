/**
 * 开发期 mock（不进生产包：只在 vite serve 且 mode=mock / XK_MOCK=1 时由 vite.config.ts 挂载）。
 * - HTTP：/api/** → routes.ts
 * - WS：/ws/events（契约 §3，支持 ?topics=）与 /ws/logs（先回放历史再推实时）
 *   未登录时与后端一致：接受握手后以 1008 关闭
 * - 定时器：日志流、Bot 心跳、冷却桶补充
 * 账号：xingkong（superadmin）/ mio（admin）/ ops-bot（user），密码均为 xkbot-mock
 */
import type { IncomingMessage, ServerResponse } from "node:http";
import type { Duplex } from "node:stream";
import type { Plugin } from "vite";
import { WebSocketServer, type WebSocket } from "ws";
import { db, genLog, MOCK_PASSWORD, pushLog, randi } from "./data";
import { handle, sessionAccount, type Req } from "./routes";
import { servePluginAsset } from "./ext/plugins";

function parseCookie(h: string | undefined): Record<string, string> {
  const out: Record<string, string> = {};
  for (const part of (h ?? "").split(";")) {
    const i = part.indexOf("=");
    if (i > 0) out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim());
  }
  return out;
}

function readBody(req: IncomingMessage): Promise<unknown> {
  return new Promise((resolve) => {
    let raw = "";
    req.on("data", (c: Buffer) => { raw += c.toString("utf8"); });
    req.on("end", () => { if (!raw) return resolve(undefined); try { resolve(JSON.parse(raw)); } catch { resolve(raw); } });
    req.on("error", () => resolve(undefined));
  });
}

const topicMatches = (pattern: string, topic: string) => pattern === "*" || pattern === topic || (pattern.endsWith(".*") && topic.startsWith(pattern.slice(0, -1)));

export function mockPlugin(): Plugin {
  return {
    name: "xkbot-mock",
    apply: "serve",
    configureServer(server) {
      const events = new Set<{ ws: WebSocket; topics: string[] }>();
      const logClients = new Set<WebSocket>();
      const publish = (topic: string, data: unknown) => {
        const frame = JSON.stringify({ topic, ts: Date.now(), data });
        for (const c of events) if (c.ws.readyState === 1 && (!c.topics.length || c.topics.some((p) => topicMatches(p, topic)))) c.ws.send(frame);
      };

      server.middlewares.use(async (req: IncomingMessage, res: ServerResponse, next: () => void) => {
        const url = new URL(req.url ?? "/", "http://mock.local");
        // Tier 2 插件静态资源（不鉴权、CORS *，契约 §1.6）：mock/ext/plugins.ts 从示例插件构建产物读取
        const asset = servePluginAsset(url.pathname);
        if (asset) {
          res.statusCode = asset.status;
          for (const [k, v] of Object.entries(asset.headers)) res.setHeader(k, v);
          res.end(asset.body);
          return;
        }
        if (!url.pathname.startsWith("/api/")) return next();
        const method = (req.method ?? "GET").toUpperCase();
        const r: Req = {
          method, path: url.pathname, query: url.searchParams,
          body: method === "GET" || method === "HEAD" ? undefined : await readBody(req),
          cookie: parseCookie(req.headers.cookie), authorization: req.headers.authorization,
          origin: req.headers.origin, host: req.headers.host, userAgent: req.headers["user-agent"], ip: req.socket.remoteAddress?.replace(/^::ffff:/, "") ?? "127.0.0.1",
        };
        // 模拟真实网络延迟，便于观察加载态
        await new Promise((ok) => setTimeout(ok, randi(60, 220)));
        try {
          const out = await handle(r, publish);
          if (!out) return next();
          res.statusCode = out.status;
          res.setHeader("Content-Type", "application/json; charset=utf-8");
          res.setHeader("Cache-Control", "no-store");
          for (const [k, v] of Object.entries(out.headers ?? {})) res.setHeader(k, v);
          res.end(out.body === undefined ? "" : JSON.stringify(out.body));
        } catch (e) {
          res.statusCode = 500;
          res.end(JSON.stringify({ error: String(e) }));
        }
      });

      const wss = new WebSocketServer({ noServer: true });
      server.httpServer?.on("upgrade", (req: IncomingMessage, socket: Duplex, head: Buffer) => {
        const url = new URL(req.url ?? "/", "http://mock.local");
        if (url.pathname !== "/ws/events" && url.pathname !== "/ws/logs") return; // 其他（Vite HMR）不处理
        const authed = !!sessionAccount({ cookie: parseCookie(req.headers.cookie), authorization: req.headers.authorization });
        const originOk = !!req.headers.origin && new URL(req.headers.origin).host === req.headers.host;
        wss.handleUpgrade(req, socket, head, (ws) => {
          if (!authed || !originOk) { ws.close(1008, authed ? "Origin 不匹配" : "Unauthorized"); return; }
          if (url.pathname === "/ws/logs") {
            for (const e of db.logs.slice(-200)) ws.send(JSON.stringify(e));
            logClients.add(ws);
            ws.on("close", () => logClients.delete(ws));
          } else {
            const c = { ws, topics: (url.searchParams.get("topics") ?? "").split(",").map((x) => x.trim()).filter(Boolean) };
            events.add(c);
            ws.on("close", () => events.delete(c));
          }
        });
      });

      // 定时器：日志流、心跳、冷却补充、插件自定义事件
      const timers: Array<ReturnType<typeof setTimeout>> = [];
      let stopped = false;
      const loop = () => {
        if (stopped) return;
        const e = genLog();
        pushLog(e);
        const s = JSON.stringify(e);
        for (const ws of logClients) if (ws.readyState === 1) ws.send(s);
        timers.push(setTimeout(loop, randi(700, 2200)));
      };
      loop();
      timers.push(setInterval(() => {
        for (const b of db.bots) if (b.connected) b.lastHeartbeatAgoMs = (b.lastHeartbeatAgoMs ?? 0) > 4800 ? 300 : (b.lastHeartbeatAgoMs ?? 0) + 1000;
      }, 1000));
      timers.push(setInterval(() => {
        const list = db.buckets["wordbank.reply"];
        const k = `g:${db.groups[randi(0, db.groups.length - 1)].groupId}`;
        if (list.filter((x) => x.expireAt > Date.now()).length < 3 && !list.some((x) => x.key === k)) list.push({ key: k, expireAt: Date.now() + 30e3, windowMs: 30e3 });
      }, 9000));
      timers.push(setInterval(() => publish("plugin.signin.updated", { today: 312 + randi(0, 20) }), 45_000));
      server.httpServer?.on("close", () => { stopped = true; timers.forEach((t) => clearTimeout(t)); wss.close(); });

      server.httpServer?.once("listening", () => {
        server.config.logger.info(`\n  \x1b[33m★ XkBot mock 已启用\x1b[0m  账号 xingkong / mio / ops-bot，密码 ${MOCK_PASSWORD}（superadmin / admin / user）\n`);
      });
    },
  };
}
