import { Outlet, useRouter, type NavigateOptions, type ToOptions } from "@tanstack/react-router";
import { RouterProvider as AriaRouterProvider } from "react-aria-components";
import { OverlayHost } from "@xkbot/ui";

declare module "react-aria-components" {
  interface RouterConfig {
    href: ToOptions["to"] | string;
    routerOptions: Omit<NavigateOptions, keyof ToOptions>;
  }
}

/** 根布局：把 React Aria 的链接（Tabs href、MenuItem href）接到 TanStack Router；渲染全局浮层 */
export function RootLayout() {
  const router = useRouter();
  return (
    <AriaRouterProvider
      navigate={(to, options) => void router.navigate({ ...options, to: to as string })}
      useHref={(to) => router.buildLocation({ to: to as string }).href}
    >
      <Outlet />
      <OverlayHost />
    </AriaRouterProvider>
  );
}
