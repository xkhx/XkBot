import { createQueryClient } from "@/api/queryClient";

/**
 * 应用唯一的 QueryClient 单例（session.ts 登出时清空它）。
 *
 * 与 `@/api/queryClient` 分工：那边是工厂 + 重试 / meta 约定（可在测试中独立创建），
 * 这里只持有运行期实例，供 main.tsx / router / session 共享，测试可整体 mock 本模块。
 */
export const queryClient = createQueryClient();
