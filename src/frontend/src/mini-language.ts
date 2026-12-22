export type Language = "ru" | "kk";
const STORED = "mura_language";
type Store = Pick<Storage, "getItem" | "setItem" | "removeItem">;

/** `language_code` of the Telegram user. It only chooses the interface text, so it needs no verification. */
export function telegramLanguage(initData: string): Language {
  try {
    const user = JSON.parse(new URLSearchParams(initData).get("user") ?? "{}");
    return /^kk\b/i.test(String(user?.language_code)) ? "kk" : "ru";
  } catch {
    return "ru";
  }
}

/** The language chosen by hand, then the language of Telegram, then Russian. */
export function startLanguage(initData: string, store?: Store): Language {
  let chosen: string | null | undefined;
  try {
    chosen = store?.getItem(STORED);
  } catch {
    /* A browser may refuse the storage. */
  }
  return chosen === "ru" || chosen === "kk"
    ? chosen
    : telegramLanguage(initData);
}

export function rememberLanguage(language: string, store?: Store) {
  try {
    store?.setItem(STORED, language);
  } catch {
    /* The choice then lasts until the page is closed. */
  }
}
