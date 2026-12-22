import { MockServer } from "../dev/mock-server.mjs";
import { OwnerApi } from "./owner-api";

/** Runs before or after the fixture handles a request; a returned response or an error replaces the answer. */
export type Hook = (
  path: string,
  method: string,
  when: "before" | "after",
) => Response | void | Promise<Response | void>;

/** Tests only: a browser session (cookie jar) on the local contract fixture. */
export function testBrowser(mock: MockServer) {
  const jar = new Map<string, string>();
  const cookies = () => [...jar].map(([k, v]) => `${k}=${v}`).join("; ");
  const browser = {
    hook: undefined as Hook | undefined,
    /** Another tab: the same cookies, its own memory. */
    tab: () => new OwnerApi(transport, cookies),
  };
  const transport: typeof fetch = async (input, init = {}) => {
    init.signal?.throwIfAborted();
    const path = String(input).replace("/api/v1", "");
    const method = init.method || "GET";
    const early = await browser.hook?.(path, method, "before");
    if (early) return early;
    init.signal?.throwIfAborted();
    const headers = new Headers(init.headers);
    headers.set("Cookie", cookies());
    const response = await mock.fetch(input, { ...init, headers });
    for (const cookie of response.headers.getSetCookie()) {
      const [k, ...v] = cookie.split(";")[0].split("=");
      jar.set(k, v.join("="));
    }
    return (await browser.hook?.(path, method, "after")) || response;
  };
  return browser;
}

/** Tests only: localStorage of one browser. */
export function testStorage() {
  const values = new Map<string, string>();
  return {
    values,
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => void values.set(key, value),
    removeItem: (key: string) => void values.delete(key),
  };
}
