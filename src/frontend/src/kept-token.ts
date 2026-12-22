/**
 * Single-use link tokens (check-in and invitation) survive a reload of this tab only.
 * Nothing else may be kept this way: keys, passwords and codes never go to a web storage.
 */
type Name = "mura_checkin" | "mura_invitation";
const VALID = /^[A-Za-z0-9_-]{1,256}$/;

const store = () => {
  try {
    return globalThis.sessionStorage;
  } catch {
    return undefined;
  }
};
/** The token of the address wins over the kept one. */
export function keepToken(name: Name, fromAddress: string): string {
  try {
    if (VALID.test(fromAddress)) {
      store()?.setItem(name, fromAddress);
      return fromAddress;
    }
    const kept = store()?.getItem(name) ?? "";
    return VALID.test(kept) ? kept : "";
  } catch {
    return VALID.test(fromAddress) ? fromAddress : "";
  }
}
export function dropToken(name: Name) {
  try {
    store()?.removeItem(name);
  } catch {
    /* Nothing was kept. */
  }
}
