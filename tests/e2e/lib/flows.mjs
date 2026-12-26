// The steps that both tests share.
import assert from "node:assert/strict";

/** An owner with both channels, three trusted persons (k = 2), one recipient and one capsule; checks are running. */
export async function prepare(run, { owner: options, names, capsule }) {
  const owner = run.owner(options);
  await owner.register();
  await owner.login();
  await owner.setName();
  await owner.linkTelegram();
  await owner.linkPhone();
  run.log("the owner registered, logged in and linked Telegram and the phone");

  const persons = [];
  for (const name of names) persons.push(await run.person(name));
  const trusted = persons.slice(0, 3);
  const recipient = persons[3];
  for (const person of trusted) await owner.addPerson(person, "Доверенное лицо");
  await owner.addPerson(recipient, "Получатель");
  await owner.settings({ k: 2, checkInIntervalDays: 7, waitingPeriodDays: 3 });
  run.log("4 persons accepted, their codes were compared");

  await owner.createCapsule({ ...capsule, recipients: [recipient] });
  await owner.arm();
  assert.equal(await owner.state(), "ACTIVE");
  run.log("the capsule is saved, checks are running");
  return { owner, trusted, recipient, capsule };
}

/** The owner stays silent and two trusted persons confirm: the waiting period begins. */
export async function silenceAndConfirm(run, owner, confirming, beforeConfirmations = async () => {}) {
  await owner.nextEvent();
  assert.equal(await owner.state(), "CHECK_IN_PENDING");
  run.log("silence:", (await owner.eventsUntil("AWAITING_CONFIRMATION")).join(", "));
  await beforeConfirmations();
  for (const [index, person] of confirming.entries()) {
    const mini = await person.openFromChat();
    await mini.confirm(owner.name);
    await mini.close();
    assert.equal(await owner.state(), index === 0 ? "AWAITING_CONFIRMATION" : "WAITING_PERIOD");
  }
  run.log("two confirmations, the waiting period runs");
}

/** Before the release nothing can be opened; after it the recipient reads exactly what the owner wrote. */
export async function releaseAndOpen(run, { owner, recipient, capsule }) {
  const early = await recipient.openMini();
  assert.equal(await early.openable(), 0);
  await early.close();
  const after = await recipient.lastMessageId();
  run.log("waiting:", (await owner.eventsUntil("RELEASED")).join(", "));
  await recipient.waitMessage(/./, { after });
  const mini = await recipient.openFromChat();
  const opened = await mini.openCapsule();
  assert.equal(opened.title, capsule.title);
  assert.equal(opened.text, capsule.text);
  assert.deepEqual(opened.files.map((file) => file.name), capsule.files.map((file) => file.name));
  for (const [index, file] of opened.files.entries())
    assert.ok(file.bytes.equals(capsule.files[index].buffer), `the file ${file.name} differs`);
  run.log("released; the recipient read the title, the text and the file");
}
