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
  it("warns when fewer than k share holders remain", () => {
    const [a, b, c] = [trustee("a"), trustee("b"), trustee("c", "UNVERIFIED")];
    const text = trustChangeNotes([a, b, c], a, 2, true, "lost").join(" ");
    expect(text).toContain("останется 1, а подтверждений нужно 2");
    expect(text).toContain("кабинет разошлёт новые доли сам");
    expect(trustChangeNotes([a, b, c], a, 1, true, "lost").join()).not.toMatch(
      /останется/,
    );
    // Someone without a share changes nothing for the capsules or the checks.
    expect(trustChangeNotes([a, b, c], c, 2, true, "lost")).toEqual([]);
  });
  it("says when a new trusted person gets a share", () => {
    const a = trustee("a", "UNVERIFIED");
    expect(trustChangeNotes([a], a, 1, true, "gained")).toHaveLength(1);
    expect(trustChangeNotes([a], a, 1, false, "gained")).toEqual([]);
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
