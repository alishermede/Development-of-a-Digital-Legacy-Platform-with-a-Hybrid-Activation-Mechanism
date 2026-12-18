import { it, expect } from "vitest";
import { MiniApi, MiniClient, MiniKeyStore, miniMessage } from "./mini-api";
import type { SdkStorage } from "./telegram-sdk";

it.each(["STORAGE_UNAVAILABLE", "STORAGE_TIMEOUT"])(
  "does not register a key after %s",
  async (reason) => {
    const requests: string[] = [];
    const api = new MiniApi("synthetic", async (url) => {
      const path = String(url);
      requests.push(path);
      if (path.endsWith("/me"))
        return Response.json({ keyStatus: "NONE", roles: [] });
      if (path.endsWith("/invitations/token"))
        return Response.json({
          phoneVerified: true,
          roles: ["TRUSTED_PERSON"],
          ownerName: "Test",
        });
      throw new Error("Unexpected write");
    });
    const storage: SdkStorage = {
      async getItem() {
        throw new Error(reason);
      },
      async setItem() {
        throw new Error("Unexpected write");
      },
      async deleteItem() {
        throw new Error("Unexpected removal");
      },
    };
    const client = new MiniClient(api, new MiniKeyStore(storage));
    await expect(client.accept("token", true, "ru")).rejects.toThrow(reason);
    expect(requests.some((p) => p.endsWith("/accept"))).toBe(false);
    expect(miniMessage(new Error(reason))).toContain("Хранилище ключей");
  },
);

it.each(["TimeoutError", "AbortError"])(
  "does not retry an ambiguous write after %s",
  async (name) => {
    let count = 0;
    const api = new MiniApi("synthetic", async () => {
      count++;
      const error = new Error("private internal details");
      error.name = name;
      throw error;
    });
    await expect(api.withdraw("owner", "episode")).rejects.toThrow();
    expect(count).toBe(1);
    const error = new Error("private internal details");
    error.name = name;
    expect(miniMessage(error)).toContain("не повторяется автоматически");
    expect(miniMessage(error)).not.toContain("private");
  },
);

it("does not expose arbitrary storage or transport error text", () => {
  expect(miniMessage(new Error("secret launch data"))).not.toContain(
    "secret launch data",
  );
});
