/** Vite 的 ?inline 导入：CSS 内容作为字符串（插件把它注入 Shadow Root） */
declare module "*.css?inline" {
  const css: string;
  export default css;
}
