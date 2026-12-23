// E6, M2 (part 2) and M5 on the files that take.mjs saved in state/stolen. Needs no stand; run.sh does everything.
//   node --test tests/e2e/stolen/stolen-database.test.mjs
import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { hkdfSync, randomBytes } from "node:crypto";
import { copyFileSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { before, describe, test } from "node:test";
import { fileURLToPath } from "node:url";
import { core } from "../lib/crypto-core.mjs";
import { readDump } from "./dump.mjs";
import { find, forms } from "./search.mjs";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const STOLEN = path.join(HERE, "../state/stolen");
const MOMENTS = ["armed", "waiting", "released"];
const file = (...parts) => path.join(STOLEN, ...parts);
const json = (name) => JSON.parse(readFileSync(file(name), "utf8"));
const facts = json("facts.json");
const secrets = json("secrets.json");
const recoveryBytes = Buffer.from(core.parseRecoveryKey(secrets.recoveryKey));
/** The Ed25519 secret keys as the simulated phones hold them: 32 secret bytes, then the public key. */
const phoneKeys = Object.fromEntries(Object.entries(secrets.phones).map(([name, storage]) =>
  [name, Buffer.from(JSON.parse(storage.mura_identity_v1).secretKey, "base64")]));

const report = { ...facts, places: {}, attack: {}, controls: {}, search: {} };
const save = () => writeFileSync(file("report.json"), JSON.stringify(report, null, 2));
const CHECKS = file("checks");
rmSync(CHECKS, { recursive: true, force: true });
mkdirSync(CHECKS);

/** Runs the attack as a program of its own. It gets the stolen directory and nothing else, except in the controls. */
function attack(directory, { extra, guess } = {}) {
  const options = [];
  if (extra !== undefined) {
    const extraFile = path.join(CHECKS, `extra-${randomBytes(4).toString("hex")}.txt`);
    writeFileSync(extraFile, extra);
    options.push("--extra", extraFile);
  }
  if (guess !== undefined) options.push("--guess", guess);
  return new Promise((resolve, reject) => {
    execFile(process.execPath, [path.join(HERE, "attack.mjs"), directory, ...options], { maxBuffer: 2 ** 26 },
      (error, stdout) => (error ? reject(error) : resolve(JSON.parse(stdout))));
  });
}
const summary = ({ seconds, sizes, targets, values, attempts, guess, opened }) =>
  ({ seconds, sizes, targets, values, attempts, guess, opened });

function assertNothingOpened(result) {
  assert.deepEqual(result.capsules, [{ title: null, text: null, files: null }]);
  assert.deepEqual(result.keys, {});
}
function assertAllRead(result) {
  assert.equal(result.capsules.length, 1);
  const [capsule] = result.capsules;
  assert.equal(capsule.title, secrets.title);
  assert.equal(capsule.text, secrets.text);
  assert.equal(capsule.files[0].name, secrets.fileName);
  assert.ok(Buffer.from(capsule.files[0].base64, "base64").includes(Buffer.from(secrets.fileBytes, "base64")));
}

/** Keys that never leave the devices, known only from the controls; the search looks for them too. */
const openedKeys = {};

describe("controls: the same program reads the capsule when it gets a missing key", () => {
  const control = (name, moment, options, check = () => {}) =>
    test(name, async () => {
      const result = await attack(file(moment), options);
      assertAllRead(result);
      check(result);
      report.controls[name] = { moment, ...summary(result) };
      save();
    });

  control("the recovery key", "armed", { extra: secrets.recoveryKey }, (result) => {
    assert.deepEqual(Object.keys(result.keys).sort(), ["account key (recovery)", "capsule key", "owner's private key"]);
    for (const [name, value] of Object.entries(result.keys)) openedKeys[name] = Buffer.from(value, "hex");
  });
  control("the phones of k = 2 trusted persons", "armed", {
    extra: ["trusted A", "trusted B"].map((name) => JSON.stringify(secrets.phones[name])).join("\n"),
  }, (result) => {
    assert.equal(result.sharesOpened.length, 2);
    result.sharesOpened.forEach((share, index) => (openedKeys[`open share ${index + 1}`] = Buffer.from(share, "hex")));
  });
  for (const moment of ["waiting", "released"])
    control(`the recipient's phone, ${moment}`, moment, { extra: JSON.stringify(secrets.phones.recipient) });
  control("the right master password as the only guess", "armed", { guess: secrets.password });

  test("a key planted in a log or in the data files is found and used", async () => {
    const plant = async (name, change) => {
      const directory = path.join(CHECKS, name);
      mkdirSync(directory);
      copyFileSync(file("armed", "dump.sql"), path.join(directory, "dump.sql"));
      change(directory);
      const result = await attack(directory);
      assertAllRead(result);
      report.controls[name] = summary(result);
      save();
      return result.opened[0].by;
    };
    const inLog = (text) => (directory) => writeFileSync(path.join(directory, "backend.log"), `INFO key=${text}; done\n`);
    const info = core.INFO_RECOVERY;
    assert.equal(await plant("planted in a log, base64", inLog(recoveryBytes.toString("base64"))),
      `backend.log, derived with ${info}`);
    assert.equal(await plant("planted in a log, hex", inLog(recoveryBytes.toString("hex"))),
      `backend.log, derived with ${info}`);
    const inData = (directory) => {
      const data = readFileSync(file("armed", "data.tar"));
      const middle = Math.floor(data.length / 2) + 1;
      writeFileSync(path.join(directory, "data.tar"),
        Buffer.concat([data.subarray(0, middle), recoveryBytes, data.subarray(middle)]));
    };
    assert.equal(await plant("planted in the data files", inData), `data.tar, derived with ${info}`);
  });
});

describe("M2: the stolen files alone open nothing", { concurrency: true }, () => {
  for (const moment of MOMENTS)
    test(moment, async () => {
      const result = await attack(file(moment));
      report.attack[moment] = summary(result);
      if (moment === "released") report.readable = result.readable;
      save();
      assertNothingOpened(result);
      assert.deepEqual(result.opened, []);
      assert.equal(result.targets.sealedBoxes, moment === "armed" ? 3 : 5);
    });

  test("the phone of k - 1 = 1 trusted person is not enough", async () => {
    const result = await attack(file("armed"), { extra: JSON.stringify(secrets.phones["trusted A"]) });
    report.attack["armed, with one trusted phone"] = summary(result);
    save();
    assertNothingOpened(result);
    assert.equal(result.sharesOpened.length, 1);
  });
});

describe("M5: the canaries are nowhere outside the devices", () => {
  const places = [
    ...MOMENTS.flatMap((moment) => readdirSync(file(moment)).map((name) => path.join(moment, name))),
    "traffic-browser.bin", "traffic-gateway.tar", "emails.bin", "messages.json",
  ].map((name) => name.replaceAll("\\", "/"));
  /** The places where one of the values is, one file in memory at a time. */
  function placesWith(values, options) {
    const hits = Object.fromEntries(Object.keys(values).map((name) => [name, []]));
    for (const place of places) {
      const data = readFileSync(file(place));
      report.places[place] = data.length;
      for (const [name, variants] of Object.entries(values)) {
        const found = [...new Set(variants.flatMap((value) => find(data, value, options)))];
        if (found.length) hits[name].push(`${place} (${found.join(", ")})`);
      }
    }
    return hits;
  }
  const isIn = (hits, place) => hits.some((hit) => hit.startsWith(place));

  /** Everything the password derives, computed as the crypto core does it. */
  let derived;
  before(async () => {
    const [owner] = readDump(readFileSync(file("armed/dump.sql"), "utf8")).get("owner").rows;
    const params = { opsLimit: Number(owner.kdf_ops_limit), memLimitBytes: Number(owner.kdf_mem_limit_bytes) };
    const master = await core.argon2id(core.utf8(secrets.password), owner.kdf_salt, params);
    const hkdf = (key, info) => Buffer.from(hkdfSync("sha256", key, "", info, 32));
    derived = {
      master: Buffer.from(master),
      encryption: hkdf(master, core.INFO_ENCRYPTION),
      recoveryWrapping: hkdf(recoveryBytes, core.INFO_RECOVERY),
      authentication: hkdf(master, core.INFO_AUTHENTICATION),
      recoveryAuthentication: hkdf(recoveryBytes, core.INFO_RECOVERY_AUTH),
    };
  });

  test("no canary and no key in any form", () => {
    const compact = secrets.recoveryKey.replaceAll("-", "");
    assert.deepEqual(Object.keys(openedKeys).length, 5, "the controls must have opened the keys");
    const values = {
      "capsule title": [secrets.title],
      "capsule text": [secrets.text],
      "file name": [secrets.fileName],
      "file bytes": [Buffer.from(secrets.fileBytes, "base64")],
      "master password": [secrets.password],
      "recovery key": [secrets.recoveryKey, compact, compact.toLowerCase(), recoveryBytes],
      ...Object.fromEntries(Object.entries(phoneKeys).map(([name, key]) =>
        [`key of the phone, ${name}`, [key, key.subarray(0, 32)]])),
      "account key": [openedKeys["account key (recovery)"]],
      "owner's private key": [openedKeys["owner's private key"], openedKeys["owner's private key"].subarray(0, 32)],
      "capsule key": [openedKeys["capsule key"]],
      // Without the 4 bytes of the header.
      "open share 1": [openedKeys["open share 1"].subarray(4)],
      "open share 2": [openedKeys["open share 2"].subarray(4)],
      "Argon2id output": [derived.master],
      "encryption key": [derived.encryption],
      "recovery wrapping key": [derived.recoveryWrapping],
    };
    const hits = placesWith(values);
    report.search.secrets = hits;
    save();
    assert.deepEqual(Object.values(hits).flat(), []);
  });

  test("the authentication keys are only in the requests that send them", () => {
    const hits = placesWith({
      "authentication key": [derived.authentication],
      "recovery authentication key": [derived.recoveryAuthentication],
    });
    report.search.authenticationKeys = hits;
    save();
    for (const found of Object.values(hits)) {
      assert.ok(isIn(found, "traffic-browser.bin") && isIn(found, "traffic-gateway.tar"));
      assert.deepEqual(found.filter((hit) => !hit.startsWith("traffic-")), []);
    }
  });

  test("control: what is stored or sent openly is found in the same places", () => {
    const { ownerName, email, ownerPhone, persons } = facts.open;
    const hits = placesWith({
      "owner's name": [ownerName],
      "owner's email": [email],
      "owner's phone": [ownerPhone],
      "trusted person's name": [persons[0].name],
      "recipient's name": [persons[3].name],
      "recipient's phone": [persons[3].phone],
      "recipient's Telegram ID": [String(persons[3].telegramId)],
    }, { shortForms: "skip" });
    report.search.open = hits;
    save();
    for (const found of Object.values(hits))
      for (const moment of MOMENTS)
        for (const name of ["dump.sql", "data.tar"]) assert.ok(isIn(found, `${moment}/${name}`), `${moment}/${name}`);
    for (const place of ["traffic-browser.bin", "traffic-gateway.tar", "messages.json"])
      assert.ok(isIn(hits["owner's name"], place), place);
    assert.ok(isIn(hits["owner's email"], "emails.bin"));
    // The logs hold none of these values; known lines show that they are the logs of this run.
    const lines = {
      backend: "Started Application",
      web: "server running",
      postgres: "ready to accept connections",
      mailpit: "[smtpd] starting",
    };
    for (const moment of MOMENTS)
      for (const [service, line] of Object.entries(lines))
        assert.ok(readFileSync(file(moment, `${service}.log`), "utf8").includes(line), `${moment}/${service}.log`);
  });

  test("control: nothing of the traffic is missing", () => {
    // Chrome does not show the body of a request made from a Blob. The gateway has it: the uploaded ciphertext,
    // as it is in the database, is there byte by byte.
    for (const missing of facts.notRecorded) assert.match(missing, /PUT \/api\/v1\/capsules\/[\w-]+\/content: 0 of \d+/);
    const [content] = readDump(readFileSync(file("armed/dump.sql"), "utf8")).get("capsule_content").rows;
    assert.ok(readFileSync(file("traffic-gateway.tar")).includes(content.content));
  });

  test("control: a planted value is found in every form", () => {
    const around = (needle) => Buffer.concat([randomBytes(9), needle, randomBytes(9)]);
    for (const value of [randomBytes(41), `проба "Canary" ${randomBytes(12).toString("hex")}`]) {
      for (const [form, needle] of forms(value)) assert.ok(find(around(needle), value).includes(form), form);
      for (const lead of [0, 1, 2])
        for (const encoding of ["base64", "base64url"]) {
          const text = Buffer.concat([randomBytes(lead), Buffer.from(value), randomBytes(8)]).toString(encoding);
          assert.ok(find(Buffer.from(text), value).length, `${encoding} after ${lead} bytes`);
        }
    }
  });
});
