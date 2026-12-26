// Refusals and errors before a theft, so that the logs have lines written while secrets were at hand. A log that
// only says that a service started proves nothing about what the service writes when something goes wrong.
//
// Refusals leave no line by design: a wrong password, a refused upload, an invalid confirmation signature. Errors
// do: the database is stopped, then the backend, and the requests that the pages made before are sent again, with
// their headers, cookies, tokens and bodies.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { button, PROJECT, until, WEB } from "../lib/stand.mjs";

const docker = (action, service) =>
  execFileSync("docker", [action, `${PROJECT}-${service}-1`], { stdio: "ignore", timeout: 60_000 });
const route = (url) => new URL(url).pathname.replace(/[\w-]{20,}/g, "*");

/** One request of each method and route that a page made to the API, as it was sent. */
export function oneOfEach(requests) {
  return [...new Map(requests.map((request) => [`${request.method} ${route(request.url)}`, request])).values()];
}

/** A wrong password on the login page, and an upload of the capsule content for a key version that is not next. */
export async function refusals(run, owner, wrongPassword) {
  await owner.logout();
  const password = owner.password;
  owner.password = wrongPassword;
  await assert.rejects(owner.login(), /Refused, login/);
  owner.password = password;
  await owner.login();

  const status = await owner.page.evaluate(async () => {
    const csrf = /(?:^|;\s*)DL_CSRF=([^;]+)/.exec(document.cookie)[1];
    const [capsule] = await (await fetch("/api/v1/capsules")).json();
    const content = `/api/v1/capsules/${capsule.id}/content`;
    const response = await fetch(content, {
      method: "PUT",
      headers: { "X-DL-CSRF": csrf, "X-DL-Key-Version": "99", "Content-Type": "application/octet-stream" },
      body: await (await fetch(content)).arrayBuffer(),
    });
    // Read the answer: Chrome does not finish loading one that the page leaves unread, and its record would wait.
    await response.text();
    return response.status;
  });
  assert.ok(status === 409 || status === 422, `the refused upload got ${status}`);
  run.log("refused: a wrong password and an upload for a wrong key version");
}

/**
 * A confirmation whose signature was changed on the way: the real shares in it are refused. `changed` is told
 * what was sent instead of what the page sent.
 */
export async function invalidConfirmation(run, person, ownerName, changed) {
  const mini = await person.openFromChat();
  await mini.page.route("**/api/v1/mini/confirmations/*", (intercepted) => {
    if (intercepted.request().method() !== "POST") return intercepted.continue();
    const body = intercepted.request().postDataJSON();
    body.signature = (body.signature.startsWith("A") ? "B" : "A") + body.signature.slice(1);
    const sent = JSON.stringify(body);
    changed(intercepted.request(), Buffer.from(sent));
    return intercepted.continue({ postData: sent });
  });
  const heading = mini.page.getByRole("heading", { name: ownerName, exact: true });
  const card = mini.page.locator("section.mini-card").filter({ has: heading });
  await mini.tap("Подтвердить событие", "", card);
  await button(card, "Я подтверждаю событие").click();
  await until("the refusal of the signature", () =>
    run.calls.some((call) => call.code === "SIGNATURE_INVALID"));
  await mini.close();
  run.log("refused: a confirmation with an invalid signature");
}

/**
 * Stops the database, then the backend, and each time sends the requests again. They are sent from outside the
 * pages: an error that the test provokes is not a problem of a page. Returns how many were sent and failed.
 */
export async function outages(run, owner, requests) {
  // The cabinet asks for news by itself; a closed page asks nothing.
  await owner.page.close();
  owner.page = undefined;
  const outside = (await run.browser.newContext({ ignoreHTTPSErrors: true })).request;
  const send = ({ method, url, headers, body }) => {
    const { "content-length": _, host: __, ...kept } = headers;
    return outside.fetch(url, { method, headers: kept, data: body ?? undefined, timeout: 60_000 });
  };
  const health = async () => (await outside.get(`${WEB}/api/v1/health`).catch(() => null))?.status() === 200;
  const counts = {};

  for (const service of ["postgres", "backend"]) {
    let statuses;
    docker("stop", service);
    try {
      statuses = await Promise.all(requests.map(async (request) => (await send(request)).status()));
    } finally {
      docker("start", service);
    }
    const failed = statuses.filter((status) => status >= 500).length;
    assert.ok(failed > 0, `no request failed while ${service} was stopped: ${statuses}`);
    counts[service] = { sent: requests.length, failed };
    run.log(`${service} was stopped: ${requests.length} requests sent again, ${failed} of them failed`);
    // The health check does not ask the database; the session of the owner does.
    await until(`${service} again`, async () =>
      service === "backend" ? health() : (await owner.context.request.get(`${WEB}/api/v1/auth/session`)).ok(),
    { timeout: 90_000 });
  }
  await owner.login();
  return counts;
}
