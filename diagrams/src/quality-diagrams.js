// Draws 14-quality-components and 18-quality-utility-tree into diagrams/export. Needs Node, Chrome and the npm package
// playwright. Run from the repository root: node diagrams/src/quality-diagrams.js
const path = require("path");
const { chromium } = require("playwright");
const NAVY = "#1F3864", BLUE = "#2E5C8A", FILL = "#DCE6F2", RED = "#B03A2E";
const esc = (s) => s.replace(/&/g, "&amp;").replace(/</g, "&lt;");
const text = (x, y, s, o = {}) => `<text x="${x}" y="${y}" font-size="${o.size || 11.5}" fill="${o.color || "#1b1b1b"}" font-weight="${o.bold ? 700 : 400}" text-anchor="${o.anchor || "middle"}">${esc(s)}</text>`;
const rect = (x, y, w, h, o = {}) => `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="5" fill="${o.fill || FILL}" stroke="${o.stroke || BLUE}" stroke-width="${o.sw || 1.2}" ${o.dash ? 'stroke-dasharray="5 4"' : ""}/>`;
const box = (x, y, w, h, title, lines = [], qa, o = {}) => {
  const n = 1 + lines.length + (qa ? 1 : 0); let ty = y + h / 2 - ((n - 1) * 14.5) / 2 + 4;
  let s = rect(x, y, w, h, o) + text(x + w / 2, ty, title, { bold: true, size: 12 });
  for (const l of lines) s += text(x + w / 2, (ty += 14.5), l, { size: 11 });
  if (qa) s += text(x + w / 2, (ty += 14.5), qa, { bold: true, color: RED, size: 11.5 });
  return s;
};
const zone = (x, y, w, h, title, fill) => rect(x, y, w, h, { fill, stroke: "#7F8FA6", dash: true }) + text(x + 10, y + 16, title, { anchor: "start", bold: true, color: "#404040" });
const line = (pts, label, lx, ly, anchor) => `<polyline points="${pts.map((p) => p.join(",")).join(" ")}" fill="none" stroke="#44546A" stroke-width="1.3" marker-end="url(#a)"/>` + (label ? text(lx, ly, label, { size: 10.5, color: "#44546A", anchor: anchor || "start" }) : "");
const svg = (w, h, b) => `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" font-family="Arial"><defs><marker id="a" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto"><path d="M0,0 L8,4 L0,8 z" fill="#44546A"/></marker></defs><rect width="${w}" height="${h}" fill="#fff"/>${b}</svg>`;

let c = "";
const person = (x, w, t) => rect(x, 6, w, 30, { fill: NAVY }) + text(x + w / 2, 26, t, { bold: true, color: "#fff", size: 12 });
c += zone(8, 58, 340, 122, "Owner's browser (trusted)", "#EAF5EA") + zone(372, 58, 340, 122, "Phone (trusted)", "#EAF5EA");
c += person(200, 140, "Owner") + person(532, 180, "Trusted person / Recipient");
c += box(18, 88, 130, 80, "Crypto Core", ["AES-256-GCM,", "Argon2id, Shamir"], "QA-03, QA-04") + box(208, 88, 130, 80, "Owner Web App", ["React, TypeScript"], "QA-06");
c += box(382, 88, 140, 80, "Crypto Core", ["private key in", "SecureStorage"], "QA-03") + box(572, 88, 130, 80, "Mini App", ["React, TypeScript,", "inside Telegram"]);
c += line([[208, 128], [148, 128]]) + line([[572, 128], [522, 128]]);
c += line([[273, 36], [273, 88]]) + line([[637, 36], [637, 88]]);
c += zone(8, 212, 704, 496, "Server (sees only ciphertext)", "#F3F3F3");
c += box(210, 224, 300, 34, "Web server (Caddy): static files, CSP") + line([[273, 168], [273, 224]], "HTTPS: ciphertext, sealed shares", 266, 200, "end") + line([[637, 168], [637, 194], [447, 194], [447, 224]], "HTTPS: signed confirmations", 454, 208);
c += zone(20, 278, 680, 322, "Backend: modular monolith (Spring Boot 4.2, Spring Modulith)", "#FFFFFF");
c += box(34, 304, 652, 34, "REST API: generated from the OpenAPI contract, rate limits") + line([[480, 258], [480, 304]]);
const y = 368, h = 100;
c += box(34, y, 104, h, "Identity & Auth", ["accounts,", "sessions"]) + box(148, y, 104, h, "Trust Network", ["invitations,", "public keys"]) + box(262, y, 108, h, "Capsule Service", ["FileStorage"]) + box(382, y, 104, h, "Share Vault", ["sealed shares"], "QA-03") + box(530, y, 156, h, "Activation Engine", ["state machine, due events,", "one periodic job (1 s)"], "QA-01, QA-02");
for (const x of [86, 200, 316, 608]) c += line([[x, 338], [x, y]]);
c += line([[530, 418], [486, 418]]) + text(508, 410, "release", { size: 10.5, color: "#44546A" });
c += box(502, 510, 184, 78, "Notification Service", ["SmsGateway, EmailSender,", "TelegramMessenger, retries"], "QA-02, QA-05") + line([[620, y + h], [620, 510]]);
c += box(34, 626, 440, 70, "PostgreSQL 18", ["ciphertext, sealed shares, state and due events, history"], "QA-01, QA-03");
for (const x of [86, 200, 316, 424]) c += line([[x, y + h], [x, 626]]);
c += line([[550, y + h], [550, 489], [456, 489], [456, 626]]);
const g = { fill: "#D9D9D9", stroke: "#7F7F7F" };
c += box(330, 740, 110, 40, "Telegram", [], null, g) + box(454, 740, 140, 40, "SMS provider", ["(now: emulator bot)"], null, g) + box(608, 740, 104, 40, "Email", ["(SMTP)"], null, g);
c += line([[520, 588], [520, 724], [385, 724], [385, 740]]) + line([[560, 588], [560, 740]]) + line([[660, 588], [660, 740]]);

const T = [
  ["Availability", [["Recovery after a restart", "QA-01", "0 lost or repeated timers, at most 60 min late", "H, H"], ["Uptime", "L-07", "at least 99.5% of each month", "M, H"]]],
  ["Reliability", [["Failure of the channels", "QA-02", "0 escalations during a 60-day outage", "H, H"]]],
  ["Security", [["Confidentiality at rest", "QA-03", "0 ciphertexts opened from stolen files", "H, H"], ["Password guessing", "L-08", "11th failed attempt in a minute: HTTP 429", "H, L"]]],
  ["Performance", [["Key derivation, phone", "QA-04", "median at most 2.0 s", "H, M"], ["Server load", "L-09", "p95 at most 1 s with 1,000 users", "M, M"]]],
  ["Modifiability", [["New SMS provider", "QA-05", "at most 2 person-days, 1 module", "M, L"]]],
  ["Usability", [["First setup", "QA-06", "at least 4 of 5 owners within 15 min", "H, M"]]],
];
const RH = 46; let r = 0, t = ""; const total = 9 * RH; const mid = 10 + total / 2;
const link = (x1, y1, x2, y2) => `<path d="M${x1},${y1} C${(x1 + x2) / 2},${y1} ${(x1 + x2) / 2},${y2} ${x2},${y2}" fill="none" stroke="#7F8FA6" stroke-width="1.4"/>`;
for (const [attr, leaves] of T) {
  const ay = 10 + (r + leaves.length / 2) * RH;
  t += link(66, mid, 90, ay);
  for (const [ref, id, sum, pr] of leaves) {
    const ly = 10 + (r + 0.5) * RH, top = pr === "H, H" || pr === "H, M";
    t += link(192, ay, 212, ly) + rect(212, ly - 15, 158, 30, { fill: "#F2F5F9" }) + text(291, ly + 4, ref, { size: 11.5 });
    t += link(370, ly, 388, ly) + rect(388, ly - 19, 324, 38, { fill: "#fff" });
    t += rect(394, ly - 12, 44, 24, { fill: top ? RED : "#8896A8", stroke: top ? RED : "#8896A8" }) + text(416, ly + 4, `(${pr})`, { bold: true, color: "#fff", size: 11 });
    t += text(446, ly - 3, id, { bold: true, anchor: "start", color: NAVY, size: 11.5 }) + text(446, ly + 11, sum, { anchor: "start", size: 11 });
    r++;
  }
  t += rect(90, ay - 15, 102, 30) + text(141, ay + 4, attr, { bold: true, size: 12 });
}
t += rect(4, mid - 15, 62, 30, { fill: NAVY, stroke: NAVY }) + text(35, mid + 4, "Utility", { bold: true, color: "#fff", size: 12.5 });

(async () => {
  const b = await chromium.launch({ channel: "chrome" });
  for (const [f, w, hh, s] of [["14-quality-components", 720, 788, c], ["18-quality-utility-tree", 720, total + 20, t]]) {
    const p = await b.newPage({ viewport: { width: w, height: hh }, deviceScaleFactor: 3 });
    await p.setContent(`<body style="margin:0">${svg(w, hh, s)}</body>`);
    await p.screenshot({ path: path.join(__dirname, "../export", `${f}.png`) });
  }
  await b.close();
})();
