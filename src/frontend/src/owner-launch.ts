export function confirmationFromFragment(hash: string) {
  const values = new URLSearchParams(hash.replace(/^#/, "")).getAll(
    "confirm-email",
  );
  return values.length === 1 && /^[A-Za-z0-9_-]{1,256}$/.test(values[0])
    ? values[0]
    : "";
}
