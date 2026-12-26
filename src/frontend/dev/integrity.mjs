import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

/**
 * Subresource Integrity (NFR-SEC-08): every script, preloaded module and style of a built page gets the SHA-384 of its
 * file, and the browser refuses a file that differs. Runs on the written files, so nothing changes them afterwards.
 */
export function integrityPlugin() {
  return {
    name: "subresource-integrity",
    apply: "build",
    writeBundle: {
      order: "post",
      sequential: true,
      handler({ dir }, bundle) {
        for (const page of Object.keys(bundle).filter((name) => name.endsWith(".html"))) {
          const file = join(dir, page);
          writeFileSync(file, withIntegrity(readFileSync(file, "utf8"), (path) => readFileSync(join(dir, path))));
        }
      },
    },
  };
}

/** Adds the hashes to the tags that load a script, a module or a style of this origin. */
export function withIntegrity(html, read) {
  return html.replace(/<(?:script|link)\b[^>]*>/g, (tag) => {
    const loads = /^<script/.test(tag) ? /\ssrc="(\/[^"]+)"/ : /rel="(?:modulepreload|stylesheet)"/.test(tag) && /\shref="(\/[^"]+)"/;
    const path = loads && tag.match(loads)?.[1];
    if (!path || /\sintegrity=/.test(tag)) return tag;
    const hash = createHash("sha384").update(read(path)).digest("base64");
    return tag.replace(/\s*\/?>$/, ` integrity="sha384-${hash}">`);
  });
}
