// Reads the tables of a plain pg_dump file.

const ESCAPES = { b: "\b", f: "\f", n: "\n", r: "\r", t: "\t", v: "\v" };
const unescape = (text) => text.replace(/\\(.)/g, (_, char) => ESCAPES[char] ?? char);

/** Returns table -> { rows: [{ column: text, Buffer (bytea) or null }], columns: { name: type } }. */
export function readDump(sql) {
  const tables = new Map();
  for (const [, name, body] of sql.matchAll(/^CREATE TABLE public\.(\w+) \(\n([\s\S]*?)\n\);/gm)) {
    const columns = {};
    for (const line of body.split("\n")) {
      const [, column, type] = /^ {4}(\w+) ([a-z]+)/.exec(line) ?? [];
      if (column && column !== "CONSTRAINT") columns[column] = type;
    }
    tables.set(name, { columns, rows: [] });
  }
  for (const [, name, list, body] of sql.matchAll(/^COPY public\.(\w+) \((.*)\) FROM stdin;\n([\s\S]*?)^\\\.$/gm)) {
    const { columns, rows } = tables.get(name);
    const names = list.split(", ").map((column) => column.replaceAll('"', ""));
    for (const line of body.split("\n").slice(0, -1)) {
      const values = line.split("\t").map((value, index) => {
        if (value === "\\N") return null;
        const text = unescape(value);
        return columns[names[index]] === "bytea" ? Buffer.from(text.slice(2), "hex") : text;
      });
      rows.push(Object.fromEntries(names.map((column, index) => [column, values[index]])));
    }
  }
  return tables;
}
