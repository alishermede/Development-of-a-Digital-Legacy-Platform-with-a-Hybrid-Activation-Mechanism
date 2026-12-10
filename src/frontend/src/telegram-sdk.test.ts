import { expect, it, vi } from "vitest";
import { probe, supported } from "./telegram";
import { sdkTelegramApp } from "./telegram-sdk";

it("probes the SDK promise API without the external WebApp script", async () => {
  let value: string | null = null;
  const storage = {
    setItem: vi.fn(async (_key: string, v: string) => {
      value = v;
    }),
    getItem: vi.fn(async () => ({ value })),
    deleteItem: vi.fn(async () => {
      value = null;
    }),
  };
  const app = sdkTelegramApp("ios", "9.1", "", storage);
  expect(supported(app)).toBe(true);
  await probe(app, "harmless-marker");
  expect(storage.deleteItem).toHaveBeenCalledWith("mura_probe");
  expect(value).toBe(null);
  expect(supported(sdkTelegramApp("android", "8.9", "", storage))).toBe(false);
});

it("reports SDK write failures and still attempts cleanup", async () => {
  const storage = {
    setItem: vi.fn(async () => {
      throw Error("native error");
    }),
    getItem: vi.fn(async () => ({ value: null })),
    deleteItem: vi.fn(async () => {}),
  };
  await expect(
    probe(sdkTelegramApp("android", "9.0", "", storage), "marker"),
  ).rejects.toThrow("Ошибка");
  expect(storage.deleteItem).toHaveBeenCalledWith("mura_probe");
});
