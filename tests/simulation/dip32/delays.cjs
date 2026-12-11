'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { rng, sampleStress, evaluate, GRACE_DAYS, quantile, wilson } = require('./model.cjs');
const DAY = 86400000;
const ms = days => Math.round(days * DAY);

function timeline(policy, scenario, world, capsuleDelay = 0) {
  if (!Number.isInteger(capsuleDelay) || capsuleDelay < 0 || capsuleDelay > 365) throw Error('Invalid capsule delay');
  const result = evaluate(policy, scenario, world).deceased;
  const nextCheck = policy.interval * world.phase;
  const detection = nextCheck + 3 + GRACE_DAYS;
  const quorum = Number.isFinite(result.hybridDelay) ? result.hybridDelay - detection - policy.waiting : null;
  const delivery = quorum === null ? null : ms(result.hybridDelay + capsuleDelay);
  return {
    nextCheckMs: ms(nextCheck), escalationMs: ms(3), finalWindowMs: ms(GRACE_DAYS),
    quorumMs: quorum === null ? null : ms(quorum), waitingMs: ms(policy.waiting), capsuleDelayMs: ms(capsuleDelay),
    deliveryMs: delivery, noQuorum: quorum === null,
    received: delivery !== null && delivery <= ms(scenario.horizon),
  };
}

function summarize(values, horizon) {
  const received = values.filter(v => v.received).map(v => v.deliveryMs / DAY);
  const missing = values.length - received.length;
  return {
    trials: values.length, delivered: received.length, nonReceipts: missing,
    nonReceiptRate: missing / values.length, nonReceiptCI: wilson(missing, values.length),
    noQuorum: values.filter(v => v.noQuorum).length,
    finiteButBeyondHorizon: values.filter(v => !v.noQuorum && !v.received).length,
    horizonDays: horizon,
    conditionalMedianDays: quantile(received, .5), conditionalP90Days: quantile(received, .9),
    conditionalP95Days: quantile(received, .95), conditionalMaxDays: received.length ? Math.max(...received) : null,
  };
}

module.exports = { DAY, timeline, summarize };
if (require.main === module) {
  const config = JSON.parse(fs.readFileSync(path.join(__dirname, 'delays.json')));
  const random = rng(config.seed);
  const worlds = Array.from({ length: config.trials }, () => sampleStress(random));
  const rows = [];
  for (const scenario of config.scenarios) for (const quorum of config.quorums)
    for (const interval of config.intervals) for (const waiting of config.waiting)
      for (const capsuleDelay of config.capsuleDelays) {
        const policy = { ...quorum, interval, waiting };
        const values = worlds.map(w => timeline(policy, scenario, w, capsuleDelay));
        rows.push({ scenario: scenario.id, ...policy, capsuleDelay, ...summarize(values, scenario.horizon) });
      }
  const sourceHashes = Object.fromEntries(['model.cjs', 'delays.cjs', 'delays.json'].map(p => [p,
    crypto.createHash('sha256').update(fs.readFileSync(path.join(__dirname, p))).digest('hex')]));
  const out = path.resolve(__dirname, '../../../docs/verification/dip32');
  fs.writeFileSync(path.join(out, 'delays-results.json'), JSON.stringify({ config, sourceHashes, rows }) + '\n');
  const columns = Object.keys(rows[0]).filter(k => k !== 'nonReceiptCI');
  fs.writeFileSync(path.join(out, 'delays-results.csv'), columns.join(',') + '\n' + rows.map(r => columns.map(k => r[k] ?? '').join(',')).join('\n') + '\n');
  const fmt = x => x === null ? 'not observed' : x.toFixed(2);
  const lines = ['# DIP-48: release delays under explicit assumptions', '',
    `Collected computational results: seed ${config.seed}, ${config.trials} shared worlds per configuration, ${rows.length} configurations. No physical death, notification or backend experiment is represented.`, '',
    '## Method', '',
    'Time begins at the assumed death event. Next delivered check-in is uniform over the selected interval. Escalation takes 3 days, followed by the final 1-hour response window. Available honest trustees confirm with the configured response distribution; compromised trustees withhold. After the kth confirmation come the waiting period and per-capsule delay. All channels are assumed delivered: provider outages are not simulated in this experiment.', '',
    '`T = next check + 3 days + 1 hour + kth response + waiting + capsule delay`.', '',
    'The per-capsule delay begins at the end of the waiting period in this proposed model; confirm this anchor with the backend before using the fixtures as acceptance tests. The existing model supplies the quorum timing; this extension adds capsule delay without changing old false-release or H1 results.', '',
    'Report quantiles and maximum ONLY among deliveries within the 180-day horizon. A missing quorum is not assigned a finite delay and is not silently dropped from the non-receipt denominator. Finite deliveries after the horizon are counted separately. Maximum is a sample maximum, not a worst-case guarantee. Wilson intervals describe Monte Carlo sampling under assumptions only.', '',
    '## Reference policy: n=3, k=2, interval=30 days, waiting=7 days', '',
    '| Assumption set | Capsule delay, days | Median | p90 | p95 | Sample max | No receipt by 180d | No quorum | Finite beyond horizon |',
    '|---|---:|---:|---:|---:|---:|---:|---:|---:|'];
  for (const r of rows.filter(r => r.n === 3 && r.k === 2 && r.interval === 30 && r.waiting === 7))
    lines.push(`| ${r.scenario} | ${r.capsuleDelay} | ${fmt(r.conditionalMedianDays)} | ${fmt(r.conditionalP90Days)} | ${fmt(r.conditionalP95Days)} | ${fmt(r.conditionalMaxDays)} | ${(100 * r.nonReceiptRate).toFixed(2)}% | ${r.noQuorum} | ${r.finiteButBeyondHorizon} |`);
  lines.push('', '## Full sensitivity grid', '',
    '[CSV](delays-results.csv) and [JSON](delays-results.json) include all interval, threshold, waiting, capsule-delay and response-distribution combinations. The phase and trustee draws are shared across policies; repeated rows are not independent participants.', '',
    'Scenarios are hypothetical: perfect availability, availability=.9 with uniform 0-2 day responses, availability=.9 with an assumed 88% 0-2 day / 12% 2-5 day tail, and availability=.9 with 10% independent compromise/withholding. None is a measured human-response distribution.', '',
    '## Interpretation', '',
    'A longer interval adds uncertainty before the next check. Waiting and capsule delay add deterministic latency; the quorum adds delay and may prevent delivery when too few honest trustees remain. Increasing a delay can reduce observed conditional quantiles by censoring slow deliveries: always compare non-receipt alongside the conditional percentiles. A 180-day capsule delay alone leaves no delivery inside a 180-day horizon once detection and waiting are added.', '',
    'This analysis measures delay/availability, not a proof of confidentiality or false-activation resistance. Formal S1-S4 definitions belong to DIP-30. Backend equality, real provider timings, Telegram/SecureStorage and cross-device end-to-end results remain pending.', '',
    '## Reproduce', '', '```sh', 'node --test tests/simulation/dip32/delays.test.cjs', 'node tests/simulation/dip32/delays.cjs', '```', '',
    'Node.js 22+. No packages or network are needed. Source hashes accompany results. Existing scripts and their outputs are unchanged.', '');
  fs.writeFileSync(path.join(out, 'delays.md'), lines.join('\n'));
  // A static, portable figure: intervals at the reference quorum/wait/capsule delay.
  const plotted = rows.filter(r => r.scenario === 'available-tail' && r.n === 3 && r.k === 2 && r.waiting === 7 && r.capsuleDelay === 0);
  const svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="760" height="300" viewBox="0 0 760 300"><rect width="760" height="300" fill="white"/><g font-family="Arial" fill="#183e32"><text x="24" y="30" font-size="18">Conditional release delay (synthetic model, days)</text><text x="24" y="52" font-size="12">n=3, k=2, waiting=7, capsule delay=0; availability=.9, assumed tail5 responses</text>'];
  plotted.forEach((r, i) => { const y = 85 + i * 62; svg.push(`<text x="24" y="${y + 14}" font-size="12">Interval ${r.interval}d</text><rect x="130" y="${y}" width="${r.conditionalMedianDays * 5}" height="16" fill="#36775c"/><rect x="130" y="${y + 19}" width="${r.conditionalP95Days * 5}" height="9" fill="#acc6b8"/><text x="630" y="${y + 13}" font-size="11">median ${fmt(r.conditionalMedianDays)}</text><text x="630" y="${y + 28}" font-size="11">p95 ${fmt(r.conditionalP95Days)}</text>`); });
  svg.push('<text x="24" y="284" font-size="11">Conditional on receipt by 180 days; non-receipt is reported separately in the table.</text></g></svg>');
  fs.writeFileSync(path.join(out, 'delays.svg'), svg.join('\n'));
  console.log(`${rows.length} configurations; ${rows.length * config.trials} paired evaluations; delay report written.`);
}
