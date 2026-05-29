import { useEffect, useRef } from "react"

/**
 * 像 [setInterval] 但页面隐藏（切到后台 tab）时自动停止；可见时立即跑一次（追赶最新数据）。
 *
 * 解决：dashboard 多个页面 5–60s 轮询 fetchStatus / fetchAudit / fetchCooldowns 等，
 * 用户切走标签页后还在持续请求，浪费连接池 + 笔记本续航。
 *
 * 行为：
 * - 挂载时立即调一次 [callback]（保持现有"打开页面立刻看到数据"的体验）
 * - 之后每 [interval] ms 调一次
 * - 监听 `visibilitychange`：隐藏时清掉 timer；重新可见时立即调一次再恢复 timer
 *
 * 注意 [callback] 要稳定（用 useCallback / 引用稳定的函数），否则每次渲染都会重置 timer。
 *
 * @param callback 要周期执行的函数；可以 async（不会 await）
 * @param interval 周期毫秒；<=0 时不跑
 */
export function useVisibleInterval(
  callback: () => void | Promise<void>,
  interval: number,
) {
  // 用 ref 持有 callback，避免 callback 引用变化导致 effect 重置 timer
  const cbRef = useRef(callback)
  cbRef.current = callback

  useEffect(() => {
    if (interval <= 0) return
    let timer: ReturnType<typeof setInterval> | null = null

    function start() {
      if (timer != null) return
      // 启动时立即跑一次（页面刚可见时追赶最新数据）
      void cbRef.current()
      timer = setInterval(() => {
        void cbRef.current()
      }, interval)
    }

    function stop() {
      if (timer != null) {
        clearInterval(timer)
        timer = null
      }
    }

    function onVisibility() {
      if (document.hidden) stop()
      else start()
    }

    if (typeof document !== "undefined" && !document.hidden) start()
    document.addEventListener("visibilitychange", onVisibility)
    return () => {
      stop()
      document.removeEventListener("visibilitychange", onVisibility)
    }
  }, [interval])
}
