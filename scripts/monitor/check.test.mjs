// node --test scripts/monitor/check.test.mjs
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { after, before, beforeEach, test } from "node:test";
import { check, watch } from "./check.mjs";

let server, base, answers, asked;
const LOGIN = "/api/v1/auth/prelogin";
const healthy = {
  "/api/v1/health": [200, '{"status":"UP"}'],
  [LOGIN]: [200, "{}"],
  "/": [200, "ok"],
  "/checkin": [200, "ok"],
};

before(async () => {
  server = createServer((request, response) => {
    asked.push(`${request.method} ${request.url} ${request.headers.origin ?? ""}`.trim());
    const answer = answers[request.url];
    if (!answer) return void request.socket.destroy();
    response.writeHead(answer[0]).end(answer[1]);
  });
  await new Promise((ready) => server.listen(0, "127.0.0.1", ready));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(() => server.close());
beforeEach(() => {
  answers = { ...healthy };
  asked = [];
});

const quick = { attempts: 2, pause: 1, timeout: 200 };

test("a stand that answers has no problems", async () => {
  assert.deepEqual(await check(base, quick), []);
});

test("every page that the owner needs is checked, also without a backend", async () => {
  answers = { ...healthy, "/api/v1/health": undefined };
  assert.deepEqual(await check(base, quick), ["/api/v1/health: no answer"]);
  answers = { ...healthy, "/checkin": [502, ""] };
  assert.deepEqual(await check(base, quick), ["/checkin: 502"]);
});

test("a login step is asked as a browser asks it, because health answers without the database", async () => {
  answers[LOGIN] = [500, ""];
  assert.deepEqual(await check(base, quick), [`${LOGIN}: 500`]);
  assert.ok(asked.includes(`POST ${LOGIN} ${base}`));
});

test("health must say UP, not only answer 200", async () => {
  answers["/api/v1/health"] = [200, "<html>the page of the tunnel</html>"];
  assert.deepEqual(await check(base, quick), ["/api/v1/health: not UP"]);
});

test("one failed attempt is no outage", async () => {
  answers["/checkin"] = undefined;
  setTimeout(() => (answers["/checkin"] = healthy["/checkin"]), 20);
  assert.deepEqual(await check(base, { ...quick, pause: 60 }), []);
});

test("the problem never names the address, because the logs are public", async () => {
  const [problem] = await check("http://secret-name.invalid", { ...quick, attempts: 1 });
  assert.doesNotMatch(problem, /secret-name/);
});

const run = async (problems, wasDown, sent = true) => {
  const messages = [];
  const down = await watch({ problems, wasDown, send: async (text) => (messages.push(text), sent) });
  return { down, messages };
};

test("the operator is told once about an outage and once about its end", async () => {
  const first = await run(["/checkin: 502"], false);
  assert.equal(first.down, true);
  assert.match(first.messages[0], /cannot be reached[\s\S]*\/checkin: 502/);
  assert.deepEqual(await run(["/checkin: 502"], true), { down: true, messages: [] });
  const end = await run([], true);
  assert.equal(end.down, false);
  assert.match(end.messages[0], /answers again/);
  assert.deepEqual(await run([], false), { down: false, messages: [] });
});

test("a message that Telegram did not take is an error, not silence", async () => {
  await assert.rejects(run(["/checkin: 502"], false, false), /Telegram/);
  await assert.rejects(run([], true, false), /Telegram/);
});
