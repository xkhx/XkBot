import type { Config } from "@react-router/dev/config"

export default {
  // SPA 模式：构建输出纯静态资源（HTML/JS/CSS），由 Ktor staticResources 直接 serve
  ssr: false,
  // build/ 是中间目录，最终由 build 脚本把 build/client/ 拷到 src/main/resources/web/
  buildDirectory: "build",
} satisfies Config
