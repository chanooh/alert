import test from 'node:test';
import assert from 'node:assert/strict';
import { Interface } from 'ethers';
import { quoteReads } from './quote-reads.mjs';

const target='0x0000000000000000000000000000000000000001';
const abi=new Interface(['function quote(uint256) returns(uint256)']);
const batch=new Interface(['function aggregate3((address,bool,bytes)[]) payable returns((bool,bytes)[])']);
test('batch quotes preserve route order and tolerate individual failures',async()=>{
  let calls=0;
  const pool={call:async(method,[tx])=>{
    calls++;assert.equal(method,'eth_call');
    const [items]=batch.decodeFunctionData('aggregate3',tx.data);
    assert.equal(items.length,3);
    assert.ok(items.every(x=>x[0]===target&&x[1]));
    return batch.encodeFunctionResult('aggregate3',[[[true,abi.encodeFunctionResult('quote',[11n])],[false,'0x'],[true,abi.encodeFunctionResult('quote',[33n])]]]);
  }};
  const quotes=await quoteReads(pool,target,abi,'quote',[[1n],[2n],[3n]]);
  assert.deepEqual(quotes.map(x=>x?x[0]:null),[11n,null,33n]);assert.equal(calls,1);
});

test('batch transport failures can retry individual quote reads',async()=>{
  const pool={call:async(_, [tx])=>{
    if(tx.to!==target)throw Error('batch unsupported');
    return abi.encodeFunctionResult('quote',abi.decodeFunctionData('quote',tx.data));
  }};
  const quotes=await quoteReads(pool,target,abi,'quote',[[4n],[5n]]);
  assert.deepEqual(quotes.map(x=>x[0]),[4n,5n]);
});
