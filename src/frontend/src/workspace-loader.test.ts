import { expect, it, vi } from "vitest";
import type { CabinetApi } from "./cabinet-api";
import { loadWorkspace } from "./workspace-loader";

it("refreshes visible history as well as the activation, without any write endpoint", async () => {
  let generation = 1;
  const load = vi.fn(async () => ({
    activation: { state: generation === 1 ? "ACTIVE" : "WAITING_PERIOD" },
  }));
  const request = vi.fn(async () => [
    { type: generation === 1 ? "CHECK_IN_SENT" : "CONFIRMED" },
  ]);
  const client = { load, api: { request } } as unknown as CabinetApi;
  const first = await loadWorkspace(client, true);
  generation++;
  const refreshed = await loadWorkspace(client, true);
  expect(first.events?.[0].type).toBe("CHECK_IN_SENT");
  expect(refreshed.events?.[0].type).toBe("CONFIRMED");
  expect(refreshed.workspace.activation.state).toBe("WAITING_PERIOD");
  expect(request.mock.calls).toEqual([
    ["/activation/history?limit=50"],
    ["/activation/history?limit=50"],
  ]);
});
it("does not fetch history on unrelated screens and does not hide a history failure", async () => {
  const request = vi.fn(async () => {
    throw new Error("offline");
  });
  const client = {
    load: async () => ({}),
    api: { request },
  } as unknown as CabinetApi;
  await loadWorkspace(client, false);
  expect(request).not.toHaveBeenCalled();
  await expect(loadWorkspace(client, true)).rejects.toThrow("offline");
});
