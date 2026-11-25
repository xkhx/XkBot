import { ConfirmHost } from "./Overlay";
import { Toaster } from "./Toast";

/** 全局浮层宿主：通知 + 命令式 confirm()。应用根部渲染一次 */
export function OverlayHost() {
  return (
    <>
      <ConfirmHost />
      <Toaster />
    </>
  );
}
