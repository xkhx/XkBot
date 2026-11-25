import type { UserConfig } from "vite";

export interface XkbotPluginPageOptions {
  /**
   * 入口：字符串（名为 index）、数组（取文件名）或 `{ 名称: 路径 }`。
   * 默认 `{ index: "src/index.ts" }`。名称即产物文件名前缀与 xkbot-web.json 的键。
   */
  entry?: string | string[] | Record<string, string>;
  /** 工程根（默认 process.cwd()，即 web-src/） */
  root?: string;
  /** 输出目录，相对 root；默认 "../src/main/resources/web" */
  outDir?: string;
  /** 文件名带内容 hash（默认 true） */
  hash?: boolean;
  minify?: boolean;
  /** dev server 端口（默认 5174，对应 web-console.dev-overrides） */
  port?: number;
}

/** 插件前端 Vite 预设：library 模式、ESM、文件名带 hash、输出到插件 resources/web/ */
export declare function xkbotPluginPage(opts?: XkbotPluginPageOptions): UserConfig;
export default xkbotPluginPage;
