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
const summary = ({ seconds, sizes, targets, values, attempts, guess, opened, looseShares }) =>
  ({ seconds, sizes, targets, values, attempts, guess, opened, looseShares });

function assertNothingOpened(result) {
  assert.deepEqual(result.capsules, [{ title: null, text: null, files: null }]);
  assert.deepEqual(result.keys, {});
  assert.deepEqual(result.looseShares, [], "an opened share lies in the stolen files");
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
/** The opened shares of the trusted persons, as 37 bytes each: A and B from one control, C from another. */
const openedShares = { ab: [], c: undefined };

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
  const phones = (...names) => ({ extra: names.map((name) => JSON.stringify(secrets.phones[name])).join("\n") });
  control("the phones of k = 2 trusted persons", "armed", phones("trusted A", "trusted B"), (result) => {
    assert.equal(result.sharesOpened.length, 2);
    openedShares.ab = result.sharesOpened.map((share) => Buffer.from(share, "hex"));
  });
  control("the phones of trusted persons B and C", "armed", phones("trusted B", "trusted C"), (result) => {
    assert.equal(result.sharesOpened.length, 2);
    const others = result.sharesOpened.map((share) => Buffer.from(share, "hex"))
      .filter((share) => !openedShares.ab.some((known) => known.equals(share)));
    assert.equal(others.length, 1, "one of the two is the share of C");
    [openedShares.c] = others;
  });
  for (const moment of ["waiting", "released"])
    control(`the recipient's phone, ${moment}`, moment, { extra: JSON.stringify(secrets.phones.recipient) });
  control("the right master password as the only guess", "armed", { guess: secrets.password });

  // Planted values. Each is put into a copy of the armed dump; the attack must find it and read the capsule.
  const planted = (name, change, check, options) =>
    test(name, async () => {
      const directory = path.join(CHECKS, name);
      mkdirSync(directory);
      copyFileSync(file("armed", "dump.sql"), path.join(directory, "dump.sql"));
      change(directory);
      const result = await attack(directory, options);
      assertAllRead(result);
      check(result);
      report.controls[name] = summary(result);
      save();
    });
  const inLog = (text) => (directory) => writeFileSync(path.join(directory, "backend.log"), `INFO key=${text()}; done\n`);
  const inDataFiles = (bytes) => (directory) => {
    const data = readFileSync(file("armed", "data.tar"));
    const middle = Math.floor(data.length / 2) + 1;
    writeFileSync(path.join(directory, "data.tar"),
      Buffer.concat([data.subarray(0, middle), Buffer.from(bytes()), data.subarray(middle)]));
  };
  /** Appends the bytes to the first binary value of the sessions, as the dump writes it. */
  const inColumn = (bytes) => (directory) => {
    const dump = readFileSync(file("armed", "dump.sql"), "utf8");
    const firstValue = /(COPY public\.owner_session \(.*\n.*?\\\\x[0-9a-f]+)/;
    const changed = dump.replace(firstValue, `$1${bytes().toString("hex")}`);
    assert.notEqual(changed, dump);
    writeFileSync(path.join(directory, "dump.sql"), changed);
  };

  const byRecoveryKey = (where) => (result) =>
    assert.equal(result.opened[0].by, `${where}, derived with ${core.INFO_RECOVERY}`);
  const recoveryKeyWritten = {
    "base64": () => recoveryBytes.toString("base64"),
    "hex": () => recoveryBytes.toString("hex"),
    "lower case without dashes": () => secrets.recoveryKey.replaceAll("-", "").toLowerCase(),
    "as a Java byte array": () => `[${new Int8Array(recoveryBytes).join(", ")}]`,
  };
  for (const [form, text] of Object.entries(recoveryKeyWritten))
    planted(`recovery key in a log, ${form}`, inLog(text), byRecoveryKey("backend.log"));
  planted("recovery key raw in the data files", inDataFiles(() => recoveryBytes), byRecoveryKey("data.tar"));

  for (const encoding of ["hex", "base64"])
    planted(`capsule key as ${encoding} text in the data files`,
      inDataFiles(() => ` ${openedKeys["capsule key"].toString(encoding)} `),
      (result) => assert.equal(result.opened[0].by, "data.tar"));

  // Shares of k = 2 trusted persons, already opened, lying around.
  const written = (encoding) => () => openedShares.ab.map((share) => share.toString(encoding)).join(", ");
  const together = () => Buffer.concat(openedShares.ab);
  const foundAt = (where) => (result) => {
    assert.deepEqual(result.looseShares.map(({ share }) => share).sort(),
      openedShares.ab.map((share) => share.toString("hex")).sort());
    for (const share of result.looseShares) assert.equal(share.where, where);
  };
  planted("two opened shares in a log, base64", inLog(written("base64")), foundAt("backend.log"));
  planted("two opened shares in a log, hex", inLog(written("hex")), foundAt("backend.log"));
  planted("two opened shares in a column of the dump", inColumn(together), foundAt("dump, token_hash"));
  planted("two opened shares raw in the data files", inDataFiles(together), foundAt("data.tar"));
  planted("the opened share of C in a log, with the phone of A", inLog(() => openedShares.c.toString("base64")),
    (result) => {
      assert.equal(result.sharesOpened.length, 1);
      assert.deepEqual(result.looseShares, [{ share: openedShares.c.toString("hex"), where: "backend.log" }]);
    }, phones("trusted A"));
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
  function placesWith(values, options, among = places) {
    const hits = Object.fromEntries(Object.keys(values).map((name) => [name, []]));
    for (const place of among) {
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
    assert.equal(Object.keys(openedKeys).length, 3, "the controls must have opened the keys");
    assert.ok(openedShares.ab.length === 2 && openedShares.c, "the controls must have opened the three shares");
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
      ...Object.fromEntries([...openedShares.ab, openedShares.c].map((share, index) =>
        [`opened share of trusted ${index < 2 ? index + 1 : "C"}`, [share.subarray(4)]])),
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

  test("no token and no secret of the server is in a log", () => {
    assert.deepEqual(Object.keys(secrets.tokens).sort(), ["DL_CSRF", "DL_SESSION", "email token",
      "initData of the Mini App", "token in the path of checkins", "token in the path of invitations"]);
    const server = Object.entries(secrets.server).map(([name, value]) => [name, [value]]);
    const logs = places.filter((place) => place.endsWith(".log"));
    const hits = placesWith({ ...secrets.tokens, ...Object.fromEntries(server) }, {}, logs);
    report.search.tokensInLogs = hits;
    save();
    assert.deepEqual(Object.values(hits).flat(), []);
    // They are the real tokens: the requests of the pages carried each of them.
    const sent = placesWith(secrets.tokens, {}, ["traffic-gateway.tar"]);
    for (const [kind, found] of Object.entries(sent)) assert.equal(found.length, 1, kind);
  });

  test("control: the log of the backend holds errors of this cycle; the web server wrote no request", () => {
    for (const moment of MOMENTS) {
      const lines = (service) => readFileSync(file(moment, `${service}.log`), "utf8").split("\n");
      // Written while the database was stopped. A line of the backend starts with its time in UTC.
      const errors = lines("backend").filter((line) =>
        / ERROR .*: Unexpected error/.test(line) && line.slice(0, 19) > facts.cycleStarted.slice(0, 19));
      assert.ok(errors.length, `${moment}: the log of the backend has no error of this cycle`);
      // The backend was stopped too and requests got 502, yet the web server wrote nothing about them: with error
      // pages configured, Caddy logs a failed request at debug level only. So 0 secrets in this log says little. It
      // writes a request when an answer breaks off, which this scenario does not do; tests/docker/web-log.sh does.
      assert.deepEqual(lines("web").filter((line) => line.includes('"request":')), [], moment);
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

  test("control: every form of a value is found, with the encodings written out here", () => {
    const around = (needle) => Buffer.concat([randomBytes(9), Buffer.from(needle), randomBytes(9)]);
    // The expected texts were made with Python, not with the code under test. After 0, 1 and 2 bytes: base64 and
    // base64url of the value between other bytes.
    const binary = Buffer.from("fbefbeffffff00010203047f8081fefd", "hex");
    const text = 'Ключ "A b" \\ 1/2?';
    const vectors = [
      [binary, {
        "raw": binary,
        "hex": "fbefbeffffff00010203047f8081fefd",
        "HEX": "FBEFBEFFFFFF00010203047F8081FEFD",
        "base64 at 0": "++++////AAECAwR/gIH+/Xp6eno=",
        "base64url at 0": "----____AAECAwR_gIH-_Xp6eno",
        "base64 at 1": "ePvvvv///wABAgMEf4CB/v16enp6",
        "base64url at 1": "ePvvvv___wABAgMEf4CB_v16enp6",
        "base64 at 2": "eHn7777///8AAQIDBH+Agf79enp6eg==",
        "base64url at 2": "eHn7777___8AAQIDBH-Agf79enp6eg",
        "byte array": "[-5, -17, -66, -1, -1, -1, 0, 1, 2, 3, 4, 127, -128, -127, -2, -3]",
        "byte array, unsigned": "[251,239,190,255,255,255,0,1,2,3,4,127,128,129,254,253]",
      }],
      [text, {
        "raw": Buffer.from("d09ad0bbd18ed187202241206222205c20312f323f", "hex"),
        "hex": "d09ad0bbd18ed187202241206222205c20312f323f",
        "HEX": "D09AD0BBD18ED187202241206222205C20312F323F",
        "base64 at 0": "0JrQu9GO0YcgIkEgYiIgXCAxLzI/enp6eg==",
        "base64url at 0": "0JrQu9GO0YcgIkEgYiIgXCAxLzI_enp6eg",
        "base64 at 1": "eNCa0LvRjtGHICJBIGIiIFwgMS8yP3p6eno=",
        "base64url at 1": "eNCa0LvRjtGHICJBIGIiIFwgMS8yP3p6eno",
        "base64 at 2": "eHnQmtC70Y7RhyAiQSBiIiBcIDEvMj96enp6",
        "base64url at 2": "eHnQmtC70Y7RhyAiQSBiIiBcIDEvMj96enp6",
        "byte array": "-48, -102, -48, -69, -47, -114, -47, -121, 32, 34, 65, 32, 98, 34, 32, 92, 32, 49, 47, 50, 63",
        "byte array, unsigned": "208,154,208,187,209,142,209,135,32,34,65,32,98,34,32,92,32,49,47,50,63",
        "url": "%D0%9A%D0%BB%D1%8E%D1%87%20%22A%20b%22%20%5C%201%2F2%3F",
        "form": "%D0%9A%D0%BB%D1%8E%D1%87+%22A+b%22+%5C+1%2F2%3F",
        "utf-16": Buffer.from("1a043b044e04470420002200410020006200220020005c00200031002f0032003f00", "hex"),
        "json": String.raw`Ключ \"A b\" \\ 1/2?`,
        "json, ascii only": String.raw`\u041a\u043b\u044e\u0447 \"A b\" \\ 1/2?`,
      }],
    ];
    for (const [value, expected] of vectors) {
      assert.deepEqual([...forms(value).keys()].sort(), Object.keys(expected).sort(), "a form without a vector");
      for (const [form, written] of Object.entries(expected))
        assert.ok(find(around(written), value).includes(form), form);
    }
  });
});
