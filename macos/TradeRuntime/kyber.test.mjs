import test from 'node:test';
import assert from 'node:assert/strict';
import { ZeroAddress } from 'ethers';
import { KyberClient, kyberABI, kyberRouter } from './kyber.mjs';
import { NATIVE } from './outer.mjs';

const token='0x0000000000000000000000000000000000000001';
const wallet='0x0000000000000000000000000000000000000002';
const other='0x0000000000000000000000000000000000000003';
const args={chainId:8453,from:NATIVE,to:token,amount:100n,wallet,slippageBps:10000,expectedOutputDecimals:6};

function setup(overrides={}) {
  const calls=[];
  const client=new KyberClient({pool:{call:async()=>overrides.code??'0x60'},request:async(slug,endpoint,{params,body})=>{
    assert.equal(slug,'base');calls.push(endpoint);
    if(endpoint==='routes') {
      assert.equal(params.excludeRFQSources,'true');
      return {routerAddress:overrides.routeRouter??kyberRouter,routeSummary:{tokenIn:params.tokenIn,tokenOut:params.tokenOut,amountIn:params.amountIn,amountOut:'300',route:[[{exchange:'sample'}]]}};
    }
    assert.equal(body.sender,wallet);assert.equal(body.recipient,wallet);assert.equal(body.ignoreCappedSlippage,body.slippageTolerance>2000);
    const r=body.routeSummary,native=r.tokenIn===NATIVE;
    const desc=[r.tokenIn,r.tokenOut,[],[],[],overrides.fees??[],overrides.recipient??wallet,BigInt(r.amountIn),
      overrides.min??(body.slippageTolerance===10000?1n:270n),overrides.flags??(native?512n:516n),'0x'];
    return {routerAddress:kyberRouter,amountIn:r.amountIn,amountOut:r.amountOut,transactionValue:overrides.value??(native?r.amountIn:'0'),
      data:kyberABI.encodeFunctionData('swap',[[other,ZeroAddress,'0x',desc,'0x']])};
  }});
  return {client,calls};
}

test('Kyber preview uses only GET; execution validates native and ERC20 swap calldata',async()=>{
  const {client,calls}=setup();
  const q=await client.swap({...args,preview:true});assert.equal(q.output,'300');assert.equal(q.data,undefined);
  assert.deepEqual(calls,['routes']);
  const buy=await client.swap(args);
  assert.equal(buy.to,kyberRouter);assert.equal(buy.minOutput,'1');assert.equal(buy.value,100n);
  const sell=await client.swap({...args,from:token,to:NATIVE,slippageBps:1000});
  assert.equal(sell.value,0n);assert.equal(sell.minOutput,'270');
  assert.equal(await client.approval({chainId:8453,expectedSpender:kyberRouter}),kyberRouter);
  await assert.rejects(client.approval({chainId:8453,expectedSpender:other}),{code:'DEX_RESPONSE_INVALID'});
});

test('Kyber rejects missing code, route/spender mismatch and unsafe unsigned calldata',async()=>{
  for(const overrides of [{code:'0x'},{routeRouter:other},{recipient:other},{flags:513n},{fees:[1n]},{value:'101'},{min:269n}]) {
    await assert.rejects(setup(overrides).client.swap({...args,slippageBps:1000}),{code:'DEX_RESPONSE_INVALID'});
  }
});
