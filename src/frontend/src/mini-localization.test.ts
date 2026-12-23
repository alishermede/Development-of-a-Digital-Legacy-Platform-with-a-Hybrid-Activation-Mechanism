import ts from "typescript";
import { it, expect } from "vitest";
import i18n from "./i18n";

it("provides Kazakh copy for Mini App screens and service errors", () => {
  const sources = import.meta.glob<string>(
    [
      "./MiniConnected.tsx",
      "./MiniKeyCheck.tsx",
      "./mini.tsx",
      "./mini-api.ts",
      "./telegram.ts",
    ],
    { query: "?raw", import: "default", eager: true },
  );
  for (const file of [
    "MiniConnected.tsx",
    "MiniKeyCheck.tsx",
    "mini.tsx",
    "mini-api.ts",
    "telegram.ts",
  ]) {
    const source = ts.createSourceFile(
      file,
      sources["./" + file],
      ts.ScriptTarget.Latest,
      true,
      ts.ScriptKind.TSX,
    );
    function visit(node: ts.Node) {
      if (ts.isStringLiteral(node) && /[А-Яа-яЁё]/.test(node.text)) {
        expect(
          i18n.exists(node.text, { lng: "kk", fallbackLng: false }),
          `${file}: ${node.text}`,
        ).toBe(true);
      }
      ts.forEachChild(node, visit);
    }
    visit(source);
  }
});
