import { expect, it } from "vitest";
import { ApiError } from "./owner-api";
import { cabinetMessage } from "./cabinet-api";

it("explains the missing owner name instead of claiming a write conflict", () => {
  expect(cabinetMessage(new ApiError(409, "NAME_REQUIRED"))).toContain(
    "своё имя в настройках",
  );
});
it("distinguishes an existing person from a missing owner name", () => {
  expect(cabinetMessage(new ApiError(409, "PERSON_EXISTS"))).toContain(
    "уже добавлен",
  );
});
