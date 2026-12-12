import assert from 'node:assert/strict';
import test from 'node:test';
import { Interface, id } from 'ethers';
import { analyzeTransaction, buildBuy } from './analyze.mjs';
import { NativeV2Client, routerABI } from './native-v2.mjs';
import { NativeV3Client } from './native-v3.mjs';
import { NATIVE } from './outer.mjs';

const addr = x => '0x' + x.repeat(40);
const hash = x => '0x' + x.repeat(64);
const topic = a => '0x' + a.slice(2).padStart(64, '0');
const transferSig = id('Transfer(address,address,uint256)');

test('OpenFour buy routed through a third-party bot proxy bypasses proxy and builds direct OpenFour buy', async () => {
  const wallet = addr('a'), proxyBot = addr('b'), token = addr('c'), vault = addr('d');
  const fourCore = '0xebe7b6c1089d9f72ad07f34e36d898e44e5e27f3';
  const wbnb = '0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c';
  const txHash = hash('1');
  const fourIface = new Interface([
    'event TradeExecuted(address indexed token,address indexed trader,uint256 indexed presetId,bool isBuy,address quoteAsset,address vault,uint256 requestedTokenAmount,uint256 tokenAmount,uint256 curveQuoteAmount,uint256 traderQuoteAmount,uint256 lastPrice,uint256 slippageLimit,uint256 protocolFee,uint256 taxFee,uint256 devFee,uint256 antiSniperFee,uint256 totalRaised,uint256 remainingForSale)',
  ]);
  const ev = fourIface.encodeEventLog('TradeExecuted', [
    token, proxyBot, 1n, true, wbnb, vault, 1000n, 1000n, 100000000000000000n, 100000000000000000n, 1n, 0n, 0n, 0n, 0n, 0n, 100000000000000000n, 999000n
  ]);
  const tx = { hash: txHash, blockNumber: '0x10', from: wallet, to: proxyBot, value: '0x16345785d8a0000', input: '0x4d819a2a' + '00'.repeat(64) };
  const receipt = {
    transactionHash: txHash, status: '0x1', logs: [
      { address: token, topics: [transferSig, topic(fourCore), topic(wallet)], data: '0x' + (1000n).toString(16).padStart(64, '0') },
      { address: fourCore, topics: ev.topics, data: ev.data },
    ]
  };
  const pool = {
    call: async (method, params) => {
      if (method === 'eth_getTransactionByHash' && params[0] === txHash) return tx;
      if (method === 'eth_getTransactionReceipt' && params[0] === txHash) return receipt;
      if (method === 'eth_getCode') return '0x60006000';
      if (method === 'eth_getStorageAt') return '0x' + '0'.repeat(64);
      throw Error(`unexpected ${method}`);
    }
  };
  const res = await analyzeTransaction(pool, { chainId: 56, txHash, wallet });
  assert.equal(res.public.canExecute, true);
  assert.equal(res.public.protocol, 'openfour');
  assert.equal(res.plan.to, fourCore);
  assert.ok(res.public.evidence.includes('proxy-entry-bypassed'));
  const built = buildBuy({ ...res.plan, recipient: wallet }, 50000000000000000n, 1n);
  assert.equal(built.to, fourCore);
  assert.equal(built.value, 50000000000000000n);
});

test('Unknown launchpad buy routed through a proxy bot discovers and uses a nearby direct ordinary buy', async () => {
  const wallet = addr('a'), otherUser = addr('9'), proxyBot = addr('b'), token = addr('c');
  const rhRouter = '0x32a00df7c511a882f3a7a18bcd69367880239726';
  const proxyHash = hash('2'), directHash = hash('3');
  const rhIface = new Interface(['function buyExactIn(address token,uint256 minOut) payable']);
  const proxyTx = { hash: proxyHash, blockNumber: '0x20', from: wallet, to: proxyBot, value: '0x100', input: '0x4d819a2a' + '00'.repeat(32) };
  const proxyRc = {
    transactionHash: proxyHash, status: '0x1', logs: [
      { address: token, topics: [transferSig, topic(rhRouter), topic(wallet)], data: '0x' + (500n).toString(16).padStart(64, '0') },
    ]
  };
  const directTx = {
    hash: directHash, blockNumber: '0x20', from: otherUser, to: rhRouter, value: '0x200',
    input: rhIface.encodeFunctionData('buyExactIn', [token, 1n])
  };
  const directRc = {
    transactionHash: directHash, status: '0x1', logs: [
      { address: token, topics: [transferSig, topic(rhRouter), topic(otherUser)], data: '0x' + (1000n).toString(16).padStart(64, '0') },
    ]
  };
  const pool = {
    call: async (method, params) => {
      if (method === 'eth_getTransactionByHash') return params[0] === proxyHash ? proxyTx : directTx;
      if (method === 'eth_getTransactionReceipt') return params[0] === proxyHash ? proxyRc : directRc;
      if (method === 'eth_getBlockByNumber') return { transactions: [proxyTx, directTx] };
      if (method === 'eth_getCode') return '0x60006000';
      if (method === 'eth_getStorageAt') return '0x' + '0'.repeat(64);
      throw Error(`unexpected ${method}`);
    }
  };
  const res = await analyzeTransaction(pool, { chainId: 4663, txHash: proxyHash, wallet });
  assert.equal(res.public.canExecute, true);
  assert.equal(res.public.protocol, 'rhfun');
  assert.equal(res.public.sourceReference, 'proxy-bypass-ordinary-buy');
  assert.equal(res.plan.to, rhRouter);
  assert.ok(res.public.evidence.includes('proxy-entry-bypassed'));
});

test('Avalanche and HyperEVM native V2 and V3 deployments validate identity and build quotes cleanly', async () => {
  const token = addr('c'), wallet = addr('a');
  const v3Iface = new Interface([
    'function factory() view returns(address)', 'function WETH9() view returns(address)',
    'function quoteExactInput(bytes path,uint256 amountIn) returns(uint256,uint160[],uint32[],uint256)',
    'function multicall(bytes[]) payable returns(bytes[])',
    'function multicall(uint256,bytes[]) payable returns(bytes[])',
  ]);

  // HyperEVM V2
  const hv2Pool = {
    call: async (method, params) => {
      if (method === 'eth_getCode') return '0x6000';
      if (method === 'eth_call') {
        const d = params[0].data;
        if (d === routerABI.getFunction('factory').selector) return routerABI.encodeFunctionResult('factory', ['0x724412c00059bf7d6ee7d4a1d0d5cd4de3ea1c48']);
        if (d === routerABI.getFunction('WETH').selector) return routerABI.encodeFunctionResult('WETH', ['0x5555555555555555555555555555555555555555']);
        const parsed = routerABI.parseTransaction({ data: d });
        if (parsed?.name === 'getAmountsOut') return routerABI.encodeFunctionResult('getAmountsOut', [[parsed.args[0], 9999n]]);
      }
      throw Error(method);
    }
  };
  const hv2 = await new NativeV2Client({ pool: hv2Pool }).swap({ chainId: 999, from: NATIVE, to: token, amount: 1000n, wallet, slippageBps: 500, expectedOutputDecimals: 18 });
  assert.equal(hv2.to, '0xb4a9c4e6ea8e2191d2fa5b380452a634fb21240a');
  assert.equal(hv2.output, '9999');

  // HyperEVM V3 (uses v1 SwapRouter multicall(bytes[]))
  const hv3Pool = {
    call: async (method, params) => {
      if (method === 'eth_getCode') return '0x6000';
      if (method === 'eth_call') {
        const d = params[0].data;
        if (d === v3Iface.getFunction('factory').selector) return v3Iface.encodeFunctionResult('factory', ['0xb1c0fa0b789320044a6f623cfe5ebda9562602e3']);
        if (d === v3Iface.getFunction('WETH9').selector) return v3Iface.encodeFunctionResult('WETH9', ['0x5555555555555555555555555555555555555555']);
        if (d.startsWith(v3Iface.getFunction('quoteExactInput').selector)) return v3Iface.encodeFunctionResult('quoteExactInput', [8888n, [], [], 100000n]);
      }
      throw Error(method);
    }
  };
  const hv3 = await new NativeV3Client({ pool: hv3Pool }).swap({ chainId: 999, from: NATIVE, to: token, amount: 1000n, wallet, slippageBps: 500, expectedOutputDecimals: 18 });
  assert.equal(hv3.to, '0x4e2960a8cd19b467b82d26d83facb0fae26b094d');
  assert.equal(hv3.data.slice(0, 10), v3Iface.getFunction('multicall(bytes[])').selector);

  // Avalanche V3 (uses SwapRouter02 multicall(uint256,bytes[]))
  const av3Pool = {
    call: async (method, params) => {
      if (method === 'eth_getCode') return '0x6000';
      if (method === 'eth_call') {
        const d = params[0].data;
        if (d === v3Iface.getFunction('factory').selector) return v3Iface.encodeFunctionResult('factory', ['0x740b1c1de25031c31ff4fc9a62f554a55cdc1bad']);
        if (d === v3Iface.getFunction('WETH9').selector) return v3Iface.encodeFunctionResult('WETH9', ['0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7']);
        if (d.startsWith(v3Iface.getFunction('quoteExactInput').selector)) return v3Iface.encodeFunctionResult('quoteExactInput', [7777n, [], [], 100000n]);
      }
      throw Error(method);
    }
  };
  const av3 = await new NativeV3Client({ pool: av3Pool }).swap({ chainId: 43114, from: NATIVE, to: token, amount: 1000n, wallet, slippageBps: 500, expectedOutputDecimals: 18 });
  assert.equal(av3.to, '0xbb00ff08d01d300023c629e8ffffcb65a5a578ce');
  assert.equal(av3.data.slice(0, 10), v3Iface.getFunction('multicall(uint256,bytes[])').selector);
});
