const { test } = require('node:test');
const assert = require('node:assert/strict');
const { timeline, summarize, DAY } = require('./delays.cjs');
const { sampleStress, rng } = require('./model.cjs');
const policy = { n: 3, k: 2, interval: 30, waiting: 7 };
const scenario = { availability: 1, mistakeProbability: 0, compromiseProbability: 0, horizon: 180 };
function world() { return { ...sampleStress(rng(1)), phase: .5, trustees: Array.from({ length: 5 }, () => ({ available: 0, compromise: 1, mistake: 1, response: 0 })) }; }
test('manual delay includes the final one-hour window and capsule delay', () => {
  const t = timeline(policy, scenario, world(), 30);
  assert.equal(t.deliveryMs, (15 + 3 + 7 + 30) * DAY + 3600000);
  assert.equal(t.deliveryMs, t.nextCheckMs + t.escalationMs + t.finalWindowMs + t.quorumMs + t.waitingMs + t.capsuleDelayMs);
});
test('kth response, not the first or last, drives waiting', () => {
  const w = world(); w.trustees[0].response = .1; w.trustees[1].response = .5; w.trustees[2].response = .9;
  assert.equal(timeline(policy, scenario, w).quorumMs, DAY);
});
test('no quorum remains missing rather than becoming a finite delay', () => {
  const t = timeline(policy, { ...scenario, availability: 0 }, world());
  assert.equal(t.deliveryMs, null); assert.equal(t.received, false);
  const s = summarize([t], 180); assert.equal(s.noQuorum, 1); assert.equal(s.conditionalMedianDays, null);
});
test('receipt at the horizon counts; later receipt is censored', () => {
  const t = timeline(policy, scenario, world());
  assert.equal(timeline(policy, { ...scenario, horizon: t.deliveryMs / DAY }, world()).received, true);
  const late = timeline(policy, { ...scenario, horizon: (t.deliveryMs - 1) / DAY }, world());
  assert.equal(late.received, false); assert.equal(summarize([late], 180).finiteButBeyondHorizon, 1);
});
test('adding capsule delay shifts finite delivery exactly and rejects invalid delays', () => {
  assert.equal(timeline(policy, scenario, world(), 30).deliveryMs - timeline(policy, scenario, world(), 0).deliveryMs, 30 * DAY);
  assert.throws(() => timeline(policy, scenario, world(), -1));
});
test('all-missing sample reports no misleading zero percentile', () => {
  const t = timeline(policy, scenario, world(), 180); const s = summarize([t, t], 180);
  assert.equal(s.nonReceiptRate, 1); assert.equal(s.conditionalP95Days, null); assert.equal(s.conditionalMaxDays, null);
});
