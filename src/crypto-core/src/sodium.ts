import sodiumModule from "libsodium-wrappers-sumo";

/** libsodium.js loads WebAssembly asynchronously; every caller awaits this before use. */
export async function sodium(): Promise<typeof sodiumModule> {
  await sodiumModule.ready;
  return sodiumModule;
}
