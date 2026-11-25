import { createContext, useContext } from "react";
import type { Role } from "@/api/types";
import type { SourceStatus } from "./useSchemaData";

export interface SchemaRenderCtx {
  pluginId: string;
  role: Role | null;
  data: Record<string, unknown>;
  status: Record<string, SourceStatus>;
  /** 页面 URL 查询参数（{query.x} 模板） */
  query: Record<string, string>;
  updateQuery?: (patch: Record<string, string | undefined>) => void;
  params?: Record<string, unknown>;
  openOverlay?: (target: string, params?: Record<string, unknown>) => void;
  closeOverlay?: () => void;
  refresh: (names?: string[]) => Promise<void>;
  /** 小组件里渲染（表格、日志行数收紧） */
  compact?: boolean;
}

export const SchemaCtx = createContext<SchemaRenderCtx | null>(null);

/** 节点所在的卡片：flush = 卡片无内边距（只含表格）；padded = 普通卡片；false = 不在卡片内 */
export type InCard = "flush" | "padded" | false;
export const InCardCtx = createContext<InCard>(false);
export const useInCard = () => useContext(InCardCtx);

export function useSchemaCtx(): SchemaRenderCtx {
  const c = useContext(SchemaCtx);
  if (!c) throw new Error("SchemaCtx 缺失：节点必须在 <SchemaView> 内渲染");
  return c;
}
