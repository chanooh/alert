import { createHash } from 'node:crypto';

export const DEFAULT_ESPLORA_MIRRORS = [
  'https://blockstream.info/api',
  'https://btcscan.org/api',
  'https://mempool.bullbitcoin.com/api',
  'https://mempool.emzy.de/api',
  'https://api.ordpool.space/api',
  'https://mempool.space/api',
];

export const KNOWN_BTC_PLATFORMS = {
  '33HToBLb5xGhkoHbYCR7KZP7hy57ZnrCJW': { name: 'Ord Dropz 平台费', kind: 'platform-fee' },
  'bc1p5lushqjk7kxpqa87ppwn0dealucyqa6t40ppdkhpqm3grcpqvw9s3wdsx7': { name: 'alkanes.fun / frBTC 金库', kind: 'vault' },
  'bc1qt40uwskakmw4vze299khx4n6tea4xc6satfl0w': { name: 'SATFLOW 平台费', kind: 'platform-fee' },
};

export const KNOWN_RUNES = {
  '1:0': { name: 'UNCOMMON•GOODS', symbol: '⧉', defaultAmount: '1' },
  '840000:1': { name: 'Z•Z•Z•Z•Z•FEHU•Z•Z•Z•Z•Z', symbol: 'ᚠ' },
  '840000:3': { name: 'DOG•GO•TO•THE•MOON', symbol: '🐕' },
  '840000:22': { name: 'BILLION•DOLLAR•CAT', symbol: '🐱' },
  '840000:28': { name: 'PUPS•WORLD•PEACE', symbol: '🐕' },
  '840000:45': { name: 'LOBO•THE•WOLF•PUP', symbol: '🐺' },
  '840000:94': { name: 'SATOSHI•NAKAMOTO', symbol: '丰' },
  '840000:846': { name: 'RSIC•GENESIS•RUNE', symbol: '⧈' },
};

export const KNOWN_ALKANES = {
  '32:0': { symbol: 'frBTC', name: 'Subfrost BTC' },
  '2:0': { symbol: 'DIESEL', name: 'DIESEL' },
  '2:98931': { symbol: 'MAGA', name: 'alkanes.fun #1 MAGA' },
};

function normAddr(a) {
  if (typeof a !== 'string') return '';
  const t = a.trim();
  return /^bc1/i.test(t) ? t.toLowerCase() : t;
}

export function formatSatsBtc(sats) {
  const n = BigInt(sats ?? 0);
  const sign = n < 0n ? '-' : '';
  const abs = n < 0n ? -n : n;
  const whole = abs / 100_000_000n;
  const frac = (abs % 100_000_000n).toString().padStart(8, '0').replace(/0+$/, '');
  return `${sign}${frac ? `${whole}.${frac}` : whole.toString()}`;
}

function formatUnits8(raw) {
  const n = BigInt(raw ?? 0);
  const whole = n / 100_000_000n;
  const frac = (n % 100_000_000n).toString().padStart(8, '0').replace(/0+$/, '');
  return frac ? `${whole}.${frac.slice(0, 6)}` : whole.toString();
}

function formatAlkaneId(block, tx) {
  const id = `${block}:${tx}`;
  const known = KNOWN_ALKANES[id];
  return known ? `${known.symbol} (${id})` : id;
}

function readScriptPushes(buf, start) {
  const items = [];
  let i = start;
  while (i < buf.length) {
    const op = buf[i++];
    if (op === 0x68) break; // OP_ENDIF
    if (op === 0x00) { items.push({ op: 0x00, data: Buffer.alloc(0) }); continue; }
    if (op >= 0x51 && op <= 0x60) { items.push({ op, data: Buffer.from([op - 0x50]) }); continue; }
    if (op >= 0x01 && op <= 0x4b) {
      if (i + op > buf.length) break;
      items.push({ op, data: buf.subarray(i, i + op) });
      i += op;
      continue;
    }
    if (op === 0x4c) {
      if (i + 1 > buf.length) break;
      const len = buf[i++];
      if (i + len > buf.length) break;
      items.push({ op, data: buf.subarray(i, i + len) });
      i += len;
      continue;
    }
    if (op === 0x4d) {
      if (i + 2 > buf.length) break;
      const len = buf.readUInt16LE(i);
      i += 2;
      if (i + len > buf.length) break;
      items.push({ op, data: buf.subarray(i, i + len) });
      i += len;
      continue;
    }
    if (op === 0x4e) {
      if (i + 4 > buf.length) break;
      const len = buf.readUInt32LE(i);
      i += 4;
      if (i + len > buf.length) break;
      items.push({ op, data: buf.subarray(i, i + len) });
      i += len;
      continue;
    }
    break;
  }
  return items;
}

function decodeLeb128List(buf) {
  const ints = [];
  let i = 0;
  while (i < buf.length) {
    let val = 0n, shift = 0n, terminated = false;
    while (i < buf.length) {
      const byte = buf[i++];
      val |= BigInt(byte & 0x7f) << shift;
      if ((byte & 0x80) === 0) { terminated = true; break; }
      shift += 7n;
      if (shift > 133n) return ints;
    }
    if (!terminated) break;
    ints.push(val);
  }
  return ints;
}

function unpack15ByteChunks(chunks) {
  const bytes = [];
  for (let idx = 0; idx < chunks.length; idx++) {
    let v = BigInt(chunks[idx]);
    const isLast = idx === chunks.length - 1;
    const tmp = [];
    for (let b = 0; b < 15; b++) { tmp.push(Number(v & 0xffn)); v >>= 8n; }
    if (isLast) while (tmp.length > 1 && tmp[tmp.length - 1] === 0) tmp.pop();
    bytes.push(...tmp);
  }
  return Buffer.from(bytes);
}

export function decodeRuneName(num, spacers = 0n) {
  let x = BigInt(num) + 1n;
  const chars = [];
  while (x > 0n) {
    chars.push(String.fromCharCode(65 + Number((x - 1n) % 26n)));
    x = (x - 1n) / 26n;
  }
  chars.reverse();
  if (!spacers || spacers <= 0n) return chars.join('');
  let out = '';
  for (let i = 0; i < chars.length; i++) {
    out += chars[i];
    if (i < chars.length - 1 && ((BigInt(spacers) >> BigInt(i)) & 1n) === 1n) out += '•';
  }
  return out;
}

export function decodeRunestone(opReturnHex) {
  const hex = String(opReturnHex ?? '').toLowerCase();
  if (!hex.startsWith('6a5d')) return null;
  const payload = Buffer.concat(readScriptPushes(Buffer.from(hex, 'hex'), 2).map(p => p.data));
  if (!payload.length) return null;
  const ints = decodeLeb128List(payload);
  const fields = new Map();
  let i = 0;
  while (i < ints.length) {
    const tag = ints[i++];
    if (tag === 0n) break;
    if (i >= ints.length) break;
    const val = ints[i++];
    const list = fields.get(tag) ?? [];
    list.push(val);
    fields.set(tag, list);
  }
  const edicts = [];
  let cb = 0n, ct = 0n;
  while (i + 3 < ints.length) {
    const db = ints[i++], dt = ints[i++], amt = ints[i++], out = ints[i++];
    if (db === 0n) ct += dt; else { cb += db; ct = dt; }
    const id = `${cb}:${ct}`;
    const known = KNOWN_RUNES[id];
    edicts.push({ id, name: known?.name ?? `Rune ${id}`, symbol: known?.symbol ?? '', amount: amt.toString(), output: Number(out) });
  }
  let mint = null;
  const mintVals = fields.get(20n);
  if (mintVals && mintVals.length >= 2) {
    const id = `${mintVals[0]}:${mintVals[1]}`;
    const known = KNOWN_RUNES[id];
    mint = { id, name: known?.name ?? `Rune ${id}`, symbol: known?.symbol ?? '', defaultAmount: known?.defaultAmount ?? null };
  }
  let etching = null;
  const flags = fields.get(2n)?.[0] ?? 0n;
  if ((flags & 1n) === 1n) {
    const runeInt = fields.get(4n)?.[0];
    const spacers = fields.get(3n)?.[0] ?? 0n;
    const symCode = fields.get(5n)?.[0];
    let symbol = '';
    if (symCode != null && symCode > 0n && symCode <= 0x10ffffn) {
      try { symbol = String.fromCodePoint(Number(symCode)); } catch {}
    }
    etching = {
      name: runeInt != null ? decodeRuneName(runeInt, spacers) : '(unnamed)',
      symbol,
      terms: (flags & 2n) === 2n,
      divisibility: fields.get(1n)?.[0] != null ? Number(fields.get(1n)[0]) : 0,
      premine: fields.get(6n)?.[0]?.toString() ?? null,
      cap: fields.get(8n)?.[0]?.toString() ?? null,
      amount: fields.get(10n)?.[0]?.toString() ?? null,
    };
  }
  const hasProtostone = fields.has(16383n);
  if (!mint && !etching && !edicts.length && hasProtostone) return null;
  const action = etching ? 'etch' : mint ? 'mint' : edicts.length ? 'transfer' : 'unknown';
  return { action, mint, etching, edicts };
}

function interpretAlkaneCellpack(cellpack, edicts) {
  if (!cellpack || cellpack.length < 3) {
    return { contract: '', opcode: '', action: 'raw', tokenId: '', summary: cellpack?.length ? `Cellpack [${cellpack.join(', ')}]` : 'Empty', path: [] };
  }
  const [tb, tt, op, ...args] = cellpack;
  const contract = `${tb}:${tt}`;
  const label = formatAlkaneId(tb, tt);
  if (contract === '32:0') {
    if (op === 77n) return { contract, opcode: '77', action: 'wrap', tokenId: '32:0', summary: 'Wrap BTC → frBTC (32:0)', path: [] };
    if (op === 78n) return { contract, opcode: '78', action: 'unwrap', tokenId: '32:0', summary: 'Unwrap frBTC (32:0) → BTC', path: [] };
  }
  if (op === 13n && args.length >= 5) {
    let amountIn, minOut, deadline;
    const path = [];
    const pLenB = Number(args[0]);
    if (Number.isSafeInteger(pLenB) && pLenB >= 2 && pLenB <= 6 && args.length >= 1 + pLenB * 2 + 3) {
      for (let k = 0; k < pLenB; k++) {
        const pb = args[1 + k * 2], pt = args[2 + k * 2] ?? 0n;
        if (pb != null) path.push(`${pb}:${pt}`);
      }
      amountIn = args[1 + pLenB * 2];
      minOut = args[2 + pLenB * 2];
      deadline = args[3 + pLenB * 2];
    } else {
      amountIn = args[0];
      minOut = args[1];
      deadline = args[2];
      const pathLen = Number(args[3]);
      if (Number.isSafeInteger(pathLen) && pathLen >= 2 && pathLen <= 6) {
        for (let k = 0; k < pathLen; k++) {
          const pb = args[4 + k * 2], pt = args[4 + k * 2 + 1] ?? 0n;
          if (pb != null) path.push(`${pb}:${pt}`);
        }
      }
    }
    const pathStr = path.map(id => formatAlkaneId(...id.split(':'))).join(' → ');
    const isBuy = path[0] === '32:0', isSell = path.at(-1) === '32:0';
    return {
      contract, opcode: '13', action: isBuy ? 'swap-buy' : isSell ? 'swap-sell' : 'swap',
      tokenId: isBuy ? (path.at(-1) ?? contract) : (path[0] ?? contract),
      path,
      amountIn: formatUnits8(amountIn),
      minOut: formatUnits8(minOut),
      deadline: deadline.toString(),
      summary: `AMM Swap ${pathStr || label} (输入 ${formatUnits8(amountIn)} · 最低输出 ${formatUnits8(minOut)} · 截止 #${deadline})`,
    };
  }
  if (op === 3n) {
    const minOut = args.length >= 2 ? args[1] : args[0];
    const sold = edicts?.[0];
    const soldStr = sold ? `${formatUnits8(sold.amount)} ${formatAlkaneId(sold.block, sold.tx)} → ` : '';
    return {
      contract, opcode: '3', action: sold ? 'swap-sell' : 'swap',
      tokenId: sold?.id ?? contract, path: [],
      minOut: minOut != null ? formatUnits8(minOut) : null,
      summary: `Pool Swap ${soldStr}${label}${minOut != null ? ` (最低输出 ${formatUnits8(minOut)})` : ''}`,
    };
  }
  if (op === 1n && tb === 2n) return { contract, opcode: '1', action: 'buy', tokenId: contract, path: [], summary: `Buy ${label}` };
  if (op === 2n && tb === 2n) return { contract, opcode: '2', action: 'sell', tokenId: contract, path: [], summary: `Sell ${label}` };
  if (op === 77n && tb === 2n) return { contract, opcode: '77', action: 'mint', tokenId: contract, path: [], summary: `Mint ${label}` };
  if (op === 11n) return { contract, opcode: '11', action: 'add-liquidity', tokenId: contract, path: [], summary: `AddLiquidity ${label}` };
  if (op === 12n) return { contract, opcode: '12', action: 'remove-liquidity', tokenId: contract, path: [], summary: `RemoveLiquidity ${label}` };
  if (op === 0n || tb === 1n || tb === 3n || tb === 6n) return { contract, opcode: op.toString(), action: 'deploy', tokenId: contract, path: [], summary: `Deploy/Init ${label} (op=${op})` };
  return { contract, opcode: op.toString(), action: 'call', tokenId: contract, path: [], summary: `Call ${label} op=${op}${args.length ? `(${args.slice(0, 4).map(String).join(', ')})` : ''}` };
}

export function decodeProtostones(opReturnHex) {
  const hex = String(opReturnHex ?? '').toLowerCase();
  if (!hex.startsWith('6a5d')) return [];
  const payload = Buffer.concat(readScriptPushes(Buffer.from(hex, 'hex'), 2).map(p => p.data));
  if (!payload.length) return [];
  const ints = decodeLeb128List(payload);
  const protoChunks = [];
  for (let i = 0; i < ints.length; ) {
    const t = ints[i++]; if (t === 0n) break;
    if (i >= ints.length) break;
    const v = ints[i++];
    if (t === 16383n) protoChunks.push(v);
  }
  if (!protoChunks.length) return [];
  const pInts = decodeLeb128List(unpack15ByteChunks(protoChunks));
  const steps = [];
  let p = 0, carriedEdicts = [], stepIdx = 0;
  while (p + 1 < pInts.length) {
    const protocolTag = pInts[p++];
    const len = Number(pInts[p++]);
    if (!Number.isFinite(len) || len < 0 || p + len > pInts.length) break;
    const body = pInts.slice(p, p + len);
    p += len;
    let pointer = null, refund = null;
    const msgChunks = [], edicts = [];
    let j = 0;
    while (j < body.length) {
      const ft = body[j++];
      if (ft === 0n) {
        let cb = 0n, ct = 0n;
        while (j + 3 < body.length) {
          const db = body[j++], dt = body[j++], amt = body[j++], out = body[j++];
          if (db === 0n) ct += dt; else { cb += db; ct = dt; }
          edicts.push({ id: `${cb}:${ct}`, block: cb.toString(), tx: ct.toString(), label: formatAlkaneId(cb, ct), amount: formatUnits8(amt), rawAmount: amt.toString(), output: Number(out) });
        }
        break;
      }
      if (j >= body.length) break;
      const fv = body[j++];
      if (ft === 91n) pointer = Number(fv);
      else if (ft === 93n) refund = Number(fv);
      else if (ft === 81n) msgChunks.push(fv);
    }
    const cellpack = msgChunks.length ? decodeLeb128List(unpack15ByteChunks(msgChunks)) : null;
    const decoded = cellpack ? interpretAlkaneCellpack(cellpack, edicts.length ? edicts : carriedEdicts) : null;
    if (edicts.length && !cellpack) carriedEdicts = edicts;
    steps.push({
      index: ++stepIdx,
      protocolTag: protocolTag.toString(),
      pointer,
      refund,
      edicts,
      cellpack: cellpack ? cellpack.map(String) : [],
      contract: decoded?.contract ?? '',
      opcode: decoded?.opcode ?? '',
      action: decoded?.action ?? (edicts.length ? 'route-edict' : 'unknown'),
      summary: decoded?.summary ?? (edicts.length ? `路由 ${edicts.map(e => `${e.amount} ${e.label} → out#${e.output}`).join(', ')}` : 'Protostone'),
      path: decoded?.path ?? [],
      amountIn: decoded?.amountIn ?? null,
      minOut: decoded?.minOut ?? null,
      deadline: decoded?.deadline ?? null,
    });
  }
  return steps;
}

export function decodeInscriptions(tx) {
  const list = [];
  const marker = Buffer.from('0063036f7264', 'hex');
  let index = 0;
  for (const vin of tx?.vin ?? []) {
    for (const hexItem of vin?.witness ?? []) {
      if (typeof hexItem !== 'string' || !hexItem.toLowerCase().includes('0063036f7264')) continue;
      const buf = Buffer.from(hexItem, 'hex');
      let pos = 0;
      while ((pos = buf.indexOf(marker, pos)) !== -1) {
        const pushes = readScriptPushes(buf, pos + marker.length);
        pos += marker.length;
        let inBody = false, contentType = '', metaprotocol = '', contentEncoding = '', parentHex = '', delegateHex = '', pointer = null;
        const bodyChunks = [];
        for (let idx = 0; idx < pushes.length; idx++) {
          const cur = pushes[idx];
          if (inBody) { bodyChunks.push(cur.data); continue; }
          if (cur.op === 0x00 && cur.data.length === 0) { inBody = true; continue; }
          const tag = cur.data.length === 1 ? cur.data[0] : -1;
          const val = pushes[idx + 1]?.data;
          if (val !== undefined) {
            idx++;
            if (tag === 1) contentType = val.toString('utf8').trim();
            else if (tag === 2) {
              let ptr = 0;
              for (let b = 0; b < Math.min(val.length, 6); b++) ptr += val[b] * (2 ** (b * 8));
              pointer = ptr;
            }
            else if (tag === 3) parentHex = val.toString('hex');
            else if (tag === 7) metaprotocol = val.toString('utf8').trim();
            else if (tag === 9) contentEncoding = val.toString('utf8').trim();
            else if (tag === 11) delegateHex = val.toString('hex');
          }
        }
        const body = Buffer.concat(bodyChunks);
        const ctShort = (contentType || 'unknown').split(';')[0].trim().toLowerCase();
        let textPreview = null, jsonPretty = null, jsonProtocol = null, jsonOp = null, jsonTick = null, jsonAmt = null, pngSize = null, imageBase64 = null;
        if (body.length > 0 && (ctShort.startsWith('text/') || ctShort.includes('json') || ctShort.includes('svg') || ctShort === 'unknown')) {
          const txt = body.subarray(0, 2048).toString('utf8').trim();
          if (txt && !/[\x00-\x08\x0e-\x1f]/.test(txt)) {
            textPreview = txt.slice(0, 600);
            if (txt.startsWith('{') && txt.endsWith('}')) {
              try {
                const parsed = JSON.parse(txt);
                if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                  jsonPretty = JSON.stringify(parsed, null, 2).slice(0, 800);
                  if (parsed.p) jsonProtocol = String(parsed.p).toUpperCase();
                  if (parsed.op) jsonOp = String(parsed.op);
                  if (parsed.tick) jsonTick = String(parsed.tick);
                  if (parsed.amt != null) jsonAmt = String(parsed.amt);
                }
              } catch {}
            }
          }
        }
        if (ctShort === 'image/png' && body.length >= 24 && body.subarray(0, 8).equals(Buffer.from('89504e470d0a1a0a', 'hex'))) {
          const w = body.readUInt32BE(16), h = body.readUInt32BE(20);
          if (w > 0 && h > 0 && w <= 4096 && h <= 4096) pngSize = `${w}x${h}`;
        }
        if (['image/png', 'image/gif', 'image/jpeg', 'image/webp'].includes(ctShort) && body.length > 0 && body.length <= 65536 && !contentEncoding) {
          imageBase64 = body.toString('base64');
        }
        list.push({
          index: index++,
          pointer,
          contentType: contentType || 'unknown',
          contentTypeShort: ctShort,
          contentEncoding: contentEncoding || null,
          metaprotocol: metaprotocol || null,
          parent: parentHex || null,
          delegate: delegateHex || null,
          bodySize: body.length,
          bodyHash: body.length ? createHash('sha256').update(body).digest('hex').slice(0, 16) : null,
          pngSize,
          textPreview,
          jsonPretty,
          jsonProtocol,
          jsonOp,
          jsonTick,
          jsonAmt,
          imageBase64,
        });
      }
    }
  }
  return list;
}

function decodeOpReturns(tx) {
  const out = [];
  for (const vout of tx?.vout ?? []) {
    if (vout?.scriptpubkey_type !== 'op_return' && !vout?.scriptpubkey?.startsWith('6a')) continue;
    const hex = String(vout.scriptpubkey ?? '').toLowerCase();
    if (!hex.startsWith('6a')) continue;
    const payload = Buffer.concat(readScriptPushes(Buffer.from(hex, 'hex'), 1).map(p => p.data));
    const utf8 = payload.toString('utf8');
    if (hex.startsWith('6a5d')) {
      const isAlkanes = hex.includes('ff7f');
      out.push({ protocol: isAlkanes ? 'Alkanes' : 'Runes', summary: isAlkanes ? 'Alkanes Protostone' : 'Bitcoin Runestone', rawHex: hex.slice(0, 200), jsonPretty: null });
    } else if (hex.includes('53484f524401')) {
      out.push({ protocol: 'SHORD', summary: `SHORD v1 隐私铭文 (${payload.length} bytes)`, rawHex: hex.slice(0, 200), jsonPretty: null });
    } else if (hex === '6a07534154464c4f57' || utf8.startsWith('SATFLOW') || hex.startsWith('6a275346444b') || utf8.startsWith('SFDK')) {
      out.push({ protocol: 'SATFLOW', summary: `SATFLOW (${utf8.slice(0, 24)})`, rawHex: hex.slice(0, 200), jsonPretty: null });
    } else {
      const trimmed = utf8.trim();
      let jsonPretty = null, protocol = 'OP_RETURN', summary = trimmed.slice(0, 120) || `${payload.length} bytes`;
      if (trimmed.startsWith('{') && trimmed.endsWith('}')) {
        try {
          const parsed = JSON.parse(trimmed);
          if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
            jsonPretty = JSON.stringify(parsed, null, 2).slice(0, 800);
            if (parsed.p) {
              protocol = String(parsed.p).toUpperCase();
              summary = `${protocol} ${parsed.op ?? ''} ${parsed.tick ?? parsed.exe ?? ''} ${parsed.amt ? `amt=${parsed.amt}` : ''}`.trim();
            }
          }
        } catch {}
      }
      out.push({ protocol, summary, rawHex: hex.slice(0, 200), jsonPretty });
    }
  }
  return out;
}

function detectCommitPattern(tx) {
  const inputAddrs = new Set((tx?.vin ?? []).map(v => normAddr(v?.prevout?.scriptpubkey_address)).filter(Boolean));
  const p2tr = [];
  let platformFeeName = null, platformFeeSats = 0;
  for (let i = 0; i < (tx?.vout ?? []).length; i++) {
    const v = tx.vout[i];
    const addr = normAddr(v?.scriptpubkey_address);
    const val = Number(v?.value ?? 0);
    const known = KNOWN_BTC_PLATFORMS[addr];
    if (known?.kind === 'platform-fee') {
      platformFeeName = known.name;
      platformFeeSats += val;
      continue;
    }
    // A real Commit UTXO holds postage + Reveal fee (>= 560 sats); 330/546 sats is an already-inscribed asset transfer.
    if (v?.scriptpubkey_type === 'v1_p2tr' && addr && !inputAddrs.has(addr) && val >= 560) {
      p2tr.push({ vout: i, address: addr, sats: val });
    }
  }
  const small = p2tr.filter(o => o.sats >= 560 && o.sats <= 15_000);
  let splitCount = 0;
  if (small.length >= 5) {
    const sorted = [...small].sort((a, b) => a.sats - b.sats);
    const med = sorted[Math.floor(sorted.length / 2)].sats;
    const clustered = small.filter(o => o.sats >= med * 0.6 && o.sats <= med * 1.6);
    if (clustered.length >= 5) splitCount = clustered.length;
  }
  const largestP2tr = p2tr.reduce((m, o) => Math.max(m, o.sats), 0);
  const isCommitCandidate = p2tr.length > 0 && (splitCount >= 5 || Boolean(platformFeeName) || (p2tr.length <= 4 && largestP2tr >= 330 && largestP2tr <= 2_000_000));
  return { isCommitCandidate, p2tr, splitCount, largestP2tr, platformFeeName, platformFeeSats };
}

/**
 * Pure local forensic analysis of a Bitcoin transaction + optional parent/child/wallet context.
 * Zero external API calls inside this function — fully testable offline on real mainnet fixtures!
 */
export function inspectBtcTxData(tx, {
  focusWallet = '',
  tipHeight = null,
  parentCommitTx = null,
  outspends = null,
  firstChildRevealTx = null,
  transferredAssets = [],
  walletStats = null,
  sourceMirror = '',
} = {}) {
  const actor = normAddr(focusWallet) || normAddr(tx?.vin?.[0]?.prevout?.scriptpubkey_address);
  const weight = Number(tx?.weight ?? (tx?.size ? tx.size * 4 : 0));
  const vsize = weight > 0 ? Math.ceil(weight / 4) : Number(tx?.size ?? 0);
  const feeSats = Number(tx?.fee ?? 0);
  const feeRateSatVb = vsize > 0 ? Math.round((feeSats / (weight / 4)) * 100) / 100 : null;
  const confirmed = Boolean(tx?.status?.confirmed);
  const blockHeight = confirmed && Number.isSafeInteger(tx?.status?.block_height) ? tx.status.block_height : null;
  const blockTime = confirmed && Number.isSafeInteger(tx?.status?.block_time) ? tx.status.block_time * 1000 : null;
  const confirmations = confirmed && blockHeight && tipHeight && tipHeight >= blockHeight ? tipHeight - blockHeight + 1 : 0;
  const rbfEnabled = (tx?.vin ?? []).some(v => Number(v?.sequence ?? 0xffffffff) < 0xfffffffe);

  // Protocols
  const inscriptions = decodeInscriptions(tx);
  const opReturns = decodeOpReturns(tx);
  const rawOpretHex = (tx?.vout ?? []).find(v => v?.scriptpubkey_type === 'op_return' || v?.scriptpubkey?.startsWith('6a'))?.scriptpubkey ?? '';
  const alkanesSteps = rawOpretHex.toLowerCase().startsWith('6a5d') && rawOpretHex.toLowerCase().includes('ff7f')
    ? decodeProtostones(rawOpretHex)
    : [];
  const runestone = rawOpretHex.toLowerCase().startsWith('6a5d') && !alkanesSteps.length
    ? decodeRunestone(rawOpretHex)
    : null;

  // Witness forensics
  let maxStackItems = 0, totalWitnessBytes = 0, leafScriptBytes = 0;
  for (const vin of tx?.vin ?? []) {
    const w = vin?.witness ?? [];
    if (w.length > maxStackItems) maxStackItems = w.length;
    for (const item of w) totalWitnessBytes += Math.floor((item?.length ?? 0) / 2);
    if (w.length >= 3 && vin?.prevout?.scriptpubkey_type === 'v1_p2tr') {
      const scriptHex = w[w.length - 2];
      leafScriptBytes = Math.max(leafScriptBytes, Math.floor((scriptHex?.length ?? 0) / 2));
    }
  }
  const witnessInfo = {
    maxStackItems,
    totalWitnessBytes,
    leafScriptBytes,
    deepScript: maxStackItems >= 50,
  };

  // Input / Output UTXO flow with semantic role annotations
  const inputAddrs = new Set((tx?.vin ?? []).map(v => normAddr(v?.prevout?.scriptpubkey_address)).filter(Boolean));
  let actorIn = 0n, actorOut = 0n;
  const inputs = (tx?.vin ?? []).slice(0, 20).map((v, idx) => {
    const addr = normAddr(v?.prevout?.scriptpubkey_address);
    const sats = Number(v?.prevout?.value ?? 0);
    if (actor && addr === actor) actorIn += BigInt(sats);
    return {
      index: idx,
      prevTxid: v?.txid ?? '',
      prevVout: Number(v?.vout ?? 0),
      address: addr,
      scriptType: v?.prevout?.scriptpubkey_type ?? 'unknown',
      sats,
      btc: formatSatsBtc(sats),
      isActor: Boolean(actor && addr === actor),
    };
  });
  for (const v of (tx?.vin ?? []).slice(20)) {
    const addr = normAddr(v?.prevout?.scriptpubkey_address);
    if (actor && addr === actor) actorIn += BigInt(v?.prevout?.value ?? 0);
  }

  const commitPattern = detectCommitPattern(tx);
  const outputs = (tx?.vout ?? []).slice(0, 25).map((v, idx) => {
    const addr = normAddr(v?.scriptpubkey_address);
    const sats = Number(v?.value ?? 0);
    if (actor && addr === actor) actorOut += BigInt(sats);
    const known = KNOWN_BTC_PLATFORMS[addr];
    let roleTag = '';
    if (v?.scriptpubkey_type === 'op_return') roleTag = opReturns[0]?.protocol ? `OP_RETURN · ${opReturns[0].protocol}` : 'OP_RETURN';
    else if (known) roleTag = known.name;
    else if (inscriptions.length && sats >= 330 && sats <= 10_000) roleTag = `铭文输出 (${sats} sats)`;
    else if (commitPattern.isCommitCandidate && commitPattern.p2tr.some(o => o.vout === idx)) roleTag = 'Commit P2TR';
    else if (addr && inputAddrs.has(addr)) roleTag = '找零 / 回流';
    else if (sats === 330 || sats === 546) roleTag = `资产邮资 (${sats} sats)`;
    else roleTag = '外部收款';
    return {
      vout: idx,
      address: addr,
      scriptType: v?.scriptpubkey_type ?? 'unknown',
      sats,
      btc: formatSatsBtc(sats),
      roleTag,
      isActor: Boolean(actor && addr === actor),
    };
  });
  for (const v of (tx?.vout ?? []).slice(25)) {
    const addr = normAddr(v?.scriptpubkey_address);
    if (actor && addr === actor) actorOut += BigInt(v?.value ?? 0);
  }
  const netSats = actorOut - actorIn;

  // Commit <-> Reveal Lineage
  let lineage = null;
  if (inscriptions.length > 0 && parentCommitTx) {
    const pc = detectCommitPattern(parentCommitTx);
    const parentWeight = Number(parentCommitTx.weight ?? 0);
    const parentFeeRate = parentWeight > 0 ? Math.round((Number(parentCommitTx.fee ?? 0) / (parentWeight / 4)) * 100) / 100 : null;
    const funder = normAddr(parentCommitTx.vin?.[0]?.prevout?.scriptpubkey_address);
    lineage = {
      role: 'reveal',
      parentTxid: parentCommitTx.txid,
      funderAddress: funder,
      zeroPlatformFee: !pc.platformFeeName,
      platformFeeLabel: pc.platformFeeName ? `${pc.platformFeeName} (${pc.platformFeeSats} sats)` : '0 平台费 (绕前端科学家)',
      splitCount: pc.splitCount,
      commitFeeRate: parentFeeRate,
      commitFeeSats: Number(parentCommitTx.fee ?? 0),
      revealedCount: 0,
      trackedOutputsCount: pc.p2tr.length,
      sampleRevealTxids: [],
      firstRevealSummary: null,
      firstRevealImageBase64: null,
    };
  } else if (inscriptions.length === 0 && commitPattern.isCommitCandidate) {
    const sampleRevealTxids = [];
    let revealedCount = 0;
    if (Array.isArray(outspends)) {
      for (const o of commitPattern.p2tr) {
        const sp = outspends[o.vout];
        if (sp?.spent && sp.txid) {
          revealedCount++;
          if (sampleRevealTxids.length < 5) sampleRevealTxids.push(sp.txid);
        }
      }
    }
    let firstRevealSummary = null, firstRevealImageBase64 = null;
    if (firstChildRevealTx) {
      const childIns = decodeInscriptions(firstChildRevealTx);
      if (childIns.length) {
        const ci = childIns[0];
        firstRevealSummary = ci.jsonProtocol
          ? `${ci.jsonProtocol} ${ci.jsonOp ?? ''} ${ci.jsonTick ?? ''} ${ci.jsonAmt ? `(${ci.jsonAmt})` : ''}`.trim()
          : `${ci.contentTypeShort}${ci.pngSize ? ` (${ci.pngSize})` : ''}${ci.textPreview ? ` · ${ci.textPreview.slice(0, 60)}` : ''}`;
        firstRevealImageBase64 = ci.imageBase64;
      }
    }
    lineage = {
      role: 'commit',
      parentTxid: null,
      funderAddress: actor,
      zeroPlatformFee: !commitPattern.platformFeeName,
      platformFeeLabel: commitPattern.platformFeeName ? `${commitPattern.platformFeeName} (${commitPattern.platformFeeSats} sats)` : '0 平台费 (绕前端科学家)',
      splitCount: commitPattern.splitCount,
      commitFeeRate: feeRateSatVb,
      commitFeeSats: feeSats,
      revealedCount,
      trackedOutputsCount: commitPattern.p2tr.length,
      sampleRevealTxids,
      firstRevealSummary,
      firstRevealImageBase64,
    };
  }

  // Build Headline, Protocol, and Tags
  const tags = [];
  let protocol = 'Bitcoin';
  let headline = 'BTC 链上交易';

  if (alkanesSteps.length) {
    protocol = outputs.some(o => o.address === 'bc1p5lushqjk7kxpqa87ppwn0dealucyqa6t40ppdkhpqm3grcpqvw9s3wdsx7') ? 'alkanes.fun' : 'Alkanes';
    const summaries = alkanesSteps.map(s => s.summary).filter(Boolean);
    headline = summaries.join(' → ');
    tags.push('Alkanes Protostone');
    if (alkanesSteps.some(s => s.action === 'wrap')) tags.push('frBTC Wrap');
    if (alkanesSteps.some(s => s.action?.startsWith('swap'))) tags.push('AMM Swap');
  } else if (runestone) {
    protocol = runestone.etching ? 'Runes Etch' : 'Runes';
    if (runestone.etching) {
      headline = `部署新符文 ${runestone.etching.name}${runestone.etching.symbol ? ` ${runestone.etching.symbol}` : ''}`;
      tags.push('Runes Etch', runestone.etching.terms ? '开放铸造' : '无公开铸造');
    } else if (runestone.mint) {
      const m = runestone.mint;
      headline = `Mint ${m.defaultAmount ? `${m.defaultAmount} ` : ''}${m.symbol ? `${m.symbol} ` : ''}${m.name} (${m.id})`;
      tags.push('Runes Mint', m.id);
    } else if (runestone.edicts.length) {
      const e = runestone.edicts[0];
      headline = `Runes 转账 ${e.symbol ? `${e.symbol} ` : ''}${e.name} (${e.id}) ×${e.amount}`;
      tags.push('Runes Edict', e.id);
    }
  } else if (inscriptions.length) {
    const ins = inscriptions[0];
    const nonOpret = (tx?.vout ?? []).filter(v => v.scriptpubkey_type !== 'op_return');
    const postage = nonOpret.length ? Math.min(...nonOpret.map(v => Number(v.value ?? 0))) : 0;
    const count = Math.max(1, nonOpret.filter(v => v.value >= 330 && v.value <= 10_000).length || nonOpret.length);
    if (ins.jsonProtocol) {
      protocol = ins.jsonProtocol;
      headline = `${ins.jsonProtocol} ${ins.jsonOp ?? 'inscribe'} ${ins.jsonTick ?? ''}${ins.jsonAmt ? ` (${ins.jsonAmt})` : ''}`.trim();
      tags.push(ins.jsonProtocol);
    } else {
      protocol = 'Ordinals';
      headline = `Ordinals 铭刻 · ${ins.contentTypeShort}${ins.pngSize ? ` (${ins.pngSize})` : ''}${count > 1 ? ` ×${count} 连发` : ''}`;
      tags.push('Ordinals', ins.contentTypeShort);
    }
    if (count > 1) tags.push(`批量 ×${count}`);
    if (postage) tags.push(`${postage} 邮资`);
    if (lineage?.zeroPlatformFee === true) tags.push('0 平台费科学家');
    else if (lineage?.zeroPlatformFee === false) tags.push('Ord Dropz 正价');
    if (lineage?.splitCount >= 5) tags.push(`Split 1拆${lineage.splitCount}`);
  } else if (opReturns.length && opReturns[0].protocol !== 'OP_RETURN') {
    protocol = opReturns[0].protocol;
    headline = opReturns[0].summary;
    tags.push(protocol);
  } else if (witnessInfo.deepScript) {
    protocol = 'Taproot Deep Script';
    headline = `Taproot 深度脚本交互 (${witnessInfo.maxStackItems} 项 witness · 脚本 ${witnessInfo.leafScriptBytes} B)`;
    tags.push('Taproot Deep Script', `${witnessInfo.maxStackItems} witness`);
  } else if (transferredAssets.length) {
    const first = transferredAssets[0];
    const isPsbt = inputAddrs.size >= 2;
    const kindPrefix = isPsbt ? 'PSBT 市场成交（非 Mint）' : '已铭刻资产转移/交付（非 Mint）';
    if (first.assetType === 'ordinals' && first.inscription) {
      const ins = first.inscription;
      protocol = isPsbt ? 'BTC PSBT Market' : (ins.jsonProtocol || 'Ordinals 转移');
      const desc = ins.jsonProtocol
        ? `${ins.jsonProtocol} ${ins.jsonOp ?? ''} ${ins.jsonTick ?? ''}${ins.jsonAmt ? ` (${ins.jsonAmt})` : ''}`.trim()
        : `${ins.contentTypeShort}${ins.pngSize ? ` (${ins.pngSize})` : ''}${ins.textPreview ? ` · ${ins.textPreview.slice(0, 48)}` : ''}`;
      headline = `${kindPrefix} · ${desc}`;
      tags.push('非 Mint', `溯源 ${first.hops} 跳`, ins.jsonProtocol || ins.contentTypeShort);
      if (isPsbt) tags.push('PSBT');
    } else {
      protocol = first.assetType === 'alkanes' ? 'Alkanes 转移' : first.assetType === 'runes' ? 'Runes 转移' : 'BTC 资产转移';
      headline = `${kindPrefix} · ${first.summary}`;
      tags.push('非 Mint', `溯源 ${first.hops} 跳`);
    }
  } else if (lineage?.role === 'commit') {
    protocol = lineage.zeroPlatformFee ? 'Ordinals Scientist Commit' : 'Ord Dropz Commit';
    headline = lineage.splitCount >= 5
      ? `批量打新 Split Commit (1 拆 ${lineage.splitCount} · ${lineage.zeroPlatformFee ? '0平台费科学家' : '正价前端'})`
      : `铸造 Commit (${formatSatsBtc(commitPattern.largestP2tr)} BTC · ${lineage.zeroPlatformFee ? '0平台费' : 'Ord Dropz 正价'})`;
    tags.push(lineage.zeroPlatformFee ? '0 平台费科学家' : 'Ord Dropz 正价');
    if (lineage.splitCount >= 5) tags.push(`Split 1拆${lineage.splitCount}`);
  } else if (inputAddrs.size >= 2) {
    protocol = 'BTC PSBT Market';
    headline = netSats < 0n ? `PSBT 二级市场买入 (净支出 ${formatSatsBtc(-netSats)} BTC)` : `PSBT 二级市场卖出 (实收 ${formatSatsBtc(netSats)} BTC)`;
    tags.push('PSBT');
  }
  if (feeRateSatVb != null) tags.push(`${feeRateSatVb} sat/vB`);
  if (rbfEnabled && !confirmed) tags.push('RBF 可加速');

  // Wallet summary with optional live balance
  let balanceSats = null, txCount = null, mempoolTxCount = null;
  if (walletStats?.chain_stats) {
    const cs = walletStats.chain_stats, ms = walletStats.mempool_stats ?? {};
    balanceSats = Number((cs.funded_txo_sum ?? 0) - (cs.spent_txo_sum ?? 0) + (ms.funded_txo_sum ?? 0) - (ms.spent_txo_sum ?? 0));
    txCount = Number(cs.tx_count ?? 0);
    mempoolTxCount = Number(ms.tx_count ?? 0);
  }

  return {
    txid: tx.txid,
    protocol,
    headline,
    tags,
    confirmed,
    blockHeight,
    blockTime,
    confirmations,
    size: Number(tx?.size ?? 0),
    vsize,
    weight,
    feeSats,
    feeBtc: formatSatsBtc(feeSats),
    feeRateSatVb,
    rbfEnabled,
    alkanesSteps,
    runestone,
    inscriptions,
    transferredAssets,
    opReturns,
    witnessInfo,
    lineage,
    totalInputs: (tx?.vin ?? []).length,
    totalOutputs: (tx?.vout ?? []).length,
    inputs,
    outputs,
    walletSummary: {
      address: actor,
      netSats: netSats.toString(),
      netBtc: formatSatsBtc(netSats),
      balanceSats,
      balanceBtc: balanceSats != null ? formatSatsBtc(balanceSats) : null,
      txCount,
      mempoolTxCount,
    },
    sourceMirror,
  };
}

export class BtcRuntime {
  constructor({ mirrors = DEFAULT_ESPLORA_MIRRORS, fetchFn = fetch } = {}) {
    this.mirrors = mirrors.map(u => u.replace(/\/+$/, ''));
    this.fetchFn = fetchFn;
  }

  async fetchEsplora(path, { expectText = false, timeoutMs = 6000 } = {}) {
    let lastError = new Error('All BTC Esplora mirrors failed');
    for (const base of this.mirrors) {
      try {
        const res = await this.fetchFn(`${base}${path}`, {
          headers: { accept: expectText ? 'text/plain' : 'application/json', 'user-agent': 'AlertMac-BtcInspector/1.0' },
          signal: AbortSignal.timeout(timeoutMs),
        });
        if (!res.ok) {
          if (res.status === 404) continue;
          lastError = new Error(`HTTP ${res.status} from ${base}`);
          continue;
        }
        const data = expectText ? (await res.text()).trim() : await res.json();
        return { data, mirror: new URL(base).hostname };
      } catch (err) {
        lastError = err;
      }
    }
    throw lastError;
  }

  async inspect({ txHash = '', wallet = '' } = {}) {
    const cleanTx = String(txHash ?? '').trim().toLowerCase();
    if (!/^[0-9a-f]{64}$/.test(cleanTx)) {
      throw Object.assign(new Error('Invalid Bitcoin transaction hash'), { code: 'INVALID_BTC_TX' });
    }
    const [{ data: tx, mirror }, tipRes] = await Promise.all([
      this.fetchEsplora(`/tx/${cleanTx}`, { timeoutMs: 8000 }),
      this.fetchEsplora('/blocks/tip/height', { expectText: true, timeoutMs: 4000 }).catch(() => null),
    ]);
    const tipHeight = tipRes && /^\d+$/.test(tipRes.data) ? Number(tipRes.data) : null;

    // Decide follow-up local multi-hop lookups (all in parallel, zero server load!)
    const inscriptions = decodeInscriptions(tx);
    const commitPattern = detectCommitPattern(tx);
    const focusWallet = normAddr(wallet) || normAddr(tx?.vin?.[0]?.prevout?.scriptpubkey_address);

    const parentPromise = inscriptions.length > 0 && tx?.vin?.[0]?.txid
      ? this.fetchEsplora(`/tx/${tx.vin[0].txid}`, { timeoutMs: 6000 }).then(r => r.data).catch(() => null)
      : Promise.resolve(null);

    const outspendsPromise = inscriptions.length === 0 && commitPattern.isCommitCandidate
      ? this.fetchEsplora(`/tx/${cleanTx}/outspends`, { timeoutMs: 6000 }).then(r => r.data).catch(() => null)
      : Promise.resolve(null);

    const walletPromise = focusWallet
      ? this.fetchEsplora(`/address/${focusWallet}`, { timeoutMs: 5000 }).then(r => r.data).catch(() => null)
      : Promise.resolve(null);

    // If no inline inscription/runes/alkanes, trace spent dust/postage UTXOs backward via Ordinal Theory FIFO (up to 8 hops)
    // to recover the exact transferred inscription image/text & prove whether this tx is a Mint or transfer/sale!
    const rawOpret = (tx?.vout ?? []).find(v => v?.scriptpubkey_type === 'op_return' || v?.scriptpubkey?.startsWith('6a'))?.scriptpubkey ?? '';
    const hasInlineAsset = inscriptions.length > 0 || rawOpret.toLowerCase().startsWith('6a5d');
    const transferredPromise = !hasInlineAsset
      ? this.traceTransferredAssets(tx, { maxHops: 8 })
      : Promise.resolve([]);

    const [parentCommitTx, outspends, walletStats, transferredAssets] = await Promise.all([
      parentPromise, outspendsPromise, walletPromise, transferredPromise,
    ]);

    // If Commit already has a Reveal output spent, fetch the first Reveal tx so we preview the actual inscription!
    let firstChildRevealTx = null;
    if (Array.isArray(outspends) && commitPattern.p2tr.length) {
      const firstSpend = commitPattern.p2tr.map(o => outspends[o.vout]).find(sp => sp?.spent && sp.txid);
      if (firstSpend?.txid) {
        firstChildRevealTx = await this.fetchEsplora(`/tx/${firstSpend.txid}`, { timeoutMs: 6000 }).then(r => r.data).catch(() => null);
      }
    }

    return inspectBtcTxData(tx, {
      focusWallet,
      tipHeight,
      parentCommitTx,
      outspends,
      firstChildRevealTx,
      transferredAssets,
      walletStats,
      sourceMirror: mirror,
    });
  }

  /**
   * Ordinal Theory FIFO backward sat-offset tracer (pure Esplora, zero paid indexers).
   * Traces spent dust/postage UTXOs (330..10,000 sats) up to maxHops back to their Reveal tx,
   * matching exact envelope pointer offsets in multi-inscription batches!
   */
  async traceTransferredAssets(tx, { maxHops = 8 } = {}) {
    const vins = tx?.vin ?? [];
    const vouts = tx?.vout ?? [];
    const candidates = [];
    let cumIn = 0;
    for (let vi = 0; vi < vins.length && candidates.length < 2; vi++) {
      const v = vins[vi];
      const val = Number(v?.prevout?.value ?? 0);
      const stype = v?.prevout?.scriptpubkey_type ?? '';
      if (v?.txid && val >= 330 && val <= 10_000 && ['v1_p2tr', 'v0_p2wsh', 'v0_p2wpkh'].includes(stype)) {
        // Find which output in current tx receives sat at offset cumIn via FIFO
        let outCum = 0, outIdx = -1;
        for (let oi = 0; oi < vouts.length; oi++) {
          const ov = Number(vouts[oi]?.value ?? 0);
          if (cumIn >= outCum && cumIn < outCum + ov) { outIdx = oi; break; }
          outCum += ov;
        }
        candidates.push({
          startTxid: v.txid,
          startVout: Number(v.vout ?? 0),
          currentVout: outIdx >= 0 ? outIdx : 0,
          recipient: normAddr(vouts[outIdx >= 0 ? outIdx : 0]?.scriptpubkey_address),
          sats: Number(vouts[outIdx >= 0 ? outIdx : 0]?.value ?? val),
        });
      }
      cumIn += val;
    }
    if (!candidates.length) return [];

    const results = [];
    const seenOrigin = new Set();
    for (const cand of candidates) {
      let curTxid = cand.startTxid;
      let curVout = cand.startVout;
      let satOffset = 0;
      const visited = new Set([tx.txid]);

      for (let hop = 1; hop <= maxHops; hop++) {
        if (!curTxid || visited.has(curTxid)) break;
        visited.add(curTxid);
        const anc = await this.fetchEsplora(`/tx/${curTxid}`, { timeoutMs: 5500 }).then(r => r.data).catch(() => null);
        if (!anc || !Array.isArray(anc.vout) || !Array.isArray(anc.vin)) break;

        let outOffset = satOffset;
        for (let oi = 0; oi < curVout && oi < anc.vout.length; oi++) {
          outOffset += Number(anc.vout[oi]?.value ?? 0);
        }

        // 1. Check if ancestor tx is an Ordinals Reveal!
        const ancIns = decodeInscriptions(anc);
        if (ancIns.length > 0) {
          let matched = ancIns.find((ins, idx) => (ins.pointer ?? (idx === 0 ? 0 : null)) === outOffset);
          if (!matched && ancIns.length === 1) matched = ancIns[0];
          if (!matched) matched = ancIns[Math.min(curVout, ancIns.length - 1)] ?? ancIns[0];
          const inscriptionId = `${anc.txid}i${matched.index}`;
          if (!seenOrigin.has(inscriptionId)) {
            seenOrigin.add(inscriptionId);
            const desc = matched.jsonProtocol
              ? `${matched.jsonProtocol} ${matched.jsonOp ?? ''} ${matched.jsonTick ?? ''}${matched.jsonAmt ? ` (${matched.jsonAmt})` : ''}`.trim()
              : `${matched.contentTypeShort}${matched.pngSize ? ` (${matched.pngSize})` : ''}${matched.textPreview ? ` · ${matched.textPreview.slice(0, 60)}` : ''}`;
            results.push({
              assetType: 'ordinals',
              inscriptionId,
              originTxid: anc.txid,
              originBlockHeight: anc.status?.confirmed ? (anc.status.block_height ?? null) : null,
              hops: hop,
              voutIndex: cand.currentVout,
              recipient: cand.recipient,
              sats: cand.sats,
              summary: desc,
              inscription: matched,
            });
          }
          break;
        }

        // 2. Check if hop 1..2 ancestor carried Alkanes / Runes OP_RETURN
        if (hop <= 2) {
          const ancOpret = anc.vout.find(o => o?.scriptpubkey_type === 'op_return' || o?.scriptpubkey?.startsWith('6a'))?.scriptpubkey ?? '';
          if (ancOpret.toLowerCase().startsWith('6a5d')) {
            const aSteps = ancOpret.toLowerCase().includes('ff7f') ? decodeProtostones(ancOpret) : [];
            if (aSteps.length) {
              results.push({
                assetType: 'alkanes',
                inscriptionId: null,
                originTxid: anc.txid,
                originBlockHeight: anc.status?.confirmed ? (anc.status.block_height ?? null) : null,
                hops: hop,
                voutIndex: cand.currentVout,
                recipient: cand.recipient,
                sats: cand.sats,
                summary: aSteps.map(s => s.summary).filter(Boolean).join(' → ') || 'Alkanes 资产',
                inscription: null,
              });
              break;
            }
            const rs = decodeRunestone(ancOpret);
            if (rs && !rs.cenotaph) {
              const rsDesc = rs.mint ? `Mint ${rs.mint.name} (${rs.mint.id})`
                : rs.etching ? `Etch ${rs.etching.name}`
                : rs.edicts?.length ? `Runes ${rs.edicts[0].name} (${rs.edicts[0].id}) ×${rs.edicts[0].amount}`
                : 'Runes 资产';
              results.push({
                assetType: 'runes',
                inscriptionId: null,
                originTxid: anc.txid,
                originBlockHeight: anc.status?.confirmed ? (anc.status.block_height ?? null) : null,
                hops: hop,
                voutIndex: cand.currentVout,
                recipient: cand.recipient,
                sats: cand.sats,
                summary: rsDesc,
                inscription: null,
              });
              break;
            }
          }
        }

        // 3. Step backward via Ordinal Theory FIFO input mapping
        let inCum = 0, stepped = false;
        for (const pv of anc.vin) {
          const pval = Number(pv?.prevout?.value ?? 0);
          if (outOffset >= inCum && outOffset < inCum + pval) {
            satOffset = outOffset - inCum;
            curTxid = pv.txid;
            curVout = Number(pv.vout ?? 0);
            stepped = true;
            break;
          }
          inCum += pval;
        }
        if (!stepped) break;
      }
    }
    return results;
  }
}
