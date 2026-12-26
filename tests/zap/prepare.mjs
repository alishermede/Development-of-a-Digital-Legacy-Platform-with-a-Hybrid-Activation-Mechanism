// Fills the end-to-end stand with one invented owner and writes what ZAP needs: the contract with the IDs of that
// owner's objects, and one plan of the Automation Framework for each view (README.md).
//   node prepare.mjs passive|active
import { createHmac, randomBytes, randomUUID } from "node:crypto";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { parse, stringify } from "yaml";

const mode = process.argv[2];
const web = "https://127.0.0.1:18188";
const api = `${web}/api/v1`;
const here = new URL(".", import.meta.url);
const out = new URL("out/", here);
mkdirSync(out, { recursive: true });
const b64 = (bytes) => randomBytes(bytes).toString("base64");
const secrets = Object.fromEntries(readFileSync(new URL("../e2e/state/stand.env", here), "utf8").split("\n")
  .filter((line) => line.includes("=")).map((line) => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1)]));

async function call(method, path, { status, body, headers = {} } = {}) {
  const answer = await fetch(api + path, {
    method,
    headers: { Accept: "application/json", Origin: web, ...(body && { "Content-Type": "application/json" }), ...headers },
    body: body instanceof Uint8Array ? body : body && JSON.stringify(body),
  });
  const text = await answer.text();
  if (answer.status !== status) throw new Error(`${method} ${path}: ${answer.status} ${text}`);
  return { answer, json: text ? JSON.parse(text) : undefined };
}

// An owner with a session, a name, a recipient, a trusted person and a capsule with an upload.
const email = `zap-${randomBytes(4).toString("hex")}@example.kz`;
const authKey = b64(32);
await call("POST", "/auth/register", { status: 201, body: {
  ownerId: randomUUID(), email, kdf: { algorithm: "argon2id13", opsLimit: 3, memLimitBytes: 67108864, salt: b64(16) },
  authKey, recoveryAuthKey: b64(32), publicKey: b64(32), encryptedAccountKey: b64(61),
  encryptedAccountKeyByRecoveryKey: b64(61), encryptedPrivateKey: b64(93), language: "ru" } });
let token;
for (let i = 0; !token && i < 40; i++) {
  await new Promise((resolve) => setTimeout(resolve, 500));
  const found = await (await fetch(`http://127.0.0.1:18125/api/v1/search?query=to:${email}`)).json();
  if (!found.messages?.length) continue;
  const mail = await (await fetch(`http://127.0.0.1:18125/api/v1/message/${found.messages[0].ID}`)).json();
  token = mail.Text.match(/#confirm-email=([\w-]{43})/)?.[1];
}
if (!token) throw new Error("no confirmation email");
await call("POST", "/auth/confirm-email", { status: 204, body: { token } });
const login = await call("POST", "/auth/login", { status: 200, body: { email, authKey } });
const cookies = Object.fromEntries(login.answer.headers.getSetCookie().map((cookie) => cookie.split(";")[0].split("=")));
const session = { Cookie: `DL_SESSION=${cookies.DL_SESSION}; DL_CSRF=${cookies.DL_CSRF}`, "X-DL-CSRF": cookies.DL_CSRF };
await call("PATCH", "/account", { status: 200, body: { name: "Проверка" }, headers: session });
const person = async (role, phone) => (await call("POST", "/persons",
  { status: 201, body: { roles: [role], name: "Проверка", phone }, headers: session })).json.personId;
const recipientId = await person("RECIPIENT", "+77010000001");
await person("TRUSTED_PERSON", "+77010000002");
const capsuleId = randomUUID();
await call("POST", "/capsules", { status: 201, headers: session,
  body: { id: capsuleId, encryptedTitle: b64(45), ownerWrappedKey: b64(61), recipientIds: [recipientId] } });
await call("PUT", `/capsules/${capsuleId}/content`, { status: 201, body: randomBytes(100),
  headers: { ...session, "Content-Type": "application/octet-stream", "X-DL-Key-Version": "1" } });

// initData of a Telegram user nobody knows, signed with the invented bot token of the stand.
const user = { id: 1 + randomBytes(5).readUIntBE(0, 5), first_name: "Zap", language_code: "ru" };
const fields = { auth_date: String(Math.floor(Date.now() / 1000)), query_id: "zap", user: JSON.stringify(user) };
const key = createHmac("sha256", "WebAppData").update(secrets.TELEGRAM_BOT_TOKEN).digest();
const hash = createHmac("sha256", key).update(Object.keys(fields).sort().map((k) => `${k}=${fields[k]}`).join("\n")).digest("hex");
const initData = new URLSearchParams({ ...fields, hash }).toString();
await call("GET", "/mini/me", { status: 200, headers: { "X-Telegram-Init-Data": initData } });

// The contract with real IDs. With the session it has no operation that would end the session or delete the objects.
function contract(withSession) {
  const spec = parse(readFileSync(new URL("../../prototype/api/openapi.yaml", here), "utf8"));
  const { parameters, schemas } = spec.components;
  parameters.CapsuleId.example = capsuleId;
  parameters.PersonId.example = recipientId;
  parameters.OwnerId.example = randomUUID();
  parameters.Token.example = randomBytes(32).toString("base64url");
  schemas.CapsuleCreate.properties.recipientIds.example = [recipientId];
  for (const path of Object.keys(spec.paths)) {
    if (path.startsWith("/dev/clock") || path === "/telegram/webhook") delete spec.paths[path];
    else if (withSession) delete spec.paths[path].delete;
  }
  if (withSession) delete spec.paths["/auth/logout"];
  spec.servers = [{ url: api }];
  const operations = Object.values(spec.paths).flatMap(Object.keys).filter((k) => /^(get|post|put|patch|delete)$/.test(k));
  return { spec, operations: operations.length };
}

const header = (name, value) => ({ description: name, url: `${web}/api/.*`, matchType: "req_header", matchString: name,
  matchRegex: false, replacementString: value });
// The gateway of the stand passes bytes on. A real tunnel ends TLS and says so to the web server, which then sends HSTS.
const tunnel = { description: "tunnel", url: `${web}.*`, matchType: "req_header", matchString: "X-Forwarded-Proto",
  matchRegex: false, replacementString: "https" };
const wait = { type: "passiveScan-wait", parameters: { maxDuration: 5 } };

function plan(name, headers, jobs) {
  const reports = [["traditional-json", "json"], ["traditional-html", "html"]].map(([template, extension]) => ({
    type: "report", parameters: { template, reportDir: "/zap/wrk", reportFile: `${name}.${extension}`,
      reportTitle: `MURA, ${mode} scan: ${name}` } }));
  const plan = {
    env: { contexts: [{ name: "mura", urls: [web], includePaths: [`${web}.*`] }],
      parameters: { failOnError: true, failOnWarning: false, progressToStdout: true } },
    jobs: [
      { type: "passiveScan-config", parameters: { maxAlertsPerRule: 0, scanOnlyInScope: true } },
      { type: "replacer", parameters: { deleteAllRules: true }, rules: [tunnel, ...headers] },
      ...jobs, wait, ...reports,
    ],
  };
  writeFileSync(new URL(`${name}.plan.yaml`, out), stringify(plan, { aliasDuplicateObjects: false }));
}

// Before and after the scan: does ZAP itself still get these answers with the headers of this plan?
const requestor = (requests) => ({ type: "requestor", requests: requests.map(([method, path, responseCode, data]) =>
  ({ url: web + path, name: `${method} ${path}`, method, responseCode,
    ...(data && { data: JSON.stringify(data), headers: ["Content-Type:application/json"] }) })) });

function apiPlan(name, headers, withSession, probes) {
  const { spec, operations } = contract(withSession);
  writeFileSync(new URL(`${name}.openapi.json`, out), JSON.stringify(spec));
  const scan = { type: "activeScan", parameters: { context: "mura", url: api, maxScanDurationInMins: 10,
    maxRuleDurationInMins: 2, threadPerHost: 8, handleAntiCSRFTokens: false } };
  plan(name, headers, [
    { type: "openapi", parameters: { apiFile: `/zap/wrk/${name}.openapi.json`, targetUrl: web, context: "mura" },
      tests: [{ name: "every operation was sent", type: "stats", statistic: "openapi.urls.added", operator: ">=",
        value: operations, onFail: "ERROR" }] },
    requestor(probes), wait, ...(mode === "active" ? [scan, requestor(probes)] : []),
  ]);
}

plan("pages", [], [
  requestor([...["/", "/mini", "/checkin", "/clock"].map((path) => ["GET", path, 200]), ["GET", "/no/such/page", 404]]),
  { type: "spider", parameters: { context: "mura", url: web, maxDuration: 2 } },
]);
const capsule = `/api/v1/capsules/${capsuleId}`;
apiPlan("api-without-login", [header("Origin", web)], false, [["GET", capsule, 401], ["GET", "/api/v1/mini/me", 401]]);
apiPlan("api-with-session", [header("Origin", web), header("Cookie", session.Cookie),
  header("X-DL-CSRF", session["X-DL-CSRF"]), header("X-Telegram-Init-Data", initData)], true,
[["GET", capsule, 200], ["GET", "/api/v1/mini/me", 200], ["PATCH", "/api/v1/account", 200, { name: "Проверка" }]]);
writeFileSync(new URL("session.json", out), JSON.stringify(session));
console.log(`OK: an owner with a session, plans for a${mode === "active" ? "n active" : " passive"} scan`);
