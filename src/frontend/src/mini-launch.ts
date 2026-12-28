/**
 * The button of a key-check message opens /mini?key-check=1 (FR-TRU-07). The parameter is
 * removed from the address, so a reload does not run the check again.
 */
export function keyCheckFromUrl(href: string): {
  keyCheck: boolean;
  cleanUrl: string;
} {
  const url = new URL(href);
  const values = url.searchParams.getAll("key-check");
  url.searchParams.delete("key-check");
  return {
    keyCheck: values.length === 1 && values[0] === "1",
    cleanUrl: url.pathname + url.search + url.hash,
  };
}
/** Invitation is navigation data; the backend still validates token and Telegram identity. */
export function invitationFromUrl(href: string): {
  token: string;
  cleanUrl: string;
} {
  const url = new URL(href);
  const values = url.searchParams.getAll("invitation");
  url.searchParams.delete("invitation");
  const value = values.length === 1 ? values[0] : "";
  return {
    token: /^[A-Za-z0-9_-]{1,256}$/.test(value) ? value : "",
    cleanUrl: url.pathname + url.search + url.hash,
  };
}
