// The crypto core of this checkout, loaded from its TypeScript sources with the Vite of its own package.
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../src/crypto-core");
const vite = createRequire(path.join(root, "package.json")).resolve("vite");
const { runnerImport } = await import(pathToFileURL(vite).href);
const loaded = await runnerImport(path.join(root, "src/index.ts"), { root, configFile: false, logLevel: "error" });

export const core = loaded.module;
