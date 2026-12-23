import { expect, it } from "vitest";
import { invitationFromUrl, keyCheckFromUrl } from "./mini-launch";
it("reads inline invitation and removes only its parameter", () => {
  expect(
    invitationFromUrl(
      "https://example.test/mini?invitation=abc_X-9&lang=kk#help",
    ),
  ).toEqual({ token: "abc_X-9", cleanUrl: "/mini?lang=kk#help" });
});
it.each([
  "?invitation=bad%20token",
  "?invitation=a&invitation=b",
  "?invitation=",
  "?invitation=" + "a".repeat(257),
])("rejects malformed invitation %s but strips it", (query) => {
  const value = invitationFromUrl("https://example.test/mini" + query);
  expect(value.token).toBe("");
  expect(value.cleanUrl).toBe("/mini");
});
it("reads the key check of a bot button and removes only its parameter", () => {
  expect(
    keyCheckFromUrl("https://example.test/mini?key-check=1&lang=kk#tgWebApp"),
  ).toEqual({ keyCheck: true, cleanUrl: "/mini?lang=kk#tgWebApp" });
});
it.each(["", "?key-check=0", "?key-check=", "?key-check=1&key-check=1"])(
  "starts no key check for %j",
  (query) => {
    expect(keyCheckFromUrl("https://example.test/mini" + query)).toEqual({
      keyCheck: false,
      cleanUrl: "/mini",
    });
  },
);
