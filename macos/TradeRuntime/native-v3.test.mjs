import test from 'node:test';
import assert from 'node:assert/strict';
import { Interface } from 'ethers';
import { NativeV3Client } from './native-v3.mjs';
import { NativeDexClient } from './native-dex.mjs';
import { NATIVE } from './outer.mjs';

const abi=new Interface(['function factory() view returns(address)','function WETH9() view returns(address)','function quoteExactInput(bytes,uint256) returns(uint256,uint160[],uint32[],uint256)','function multicall(bytes[]) payable returns(bytes[])','function multicall(uint256,bytes[]) payable returns(bytes[])','function exactInput((bytes,address,uint256,uint256,uint256)) payable returns(uint256)','function unwrapWETH9(uint256,address) payable']);
const router='0x1b81d678ffb9c0263b24a97847620c99d213eb14', factory='0x0bfbcf9fa4f9c56b0f40a671ad40e0805a091865', wrapped='0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c';
const token='0x55d398326f99059ff775485246999027b3197955', wallet='0x0000000000000000000000000000000000001234';

test('V3 builds buy and sell multicalls with correct amount, recipient and minimum',async()=>{
  const pool={async call(method,params){
    if(method==='eth_getCode') return '0x6001';
    const parsed=abi.parseTransaction({data:params[0].data});
    if(parsed.name==='factory') return abi.encodeFunctionResult('factory',[factory]);
    if(parsed.name==='WETH9') return abi.encodeFunctionResult('WETH9',[wrapped]);
    if(parsed.name==='quoteExactInput') return abi.encodeFunctionResult('quoteExactInput',[200n,[],[],0n]);
    throw Error('unexpected call');
  }};
  const client=new NativeV3Client({pool});
  const buy=await client.swap({chainId:56,from:NATIVE,to:token,amount:100n,wallet,slippageBps:1000,expectedOutputDecimals:18});
  assert.equal(buy.to,router);assert.equal(buy.value,100n);assert.equal(buy.minOutput,'180');
  const buyCalls=abi.decodeFunctionData('multicall(bytes[])',buy.data)[0];
  const buyArgs=abi.decodeFunctionData('exactInput',buyCalls[0])[0];
  assert.equal(buyArgs[1].toLowerCase(),wallet);assert.equal(buyArgs[3],100n);assert.equal(buyArgs[4],180n);
  const sell=await client.swap({chainId:56,from:token,to:NATIVE,amount:100n,wallet,slippageBps:0,expectedOutputDecimals:18});
  const sellCalls=abi.decodeFunctionData('multicall(bytes[])',sell.data)[0];
  assert.equal(sell.value,0n);assert.equal(sellCalls.length,2);
  assert.equal(abi.decodeFunctionData('exactInput',sellCalls[0])[0][1].toLowerCase(),router);
  const unwrap=abi.decodeFunctionData('unwrapWETH9',sellCalls[1]);assert.equal(unwrap[0],200n);assert.equal(unwrap[1].toLowerCase(),wallet);
  await assert.rejects(client.approval({chainId:56,expectedSpender:wallet}),{code:'DEX_RESPONSE_INVALID'});
});

test('native route selector chooses best quote and pins the route after approval',async()=>{
  const dex=new NativeDexClient({pool:{}}), calls=[];
  dex.clients={nativeV2:{swap:async()=>({output:'10',provider:'nativeV2',to:wallet})},nativeV3:{swap:async()=>{calls.push('v3');return {output:'20',provider:'nativeV3',to:router}}}};
  assert.equal((await dex.swap({})).provider,'nativeV3');
  assert.equal((await dex.swap({preferredProvider:'nativeV2'})).provider,'nativeV2');
  assert.deepEqual(calls,['v3']);
  await assert.rejects(dex.swap({preferredProvider:'unknown'}),{code:'DEX_RESPONSE_INVALID'});
});
