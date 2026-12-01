import test from 'node:test';
import assert from 'node:assert/strict';
import { Interface } from 'ethers';
import { AerodromeClient } from './aerodrome.mjs';
import { NATIVE } from './outer.mjs';

const router='0xcf77a3ba9a5ca399b7c97c74d54e5b1beb874e43',factory='0x420dd381b31aef6683db6b902084cb0ffece40da',wrapped='0x4200000000000000000000000000000000000006';
const token='0x833589fcd6edb6e08f4c7c32d4f71b54bda02913',wallet='0x0000000000000000000000000000000000001234';
const routes='(address from,address to,bool stable,address factory)[]';
const abi=new Interface(['function defaultFactory() view returns(address)','function weth() view returns(address)',`function getAmountsOut(uint256,${routes}) returns(uint256[])`,`function swapExactETHForTokensSupportingFeeOnTransferTokens(uint256,${routes},address,uint256) payable`]);
test('Aerodrome checks factory and selects the best stable or volatile pool',async()=>{
  const pool={async call(method,params){
    if(method==='eth_getCode')return '0x6001';
    const p=abi.parseTransaction({data:params[0].data});
    if(p.name==='defaultFactory')return abi.encodeFunctionResult(p.name,[factory]);
    if(p.name==='weth')return abi.encodeFunctionResult(p.name,[wrapped]);
    if(p.name==='getAmountsOut')return abi.encodeFunctionResult(p.name,[[p.args[0],p.args[1][0].stable?200n:100n]]);
    throw Error('unexpected');
  }};
  const dex=new AerodromeClient({pool}),q=await dex.swap({chainId:8453,from:NATIVE,to:token,amount:100n,wallet,slippageBps:1000,expectedOutputDecimals:6});
  const args=abi.decodeFunctionData('swapExactETHForTokensSupportingFeeOnTransferTokens',q.data);
  assert.equal(q.to,router);assert.equal(q.output,'200');assert.equal(q.value,100n);assert.equal(args[0],180n);assert.equal(args[1][0].stable,true);assert.equal(args[2].toLowerCase(),wallet);
  await assert.rejects(dex.chain(1),{code:'DEX_UNSUPPORTED_CHAIN'});
  await assert.rejects(dex.approval({chainId:8453,expectedSpender:wallet}),{code:'DEX_RESPONSE_INVALID'});
});
