// M2, part 2: a thief who has only the stolen files and the public source code tries to read the capsules.
//   node attack.mjs <directory with dump.sql, data.tar, *.log> [--extra <text file>] [--guess <password>]
//
// Every 32-byte value of the stolen files is tried as a key. What opens gives new values, which are tried too, until
// nothing new opens. --extra adds what somebody else held, such as a recovery key or the key of a phone, and goes
// through exactly the same steps: with it the program must succeed, otherwise its failure without it proves nothing.
// --guess tries one master password. The result is one JSON object on the standard output.
import { createDecipheriv, hkdfSync } from "node:crypto";
import { readdirSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";
import { parseArgs } from "node:util";
import { core } from "../lib/crypto-core.mjs";
import { readDump } from "./dump.mjs";

const { positionals, values: options } = parseArgs({
  allowPositionals: true,
  options: { extra: { type: "string" }, guess: { type: "string" } },
});
const directory = positionals[0];
const cryptoCore = path.resolve(import.meta.dirname, "../../../src/crypto-core/package.json");
const sodium = createRequire(cryptoCore)("libsodium-wrappers-sumo");
await sodium.ready;

const started = Date.now();
const hex = (bytes) => Buffer.from(bytes).toString("hex");
const attempts = { decryptions: 0, derivedKeys: 0, privateKeys: 0, shareCombinations: 0, passwords: 0 };
const opened = [];

// ---- What there is to open

const tables = readDump(readFileSync(path.join(directory, "dump.sql"), "utf8"));
const rows = (name) => tables.get(name).rows;

/** Ciphertexts of AES-GCM with the context that the crypto core binds to them. */
const ciphertexts = [];
function addCiphertext(what, bytes, purpose, objectId, field) {
  const ad = Buffer.from(`\x01dl/aead/${purpose}\0${objectId}\0${field}`, "utf8");
  ciphertexts.push({ what, bytes, ad, context: { purpose, objectId, field }, open: false });
}
for (const table of ["owner", "pending_registration"]) {
  for (const row of rows(table)) {
    const id = row.id ?? row.owner_id;
    addCiphertext("account key (password)", row.encrypted_account_key, "account-key", id, "password");
    addCiphertext("account key (recovery)", row.encrypted_account_key_by_recovery_key, "account-key", id, "recovery");
    addCiphertext("owner's private key", row.encrypted_private_key, "private-key", id, "ed25519");
  }
}
for (const row of rows("capsule")) {
  addCiphertext("capsule key", row.owner_wrapped_key, "capsule-key", row.id, "owner");
  addCiphertext("title", row.encrypted_title, "capsule", row.id, "title");
}
for (const row of rows("capsule_content")) addCiphertext("content", row.content, "capsule", row.capsule_id, "content");

/** Sealed boxes with the shares of the capsule keys, and every public key a box could be sealed to. */
const sealed = [
  ...rows("sealed_share").map((row) => ({ what: "share of a trusted person", ...row })),
  ...rows("confirmation_share").map((row) => ({ what: "share for a recipient", ...row })),
].map((row) => ({ what: row.what, capsuleId: row.capsule_id, bytes: row.sealed_share, open: false }));
const publicKeys = new Map();
for (const { columns, rows } of tables.values())
  for (const column of Object.keys(columns).filter((name) => /public_key$|^sealed_to_key$/.test(name)))
    for (const row of rows) if (row[column]) publicKeys.set(hex(row[column]), row[column]);
const curveKeys = new Map();
for (const key of publicKeys.values()) curveKeys.set(hex(sodium.crypto_sign_ed25519_pk_to_curve25519(key)), key);

const shares = new Map(rows("capsule").map((row) => [row.id, []]));
let sharesOpened = 0;

// ---- One value

function tryKey(key, origin, isTarget = () => true) {
  // Only AES-256 is in the source code. Shorter values are tried as AES-128 and AES-192 keys all the same.
  const algorithm = `aes-${key.length * 8}-gcm`;
  for (const target of ciphertexts) {
    if (target.open || !isTarget(target)) continue;
    attempts.decryptions++;
    const { bytes, ad } = target;
    const decipher = createDecipheriv(algorithm, key, bytes.subarray(1, 13));
    decipher.setAAD(ad);
    decipher.setAuthTag(bytes.subarray(-16));
    const plain = decipher.update(bytes.subarray(13, -16));
    try {
      decipher.final();
    } catch {
      continue;
    }
    succeed(target, plain, origin);
  }
}
function succeed(target, plain, origin) {
  target.open = true;
  target.plain = Buffer.from(plain);
  opened.push({ what: target.what, by: origin });
  // An opened key is a new value to try. The title and the content are the goal.
  if (target.context.purpose !== "capsule") addWindows(target.plain, target.what);
}

/** The derivations that need no human secret, and the ciphertext that the derived key is meant for, if any. */
const DERIVATIONS = new Map([
  [core.INFO_ENCRYPTION, "password"],
  [core.INFO_RECOVERY, "recovery"],
  [core.INFO_AUTHENTICATION, null],
  [core.INFO_RECOVERY_AUTH, null],
]);
/**
 * As a key directly for every ciphertext, as the input of the derivations, and as a private key. A value from the
 * dump or a log is derived in all four ways for every ciphertext. The hundreds of thousands of values from the data
 * files are derived only for the ciphertext that the source code uses the derived key for.
 */
function tryValue(value, origin, fromFile) {
  tryKey(value, origin);
  for (const [info, field] of DERIVATIONS) {
    if (fromFile && !field) continue;
    attempts.derivedKeys++;
    const isTarget = (target) => !fromFile || target.context.field === field;
    tryKey(Buffer.from(hkdfSync("sha256", value, "", info, 32)), `${origin}, derived with ${info}`, isTarget);
  }
  if (value.length === 32) tryPrivateKey(value, origin);
}

/**
 * A sealed box opens only with the private key of the public key it was sealed to. So a value is tried by computing
 * its public key and looking it up among all public keys of the dump; only a match has to open boxes.
 */
function tryPrivateKey(value, origin) {
  attempts.privateKeys += 2;
  const pair = sodium.crypto_sign_seed_keypair(value);
  if (publicKeys.has(hex(pair.publicKey)))
    openBoxes(pair.publicKey, sodium.crypto_sign_ed25519_sk_to_curve25519(pair.privateKey), origin);
  const known = curveKeys.get(hex(sodium.crypto_scalarmult_base(value)));
  if (known) openBoxes(known, value, origin);
}
function openBoxes(publicKey, secret, origin) {
  const curveKey = sodium.crypto_sign_ed25519_pk_to_curve25519(publicKey);
  opened.push({ what: "private key of a registered public key", by: origin });
  for (const box of sealed) {
    if (box.open) continue;
    try {
      const share = sodium.crypto_box_seal_open(box.bytes, curveKey, secret);
      box.open = true;
      opened.push({ what: box.what, by: origin });
      shares.get(box.capsuleId).push(share);
      sharesOpened++;
      // With k = 1 a share is the capsule key itself.
      addWindows(Buffer.from(share), box.what);
    } catch {
      // Sealed to another key.
    }
  }
}

// ---- All values

const seen = { 16: new Set(), 24: new Set(), 32: new Set() };
const queue = [];
function addValue(bytes, origin, fromFile = false) {
  const known = seen[bytes.length];
  const name = bytes.toString("latin1");
  if (known.has(name)) return;
  known.add(name);
  queue.push([Buffer.from(bytes), origin, fromFile]);
}
/** Every 16, 24 and 32 bytes in a row. */
function addWindows(bytes, origin) {
  for (const length of [16, 24, 32])
    for (let start = 0; start + length <= bytes.length; start++) addValue(bytes.subarray(start, start + length), origin);
}
/** Values written as text: hex, base64 and base64url, UUIDs, and base32 in groups, as the recovery key is shown. */
function addText(text, origin) {
  for (const [run] of text.matchAll(/[0-9a-fA-F]{32,}/g)) addWindows(Buffer.from(run.slice(run.length % 2), "hex"), origin);
  for (const [run] of text.matchAll(/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/g))
    addValue(Buffer.from(run.replaceAll("-", ""), "hex"), origin);
  for (const [run] of text.matchAll(/[A-Za-z0-9+/_-]{22,}/g)) {
    // Hex is read above. A run may begin inside a group of four characters.
    if (/^[0-9a-fA-F]+$/.test(run)) continue;
    for (const skip of [0, 1, 2, 3]) addWindows(Buffer.from(run.slice(skip), "base64"), origin);
  }
  for (const [run] of text.matchAll(/[A-Z2-7]{4}(-[A-Z2-7]{4}){12}/g))
    addWindows(Buffer.from(core.fromBase32(run)), origin);
}

/**
 * The windows of a binary file that could be a random key: 32 bytes with at least 22 different values. A random key
 * has fewer with a probability of 7 in 100 million; text, zeros and page headers have fewer almost always.
 */
const DIFFERENT = 22;
async function tryFile(data, origin) {
  const counts = new Uint16Array(256);
  let different = 0;
  for (let end = 0; end < data.length; end++) {
    if (counts[data[end]]++ === 0) different++;
    if (end >= 32 && --counts[data[end - 32]] === 0) different--;
    if (end >= 31 && different >= DIFFERENT) addValue(data.subarray(end - 31, end + 1), origin, true);
    if (queue.length >= 10_000) await drain();
  }
}

/** The goal: every title and every content. */
const goal = ciphertexts.filter((target) => target.context.purpose === "capsule");
const done = () => goal.every((target) => target.open);
async function drain() {
  while (queue.length && !done()) {
    // Newest first: a value from something just opened is tried before the rest of a file.
    const [value, origin, fromFile] = queue.pop();
    const before = sharesOpened;
    tryValue(value, origin, fromFile);
    if (sharesOpened > before) await combineShares();
  }
  queue.length = 0;
}

/**
 * Rebuilds the capsule key from the opened shares. Also from the stored boxes as if they were open: every k boxes of
 * a capsule, alone and together with opened shares, with the share read at every possible place of the box.
 */
async function combineShares() {
  const SHARE_BYTES = 33;
  for (const set of rows("share_set")) {
    const title = ciphertexts.find((c) => c.what === "title" && c.context.objectId === set.capsule_id);
    if (title.open || set.scheme !== "shamir") continue;
    const [k, n] = [Number(set.k), Number(set.n)];
    const own = shares.get(set.capsule_id);
    const boxes = sealed.filter((box) => box.capsuleId === set.capsule_id && !box.open);
    const places = Math.min(...boxes.map((box) => box.bytes.length)) - SHARE_BYTES;
    const lists = [own];
    for (let start = 0; start <= places && boxes.length; start++) {
      const asIfOpen = boxes.map((box) =>
        core.encodeShare({ version: 1, scheme: core.Scheme.Shamir, k, n, data: box.bytes.subarray(start, start + SHARE_BYTES) }));
      lists.push([...own, ...asIfOpen]);
    }
    for (const list of lists) {
      if (list.length < k) continue;
      const check = async (candidate) => {
        attempts.shareCombinations++;
        return core.canDecrypt(await core.importAesKey(candidate), title.bytes, title.context);
      };
      const found = await core.reconstructKey(list, check).catch((error) => {
        if (!(error instanceof core.ReconstructionError)) throw error;
      });
      if (!found) continue;
      opened.push({ what: "capsule key", by: `${k} shares` });
      addValue(Buffer.from(found.key), "capsule key from shares");
      break;
    }
  }
}

// ---- The attack

if (options.extra) addText(readFileSync(options.extra, "utf8"), "extra");
await drain();

let guess;
if (options.guess !== undefined) {
  for (const owner of rows("owner")) {
    const params = { opsLimit: Number(owner.kdf_ops_limit), memLimitBytes: Number(owner.kdf_mem_limit_bytes) };
    const before = performance.now();
    const { encryptionKey } = await core.deriveOwnerKeys(options.guess, owner.kdf_salt, params);
    attempts.passwords++;
    guess = { ...params, milliseconds: Math.round(performance.now() - before) };
    const target = ciphertexts.find((c) => c.context.objectId === owner.id && c.context.field === "password");
    const plain = await core.unwrapAccountKeyWithPassword(target.bytes, encryptionKey, owner.id).catch(() => null);
    if (plain) succeed(target, plain, "guessed master password");
  }
  await drain();
}

for (const { rows } of tables.values())
  for (const row of rows)
    for (const [column, value] of Object.entries(row)) {
      if (Buffer.isBuffer(value)) addWindows(value, `dump, ${column}`);
      else if (value !== null) addText(value, `dump, ${column}`);
    }
await drain();
const files = readdirSync(directory).sort();
const sizes = {};
for (const file of files) {
  const data = readFileSync(path.join(directory, file));
  sizes[file] = data.length;
  if (done()) continue;
  if (file.endsWith(".tar")) await tryFile(data, file);
  else addText(data.toString("utf8"), file);
  await drain();
}
await combineShares();
await drain();

// ---- The result

const plainOf = (what, id) => ciphertexts.find((c) => c.what === what && c.context.objectId === id && c.open)?.plain;
const capsules = rows("capsule").map(({ id }) => {
  const content = plainOf("content", id);
  const bundle = content && core.decodeBundle(content);
  return {
    title: plainOf("title", id)?.toString("utf8") ?? null,
    text: bundle?.text ?? null,
    files: bundle?.files.map(({ name, data }) => ({ name, base64: Buffer.from(data).toString("base64") })) ?? null,
  };
});
/** Keys that were opened: the checks search all places for them too. */
const keys = Object.fromEntries(
  ciphertexts.filter((c) => c.open && c.context.purpose !== "capsule").map((c) => [c.what, hex(c.plain)]),
);
const readable = {};
for (const [name, { columns, rows }] of tables) {
  if (!rows.length) continue;
  const binary = Object.keys(columns).filter((column) => columns[column] === "bytea");
  readable[name] = {
    rows: rows.length,
    open: Object.keys(columns).filter((column) => !binary.includes(column) && rows.some((row) => row[column] !== null)),
    binary: Object.fromEntries(binary.map((column) => [column, rows.map((row) => row[column]?.length ?? null)])),
  };
}
console.log(JSON.stringify({
  seconds: Math.round((Date.now() - started) / 1000),
  sizes,
  targets: { ciphertexts: ciphertexts.length, sealedBoxes: sealed.length, publicKeys: publicKeys.size },
  values: Object.fromEntries(Object.entries(seen).map(([length, set]) => [length, set.size])),
  attempts,
  guess,
  opened,
  sharesOpened: [...shares.values()].flat().map(hex),
  keys,
  capsules,
  readable,
}, null, 2));
