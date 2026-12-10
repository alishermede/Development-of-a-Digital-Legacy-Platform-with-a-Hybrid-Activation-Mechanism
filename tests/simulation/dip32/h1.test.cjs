const {test}=require('node:test'),assert=require('node:assert/strict');const{mcnemar,ratioCI}=require('./h1.cjs');
test('exact paired McNemar handles symmetric and one-sided discordance',()=>{assert.equal(mcnemar(0,0).p,1);assert.equal(mcnemar(1,1).p,1);assert.ok(Math.abs(mcnemar(5,0).p-.0625)<1e-12);assert.ok(mcnemar(2000,0).logP< -1000);assert.equal(mcnemar(2000,0).p,0);});
test('paired risk ratio preserves point estimate and zero-cell limitation',()=>{assert.ok(Math.abs(ratioCI(100,20,20,1000).ratio-.2)<1e-12);assert.equal(ratioCI(100,0,0,1000),null)});

test('paired reduction uses discordance and preserves negative/zero bounds',()=>{const {reductionCI}=require('./h1.cjs');const c=reductionCI(300,0,1000);assert.equal(c.reduction,.3);assert.ok(c.low<.3&&c.high>.3);const negative=reductionCI(0,300,1000);assert.equal(negative.reduction,-.3);assert.ok(negative.low<-.3&&negative.high>-.3);assert.equal(reductionCI(0,0,1000).low,0);});
