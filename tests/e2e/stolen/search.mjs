// The search of M5: a value in every form in which it could be lying around.

const base64Url = (text) => text.replaceAll("+", "-").replaceAll("/", "_");

/** value: a text or bytes. Returns form name -> bytes to look for. */
export function forms(value) {
  const isText = typeof value === "string";
  const raw = Buffer.from(value);
  const hex = raw.toString("hex");
  const out = new Map([["raw", raw], ["hex", Buffer.from(hex)], ["HEX", Buffer.from(hex.toUpperCase())]]);
  // Base64 depends on the position of the value in the encoded text: three cases. Only whole groups of four
  // characters that do not depend on the neighbours are looked for.
  for (const shift of [0, 1, 2]) {
    const encoded = Buffer.concat([Buffer.alloc(shift), raw]).toString("base64");
    const inner = encoded.slice(shift ? 4 : 0, Math.floor((shift + raw.length) / 3) * 4);
    out.set(`base64 at ${shift}`, Buffer.from(inner));
    out.set(`base64url at ${shift}`, Buffer.from(base64Url(inner)));
  }
  // A byte array as a log would print it: Java writes signed numbers, JSON of a Node.js Buffer unsigned ones.
  out.set("byte array", Buffer.from(new Int8Array(raw).join(", ")));
  out.set("byte array, unsigned", Buffer.from(new Uint8Array(raw).join(",")));
  if (isText) {
    const url = encodeURIComponent(value);
    const escape = (char) => "\\u" + char.charCodeAt(0).toString(16).padStart(4, "0");
    out.set("url", Buffer.from(url));
    out.set("form", Buffer.from(url.replaceAll("%20", "+")));
    out.set("utf-16", Buffer.from(value, "utf16le"));
    const json = JSON.stringify(value).slice(1, -1);
    out.set("json", Buffer.from(json));
    out.set("json, ascii only", Buffer.from(json.replace(/[^\x00-\x7f]/g, escape)));
  }
  return out;
}

/**
 * The names of the forms in which a value is in the data. A form too short to be unique is an error for a secret;
 * for the short open values of the controls, such as a phone number, it is left out.
 */
export function find(data, value, { shortForms = "error" } = {}) {
  const found = [];
  for (const [form, needle] of forms(value)) {
    if (needle.length < 10) {
      if (shortForms === "skip") continue;
      throw new Error(`Too short to look for (${form})`);
    }
    if (data.includes(needle)) found.push(form);
  }
  return found;
}
