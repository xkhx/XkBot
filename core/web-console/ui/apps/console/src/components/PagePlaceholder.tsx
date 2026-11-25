import type { ReactNode } from "react";
import { Badge, Callout, Card, Grid, PageHeader, type IconName } from "@xkbot/ui";

export interface PagePlaceholderProps {
  title: string;
  description?: ReactNode;
  /** 页面将要实现的内容（来自 DESIGN §2） */
  features: string[];
  /** 对接的后端接口（★ = 契约新增） */
  endpoints: string[];
  icon?: IconName;
  /** 页头下方额外内容（例如子路由标签页） */
  children?: ReactNode;
}

/** 占位页：标明待实现内容与接口。页面实现后删除对它的引用即可 */
export function PagePlaceholder({ title, description, features, endpoints, children }: PagePlaceholderProps) {
  return (
    <>
      <PageHeader title={title} description={description} meta={<Badge outline>占位页</Badge>} />
      {children}
      <Callout tone="info" title="此页面待实现。" style={{ marginBottom: "var(--gap)" }}>
        外壳、路由、数据层与组件已就绪；页面内容在 P3 / P5 填充。
      </Callout>
      <Grid cols="main">
        <Card title="将要展示" icon="list">
          <ul style={{ margin: 0, paddingLeft: 18, color: "var(--text-2)", fontSize: "var(--fs-sm)", display: "grid", gap: 4 }}>
            {features.map((f) => <li key={f}>{f}</li>)}
          </ul>
        </Card>
        <Card title="对接接口" icon="link">
          <div style={{ display: "flex", flexDirection: "column", gap: 6 }}>
            {endpoints.map((e) => <code key={e} style={{ fontSize: 12, color: e.includes("★") ? "var(--plugin)" : "var(--text-2)", overflowWrap: "anywhere" }}>{e}</code>)}
          </div>
        </Card>
      </Grid>
    </>
  );
}
