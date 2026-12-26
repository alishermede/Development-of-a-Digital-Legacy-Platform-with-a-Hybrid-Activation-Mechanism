// The whole product on the stand of up.sh: a release, and a cancellation followed by a second release.
//   node --test tests/e2e/full-cycle.test.mjs
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { test } from "node:test";
import { prepare, releaseAndOpen, silenceAndConfirm } from "./lib/flows.mjs";
import { withRun } from "./lib/run.mjs";

const start = (run) =>
  prepare(run, {
    owner: { name: "Арман Тестов" },
    names: ["Доверенный А", "Доверенный Б", "Доверенный В", "Получатель Г"],
    capsule: {
      title: "Письмо семье",
      text: "Первая строка.\nЕкінші жол: сәлем! 🌿",
      files: [{ name: "запись.bin", mimeType: "application/octet-stream", buffer: randomBytes(20_000) }],
    },
  });

test("an answered check-in, silence, two confirmations, the waiting period, the release", () =>
  withRun("release", async (run) => {
    const all = await start(run);
    const { owner, trusted } = all;
    const after = await owner.telegram.lastMessageId();
    await owner.nextEvent();
    const question = await owner.telegram.waitMessage(/./, { after });
    assert.equal(await owner.telegram.press(question), "Спасибо, ответ записан.");
    assert.equal(await owner.state(), "ACTIVE");
    run.log("one check-in was answered in Telegram");
    await silenceAndConfirm(run, owner, trusted.slice(0, 2));
    await releaseAndOpen(run, all);
  }));

test("a cancellation in the waiting period changes the capsule keys; the new shares work", () =>
  withRun("cancel", async (run) => {
    const all = await start(run);
    const { owner, trusted, recipient } = all;
    await silenceAndConfirm(run, owner, trusted.slice(0, 2));
    // A new login: no code counts as compared in it.
    await owner.login();
    await owner.cancel();
    const cancelled = await owner.activation();
    assert.equal(cancelled.state, "ACTIVE");
    assert.equal(cancelled.rekeyRequired, true);
    assert.equal(cancelled.confirmations, 0);
    const mini = await recipient.openMini();
    assert.equal(await mini.openable(), 0);
    await mini.close();

    await owner.waitKeyNotice(/сверьте коды/);
    const asked = await owner.compareAsked(trusted);
    assert.deepEqual(asked.sort(), trusted.map((person) => person.firstName).sort());
    await owner.waitKeyNotice(/Ключи капсул обновлены/);
    const ready = await owner.activation();
    assert.equal(ready.rekeyRequired, false);
    assert.deepEqual(ready.readinessIssues, []);
    assert.deepEqual((await owner.api("GET", "/capsules")).map((capsule) => capsule.keyVersion), [2]);
    run.log("cancelled; the codes were compared again and the capsule has a new key");

    // Another pair: the share of the person who did not confirm before works too.
    await silenceAndConfirm(run, owner, trusted.slice(1));
    await releaseAndOpen(run, all);
  }));
