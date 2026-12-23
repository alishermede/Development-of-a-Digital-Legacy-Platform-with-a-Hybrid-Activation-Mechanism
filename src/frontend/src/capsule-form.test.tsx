// @vitest-environment mura-dom
import { afterEach, expect, it, vi } from "vitest";
import { ApiError } from "./owner-api";
import {
  CabinetError,
  IncompleteSave,
  splitToken,
  type Person,
} from "./cabinet-api";
import { CapsuleForm } from "./CapsuleForm";
import {
  addFiles,
  changeBlock,
  distinctName,
  fileSize,
  sameNamePerson,
} from "./capsule-form";
import {
  button,
  chooseFiles,
  click,
  field,
  goBack,
  press,
  renderDom,
  text,
  type,
} from "./test-dom";

const person = (id: string, change: Partial<Person> = {}): Person => ({
  id,
  name: id,
  roles: ["RECIPIENT"],
  invitation: "ACCEPTED",
  keyStatus: "VERIFIED",
  publicKey: "AAAA",
  ...change,
});
const persons = [
  person("Алия"),
  person("Берик", {
    invitation: "SENT",
    keyStatus: "NONE",
    publicKey: undefined,
  }),
  person("declined", {
    name: undefined,
    invitation: "DECLINED",
    keyStatus: "NONE",
    publicKey: undefined,
  }),
  person("Марат", { roles: ["TRUSTED_PERSON"] }),
];
const file = (name: string, size = 3) =>
  new File(["x".repeat(size)], name, { lastModified: 1 });

let page: Awaited<ReturnType<typeof renderDom>>;
const create = vi.fn();
const onClose = vi.fn();
const onSaved = vi.fn(async () => {});
const refresh = vi.fn(async () => {});
const form = (list: Person[]) => (
  <CapsuleForm
    client={{
      create,
      isCompared: () => true,
      needsApproval: () => false,
      approveSplit: () => {},
    }}
    paused={false}
    persons={list}
    k={1}
    capsules={[]}
    refresh={refresh}
    onClose={onClose}
    onSaved={onSaved}
  />
);
async function open() {
  refresh.mockClear();
  create.mockReset();
  onClose.mockReset();
  onSaved.mockClear();
  page = await renderDom(form(persons));
}
async function fill() {
  await type(field("Название"), "Письмо");
  await type(field("Сообщение"), "Длинный текст");
  await chooseFiles(document.querySelector('input[type="file"]')!, [
    file("a.txt"),
  ]);
  await click(field("Алия"));
}
const filled = () => {
  expect(field("Название").value).toBe("Письмо");
  expect(field("Сообщение").value).toBe("Длинный текст");
  expect(text()).toContain("a.txt");
  expect(field("Алия").checked).toBe(true);
};
afterEach(() => page?.unmount());

it("keeps everything after a refusal and an unclear answer, and retries the same capsule", async () => {
  await open();
  await fill();
  create.mockRejectedValueOnce(new ApiError(409, "ACTIVATION_IN_PROGRESS"));
  await click(button("Сохранить капсулу"));
  expect(onClose).not.toHaveBeenCalled();
  filled();
  const alert = document.querySelector('[role="dialog"] [role="alert"]')!;
  expect(alert.textContent).toContain("Идёт проверка");
  expect(alert.textContent).toContain("Текст и файлы остались в форме");
  expect(
    document.querySelector('[role="dialog"]')!.contains(document.activeElement),
  ).toBe(true);

  create.mockRejectedValueOnce(
    new IncompleteSave("capsule-1", "uploading", new ApiError(503, "X")),
  );
  await click(button("Повторить сохранение"));
  filled();
  expect(text()).toContain("вторая капсула не появится");

  create.mockRejectedValueOnce(new TypeError("offline"));
  await click(button("Повторить сохранение"));
  expect(create.mock.calls[2][2]).toEqual({
    capsuleId: "capsule-1",
    split: expect.any(String),
    unchanged: true,
  });
  await type(field("Сообщение"), "Другой текст");
  create.mockResolvedValueOnce("capsule-1");
  await click(button("Повторить сохранение"));
  expect(create.mock.calls[3][2]).toEqual({
    capsuleId: "capsule-1",
    split: expect.any(String),
    unchanged: false,
  });
  expect(onSaved).toHaveBeenCalledOnce();
});

it("sends the split on the screen; after a change it keeps the form and shows the new one", async () => {
  await open();
  await fill();
  expect(text()).toContain("Подтверждений нужно: 1 из 1: Марат");
  create.mockRejectedValueOnce(
    new IncompleteSave("capsule-1", "uploading", new ApiError(503, "X")),
  );
  await click(button("Сохранить капсулу"));
  expect(create.mock.calls[0][0].split).toBe(splitToken(persons, 1));
  create.mockRejectedValueOnce(new CabinetError("SPLIT_CHANGED"));
  await click(button("Повторить сохранение"));
  expect(refresh).toHaveBeenCalledOnce();
  filled();
  expect(text()).toContain("Проверьте их в этой форме");
  const now = [...persons, person("Дана", { roles: ["TRUSTED_PERSON"] })];
  await page.rerender(form(now));
  filled();
  expect(text()).toContain("Подтверждений нужно: 1 из 2: Марат, Дана");
  // The first attempt may be on the server with shares for Марат only.
  create.mockResolvedValueOnce("capsule-1");
  await click(button("Повторить сохранение"));
  expect(create.mock.calls[2][0].split).toBe(splitToken(now, 1));
  expect(create.mock.calls[2][2]).toEqual({
    capsuleId: "capsule-1",
    split: expect.any(String),
    unchanged: false,
  });
});

it("asks before a changed form is closed by Escape, a click outside, X or Back", async () => {
  await open();
  await fill();
  const ways = [
    () => press("Escape"),
    () => click(document.querySelector(".overlay")!),
    () => click(button("Закрыть")),
    goBack,
  ];
  for (const way of ways) {
    await way();
    expect(onClose).not.toHaveBeenCalled();
    expect(text()).toContain("Закрыть без сохранения?");
    await click(button("Вернуться к форме"));
    filled();
  }
  await press("Escape");
  await press("Escape");
  filled();
  await press("Escape");
  await click(button("Закрыть и удалить введённое"));
  expect(onClose).toHaveBeenCalledOnce();
});

it("closes an untouched form at once and warns before leaving a changed one", async () => {
  await open();
  const leaving = () => {
    const event = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  };
  expect(leaving()).toBe(false);
  await press("Escape");
  expect(onClose).toHaveBeenCalledWith(false);
  await type(field("Название"), "x");
  expect(leaving()).toBe(true);
});

it("adds files to the selection and removes one", async () => {
  await open();
  const input = document.querySelector<HTMLInputElement>('input[type="file"]')!;
  await chooseFiles(input, [file("a.txt"), file("b.txt")]);
  await chooseFiles(input, [file("c.txt"), file("a.txt")]);
  const names = () =>
    Array.from(document.querySelectorAll(".selected-files span")).map(
      (e) => e.textContent,
    );
  expect(names()).toEqual(["a.txt", "b.txt", "c.txt"]);
  await click(button("Убрать файл b.txt"));
  expect(names()).toEqual(["a.txt", "c.txt"]);
});

it("applies the limit to all files together", async () => {
  await open();
  const big = file("big.bin");
  Object.defineProperty(big, "size", { value: 50_000_001 });
  await chooseFiles(document.querySelector('input[type="file"]')!, [big]);
  await click(field("Алия"));
  expect(button("Сохранить капсулу").disabled).toBe(true);
  expect(text()).toContain("занимают 50,1 МБ");
  await click(button("Убрать файл big.bin"));
  expect(button("Сохранить капсулу").disabled).toBe(false);
});

it("offers only persons who can receive, with their status", async () => {
  await open();
  const options = Array.from(
    document.querySelectorAll(".recipient-option label"),
  ).map((e) => e.textContent);
  expect(options).toEqual(["Алия", "Берик"]);
  expect(text()).toContain("Ещё не принял(а) приглашение");
  expect(text()).toContain("Не показаны");
});

it("tells equal names apart", () => {
  const two = [
    person("1", { name: "Анна", phoneMasked: "+7 701 *** ** 01" }),
    person("2", { name: " анна ", phoneMasked: "+7 701 *** ** 02" }),
  ];
  expect(sameNamePerson(two, "АННА", "1")?.id).toBe("2");
  expect(sameNamePerson(two, "Анна Б")).toBeUndefined();
  expect(distinctName(two[0], two)).toBe("Анна (+7 701 *** ** 01)");
  expect(distinctName(two[0], [two[0]])).toBe("Анна");
});

it("shows sizes in the units of the limit", () => {
  expect(fileSize(0)).toBe("0 Б");
  expect(fileSize(1500)).toBe("2 КБ");
  expect(fileSize(50_000_000)).toBe("50 МБ");
  expect(fileSize(50_000_001)).toBe("50,1 МБ");
  expect(addFiles([], [file("a"), file("a")])).toHaveLength(1);
});

it("explains by state why nothing can be changed", () => {
  expect(changeBlock("NOT_ARMED")).toBe("");
  expect(changeBlock("ACTIVE")).toBe("");
  expect(changeBlock("CHECK_IN_PENDING")).toContain("Со мной всё хорошо");
  expect(changeBlock("AWAITING_CONFIRMATION")).toContain("отмените передачу");
  expect(changeBlock("WAITING_PERIOD")).toContain("период ожидания");
  expect(changeBlock("RELEASED")).toContain("уже переданы");
});
