// 1,000 owners at the same time: each opens the check-in link, answers, logs in and works in the cabinet with a
// pause of 5 to 15 seconds between two pages. Started by run.sh.
import http from "k6/http";
import { check, fail, sleep } from "k6";
import { sha256 } from "k6/crypto";
import exec from "k6/execution";

const users = Number(__ENV.USERS || 1000);
const api = `${__ENV.WEB}/api/v1`;
const limit = ["p(95)<1000"];
const rampSeconds = Number(__ENV.RAMP || 40), holdSeconds = Number(__ENV.HOLD || 90);
export const options = {
  scenarios: {
    owners: { executor: "ramping-vus", startVUs: 0, gracefulRampDown: "0s", gracefulStop: "10s",
      stages: [{ duration: `${rampSeconds}s`, target: users }, { duration: `${holdSeconds}s`, target: users }] },
  },
  summaryTrendStats: ["count", "med", "p(95)", "p(99)", "max"],
  thresholds: {
    http_req_failed: ["rate<0.001"], checks: ["rate>0.999"],
    http_req_duration: limit, "http_req_duration{phase:arrival}": limit, "http_req_duration{phase:work}": limit,
    "http_req_duration{name:check-in answer}": limit,
    "http_req_duration{name:check-in page}": limit, "http_req_duration{name:login}": limit,
    "http_req_duration{name:prelogin}": limit, "http_req_duration{name:cabinet}": limit,
    "http_req_duration{name:history}": limit, "http_req_duration{name:capsule content}": limit,
  },
};

let cookie;
const ok = (response, what) => check(response, { [`${what} is 200`]: (r) => r.status === 200 });

export default function () {
  const i = exec.vu.idInTest;
  // Every owner has an address of their own, as in real life: the limits of failed logins count per address.
  const headers = { "Content-Type": "application/json", Accept: "application/json", Origin: __ENV.WEB,
    "X-Forwarded-For": `20.${i >> 16}.${(i >> 8) & 255}.${i & 255}` };
  const with_ = (name) => ({ headers: cookie ? { ...headers, Cookie: cookie } : headers, tags: { name, phase: exec.instance.currentTestRunDuration < rampSeconds * 1000 ? "arrival" : "work" } });
  if (!cookie) {
    const token = sha256(`checkin-${i}`, "base64rawurl");
    ok(http.get(`${api}/checkins/${token}`, with_("check-in page")), "check-in page");
    sleep(1 + Math.random() * 2);
    ok(http.post(`${api}/checkins/${token}/answer`, null, with_("check-in answer")), "check-in answer");
    const email = `load-${i}@example.test`;
    ok(http.post(`${api}/auth/prelogin`, JSON.stringify({ email }), with_("prelogin")), "prelogin");
    sleep(1); // The browser derives the keys.
    const login = http.post(`${api}/auth/login`, JSON.stringify({ email, authKey: __ENV.AUTH_KEY }), with_("login"));
    if (!ok(login, "login")) fail(`login: ${login.status}`);
    cookie = `DL_SESSION=${login.cookies.DL_SESSION[0].value}; DL_CSRF=${login.cookies.DL_CSRF[0].value}`;
    http.cookieJar().clear(__ENV.WEB);
  }
  // What the cabinet asks for when it opens.
  const pages = http.batch(["/capsules", "/persons", "/activation/settings", "/activation"]
    .map((path) => ["GET", api + path, null, with_("cabinet")]));
  pages.forEach((page) => ok(page, "cabinet"));
  if (Math.random() < 0.3) ok(http.get(`${api}/activation/history`, with_("history")), "history");
  if (Math.random() < 0.1) {
    const id = pages[0].json("0.id");
    const request = with_("capsule content");
    ok(http.get(`${api}/capsules/${id}/content`, { ...request, responseType: "none",
      headers: { ...request.headers, Accept: "application/octet-stream" } }), "capsule content");
  }
  sleep(5 + Math.random() * 10);
}
