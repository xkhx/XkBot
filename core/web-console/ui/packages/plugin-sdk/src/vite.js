// @ts-check
/**
 * @xkbot/plugin-sdk/vite —— 插件前端的 Vite 预设（DESIGN §3.9「插件工程」）。
 *
 *   // web-src/vite.config.ts
 *   import { defineConfig } from "vite";
 *   import { xkbotPluginPage } from "@xkbot/plugin-sdk/vite";
 *   export default defineConfig(xkbotPluginPage({ entry: { editor: "src/editor.ts" } }));
 *
 * - library 模式，只输出 ESM（宿主用 import() 加载）
 * - 文件名带内容 hash：editor-3f9a1c2b.js（/plugin-assets/** 以 immutable 缓存）
 * - 默认输出到 ../src/main/resources/web/（相对 web-src/），由 Gradle 打进 jar 的 web/ 目录
 * - 额外写出 xkbot-web.json：{ "editor": "editor-3f9a1c2b.js" }，Kotlin 侧据此登记 entry
 * - 不 external 任何依赖（v1 不做 import map 共享 React），CSS 请用 `import css from "./x.css?inline"` 注入 Shadow Root
 *
 * 写成纯 JS（带 JSDoc）是为了让 Vite 加载配置时无需再转译 node_modules 里的 TS。
 */
import { resolve, isAbsolute } from "node:path";

/** @param {string | string[] | Record<string, string>} entry */
function normalizeEntry(entry) {
  if (typeof entry === "string") return { index: entry };
  if (Array.isArray(entry)) return Object.fromEntries(entry.map((e) => [e.replace(/^.*[\\/]/, "").replace(/\.[^.]+$/, ""), e]));
  return entry;
}

/**
 * @param {import("./vite").XkbotPluginPageOptions} [opts]
 * @returns {import("vite").UserConfig}
 */
export function xkbotPluginPage(opts = {}) {
  const root = opts.root ?? process.cwd();
  const abs = (/** @type {string} */ p) => (isAbsolute(p) ? p : resolve(root, p));
  const entry = normalizeEntry(opts.entry ?? { index: "src/index.ts" });
  const outDir = abs(opts.outDir ?? "../src/main/resources/web");
  const hash = opts.hash ?? true;
  const pattern = hash ? "[name]-[hash].js" : "[name].js";

  /** @type {import("vite").Plugin} */
  const manifestPlugin = {
    name: "xkbot-plugin-page-manifest",
    apply: "build",
    generateBundle(_o, bundle) {
      /** @type {Record<string, string>} */
      const map = {};
      for (const chunk of Object.values(bundle)) {
        if (chunk.type === "chunk" && chunk.isEntry) map[chunk.name] = chunk.fileName;
      }
      this.emitFile({ type: "asset", fileName: "xkbot-web.json", source: JSON.stringify(map, null, 2) + "\n" });
    },
  };

  return {
    root,
    // 宿主以完整 URL import() 入口；相对路径的资源（图片等）按入口所在目录解析
    base: "./",
    publicDir: false,
    plugins: [manifestPlugin],
    server: { port: opts.port ?? 5174, strictPort: false, cors: true },
    build: {
      outDir,
      emptyOutDir: true,
      target: "es2022",
      sourcemap: false,
      minify: opts.minify ?? true,
      cssCodeSplit: false,
      lib: { entry: Object.fromEntries(Object.entries(entry).map(([k, v]) => [k, abs(v)])), formats: ["es"] },
      rollupOptions: {
        output: {
          entryFileNames: pattern,
          chunkFileNames: hash ? "chunks/[name]-[hash].js" : "chunks/[name].js",
          assetFileNames: hash ? "assets/[name]-[hash][extname]" : "assets/[name][extname]",
        },
      },
    },
  };
}

export default xkbotPluginPage;
