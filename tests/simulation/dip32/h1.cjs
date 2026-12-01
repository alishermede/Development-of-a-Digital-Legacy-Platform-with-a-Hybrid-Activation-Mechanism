'use strict';
// Proposed H1 only: the protocol must be approved before interpreting a confirmatory result.
const {rng,sampleStress,evaluate,wilson}=require('./model.cjs');
const fs=require('fs'),path=require('path'),crypto=require('crypto');
function mcnemar(b,c){const n=b+c;if(!n)return {p:1,logP:0};let term=-n*Math.log(2),sum=term;for(let j=1;j<=Math.min(b,c);j++){term+=Math.log(n-j+1)-Math.log(j);const hi=Math.max(sum,term);sum=hi+Math.log(Math.exp(sum-hi)+Math.exp(term-hi));}const logP=Math.min(0,Math.log(2)+sum);return{p:Math.exp(logP),logP};}
function ratioCI(b,h,both,n){if(!b||!h)return null;const pb=b/n,ph=h/n,p11=both/n,ratio=ph/pb;const se=Math.sqrt(Math.max(0,(1-ph)/(n*ph)+(1-pb)/(n*pb)-2*(p11-ph*pb)/(n*ph*pb)));return{ratio,low:Math.exp(Math.log(ratio)-1.96*se),high:Math.exp(Math.log(ratio)+1.96*se),method:'paired delta log-risk-ratio; asymptotic'};}
module.exports={mcnemar,ratioCI};
if(require.main===module){
 const config={modelVersion:'0.3.0',seed:20261202,trials:100000,n:3,k:2,interval:30,waiting:7,horizon:180,approval:'proposed, awaiting supervisor approval',availability:.9,mistakeProbability:.04,responseModel:'tail5'};
 const random=rng(config.seed),worlds=Array.from({length:config.trials},()=>sampleStress(random)),rows=[];
 for(const absenceMedian of [5,10,20])for(const compromiseProbability of [0,.04,.45])for(const correlation of [0,.5]){
  if(compromiseProbability===0&&correlation)continue;
  const s={...config,absenceMedian,compromiseProbability,correlation},counts={base:0,wait:0,hybrid:0,missing:0,both:0,baseOnly:0,hybridOnly:0,waitOnly:0,hybridOnlyWait:0};
  for(const w of worlds){const r=evaluate(config,s,w);counts.base+=+r.alive.baseline;counts.wait+=+r.alive.baselineWaiting;counts.hybrid+=+r.alive.hybrid;counts.missing+=+r.deceased.hybridMissing;counts.both+=+(r.alive.baseline&&r.alive.hybrid);counts.baseOnly+=+(r.alive.baseline&&!r.alive.hybrid);counts.hybridOnly+=+(!r.alive.baseline&&r.alive.hybrid);counts.waitOnly+=+(r.alive.baselineWaiting&&!r.alive.hybrid);counts.hybridOnlyWait+=+(!r.alive.baselineWaiting&&r.alive.hybrid);}
  rows.push({absenceMedian,compromiseProbability,correlation,...counts,falseRate:counts.hybrid/config.trials,baselineRate:counts.base/config.trials,waitingBaselineRate:counts.wait/config.trials,nonReceiptRate:counts.missing/config.trials,nonReceiptCI:wilson(counts.missing,config.trials),mcnemar:mcnemar(counts.baseOnly,counts.hybridOnly),waitingMcnemar:mcnemar(counts.waitOnly,counts.hybridOnlyWait),riskRatio:ratioCI(counts.base,counts.hybrid,counts.both,config.trials)});
 }
 const sourceHashes=Object.fromEntries(['model.cjs','h1.cjs'].map(f=>[f,crypto.createHash('sha256').update(fs.readFileSync(path.join(__dirname,f))).digest('hex')]));
 const out=path.resolve(__dirname,'../../../docs/verification/dip32');fs.writeFileSync(path.join(out,'h1-results.json'),JSON.stringify({config,sourceHashes,rows})+'\n');
 const pct=x=>(100*x).toFixed(2)+'%';const lines=['# Proposed H1: exploratory results','', 'H1 is awaiting approval. These are synthetic exploratory checks, not confirmation of a pre-registered hypothesis or evidence of backend security. 100,000 worlds, default n=3/k=2/interval=30/waiting=7; horizon 180 days.','', '| Absence median (assumed days) | q (assumed) | rho | Timer false | Timer + wait false | Hybrid false | Non-receipt [Wilson 95%] | McNemar log(p), two-sided |','|---|---|---|---|---|---|---|---|'];
 for(const r of rows)lines.push(`| ${r.absenceMedian} | ${r.compromiseProbability} | ${r.correlation} | ${pct(r.baselineRate)} | ${pct(r.waitingBaselineRate)} | ${pct(r.falseRate)} | ${pct(r.nonReceiptRate)} [${pct(r.nonReceiptCI.low)}, ${pct(r.nonReceiptCI.high)}] | ${r.mcnemar.logP.toFixed(1)} |`);
 lines.push('','A p-value displayed numerically as 0 in JSON denotes floating-point underflow: logP is retained. Risk ratios and paired asymptotic intervals are in JSON; null means a zero event count prevents this approximation. The two-sided test is exploratory across sensitivity cells; no multiplicity-adjusted claim is made.','', 'The hybrid subset relationship follows from its extra gates. A small p-value therefore does not establish real security. The waiting-only control isolates some benefit due to delay. Neither control estimates Google or other commercial services. The non-receipt endpoint can fail the 10% criterion in adverse scenarios; no universal H1 acceptance is claimed. See sources-and-h1.md.','');
 fs.writeFileSync(path.join(out,'h1-summary.md'),lines.join('\n'));console.log('Wrote proposed-H1 exploratory results.');
}
