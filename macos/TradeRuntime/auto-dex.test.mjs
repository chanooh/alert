import test from 'node:test';
import assert from 'node:assert/strict';
import { AutoDexClient } from './auto-dex.mjs';

const nativeRouter='0x0000000000000000000000000000000000000011', okxSpender='0x0000000000000000000000000000000000000022', okxRouter='0x0000000000000000000000000000000000000033';
function setup(nativeOutput='997',okxOutput='1000') {
  const approvals=[];
  const native={chain:async()=>({dexTokenApproveAddress:nativeRouter}),swap:async p=>({output:nativeOutput,to:nativeRouter,provider:p.preferredProvider||'nativeV3'}),approval:async p=>{approvals.push(p);return nativeRouter}};
  const okx={chain:async()=>({dexTokenApproveAddress:okxSpender}),swap:async()=>({output:okxOutput,to:okxRouter}),approval:async p=>{approvals.push(p);return okxSpender}};
  return {client:new AutoDexClient({native,okx,toleranceBps:30}),native,okx,approvals};
}
test('auto route applies tolerance and pins selected spender independently of OKX router',async()=>{
  const {client,okx,approvals}=setup();await client.chain(56);
  assert.equal((await client.swap({chainId:56})).provider,'nativeV3');
  okx.swap=async()=>({output:'1001',to:okxRouter});
  const result=await client.swap({chainId:56});assert.equal(result.provider,'okx');assert.equal(result.spender,okxSpender);
  const pinned=await client.swap({chainId:56,preferredProvider:'okx'});assert.equal(pinned.to,okxRouter);
  assert.equal(await client.approval({provider:'okx',chainId:56,expectedSpender:pinned.spender}),okxSpender);
  assert.equal(approvals[0].expectedSpender,okxSpender);
});
test('auto route falls back when a source is unavailable',async()=>{
  const {client,okx}=setup();okx.chain=async()=>{throw Error('unavailable')};await client.chain(56);
  assert.equal((await client.swap({chainId:56})).provider,'nativeV3');
  await assert.rejects(client.swap({chainId:56,preferredProvider:'okx'}),{code:'DEX_UNAVAILABLE'});
  assert.throws(()=>new AutoDexClient({native:{},okx:{},toleranceBps:10001}),{code:'INVALID_ARGUMENT'});
});
test('auto keeps Aerodrome selected during post-approval re-quote',async()=>{
  const {client,native}=setup();let preferred;
  native.swap=async p=>{preferred=p.preferredProvider;return {output:'2000',to:nativeRouter,provider:'aerodrome'}};
  await client.chain(8453);assert.equal((await client.swap({chainId:8453})).provider,'aerodrome');
  await client.swap({chainId:8453,preferredProvider:'aerodrome'});assert.equal(preferred,'aerodrome');
});

test('auto compares three sources and reports the unavailable source without hiding other quotes',async()=>{
  const {native,okx}=setup();
  const kyber={chain:okx.chain,swap:async({preview})=>{assert.equal(preview,true);return {output:'1010',to:okxRouter}}};
  const client=new AutoDexClient({native,okx,kyber});
  let q=await client.swap({chainId:8453,preview:true});
  assert.equal(q.source,'kyberSwap');
  assert.deepEqual(q.candidates.map(x=>x.source),['nativeDex','kyberSwap','okx']);
  kyber.swap=async()=>{throw Error('rate limited')};
  q=await client.swap({chainId:8453,preview:true});
  assert.equal(q.source,'nativeDex');
  assert.equal(q.candidates.find(x=>x.source==='kyberSwap').error,'DEX_UNAVAILABLE');
});
