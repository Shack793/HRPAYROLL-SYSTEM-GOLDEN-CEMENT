import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { EVERYTHING, liveRefresher } from "./live-refresh";

type Call = [{ predicate: (q: { queryKey: unknown[] }) => boolean; refetchType: string }, { cancelRefetch: boolean }];

function fakeClient() {
  const calls: Call[] = [];
  return { calls, client: { invalidateQueries: (f: unknown, o: unknown) => { calls.push([f, o] as Call); return Promise.resolve(); } } };
}
const matches = (call: Call, key: string) => call[0].predicate({ queryKey: [key] });

describe("live refreshes", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("refreshes a burst of events once, without cancelling requests already on their way", () => {
    const { calls, client } = fakeClient();
    const live = liveRefresher(client as never, { hidden: () => false });
    for (let i = 0; i < 25; i++) live.refresh(EVERYTHING);
    live.refresh("/api/v1/sales");
    expect(calls).toHaveLength(0);
    vi.advanceTimersByTime(800);
    expect(calls).toHaveLength(1);
    expect(calls[0][0].refetchType).toBe("active");
    expect(calls[0][1].cancelRefetch).toBe(false);
    expect(matches(calls[0], "/api/v1/billing/items/summary")).toBe(true);
    expect(matches(calls[0], "/api/v1/command-centre")).toBe(false);
  });

  it("refreshes only what the burst touched", () => {
    const { calls, client } = fakeClient();
    const live = liveRefresher(client as never, { hidden: () => false });
    live.refresh("/api/v1/sales");
    live.refresh("/api/v1/operations");
    vi.advanceTimersByTime(800);
    expect(matches(calls[0], "/api/v1/sales/counts")).toBe(true);
    expect(matches(calls[0], "/api/v1/operations/loading-bay")).toBe(true);
    expect(matches(calls[0], "/api/v1/reports/trial-balance")).toBe(false);
    expect(calls[0][0].predicate({ queryKey: [["not", "a", "path"]] })).toBe(false);
  });

  it("a later burst refreshes again", () => {
    const { calls, client } = fakeClient();
    const live = liveRefresher(client as never, { hidden: () => false });
    live.refresh(EVERYTHING);
    vi.advanceTimersByTime(800);
    live.refresh(EVERYTHING);
    vi.advanceTimersByTime(800);
    expect(calls).toHaveLength(2);
  });

  it("a tab in the background only marks its data out of date", () => {
    const { calls, client } = fakeClient();
    const live = liveRefresher(client as never, { hidden: () => true });
    live.refresh(EVERYTHING);
    vi.advanceTimersByTime(800);
    expect(calls[0][0].refetchType).toBe("none");
  });

  it("stops when the page closes", () => {
    const { calls, client } = fakeClient();
    const live = liveRefresher(client as never, { hidden: () => false });
    live.refresh(EVERYTHING);
    live.cancel();
    vi.advanceTimersByTime(2_000);
    expect(calls).toHaveLength(0);
  });
});
