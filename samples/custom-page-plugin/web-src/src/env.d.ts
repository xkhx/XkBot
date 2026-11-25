/** Vite 的 ?inline 导入：CSS 内容作为字符串（注入 Shadow Root） */
declare module "*.css?inline" {
  const css: string;
  export default css;
}
