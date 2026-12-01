const {test}=require('node:test'),assert=require('node:assert/strict');const{mcnemar,ratioCI}=require('./h1.cjs');
test('exact paired McNemar handles symmetric and one-sided discordance',()=>{assert.equal(mcnemar(0,0).p,1);assert.equal(mcnemar(1,1).p,1);assert.ok(Math.abs(mcnemar(5,0).p-.0625)<1e-12);assert.ok(mcnemar(2000,0).logP< -1000);assert.equal(mcnemar(2000,0).p,0);});
test('paired risk ratio preserves point estimate and zero-cell limitation',()=>{assert.ok(Math.abs(ratioCI(100,20,20,1000).ratio-.2)<1e-12);assert.equal(ratioCI(100,0,0,1000),null)});
