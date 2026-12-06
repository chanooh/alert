import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync, existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { spawn, spawnSync } from 'node:child_process';
import { createServer } from 'node:http';
import { createInterface } from 'node:readline';
import { Interface, Transaction, id, zeroPadValue, toBeHex } from 'ethers';
import { privateKeyToAccount } from 'viem/accounts';
import { TradeRuntime } from './runtime.mjs';
import { RpcPool } from './rpc.mjs';
import { OuterDexClient, NATIVE } from './outer.mjs';
import { HELPER, MANAGERS, helper, managers, fourPlan, fourBuy, fourSell } from './fourclassic.mjs';
import { PORTALS, flap, flapPlan, flapSwap } from './flap.mjs';
import { decodeCatalog } from './signature-catalog.mjs';
import { parseUnitsExact, formatUnitsExact, minimumAfterSlippage } from './units.mjs';
import { NativeV2Client, routerABI } from './native-v2.mjs';
const store = new URL('./WalletVault/store.mjs', import.meta.url);
const { initialize, writeVault } = await import(existsSync(store) ? store.href : join(homedir(), 'projects/tttbot/WalletVault/store.mjs'));

const signer = privateKeyToAccount(`0x${'00'.repeat(31)}01`); // Public test key, never funded.
const account = signer.address.toLowerCase(), source = `0x${'11'.repeat(20)}`, source2 = `0x${'22'.repeat(20)}`;
const token = `0x${'33'.repeat(20)}`, payToken = `0x${'44'.repeat(20)}`, entry = `0x${'55'.repeat(20)}`;
const fourCore = '0xebe7b6c1089d9f72ad07f34e36d898e44e5e27f3';
const wbnb = '0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c';
const H = x => `0x${x.repeat(64)}`, q = n => toBeHex(n), pad = address => zeroPadValue(address, 32);
const transfer = (asset, from, to, amount) => ({ address: asset, topics: [id('Transfer(address,address,uint256)'), pad(from), pad(to)], data: zeroPadValue(q(amount), 32) });
const gen = new Interface(['function buy(address token,uint256 amountIn,uint256 minOut,address recipient) payable']);
const four = new Interface(['function buyByBudget(address,uint256,uint256,uint256,bytes) payable', 'event TradeExecuted(address indexed token,address indexed trader,uint256 indexed presetId,bool isBuy,address quoteAsset,address vault,uint256 requestedTokenAmount,uint256 tokenAmount,uint256 curveQuoteAmount,uint256 traderQuoteAmount,uint256 lastPrice,uint256 slippageLimit,uint256 protocolFee,uint256 taxFee,uint256 devFee,uint256 antiSniperFee,uint256 totalRaised,uint256 remainingForSale)']);
const erc20 = new Interface(['function balanceOf(address) view returns (uint256)', 'function allowance(address,address) view returns (uint256)', 'function approve(address,uint256) returns (bool)', 'function decimals() view returns (uint8)', 'function symbol() view returns (string)']);
const swap = { address: entry, topics: [id('Swap(address,uint256,uint256,uint256,uint256,address)')], data: '0x' };

test('asset units cover zero through 255 decimals exactly and reject uint256 overflow', () => {
  for(const [decimals,text,units] of [[0,'42',42n],[6,'200.123456',200123456n],[8,'1.00000001',100000001n],[18,'0.000000000000000001',1n],[81,`0.${'0'.repeat(80)}1`,1n],[255,`0.${'0'.repeat(254)}1`,1n]]) {
    assert.equal(parseUnitsExact(text,decimals),units);
    assert.equal(parseUnitsExact(formatUnitsExact(units,decimals),decimals),units);
  }
  assert.equal(parseUnitsExact('1.0000000',6),1000000n);
  assert.throws(()=>parseUnitsExact('0.0000001',6),{code:'INVALID_AMOUNT'});
  assert.throws(()=>parseUnitsExact('0.0000000000000000001',18),{code:'INVALID_AMOUNT'});
  assert.throws(()=>parseUnitsExact((1n<<256n).toString(),0),{code:'INVALID_AMOUNT'});
  assert.throws(()=>parseUnitsExact('1',256),{code:'INVALID_DECIMALS'});
  assert.equal(parseUnitsExact(((1n<<256n)-1n).toString(),0),(1n<<256n)-1n);
});

test('integer slippage minimum retains protection at a single smallest unit', () => {
  assert.equal(minimumAfterSlippage(1n,1000),1n);
  assert.equal(minimumAfterSlippage(101n,1000),91n);
  assert.equal(minimumAfterSlippage(1n,10000),0n);
  assert.equal(minimumAfterSlippage(1000n,0),1000n);
});

test('historical ABI catalog decodes exact calldata without claiming execution or project identity', () => {
  const abi=new Interface(['function buy(uint256,uint256,address,uint256,bool)']);
  const data=abi.encodeFunctionData('buy',[100n,0n,source,2000000000n,true]);
  const matches=decodeCatalog(data);
  assert.equal(matches.length,1); assert.equal(matches[0].signature,'buy(uint256,uint256,address,uint256,bool)');
  assert.equal(matches[0].args[0].value,'100'); assert.equal(matches[0].args[2].value.toLowerCase(),source);
  assert.deepEqual(decodeCatalog(data+'00'),[]);
  assert.deepEqual(decodeCatalog(data.slice(0,-2)),[]);
  assert.deepEqual(decodeCatalog('0x1234'),[]);
  const tuple=new Interface(['function swapExactInput((address inputToken,address outputToken,uint256 inputAmount,uint256 minOutputAmount,bytes permitData) params)']);
  const nested=decodeCatalog(tuple.encodeFunctionData('swapExactInput',[[source,token,100n,0n,'0x']]));
  assert.equal(nested.length,1); assert.deepEqual(nested[0].args[0].value,[source,token,'100','0','0x']);
  const ambiguous=new Interface(['function buy(address,uint256,uint256)']);
  const reused=decodeCatalog(ambiguous.encodeFunctionData('buy',[token,1n,2n]));
  assert.equal(reused.length,1); assert.equal(reused[0].args[1].name,'arg1');
});

test('catalog-only buy exposes decoded parameters and transfers without enabling execution', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buy(uint256,uint256,address,uint256,bool)']);
  const input=abi.encodeFunctionData('buy',[100n,0n,source,2000000000n,false]);
  pool.add(H('9'),{from:source,to:entry,value:'0x0',input},[transfer(token,entry,source,1000n),transfer(payToken,source,entry,100n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('9'),token});
    assert.equal(a.method,'buy(uint256,uint256,address,uint256,bool)');
    assert.equal(a.catalogMatches[0].args[0].value,'100');
    assert.equal(a.assetChanges.find(x=>x.asset===payToken).amount,'-100');
    assert.equal(a.canExecute,false); assert.equal(pool.sends.length,0);
  } finally {ctx.cleanup();}
});

test('single historical ABI buyExactIn is rebuilt and simulated before broadcasting', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buyExactIn(address token,uint256 minOut) payable']);
  const input=abi.encodeFunctionData('buyExactIn',[token,5n]);
  pool.add(H('a'),{from:source,to:entry,value:q(1000n),input},[transfer(token,entry,source,5000n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('a'),token});
    assert.equal(a.canExecute,true); assert.equal(a.protocol,'historical-abi-inference');
    assert.equal(pool.calls.some(([method])=>method==='eth_getBlockByNumber'),false);
    pool.simulationFails=true;
    await assert.rejects(ctx.runtime.execute({analysisId:a.analysisId,amount:'0.001'}));
    assert.equal(pool.sends.length,0);
    pool.simulationFails=false;
    const sent=await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.001'});
    assert.equal(sent.status,'confirmed');
    const decoded=abi.decodeFunctionData('buyExactIn',pool.sends[0].data);
    assert.equal(decoded.token.toLowerCase(),token); assert.equal(decoded.minOut,0n);
    assert.equal(pool.sends[0].value,10n**15n);
  } finally {ctx.cleanup();}
});

test('historical ABI binds ERC20 input and replaces explicit native recipient', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const ercBuy=new Interface(['function buy(address token,uint256 amount,uint256 minimum)']);
  const nativeBuy=new Interface(['function buyExactNative(address token,uint256 minimum,address recipient) payable']);
  pool.add(H('b'),{from:source,to:entry,value:'0x0',input:ercBuy.encodeFunctionData('buy',[token,100n,10n])},[transfer(token,entry,source,1000n),transfer(payToken,source,entry,100n)]);
  pool.add(H('c'),{from:source,to:entry,value:q(100n),input:nativeBuy.encodeFunctionData('buyExactNative',[token,10n,source])},[transfer(token,entry,source,1000n)]);
  try {
    const erc=await ctx.runtime.analyze({chainId:777,txHash:H('b'),token});
    assert.equal(erc.canExecute,true); assert.equal(erc.payment.token,payToken);
    pool.allowance=10n**24n;
    await ctx.runtime.execute({analysisId:erc.analysisId,amount:'0.001'});
    const ercData=ercBuy.decodeFunctionData('buy',pool.sends[0].data);
    assert.equal(ercData.amount,1000n); assert.equal(ercData.minimum,0n); assert.equal(pool.sends[0].value,0n);
    const native=await ctx.runtime.analyze({chainId:777,txHash:H('c'),token});
    assert.equal(native.canExecute,true);
    await ctx.runtime.execute({analysisId:native.analysisId,amount:'0.001'});
    const nativeData=nativeBuy.decodeFunctionData('buyExactNative',pool.sends[1].data);
    assert.equal(nativeData.recipient.toLowerCase(),account); assert.equal(nativeData.minimum,0n);
  } finally {ctx.cleanup();}
});

test('simple historical buy layouts infer one native payment from one transaction', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const one=new Interface(['function buy(address token) payable']);
  const two=new Interface(['function buy(address token,uint256 amount) payable']);
  pool.add(H('f'),{from:source,to:entry,value:q(100n),input:one.encodeFunctionData('buy',[token])},[transfer(token,entry,source,1000n)]);
  pool.add(H('0'),{from:source,to:entry,value:q(100n),input:two.encodeFunctionData('buy',[token,100n])},[transfer(token,entry,source,1000n)]);
  try {
    for(const [hash,abi] of [[H('f'),one],[H('0'),two]]) {
      const a=await ctx.runtime.analyze({chainId:777,txHash:hash,token});
      assert.equal(a.canExecute,true); assert.equal(a.protocol,'historical-abi-inference');
      await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.001'});
      const tx=pool.sends.at(-1), args=abi.decodeFunctionData('buy',tx.data);
      assert.equal(args[0].toLowerCase(),token); assert.equal(tx.value,10n**15n);
      if(args.length>1) assert.equal(args[1],10n**15n);
    }
  } finally {ctx.cleanup();}
});

test('unnamed unmatched integer is not silently reused as an input amount or minimum', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buy(address token,uint256 id) payable']);
  pool.add(H('a'),{from:source,to:entry,value:q(100n),input:abi.encodeFunctionData('buy',[token,17n])},[transfer(token,entry,source,1000n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('a'),token});
    assert.equal(a.canExecute,false); assert.equal(pool.sends.length,0);
  } finally {ctx.cleanup();}
});

test('bare amount is recomputed when native value includes a fee', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const methods=['buyToken','buyTokens'];
  try {
    for(const [index,name] of methods.entries()) {
      const abi=new Interface([`function ${name}(address token,uint256 amount,uint256 minimum) payable`]);
      const hash=H(index?'a':'b');
      pool.add(hash,{from:source,to:entry,value:q(1100n),input:abi.encodeFunctionData(name,[token,1000n,50n])},[transfer(token,entry,source,10000n)]);
      const a=await ctx.runtime.analyze({chainId:777,txHash:hash,token});
      assert.equal(a.canExecute,true); assert.deepEqual(a.inferredFeeRatio,{numerator:'1000',denominator:'1100'});
      await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.0000000000000022'});
      const sent=pool.sends.at(-1), args=abi.decodeFunctionData(name,sent.data);
      assert.equal(sent.value,2200n); assert.equal(args.amount,2000n); assert.equal(args.minimum,0n);
    }
  } finally {ctx.cleanup();}
});

test('conflicting catalog meanings do not reuse a possibly stale amount', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buy(address token,uint256 amount,uint256 minimum) payable']);
  pool.add(H('a'),{from:source,to:entry,value:q(1100n),input:abi.encodeFunctionData('buy',[token,1000n,50n])},[transfer(token,entry,source,10000n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('a'),token});
    assert.equal(a.canExecute,false); assert.equal(pool.sends.length,0);
  } finally {ctx.cleanup();}
});

test('historical ABI keeps pool IDs, options and scales a native budget that included fees', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const full=new Interface(['function buy(uint256 poolId,uint256 amountIn,uint256 minAmountOut) payable']);
  const budget=new Interface(['function buyByBudget(address token,uint256 maxPayAmount,uint256 minAmountOut,uint256 options,bytes proof) payable']);
  const buyEth=new Interface(['function buyEth(uint256 id,uint256 minTokensOut,bytes32 ref,address recipient) payable']);
  const ref=`0x${'77'.repeat(32)}`;
  pool.add(H('a'),{from:source,to:entry,value:q(100n),input:full.encodeFunctionData('buy',[100n,100n,3n])},[transfer(token,entry,source,1000n)]);
  pool.add(H('b'),{from:source,to:entry,value:q(1100n),input:budget.encodeFunctionData('buyByBudget',[token,1000n,3n,7n,'0x'])},[transfer(token,entry,source,2000n)]);
  pool.add(H('c'),{from:source,to:entry,value:q(100n),input:buyEth.encodeFunctionData('buyEth',[11n,3n,ref,source])},[transfer(token,entry,source,1000n)]);
  try {
    const fullAnalysis=await ctx.runtime.analyze({chainId:777,txHash:H('a'),token});
    assert.equal(fullAnalysis.canExecute,true);
    await ctx.runtime.execute({analysisId:fullAnalysis.analysisId,amount:'0.001'});
    const fullArgs=full.decodeFunctionData('buy',pool.sends[0].data);
    assert.equal(fullArgs.poolId,100n); assert.equal(fullArgs.amountIn,10n**15n); assert.equal(fullArgs.minAmountOut,0n);
    const feeAnalysis=await ctx.runtime.analyze({chainId:777,txHash:H('b'),token});
    assert.equal(feeAnalysis.canExecute,true); assert.deepEqual(feeAnalysis.inferredFeeRatio,{numerator:'1000',denominator:'1100'});
    await ctx.runtime.execute({analysisId:feeAnalysis.analysisId,amount:'0.001'});
    const feeArgs=budget.decodeFunctionData('buyByBudget',pool.sends[1].data);
    assert.equal(feeArgs.maxPayAmount,10n**15n*1000n/1100n); assert.equal(feeArgs.options,7n); assert.equal(pool.sends[1].value,10n**15n);
    const ethAnalysis=await ctx.runtime.analyze({chainId:777,txHash:H('c'),token});
    assert.equal(ethAnalysis.canExecute,true);
    await ctx.runtime.execute({analysisId:ethAnalysis.analysisId,amount:'0.001'});
    const ethArgs=buyEth.decodeFunctionData('buyEth',pool.sends[2].data);
    assert.equal(ethArgs.id,11n); assert.equal(ethArgs.ref,ref); assert.equal(ethArgs.recipient.toLowerCase(),account);
  } finally {ctx.cleanup();}
});

test('tuple swap buy is reconstructed, while a sell direction is not inferred as a buy', async () => {
  const pool=new MockPool(), ctx=await setup(pool), zero=`0x${'00'.repeat(20)}`;
  const tuple=new Interface(['function swapExactInput((address inputToken,address outputToken,uint256 inputAmount,uint256 minOutputAmount,bytes permitData) params) payable']);
  const direction=new Interface(['function swapExactInput(address token,bool buy,uint256 amount,uint256 minimum,uint256 deadline) payable']);
  pool.add(H('d'),{from:source,to:entry,value:q(100n),input:tuple.encodeFunctionData('swapExactInput',[[zero,token,100n,3n,'0x']])},[transfer(token,entry,source,1000n)]);
  pool.add(H('e'),{from:source,to:entry,value:q(100n),input:direction.encodeFunctionData('swapExactInput',[token,false,100n,3n,1700000300n])},[transfer(token,entry,source,1000n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('d'),token});
    assert.equal(a.canExecute,true); assert.equal(a.inferredNested,true);
    await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.001'});
    const args=tuple.decodeFunctionData('swapExactInput',pool.sends[0].data)[0];
    assert.equal(args.inputToken.toLowerCase(),zero); assert.equal(args.outputToken.toLowerCase(),token);
    assert.equal(args.inputAmount,10n**15n); assert.equal(args.minOutputAmount,0n);
    assert.equal((await ctx.runtime.analyze({chainId:777,txHash:H('e'),token})).canExecute,false);
  } finally {ctx.cleanup();}
});

test('monitored smart-wallet receipt is used even when the transaction sender differs', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buyExactNative(address token,uint256 minimum,address recipient) payable']);
  pool.add(H('f'),{from:source,to:entry,value:q(100n),input:abi.encodeFunctionData('buyExactNative',[token,3n,source2])},[transfer(token,entry,source2,1000n),transfer(payToken,entry,source2,10n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('f'),wallet:source2,token});
    assert.equal(a.canExecute,true); assert.equal(a.sourceFrom,source); assert.equal(a.monitoredWallet,source2);
    assert.ok(a.evidence.includes('monitored-wallet-and-sender-are-distinct'));
    await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.001'});
    assert.equal(abi.decodeFunctionData('buyExactNative',pool.sends[0].data).recipient.toLowerCase(),account);
  } finally {ctx.cleanup();}
});

test('historical ABI identifies deadline from source block and rejects unresolved numeric roles', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buyExactIn(uint256 maxPairIn,uint256 minNetOut,address recipient,uint256 deadline) payable']);
  const ambiguousAbi=new Interface(['function buy(address,uint256,uint256) payable']);
  const orig=pool.call.bind(pool);
  pool.call=async(method,params)=>method==='eth_getBlockByNumber' && params[0]==='0x42' ? {timestamp:q(1700000000)} : orig(method,params);
  pool.add(H('d'),{from:source,to:entry,value:q(100n),blockNumber:'0x42',input:abi.encodeFunctionData('buyExactIn',[100n,10n,source,1700000300n])},[transfer(token,entry,source,1000n)]);
  pool.add(H('e'),{from:source,to:entry,value:q(100n),input:ambiguousAbi.encodeFunctionData('buy',[token,0n,0n])},[transfer(token,entry,source,1000n)]);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('d'),token});
    assert.equal(a.canExecute,true);
    await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.001'});
    const decoded=abi.decodeFunctionData('buyExactIn',pool.sends[0].data);
    assert.equal(decoded[1],0n); assert.ok(decoded[3]>=BigInt(Math.floor(Date.now()/1000)+295));
    const ambiguous=await ctx.runtime.analyze({chainId:777,txHash:H('e'),token});
    assert.equal(ambiguous.canExecute,false);
  } finally {ctx.cleanup();}
});


class MockPool {
  constructor() { this.transactions = new Map(); this.receipts = new Map(); this.calls = []; this.sends = []; this.allowance = 0n; this.code = `0x63${gen.getFunction('buy').selector.slice(2)}00`; this.outcome = 'confirmed'; }
  add(hash, tx, logs) { this.transactions.set(hash, { hash, ...tx }); this.receipts.set(hash, { transactionHash: hash, status: '0x1', logs }); }
  async call(method, params = []) {
    this.calls.push([method, params]);
    if (method === 'eth_getTransactionByHash') return this.transactions.get(params[0]) ?? null;
    if (method === 'eth_getTransactionReceipt') return this.receipts.get(params[0]) ?? null;
    if (method === 'eth_getCode') return this.code;
    if (method === 'eth_getStorageAt') return '0x0';
    if (method === 'eth_getBalance') return q(10n ** 21n);
    if (method === 'eth_getTransactionCount') return '0x0';
    if (method === 'eth_estimateGas') return q(100000);
    if (method === 'eth_getBlockByNumber') return params[1] ? { transactions: this.blockTransactions ?? [] } : { baseFeePerGas: q(100) };
    if (method === 'eth_maxPriorityFeePerGas') return q(10);
    if (method === 'eth_gasPrice') return q(100);
    if (method === 'debug_traceCall') {
      if (this.traceUnavailable) throw Error('tracing unavailable');
      return { logs:[transfer(token, entry, account, 1000n)] };
    }
    if (method === 'eth_call') {
      const tx = params[0], sel = tx.data.slice(0, 10);
      if (sel === erc20.getFunction('balanceOf').selector) return erc20.encodeFunctionResult('balanceOf', [10n ** 24n]);
      if (sel === erc20.getFunction('allowance').selector) return erc20.encodeFunctionResult('allowance', [this.allowance]);
      if (sel === erc20.getFunction('decimals').selector) return erc20.encodeFunctionResult('decimals', [this.tokenDecimals ?? 6]);
      if (sel === erc20.getFunction('symbol').selector) return erc20.encodeFunctionResult('symbol', ['USD']);
      if (sel === erc20.getFunction('approve').selector) {
        const n = erc20.decodeFunctionData('approve', tx.data)[1];
        if (this.resetRequired && this.allowance && n) throw Error('reset required');
        return erc20.encodeFunctionResult('approve', [true]);
      }
      if (this.simulationFails) throw Error('simulated failure');
      return '0x';
    }
    throw Error(`Unexpected RPC method ${method}`);
  }
  async broadcast(raw) {
    const tx = Transaction.from(raw), hash = tx.hash.toLowerCase(); this.sends.push(tx);
    if (this.outcome === 'unknown') throw Object.assign(new Error('timeout'), { code: 'BROADCAST_UNKNOWN' });
    this.transactions.set(hash, { hash });
    if (this.outcome === 'confirmed') {
      let logs = [];
      if (tx.data.slice(0, 10) === erc20.getFunction('approve').selector) this.allowance = erc20.decodeFunctionData('approve', tx.data)[1];
      else if (!this.noReceiptTransfer) logs = [transfer(token, entry, account, 123n)];
      this.receipts.set(hash, { transactionHash: hash, status: this.revert ? '0x0' : '0x1', logs });
    }
    return hash;
  }
}

function fixture({ erc = false, swapEvent = false } = {}) {
  const pool = new MockPool();
  for (const [hash, sender, amount] of [[H('1'), source, 1000n], [H('2'), source2, 2000n]]) {
    const input = gen.encodeFunctionData('buy', [token, amount, 2n, sender]);
    const tx = { from: sender, to: entry, value: q(erc ? 0 : amount), input };
    const logs = [transfer(token, entry, sender, 100n), ...(erc ? [transfer(payToken, sender, entry, amount)] : []), ...(swapEvent ? [swap] : [])];
    pool.add(hash, tx, logs);
  }
  return pool;
}
async function setup(pool, createOuter) {
  const directory = mkdtempSync(join(process.cwd(), '.runtime-test-'));
  const runtime = new TradeRuntime({ loadSigner: async () => signer, createPool: () => pool, ...(createOuter ? {createOuter} : {}) });
  await runtime.init({ chains: [{ chainId: 777, rpcUrls: ['https://mock.invalid'] }], stateDirectory: directory, receiptTimeoutMs: 0, approvalTimeoutMs: 0 });
  return { runtime, directory, cleanup: () => rmSync(directory, { recursive: true, force: true }) };
}

test('outer quote binds chain, assets, wallet, amount, slippage and exact approval', async () => {
  const api = new OuterDexClient({request: async (path,p) => {
    if(path.endsWith('supported/chain')) return [{chainIndex:777,dexTokenApproveAddress:entry}];
    if(path.endsWith('approve-transaction')) return [{dexContractAddress:entry,data:erc20.encodeFunctionData('approve',[entry,BigInt(p.approveAmount)])}];
    return [{routerResult:{chainIndex:'777',fromToken:{tokenContractAddress:p.fromTokenAddress},toToken:{tokenContractAddress:p.toTokenAddress,decimal:'18',tokenSymbol:'TEST'},fromTokenAmount:p.amount,toTokenAmount:'100',dexRouterList:[{}]},tx:{from:p.userWalletAddress,to:entry,data:'0x12345678',value:p.fromTokenAddress===NATIVE?p.amount:'0',slippagePercent:p.slippagePercent,minReceiveAmount:'0'}}];
  }});
  assert.equal((await api.chain(777)).chainIndex,777);
  assert.equal(await api.approval({chainId:777,token,amount:10n,expectedSpender:entry}),entry);
  const quote=await api.swap({chainId:777,from:NATIVE,to:token,amount:10n,wallet:account,slippageBps:10000});
  assert.equal(quote.to,entry); assert.equal(quote.value,10n);
  await assert.rejects(api.swap({chainId:777,from:NATIVE,to:token,amount:10n,wallet:account,slippageBps:10000,expectedOutputDecimals:6}),{code:'DEX_RESPONSE_INVALID'});
  assert.equal((await api.swap({chainId:777,from:NATIVE,to:token,amount:10n,wallet:account,slippageBps:10000,expectedOutputDecimals:18})).outputDecimals,18);
  await assert.rejects(api.approval({chainId:777,token,amount:10n,expectedSpender:source}));
});

test('native V2 checks router factory and chooses best direct or bridged path', async () => {
  const router='0x10ed43c718714eb63d5aa57b78b54704e256024e',factory='0xca143ce32fe78f1f7019d7d551a6402fc5350c73',wrapped=payToken;
  const pool={async call(method,params) {
    if(method==='eth_getCode') return '0x6001';
    const tx=params[0], parsed=routerABI.parseTransaction({data:tx.data});
    assert.equal(tx.to,router);
    if(parsed.name==='factory') return routerABI.encodeFunctionResult('factory',[factory]);
    if(parsed.name==='WETH') return routerABI.encodeFunctionResult('WETH',[wrapped]);
    if(parsed.name==='getAmountsOut') {
      const path=parsed.args.path;
      return routerABI.encodeFunctionResult('getAmountsOut',[path.length===3?[10n,15n,30n]:[10n,20n]]);
    }
    throw Error('unexpected');
  }};
  const client=new NativeV2Client({pool});
  assert.equal((await client.chain(56)).dexTokenApproveAddress,router);
  const quote=await client.swap({chainId:56,from:NATIVE,to:token,amount:10n,wallet:account,slippageBps:1000,expectedOutputDecimals:18});
  assert.equal(quote.output,'30'); assert.equal(quote.value,10n);
  const decoded=routerABI.decodeFunctionData('swapExactETHForTokensSupportingFeeOnTransferTokens',quote.data);
  assert.equal(decoded.amountOutMin,27n); assert.equal(decoded.to.toLowerCase(),account); assert.equal(decoded.path.length,3);
  assert.equal(await client.approval({chainId:56,expectedSpender:router}),router);
  await assert.rejects(client.approval({chainId:56,expectedSpender:entry}),{code:'DEX_RESPONSE_INVALID'});
  await assert.rejects(client.chain(777),{code:'DEX_UNSUPPORTED_CHAIN'});
});

test('native V2 execution uses the selected router and exact token approval', async () => {
  const router='0x10ed43c718714eb63d5aa57b78b54704e256024e',factory='0xca143ce32fe78f1f7019d7d551a6402fc5350c73';
  const pool=fixture(), call=pool.call.bind(pool);
  pool.call=async(method,params=[])=>{
    if(method==='eth_call' && params[0].to?.toLowerCase()===router) {
      let parsed;try {parsed=routerABI.parseTransaction({data:params[0].data})}catch{}
      if(parsed?.name==='factory') return routerABI.encodeFunctionResult('factory',[factory]);
      if(parsed?.name==='WETH') return routerABI.encodeFunctionResult('WETH',[payToken]);
      if(parsed?.name==='getAmountsOut') return routerABI.encodeFunctionResult('getAmountsOut',[parsed.args.path.map((_,i)=>i?2000n:parsed.args.amountIn)]);
    }
    return call(method,params);
  };
  const ctx=await setup(pool);
  try {
    await ctx.runtime.init({chains:[{chainId:56,rpcUrls:['https://mock.invalid']}],stateDirectory:ctx.directory,receiptTimeoutMs:0,approvalTimeoutMs:0});
    const a=await ctx.runtime.outerAnalyze({chainId:56,token,provider:'nativeDex'});
    assert.equal(a.protocol,'链上原生 V2/V3');
    const buy=await ctx.runtime.execute({analysisId:a.analysisId,side:'buy',amount:'0.01'});
    assert.equal(buy.status,'confirmed'); assert.equal(pool.sends[0].to.toLowerCase(),router);
    assert.equal(pool.sends[0].value,10n**16n);
    const sell=await ctx.runtime.execute({analysisId:a.analysisId,side:'sell',amount:'25%'});
    assert.equal(sell.status,'confirmed'); assert.equal(erc20.decodeFunctionData('approve',pool.sends[1].data)[0].toLowerCase(),router);
    assert.equal(pool.sends[2].to.toLowerCase(),router);
  } finally {ctx.cleanup();}
});

test('native V2 missing sell pool does not send an approval', async () => {
  const router='0x10ed43c718714eb63d5aa57b78b54704e256024e',factory='0xca143ce32fe78f1f7019d7d551a6402fc5350c73';
  const pool=fixture(), call=pool.call.bind(pool);
  pool.call=async(method,params=[])=>{
    if(method==='eth_call' && params[0].to?.toLowerCase()===router) {
      const parsed=routerABI.parseTransaction({data:params[0].data});
      if(parsed?.name==='factory') return routerABI.encodeFunctionResult('factory',[factory]);
      if(parsed?.name==='WETH') return routerABI.encodeFunctionResult('WETH',[payToken]);
      if(parsed?.name==='getAmountsOut') throw Error('no pool');
    }
    return call(method,params);
  };
  const ctx=await setup(pool);
  try {
    await ctx.runtime.init({chains:[{chainId:56,rpcUrls:['https://mock.invalid']}],stateDirectory:ctx.directory,receiptTimeoutMs:0,approvalTimeoutMs:0});
    const a=await ctx.runtime.outerAnalyze({chainId:56,token,provider:'nativeDex'});
    await assert.rejects(ctx.runtime.execute({analysisId:a.analysisId,side:'sell',amount:'25%'}),{code:'DEX_UNAVAILABLE'});
    assert.equal(pool.sends.length,0);
  } finally {ctx.cleanup();}
});

test('outer rejects zero minimum for protected slippage without changing 100% mode', async () => {
  const api=new OuterDexClient({request:async(_path,p)=>[{routerResult:{chainIndex:'777',fromToken:{tokenContractAddress:p.fromTokenAddress},toToken:{tokenContractAddress:p.toTokenAddress,decimal:'18'},fromTokenAmount:p.amount,toTokenAmount:'1',dexRouterList:[{}]},tx:{from:p.userWalletAddress,to:entry,data:'0x12345678',value:p.amount,slippagePercent:p.slippagePercent,minReceiveAmount:'0'}}]});
  await assert.rejects(api.swap({chainId:777,from:NATIVE,to:token,amount:1n,wallet:account,slippageBps:1000}),{code:'DEX_RESPONSE_INVALID'});
  assert.equal((await api.swap({chainId:777,from:NATIVE,to:token,amount:1n,wallet:account,slippageBps:10000})).minOutput,'0');
});

test('outer rejects a mismatched quote and never broadcasts after failed simulation', async () => {
  const badApi=new OuterDexClient({request:async (_path,p)=>[{routerResult:{chainIndex:'777',fromToken:{tokenContractAddress:p.fromTokenAddress},toToken:{tokenContractAddress:payToken,decimal:'18'},fromTokenAmount:p.amount,toTokenAmount:'100',dexRouterList:[{}]},tx:{from:p.userWalletAddress,to:entry,data:'0x12345678',value:p.amount,slippagePercent:p.slippagePercent,minReceiveAmount:'0'}}]});
  await assert.rejects(badApi.swap({chainId:777,from:NATIVE,to:token,amount:10n,wallet:account,slippageBps:10000}),{code:'DEX_RESPONSE_INVALID'});
  const pool=fixture(); pool.simulationFails=true;
  const api={chain:async()=>({dexTokenApproveAddress:entry}),swap:async({amount})=>({to:entry,data:'0x12345678',value:amount})};
  const ctx=await setup(pool,()=>api);
  try {
    const a=await ctx.runtime.outerAnalyze({chainId:777,token});
    await assert.rejects(ctx.runtime.execute({analysisId:a.analysisId,side:'buy',amount:'0.01'}),{code:'SIMULATION_FAILED'});
    assert.equal(pool.sends.length,0);
  } finally {ctx.cleanup()}
});

test('outer buy and percentage sell use same journal, simulation and exact approval', async () => {
  const pool=fixture();
  const api={chain:async()=>({dexTokenApproveAddress:entry}), approval:async({expectedSpender})=>expectedSpender,
    swap:async({from,amount})=>({to:entry,data:'0x12345678',value:from===NATIVE?amount:0n})};
  const ctx=await setup(pool,()=>api);
  try {
    const a=await ctx.runtime.outerAnalyze({chainId:777,token});
    assert.equal(a.canExecute,true);
    const buy=await ctx.runtime.execute({analysisId:a.analysisId,side:'buy',amount:'0.01'});
    assert.equal(buy.status,'confirmed'); assert.equal(pool.sends.length,1);
    const sell=await ctx.runtime.execute({analysisId:a.analysisId,side:'sell',amount:'50%'});
    assert.equal(sell.status,'confirmed'); assert.equal(pool.sends.length,3);
    assert.equal(erc20.decodeFunctionData('approve',pool.sends[1].data)[1],5n*10n**23n);
    assert.ok(pool.calls.some(([m])=>m==='eth_call'));
  } finally {ctx.cleanup()}
});

test('auto execution does not swap if the selected spender changes after approval',async()=>{
  const pool=fixture(),ctx=await setup(pool);let quotes=0;
  const dex={swap:async()=>({provider:'okx',spender:++quotes===1?entry:source,to:entry,data:'0x12345678',value:0n}),approval:async()=>entry};
  try {
    await assert.rejects(ctx.runtime.executeOuter({chainId:777,plan:{token,tokenDecimals:18,paymentToken:NATIVE,paymentDecimals:18,spender:entry,provider:'autoBest'},dex},
      {amount:'25%',side:'sell',slippageBps:10000,gasMultiplierBps:13000,intentId:'route-change'}),{code:'DEX_RESPONSE_INVALID'});
    assert.equal(pool.sends.length,1);
    assert.equal(erc20.parseTransaction({data:pool.sends[0].data}).name,'approve');
  } finally {ctx.cleanup()}
});

test('outer quote uses exact buy amount and sell percentage without signing', async () => {
  const pool=fixture(), seen=[];
  const api={chain:async()=>({dexTokenApproveAddress:entry}), swap:async p=>(seen.push(p),{output:'1234567',outputDecimals:6,outputSymbol:'USD',priceImpact:'0.2',dexes:['DEX']})};
  const ctx=await setup(pool,()=>api);
  try {
    const a=await ctx.runtime.outerAnalyze({chainId:777,token});
    const buy=await ctx.runtime.outerQuote({analysisId:a.analysisId,side:'buy',amount:'0.01'});
    assert.equal(buy.output,'1.234567'); assert.equal(seen[0].amount,10n**16n);
    const sell=await ctx.runtime.outerQuote({analysisId:a.analysisId,side:'sell',amount:'25%'});
    assert.equal(sell.output,'1.234567'); assert.equal(seen[1].amount,25n*10n**22n);
    assert.equal(pool.sends.length,0);
  } finally {ctx.cleanup()}
});

test('holding estimate quotes the entire live token balance without signing', async () => {
  const pool=fixture(), seen=[];
  const api={chain:async()=>({dexTokenApproveAddress:entry}),swap:async p=>(seen.push(p),{output:'1234567',outputDecimals:6,outputSymbol:'ETH',priceImpact:'0.2',dexes:['DEX']})};
  const ctx=await setup(pool,()=>api);
  try {
    const quote=await ctx.runtime.holdingQuote({chainId:777,token});
    assert.equal(quote.output,'1.234567'); assert.equal(seen[0].from,token); assert.equal(seen[0].to,NATIVE);
    assert.equal(seen[0].amount,10n**24n); assert.equal(pool.sends.length,0);
    assert.equal(ctx.runtime.analyses.size,0);
  } finally {ctx.cleanup();}
});

test('unknown broadcast can only be released explicitly after transaction and nonce checks', async () => {
  const pool=fixture(), ctx=await setup(pool);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('1'),sampleTxHashes:[H('2')]});
    pool.outcome='unknown';
    const sent=await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.000000000000001'});
    assert.equal(sent.status,'broadcast_unknown');
    assert.equal((await ctx.runtime.inspectUnresolved({chainId:777,txHash:sent.txHash})).canRelease,true);
    await assert.rejects(ctx.runtime.releaseUnresolved({chainId:777,txHash:sent.txHash}),{code:'INVALID_ARGUMENT'});
    pool.transactions.set(sent.txHash,{hash:sent.txHash});
    await assert.rejects(ctx.runtime.releaseUnresolved({chainId:777,txHash:sent.txHash,confirmed:true}),{code:'TRANSACTION_UNRESOLVED'});
    pool.transactions.delete(sent.txHash);
    assert.equal((await ctx.runtime.releaseUnresolved({chainId:777,txHash:sent.txHash,confirmed:true})).status,'abandoned');
    assert.equal(ctx.runtime.blocked.has(777),false);
    assert.equal(ctx.runtime.journal.entries.find(e=>e.txHash===sent.txHash).status,'abandoned');
    assert.equal((await ctx.runtime.status({chainId:777,txHash:sent.txHash})).status,'abandoned');
    assert.equal(pool.sends.length,1);
  } finally {ctx.cleanup()}
});

test('ASCII ENV observed buy and sell use the chain-specific pad and exact sell amount', async () => {
  const pool=new MockPool(), padAddress='0x1dcbe79af216b6c3cd5c20aed3e4cc90d75325ec';
  const padAbi=new Interface(['function buy(address token,uint256 minOut,uint256 deadline) payable','function sell(address token,uint256 amount,uint256 minOut,uint256 deadline) returns(uint256)']);
  pool.add(H('1'),{from:source,to:padAddress,value:q(1000),input:padAbi.encodeFunctionData('buy',[token,0,2000000000])},[transfer(token,padAddress,source,100n)]);
  const dir=mkdtempSync(join(process.cwd(),'.ascii-test-'));
  const runtime=new TradeRuntime({loadSigner:async()=>signer,createPool:()=>pool});
  try {
    await runtime.init({chains:[{chainId:99901,rpcUrls:['https://mock.invalid']}],stateDirectory:dir,receiptTimeoutMs:0,approvalTimeoutMs:0});
    const a=await runtime.analyze({chainId:99901,txHash:H('1'),token});
    assert.equal(a.protocol,'asciienv'); assert.equal(a.canSell,true);
    const result=await runtime.execute({analysisId:a.analysisId,side:'sell',amount:'25%'});
    assert.equal(result.status,'confirmed');
    const decoded=padAbi.decodeFunctionData('sell',pool.sends[1].data);
    assert.equal(decoded.token.toLowerCase(),token); assert.equal(decoded.amount,25n*10n**22n);
  } finally {rmSync(dir,{recursive:true,force:true})}
});

test('Four classic V1/V2 events route through the matching helper manager', async () => {
  for (const version of [1,2]) {
    const manager=MANAGERS[version], zero='0x'+'00'.repeat(20);
    const event=managers.getEvent(version===1?'TokenPurchase(address,address,uint256,uint256)':'TokenPurchase(address,address,uint256,uint256,uint256,uint256,uint256,uint256)');
    const encoded=managers.encodeEventLog(event,version===1?[token,source,100n,10n]:[token,source,1n,100n,10n,1n,100n,10n]);
    const pool={call:async (_m,[tx])=>{
      assert.equal(tx.to,HELPER);
      const parsed=helper.parseTransaction({data:tx.data});
      if(parsed.name==='getTokenInfo') return helper.encodeFunctionResult('getTokenInfo',[version,manager,zero,1,100,0,0,1,2,3,4,false]);
      if(parsed.name==='tryBuy') return helper.encodeFunctionResult('tryBuy',[manager,zero,100,9,1,10,0,10]);
      if(parsed.name==='trySell') return helper.encodeFunctionResult('trySell',[manager,zero,9,1]);
      throw Error('unexpected helper call');
    }};
    const plan=await fourPlan(pool,{chainId:56,logs:[{address:manager,...encoded}],token,from:source,transfers:new Map(),value:10n});
    assert.equal(plan.version,version);
    const buy=await fourBuy(pool,plan,10n,10000);
    assert.equal(buy.value,10n);
    assert.equal(managers.parseTransaction({data:buy.data}).name,version===1?'purchaseTokenAMAP':'buyTokenAMAP');
    const sell=await fourSell(pool,plan,10n,10000);
    assert.equal(managers.parseTransaction({data:sell.data}).name,version===1?'saleToken':'sellToken');
    await assert.rejects(fourSell(pool,plan,10n,1000),{code:'QUOTE_UNAVAILABLE'});
  }
});

test('Four classic quote of one minimum unit keeps nonzero slippage protection', async () => {
  const manager=MANAGERS[2], zero='0x'+'00'.repeat(20);
  const pool={call:async()=>helper.encodeFunctionResult('tryBuy',[manager,zero,1n,1n,0n,1n,0n,1n])};
  const plan={version:2,to:manager,token,payment:{kind:'native',token:null}};
  const buy=await fourBuy(pool,plan,1n,1000);
  assert.equal(managers.decodeFunctionData('buyTokenAMAP',buy.data).minAmount,1n);
});

test('Flap portal event and quote bind native buy and sell with slippage', async () => {
  const portal=PORTALS[56], event=flap.encodeEventLog(flap.getEvent('TokenBought'),[1,token,source,100,10,1,1]);
  const plan=flapPlan({chainId:56,logs:[{address:portal,...event}],token,from:source,transfers:new Map(),value:10n});
  assert.equal(plan.kind,'flap');
  const pool={call:async(_m,[tx])=>{
    assert.equal(tx.to,portal); assert.equal(flap.parseTransaction({data:tx.data}).name,'quoteExactInput');
    return flap.encodeFunctionResult('quoteExactInput',[1000n]);
  }};
  const buy=await flapSwap(pool,plan,account,'buy',10n,1000);
  const decoded=flap.decodeFunctionData('swapExactInput',buy.data)[0];
  assert.equal(buy.value,10n); assert.equal(decoded.minOutputAmount,900n); assert.equal(decoded.outputToken.toLowerCase(),token);
  const sell=await flapSwap(pool,plan,account,'sell',20n,10000);
  assert.equal(sell.value,0n); assert.equal(flap.decodeFunctionData('swapExactInput',sell.data)[0].inputToken.toLowerCase(),token);
  const tinyPool={call:async()=>flap.encodeFunctionResult('quoteExactInput',[1n])};
  const tiny=await flapSwap(tinyPool,plan,account,'buy',1n,1000);
  assert.equal(flap.decodeFunctionData('swapExactInput',tiny.data)[0].minOutputAmount,1n);
});

test('custom native decimals control balances, displayed spending and buy value', async () => {
  const pool=new MockPool(), ctx=await setup(pool);
  const abi=new Interface(['function buyExactIn(address token,uint256 minOut) payable']);
  pool.add(H('a'),{from:source,to:entry,value:q(100000n),input:abi.encodeFunctionData('buyExactIn',[token,1n])},[transfer(token,entry,source,1000n)]);
  try {
    await ctx.runtime.init({chains:[{chainId:777,rpcUrls:['https://mock.invalid'],nativeDecimals:6}],stateDirectory:ctx.directory,receiptTimeoutMs:0});
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('a'),token});
    assert.equal(a.payment.decimals,6); assert.equal(a.sourceSpend,'0.1');
    assert.equal((await ctx.runtime.balance({chainId:777})).native.amount,'1000000000000000.0');
    await ctx.runtime.execute({analysisId:a.analysisId,amount:'0.2'});
    assert.equal(pool.sends[0].value,200000n);
    await assert.rejects(ctx.runtime.init({chains:[{chainId:777,rpcUrls:['https://mock.invalid'],nativeDecimals:256}],stateDirectory:ctx.directory}),{code:'INVALID_ARGUMENT'});
  } finally {ctx.cleanup();}
});

test('payment token with 81 decimals is displayed, approved and spent without precision loss', async () => {
  const pool=fixture({erc:true}); pool.tokenDecimals=81;
  const ctx=await setup(pool);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('1'),token});
    assert.equal(a.canExecute,true); assert.equal(a.payment.decimals,81);
    assert.equal(a.sourceSpend,formatUnitsExact(1000n,81));
    await ctx.runtime.execute({analysisId:a.analysisId,amount:`0.${'0'.repeat(80)}1`});
    assert.equal(erc20.decodeFunctionData('approve',pool.sends[0].data)[1],1n);
    assert.equal(gen.decodeFunctionData('buy',pool.sends[1].data).amountIn,1n);
  } finally {ctx.cleanup();}
});

test('read-only balance reports native and payment asset independently', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const native = await ctx.runtime.balance({ chainId: 777 });
    assert.equal(native.account, account);
    assert.equal(native.native.amount, '1000.0');
    assert.equal(native.payment, null);
    const both = await ctx.runtime.balance({ chainId: 777, token: payToken });
    assert.equal(both.native.amount, '1000.0');
    assert.equal(both.payment.amount, '1000000000000000000.0');
    assert.equal(both.payment.token.toLowerCase(), payToken);
    const call = pool.call.bind(pool);
    pool.call = async (method, params) => {
      if (method === 'eth_call') throw Error('unavailable');
      if (method === 'eth_getBalance') return '0x0';
      return call(method, params);
    };
    const partial = await ctx.runtime.balance({ chainId: 777, token: payToken });
    assert.equal(partial.native.amount, '0.0');
    assert.equal(partial.payment.error, 'BALANCE_UNAVAILABLE');
    assert.equal(partial.payment.amount, undefined);
    pool.call = async (method, params) => {
      if (method === 'eth_getBalance') throw Error('unavailable');
      return call(method, params);
    };
    const inverse = await ctx.runtime.balance({ chainId: 777, token: payToken });
    assert.equal(inverse.native.error, 'BALANCE_UNAVAILABLE');
    assert.equal(inverse.payment.amount, '1000000000000000000.0');
    assert.equal(pool.sends.length, 0);
    await assert.rejects(ctx.runtime.balance({ chainId: 777, token: 'invalid' }));
  } finally { ctx.cleanup(); }
});

test('known calldata layout permits a single corroborated source; pool Swap is not an exclusion', async () => {
  const pool = fixture({ swapEvent: true }), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), wallet: source, token });
    assert.equal(a.canExecute, true); assert.ok(a.evidence.includes('pool-swap-event-observed'));
    const b = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), wallet: source, sampleTxHashes: [H('2')] });
    assert.equal(b.canExecute, true); assert.equal(b.protocol, 'inferred-buy'); assert.equal(b.sourceAmount, '1000');
    assert.ok(b.evidence.some(s => s.includes(H('2'))));
    assert.equal((await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), wallet: source2, sampleTxHashes: [H('2')] })).canExecute, false);
    pool.code = `0x64ff63${gen.getFunction('buy').selector.slice(2)}00`;
    const catalog = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    assert.equal(catalog.protocol, 'historical-abi-inference');
    pool.simulationFails = true;
    await assert.rejects(ctx.runtime.execute({analysisId:catalog.analysisId,amount:'0.001'}));
    assert.equal(pool.sends.length,0);
  } finally { ctx.cleanup(); }
});

test('a transaction hash alone derives the target from receipt transfers', async () => {
  const pool=fixture(), ctx=await setup(pool);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('1')});
    assert.equal(a.token,token); assert.equal(a.canExecute,true);
    assert.equal(a.sourceFrom,source); assert.equal(a.monitoredWallet,source);
  } finally {ctx.cleanup();}
});

test('known generic layout with zero minimum can use one source', async () => {
  const pool=fixture();
  pool.transactions.get(H('1')).input=gen.encodeFunctionData('buy',[token,1000n,0n,source]);
  const ctx=await setup(pool);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('1'),wallet:source,token});
    assert.equal(a.canExecute,true);
    assert.ok(a.evidence.includes('multi-sample-count:1'));
  } finally {ctx.cleanup()}
});

test('notification fields only: single supported layout executes without historical block scans', async () => {
  const pool = fixture({ swapEvent: true }), ctx = await setup(pool);
  try {
    pool.transactions.get(H('1')).blockNumber = '0x20';
    const unrelated = { hash: H('4'), from: source2, to: entry, input: gen.encodeFunctionData('buy', [payToken, 123, 1, source2]) };
    pool.blockTransactions = [unrelated, pool.transactions.get(H('1')), pool.transactions.get(H('2'))];
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), wallet: source, token });
    assert.equal(a.canExecute, true); assert.ok(a.evidence.some(s => s.includes(H('1'))));
    assert.equal(pool.calls.filter(([m,p]) => m === 'eth_getBlockByNumber' && p[1] === true).length, 0);
    const result = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '0.000000000000001' });
    assert.equal(result.status, 'confirmed'); assert.equal(pool.sends.length, 1);
  } finally { ctx.cleanup(); }
});

test('unknown selector with reordered static fields uses corroborating payment and token flows', async () => {
  const pool = fixture(), ctx = await setup(pool);
  const iface = new Interface(['function acquire(address recipient,uint256 minTokens,address token,uint256 payment) payable']);
  try {
    pool.code = `0x63${iface.getFunction('acquire').selector.slice(2)}00`;
    for (const [hash, sender, amount] of [[H('1'), source, 1000], [H('2'), source2, 2000]]) {
      pool.transactions.get(hash).input = iface.encodeFunctionData('acquire', [sender, amount / 500, token, amount]);
    }
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    assert.equal(a.canExecute, true);
    assert.ok(a.evidence.some(s => s.startsWith('inferred-word-roles:')));
    const result = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '0.000000000000001' });
    assert.equal(result.status, 'confirmed');
    const decoded = iface.decodeFunctionData('acquire', pool.sends[0].data);
    assert.equal(decoded.recipient.toLowerCase(), account); assert.equal(decoded.token.toLowerCase(), token);
    assert.equal(decoded.payment, 1000n); assert.equal(decoded.minTokens, 0n);
    pool.transactions.get(H('2')).input = iface.encodeFunctionData('acquire', [source2, 1000000, token, 2000]);
    assert.equal((await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] })).canExecute, false);
  } finally { ctx.cleanup(); }
});

test('create-and-buy follows a subsequent ordinary buy instead of replaying creation', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    for (const hash of [H('1'), H('2')]) pool.transactions.get(hash).blockNumber = '0x20';
    const launchInput = id('launchAndBuy(string,string,string)').slice(0, 10);
    pool.add(H('3'), {from:source, to:entry, value:q(1000), input:launchInput, blockNumber:'0x20'},
      [transfer(token, `0x${'00'.repeat(20)}`, source, 100n)]);
    pool.blockTransactions = [pool.transactions.get(H('3')), pool.transactions.get(H('1')), pool.transactions.get(H('2'))];
    const a = await ctx.runtime.analyze({chainId:777, txHash:H('3'), wallet:source, token});
    assert.equal(a.canExecute, true); assert.equal(a.sourceTxHash, H('3'));
    assert.ok(a.evidence.includes('creation-call-not-replayed'));
    const result = await ctx.runtime.execute({analysisId:a.analysisId, amount:'0.000000000000001'});
    assert.equal(result.status, 'confirmed');
    assert.equal(pool.sends[0].data.slice(0, 10), gen.getFunction('buy').selector);
    assert.notEqual(pool.sends[0].data.slice(0, 10), launchInput);
  } finally { ctx.cleanup(); }
});

test('dynamic empty-proof ABI is inferred and reconstructed, nonempty proof rejected', async () => {
  const pool = fixture(), ctx = await setup(pool);
  const abi = new Interface(['function buy(address token,uint256 amountIn,uint256 minOut,address recipient,bytes proof) payable']);
  try {
    pool.code = `0x63${abi.getFunction('buy').selector.slice(2)}00`;
    for (const [hash, sender, amount] of [[H('1'), source, 1000], [H('2'), source2, 2000]]) pool.transactions.get(hash).input = abi.encodeFunctionData('buy', [token, amount, 2, sender, '0x']);
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    assert.equal(a.canExecute, true);
    const result = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '0.000000000000001' });
    assert.equal(result.status, 'confirmed'); assert.equal(abi.decodeFunctionData('buy', pool.sends[0].data).proof, '0x');
    pool.transactions.get(H('1')).input = abi.encodeFunctionData('buy', [token, 1000, 2, source, '0x12']);
    assert.equal((await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] })).canExecute, false);
  } finally { ctx.cleanup(); }
});

test('two simultaneous clicks use independent intent IDs, main-wallet recipient and nonces', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    const [first, second] = await Promise.all(['click-1', 'click-2'].map(intentId => ctx.runtime.execute({ analysisId: a.analysisId, intentId, amount: '0.000000000000001' })));
    assert.deepEqual([first.status, second.status], ['confirmed', 'confirmed']);
    assert.equal(first.assetReceived.status, 'received'); assert.equal(first.assetReceived.amountRaw, '123');
    assert.deepEqual(pool.sends.map(tx => tx.nonce), [0, 1]);
    for (const tx of pool.sends) assert.equal(gen.decodeFunctionData('buy', tx.data).recipient.toLowerCase(), account);
    assert.equal((await ctx.runtime.intents()).intents.length, 2);
    assert.equal(pool.calls.filter(([m]) => m === 'eth_call').filter(([,p]) => p[0].from === account).length, 2);
    await assert.rejects(ctx.runtime.execute({ analysisId: a.analysisId, intentId: 'click-1', amount: '1' }), { code: 'DUPLICATE_INTENT' });
    pool.traceUnavailable = true;
    await assert.rejects(ctx.runtime.execute({ analysisId: a.analysisId, amount: '1', slippageBps: 500 }), { code: 'QUOTE_UNAVAILABLE' });
    pool.traceUnavailable = false;
    await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1', slippageBps: 500 });
    assert.equal(gen.decodeFunctionData('buy', pool.sends[2].data).minOut, 950n);
  } finally { ctx.cleanup(); }
});

test('ERC20 exact approval with reset, correct decimals and simulation after approval', async () => {
  const pool = fixture({ erc: true }), ctx = await setup(pool); pool.allowance = 1n; pool.resetRequired = true;
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    assert.equal(a.payment.symbol, 'USD'); assert.equal(a.payment.decimals, 6);
    const result = await ctx.runtime.execute({ analysisId: a.analysisId, intentId: 'erc20', amount: '1.25' });
    assert.equal(result.status, 'confirmed'); assert.equal(result.approvalTxHashes.length, 2);
    assert.deepEqual(pool.sends.slice(0, 2).map(tx => erc20.decodeFunctionData('approve', tx.data)[1]), [0n, 1250000n]);
    assert.deepEqual(pool.sends.map(tx => tx.nonce), [0, 1, 2]);
    assert.equal(gen.decodeFunctionData('buy', pool.sends[2].data).amountIn, 1250000n);
    await assert.rejects(ctx.runtime.execute({ analysisId: a.analysisId, amount: '0.0000001' }), { code: 'INVALID_AMOUNT' });
  } finally { ctx.cleanup(); }
});

test('explicit unlimited approval uses uint256 max', async () => {
  const pool=fixture({erc:true}), ctx=await setup(pool);
  try {
    const a=await ctx.runtime.analyze({chainId:777,txHash:H('1')});
    const result=await ctx.runtime.execute({analysisId:a.analysisId,amount:'1',approvalMode:'unlimited'});
    assert.equal(result.status,'confirmed');
    assert.equal(erc20.decodeFunctionData('approve',pool.sends[0].data)[1],(1n<<256n)-1n);
  } finally {ctx.cleanup();}
});

test('post-buy approval follows verified receipt and uses requested allowance policy', async () => {
  for(const mode of ['exact','unlimited']) {
    const pool=fixture();
    const api={chain:async()=>({dexTokenApproveAddress:entry}),approval:async({expectedSpender})=>expectedSpender,
      swap:async({amount})=>({to:entry,data:'0x12345678',value:amount})};
    const ctx=await setup(pool,()=>api);
    try {
      const a=await ctx.runtime.outerAnalyze({chainId:777,token});
      const result=await ctx.runtime.execute({analysisId:a.analysisId,side:'buy',amount:'0.01',approvalMode:mode,preApproveAfterBuy:true});
      assert.equal(result.status,'confirmed'); assert.equal(result.postApproval.status,'confirmed');
      assert.equal(pool.sends.length,2);
      assert.equal(pool.sends[1].to.toLowerCase(),token);
      assert.equal(erc20.decodeFunctionData('approve',pool.sends[1].data)[1],mode==='unlimited'?(1n<<256n)-1n:10n**24n);
    } finally {ctx.cleanup();}
  }
});

test('post-buy approval never sends for pending or unverified buys', async () => {
  const pool=fixture(), api={chain:async()=>({dexTokenApproveAddress:entry}),approval:async({expectedSpender})=>expectedSpender,
    swap:async({amount})=>({to:entry,data:'0x12345678',value:amount})};
  const ctx=await setup(pool,()=>api);
  try {
    pool.noReceiptTransfer=true;
    const a=await ctx.runtime.outerAnalyze({chainId:777,token});
    const result=await ctx.runtime.execute({analysisId:a.analysisId,side:'buy',amount:'0.01',preApproveAfterBuy:true});
    assert.equal(result.postApproval.status,'not_started'); assert.equal(pool.sends.length,1);
  } finally {ctx.cleanup();}
});

test('post-buy approval failure preserves the successful buy result', async () => {
  const pool=fixture(), api={chain:async()=>({dexTokenApproveAddress:entry}),approval:async()=>{throw Error('unavailable')},
    swap:async({amount})=>({to:entry,data:'0x12345678',value:amount})};
  const ctx=await setup(pool,()=>api);
  try {
    const a=await ctx.runtime.outerAnalyze({chainId:777,token});
    const result=await ctx.runtime.execute({analysisId:a.analysisId,side:'buy',amount:'0.01',preApproveAfterBuy:true});
    assert.equal(result.status,'confirmed'); assert.equal(result.assetReceived.status,'received');
    assert.equal(result.postApproval.status,'failed'); assert.equal(pool.sends.length,1);
  } finally {ctx.cleanup();}
});

test('unknown broadcast is durable, restart blocks until hash is observed, never resends', async () => {
  const pool = fixture(), ctx = await setup(pool); pool.outcome = 'unknown';
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    const result = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '0.000000000000001', intentId: 'unknown' });
    assert.equal(result.status, 'broadcast_unknown');
    const data = readFileSync(join(ctx.directory, 'intents.json'), 'utf8');
    assert.ok(data.includes(result.txHash)); assert.ok(!data.includes('mock.invalid')); assert.ok(!data.includes('privateKey'));
    const restarted = new TradeRuntime({ loadSigner: async () => signer, createPool: () => pool });
    assert.equal((await restarted.init({ chains: [{ chainId: 777, rpcUrls: ['https://mock.invalid'] }], stateDirectory: ctx.directory, receiptTimeoutMs: 0 })).unresolved, 1);
    const b = await restarted.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    await assert.rejects(restarted.execute({ analysisId: b.analysisId, amount: '1' }), { code: 'TRANSACTION_UNRESOLVED' });
    assert.equal(pool.sends.length, 1); assert.equal((await restarted.status({ chainId: 777, txHash: result.txHash })).status, 'broadcast_unknown');
    pool.transactions.set(result.txHash, { hash: result.txHash });
    assert.equal((await restarted.status({ chainId: 777, txHash: result.txHash })).status, 'pending');
    pool.outcome = 'confirmed'; const next = await restarted.execute({ analysisId: b.analysisId, amount: '0.000000000000001' });
    assert.equal(next.status, 'confirmed'); assert.equal(pool.sends[1].nonce, 1);
  } finally { ctx.cleanup(); }
});

test('simulation failures never broadcast; receipt success without transfer remains unverified', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    pool.simulationFails = true;
    await assert.rejects(ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' }), { code: 'SIMULATION_FAILED' });
    assert.equal(pool.sends.length, 0);
    pool.simulationFails = false; pool.noReceiptTransfer = true;
    const result = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' });
    assert.equal(result.status, 'confirmed'); assert.equal(result.assetReceived.status, 'unverified');
  } finally { ctx.cleanup(); }
});

test('changed entry code requires reanalysis before any approval or buy', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    pool.code += '00';
    await assert.rejects(ctx.runtime.execute({ analysisId:a.analysisId, amount:'1' }), { code:'ENTRY_CHANGED' });
    assert.equal(pool.sends.length, 0);
  } finally { ctx.cleanup(); }
});

test('pending approval remains blocked across restart until mined', async () => {
  const pool = fixture({ erc: true }), ctx = await setup(pool); pool.outcome = 'pending';
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    const first = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1', intentId: 'pending-approval' });
    assert.equal(first.status, 'pending'); assert.equal(first.stage, 'approval'); assert.equal(pool.sends.length, 1);
    const restarted = new TradeRuntime({ loadSigner: async () => signer, createPool: () => pool });
    await restarted.init({ chains: [{ chainId: 777, rpcUrls: ['https://mock.invalid'] }], stateDirectory: ctx.directory, receiptTimeoutMs: 0 });
    const b = await restarted.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    await assert.rejects(restarted.execute({ analysisId: b.analysisId, amount: '1' }), { code: 'TRANSACTION_UNRESOLVED' });
    pool.receipts.set(first.txHash, { transactionHash: first.txHash, status: '0x1', logs: [] });
    assert.equal((await restarted.status({ chainId: 777, txHash: first.txHash })).status, 'confirmed');
  } finally { ctx.cleanup(); }
});

test('one click continues through delayed approval and then buys', async () => {
  const pool = fixture({ erc:true }), ctx = await setup(pool);
  try {
    ctx.runtime.approvalTimeoutMs = 5000;
    pool.outcome = 'pending';
    ctx.runtime.sleep = async () => {
      const approval = pool.sends[0];
      pool.allowance = erc20.decodeFunctionData('approve', approval.data)[1];
      pool.receipts.set(approval.hash.toLowerCase(), { transactionHash:approval.hash, status:'0x1', logs:[] });
      pool.outcome = 'confirmed';
    };
    const a = await ctx.runtime.analyze({ chainId:777, txHash:H('1'), sampleTxHashes:[H('2')] });
    const result = await ctx.runtime.execute({ analysisId:a.analysisId, amount:'1' });
    assert.equal(result.stage, 'buy'); assert.equal(result.status, 'confirmed');
    assert.equal(result.approvalTxHashes.length, 1); assert.equal(pool.sends.length, 2);
  } finally { ctx.cleanup(); }
});

test('init loads only an explicitly created dummy vault and caches the signer', async () => {
  const pool = fixture(), directory = mkdtempSync(join(process.cwd(), '.runtime-test-'));
  try {
    const vaultDirectory = join(directory, 'fake-vault'); initialize(vaultDirectory);
    writeVault({ PRIVATE_KEY: `0x${'00'.repeat(31)}01` }, vaultDirectory);
    const runtime = new TradeRuntime({ createPool: () => pool });
    const config = { chains: [{ chainId: 777, rpcUrls: ['https://mock.invalid'] }], stateDirectory: join(directory, 'state'), vaultDirectory };
    assert.equal((await runtime.init(config)).address, account);
    writeVault({ PRIVATE_KEY: `0x${'00'.repeat(31)}02` }, vaultDirectory);
    assert.equal((await runtime.init(config)).address, account);
  } finally { rmSync(directory, { recursive: true, force: true }); }
});

test('configured EVM chains and an arbitrary chain share no implicit BSC mapping', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const ids = [56, 4663, 5042, 99901, 1, 42161, 8453, 43114, 999, 196, 33002, 777777];
    const chains = ids.map(chainId => ({ chainId, rpcUrls: ['https://mock.invalid'] }));
    assert.deepEqual((await ctx.runtime.init({ chains, stateDirectory: ctx.directory, receiptTimeoutMs: 0 })).chains.map(c => c.chainId), ids);
    for (const chainId of ids) assert.equal((await ctx.runtime.analyze({ chainId, txHash: H('1'), sampleTxHashes: [H('2')] })).chainId, chainId);
    await assert.rejects(ctx.runtime.analyze({ chainId: 42, txHash: H('1') }), { code: 'CHAIN_NOT_CONFIGURED' });
  } finally { ctx.cleanup(); }
});

test('OpenFour event adapter checks direction and token flow', async () => {
  const pool = new MockPool(), ctx = await setup(pool);
  try {
    const event = four.encodeEventLog(four.getEvent('TradeExecuted'), [token, source, 1, true, wbnb, entry, 0, 100, 1000, 1000, 0, 0, 0, 0, 0, 0, 0, 0]);
    pool.add(H('3'), { from: source, to: fourCore, value: q(1000), input: four.encodeFunctionData('buyByBudget', [token, 1000, 0, 0, '0x']) }, [transfer(token, entry, source, 100), { address: fourCore, ...event }, swap]);
    await ctx.runtime.init({ chains: [{ chainId: 56, rpcUrls: ['https://mock.invalid'] }], stateDirectory: ctx.directory, receiptTimeoutMs: 0 });
    assert.equal((await ctx.runtime.analyze({ chainId: 56, txHash: H('3') })).canExecute, true);
    pool.receipts.get(H('3')).logs[0] = transfer(token, source, entry, 100);
    assert.equal((await ctx.runtime.analyze({ chainId: 56, txHash: H('3') })).canExecute, false);
  } finally { ctx.cleanup(); }
});

test('RH.fun router single-source buy is rebuilt with zero referrer', async () => {
  const pool = new MockPool(), ctx = await setup(pool);
  const router = '0x32a00df7c511a882f3a7a18bcd69367880239726';
  const rh = new Interface(['function buyExactIn(address token,uint256 minOut,address referrer) payable']);
  try {
    pool.add(H('5'), { from: source, to: router, value: q(1000), input: rh.encodeFunctionData('buyExactIn', [token, 50, source2]) }, [transfer(token, entry, source, 100), swap]);
    await ctx.runtime.init({ chains: [{ chainId: 4663, rpcUrls: ['https://mock.invalid'] }], stateDirectory: ctx.directory, receiptTimeoutMs: 0 });
    const analysis = await ctx.runtime.analyze({ chainId: 4663, txHash: H('5'), wallet: source, token });
    assert.equal(analysis.canExecute, true); assert.equal(analysis.protocol, 'rhfun');
    assert.equal((await ctx.runtime.execute({ analysisId: analysis.analysisId, amount: '0.000000000000001' })).status, 'confirmed');
    const decoded = rh.decodeFunctionData('buyExactIn', pool.sends[0].data);
    assert.equal(decoded.minOut, 0n); assert.equal(decoded.referrer, `0x${'00'.repeat(20)}`);
  } finally { ctx.cleanup(); }
});

test('historical RH.fun transaction and receipt decode and rebuild offline', async () => {
  const pool = new MockPool(), ctx = await setup(pool);
  const hash = '0x28052f6282ccbd280a6c39b2271aa217ca27d19e8440bbd25388cb69e6f04ed2';
  const sender = '0xd797278d7311a735ee1525b3f633d0faf796dd6e';
  const router = '0x32a00df7c511a882f3a7a18bcd69367880239726';
  const realToken = '0xa0182a034679630ff166a13108f1ae8bd1808888';
  const input = '0x758b647a000000000000000000000000a0182a034679630ff166a13108f1ae8bd180888800000000000000000000000000000000000000000000000000000000000003e7';
  try {
    pool.add(hash, { from:sender, to:router, value:'0xa36cc19bab0000', input }, [{ address:realToken,
      topics:['0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef', pad(router), pad(sender)],
      data:'0x0000000000000000000000000000000000000000002b2797baa8811198de9346' }]);
    await ctx.runtime.init({ chains:[{chainId:4663,rpcUrls:['https://mock.invalid']}], stateDirectory:ctx.directory, receiptTimeoutMs:0, approvalTimeoutMs:0 });
    const analysis = await ctx.runtime.analyze({ chainId:4663, txHash:hash, wallet:sender, token:realToken });
    assert.equal(analysis.canExecute, true); assert.equal(analysis.method, 'buyExactIn(address,uint256)');
    assert.equal(analysis.catalogMatches[0].signature,'buyExactIn(address,uint256)');
    assert.equal(analysis.catalogMatches[0].args[0].value.toLowerCase(),realToken);
    assert.equal(analysis.catalogMatches[0].args[1].value,'999');
    assert.equal(analysis.assetChanges[0].asset,realToken);
    const result = await ctx.runtime.execute({ analysisId:analysis.analysisId, amount:'0.001' });
    assert.equal(result.status, 'confirmed');
    const decoded = new Interface(['function buyExactIn(address,uint256) payable']).decodeFunctionData('buyExactIn', pool.sends[0].data);
    assert.equal(decoded[0].toLowerCase(), realToken); assert.equal(decoded[1], 0n);
    assert.equal(pool.sends[0].value, 1000000000000000n);
  } finally { ctx.cleanup(); }
});

test('mined transaction can revert or have a zero net token transfer', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    pool.revert = true;
    const reverted = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' });
    assert.equal(reverted.status, 'reverted'); assert.equal(reverted.assetReceived, undefined);
    pool.revert = false;
    const sent = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' });
    pool.receipts.get(sent.txHash).logs.push(transfer(token, account, entry, 123));
    const checked = await ctx.runtime.status({ chainId: 777, txHash: sent.txHash });
    assert.equal(checked.status, 'confirmed'); assert.equal(checked.assetReceived.status, 'zero');
  } finally { ctx.cleanup(); }
});

test('RPC verifies chain, fails over reads, and never retries broadcast', async () => {
  const calls = [];
  const fetchFn = async (url, options) => {
    const body = JSON.parse(options.body); calls.push([url, body.method]);
    if (url.includes('wrong')) return { ok: true, json: async () => ({ jsonrpc:'2.0', id:body.id, result: '0x1' }) };
    if (body.method === 'eth_sendRawTransaction') throw Error('timeout');
    return { ok: true, json: async () => ({ jsonrpc:'2.0', id:body.id, result: body.method === 'eth_chainId' ? '0x38' : '0x10' }) };
  };
  const pool = new RpcPool(56, ['https://wrong.invalid', 'https://right.invalid'], { fetchFn });
  assert.equal(await pool.call('eth_getBalance', [account, 'latest']), '0x10');
  await assert.rejects(pool.broadcast('0x01'), { code: 'BROADCAST_UNKNOWN' });
  assert.equal(calls.filter(([,m]) => m === 'eth_sendRawTransaction').length, 1);
});

test('JSONL rejects malformed input without loading wallet', () => {
  const child = spawnSync(process.execPath, ['index.mjs'], { input: '{bad}\n{"id":7,"method":"oops"}\n', encoding: 'utf8', cwd: process.cwd() });
  assert.equal(child.status, 0); const lines = child.stdout.trim().split('\n').map(JSON.parse);
  assert.equal(lines[0].id, null); assert.equal(lines[1].id, 7); assert.equal(lines[1].ok, false);
});

test('real JSONL worker executes against a local fake RPC and dummy vault', async () => {
  const pool = fixture(), directory = mkdtempSync(join(process.cwd(), '.runtime-test-'));
  const vaultDirectory = join(directory, 'fake-vault');
  initialize(vaultDirectory); writeVault({ PRIVATE_KEY: `0x${'00'.repeat(31)}01` }, vaultDirectory);
  const server = createServer(async (req, res) => {
    try {
      const chunks = []; for await (const chunk of req) chunks.push(chunk);
      const request = JSON.parse(Buffer.concat(chunks));
      const result = request.method === 'eth_chainId' ? '0x309' : request.method === 'eth_sendRawTransaction'
        ? await pool.broadcast(request.params[0]) : await pool.call(request.method, request.params);
      res.writeHead(200, { 'content-type':'application/json' });
      res.end(JSON.stringify({ jsonrpc:'2.0', id:request.id, result }));
    } catch { res.writeHead(500); res.end(); }
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const child = spawn(process.execPath, ['index.mjs'], { cwd:process.cwd(), stdio:['pipe','pipe','pipe'] });
  const lines = createInterface({ input:child.stdout });
  const requests = new Map();
  lines.on('line', line => { const response = JSON.parse(line); requests.get(response.id)?.(response); requests.delete(response.id); });
  let counter = 0;
  const call = (method, params) => new Promise((resolve, reject) => {
    const id = ++counter, timer = setTimeout(() => reject(Error('worker timeout')), 5000);
    requests.set(id, value => { clearTimeout(timer); resolve(value); });
    child.stdin.write(JSON.stringify({ id, method, params }) + '\n');
  });
  try {
    const url = `http://127.0.0.1:${server.address().port}`;
    assert.equal((await call('init', { chains:[{chainId:777,rpcUrls:[url]}], vaultDirectory, stateDirectory:join(directory,'state'), receiptTimeoutMs:0 })).ok, true);
    const a = await call('analyze', { chainId:777, txHash:H('1'), wallet:source, token, sampleTxHashes:[H('2')] });
    assert.equal(a.result.canExecute, true);
    const result = await call('execute', { analysisId:a.result.analysisId, amount:'0.000000000000001' });
    assert.equal(result.ok, true); assert.equal(result.result.status, 'confirmed');
    assert.equal(result.result.assetReceived.status, 'received'); assert.equal(pool.sends.length, 1);
  } finally {
    child.stdin.end(); await new Promise(resolve => child.once('exit', resolve));
    await new Promise(resolve => server.close(resolve)); rmSync(directory, { recursive:true, force:true });
  }
});

test('separate trading workers cannot use the same journal concurrently', async () => {
  const directory = mkdtempSync(join(process.cwd(), '.runtime-test-'));
  const source = `import {Journal} from './journal.mjs'; try { new Journal(process.argv[1]); console.log('locked'); process.stdin.resume(); } catch(e) { console.log(e.code); process.exit(2); }`;
  const holder = spawn(process.execPath, ['--input-type=module', '-e', source, directory], { cwd:process.cwd(), stdio:['pipe','pipe','pipe'] });
  try {
    const ready = await new Promise((resolve, reject) => {
      holder.stdout.once('data', data => resolve(data.toString().trim()));
      holder.once('error', reject);
    });
    assert.equal(ready, 'locked');
    const challenger = spawnSync(process.execPath, ['--input-type=module', '-e', source, directory], { cwd:process.cwd(), encoding:'utf8', input:'' });
    assert.equal(challenger.status, 2); assert.equal(challenger.stdout.trim(), 'WALLET_IN_USE');
  } finally {
    holder.stdin.end(); await new Promise(resolve => holder.once('exit', resolve));
    rmSync(directory, { recursive:true, force:true });
  }
});

test('portfolio aggregates holdings, live token balances, orders, and blocked chains', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    const bought = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' });
    assert.equal(bought.status, 'confirmed');
    const view = await ctx.runtime.portfolio();
    assert.equal(view.account, account);
    assert.equal(view.holdings.length, 1);
    assert.equal(view.holdings[0].token, token);
    assert.equal(view.holdings[0].buyCount, 1);
    assert.equal(view.holdings[0].balanceRaw, (10n ** 24n).toString());
    assert.equal(view.orders.length, 1);
    assert.equal(view.orders[0].txHash, bought.txHash);
    assert.equal(view.orders[0].route, 'inner');
    assert.equal(view.blocked.length, 0);
  } finally { ctx.cleanup(); }
});

test('speedUp and cancelTx replace pending transactions using the same nonce and higher gas', async () => {
  const pool = fixture(), ctx = await setup(pool);
  try {
    const a = await ctx.runtime.analyze({ chainId: 777, txHash: H('1'), sampleTxHashes: [H('2')] });
    pool.outcome = 'pending';
    const first = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' });
    assert.equal(first.status, 'pending');
    const firstTx = pool.sends[0];

    pool.outcome = 'confirmed';
    const sped = await ctx.runtime.speedUp({ chainId: 777, txHash: first.txHash, gasBumpBps: 13000 });
    assert.equal(sped.status, 'confirmed');
    assert.equal(sped.nonce, firstTx.nonce);
    assert.equal(pool.sends[1].nonce, firstTx.nonce);
    assert.equal(pool.sends[1].data, firstTx.data);
    assert.ok(pool.sends[1].maxFeePerGas > firstTx.maxFeePerGas);

    const viewAfterSpeed = await ctx.runtime.portfolio();
    const oldOrder = viewAfterSpeed.orders.find(o => o.txHash === first.txHash);
    assert.equal(oldOrder.status, 'replaced');

    pool.outcome = 'pending';
    const second = await ctx.runtime.execute({ analysisId: a.analysisId, amount: '1' });
    assert.equal(second.status, 'pending');
    const secondTx = pool.sends[2];

    pool.outcome = 'confirmed';
    const cancelled = await ctx.runtime.cancelTx({ chainId: 777, txHash: second.txHash, gasBumpBps: 13500 });
    assert.equal(cancelled.status, 'confirmed');
    assert.equal(cancelled.kind, 'cancel');
    assert.equal(pool.sends[3].nonce, secondTx.nonce);
    assert.equal(pool.sends[3].to.toLowerCase(), account);
    assert.equal(pool.sends[3].value, 0n);
    assert.equal(pool.sends[3].data, '0x');
    assert.ok(pool.sends[3].maxFeePerGas > secondTx.maxFeePerGas);
  } finally { ctx.cleanup(); }
});
