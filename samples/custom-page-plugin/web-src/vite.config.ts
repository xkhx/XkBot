import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";
import { xkbotPluginPage } from "@xkbot/plugin-sdk/vite";

/**
 * 产物：../src/main/resources/web/editor-<hash>.js + xkbot-web.json（{ "editor": "editor-<hash>.js" }）
 * Kotlin 侧读 xkbot-web.json 取 editor 键，登记 entry = /plugin-assets/custom-page/{version}/<文件名>。
 * 开发：pnpm dev → index.html + src/dev.ts（@xkbot/plugin-sdk/mock 模拟宿主，不进产物）。
 */
export default defineConfig(xkbotPluginPage({
  root: fileURLToPath(new URL(".", import.meta.url)),
  entry: { editor: "src/editor.ts" },
}));
