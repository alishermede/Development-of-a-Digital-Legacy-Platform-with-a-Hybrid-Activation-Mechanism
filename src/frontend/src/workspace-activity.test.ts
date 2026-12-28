import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { createWorkspaceActivity, watchWorkspaceRefresh } from "./workspace-activity";

let page: EventTarget & { visibilityState: string };
beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(0);
  page = Object.assign(new EventTarget(), { visibilityState: "visible" });
  vi.stubGlobal("document", page);
  vi.stubGlobal("window", globalThis);
});
afterEach(() => {
  vi.clearAllTimers();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

it("stops polling at five minutes despite successful periodic refreshes", () => {
  const activity = createWorkspaceActivity(() => Date.now());
  const refresh = vi.fn();
  const stop = watchWorkspaceRefresh(activity, refresh, () => true);
  vi.advanceTimersByTime(290_000);
  expect(refresh).toHaveBeenCalledTimes(29);
  vi.advanceTimersByTime(60_000);
  expect(refresh).toHaveBeenCalledTimes(29);
  activity.record({ isTrusted: false });
  vi.advanceTimersByTime(10_000);
  expect(refresh).toHaveBeenCalledTimes(29);
  activity.record({ isTrusted: true });
  vi.advanceTimersByTime(10_000);
  expect(refresh).toHaveBeenCalledTimes(30);
  stop();
});

it("retains idle time across loading-effect restarts and allows one refresh on return", () => {
  const activity = createWorkspaceActivity(() => Date.now());
  const refresh = vi.fn();
  let stop = watchWorkspaceRefresh(activity, refresh, () => true);
  vi.advanceTimersByTime(290_000);
  stop();
  refresh.mockClear();
  stop = watchWorkspaceRefresh(activity, refresh, () => true);
  vi.advanceTimersByTime(20_000);
  expect(refresh).not.toHaveBeenCalled();
  page.visibilityState = "hidden";
  page.dispatchEvent(new Event("visibilitychange"));
  expect(refresh).not.toHaveBeenCalled();
  page.visibilityState = "visible";
  page.dispatchEvent(new Event("visibilitychange"));
  expect(refresh).toHaveBeenCalledTimes(1);
  vi.advanceTimersByTime(30_000);
  expect(refresh).toHaveBeenCalledTimes(1);
  stop();
  page.dispatchEvent(new Event("visibilitychange"));
  vi.advanceTimersByTime(10_000);
  expect(refresh).toHaveBeenCalledTimes(1);
});

it("does not poll while hidden or busy", () => {
  const activity = createWorkspaceActivity(() => Date.now());
  const refresh = vi.fn();
  let busy = true;
  const stop = watchWorkspaceRefresh(activity, refresh, () => !busy);
  vi.advanceTimersByTime(10_000);
  expect(refresh).not.toHaveBeenCalled();
  busy = false;
  page.visibilityState = "hidden";
  vi.advanceTimersByTime(10_000);
  expect(refresh).not.toHaveBeenCalled();
  page.visibilityState = "visible";
  vi.advanceTimersByTime(10_000);
  expect(refresh).toHaveBeenCalledTimes(1);
  stop();
});
