import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  loginOwner,
  registerOwner,
  type OwnerApi,
  type UnlockedOwner,
} from "./owner-api";
import { CabinetApi } from "./cabinet-api";
import { trustChangeNotes } from "./person-view";
import { testBrowser } from "./test-client";

/** The fixture must not be more lenient than the backend: these rules hid defects of the cabinet. */
const email = "owner@example.test";
const password = "only a local test password";
let mock: MockServer, api: OwnerApi, owner: UnlockedOwner, client: CabinetApi;

beforeEach(async () => {
  mock = await new MockServer().init();
  api = testBrowser(mock).tab();
  await registerOwner(api, email, password);
  owner = await loginOwner(api, email, password);
  mock.owners.get(email).telegramLinked = true;
  await api.request("/account", "PATCH", { name: "Алия" }, true);
  client = new CabinetApi(api, owner);
  const codes = mock.fixtures();
  for (const p of mock.persons) await client.comparePerson(p, codes[p.id]);
}, 15000);
afterEach(() => owner.lock());

const create = (title = "A") =>
  client.create({
    title,
    text: "text",
    files: [],
    recipientIds: [mock.persons[0].id],
    releaseDelayDays: 0,
  });
const arm = () => api.request("/activation/arm", "POST", undefined, true);
const k = async () => (await client.load()).settings.k;
const refused = (call: Promise<unknown>) =>
  call.then(
    () => "accepted",
    (e) => `${e.status} ${e.code}`,
  );

describe("the default k", () => {
  it("follows the trusted persons only until the first commit of shares", async () => {
    const [, first, second] = mock.persons;
    expect(await k()).toBe(2);
    await client.deletePerson(second.id);
    expect(await k()).toBe(1);
    await create();
    await client.invite({
      name: "Марат",
      phone: "+77010000201",
      roles: ["TRUSTED_PERSON"],
    });
    expect(await k()).toBe(1);
    expect([...mock.capsules.values()][0].shares.k).toBe(1);
    expect(first.keyStatus).toBe("VERIFIED");
  });
  it("stays 2 when one of two persons is removed, as the dialog says", async () => {
    await create();
    await arm();
    const before = await client.load();
    const notes = trustChangeNotes(before, mock.persons[2], "lost").join(" ");
    await client.deletePerson(mock.persons[2].id);
    const after = await client.load();
    expect(after.settings.k).toBe(2);
    expect(after.activation.state).toBe("NOT_ARMED");
    expect(notes).toContain("останется 1, а подтверждений по-прежнему нужно 2");
    expect(notes).toContain("остановятся");
  });
});

describe("rules of the process", () => {
  it("counts confirmations with the k of the stored shares", async () => {
    await create();
    await arm();
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 1 });
    expect((await client.load()).activation).toMatchObject({
      state: "ACTIVE",
      k: 2,
    });
    mock.moveTo("AWAITING_CONFIRMATION");
    mock.confirm(mock.persons[1].id);
    expect((await client.load()).activation).toMatchObject({
      state: "AWAITING_CONFIRMATION",
      confirmations: 1,
    });
    mock.confirm(mock.persons[2].id);
    mock.release();
    expect(mock.released.size).toBe(1);
  });
  it("stops the checks when too few persons have current shares, and tells the owner", async () => {
    await create();
    await arm();
    mock.persons[1].publicKey = mock.persons[0].publicKey;
    mock.trustChanged(mock.owners.get(email));
    expect(mock.auditEvents.slice(0, 3)).toMatchObject([
      { type: "NOTICE_SENT", channel: "TELEGRAM", result: "ACCEPTED" },
      { type: "NOTICE_SENT", channel: "EMAIL" },
      { type: "STATE_CHANGED", from: "ACTIVE", to: "NOT_ARMED" },
    ]);
  });
  it("does not count a confirmation without a share of every capsule", async () => {
    await create("A");
    await create("B");
    await arm();
    const [, first, second] = mock.persons;
    mock.capsules.get([...mock.capsules.keys()][1]).sealedTo.delete(first.id);
    const { activation } = await client.load();
    expect(activation.readinessIssues.map((i) => i.code)).toContain(
      "NOT_ENOUGH_TRUSTED_PERSONS",
    );
    mock.moveTo("AWAITING_CONFIRMATION");
    mock.confirm(first.id);
    mock.confirm(second.id);
    expect((await client.load()).activation).toMatchObject({
      state: "AWAITING_CONFIRMATION",
      confirmations: 1,
    });
  });
  it("refuses a comparison and a new link during the process", async () => {
    await create();
    await arm();
    mock.moveTo("CHECK_IN_PENDING");
    const [p] = mock.persons;
    expect(await refused(client.comparePerson(p, mock.fixtures()[p.id]))).toBe(
      "409 ACTIVATION_IN_PROGRESS",
    );
    expect(await refused(client.resendInvitation(p.id))).toBe(
      "409 ACTIVATION_IN_PROGRESS",
    );
  });
  it("answers the history with a limit", async () => {
    await create();
    await arm();
    mock.moveTo("CHECK_IN_PENDING");
    expect(await api.request("/activation/history?limit=1")).toMatchObject([
      { from: "ACTIVE", to: "CHECK_IN_PENDING" },
    ]);
    expect(await refused(api.request("/activation/history?limit=0"))).toBe(
      "422 INVALID",
    );
  });
});

describe("limits", () => {
  it("does not count persons who declined", async () => {
    const [, first, second] = mock.persons;
    mock.decline(second.id);
    expect(await k()).toBe(1);
    expect(second).toMatchObject({ invitation: "DECLINED", keyStatus: "NONE" });
    expect(second.name).toBeUndefined();
    for (let i = 0; i < 4; i++)
      await client.invite({
        name: `Человек ${i}`,
        phone: `+7701000050${i}`,
        roles: ["TRUSTED_PERSON"],
      });
    expect(first.roles).toEqual(["TRUSTED_PERSON"]);
    for (let i = 0; i < 14; i++)
      await client.invite({
        name: `Получатель ${i}`,
        phone: `+770100006${i + 10}`,
        roles: ["RECIPIENT"],
      });
    // 20 active persons and one who declined.
    expect(mock.persons).toHaveLength(21);
    expect(
      await refused(
        client.invite({
          name: "Ещё",
          phone: "+77010000790",
          roles: ["RECIPIENT"],
        }),
      ),
    ).toBe("409 LIMIT_REACHED");
  });
  it("answers an unknown person and a repeated capsule ID as the backend does", async () => {
    const verify = (id: string) =>
      refused(
        api.request(
          `/persons/${id}/verify-key`,
          "POST",
          { publicKey: mock.persons[0].publicKey },
          true,
        ),
      );
    expect(await verify(crypto.randomUUID())).toBe("404 NOT_FOUND");
    expect(await verify(mock.persons[1].id)).toBe("409 KEY_CHANGED");
    const { meta } = mock.capsules.get(await create());
    expect(await refused(api.request("/capsules", "POST", meta, true))).toBe(
      "409 CAPSULE_EXISTS",
    );
  });
  it("deletes an upload that was not committed after 24 hours", async () => {
    mock.failNext = "commit";
    await create().catch(() => {});
    expect((await client.load()).capsules[0].uploadPending).toBe(true);
    mock.now = () => Date.now() + 86_400_000;
    expect((await client.load()).capsules[0].uploadPending).toBe(false);
  });
  it("refuses a sixth trusted person, a 21st capsule and a ciphertext without content", async () => {
    for (let i = 0; i < 3; i++)
      await client.invite({
        name: `Человек ${i}`,
        phone: `+7701000030${i}`,
        roles: ["TRUSTED_PERSON"],
      });
    const sixth = { name: "Ещё", phone: "+77010000310" };
    expect(
      await refused(client.invite({ ...sixth, roles: ["TRUSTED_PERSON"] })),
    ).toBe("409 LIMIT_REACHED");
    expect(
      await refused(
        client.updatePerson(mock.persons[0].id, {
          roles: ["RECIPIENT", "TRUSTED_PERSON"],
        }),
      ),
    ).toBe("409 LIMIT_REACHED");
    const id = await create();
    const put = api.raw(
      `/capsules/${id}/content`,
      "PUT",
      new Blob([new Uint8Array(28)]),
      true,
      { "X-DL-Key-Version": "2" },
    );
    expect(await refused(put)).toBe("422 INVALID");
    const [stored] = mock.capsules.values();
    for (let i = 1; i < 20; i++) mock.capsules.set(`copy-${i}`, stored);
    const more = await create("B").catch((e) => e);
    expect(more.code).toBe("LIMIT_REACHED");
  });
});

describe("a change of the recipients or the delay", () => {
  it("follows the rules of PATCH /capsules", async () => {
    const id = await create();
    const [first] = mock.persons;
    const invited = await client.invite({
      name: "Марат",
      phone: "+77010000401",
      roles: ["RECIPIENT"],
    });
    const patch = (change: object) =>
      api.request<any>(`/capsules/${id}`, "PATCH", change, true);
    const before = await api.request<any>(`/capsules/${id}`);
    const both = [first.id, invited.personId];
    const after = await patch({ recipientIds: both, releaseDelayDays: 5 });
    expect(after).toMatchObject({
      recipientIds: both,
      releaseDelayDays: 5,
      keyVersion: 1,
      sharesReady: true,
      ownerWrappedKey: before.ownerWrappedKey,
    });
    expect(after.updatedAt).not.toBe(before.updatedAt);
    // Who declined stays until the owner removes them, and cannot come back.
    mock.decline(invited.personId);
    await patch({ recipientIds: both });
    await patch({ recipientIds: [first.id] });
    const encryptedTitle = before.encryptedTitle;
    for (const [change, answer] of [
      [{ recipientIds: both }, "422 INVALID"],
      [{ recipientIds: [] }, "422 INVALID"],
      [{ recipientIds: [mock.persons[1].id] }, "422 INVALID"],
      [{ releaseDelayDays: 366 }, "422 INVALID"],
      [{ encryptedTitle }, "422 INVALID"],
      [{ encryptedTitle, keyVersion: 2 }, "409 STALE_VERSION"],
    ] as const)
      expect(await refused(patch(change))).toBe(answer);
    mock.moveTo("CHECK_IN_PENDING");
    expect(await refused(patch({ releaseDelayDays: 1 }))).toBe(
      "409 ACTIVATION_IN_PROGRESS",
    );
  });
});
