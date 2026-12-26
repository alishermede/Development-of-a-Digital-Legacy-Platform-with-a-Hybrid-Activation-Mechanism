// One run in a browser: contexts of the devices, a log of every /api/ call, and the directory runs/<name>-<time>.
import { randomInt } from "node:crypto";
import { appendFileSync, mkdirSync } from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { Owner } from "./owner.mjs";
import { Person } from "./person.mjs";
import { tg } from "./stand.mjs";

export const E2E = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const { chromium } = createRequire(path.join(E2E, "../docker/package.json"))("playwright-core");

/**
 * Runs a scenario in the installed Chrome. It fails on an exception, on a script or console error of a page, on a
 * broken call and on an answer 5xx. After a failure the directory has a screenshot of every open page.
 */
export async function withRun(name, body) {
  const run = new Run(name);
  run.browser = await chromium.launch({ channel: "chrome", headless: process.env.E2E_HEADED !== "1" });
  try {
    await body(run);
    const problems = run.problems();
    if (problems.length) throw new Error("Problems in the pages:\n" + problems.join("\n"));
    run.log(`OK ${name}: ${run.calls.length} API calls`);
  } catch (error) {
    let number = 0;
    for (const page of run.browser.contexts().flatMap((context) => context.pages()))
      await page.screenshot({ path: path.join(run.dir, `failure-${++number}.png`), fullPage: true }).catch(() => {});
    run.log(`FAILED ${name}: ${error.stack}`);
    run.log("last calls:\n" + run.calls.slice(-12).map((call) => "  " + describe(call)).join("\n"));
    throw error;
  } finally {
    await run.browser.close();
  }
}

const describe = (call) => `${call.who} ${call.method} ${call.path} ${call.status} ${call.code ?? ""}`;

class Run {
  calls = [];
  errors = [];
  started = Date.now();
  /** Set to a function (who, context) to see every new context, for example to record its traffic. */
  onContext = () => {};

  constructor(name) {
    this.dir = path.join(E2E, "runs", `${name}-${new Date().toISOString().replace(/[:.]/g, "-")}`);
    mkdirSync(this.dir, { recursive: true });
  }

  log(...parts) {
    const seconds = ((Date.now() - this.started) / 1000).toFixed(1).padStart(6);
    const line = `[${seconds}s] ${parts.join(" ")}`;
    console.log(line);
    appendFileSync(path.join(this.dir, "run.log"), line + "\n");
  }

  owner(options) {
    return new Owner(this, options);
  }

  /** A fake Telegram user with a phone number and a device of their own. */
  async person(firstName) {
    return new Person(this, await tg("POST", "/users", { firstName }));
  }

  /** A browser profile of one device, with its own client address, as behind a tunnel. */
  async context(who, options = {}) {
    const context = await this.browser.newContext({
      ignoreHTTPSErrors: true,
      locale: "ru-RU",
      timezoneId: "Asia/Almaty",
      acceptDownloads: true,
      extraHTTPHeaders: { "X-Forwarded-For": `198.18.${randomInt(256)}.${randomInt(1, 255)}` },
      ...options,
    });
    context.setDefaultTimeout(20_000);
    // The question before leaving a page with an unsaved key or a changed form.
    context.on("dialog", (dialog) => void dialog.accept());
    context.on("response", async (response) => {
      const url = new URL(response.url());
      if (!url.pathname.startsWith("/api/")) return;
      const call = { who, method: response.request().method(), path: url.pathname, status: response.status() };
      this.calls.push(call);
      if (call.status >= 400) call.code = (await response.json().catch(() => ({}))).code;
    });
    context.on("requestfailed", (request) => {
      const url = new URL(request.url());
      if (!url.pathname.startsWith("/api/")) return;
      const code = request.failure()?.errorText;
      this.calls.push({ who, method: request.method(), path: url.pathname, status: 0, code });
    });
    context.on("console", (message) => {
      // Chrome reports every 4xx answer this way; the calls are judged separately.
      if (message.type() !== "error" || message.text().includes("Failed to load resource")) return;
      this.errors.push(`${who} console: ${message.text().split("\n")[0]}`);
    });
    context.on("weberror", (event) => this.errors.push(`${who} script: ${event.error()}`));
    this.onContext(who, context);
    return context;
  }

  problems() {
    const broken = this.calls.filter((call) => call.status === 0 || call.status >= 500);
    return [...this.errors, ...broken.map(describe)];
  }
}
