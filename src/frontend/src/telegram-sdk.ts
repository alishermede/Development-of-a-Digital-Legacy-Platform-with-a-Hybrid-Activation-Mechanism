import type { Store, TelegramApp } from "./telegram";

/** Promise-based SDK methods; injected so the callback boundary can be tested. */
export interface SdkStorage {
  setItem(key: string, value: string): Promise<void>;
  getItem(
    key: string,
  ): Promise<{ value?: string | null; canRestore?: boolean }>;
  deleteItem(key: string): Promise<void>;
}

export function sdkStorageAdapter(storage: SdkStorage): Store {
  return {
    setItem: (key, value, cb) => {
      void storage.setItem(key, value).then(
        () => cb(null, true),
        () => cb("storage error"),
      );
    },
    getItem: (key, cb) => {
      void storage.getItem(key).then(
        (result) => cb(null, result.value),
        () => cb("storage error"),
      );
    },
    removeItem: (key, cb) => {
      void storage.deleteItem(key).then(
        () => cb(null, true),
        () => cb("storage error"),
      );
    },
  };
}

export function sdkTelegramApp(
  platform: string,
  version: string,
  initData: string,
  storage?: SdkStorage,
): TelegramApp {
  return {
    platform,
    initData,
    ready() {},
    expand() {},
    isVersionAtLeast: (minimum) => {
      const [major, minor = 0] = version.split(".").map(Number);
      const [minMajor, minMinor = 0] = minimum.split(".").map(Number);
      return major > minMajor || (major === minMajor && minor >= minMinor);
    },
    SecureStorage: storage ? sdkStorageAdapter(storage) : undefined,
  };
}
