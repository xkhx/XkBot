import { act, render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { activeTickerCount, useNow } from "./now";

function Clock({ id }: { id: string }) {
  const now = useNow(1000);
  return <span data-testid={id}>{now}</span>;
}

describe("useNow 共享 ticker", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("多个订阅者共用一个定时器，全部卸载后清除", () => {
    const setIntervalSpy = vi.spyOn(globalThis, "setInterval");
    const { getByTestId, unmount } = render(<>{["a", "b", "c", "d"].map((id) => <Clock key={id} id={id} />)}</>);
    expect(activeTickerCount()).toBe(1);
    expect(setIntervalSpy).toHaveBeenCalledTimes(1);

    const before = Number(getByTestId("a").textContent);
    act(() => { vi.advanceTimersByTime(1000); });
    const after = Number(getByTestId("a").textContent);
    expect(after).toBeGreaterThan(before);
    // 所有订阅者拿到同一个时间
    expect(getByTestId("d").textContent).toBe(getByTestId("a").textContent);

    unmount();
    expect(activeTickerCount()).toBe(0);
    setIntervalSpy.mockRestore();
  });

  it("单一订阅者重渲染时不重新订阅，也不会无限渲染（Date.now 持续变化）", () => {
    // 回归：subscribe 引用不稳定时，每次渲染退订→ticker 被删→重订阅写入新 Date.now()→快照变化→再渲染，
    // 真实时钟下触发 "Maximum update depth exceeded"。假定时器冻结 Date.now，所以这里让它每次调用都前进。
    let t = 1_000_000;
    const nowSpy = vi.spyOn(Date, "now").mockImplementation(() => (t += 7));
    const setIntervalSpy = vi.spyOn(globalThis, "setInterval");
    let renders = 0;
    function Solo({ tick }: { tick: number }) {
      renders++;
      const now = useNow(1000);
      return <span data-testid="solo" data-tick={tick}>{now}</span>;
    }
    const { rerender, unmount } = render(<Solo tick={0} />);
    for (let i = 1; i <= 5; i++) rerender(<Solo tick={i} />);
    expect(setIntervalSpy).toHaveBeenCalledTimes(1);
    expect(renders).toBeLessThan(20);
    unmount();
    expect(activeTickerCount()).toBe(0);
    setIntervalSpy.mockRestore();
    nowSpy.mockRestore();
  });
});