/// <reference types="vite/client" />
/**
 * Device benchmark for M10 (10 MB capsule ≤ 3 s on a laptop) and
 * M11 (Argon2id ≤ 2 s on a phone). Median of 10 runs, as in section 9.2.
 * The results are copied by hand into the verification report.
 */
import { encryptField, generateCapsuleKey, splitAndSeal } from "../src/capsule.js";
import { generateIdentity } from "../src/identity.js";
import { argon2id, generateSalt, type KdfParams } from "../src/kdf.js";
import { toHex, utf8 } from "../src/encoding.js";

/**
 * Telegram passes launch parameters in the URL fragment (tgWebAppPlatform,
 * tgWebAppVersion, tgWebAppData, ...). Only platform and version are kept.
 * tgWebAppData (initData) is never read, and the whole fragment is removed from
 * the address bar so that it cannot end up in a report or a screenshot.
 * No Telegram script is loaded (NFR-SEC-08).
 */
function readTelegramLaunch(): { platform: string; version: string } | null {
  const params = new URLSearchParams(window.location.hash.slice(1));
  const query = new URLSearchParams(window.location.search);
  const platform = params.get("tgWebAppPlatform") ?? query.get("tgWebAppPlatform");
  const version = params.get("tgWebAppVersion") ?? query.get("tgWebAppVersion");
  const launchedFromTelegram = [...params.keys(), ...query.keys()].some((k) => k.startsWith("tgWebApp"));
  if (launchedFromTelegram) history.replaceState(null, "", window.location.pathname);
  if (!launchedFromTelegram) return null;
  return { platform: platform ?? "unknown", version: version ?? "unknown" };
}

const TELEGRAM = readTelegramLaunch();
const BUILD = import.meta.env.VITE_BUILD_COMMIT ?? "local";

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
 * Known-answer self-check before any timing: proves that Argon2id and AES-GCM
 * give the correct result on this device, so a fast time is not a broken computation.
 * Argon2id: reference C implementation value (see test/vectors.test.ts);
 * AES-256-GCM: GCM specification test case 13.
 */
let selfCheck: "pending" | "passed" | "failed" = "pending";

async function runSelfCheck(): Promise<boolean> {
  const a = await argon2id(utf8("password"), utf8("somesaltsomesalt"), { opsLimit: 3, memLimitBytes: 19 * MiB });
  const key = await crypto.subtle.importKey("raw", new Uint8Array(32), { name: "AES-GCM" }, false, ["encrypt"]);
  const g = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv: new Uint8Array(12) }, key, new Uint8Array(0)));
  return (
    toHex(a) === "ad076cfc1bba7680e5017d6afb1e614f8c4dfeb060d4fc7cd59d270be0084755" &&
    toHex(g) === "530f8afbc74536b9a963b4f1c4cb738b"
  );
}

function report() {
  return {
    date: new Date().toISOString(),
    userAgent: navigator.userAgent,
    build: BUILD,
    selfCheck,
    telegram: TELEGRAM,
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
    await splitAndSeal(key, 2, trusted.map((t) => t.publicKey), { capsuleId: "bench", keyVersion: 1, recipients: [] });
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
      setButtons(selfCheck === "passed");
    }
  };
}

function setButtons(enabled: boolean) {
  ($("run-kdf") as HTMLButtonElement).disabled = !enabled;
  ($("run-capsule") as HTMLButtonElement).disabled = !enabled;
  ($("copy") as HTMLButtonElement).disabled = rows.length === 0;
}

$("device").textContent =
  `${navigator.userAgent} · ${TELEGRAM ? `Telegram ${TELEGRAM.platform}, Bot API ${TELEGRAM.version}` : "обычный браузер"} · сборка ${BUILD.slice(0, 7)}`;
setButtons(false);

// WebCrypto and the clipboard work only in a secure context (HTTPS or localhost).
if (!window.isSecureContext || !crypto.subtle) {
  $("status").textContent =
    "Страница открыта не по HTTPS: WebCrypto недоступен, замер невозможен. Откройте ссылку на опубликованный бенчмарк.";
} else {
  $("status").textContent = "Проверка правильности вычислений…";
  runSelfCheck()
    .then((ok) => {
      selfCheck = ok ? "passed" : "failed";
      $("status").textContent = ok
        ? "✓ Проверка пройдена: Argon2id и AES-GCM дают верный результат. Можно начинать замер."
        : "✗ Проверка не пройдена: вычисления на этом устройстве дают неверный результат. Замер невозможен.";
      setButtons(ok);
    })
    .catch((e) => {
      selfCheck = "failed";
      $("status").textContent = `✗ Проверка не выполнена: ${(e as Error).message}`;
    });
}
$("run-kdf").addEventListener("click", guard(runKdf));
$("run-capsule").addEventListener("click", guard(runCapsule));
$("copy").addEventListener("click", () => navigator.clipboard.writeText(JSON.stringify(report(), null, 2)));
