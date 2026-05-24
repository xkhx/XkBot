import { reactRouter } from "@react-router/dev/vite"
import tailwindcss from "@tailwindcss/vite"
import { defineConfig } from "vite"
import tsconfigPaths from "vite-tsconfig-paths"

export default defineConfig({
  plugins: [tailwindcss(), reactRouter(), tsconfigPaths()],
  // build 输出由 react-router.config.ts 的 buildDirectory 控制
  // 之后由 scripts/copy-to-resources.mjs 拷到 ../src/main/resources/web/
  server: {
    proxy: {
      "/api": "http://localhost:8090",
      "/ws": {
        target: "ws://localhost:8090",
        ws: true,
      },
    },
  },
})
