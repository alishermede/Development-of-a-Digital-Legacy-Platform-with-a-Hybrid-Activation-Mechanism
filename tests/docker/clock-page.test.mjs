// The page /clock (deploy/web/clock) with stubbed answers of the backend, in the Chrome of this machine:
//   node --test tests/docker/clock-page.test.mjs   (after npm ci --prefix tests/docker)
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { after, before, test } from "node:test";
import { chromium } from "playwright-core";

const FILES = new URL("../../deploy/web/clock/", import.meta.url);
const TYPES = { html: "text/html", js: "text/javascript", css: "text/css" };
const EVENT = { type: "REPEATED_CHECK_IN", at: "2026-12-24T10:00:00Z" };
let browser;

before(async () => { browser = await chromium.launch({ channel: "chrome" }); });
after(async () => { await browser?.close(); });

/** Opens the page; `answers` maps "METHOD path" to a function that returns [status, body]. */
async function open(answers) {
  const page = await browser.newPage();
  await page.route("**/*", async (route) => {
    const url = new URL(route.request().url());
    const answer = answers[`${route.request().method()} ${url.pathname}`];
    if (answer) {
      const [status, body] = answer();
      return route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });
    }
    const name = url.pathname === "/clock" ? "clock.html" : url.pathname.split("/").pop();
    try {
      return await route.fulfill({ contentType: TYPES[name.split(".").pop()], body: await readFile(new URL(name, FILES)) });
    } catch {
      return route.fulfill({ status: 404, body: "" });
    }
  });
  await page.goto("http://stand.test/clock");
  return page;
}

const clock = (nextEvent) => [200, { now: "2026-12-22T10:00:00Z", speed: 1, movedBy: "P0D", nextEvent }];
const disabled = (page) => page.$$eval("button", (buttons) => buttons.map((button) => button.disabled));

async function idle(state) {
  const page = await open({
    "GET /api/v1/dev/owner-clock": () => clock(),
    "GET /api/v1/activation": () => state,
  });
  const line = page.locator("#idle");
  await line.waitFor({ state: "visible" });
  assert.deepEqual(await disabled(page), [true, true, true, true]);
  const text = await line.textContent();
  await page.close();
  return text;
}

test("without a next event the page says what the process waits for", async () => {
  assert.match(await idle([200, { state: "NOT_ARMED" }]), /запустите проверки в кабинете/);
  assert.match(await idle([200, { state: "AWAITING_CONFIRMATION" }]), /ждёт подтверждений доверенных лиц/);
  assert.match(await idle([200, { state: "CHECK_IN_PENDING", stage: "FINAL" }]), /ждёт вашего ответа/);
  assert.match(await idle([200, { state: "RELEASED" }]), /Передача завершена/);
  const unknown = await idle([500, {}]);
  assert.match(unknown, /Нет запланированных событий/);
  assert.doesNotMatch(unknown, /запустите проверки/);
});

test("the buttons stay off after a move that leaves nothing scheduled and after a refusal", async () => {
  let next = EVENT;
  let refuse = false;
  const page = await open({
    "GET /api/v1/dev/owner-clock": () => clock(next),
    "GET /api/v1/activation": () => [200, { state: "AWAITING_CONFIRMATION" }],
    "POST /api/v1/dev/owner-clock/next-event": () => {
      next = undefined;
      return refuse ? [409, { code: "NOTHING_SCHEDULED" }] : clock();
    },
  });
  for (refuse of [false, true]) {
    next = EVENT;
    await page.reload();
    await page.waitForFunction(() => !document.getElementById("to-next").disabled);
    await page.click("#to-next");
    await page.locator("#idle").waitFor({ state: "visible" });
    await page.locator("#message").waitFor({ state: "visible" });
    assert.deepEqual(await disabled(page), [true, true, true, true], `refused: ${refuse}`);
  }
  await page.close();
});

test("a failure keeps the buttons on while something is scheduled", async () => {
  const page = await open({
    "GET /api/v1/dev/owner-clock": () => clock(EVENT),
    "POST /api/v1/dev/owner-clock/advance": () => [503, {}],
  });
  await page.waitForFunction(() => !document.getElementById("to-next").disabled);
  await page.click("button[data-days='1']");
  await page.locator("#message.error").waitFor({ state: "visible" });
  assert.deepEqual(await disabled(page), [false, false, false, false]);
  await page.close();
});
