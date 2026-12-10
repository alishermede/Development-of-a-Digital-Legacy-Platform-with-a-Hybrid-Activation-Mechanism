import { it, expect } from "vitest";
import i18n, { tr } from "./i18n";
it("switches interface text between Russian and Kazakh", async () => {
  await i18n.changeLanguage("kk");
  expect(tr("Сохранить настройки")).toBe("Баптауларды сақтау");
  expect(tr("Новая капсула")).toBe("Жаңа капсула");
  await i18n.changeLanguage("ru");
  expect(tr("Сохранить настройки")).toBe("Сохранить настройки");
});

it("interpolates the current policy without losing localization", async () => {
  await i18n.changeLanguage("kk");
  expect(tr("checkinSaved", { days: 30 })).toContain("30 күн");
  await i18n.changeLanguage("ru");
  expect(tr("checkinSaved", { days: 30 })).toContain("30 дней");
});
