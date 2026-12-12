import assert from 'node:assert/strict';
import test from 'node:test';
import {
  decodeRunestone,
  decodeRuneName,
  decodeProtostones,
  inspectBtcTxData,
  BtcRuntime,
} from './btc-runtime.mjs';

test('decodeRunestone decodes Mint 1:0 UNCOMMON•GOODS, Etching, and Edicts', () => {
  const ug = decodeRunestone('6a5d0414011400');
  assert.equal(ug.action, 'mint');
  assert.equal(ug.mint.id, '1:0');
  assert.equal(ug.mint.name, 'UNCOMMON•GOODS');
  assert.equal(ug.mint.symbol, '⧉');
  assert.equal(decodeRuneName(2055900680524219742n, 128n), 'UNCOMMON•GOODS');

  const etch = decodeRunestone('6a5d090203040008640ae807');
  assert.equal(etch.action, 'etch');
  assert.equal(etch.etching.name, 'A');
  assert.equal(etch.etching.amount, '100');
  assert.equal(etch.etching.cap, '1000');

  const edict = decodeRunestone('6a5d0800c0a23303f40301');
  assert.equal(edict.action, 'transfer');
  assert.equal(edict.edicts[0].id, '840000:3');
  assert.equal(edict.edicts[0].amount, '500');
});

test('decodeProtostones decodes Alkanes Wrap+Buy, Pool Swap, and AMM Router multi-hop swap', () => {
  // Chained Wrap frBTC (32:0 op 77) -> Buy MAGA (2:98931 op 1)
  const inner = decodeProtostones('6a5d29ff7f818cecbad08bc0a8a081d29590e0c22dff7fdd80c492e8fca4da90c18282a0e0bcc206ff7f8002');
  assert.equal(inner.length, 2);
  assert.equal(inner[0].contract, '32:0');
  assert.equal(inner[0].action, 'wrap');
  assert.equal(inner[1].contract, '2:98931');
  assert.equal(inner[1].action, 'buy');

  // AMM Router SwapExactTokensForTokens (4:333052 op 13: 2:77623 -> 32:0 frBTC)
  const amm = decodeProtostones('6a5d311600ff7f8190ec82d08bc0a884f19fad9abaa0d0dc01ff7f92dfabc5abd1f4c8e9cb8788b597a1c4b801ff7febb7868401');
  assert.equal(amm.length, 1);
  assert.equal(amm[0].contract, '4:333052');
  assert.equal(amm[0].opcode, '13');
  assert.deepEqual(amm[0].path, ['2:77623', '32:0']);
  assert.equal(amm[0].amountIn, '28');
  assert.equal(amm[0].deadline, '979666');
});

test('inspectBtcTxData extracts Ordinals PNG preview, Commit<->Reveal lineage, and annotated UTXOs', () => {
  const funder = 'bc1p' + 'q'.repeat(58);
  const ephemeral = 'bc1p' + 'r'.repeat(58);
  const receiver = 'bc1q' + 's'.repeat(38);
  // Minimal valid 1x1 PNG header + bytes inside Ordinals witness envelope
  const pngHex = '89504e470d0a1a0a0000000d4948445200000001000000010802000000907753de';
  const witHex = '0063036f7264010109696d6167652f706e670021' + pngHex + '68';

  const commitTx = {
    txid: '1'.repeat(64),
    fee: 82,
    weight: 2164,
    status: { confirmed: true, block_height: 979119, block_time: 1796500000 },
    vin: [{ txid: '0'.repeat(64), vout: 0, sequence: 0xfffffffd, prevout: { scriptpubkey_address: funder, scriptpubkey_type: 'v1_p2tr', value: 10_000 } }],
    vout: [
      ...Array.from({ length: 10 }, (_, idx) => ({ scriptpubkey_type: 'v1_p2tr', scriptpubkey_address: idx === 0 ? ephemeral : 'bc1p' + 't'.repeat(57) + 'q', value: 582 })),
      { scriptpubkey_type: 'v1_p2tr', scriptpubkey_address: funder, value: 4098 },
    ],
  };

  const revealTx = {
    txid: '2'.repeat(64),
    fee: 36,
    weight: 960,
    status: { confirmed: true, block_height: 979119, block_time: 1796500000 },
    vin: [{ txid: commitTx.txid, vout: 0, sequence: 0xfffffffd, witness: ['aa', witHex, 'bb'], prevout: { scriptpubkey_address: ephemeral, scriptpubkey_type: 'v1_p2tr', value: 582 } }],
    vout: [{ scriptpubkey_type: 'v0_p2wsh', scriptpubkey_address: receiver, value: 546 }],
  };

  const res = inspectBtcTxData(revealTx, {
    focusWallet: funder,
    tipHeight: 979125,
    parentCommitTx: commitTx,
    walletStats: { chain_stats: { tx_count: 385, funded_txo_sum: 200_000, spent_txo_sum: 150_000 }, mempool_stats: { tx_count: 1, funded_txo_sum: 0, spent_txo_sum: 0 } },
    sourceMirror: 'blockstream.info',
  });

  assert.equal(res.protocol, 'Ordinals');
  assert.equal(res.confirmations, 7);
  assert.equal(res.inscriptions.length, 1);
  assert.equal(res.inscriptions[0].pngSize, '1x1');
  assert.ok(res.inscriptions[0].imageBase64);
  assert.equal(res.lineage.role, 'reveal');
  assert.equal(res.lineage.funderAddress, funder);
  assert.equal(res.lineage.zeroPlatformFee, true);
  assert.equal(res.lineage.splitCount, 10);
  assert.equal(res.lineage.commitFeeRate, 0.15);
  assert.equal(res.walletSummary.balanceSats, 50_000);
  assert.equal(res.walletSummary.txCount, 385);

  // Also inspect Commit side with outspends + child Reveal preview!
  const commitRes = inspectBtcTxData(commitTx, {
    focusWallet: funder,
    tipHeight: 979125,
    outspends: [{ spent: true, txid: revealTx.txid }, ...Array(10).fill({ spent: false })],
    firstChildRevealTx: revealTx,
  });
  assert.equal(commitRes.lineage.role, 'commit');
  assert.equal(commitRes.lineage.revealedCount, 1);
  assert.equal(commitRes.lineage.trackedOutputsCount, 10);
  assert.equal(commitRes.lineage.firstRevealSummary, 'image/png (1x1)');
  assert.ok(commitRes.lineage.firstRevealImageBase64);
});

test('BtcRuntime fails over across mirrors and rejects invalid hashes', async () => {
  const rt = new BtcRuntime({
    mirrors: ['https://dead.example/api', 'https://ok.example/api'],
    fetchFn: async url => {
      if (url.startsWith('https://dead.example')) throw new Error('timeout');
      if (url.endsWith('/blocks/tip/height')) return { ok: true, text: async () => '979745' };
      if (url.includes('/tx/')) {
        return {
          ok: true,
          json: async () => ({
            txid: 'a'.repeat(64), fee: 23, weight: 501, status: { confirmed: false },
            vin: [{ prevout: { scriptpubkey_address: 'bc1q' + 'q'.repeat(38), scriptpubkey_type: 'v0_p2wpkh', value: 10000 } }],
            vout: [{ scriptpubkey_type: 'op_return', scriptpubkey: '6a5d0414011400', value: 0 }],
          }),
        };
      }
      return { ok: false, status: 404 };
    },
  });
  await assert.rejects(() => rt.inspect({ txHash: 'not-a-tx' }), { code: 'INVALID_BTC_TX' });
  const r = await rt.inspect({ txHash: 'a'.repeat(64) });
  assert.equal(r.sourceMirror, 'ok.example');
  assert.equal(r.runestone.mint.name, 'UNCOMMON•GOODS');
});
