const ACTIVE_WINDOW_MS = 5 * 60 * 1000;

/** Kept for the mounted cabinet, independently of refresh/loading effects. */
export function createWorkspaceActivity(now = () => performance.now()) {
  let lastInteraction = now();
  return {
    record(event: Pick<Event, "isTrusted">) {
      if (event.isTrusted) lastInteraction = now();
    },
    isRecent() {
      return now() - lastInteraction < ACTIVE_WINDOW_MS;
    },
  };
}

/** Visibility return is a one-off refresh, not renewed user activity. */
export function watchWorkspaceRefresh(
  activity: ReturnType<typeof createWorkspaceActivity>,
  refresh: () => void,
  canRefresh: () => boolean,
) {
  const visibleRefresh = () => {
    if (document.visibilityState === "visible" && canRefresh()) refresh();
  };
  const timer = window.setInterval(() => {
    if (activity.isRecent()) visibleRefresh();
  }, 10_000);
  document.addEventListener("visibilitychange", visibleRefresh);
  return () => {
    window.clearInterval(timer);
    document.removeEventListener("visibilitychange", visibleRefresh);
  };
}
