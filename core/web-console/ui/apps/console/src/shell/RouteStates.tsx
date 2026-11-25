import type { ReactNode } from "react";
import { Link, useMatches, useRouter, type ErrorComponentProps } from "@tanstack/react-router";
import { Button, Card, Empty, Grid, Skeleton, Stack, buttonClass } from "@xkbot/ui";
import { errorMessage, isApiError } from "@/api/client";
import { hasRole, ROLE_LABEL, useRole } from "@/auth/roles";

/** 页面懒加载 / 数据加载中的骨架 */
export function PagePending() {
  return (
    <Stack aria-busy="true" aria-label="加载中">
      <Skeleton width={220} height={30} />
      <Skeleton width="min(520px, 80%)" />
      <Grid cols={4} style={{ marginTop: 12 }}>
        {[0, 1, 2, 3].map((i) => <Card key={i}><Skeleton width={90} /><div style={{ height: 10 }} /><Skeleton width={60} height={26} /></Card>)}
      </Grid>
      <Card><Skeleton width="100%" height={160} /></Card>
    </Stack>
  );
}

/** 路由级错误（页面渲染抛错或 beforeLoad 非 401 失败） */
export function PageError({ error, reset }: ErrorComponentProps) {
  const router = useRouter();
  const offline = isApiError(error) && error.kind === "network";
  return (
    <Empty
      framed
      icon={offline ? "power" : "alert"}
      title={offline ? "无法连接到控制台后端" : "页面出错了"}
      description={<span style={{ overflowWrap: "anywhere" }}>{errorMessage(error)}</span>}
      action={<Button icon="refresh" onPress={() => { reset(); void router.invalidate(); }}>重试</Button>}
    />
  );
}

/** 按路由 staticData.minRole 拦截（服务端同样会返回 403） */
export function RouteGate({ children }: { children: ReactNode }) {
  const matches = useMatches();
  const { role } = useRole();
  let min = undefined as (typeof matches)[number]["staticData"]["minRole"];
  for (const mt of matches) if (mt.staticData?.minRole) min = mt.staticData.minRole;
  if (min && !hasRole(role, min)) {
    return (
      <Empty
        framed
        icon="lock"
        title="权限不足"
        description={`此页面需要「${ROLE_LABEL[min]}」及以上角色，当前账号是「${role ? ROLE_LABEL[role] : "未登录"}」。`}
        action={<Link to="/overview" className={buttonClass()}>回到总览</Link>}
      />
    );
  }
  return <>{children}</>;
}
