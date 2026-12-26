import { expect, it } from "vitest";
import { ApiError } from "./owner-api";
import { ownerMessage } from "./owner-messages";

it("directs a forbidden sign-in to the current stand address rather than email confirmation", () => {
  const message = ownerMessage(new ApiError(403, "FORBIDDEN"));
  expect(message).toContain("актуальную ссылку");
  expect(message).toContain("403");
  expect(message).not.toContain("подтверждение почты");
});

it("gives one actionable sign-in failure for incorrect credentials without asserting account existence", () => {
  const message = ownerMessage(new ApiError(401, "UNAUTHENTICATED"));
  expect(message).toContain("Неверная почта или мастер-пароль");
  expect(message).toContain("создайте аккаунт");
  expect(message).not.toContain("не существует");
});
it("explains connection failures separately from credentials", () => {
  expect(ownerMessage(new TypeError("private transport details"))).toContain(
    "интернет",
  );
  expect(
    ownerMessage(new DOMException("private URL", "TimeoutError")),
  ).toContain("интернет");
  expect(ownerMessage(new ApiError(500, "PRIVATE_CANARY"))).not.toContain(
    "PRIVATE_CANARY",
  );
});
it("shows useful validation and throttling guidance", () => {
  expect(ownerMessage(new ApiError(422, "INVALID", ["email"]))).toContain(
    "адрес почты",
  );
  expect(ownerMessage(new ApiError(429, "RATE_LIMITED"))).toContain(
    "Подождите",
  );
});
