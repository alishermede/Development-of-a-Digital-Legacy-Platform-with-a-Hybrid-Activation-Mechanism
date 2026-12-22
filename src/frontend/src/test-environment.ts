import { builtinEnvironments, type Environment } from "vitest/runtime";

/**
 * Tests only: jsdom for the components, while modules load as in Node, which the contract
 * fixture needs. Vitest does not copy the web storages to the globals, the byte arrays of
 * jsdom are foreign to the cryptographic code, and its Blob and File cannot be read.
 */
export default {
  ...builtinEnvironments.jsdom,
  name: "jsdom-node",
  viteEnvironment: "ssr",
  async setup(global, options) {
    const bytes = {
      Uint8Array: global.Uint8Array,
      ArrayBuffer: global.ArrayBuffer,
      Blob: global.Blob,
      File: global.File,
    };
    const environment = await builtinEnvironments.jsdom.setup(global, options);
    for (const name of ["localStorage", "sessionStorage"])
      Object.defineProperty(global, name, {
        configurable: true,
        value: global.jsdom.window[name],
      });
    Object.assign(global, bytes);
    return environment;
  },
} satisfies Environment;
