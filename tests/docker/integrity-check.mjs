// Every script, preloaded module and style of the web application has an integrity attribute with the hash of the file
// that the web server sends (NFR-SEC-08): node integrity-check.mjs http://127.0.0.1:8088
import { createHash } from "node:crypto";

const web = process.argv[2];
let failed = false;
for (const page of ["/", "/mini", "/checkin"]) {
  const html = await (await fetch(web + page)).text();
  const tags = html.match(/<script\b[^>]*>|<link\b[^>]*rel="(?:modulepreload|stylesheet)"[^>]*>/g) ?? [];
  if (!tags.some((tag) => tag.startsWith("<script"))) {
    console.error(`${page} has no script`);
    failed = true;
  }
  for (const tag of tags) {
    const path = tag.match(/\s(?:src|href)="(\/[^"]+)"/)?.[1];
    const file = path && Buffer.from(await (await fetch(web + path)).arrayBuffer());
    const right = file && `integrity="sha384-${createHash("sha384").update(file).digest("base64")}"`;
    if (!right || !tag.includes(right)) {
      console.error(`${page}: no right integrity in ${tag}`);
      failed = true;
    }
  }
}
process.exit(failed ? 1 : 0);
