/**
 * Until when the last SMS code can be entered (the server's real-clock time). It is not a secret:
 * the code and the number are never kept. The tab remembers it over other sections and a reload.
 */
const KEY = "mura_phone_code";

export function rememberPhoneCode(ownerId: string, expiresAt: string) {
  try {
    sessionStorage.setItem(KEY, JSON.stringify({ ownerId, expiresAt }));
  } catch {
    /* Then the field lives as long as the page. */
  }
}
export function forgetPhoneCode() {
  try {
    sessionStorage.removeItem(KEY);
  } catch {
    /* Nothing was kept. */
  }
}
export function phoneCodePending(ownerId: string, now = Date.now()): boolean {
  try {
    const kept = JSON.parse(sessionStorage.getItem(KEY) ?? "null");
    return kept?.ownerId === ownerId && Date.parse(kept.expiresAt) > now;
  } catch {
    return false;
  }
}
