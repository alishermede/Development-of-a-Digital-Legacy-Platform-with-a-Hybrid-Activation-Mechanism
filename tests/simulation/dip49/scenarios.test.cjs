'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { document, text, FILE } = require('./scenarios.cjs');

test('the stored scenarios are those of the present models', () => {
  assert.equal(fs.readFileSync(FILE, 'utf8').replace(/\r\n/g, '\n'), text());
});

test('20 scenarios with different IDs cover releases, no quorum, cancellations, an answer and reports', () => {
  const { scenarios } = document();
  assert.equal(new Set(scenarios.map(s => s.id)).size, 20);
  const states = scenarios.map(s => s.expected.state);
  for (const state of ['RELEASED', 'AWAITING_CONFIRMATION', 'ACTIVE']) assert.ok(states.includes(state), state);
  const types = new Set(scenarios.flatMap(s => s.events.map(e => e.type)));
  assert.deepEqual([...types].sort(), ['ANSWER', 'CANCEL', 'CONFIRM', 'REPORT']);
});

test('the expected release is the k-th confirmation and the waiting period, to the millisecond', () => {
  for (const { id, policy, events, expected, horizonMs } of document().scenarios) {
    for (const e of events) assert.ok(Number.isSafeInteger(e.atMs) && e.atMs >= 0 && e.atMs <= horizonMs, id);
    assert.deepEqual(events.map(e => e.atMs), events.map(e => e.atMs).sort((a, b) => a - b), id);
    if (expected.releasedMs === null) continue;
    const kth = events.filter(e => e.type === 'CONFIRM')[policy.k - 1].atMs;
    assert.equal(expected.releasedMs, kth + policy.waiting * 86400000, id);
    assert.equal(expected.waitingMs, kth, id);
    assert.equal(expected.availableMs, expected.releasedMs + policy.capsuleDelay * 86400000, id);
  }
});
