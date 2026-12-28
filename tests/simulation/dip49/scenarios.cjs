'use strict';
// DIP-49: scenarios of the Monte Carlo models, written out so that the backend can run them (section 9.2).
// The policies and the kind of world are chosen here; every expected time comes from the models of DIP-32, DIP-48 and
// DIP-54. Usage: node tests/simulation/dip49/scenarios.cjs
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { rng, sampleStress, evaluate, GRACE_DAYS } = require('../dip32/model.cjs');
const { DAY, timeline } = require('../dip32/delays.cjs');
const { release } = require('../dip54/report-path.cjs');

const HOUR = 3600000;
const ms = days => Math.round(days * DAY);
const SEED = 20261229;

const perfect = { availability: 1, mistakeProbability: 0, compromiseProbability: 0, responseModel: 'uniform2', horizon: 180 };
const usual = { ...perfect, availability: .9 };
const tail = { ...usual, responseModel: 'tail5' };
const withholding = { ...tail, compromiseProbability: .1 };
/** Every trusted person of a living owner believes by mistake that something happened. */
const mistaken = { ...perfect, mistakeProbability: 1 };

const days = (s, t) => s.responseModel === 'tail5'
  ? (t.response < .88 ? 2 * t.response / .88 : 2 + 3 * (t.response - .88) / .12) : 2 * t.response;
const quantile = (s, d) => s.responseModel === 'tail5' ? (d < 2 ? d * .88 / 2 : .88 + (d - 2) * .12 / 3) : d / 2;
const compromised = (s, t) => t.compromise < s.compromiseProbability;
const confirms = (s, t) => !compromised(s, t) && t.available < s.availability;

/** The same world with every time on a whole millisecond, the resolution of the scenarios. */
function whole(p, s, w) {
  return { ...w, phase: ms(p.interval * w.phase) / DAY / p.interval,
    trustees: w.trustees.map(t => ({ ...t, response: quantile(s, ms(days(s, t)) / DAY) })) };
}

/** The first world with the wanted property; each scenario draws from its own seed, SEED + draw. */
function world(draw, p, s, wanted = () => true) {
  const random = rng(SEED + draw);
  for (let i = 0; i < 100000; i++) {
    const w = whole(p, s, sampleStress(random));
    if (wanted(w.trustees.slice(0, p.n), w)) return w;
  }
  throw Error('No such world');
}

/** A world written by hand: next check-in and responses in milliseconds; everybody is honest and available. */
function made(p, nextCheckMs, responsesMs, absenceMs) {
  const trustees = Array.from({ length: 5 }, (_, i) => ({ mistake: 0, compromise: 1, available: 0, response: (responsesMs[i] ?? 0) / DAY / 2 }));
  return { phase: nextCheckMs / DAY / p.interval, trustees, commonSwitch: 1, commonCompromise: 1, absenceQuantile: .5,
    absence: (absenceMs ?? 0) / DAY };
}

const policy = (n, k, interval, waiting, capsuleDelay = 0) => ({ n, k, interval, waiting, capsuleDelay });
const askedAt = p => ms(p.interval + 3 + GRACE_DAYS);
const byTime = (a, b) => a.atMs - b.atMs;

/** The owner is dead: the honest and available persons confirm. */
function dead(id, note, p, s, w) {
  const t = timeline(p, s, w, p.capsuleDelay);
  const deathMs = ms(p.interval) - t.nextCheckMs;
  const events = w.trustees.slice(0, p.n).flatMap((person, i) => confirms(s, person)
    ? [{ atMs: askedAt(p) + ms(days(s, person)), type: 'CONFIRM', person: i }] : []).sort(byTime);
  const available = t.noQuorum ? null : deathMs + t.deliveryMs;
  const released = available === null ? null : available - t.capsuleDelayMs;
  return { id, note, model: 'dip32/delays.cjs timeline', policy: p, absenceFromMs: deathMs, events,
    horizonMs: Math.max(deathMs + ms(s.horizon), (available ?? 0) + DAY),
    expected: { askedMs: askedAt(p), waitingMs: released === null ? null : released - t.waitingMs, releasedMs: released,
      availableMs: available, state: released === null ? 'AWAITING_CONFIRMATION' : 'RELEASED' } };
}

/** The owner is alive and away; the persons confirm by mistake, and the owner acts at once on the return. */
function alive(id, note, p, nextCheckMs, responsesMs, absenceMs) {
  const w = made(p, nextCheckMs, responsesMs, absenceMs);
  const { alive: outcome } = evaluate(p, mistaken, w);
  const from = ms(p.interval) - nextCheckMs;
  const back = from + absenceMs;
  const asked = outcome.baseline;
  const votes = w.trustees.slice(0, p.n).map((person, i) => ({ atMs: askedAt(p) + ms(2 * person.response), type: 'CONFIRM', person: i }))
    .sort(byTime);
  const kth = votes[p.k - 1].atMs;
  const events = [...votes.filter(e => e.atMs < back), { atMs: back, type: asked ? 'CANCEL' : 'ANSWER' }];
  const released = outcome.hybrid ? kth + ms(p.waiting) : null;
  return { id, note, model: 'dip32/model.cjs evaluate', policy: p, absenceFromMs: from, events, horizonMs: back + 60 * DAY,
    expected: { askedMs: asked ? askedAt(p) : null, waitingMs: asked && kth < back ? kth : null, releasedMs: released,
      availableMs: released, state: outcome.hybrid ? 'RELEASED' : 'ACTIVE' } };
}

/** A trusted person reports the event before the check-ins are missed (FR-ACT-17). ready: days from the last answer. */
function reported(id, note, p, ready) {
  const releasedDay = release('report', ready, p);
  const order = ready.map((d, i) => ({ atMs: ms(d), type: 'CONFIRM', person: i })).filter(e => Number.isFinite(e.atMs)).sort(byTime);
  const released = ms(releasedDay);
  return { id, note, model: 'dip54/report-path.cjs release', policy: p, absenceFromMs: 0,
    events: [{ ...order[0], type: 'REPORT' }, ...order], horizonMs: released + DAY,
    expected: { askedMs: order[0].atMs, waitingMs: released - ms(p.waiting), releasedMs: released, availableMs: released, state: 'RELEASED' } };
}

function scenarios() {
  const standard = policy(3, 2, 30, 7);
  const short = policy(3, 2, 7, 7);
  const single = policy(1, 1, 7, 1);
  const three = policy(5, 3, 7, 7, 30);
  const five = policy(5, 5, 30, 30);
  const long = policy(3, 2, 90, 30, 180);
  const least = policy(1, 1, 1, 1);
  const most = policy(5, 5, 180, 60, 365);
  const count = (s, list) => list.filter(t => confirms(s, t)).length;
  const asked = 3 * DAY + HOUR; // from the next check-in to the question
  const next = 4 * DAY;
  return [
    dead('D01', 'Default settings, everybody confirms', standard, perfect, world(1, standard, perfect)),
    dead('D02', 'One trusted person, the shortest waiting period', single, perfect, world(2, single, perfect)),
    dead('D03', '3 of 5, the capsule opens 30 days after the release', three, usual, world(3, three, usual, t => count(usual, t) >= 3)),
    dead('D04', '5 of 5, waiting period 30 days', five, usual, world(4, five, usual, t => count(usual, t) === 5)),
    dead('D05', 'Interval 90 days, the capsule opens 180 days after the release', long, usual, world(5, long, usual, t => count(usual, t) >= 2)),
    dead('D06', 'The second confirmation takes more than two days', standard, tail,
      world(6, standard, tail, t => count(tail, t) === 3 && t.filter(x => days(tail, x) > 2).length === 2)),
    dead('D07', 'One person withholds, the other two confirm', standard, withholding,
      world(7, standard, withholding, t => t.some(x => compromised(withholding, x)) && count(withholding, t) === 2)),
    dead('D08', 'Only one of three confirms: no release', short, usual, world(8, short, usual, t => count(usual, t) === 1)),
    dead('D09', 'Both confirm at the very moment the answer window ends', short, perfect, made(short, next, [0, 0, DAY])),
    dead('D10', 'The second and the third confirm at the same millisecond', short, perfect, made(short, next, [5 * HOUR + 1, 30 * HOUR + 7, 30 * HOUR + 7])),
    dead('D11', 'The smallest settings: interval 1 day, waiting period 1 day', least, perfect, world(11, least, perfect)),
    dead('D12', 'The largest settings: interval 180 days, waiting period 60 days, delay 365 days', most, perfect, world(12, most, perfect)),
    alive('A01', 'Back before the second confirmation', short, next, [2 * HOUR, 40 * HOUR, 47 * HOUR], next + asked + 20 * HOUR),
    alive('A02', 'Back in the middle of the waiting period', short, next, [2 * HOUR, 40 * HOUR, 47 * HOUR], next + asked + 5 * DAY),
    alive('A03', 'Back one millisecond before the end of the waiting period', short, next, [2 * HOUR, 40 * HOUR, 47 * HOUR], next + asked + 40 * HOUR + 7 * DAY - 1),
    alive('A04', 'Back exactly at the end of the waiting period: the cancellation wins', short, next, [2 * HOUR, 40 * HOUR, 47 * HOUR], next + asked + 40 * HOUR + 7 * DAY),
    alive('A05', 'Back one millisecond after the end of the waiting period: false release', short, next, [2 * HOUR, 40 * HOUR, 47 * HOUR], next + asked + 40 * HOUR + 7 * DAY + 1),
    alive('A06', 'Back exactly at the end of the final answer window: the answer wins', short, next, [2 * HOUR, 40 * HOUR, 47 * HOUR], next + asked),
    reported('R01', 'Two persons act before the first missed check-in', short, [2.25, 3.5, Infinity]),
    reported('R02', 'The second person acts after the time at which silence alone would ask', short, [5, 12.75, Infinity]),
  ];
}

/** Marks the confirmations after the k-th: the model ignores them, and the backend refuses them. */
function marked(s) {
  let confirmations = 0;
  return { ...s, events: s.events.map(e => e.type === 'CONFIRM' && ++confirmations > s.policy.k ? { ...e, afterQuorum: true } : e) };
}

function document() {
  const hash = f => crypto.createHash('sha256').update(fs.readFileSync(path.join(__dirname, f), 'utf8').replace(/\r\n/g, '\n')).digest('hex');
  return {
    about: 'Generated by tests/simulation/dip49/scenarios.cjs; do not edit by hand. Read by ModelScenariosTests of the backend.',
    units: 'Milliseconds from the last answer of the owner, which is at the check-in time (10:00).',
    order: ['the owner (ANSWER, CANCEL)', 'events of the activation that are due', 'trusted persons (REPORT, then CONFIRM, in the order of the list)'],
    seed: SEED,
    sourceHashes: Object.fromEntries(['../dip32/model.cjs', '../dip32/delays.cjs', '../dip54/report-path.cjs'].map(f => [f.slice(3), hash(f)])),
    scenarios: scenarios().map(marked),
  };
}

const FILE = path.join(__dirname, 'scenarios-for-backend.json');
const text = () => JSON.stringify(document(), null, 1) + '\n';
module.exports = { document, text, FILE };
if (require.main === module) { fs.writeFileSync(FILE, text()); console.log(`${document().scenarios.length} scenarios written.`); }
