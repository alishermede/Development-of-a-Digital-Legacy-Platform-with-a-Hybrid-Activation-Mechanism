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
