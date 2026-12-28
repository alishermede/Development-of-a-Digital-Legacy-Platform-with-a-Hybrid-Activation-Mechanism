/**
 * The storages of the browser, or undefined. A browser that refuses site data throws already
 * when the property is read, so no other file reads `localStorage` or `sessionStorage` itself.
 */
function read(name: "localStorage" | "sessionStorage"): Storage | undefined {
  try {
    return globalThis[name];
  } catch {
    return undefined;
  }
}
export const localStore = () => read("localStorage");
export const sessionStore = () => read("sessionStorage");
