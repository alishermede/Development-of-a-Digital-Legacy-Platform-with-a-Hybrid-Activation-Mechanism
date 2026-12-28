import { expect, it } from "vitest";
import { OwnerApi } from "./owner-api";

it("accepts problem JSON negotiation and an empty registration success", async () => {
  const api = new OwnerApi(async (_url, init) => {
    expect(new Headers(init?.headers).get("Accept")).toBe(
      "application/json, application/problem+json",
    );
    return new Response(null, { status: 201 });
  });
  expect(await api.request("/auth/register", "POST", {})).toBeUndefined();
});

it("keeps only field identifiers from a validation response", async () => {
  const api = new OwnerApi(async () =>
    Response.json(
      { code: "INVALID", detail: "Invalid value: timeZone, kdf.salt." },
      { status: 422 },
    ),
  );
  await expect(api.request("/auth/register", "POST", {})).rejects.toMatchObject(
    { status: 422, code: "INVALID", fields: ["timeZone", "kdf.salt"] },
  );
});
it("does not expose arbitrary server detail through field diagnostics", async () => {
  const api = new OwnerApi(async () =>
    Response.json(
      { code: "INVALID", detail: "Invalid value: private@example.test." },
      { status: 422 },
    ),
  );
  await expect(api.request("/auth/register", "POST", {})).rejects.toMatchObject(
    { fields: [] },
  );
});
