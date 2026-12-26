import { expect, it } from "vitest";
import { dateText } from "./date-text";

// Local time on purpose: the page shows the time zone of the device.
const at = new Date(2027, 1, 3, 9, 5).toISOString();

it("writes the date in words in both languages", () => {
  expect(dateText(at, "ru")).toMatch(/^3 февраля 2027.*09:05$/);
  // Chrome has no Kazakh month names and wrote "2027 M02 3" here.
  expect(dateText(at, "kk")).toBe("2027 жылғы 3 ақпан, 09:05");
});
