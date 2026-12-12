import test from 'node:test';
import assert from 'node:assert/strict';
import { Interface } from 'ethers';
import { resolveMethodSignature } from './signature-catalog.mjs';
import { inspectMintCalldata, analyzeSimpleMint, executeSimpleMint } from './mint-replay.mjs';

const addr = n => `0x${n.repeat(40)}`;
const hash = n => `0x${n.repeat(64)}`;

test('resolveMethodSignature decodes local mint signatures and verifies remote OpenChain candidates', async () => {
  const mintIface = new Interface(['function mint(uint256 quantity)', 'function mint(address to,uint256 quantity)', 'function reserve()']);
  const m1 = await resolveMethodSignature(mintIface.encodeFunctionData('mint(uint256)', [3n]), { allowRemote: false });
  assert.equal(m1.signature, 'mint(uint256)');
  assert.equal(m1.argsSummary, 'quantity=3');

  const m2 = await resolveMethodSignature(mintIface.encodeFunctionData('reserve', []), { allowRemote: false });
  assert.equal(m2.signature, 'reserve()');
  assert.equal(m2.argsSummary, '');

  // Unknown selector resolved via mocked OpenChain lookup + strict round-trip verification
  const customIface = new Interface(['function customClaimDrop(uint256 tier)']);
  const customInput = customIface.encodeFunctionData('customClaimDrop', [2n]);
  const sel = customInput.slice(0, 10).toLowerCase();
  const m3 = await resolveMethodSignature(customInput, {
    allowRemote: true,
    fetchImpl: async () => ({
      ok: true,
      json: async () => ({ result: { function: { [sel]: [{ name: 'bogusCollision(string)' }, { name: 'customClaimDrop(uint256)' }] } } })
    })
  });
  assert.equal(m3.signature, 'customClaimDrop(uint256)');
  assert.equal(m3.argsSummary, '2');
  assert.equal(m3.source, 'openchain');
});

test('inspectMintCalldata supports zero-arg, static-word, and wallet-rewritten mints while blocking Merkle proofs', async () => {
  const sourceWallet = addr('1');
  const myWallet = addr('2');
  const iface = new Interface([
    'function reserve()',
    'function mint(uint256 quantity)',
    'function mint(address to,uint256 quantity)',
    'function whitelistMint(uint256 quantity,bytes32[] proof)'
  ]);

  const zero = inspectMintCalldata(iface.encodeFunctionData('reserve', []), { sourceFrom: sourceWallet, myAddress: myWallet });
  assert.equal(zero.replayable, true);
  assert.equal(zero.mode, 'zero-arg');

  const qty = inspectMintCalldata(iface.encodeFunctionData('mint(uint256)', [5n]), { sourceFrom: sourceWallet, myAddress: myWallet });
  assert.equal(qty.replayable, true);
  assert.equal(qty.mode, 'static-replay');

  const toMint = inspectMintCalldata(iface.encodeFunctionData('mint(address,uint256)', [sourceWallet, 2n]), { sourceFrom: sourceWallet, myAddress: myWallet });
  assert.equal(toMint.replayable, true);
  assert.equal(toMint.mode, 'wallet-rewritten');
  assert.equal(toMint.replacedWalletCount, 1);
  assert.equal(toMint.replayData.toLowerCase(), iface.encodeFunctionData('mint(address,uint256)', [myWallet, 2n]).toLowerCase());

  const proofInput = iface.encodeFunctionData('whitelistMint', [1n, [hash('a'), hash('b')]]);
  const blocked = inspectMintCalldata(proofInput, {
    sourceFrom: sourceWallet,
    myAddress: myWallet,
    resolvedMethod: {
      signature: 'whitelistMint(uint256,bytes32[])',
      args: [
        { name: 'quantity', type: 'uint256', value: '1' },
        { name: 'proof', type: 'bytes32[]', value: [hash('a'), hash('b')] }
      ]
    }
  });
  assert.equal(blocked.replayable, false);
  assert.equal(blocked.mode, 'proof-blocked');

  // Dynamic address[] batch disperse (like NativeBatch sending ETH to a 3rd-party wallet) MUST be blocked!
  const otherWallet = addr('9');
  const disperseInput = '0xeaf4afed'
    + '0000000000000000000000000000000000000000000000000000000000000040'
    + '0000000000000000000000000000000000000000000000000011c37937e08000'
    + '0000000000000000000000000000000000000000000000000000000000000001'
    + otherWallet.slice(2).padStart(64, '0');
  const disperseBlocked = inspectMintCalldata(disperseInput, { sourceFrom: sourceWallet, myAddress: myWallet, to: addr('8') });
  assert.equal(disperseBlocked.replayable, false);
  assert.equal(disperseBlocked.mode, 'dynamic-array');

  // Even a static mintTo(thirdPartyWallet, 1) MUST be blocked so we never pay/mint to someone else!
  const thirdPartyMint = iface.encodeFunctionData('mint(address,uint256)', [otherWallet, 1n]);
  const thirdPartyBlocked = inspectMintCalldata(thirdPartyMint, {
    sourceFrom: sourceWallet,
    myAddress: myWallet,
    to: addr('8'),
    resolvedMethod: {
      signature: 'mint(address,uint256)',
      args: [{ name: 'to', type: 'address', value: otherWallet }, { name: 'quantity', type: 'uint256', value: '1' }]
    }
  });
  assert.equal(thirdPartyBlocked.replayable, false);
  assert.equal(thirdPartyBlocked.mode, 'third-party-address');
});

test('analyzeSimpleMint and executeSimpleMint simulate and burst-broadcast sequential nonces with no value cap', async () => {
  const sourceWallet = addr('1');
  const myWallet = addr('2');
  const contract = addr('3');
  const txHash = hash('9');
  const iface = new Interface(['function mint(address to,uint256 quantity)']);
  const sourceInput = iface.encodeFunctionData('mint', [sourceWallet, 1n]);
  const valueWei = 2_500_000_000_000_000_000n; // 2.5 ETH — no arbitrary cap!

  const calls = [];
  const broadcasts = [];
  const pool = {
    call: async (method, params) => {
      calls.push([method, params]);
      if (method === 'eth_getTransactionByHash') return { hash: txHash, from: sourceWallet, to: contract, input: sourceInput, value: `0x${valueWei.toString(16)}` };
      if (method === 'eth_getTransactionReceipt') return {
        transactionHash: txHash, status: '0x1', logs: [{
          address: contract,
          topics: ['0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef', '0x' + '0'.repeat(64), '0x' + sourceWallet.slice(2).padStart(64, '0'), hash('1')],
          data: '0x'
        }]
      };
      if (method === 'eth_getCode') return '0x60806040';
      if (method === 'eth_getBalance') return '0xde0b6b3a76400000';
      if (method === 'eth_call') return '0x';
      if (method === 'eth_estimateGas') return '0x30d40'; // 200,000
      if (method === 'eth_getTransactionCount') return '0x7'; // nonce 7
      if (method === 'eth_getBlockByNumber') return { baseFeePerGas: '0x3b9aca00' };
      if (method === 'eth_maxPriorityFeePerGas') return '0x5f5e100';
      throw new Error(`unexpected rpc ${method}`);
    },
    broadcast: async raw => {
      broadcasts.push(raw);
      return hash(String(broadcasts.length));
    }
  };

  const analysis = await analyzeSimpleMint(pool, {
    chainId: 1,
    txHash,
    wallet: sourceWallet,
    myAddress: myWallet,
    nativeDecimals: 18,
    nativeSymbol: 'ETH',
    allowRemoteSignature: false
  });
  assert.equal(analysis.replayable, true);
  assert.equal(analysis.simOk, true);
  assert.equal(analysis.methodSignature, 'mint(address,uint256)');
  assert.equal(analysis.replacedWalletCount, 1);
  assert.equal(analysis.valueFormatted, '2.5');

  const signedNonces = [];
  const nonces = new Map();
  const exec = await executeSimpleMint(pool, {
    chainId: 1,
    plan: analysis,
    count: 3,
    gasMultiplierBps: 13000,
    address: myWallet,
    nonces,
    journal: { add() {}, update() {} },
    signer: {
      signTransaction: async tx => {
        signedNonces.push(tx.nonce);
        return `0x${String(tx.nonce).padStart(64, '0')}`;
      }
    },
    feesFn: async () => ({ type: 'eip1559', maxPriorityFeePerGas: 1000n, maxFeePerGas: 2000n })
  });
  assert.deepEqual(signedNonces, [7, 8, 9]);
  assert.equal(nonces.get(1), 10);
  assert.equal(exec.results.length, 3);
  assert.ok(exec.results.every(r => r.status === 'pending'));
});
