import { it, expect } from "vitest";
import { capsuleSaveBlockers, shareHolders, type Person } from "./cabinet-api";

const person = (
  name: string,
  roles: Person["roles"],
  invitation: Person["invitation"] = "SENT",
  keyStatus: Person["keyStatus"] = "NONE",
): Person => ({
  id: name,
  name,
  roles,
  invitation,
  keyStatus,
  ...(keyStatus === "NONE" ? {} : { publicKey: "AAAA" }),
});
const none = () => false;
const all = () => true;

it("explains a fresh owner without people", () => {
  const blockers = capsuleSaveBlockers([], 2, [], none);
  expect(blockers[0]).toContain("Добавьте получателя");
  expect(blockers[1]).toContain("не меньше 2 доверенных лиц");
  expect(blockers[1]).toContain("Сейчас таких: 0.");
  expect(blockers[2]).toContain("Пригласите доверенных лиц");
  expect(blockers.join(" ")).not.toContain("все 0");
});

it("names persons who still have to accept or be compared", () => {
  const persons = [
    person("Алия", ["RECIPIENT"]),
    person("Марат", ["TRUSTED_PERSON"]),
    person("Данияр", ["TRUSTED_PERSON"], "ACCEPTED", "UNVERIFIED"),
  ];
  const blockers = capsuleSaveBlockers(persons, 2, ["Алия"], none);
  expect(blockers).toHaveLength(3);
  expect(blockers[1]).toContain("Ждут принятия приглашения: Марат.");
  expect(blockers[2]).toContain(
    "Сверьте код безопасности в разделе «Близкие люди»: Данияр.",
  );
  expect(capsuleSaveBlockers(persons, 2, [], none)[0]).toBe(
    "Выберите хотя бы одного получателя.",
  );
});

it("asks to compare codes again after a new login and then allows saving", () => {
  const persons = [
    person("Алия", ["RECIPIENT"]),
    person("Марат", ["TRUSTED_PERSON"], "ACCEPTED", "VERIFIED"),
    person("Данияр", ["TRUSTED_PERSON", "RECIPIENT"], "ACCEPTED", "VERIFIED"),
  ];
  expect(shareHolders(persons).map((p) => p.name)).toEqual([
    "Марат",
    "Данияр",
  ]);
  const again = capsuleSaveBlockers(persons, 2, ["Алия"], none);
  expect(again).toHaveLength(1);
  expect(again[0]).toContain("ещё раз в этом входе: Марат, Данияр");
  expect(capsuleSaveBlockers(persons, 2, ["Алия"], all)).toEqual([]);
  expect(capsuleSaveBlockers(persons, 3, ["Алия"], all)[1]).toContain(
    "Пригласите доверенных лиц",
  );
});
