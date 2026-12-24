// A full cycle with canaries on the running stand, with refusals and errors provoked on the way. Saves what a thief
// would take at three moments, everything that went over the network, and, apart from it, the secrets of the owner,
// the phones, the sessions and the server for the checks afterwards.
//   node tests/e2e/stolen/take.mjs      (run by run.sh)
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { closeSync, mkdirSync, openSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { prepare, releaseAndOpen, silenceAndConfirm } from "../lib/flows.mjs";
import { E2E, withRun } from "../lib/run.mjs";
import { allMail, PROJECT, tg } from "../lib/stand.mjs";
import { limited, programLimit } from "./limits.mjs";
import { invalidConfirmation, oneOfEach, outages, refusals } from "./provoke.mjs";

/** For one docker command. The limit of a step cannot end it: the program waits in it. */
const DOCKER_LIMIT = 120_000;
const SERVICES = ["backend", "web", "postgres", "gateway", "telegram", "mailpit"];
const SERVER_SECRETS = ["DL_SERVER_SECRET", "DL_DEMO_TOKEN", "SPRING_DATASOURCE_PASSWORD", "DL_TELEGRAM_BOT_TOKEN",
  "DL_SMS_EMULATOR_BOT_TOKEN"];
const target = path.join(E2E, "state", "stolen");
/** The whole program takes a few minutes; far longer is a hang, and the stand and the lock must not wait for it. */
const step = programLimit(15 * 60);

function dockerTo(file, ...args) {
  const output = openSync(file, "w");
  try {
    const stdio = ["ignore", output, args[0] === "logs" ? output : "inherit"];
    execFileSync("docker", args, { stdio, timeout: DOCKER_LIMIT });
  } finally {
    closeSync(output);
  }
}
const container = (service) => `${PROJECT}-${service}-1`;
const output = (...args) => execFileSync("docker", args, { encoding: "utf8", timeout: DOCKER_LIMIT }).trim();

/** The SQL dump, the data files with the WAL, the logs of all containers, the temporary files of the backend. */
function steal(moment) {
  const directory = path.join(target, moment);
  mkdirSync(directory, { recursive: true });
  const postgres = container("postgres");
  dockerTo(path.join(directory, "dump.sql"), "exec", postgres, "pg_dump", "-U", "dl", "-d", "dl");
  output("exec", postgres, "psql", "-U", "dl", "-d", "dl", "-c", "checkpoint");
  dockerTo(path.join(directory, "data.tar"), "exec", postgres, "tar", "-C", "/var/lib/postgresql/18", "-cf", "-", "docker");
  dockerTo(path.join(directory, "backend-tmp.tar"), "exec", container("backend"), "tar", "-C", "/tmp", "-cf", "-", ".");
  for (const service of SERVICES) dockerTo(path.join(directory, `${service}.log`), "logs", container(service));
}

/** Records every request and answer of a browser context as the page sent or got it, inside TLS. */
class Traffic {
  parts = [];
  missing = [];
  bodies = 0;
  /** Each record that is not finished, with the request that it records. */
  pending = new Map();
  /** The requests to the API, to send some of them again and to know the tokens in them. */
  requests = [];
  /** The length of a body that the test changed on its way. Chrome announces no length for such a request. */
  changed = new Map();

  change(request, body) {
    this.parts.push(body);
    this.changed.set(request, body.length);
  }

  watch(who, context) {
    context.on("request", (request) => {
      const what = `${who} ${request.method()} ${new URL(request.url()).pathname}`;
      const work = this.record(what, request).catch((error) => this.missing.push(`${what}: ${error.message}`));
      this.pending.set(work, what);
      void work.finally(() => this.pending.delete(work));
    });
  }

  async record(what, request) {
    const headers = await request.allHeaders();
    this.parts.push(Buffer.from(`\n\n${what}\n${request.url()}\n${JSON.stringify(headers)}\n`));
    const body = request.postDataBuffer();
    if (body) {
      this.parts.push(body);
      this.bodies++;
    }
    if (new URL(request.url()).pathname.startsWith("/api/"))
      this.requests.push({ method: request.method(), url: request.url(), headers, body });
    const response = await request.response();
    const announced = this.changed.get(request) ?? Number(headers["content-length"] ?? 0);
    if (announced !== (body?.length ?? 0))
      this.missing.push(`${what}: ${body?.length ?? 0} of ${announced} bytes of the request`);
    if (!response) throw new Error("no answer");
    this.parts.push(Buffer.from(`\n${response.status()} ${JSON.stringify(await response.allHeaders())}\n`));
    // The pages and scripts are the same for everybody; the answers of the API are what matters.
    if (!new URL(request.url()).pathname.startsWith("/api/") || response.status() === 204) return;
    this.parts.push(await response.body());
  }

  async all() {
    await Promise.all([...this.pending].map(([work, what]) => limited(`the record of ${what}`, 30, () => work)));
    return Buffer.concat(this.parts);
  }
}

/** Every token that a request carried, by its kind. None of them belongs in a log. */
function tokensOf(requests) {
  const tokens = {};
  const add = (kind, value) => value && (tokens[kind] ??= new Set()).add(value);
  for (const { url, headers, body } of requests) {
    for (const [, name, value] of (headers.cookie ?? "").matchAll(/(DL_\w+)=([^;]+)/g)) add(name, value);
    add("initData of the Mini App", headers["x-telegram-init-data"]);
    const [, kind, token] = /\/(checkins|invitations)\/([\w-]{20,})/.exec(new URL(url).pathname) ?? [];
    add(`token in the path of ${kind}`, token);
    if (new URL(url).pathname.endsWith("/auth/confirm-email")) add("email token", JSON.parse(body).token);
  }
  return Object.fromEntries(Object.entries(tokens).map(([kind, values]) => [kind, [...values]]));
}

const mark = () => randomBytes(12).toString("hex");
/** A name may have letters only: the digits of the mark become letters. */
const nameMark = () => mark().replace(/\d/g, (digit) => "ghijklmnop"[digit]);

rmSync(target, { recursive: true, force: true });
await withRun("stolen-database", async (run) => {
  const cycleStarted = new Date().toISOString();
  const traffic = new Traffic();
  run.onContext = (who, context) => traffic.watch(who, context);
  const fileBytes = randomBytes(64);
  const password = "Canary pass " + mark();
  const all = await step("a full cycle up to running checks", 240, () => prepare(run, {
    owner: { name: "Canary Owner " + nameMark(), password },
    names: ["Trusted A " + nameMark(), "Trusted B " + nameMark(), "Trusted C " + nameMark(), "Recipient " + nameMark()],
    capsule: {
      title: "Canary title " + mark(),
      text: "Canary text " + mark(),
      files: [{
        name: `canary-${mark()}.bin`,
        mimeType: "application/octet-stream",
        buffer: Buffer.concat([randomBytes(5), fileBytes, randomBytes(7)]),
      }],
    },
  }));
  const { owner, trusted, recipient, capsule } = all;
  // A wrong password, a right one again, so that the password is used after the registration too, and a refused upload.
  await step("refusals", 120, () => refusals(run, owner, "Wrong password " + mark()));
  // Then errors, while a check-in is asked: the link in the SMS holds its token.
  const question = await step("a check-in is asked", 90, async () => {
    const beforeQuestion = await owner.telegram.lastMessageId();
    await owner.nextEvent();
    const asked = await owner.telegram.waitMessage(/./, { after: beforeQuestion });
    const sms = await owner.telegram.waitMessage(/#/, { bot: "sms", after: beforeQuestion });
    const checkIn = await owner.context.newPage();
    await Promise.all([
      checkIn.waitForResponse(/\/api\/v1\/checkins\//),
      checkIn.goto(/https:\/\/\S+\/checkin#[\w-]+/.exec(sms.text)[0]),
    ]);
    // Closed earlier, the page would take the body of the answer with it, and the record would miss it. The
    // records so far are also what the outages send again.
    await traffic.all();
    await checkIn.close();
    return asked;
  });
  const outageCounts = await step("outages of the database and the backend", 300,
    () => outages(run, owner, oneOfEach(traffic.requests)));
  await step("the check-in is answered", 60,
    async () => assert.equal(await owner.telegram.press(question), "Спасибо, ответ записан."));
  await step("the first theft: checks are running", 180, () => steal("armed"));

  await step("silence and two confirmations", 180, () =>
    silenceAndConfirm(run, owner, trusted.slice(0, 2), () =>
      invalidConfirmation(run, trusted[0], owner.name, (request, body) => traffic.change(request, body))));
  await step("the second theft: the waiting period runs", 180, () => steal("waiting"));

  await step("the release", 180, () => releaseAndOpen(run, all));
  await step("the third theft: the capsule is released", 180, () => steal("released"));

  const recorded = await step("the records of all requests", 60, () => traffic.all());
  writeFileSync(path.join(target, "traffic-browser.bin"), recorded);
  // The same traffic at the other end of TLS, byte by byte; it also has what Chrome does not show, see facts.json.
  const gatewayFile = path.join(target, "traffic-gateway.tar");
  dockerTo(gatewayFile, "exec", container("gateway"), "tar", "-C", "/tmp", "-cf", "-", "traffic");
  const emails = await step("the emails", 60, () => allMail());
  writeFileSync(path.join(target, "emails.bin"), Buffer.concat(emails));
  const messages = await step("the messages of the bots", 60, () => tg("GET", "/messages"));
  writeFileSync(path.join(target, "messages.json"), JSON.stringify(messages));

  const git = (...args) => execFileSync("git", args, { cwd: E2E, encoding: "utf8" }).trim();
  writeFileSync(path.join(target, "facts.json"), JSON.stringify({
    cycleStarted,
    outageCounts,
    takenAt: new Date().toISOString(),
    commit: git("rev-parse", "HEAD"),
    uncommittedFiles: git("status", "--porcelain").split("\n").filter(Boolean),
    postgres: output("exec", container("postgres"), "postgres", "--version"),
    chrome: run.browser.version(),
    requestBodies: traffic.bodies,
    notRecorded: traffic.missing,
    // Stored or sent openly by design: the search must find them.
    open: {
      ownerName: owner.name,
      email: owner.email,
      ownerPhone: owner.telegram.phone,
      persons: [...trusted, recipient].map(({ firstName, phone, id }) => ({ name: firstName, phone, telegramId: id })),
    },
  }, null, 2));
  writeFileSync(path.join(target, "secrets.json"), JSON.stringify({
    title: capsule.title,
    text: capsule.text,
    fileName: capsule.files[0].name,
    fileBytes: fileBytes.toString("base64"),
    password,
    recoveryKey: owner.recoveryKey,
    tokens: tokensOf(traffic.requests),
    // Invented by up.sh; read from the container that uses them.
    server: Object.fromEntries(SERVER_SECRETS.map((name) =>
      [name, output("exec", container("backend"), "printenv", name)])),
    phones: Object.fromEntries([
      ...trusted.map((person, index) => ["trusted " + "ABC"[index], person.secrets()]),
      ["recipient", recipient.secrets()],
    ]),
  }, null, 2));
  run.log(`${traffic.bodies} request bodies, ${traffic.missing.length} parts of the traffic not recorded`);
});
