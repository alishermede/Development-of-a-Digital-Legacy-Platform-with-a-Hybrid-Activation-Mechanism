"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const { release, falseReleases, daysToRelease, report } = require("./report-path.cjs");
const rules = { k: 2, interval: 7, waiting: 7 };

test("k confirmations start the waiting period without missed check-ins", () => {
  assert.equal(release("report", [1, 3, Infinity], rules), 10);
  assert.equal(release("silence", [1, 3, Infinity], rules), 17);
  assert.equal(release("silence", [1, 12, Infinity], rules), 19);
  assert.equal(release("timer", [Infinity, Infinity, Infinity], rules), 10);
});

test("silence and k - 1 confirmations never release", () => {
  for (const rule of ["silence", "report"])
    assert.equal(release(rule, [0, Infinity, Infinity], rules), Infinity);
});

test("nobody mistaken means no false release; the report is never later than the question after silence", () => {
  assert.deepEqual(falseReleases({ absence: 60, p: 0, runs: 2000, seed: 1 }), { timer: 2000, silence: 0, report: 0 });
  for (const absence of [9, 14, 30, 60]) {
    const c = falseReleases({ absence, p: 0.2, runs: 20000, seed: 2 });
    assert.ok(c.report >= c.silence);
  }
});

test("a long absence stays below the probability that at least k of n are mistaken", () => {
  const p = 0.2, runs = 100000, bound = 3 * p * p * (1 - p) + p ** 3;
  const share = falseReleases({ absence: 60, p, runs, seed: 3 }).report / runs;
  assert.ok(share < bound && share > 0.5 * bound, String(share));
});

test("the results are reproducible and match the committed file", () => {
  const { readFileSync } = require("node:fs");
  const { join } = require("node:path");
  const file = join(__dirname, "../../../docs/verification/dip54/results.md");
  assert.equal(readFileSync(file, "utf8").replaceAll("\r\n", "\n"), report());
  const days = daysToRelease({ median: 3, runs: 1000, seed: 4 });
  assert.ok(days.report[0] < days.silence[0]);
});
