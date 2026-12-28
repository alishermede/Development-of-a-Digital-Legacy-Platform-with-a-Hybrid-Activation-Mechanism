// The addresses of the stand, waiting, and the two services a test reads: Mailpit and the fake Telegram.
export const PROJECT = "mura-e2e-repo";
export const WEB = "https://127.0.0.1:18188";
export const MAILPIT = "http://127.0.0.1:18125";
const TELEGRAM = "http://127.0.0.1:18190";

export const sleep = (ms) => new Promise((done) => setTimeout(done, ms));

/** Repeats a probe until it returns something true. */
export async function until(what, probe, { timeout = 20_000, every = 200 } = {}) {
  const end = Date.now() + timeout;
  for (;;) {
    const value = await probe();
    if (value) return value;
    if (Date.now() > end) throw new Error(`Timed out: ${what}`);
    await sleep(every);
  }
}

async function json(url, options) {
  const response = await fetch(url, options);
  const text = await response.text();
  if (!response.ok) throw new Error(`${options?.method ?? "GET"} ${url}: ${response.status} ${text}`);
  return JSON.parse(text);
}

/** The control API of the fake Telegram (telegram/server.mjs). */
export const tg = (method, path, body) =>
  json(TELEGRAM + path, {
    method,
    headers: { "Content-Type": "application/json" },
    body: body && JSON.stringify(body),
  });

/** The first email to an address whose text matches. Every owner has an address of their own. */
export function mailTo(address, pattern) {
  return until(`an email to ${address}`, async () => {
    const found = await json(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:"${address}"`)}`);
    for (const { ID } of found.messages) {
      const message = await json(`${MAILPIT}/api/v1/message/${ID}`);
      if (pattern.test(message.Text)) return message;
    }
  });
}

/** Every email of the stand as it was sent, with its headers. */
export async function allMail() {
  const { messages, total } = await json(`${MAILPIT}/api/v1/messages?limit=500`);
  if (messages.length !== total) throw new Error(`Mailpit has ${total} emails, only ${messages.length} were listed`);
  return Promise.all(
    messages.map(async ({ ID }) => {
      const response = await fetch(`${MAILPIT}/api/v1/message/${ID}/raw`);
      if (!response.ok) throw new Error(`Email ${ID}: ${response.status}`);
      return Buffer.from(await response.arrayBuffer());
    }),
  );
}

export const button = (scope, name) => scope.getByRole("button", { name, exact: true });

/** Clicks and waits for a text. An error message of the page in the meantime fails at once with its words. */
export async function expectAfter(page, action, text, timeout = 30_000) {
  // A message of an earlier action must not count as the result of this one.
  const old = page.locator("button[aria-label='Закрыть сообщение']:visible").and(page.locator(":not(.key-update *)"));
  while (await old.count()) await old.first().click({ timeout: 1000 }).catch(() => {});
  await action();
  await until(`"${text}" on the page`, async () => {
    if (await page.getByText(text).first().isVisible()) return true;
    await refuseOnAlert(page, `waiting for "${text}"`);
  }, { timeout });
}

/** Throws the words of a visible error message, if there is one. */
export async function refuseOnAlert(scope, what) {
  const alert = scope.locator('[role="alert"]:visible').first();
  if (await alert.count()) throw new Error(`Refused, ${what}: ${await alert.innerText()}`);
}
