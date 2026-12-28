// Looks at a stand from outside, as an owner's browser would, and tells the operator in Telegram when it stops
// answering and when it answers again. Run by .github/workflows/outside-check.yml. The logs there are public, so
// nothing here prints the address, the token or the chat.
import { readFileSync, writeFileSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";
import { pathToFileURL } from "node:url";

/**
 * The backend, a step of the login, the cabinet, and the page of the check-in link. Health answers without the
 * database; the first step of the login reads it. The address of this account does not exist.
 */
const LOGIN = "/api/v1/auth/prelogin";
const PAGES = ["/api/v1/health", LOGIN, "/", "/checkin"];

async function problem(base, path, timeout) {
  let response, text;
  try {
    response = await fetch(new URL(path, base), {
      signal: AbortSignal.timeout(timeout),
      redirect: "error",
      ...(path === LOGIN && {
        method: "POST",
        headers: { "Content-Type": "application/json", Origin: new URL(base).origin },
        body: JSON.stringify({ email: "outside-check@mura.invalid" }),
      }),
    });
    text = await response.text();
  } catch {
    return `${path}: no answer`;
  }
  if (response.status !== 200) return `${path}: ${response.status}`;
  if (path === "/api/v1/health" && !/"status"\s*:\s*"UP"/.test(text)) return `${path}: not UP`;
}

/** The pages that fail in every attempt. A short break of the network is not an outage. */
export async function check(base, { attempts = 3, pause = 20_000, timeout = 10_000 } = {}) {
  let failing = PAGES;
  let problems = [];
  for (let attempt = 0; attempt < attempts && failing.length; attempt++) {
    if (attempt) await sleep(pause);
    const found = await Promise.all(failing.map(async (path) => [path, await problem(base, path, timeout)]));
    const bad = found.filter(([, text]) => text);
    failing = bad.map(([path]) => path);
    problems = bad.map(([, text]) => text);
  }
  return problems;
}

/** Sends one message when the state changes. Returns whether the stand is down. */
export async function watch({ problems, wasDown, send }) {
  const down = problems.length > 0;
  if (down === wasDown) return down;
  const text = down
    ? `MURA cannot be reached from outside.\n${problems.join("\n")}\nOwners cannot answer or cancel until it is back.`
    : "MURA answers again.";
  if (!(await send(text))) throw new Error("Telegram did not take the message to the operator");
  return down;
}

async function telegram(token, chat, text) {
  try {
    const response = await fetch(`https://api.telegram.org/bot${token}/sendMessage`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ chat_id: chat, text }),
      signal: AbortSignal.timeout(10_000),
    });
    return response.ok;
  } catch {
    return false;
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  const { STAND_URL, OPERATOR_BOT_TOKEN, OPERATOR_CHAT_ID, STATE_FILE = "stand-state" } = process.env;
  if (!STAND_URL || !OPERATOR_BOT_TOKEN || !OPERATOR_CHAT_ID)
    throw new Error("STAND_URL, OPERATOR_BOT_TOKEN and OPERATOR_CHAT_ID must be set");
  let state = "up";
  try {
    state = readFileSync(STATE_FILE, "utf8").trim();
  } catch {
    // The first run: nothing is known yet.
  }
  const problems = await check(STAND_URL);
  const wasDown = state === "down";
  const down = await watch({ problems, wasDown, send: (text) => telegram(OPERATOR_BOT_TOKEN, OPERATOR_CHAT_ID, text) });
  // Only after the message: a message that failed is sent again by the next run.
  writeFileSync(STATE_FILE, down ? "down" : "up");
  console.log(down ? problems.join("\n") : "The stand answers.");
  // A new outage fails the run, so GitHub sends an email too: Telegram itself may be what is broken.
  if (down && !wasDown) process.exitCode = 1;
}
