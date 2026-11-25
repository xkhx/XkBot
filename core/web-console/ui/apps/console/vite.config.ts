import { defineConfig, loadEnv, type ProxyOptions } from "vite";
import react from "@vitejs/plugin-react";
import { fileURLToPath } from "node:url";
import { mockPlugin } from "./mock/plugin";

/**
 * - 生产：base "/"，产物直接输出到 core/web-console/src/main/resources/web/（Ktor serveSpa 读取）
 * - 开发：/api、/ws 代理到 XK_BACKEND（默认 http://127.0.0.1:8090），并把 Origin 改写为目标地址
 *   （后端对 Cookie 写请求与 WS 握手校验 Origin == Host）
 * - Mock：`XK_MOCK=1 pnpm dev` 或 `pnpm dev:mock`，由 mock/plugin.ts 提供全部接口，不连后端，不进生产包
 */
export default defineConfig(({ mode, command }) => {
  const env = { ...loadEnv(mode, process.cwd(), "XK_"), ...process.env };
  const mock = command === "serve" && (mode === "mock" || env.XK_MOCK === "1" || env.XK_MOCK === "true");
  const target = env.XK_BACKEND || "http://127.0.0.1:8090";
  const origin = new URL(target).origin;

  const proxy: Record<string, ProxyOptions> = {
    "/api": {
      target,
      changeOrigin: true,
      configure: (p) => p.on("proxyReq", (req) => { if (req.getHeader("origin")) req.setHeader("origin", origin); }),
    },
    "/ws": {
      target,
      ws: true,
      changeOrigin: true,
      configure: (p) => p.on("proxyReqWs", (req) => req.setHeader("origin", origin)),
    },
    "/plugin-assets": { target, changeOrigin: true },
  };

  return {
    base: "/",
    plugins: [react(), ...(mock ? [mockPlugin()] : [])],
    resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
    server: {
      port: Number(env.XK_PORT) || 5173,
      strictPort: false,
      proxy: mock ? undefined : proxy,
    },
    build: {
      outDir: fileURLToPath(new URL("../../../src/main/resources/web", import.meta.url)),
      emptyOutDir: true,
      sourcemap: false,
      target: "es2022",
      chunkSizeWarningLimit: 900,
    },
  };
});
