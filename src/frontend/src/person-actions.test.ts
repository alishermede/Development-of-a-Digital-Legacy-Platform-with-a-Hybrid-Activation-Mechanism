import { beforeEach, afterEach, it, expect, describe } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  OwnerApi,
  registerOwner,
  loginOwner,
  type UnlockedOwner,
} from "./owner-api";
import { CabinetApi, cabinetMessage, type Person } from "./cabinet-api";
import {
  canResend,
  compareBlocker,
  initials,
  invitationText,
  personName,
  trustChangeNotes,
} from "./person-view";

const base: Person = {
  id: "p",
  name: "Алия Самат",
  roles: ["RECIPIENT"],
  invitation: "SENT",
  keyStatus: "NONE",
};

describe("person card texts", () => {
  it("takes initials without splitting surrogate pairs", () => {
    expect(initials("Алия Самат")).toBe("АС");
    expect(initials("Тест 😀 x")).toBe("Т😀");
    expect(initials("😀")).toBe("😀");
    expect(initials("  ")).toBe("");
  });
  it("offers a new link only while the invitation can be resent", () => {
    expect(canResend(base)).toBe(true);
    expect(canResend({ ...base, invitation: "EXPIRED" })).toBe(true);
    expect(canResend({ ...base, invitation: "EXPIRED", name: undefined })).toBe(
      false,
    );
    expect(canResend({ ...base, invitation: "ACCEPTED" })).toBe(false);
    expect(canResend({ ...base, invitation: "DECLINED" })).toBe(false);
  });
  it("explains statuses and why a code cannot be compared yet", () => {
    expect(invitationText({ ...base, invitation: "DECLINED" })).toBe(
      "Отказался от участия",
    );
    expect(invitationText({ ...base, invitation: "EXPIRED" })).toBe(
      "Приглашение истекло",
    );
    const nameless = { ...base, name: undefined };
    expect(invitationText({ ...nameless, invitation: "EXPIRED" })).toContain(
      "имя и телефон удалены",
    );
    expect(personName([nameless], base.id)).toBe("Имя удалено");
    expect(personName([base], base.id)).toBe("Алия Самат");
    expect(personName([], base.id)).toBeUndefined();
    expect(compareBlocker(base)).toContain("примет приглашение");
    expect(compareBlocker({ ...base, invitation: "EXPIRED" })).toContain(
      "новую ссылку",
    );
    for (const invitation of ["DECLINED", "EXPIRED"] as const)
      expect(
        compareBlocker({ ...base, invitation, name: undefined }),
      ).toContain("добавьте человека заново");
    const accepted: Person = {
      ...base,
      invitation: "ACCEPTED",
      keyStatus: "UNVERIFIED",
      publicKey: "AAAA",
    };
    expect(compareBlocker(accepted)).toBe("");
    expect(compareBlocker({ ...accepted, keyStatus: "LOST" })).toContain(
      "Ключ потерян",
    );
  });
});

describe("what a change of trusted persons means", () => {
  const trustee = (id: string, keyStatus: Person["keyStatus"] = "VERIFIED") =>
    ({
      ...base,
      id,
      roles: ["TRUSTED_PERSON"],
      invitation: "ACCEPTED",
      keyStatus,
      publicKey: "AAAA",
    }) as Person;
  const state = (
    persons: Person[],
    k: number,
    process = "ACTIVE",
    {
      stored = k,
      committed = true,
    }: { stored?: number; committed?: boolean } = {},
  ) => ({
    persons,
    capsules: [{ keyVersion: committed ? 1 : 0 }],
    settings: { k },
    activation: { state: process as "ACTIVE", k: Math.max(k, stored) },
  });
  const [a, b, c] = [trustee("a"), trustee("b"), trustee("c", "UNVERIFIED")];
  const lost = (...args: Parameters<typeof state>) =>
    trustChangeNotes(state(...args), a, "lost").join(" ");

  it("warns when fewer than k share holders remain, by the state of the checks", () => {
    const text = lost([a, b, c], 2);
    expect(text).toContain("останется 1, а подтверждений по-прежнему нужно 2");
    expect(text).toContain("Проверки связи остановятся");
    expect(text).toContain("когда доверенных лиц станет достаточно");
    // Minor 9: checks that do not run cannot stop.
    const idle = lost([a, b, c], 2, "NOT_ARMED");
    expect(idle).not.toContain("остановятся");
    expect(idle).toContain("Проверки связи нельзя запустить");
    // Someone without a share changes nothing for the capsules or the checks.
    expect(trustChangeNotes(state([a, b, c], 2), c, "lost")).toEqual([]);
  });
  it("says that the old shares do not open the new versions and names the true k", () => {
    const text = lost([a, b, trustee("d")], 2);
    expect(text).toContain("нужны подтверждения: 2 из 2");
    expect(text).toContain("кабинет создаст новые ключи");
    expect(text).not.toMatch(/останов|нельзя запустить/);
  });
  it("uses the k of the stored shares while they are not updated", () => {
    const text = lost([a, b, trustee("d")], 2, "ACTIVE", { stored: 3 });
    expect(text).toContain("останется 2, а подтверждений по-прежнему нужно 3");
    expect(text).toContain("остановятся, пока кабинет не обновит доли");
  });
  it("promises nothing about k before the first saved capsule", () => {
    expect(lost([a, b], 2, "NOT_ARMED", { committed: false })).toBe("");
  });
  it("says when a new trusted person gets a share", () => {
    const d = trustee("a", "UNVERIFIED");
    expect(trustChangeNotes(state([d], 1), d, "gained")).toHaveLength(1);
    expect(
      trustChangeNotes(
        state([d], 1, "NOT_ARMED", { committed: false }),
        d,
        "gained",
      ),
    ).toEqual([]);
  });
});

describe("person actions use the contract operations", () => {
  let mock: MockServer, owner: UnlockedOwner, client: CabinetApi;
  beforeEach(async () => {
    mock = await new MockServer().init();
    const jar = new Map<string, string>();
    const transport: typeof fetch = async (input, init = {}) => {
      const headers = new Headers(init.headers);
      headers.set("Cookie", [...jar].map(([k, v]) => `${k}=${v}`).join("; "));
      const response = await mock.fetch(input, { ...init, headers });
      for (const cookie of response.headers.getSetCookie()) {
        const [k, ...v] = cookie.split(";")[0].split("=");
        jar.set(k, v.join("="));
      }
      return response;
    };
    const api = new OwnerApi(transport, () =>
      [...jar].map(([k, v]) => `${k}=${v}`).join("; "),
    );
    await registerOwner(
      api,
      "owner@example.test",
      "only a local test password",
    );
    owner = await loginOwner(
      api,
      "owner@example.test",
      "only a local test password",
    );
    await api.request("/account", "PATCH", { name: "Алия" }, true);
    client = new CabinetApi(api, owner);
  }, 15000);
  afterEach(() => owner?.lock());

  it("resends, renames, changes roles and deletes with CSRF", async () => {
    const created = await client.invite({
      name: "Марат",
      phone: "+77010000201",
      roles: ["RECIPIENT"],
    });
    const again = await client.resendInvitation(created.personId);
    expect(again.botLink).not.toBe(created.botLink);
    const updated = await client.updatePerson(created.personId, {
      name: "Марат Самат",
      roles: ["RECIPIENT", "TRUSTED_PERSON"],
    });
    expect(updated).toMatchObject({
      name: "Марат Самат",
      roles: ["RECIPIENT", "TRUSTED_PERSON"],
      phoneMasked: "+7 701 *** ** 01",
    });
    await client.deletePerson(created.personId);
    expect(mock.persons.some((p) => p.id === created.personId)).toBe(false);
    const writes = mock.calls.filter(
      (c) => c.path.startsWith("/persons/") && c.method !== "GET",
    );
    expect(writes.map((c) => c.method)).toEqual(["POST", "PATCH", "DELETE"]);
    writes.forEach((c) => expect(c.headers["x-dl-csrf"]).toBeTruthy());
  });
  it("names the reason when a resend or removal is refused", async () => {
    const accepted = mock.persons[0];
    const resend = await client.resendInvitation(accepted.id).catch((e) => e);
    expect(cabinetMessage(resend)).toContain("уже принято");
    mock.capsules.set("c", {
      ownerId: owner.session.ownerId,
      meta: { recipientIds: [accepted.id] },
    });
    const removal = await client.deletePerson(accepted.id).catch((e) => e);
    expect(cabinetMessage(removal)).toContain("получателем капсулы");
  });
});
