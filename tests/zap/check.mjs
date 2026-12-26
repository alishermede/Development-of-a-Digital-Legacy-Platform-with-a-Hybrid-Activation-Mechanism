// Compares the reports of ZAP with accepted.json: a finding of Low risk or higher that is not listed there with its
// reason is an error, and so is a listed one that ZAP does not report any more.
//   node check.mjs passive|active
import { readFileSync } from "node:fs";

const out = new URL("out/", import.meta.url);
const accepted = JSON.parse(readFileSync(new URL("accepted.json", import.meta.url), "utf8"));
const reports = ["pages", "api-without-login", "api-with-session"];
const seen = new Set();
let failed = false;

const session = JSON.parse(readFileSync(new URL("session.json", out), "utf8"));
const alive = await fetch("https://127.0.0.1:18188/api/v1/auth/session", { headers: { Cookie: session.Cookie } });
if (alive.status !== 200) {
  console.log(`ERROR  the session did not survive the scan (${alive.status}), so the scan was not one of an owner`);
  failed = true;
}
for (const report of reports) {
  const sites = JSON.parse(readFileSync(new URL(`${report}.json`, out), "utf8")).site;
  const alerts = sites.flatMap((site) => site.alerts);
  if (!alerts.length) {
    console.log(`ERROR  ${report}: no alert at all, not even an informational one: did ZAP see the site?`);
    failed = true;
  }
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
  console.log(`ERROR  ${entry.rule} is in accepted.json but was not reported: remove it`);
  failed = true;
}
process.exit(failed ? 1 : 0);
