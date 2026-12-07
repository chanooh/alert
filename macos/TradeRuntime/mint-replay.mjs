import { Interface, getAddress, keccak256 } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { formatUnitsExact } from './units.mjs';
import { resolveMethodSignature } from './signature-catalog.mjs';

const errorIface = new Interface(['function Error(string)', 'function Panic(uint256)']);
const hex = v => `0x${BigInt(v).toString(16)}`;
const ceilMul = (v, bps) => (BigInt(v) * BigInt(bps) + 9999n) / 10000n;
const PROOF_NAME_RE = /proof|merkle|sig|signature|voucher|permit|deadline|salt|auth/i;

function decodeRevertReason(error) {
  const candidates = [error?.data, error?.error?.data, error?.info?.error?.data, error?.message];
  for (const raw of candidates) {
    if (typeof raw !== 'string') continue;
    const match = raw.match(/0x[0-9a-fA-F]{8,}/);
    if (!match) continue;
    const data = match[0];
    if (data.startsWith('0x08c379a0') && data.length >= 138) {
      try { return String(errorIface.decodeFunctionData('Error', data)[0]); } catch {}
    }
    if (data.startsWith('0x4e487b71') && data.length >= 74) {
      try { return `Panic(0x${BigInt(errorIface.decodeFunctionData('Panic', data)[0]).toString(16)})`; } catch {}
    }
    if (data.length === 10) return `自定义错误 ${data.toLowerCase()}`;
  }
  const msg = typeof error?.message === 'string' ? error.message.trim() : '';
  return msg ? msg.slice(0, 140) : 'eth_call 模拟回滚';
}

function isSimpleStaticWord(wordHex) {
  const v = BigInt(`0x${wordHex}`);
  if (v <= 0xffffffffffffffffn) return true; // small uint / bool / id / quantity
  if (/^0{24}[0-9a-f]{40}$/i.test(wordHex) && v > 0xffffn) return true; // padded 20-byte address
  return false;
}

export function inspectMintCalldata(input, { sourceFrom = '', monitoredWallet = '', myAddress = '', to = '', resolvedMethod = null } = {}) {
  if (typeof input !== 'string' || !/^0x(?:[0-9a-fA-F]{2})+$/.test(input) || input.length < 10) {
    return { replayable: false, mode: 'invalid', replayData: '', replacedWalletCount: 0, reason: '交易无有效 calldata' };
  }
  const selector = input.slice(0, 10).toLowerCase();
  const body = input.slice(10).toLowerCase();
  const sourceSet = new Set([sourceFrom, monitoredWallet].filter(a => /^0x[0-9a-fA-F]{40}$/.test(a)).map(a => a.toLowerCase()));
  const allowedStaticAddrs = new Set([
    '0x0000000000000000000000000000000000000000',
    ...(to && /^0x[0-9a-fA-F]{40}$/.test(to) ? [to.toLowerCase()] : []),
    ...(myAddress && /^0x[0-9a-fA-F]{40}$/.test(myAddress) ? [myAddress.toLowerCase()] : [])
  ]);
  const myWord = /^0x[0-9a-fA-F]{40}$/.test(myAddress) ? myAddress.toLowerCase().slice(2).padStart(64, '0') : null;

  // Check decoded ABI for Merkle proofs / signatures / dynamic bytes
  if (resolvedMethod?.args?.length) {
    for (const arg of resolvedMethod.args) {
      const t = String(arg.type || '').toLowerCase();
      const n = String(arg.name || '');
      const hasNonEmptyBytes = t.includes('bytes') && !/^bytes(1|2|4|8|16)$/.test(t) && arg.value !== '0x' && arg.value !== '0x' + '0'.repeat(64);
      const isProofArray = t.includes('[]') && (t.includes('bytes') || PROOF_NAME_RE.test(n));
      const isProofNamed = PROOF_NAME_RE.test(n) && arg.value !== '0' && arg.value !== '0x' && arg.value !== '0x' + '0'.repeat(64);
      if (isProofArray || hasNonEmptyBytes || isProofNamed) {
        return {
          replayable: false,
          mode: 'proof-blocked',
          replayData: '',
          replacedWalletCount: 0,
          reason: `参数 ${n || t} 含默克尔证明/链下签名，不支持直接构造跟打`
        };
      }
    }
  }

  // Case 1: Zero-arg call (mint(), reserve(), freeMint(), claim(), etc.)
  if (body.length === 0) {
    return { replayable: true, mode: 'zero-arg', replayData: selector, replacedWalletCount: 0, reason: '' };
  }

  // Case 2: Static 32-byte word arguments (1..4 words)
  if (body.length % 64 !== 0 || body.length > 64 * 4) {
    return {
      replayable: false,
      mode: 'complex-calldata',
      replayData: '',
      replacedWalletCount: 0,
      reason: 'Calldata 过长或含动态编码结构（疑似白单/签名/复合路由），暂不支持直接构造'
    };
  }

  const words = [];
  for (let i = 0; i < body.length; i += 64) words.push(body.slice(i, i + 64));

  // If ABI is unknown, guard against unrecognized 32-byte hashes/signatures or dynamic arrays (e.g. address[] disperse)
  const allStaticDecoded = Boolean(resolvedMethod?.args?.length) &&
    resolvedMethod.args.every(a => /^(uint\d*|int\d*|address|bool)$/.test(String(a.type || '')));
  if (!allStaticDecoded) {
    for (let i = 0; i <= words.length - 3; i += 1) {
      const off = BigInt(`0x${words[i]}`);
      if (off >= BigInt((i + 1) * 32) && off % 32n === 0n) {
        const offIdx = Number(off / 32n);
        if (offIdx > i && offIdx <= words.length - 2) {
          const arrLen = BigInt(`0x${words[offIdx]}`);
          if (arrLen >= 1n && BigInt(offIdx + 1) + arrLen === BigInt(words.length)) {
            return { replayable: false, mode: 'dynamic-array', replayData: '', replacedWalletCount: 0, reason: '检测到动态数组参数（疑似批量转账/白单数组），不支持直接构造跟打' };
          }
        }
      }
    }
    if (!words.every(isSimpleStaticWord)) {
      return {
        replayable: false,
        mode: 'proof-blocked',
        replayData: '',
        replacedWalletCount: 0,
        reason: '参数含 32 字节哈希/签名等非常量字段，不支持直接构造'
      };
    }
  }

  let replacedWalletCount = 0;
  const outWords = [];
  for (const word of words) {
    if (/^0{24}[0-9a-f]{40}$/.test(word) && BigInt(`0x${word}`) > 0xffffn) {
      const addr = `0x${word.slice(24)}`;
      if (sourceSet.has(addr)) {
        if (myWord) {
          replacedWalletCount += 1;
          outWords.push(myWord);
        } else {
          outWords.push(word);
        }
        continue;
      }
      if (!allowedStaticAddrs.has(addr)) {
        return {
          replayable: false,
          mode: 'third-party-address',
          replayData: '',
          replacedWalletCount: 0,
          reason: `参数含第三方地址 ${addr.slice(0, 6)}…${addr.slice(-4)}（疑似转账/归集而非公开 Mint），已拦截防止误发给他人`
        };
      }
    }
    outWords.push(word);
  }

  return {
    replayable: true,
    mode: replacedWalletCount > 0 ? 'wallet-rewritten' : 'static-replay',
    replayData: selector + outWords.join(''),
    replacedWalletCount,
    reason: ''
  };
}

export async function analyzeSimpleMint(pool, {
  chainId,
  txHash,
  wallet = '',
  myAddress = '',
  nativeDecimals = 18,
  nativeSymbol = 'ETH',
  readTokenMeta = null,
  allowRemoteSignature = true,
  fetchImpl = globalThis.fetch
}) {
  if (!/^0x[0-9a-fA-F]{64}$/.test(txHash ?? '')) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid transaction hash');
  const [tx, receipt] = await Promise.all([
    pool.call('eth_getTransactionByHash', [txHash]),
    pool.call('eth_getTransactionReceipt', [txHash])
  ]);
  if (!tx || !receipt) throw new RuntimeError('SOURCE_NOT_FOUND', '原交易或回执暂不可用');
  if (!tx.to) throw new RuntimeError('UNSUPPORTED_SOURCE', '合约部署交易不支持 Mint 复放');

  const to = getAddress(tx.to).toLowerCase();
  const sourceFrom = tx.from ? getAddress(tx.from).toLowerCase() : '';
  const monitoredWallet = wallet && /^0x[0-9a-fA-F]{40}$/.test(wallet) ? getAddress(wallet).toLowerCase() : sourceFrom;
  const input = (tx.input ?? tx.data ?? '0x').toLowerCase();
  const selector = input.length >= 10 ? input.slice(0, 10) : '';
  const valueWei = BigInt(tx.value ?? 0);
  const valueFormatted = formatUnitsExact(valueWei, nativeDecimals);

  const [code, resolvedMethod, meta, myNativeRaw] = await Promise.all([
    pool.call('eth_getCode', [to, 'latest']).catch(() => '0x'),
    resolveMethodSignature(input, { allowRemote: allowRemoteSignature, fetchImpl }),
    readTokenMeta ? readTokenMeta(pool, chainId, to).catch(() => null) : Promise.resolve(null),
    myAddress ? pool.call('eth_getBalance', [myAddress, 'pending']).catch(() => null) : Promise.resolve(null)
  ]);

  if (!code || code === '0x') {
    throw new RuntimeError('UNSUPPORTED_SOURCE', '目标地址不是合约');
  }

  // Verify the source tx actually looks like a Mint / Claim / Reserve (not a generic disperse/transfer contract!)
  const TRANSFER_TOPIC = '0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef';
  const ERC1155_SINGLE = '0xc3d58168c5ae7397731d063d5bbf3d657854427343f4c083240f7aacaa2d0f62';
  const ERC1155_BATCH = '0x4a39dc06d4c0dbc64b70af90fd698a233a518aa5d07e595d983b8c0526c8f7fb';
  const ZERO_TOPIC = '0x0000000000000000000000000000000000000000000000000000000000000000';
  const hasMintLog = (receipt.logs ?? []).some(l => {
    const t0 = l.topics?.[0]?.toLowerCase();
    if (t0 === TRANSFER_TOPIC && (l.topics?.length === 3 || l.topics?.length === 4) && l.topics?.[1]?.toLowerCase() === ZERO_TOPIC) return true;
    if ((t0 === ERC1155_SINGLE || t0 === ERC1155_BATCH) && l.topics?.[2]?.toLowerCase() === ZERO_TOPIC) return true;
    return false;
  });
  const hasMintFn = /^(mint|publicMint|freeMint|safeMint|batchMint|mintBatch|mintTo|mintNFT|mintPublic|mintTokens|mintMany|mintWithETH|reserve|reserveMint|claim|claimNFT|claimMint|contribute|purchase)\(/i.test(resolvedMethod?.signature ?? '');

  let inspection = inspectMintCalldata(input, {
    sourceFrom,
    monitoredWallet,
    myAddress,
    to,
    resolvedMethod
  });
  if (inspection.replayable && !hasMintLog && !hasMintFn) {
    inspection = {
      replayable: false,
      mode: 'non-mint',
      replayData: '',
      replacedWalletCount: 0,
      reason: '原交易无 Mint/Claim 日志且未匹配 Mint 方法（可能是转账/分发/自定义交互），不提供 Mint 跟打'
    };
  }

  let simOk = false;
  let simError = '';
  let estimatedGas = null;
  if (inspection.replayable && myAddress) {
    const callObj = { from: myAddress, to, data: inspection.replayData, value: hex(valueWei) };
    try {
      await pool.call('eth_call', [callObj, 'latest']);
      simOk = true;
      try {
        const est = BigInt(await pool.call('eth_estimateGas', [callObj]));
        estimatedGas = est.toString();
      } catch {}
    } catch (err) {
      simOk = false;
      simError = decodeRevertReason(err);
    }
  } else if (inspection.replayable && !myAddress) {
    simError = '未加载主钱包，跳过模拟';
  }

  return {
    chainId,
    txHash: txHash.toLowerCase(),
    to,
    selector,
    methodSignature: resolvedMethod?.signature ?? '',
    methodArgsSummary: resolvedMethod?.argsSummary ?? '',
    tokenSymbol: meta?.symbol ?? '',
    tokenName: meta?.name ?? '',
    valueWei: valueWei.toString(),
    valueFormatted,
    nativeSymbol,
    replayable: inspection.replayable,
    mode: inspection.mode,
    replayData: inspection.replayData,
    replacedWalletCount: inspection.replacedWalletCount,
    simOk,
    simError,
    estimatedGas,
    myAddress: myAddress || '',
    myNativeBalance: myNativeRaw != null ? formatUnitsExact(BigInt(myNativeRaw), nativeDecimals) : null,
    reason: inspection.reason
  };
}

export async function executeSimpleMint(pool, {
  chainId,
  plan,
  count = 1,
  gasMultiplierBps = 13000,
  signer,
  address,
  nonces,
  journal,
  feesFn
}) {
  if (!signer || !address) throw new RuntimeError('NOT_INITIALIZED', '主钱包未加载，请先检查 WalletVault 配置');
  if (!plan?.replayable || !plan?.to || !plan?.replayData) {
    throw new RuntimeError('NOT_EXECUTABLE', plan?.reason || '当前 Mint 不支持直接构造');
  }
  const n = Number(count);
  if (!Number.isInteger(n) || n < 1 || n > 20) {
    throw new RuntimeError('INVALID_ARGUMENT', '连打次数必须在 1 到 20 之间');
  }

  const valueWei = BigInt(plan.valueWei ?? '0');
  const [pendingHex, fees] = await Promise.all([
    pool.call('eth_getTransactionCount', [address, 'pending']),
    feesFn(pool, gasMultiplierBps)
  ]);
  const baseNonce = Math.max(Number(BigInt(pendingHex)), nonces.get(chainId) ?? 0);

  // Estimate gas once; if eth_estimateGas fails (e.g. user force-sends despite sim warning), use safe fallback
  let gasLimit;
  try {
    const est = BigInt(await pool.call('eth_estimateGas', [{
      from: address,
      to: plan.to,
      data: plan.replayData,
      value: hex(valueWei)
    }]));
    gasLimit = ceilMul(est, 12500);
    if (gasLimit < 120000n) gasLimit = 120000n;
  } catch {
    gasLimit = plan.estimatedGas ? ceilMul(BigInt(plan.estimatedGas), 13000) : 350000n;
  }

  const prepared = [];
  for (let i = 0; i < n; i += 1) {
    const nonce = baseNonce + i;
    const raw = await signer.signTransaction({
      chainId,
      nonce,
      to: plan.to,
      data: plan.replayData,
      value: valueWei,
      gas: gasLimit,
      ...fees
    });
    const txHash = keccak256(raw);
    prepared.push({ index: i + 1, nonce, raw, txHash });
    journal?.add({
      intentId: `mint-${Date.now()}-${i + 1}`,
      chainId,
      nonce,
      txHash,
      status: 'signed',
      kind: 'mint',
      wallet: address,
      token: plan.to,
      amount: `${plan.valueFormatted} ${plan.nativeSymbol}`,
      payment: { kind: 'native', token: null, decimals: 18 },
      entry: plan.to,
      sourceTxHash: plan.txHash,
      route: 'mint-replay',
      tx: { to: plan.to, data: plan.replayData, value: hex(valueWei), gas: hex(gasLimit) },
      createdAt: new Date().toISOString()
    });
  }

  nonces.set(chainId, baseNonce + n);

  const results = await Promise.all(prepared.map(async item => {
    try {
      const returned = await pool.broadcast(item.raw);
      const finalHash = typeof returned === 'string' && /^0x[0-9a-fA-F]{64}$/.test(returned) ? returned : item.txHash;
      journal?.update(item.txHash, { status: 'pending' });
      return { index: item.index, nonce: item.nonce, txHash: finalHash, status: 'pending', error: '' };
    } catch (err) {
      journal?.update(item.txHash, { status: 'broadcast_unknown' });
      return {
        index: item.index,
        nonce: item.nonce,
        txHash: item.txHash,
        status: 'failed',
        error: decodeRevertReason(err)
      };
    }
  }));

  return {
    chainId,
    to: plan.to,
    count: n,
    valueFormatted: plan.valueFormatted,
    nativeSymbol: plan.nativeSymbol,
    results
  };
}
