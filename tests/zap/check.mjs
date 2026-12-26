// Compares the reports of ZAP with accepted.json: a finding of Low risk or higher that is not listed there with its
// reason is an error, and so is a listed one that ZAP does not report any more. It also checks that ZAP saw what it
// had to see: the pages, and the objects of the owner with the session but not without it.
//   node check.mjs passive|active
import { readFileSync } from "node:fs";

const out = new URL("out/", import.meta.url);
const accepted = JSON.parse(readFileSync(new URL("accepted.json", import.meta.url), "utf8"));
const active = process.argv[2] === "active";
const reports = ["pages", "api-without-login", "api-with-session"];
const seen = new Set();
let failed = false;

function error(text) {
  console.log(`ERROR  ${text}`);
  failed = true;
}

const session = JSON.parse(readFileSync(new URL("session.json", out), "utf8"));
const alive = await fetch("https://127.0.0.1:18188/api/v1/auth/session", { headers: { Cookie: session.Cookie } });
if (alive.status !== 200) error(`the session did not survive the scan (${alive.status}), so the scan was not one of an owner`);
for (const report of reports) {
  // The answers that prepare.mjs expects from the pages, and from the API with or without the session.
  const log = readFileSync(new URL(`${report}.log`, out), "utf8");
  const wrong = [...new Set(log.split("\n").map((line) => line.trim())
    .filter((line) => /Difference in response code values|Error sending message/.test(line)))];
  const expected = log.split("\n").filter((line) => line.startsWith("Job requestor requesting URL")).length;
  if (wrong.length || !expected) error(`${report}: ${wrong.join("; ") || "no request with an expected answer"}`);
  if (active && report !== "pages" && !/^Job activeScan finished/m.test(log)) error(`${report}: no active scan`);
  const sites = JSON.parse(readFileSync(new URL(`${report}.json`, out), "utf8")).site;
  const alerts = sites.flatMap((site) => site.alerts);
  for (const alert of alerts) {
    const risk = Number(alert.riskcode);
    const known = accepted.find((entry) => entry.rule === alert.alertRef || entry.rule === alert.pluginid);
    if (known) seen.add(known.rule);
    const verdict = known ? "known" : risk > 0 ? "NEW" : "info";
    failed ||= verdict === "NEW";
    console.log(`${verdict.padEnd(6)} ${report}: ${alert.riskdesc} ${alert.alertRef} ${alert.name}, ${alert.count} times`);
    if (verdict !== "known") {
      for (const { method, uri, param, attack, evidence } of alert.instances.slice(0, 4)) {
        console.log(`         ${method} ${uri} ${[param, attack, evidence].filter(Boolean).join(" | ").slice(0, 200)}`);
      }
    }
  }
}
for (const entry of accepted.filter((entry) => entry.scan === process.argv[2] && !seen.has(entry.rule))) {
  error(`${entry.rule} is in accepted.json but was not reported: remove it`);
}
process.exit(failed ? 1 : 0);
