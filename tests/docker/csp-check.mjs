// Opens the pages of the stand in headless Chrome and fails if the browser reports a Content Security Policy
// violation, a script error, or a file of the application that does not load (DIP-40, NFR-SEC-08). Answers
// of the API, such as 401 before login, are the application's business and are not checked here. The CSP itself is set by the web server
// (deploy/web/Caddyfile); this check shows that the frontend works under it.
//   node tests/docker/csp-check.mjs [base URL] [path ...]
// Default: http://127.0.0.1:8088 with / and /mini. Needs playwright-core and Chrome; CHROME_PATH selects the
// browser executable, otherwise the installed Chrome is used.
import { chromium } from "playwright-core";

const [base = "http://127.0.0.1:8088", ...given] = process.argv.slice(2);
const paths = given.length > 0 ? given : ["/", "/mini"];
const browser = await chromium.launch(
  process.env.CHROME_PATH ? { executablePath: process.env.CHROME_PATH } : { channel: "chrome" },
);
const problems = [];
try {
  for (const path of paths) {
    const page = await browser.newPage();
    const report = (what) => problems.push(`${path}: ${what}`);
    // The page reports every violation as an event; the listener is added before any script of the page runs.
    await page.addInitScript(() => {
      document.addEventListener("securitypolicyviolation", (e) => {
        console.error(`CSP violation: ${e.violatedDirective} blocked ${e.blockedURI || "inline"}`);
      });
    });
    // "Failed to load resource" repeats a network answer that is checked below; Chrome also logs it for its
    // own favicon request.
    page.on("console", (m) => {
      if (m.type() === "error" && !m.text().startsWith("Failed to load resource")) report(`console: ${m.text()}`);
    });
    page.on("pageerror", (e) => report(`script error: ${e.message}`));
    page.on("requestfailed", (r) => report(`request failed: ${r.url()} ${r.failure()?.errorText}`));
    page.on("response", (r) => {
      const url = new URL(r.url());
      if (r.status() >= 400 && !url.pathname.startsWith("/api/")) report(`${r.status()} ${url.pathname}`);
    });
    const response = await page.goto(base + path, { waitUntil: "networkidle" });
    if (!response?.ok()) report(`status ${response?.status()}`);
    if (!response?.headers()["content-security-policy"]) report("no Content-Security-Policy header");
    const text = (await page.locator("body").innerText()).trim();
    if (text.length === 0) report("the page shows nothing");
    console.log(`${path}: ${response?.status()}, ${text.length} characters of text`);
    await page.close();
  }
} finally {
  await browser.close();
}
if (problems.length > 0) {
  console.error(problems.join("\n"));
  process.exit(1);
}
console.log("OK: no CSP violations, script errors or failed requests");
