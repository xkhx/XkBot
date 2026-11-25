import { createQueryClient } from "@/api/queryClient";

/** 应用唯一的 QueryClient（session.ts 登出时清空它） */
export const queryClient = createQueryClient();
