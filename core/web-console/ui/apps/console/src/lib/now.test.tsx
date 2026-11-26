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
});