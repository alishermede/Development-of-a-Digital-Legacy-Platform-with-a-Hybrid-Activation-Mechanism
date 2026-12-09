/**
 * Device benchmark for M10 (10 MB capsule ≤ 3 s on a laptop) and
 * M11 (Argon2id ≤ 2 s on a phone). Median of 10 runs, as in section 9.2.
 * The results are copied by hand into the verification report.
 */
import { encryptField, generateCapsuleKey, splitAndSeal } from "../src/capsule.js";
import { generateIdentity } from "../src/identity.js";
import { argon2id, generateSalt, type KdfParams } from "../src/kdf.js";
import { utf8 } from "../src/encoding.js";

const RUNS = 10;
const MiB = 1024 * 1024;
/** M10 is stated in decimal megabytes: 10 MB = 10,000,000 bytes (not 10 MiB). */
const CAPSULE_BYTES = 10_000_000;

/** Candidate parameter sets; the chosen one becomes DEFAULT_KDF_PARAMS. */
const KDF_CANDIDATES: (KdfParams & { label: string })[] = [
  { label: "19 MiB, 2 it. (минимум)", opsLimit: 2, memLimitBytes: 19 * MiB },
  { label: "32 MiB, 2 it.", opsLimit: 2, memLimitBytes: 32 * MiB },
  { label: "64 MiB, 3 it. (по умолчанию)", opsLimit: 3, memLimitBytes: 64 * MiB },
  { label: "128 MiB, 3 it.", opsLimit: 3, memLimitBytes: 128 * MiB },
];

interface Row {
  name: string;
  runsMs: number[];
  medianMs: number;
  targetMs: number;
}

const rows: Row[] = [];
const $ = (id: string) => document.getElementById(id)!;

function median(xs: number[]): number {
  const s = [...xs].sort((a, b) => a - b);
  const m = Math.floor(s.length / 2);
  return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
}

async function measure(name: string, targetMs: number, fn: () => Promise<unknown>) {
  const runsMs: number[] = [];
  await fn(); // warm-up, not counted (WebAssembly compilation)
  for (let i = 0; i < RUNS; i++) {
    $("status").textContent = `${name}: прогон ${i + 1} из ${RUNS}`;
    await new Promise((r) => setTimeout(r, 30)); // let the page repaint
    const t0 = performance.now();
    await fn();
    runsMs.push(performance.now() - t0);
  }
  const row = { name, runsMs, medianMs: median(runsMs), targetMs };
  rows.push(row);
  render();
}

function render() {
  $("results").innerHTML = "";
  for (const r of rows) {
    const tr = document.createElement("tr");
    const ok = r.medianMs <= r.targetMs;
    const cells = [
      r.name,
      r.medianMs.toFixed(0),
      `${Math.min(...r.runsMs).toFixed(0)}–${Math.max(...r.runsMs).toFixed(0)}`,
      `${ok ? "✓" : "✗"} ≤ ${r.targetMs}`,
    ];
    cells.forEach((text, i) => {
      const td = document.createElement("td");
      td.textContent = text;
      if (i === 3) td.className = ok ? "ok" : "fail";
      tr.appendChild(td);
    });
    $("results").appendChild(tr);
  }
  $("json").textContent = JSON.stringify(report(), null, 2);
  ($("copy") as HTMLButtonElement).disabled = rows.length === 0;
}

/**
 * Only the platform and the Bot API version are exported. The WebApp object also
 * holds initData and account details, which must never end up in a report.
 */
function telegramInfo(): { platform: string; version: string } | null {
  const app = (window as { Telegram?: { WebApp?: { platform?: unknown; version?: unknown } } }).Telegram?.WebApp;
  if (!app) return null;
  return { platform: String(app.platform ?? "unknown"), version: String(app.version ?? "unknown") };
}

function report() {
  return {
    date: new Date().toISOString(),
    userAgent: navigator.userAgent,
    telegram: telegramInfo(),
    hardwareConcurrency: navigator.hardwareConcurrency,
    deviceMemoryGb: (navigator as { deviceMemory?: number }).deviceMemory ?? null,
    runs: RUNS,
    capsuleBytes: CAPSULE_BYTES,
    results: rows.map((r) => ({ name: r.name, medianMs: Math.round(r.medianMs), runsMs: r.runsMs.map(Math.round) })),
  };
}

async function runKdf() {
  const password = utf8("correct horse battery staple");
  for (const params of KDF_CANDIDATES) {
    await measure(`Argon2id ${params.label}`, 2000, () => argon2id(password, generateSalt(), params));
  }
}

async function runCapsule() {
  const data = new Uint8Array(CAPSULE_BYTES);
  for (let i = 0; i < data.length; i += 65536) crypto.getRandomValues(data.subarray(i, i + 65536));
  const trusted = await Promise.all([generateIdentity(), generateIdentity(), generateIdentity()]);
  await measure("Шифрование 10 МБ (10 000 000 байт) + разделение 2 из 3 + запечатывание", 3000, async () => {
    const key = generateCapsuleKey();
    await encryptField(key, "bench", "file:1", data);
    await splitAndSeal(key, 2, trusted.map((t) => t.publicKey));
  });
}

function guard(fn: () => Promise<void>) {
  return async () => {
    document.querySelectorAll("button").forEach((b) => (b.disabled = true));
    try {
      await fn();
      $("status").textContent = "Готово.";
    } catch (e) {
      $("status").textContent = `Ошибка: ${(e as Error).message}`;
    } finally {
      document.querySelectorAll("button").forEach((b) => (b.disabled = false));
      ($("copy") as HTMLButtonElement).disabled = rows.length === 0;
    }
  };
}

$("device").textContent = navigator.userAgent;

// WebCrypto and the clipboard work only in a secure context (HTTPS or localhost).
if (!window.isSecureContext || !crypto.subtle) {
  $("status").textContent =
    "Страница открыта не по HTTPS: WebCrypto недоступен, замер невозможен. Откройте ссылку на опубликованный бенчмарк.";
  document.querySelectorAll("button").forEach((b) => (b.disabled = true));
}
$("run-kdf").addEventListener("click", guard(runKdf));
$("run-capsule").addEventListener("click", guard(runCapsule));
$("copy").addEventListener("click", () => navigator.clipboard.writeText(JSON.stringify(report(), null, 2)));
