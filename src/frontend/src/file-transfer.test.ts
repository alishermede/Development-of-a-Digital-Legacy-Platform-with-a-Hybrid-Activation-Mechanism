import { expect, it } from "vitest";
import { imageMime, downloadName } from "./file-transfer";
it("recognises the PNG bytes shown as text by the iOS webview", () => {
  const bytes = new Uint8Array([0, 137, 80, 78, 71, 13, 10, 26, 10]);
  expect(imageMime(bytes.subarray(1))).toBe("image/png");
  expect(imageMime(bytes.subarray(1, 5))).toBeUndefined();
});
it("does not preview active content disguised with a picture filename", () => {
  expect(
    imageMime(new TextEncoder().encode('<svg onload="alert(1)"></svg>')),
  ).toBeUndefined();
});
it("strips path separators and control characters from download names", () => {
  expect(downloadName("../image\n.png")).toBe(".._image_.png");
});
