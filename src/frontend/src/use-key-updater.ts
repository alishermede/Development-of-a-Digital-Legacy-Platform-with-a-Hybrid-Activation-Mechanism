import {
  useCallback,
  useEffect,
  useRef,
  useState,
  useSyncExternalStore,
} from "react";
import type { CabinetApi } from "./cabinet-api";
import { KeyUpdater, mountKeyUpdater, type KeyUpdateState } from "./key-update";
import type { UnlockedOwner } from "./owner-api";

const idle: KeyUpdateState = { phase: "idle" };

/** One updater for the mounted cabinet, independent of pages, refreshes and renders. */
export function useKeyUpdater(
  client: CabinetApi,
  owner: UnlockedOwner,
  onFinished: () => void,
) {
  const finished = useRef(onFinished);
  finished.current = onFinished;
  const [updater, setUpdater] = useState<KeyUpdater>();
  useEffect(
    () =>
      mountKeyUpdater(
        () => new KeyUpdater(client, owner, () => finished.current()),
        setUpdater,
      ),
    [client, owner],
  );
  const subscribe = useCallback(
    (listener: () => void) => updater?.subscribe(listener) ?? (() => {}),
    [updater],
  );
  const state = useSyncExternalStore(
    subscribe,
    () => updater?.getState() ?? idle,
  );
  const updating = useSyncExternalStore(
    subscribe,
    () => updater?.isRunning() ?? false,
  );
  return { updater, state, updating };
}
