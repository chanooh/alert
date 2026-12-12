import { randomUUID } from 'node:crypto';
import { homedir } from 'node:os';
import { existsSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { Interface, getAddress, keccak256, id } from 'ethers';
import { parseUnitsExact, formatUnitsExact, minimumAfterSlippage } from './units.mjs';
import { RpcPool, RuntimeError } from './rpc.mjs';
import { analyzeTransaction, buildBuy, buildSell } from './analyze.mjs';
import { Journal } from './journal.mjs';
import { OuterDexClient, NATIVE } from './outer.mjs';
import { fourBuy, fourSell } from './fourclassic.mjs';
import { flapSwap } from './flap.mjs';
import { NativeDexClient } from './native-dex.mjs';
import { AutoDexClient } from './auto-dex.mjs';
import { KyberClient } from './kyber.mjs';
import { EvmWalletHoldings, mergeWalletHoldings } from './wallet-holdings.mjs';
import { valuedHolding } from './portfolio-prices.mjs';
import { decodeCatalog, resolveMethodSignature } from './signature-catalog.mjs';
import { analyzeSimpleMint, executeSimpleMint } from './mint-replay.mjs';

const erc20 = new Interface(['function balanceOf(address) view returns (uint256)', 'function decimals() view returns (uint8)', 'function symbol() view returns (string)', 'function name() view returns (string)', 'function allowance(address,address) view returns (uint256)', 'function approve(address,uint256) returns (bool)']);
const withdrawalTopic = id('Withdrawal(address,uint256)').toLowerCase();
const SWAP_TOPICS = new Set([
  'Swap(address,uint256,uint256,uint256,uint256,address)',
  'Swap(address,address,int256,int256,uint160,uint128,int24)',
  'Swap(address,address,int256,int256,uint160,uint128,int24,uint128,uint128)',
  'Swap(bytes32,address,int128,int128,uint160,uint128,int24,uint24)',
].map(s => id(s).toLowerCase()));
const digestEventsIface = new Interface([
  'event OrderRecord(address fromToken,address toToken,address sender,uint256 fromAmount,uint256 returnAmount)',
  'event Swap(bytes32 indexed id,address indexed sender,int128 amount0,int128 amount1,uint160 sqrtPriceX96,uint128 liquidity,int24 tick,uint24 fee)',
  'event TokenPurchase(address token,address account,uint256 price,uint256 amount,uint256 cost,uint256 fee,uint256 offers,uint256 funds)',
  'event TokenBought(uint256 ts,address token,address buyer,uint256 amount,uint256 cost,uint256 fee,uint256 postPrice)',
]);
const orderRecordTopic = id('OrderRecord(address,address,address,uint256,uint256)').toLowerCase();
const v4SwapTopic = id('Swap(bytes32,address,int128,int128,uint160,uint128,int24,uint24)').toLowerCase();
const fourPurchaseTopic = id('TokenPurchase(address,address,uint256,uint256,uint256,uint256,uint256,uint256)').toLowerCase();
const flapBoughtTopic = id('TokenBought(uint256,address,address,uint256,uint256,uint256,uint256)').toLowerCase();
const NATIVE_SENTINEL = '0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee';
const WRAPPED_NATIVE_BY_CHAIN = {
  1: '0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2',
  56: '0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c',
  196: '0xe538905cf8410324e03a5a23c1c177a474d59b2b',
  999: '0x5555555555555555555555555555555555555555',
  4663: '0x0bd7d308f8e1639fab988df18a8011f41eacad73',
  8453: '0x4200000000000000000000000000000000000006',
  42161: '0x82af49447d8a07e3bd95bd0d56f35241523fbab1',
  43114: '0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7',
  99901: '0xba876237b0f021a6c6d852d6c26e107997cc5e81',
};
const QUOTE_TOKENS_BY_CHAIN = {
  1: new Set(['0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2', '0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48', '0xdac17f958d2ee523a2206206994597c13d831ec7', '0x6b175474e89094c44da98b954eedeac495271d0f']),
  56: new Set(['0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c', '0x55d398326f99059ff775485246999027b3197955', '0x8ac76a51cc950d9822d68b83fe1ad97b32cd580d', '0x8d0d000ee44948fc98c9b98a4fa4921476f08b0d']),
  196: new Set(['0xe538905cf8410324e03a5a23c1c177a474d59b2b', '0x1e4a5963abfd975d8c9021ce480b42188849d41d', '0x74b7f16337b8972027f6196a17a631ac6de26d22']),
  999: new Set(['0x5555555555555555555555555555555555555555', '0xb88339cb7199b77e23db6e890353e22632ba630f']),
  4663: new Set(['0x0bd7d308f8e1639fab988df18a8011f41eacad73', '0x5fc5360d0400a0fd4f2af552add042d716f1d168']),
  8453: new Set(['0x4200000000000000000000000000000000000006', '0x833589fcd6edb6e08f4c7c32d4f71b54bda02913']),
  42161: new Set(['0x82af49447d8a07e3bd95bd0d56f35241523fbab1', '0xaf88d065e77c8cc2239327c5edb3a432268e5831', '0xfd086bc7cd5c481dcc9c85ebe478a1c0b69fcbb9']),
  43114: new Set(['0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7', '0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e', '0x9702230a8ea53601f5cd2dc00fdbc13d4df4a8c7']),
  99901: new Set(['0xba876237b0f021a6c6d852d6c26e107997cc5e81']),
};
const NATIVE_SYMBOL_BY_CHAIN = { 1: 'ETH', 56: 'BNB', 8453: 'ETH', 42161: 'ETH', 43114: 'AVAX', 196: 'OKB', 999: 'HYPE', 4663: 'ETH', 5042: 'USDC', 99901: 'HYPE', 33002: 'ZRO' };
const hex = n => `0x${BigInt(n).toString(16)}`;
const validChain = n => Number.isSafeInteger(n) && n > 0;
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
const ceilMul = (n, bps) => (n * BigInt(bps) + 9999n) / 10000n;
const MAX_APPROVAL = (1n << 256n) - 1n;
const cleanReceipt = r => r ? { transactionHash: r.transactionHash, status: r.status, blockNumber: r.blockNumber, gasUsed: r.gasUsed } : undefined;
const TERMINAL_STATUSES = ['confirmed', 'reverted', 'abandoned', 'replaced'];
const serializeFees = fees => fees?.type === 'eip1559'
  ? { type: 'eip1559', maxFeePerGas: fees.maxFeePerGas.toString(), maxPriorityFeePerGas: fees.maxPriorityFeePerGas.toString() }
  : fees?.gasPrice != null ? { type: 'legacy', gasPrice: fees.gasPrice.toString() } : undefined;
const transferTopic = id('Transfer(address,address,uint256)').toLowerCase();
function traceNativeDelta(trace, wallet, tx) {
  if(!wallet||!trace||trace.error||trace.from?.toLowerCase()!==tx.from?.toLowerCase()||
    trace.to?.toLowerCase()!==tx.to?.toLowerCase()||!Array.isArray(trace.calls)&&trace.calls!=null) return null;
  if(BigInt(tx.value??0)>0n&&(!/^0x[\da-f]{1,64}$/i.test(trace.value??'')||BigInt(trace.value)!==BigInt(tx.value))) return null;
  const stack=[trace];
  let net=0n, seen=0;
  while(stack.length) {
    const child=stack.pop();
    if(++seen>512||!child||typeof child!=='object') return null;
    if(child.error) continue;
    if(![undefined,null].includes(child.calls)&&!Array.isArray(child.calls)) return null;
    if(Array.isArray(child.calls)) stack.push(...child.calls.slice(0,513));
    if(!['CALL','CREATE','CREATE2','SELFDESTRUCT'].includes(child.type?.toUpperCase())) continue;
    const from=child.from?.toLowerCase(),to=child.to?.toLowerCase();
    if(typeof child.value!=='string'||!/^0x[\da-f]{1,64}$/i.test(child.value)||from===to) continue;
    const value=BigInt(child.value);
    if(from===wallet) net-=value;
    else if(to===wallet) net+=value;
  }
  return seen===1&&trace.type?.toUpperCase()!=='CALL'?null:net;
}
function assetReceived(receipt, entry) {
  if (!receipt || !entry || entry.kind !== 'buy' || BigInt(receipt.status) !== 1n) return undefined;
  let net = 0n, seen = false;
  for (const log of receipt.logs ?? []) {
    if (log.address?.toLowerCase() !== entry.token || log.topics?.length !== 3 || log.topics[0].toLowerCase() !== transferTopic || !/^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) continue;
    const from = `0x${log.topics[1].slice(-40)}`.toLowerCase(), to = `0x${log.topics[2].slice(-40)}`.toLowerCase();
    if (from === entry.wallet || to === entry.wallet) { seen = true; net += (to === entry.wallet ? BigInt(log.data) : 0n) - (from === entry.wallet ? BigInt(log.data) : 0n); }
  }
  return seen ? { status: net > 0n ? 'received' : 'zero', amountRaw: net.toString() } : { status: 'unverified', amountRaw: null };
}
export function publicError(error) {
  return { code: error instanceof RuntimeError ? error.code : 'INTERNAL_ERROR', message: error instanceof RuntimeError ? error.message : 'Internal runtime error' };
}

export class TradeRuntime {
  constructor({ loadSigner, createPool, createReadPool, createOuter = options => new OuterDexClient(options), sleep = wait } = {}) {
    this.loadSigner = loadSigner ?? (async directory => {
      const bundled = new URL('./WalletVault/loader.mjs', import.meta.url);
      const { createWalletLoader } = await import(existsSync(bundled) ? bundled.href : join(homedir(), 'projects/tttbot/WalletVault/loader.mjs'));
      const { privateKeyToAccount } = await import('viem/accounts');
      return createWalletLoader({ directory }).load('PRIVATE_KEY', secret => privateKeyToAccount(secret.startsWith('0x') ? secret : `0x${secret}`));
    });
    this.createPool = createPool ?? ((chainId, urls) => new RpcPool(chainId, urls));
    this.createReadPool = createReadPool ?? ((chainId, urls) => new RpcPool(chainId, urls, {timeoutMs:1800}));
    this.createOuter = createOuter; this.sleep = sleep; this.initPromise = null; this.chains = new Map(); this.analyses = new Map(); this.queues = new Map(); this.nonces = new Map(); this.blocked = new Map(); this.tokenMetaCache = new Map();
  }
  async init({ chains, receiptTimeoutMs = 30000, approvalTimeoutMs = 600000, vaultDirectory = join(homedir(), 'projects/tttbot/WalletVault/private'), stateDirectory = join(homedir(), 'Library/Application Support/Alert/TradeRuntime') } = {}) {
    if (!Array.isArray(chains) || !chains.length || !Number.isInteger(receiptTimeoutMs) || receiptTimeoutMs < 0 || receiptTimeoutMs > 300000 ||
        !Number.isInteger(approvalTimeoutMs) || approvalTimeoutMs < 0 || approvalTimeoutMs > 900000) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid chain list or transaction timeout');
    const ids = new Set();
    for (const c of chains) {
      if (!validChain(c.chainId) || ids.has(c.chainId) || !Number.isInteger(c.nativeDecimals ?? 18) || (c.nativeDecimals ?? 18)<0 || (c.nativeDecimals ?? 18)>255 || !Array.isArray(c.rpcUrls) || !c.rpcUrls.length || c.rpcUrls.some(u => { try { return !['http:', 'https:'].includes(new URL(u).protocol); } catch { return true; } })) throw new RuntimeError('INVALID_ARGUMENT', 'Each chain needs a unique chainId, valid native decimals and HTTP RPC URLs');
      ids.add(c.chainId);
    }
    if (typeof vaultDirectory !== 'string' || !vaultDirectory || typeof stateDirectory !== 'string' || !stateDirectory) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid vault or state directory');
    vaultDirectory = resolve(vaultDirectory); stateDirectory = resolve(stateDirectory);
    if (this.vaultDirectory && this.vaultDirectory !== vaultDirectory) throw new RuntimeError('WALLET_CHANGED', 'Vault directory changed; restart the runtime');
    if (this.stateDirectory && this.stateDirectory !== stateDirectory) throw new RuntimeError('JOURNAL_ERROR', 'State directory changed; restart the runtime');
    this.vaultDirectory = vaultDirectory; this.stateDirectory = stateDirectory;
    this.initPromise ??= this.loadSigner(vaultDirectory);
    let signer;
    try { signer = await this.initPromise; } catch { this.initPromise = null; throw new RuntimeError('WALLET_LOAD_FAILED', 'Unable to load the main wallet'); }
    if (!signer?.address || typeof signer.signTransaction !== 'function') throw new RuntimeError('WALLET_LOAD_FAILED', 'Wallet signer is unavailable');
    if (this.address && this.address !== getAddress(signer.address).toLowerCase()) throw new RuntimeError('WALLET_CHANGED', 'Wallet changed; restart the runtime');
    if (this.queues.size) throw new RuntimeError('BUSY', 'Cannot change chains while an execution is active');
    this.address = getAddress(signer.address).toLowerCase(); this.signer = signer; this.receiptTimeoutMs = receiptTimeoutMs; this.approvalTimeoutMs = approvalTimeoutMs;
    this.chains = new Map(chains.map(c => [c.chainId, this.createPool(c.chainId, c.rpcUrls)]));
    this.nativeDecimals = new Map(chains.map(c => [c.chainId, c.nativeDecimals ?? 18]));
    this.analyses.clear();
    this.journal ??= new Journal(stateDirectory);
    await this.recover();
    return { address: this.address, chains: chains.map(c => ({ chainId: c.chainId, rpcCount: c.rpcUrls.length })), unresolved: this.journal.entries.filter(e => !TERMINAL_STATUSES.includes(e.status)).length };
  }
  pool(chainId) {
    if (!this.signer) throw new RuntimeError('NOT_INITIALIZED', 'Call init first');
    const pool = this.chains.get(chainId);
    if (!pool) throw new RuntimeError('CHAIN_NOT_CONFIGURED', 'Chain is not configured');
    return pool;
  }
  async analyze(params = {}) {
    const pool = this.pool(params.chainId);
    const result = await analyzeTransaction(pool, params), analysisId = randomUUID();
    if (result.public.payment?.kind === 'native') {
      const decimals=this.nativeDecimals.get(params.chainId);
      result.public.payment.decimals=decimals;
      if(result.plan?.payment?.kind==='native') result.plan.payment.decimals=decimals;
      if(result.public.sourceAmount != null) result.public.sourceSpend=formatUnitsExact(BigInt(result.public.sourceAmount),decimals);
    }
    this.analyses.set(analysisId, { ...result, chainId: params.chainId });
    return { analysisId, account: this.address, ...result.public };
  }
  async outerAnalyze({chainId, token, paymentToken, credentialsFile, proxy, provider='autoBest', nativeDexToleranceBps=30, kyberSwapEnabled=true} = {}) {
    const pool = this.pool(chainId);
    let asset, payment;
    try { asset = getAddress(token).toLowerCase(); payment = paymentToken ? getAddress(paymentToken).toLowerCase() : NATIVE; }
    catch { throw new RuntimeError('INVALID_ARGUMENT', 'Invalid token address'); }
    if (asset === payment || asset === NATIVE) throw new RuntimeError('INVALID_ARGUMENT', 'Output token and payment token must differ');
    if(!['autoBest','okx','nativeDex','kyberSwap'].includes(provider)) throw new RuntimeError('UNSUPPORTED_ROUTE','Selected DEX provider is unavailable');
    const config = JSON.stringify([credentialsFile || '',proxy || '']);
    const options={...(credentialsFile?{envPath:credentialsFile}:{}),...(proxy?{proxy}:{})};
    if ((provider==='okx'||provider==='autoBest') && (!this.outer || this.outerConfig !== config)) {
      try { this.outer=this.createOuter(options);this.outerConfig=config; }
      catch(error) { if(provider==='okx')throw error;this.outer=null; }
    }
    const native = provider==='nativeDex'||provider==='autoBest' ? new NativeDexClient({pool}) : null;
    const kyber = provider==='kyberSwap'||(provider==='autoBest'&&kyberSwapEnabled) ? new KyberClient({pool,...options}) : null;
    const outer = provider==='nativeDex'?native:provider==='kyberSwap'?kyber:provider==='autoBest'
      ?new AutoDexClient({native,okx:this.outer,kyber,toleranceBps:nativeDexToleranceBps}):this.outer;
    const [chain, code, decimals] = await Promise.all([outer.chain(chainId), pool.call('eth_getCode', [asset, 'latest']), this.readUint(pool, asset, 'decimals', [])]);
    if (!code || /^0x0*$/i.test(code)) throw new RuntimeError('INVALID_ARGUMENT', 'Target token has no contract code');
    let paymentDecimals = this.nativeDecimals.get(chainId), paymentSymbol;
    if (payment !== NATIVE) {
      paymentDecimals = Number(await this.readUint(pool, payment, 'decimals', []));
      try { const result = await pool.call('eth_call', [{to:payment,data:erc20.encodeFunctionData('symbol',[])},'latest']); paymentSymbol = String(erc20.decodeFunctionResult('symbol',result)[0]).slice(0,24); } catch { paymentSymbol = payment; }
    }
    const id = randomUUID();
    this.analyses.set(id, {chainId, outer:true, dex:outer, plan:{token:asset, tokenDecimals:Number(decimals), paymentToken:payment,
      paymentDecimals, spender:chain.dexTokenApproveAddress, provider}});
    return {analysisId:id, account:this.address, token:asset, payment:{kind:payment === NATIVE ? 'native' : 'erc20',token:payment === NATIVE ? '' : payment,...(paymentSymbol?{symbol:paymentSymbol}:{})},
      protocol:provider==='nativeDex'?'链上原生 V2/V3':provider==='kyberSwap'?'KyberSwap 聚合':provider==='autoBest'?'外盘自动比价':'OKX 聚合', method:'外盘兑换', canExecute:true};
  }
  async balance({ chainId, token } = {}) {
    const pool = this.pool(chainId);
    let asset;
    if (token) {
      try { asset = getAddress(token); }
      catch { throw new RuntimeError('INVALID_ARGUMENT', 'Invalid payment token'); }
    }
    const nativePromise = pool.call('eth_getBalance', [this.address, 'latest'])
      .then(value => ({ amount: formatUnitsExact(BigInt(value), this.nativeDecimals.get(chainId)) }))
      .catch(() => ({ error: 'BALANCE_UNAVAILABLE' }));
    const paymentPromise = asset ? Promise.all([
      this.readUint(pool, asset, 'balanceOf', [this.address]),
      this.readUint(pool, asset, 'decimals', [])
    ]).then(([value, decimals]) => ({ amount: formatUnitsExact(value, Number(decimals)), token: asset }))
      .catch(() => ({ error: 'BALANCE_UNAVAILABLE', token: asset })) : Promise.resolve(null);
    const [native, payment] = await Promise.all([nativePromise, paymentPromise]);
    return { account: this.address, native, payment };
  }
  async outerQuote({analysisId,side,amount,slippageBps=10000} = {}) {
    const analysis=this.analyses.get(analysisId);
    if (!analysis?.outer || !['buy','sell'].includes(side) || !Number.isInteger(slippageBps) || slippageBps<0 || slippageBps>10000) throw new RuntimeError('INVALID_ARGUMENT','Invalid quote request');
    const {chainId,plan,dex}=analysis, pool=this.pool(chainId);
    const from=side==='buy'?plan.paymentToken:plan.token, to=side==='buy'?plan.token:plan.paymentToken;
    let units;
    if(side==='sell') {
      if(!/^(25|50|75|100)%$/.test(amount)) throw new RuntimeError('INVALID_AMOUNT','Invalid sell percentage');
      units=(await this.readUint(pool,plan.token,'balanceOf',[this.address]))*BigInt(parseInt(amount,10))/100n;
    } else { try { units=parseUnitsExact(amount,plan.paymentDecimals); } catch { throw new RuntimeError('INVALID_AMOUNT','Invalid amount or asset precision'); } }
    if(units<=0n) throw new RuntimeError('INVALID_AMOUNT','Quote amount is zero');
    const quote=await dex.swap({chainId,from,to,amount:units,wallet:this.address,slippageBps,preview:true,
      expectedInputDecimals:side==='buy'?plan.paymentDecimals:plan.tokenDecimals,expectedOutputDecimals:side==='buy'?plan.tokenDecimals:plan.paymentDecimals});
    const format=q=>({output:formatUnitsExact(BigInt(q.output),q.outputDecimals),symbol:q.outputSymbol,priceImpact:q.priceImpact,dexes:q.dexes});
    const source=quote.source||plan.provider;
    return {...format(quote),source,candidates:(quote.candidates||[{...quote,source}]).map(q=>q.error?
      {source:q.source,error:q.error}:{source:q.source,...format(q)})};
  }
  async holdingQuote({chainId,token,credentialsFile,proxy,provider='autoBest',nativeDexToleranceBps=30,kyberSwapEnabled=true} = {}) {
    const analysis=await this.outerAnalyze({chainId,token,credentialsFile,proxy,provider,nativeDexToleranceBps,kyberSwapEnabled});
    try { return await this.outerQuote({analysisId:analysis.analysisId,side:'sell',amount:'100%',slippageBps:10000}); }
    finally { this.analyses.delete(analysis.analysisId); }
  }
  async recover() {
    this.blocked.clear();
    for (const entry of this.journal.entries) {
      if (entry.wallet !== this.address || TERMINAL_STATUSES.includes(entry.status)) continue;
      this.nonces.set(entry.chainId, Math.max(this.nonces.get(entry.chainId) ?? 0, entry.nonce + 1));
      if (!this.chains.has(entry.chainId)) continue;
      try { await this.status({ chainId: entry.chainId, txHash: entry.txHash }); }
      catch { /* Retain the persisted unresolved state. */ }
    }
    this.refreshBlocks();
  }
  markNoncePeersReplaced(chainId, nonce, winningHash) {
    if (!this.journal || nonce == null) return;
    const winLower = winningHash.toLowerCase();
    for (const peer of this.journal.entries) {
      if (peer.wallet === this.address && peer.chainId === chainId && peer.nonce === nonce &&
          peer.txHash.toLowerCase() !== winLower && !TERMINAL_STATUSES.includes(peer.status)) {
        this.journal.update(peer.txHash, { status: 'replaced', replacedBy: winningHash });
      }
    }
  }
  refreshBlocks() {
    this.blocked.clear();
    for (const entry of this.journal.entries) {
      if (entry.wallet === this.address && (['signed', 'broadcast_unknown'].includes(entry.status) || (entry.status === 'pending' && entry.kind === 'approval'))) {
        this.blocked.set(entry.chainId, { hash: entry.txHash, kind: entry.kind });
      }
    }
  }
  async intents({ chainId } = {}) {
    if (!this.journal) throw new RuntimeError('NOT_INITIALIZED', 'Call init first');
    return { intents: this.journal.entries.filter(e => e.wallet === this.address && (chainId == null || e.chainId === chainId)).map(e => ({ ...e })) };
  }
  async readTokenMeta(pool, chainId, address) {
    const key = `${chainId}:${address.toLowerCase()}`;
    const cache = this.tokenMetaCache;
    const cached = cache.get(key);
    if (cached && cached.expiresAt > Date.now()) return cached.result;
    cache.delete(key);
    if (cache.size >= 256) cache.delete(cache.keys().next().value);
    const entry = { expiresAt: Infinity, result: null };
    entry.result = this.fetchTokenMeta(pool, address).then(meta => {
      entry.expiresAt = Date.now() + (meta.decimals != null && meta.symbol && meta.name ? 600_000 : 20_000);
      return meta;
    }, error => {
      if (cache.get(key) === entry) cache.delete(key);
      throw error;
    });
    cache.set(key, entry);
    return entry.result;
  }
  async fetchTokenMeta(pool, address) {
    const clean = value => value.replace(/[\x00-\x1f\x7f]/g, '').trim().slice(0, 32);
    const decodeString = (fn, raw) => {
      try {
        return clean(String(erc20.decodeFunctionResult(fn, raw)[0] ?? ''));
      } catch {
        if (typeof raw === 'string' && /^0x[0-9a-fA-F]{64}$/.test(raw)) {
          return clean(Buffer.from(raw.slice(2), 'hex').toString('utf8'));
        }
        return '';
      }
    };
    const [decRaw, symRaw, nameRaw] = await Promise.all([
      this.readUint(pool, address, 'decimals', []).catch(() => null),
      pool.call('eth_call', [{ to: address, data: erc20.encodeFunctionData('symbol', []) }, 'latest']).catch(() => null),
      pool.call('eth_call', [{ to: address, data: erc20.encodeFunctionData('name', []) }, 'latest']).catch(() => null)
    ]);
    return {
      decimals: typeof decRaw === 'bigint' && decRaw >= 0n && decRaw <= 255n ? Number(decRaw) : null,
      symbol: symRaw ? decodeString('symbol', symRaw) : '',
      name: nameRaw ? decodeString('name', nameRaw) : ''
    };
  }
  async txDigest({ chainId, txHash, wallet, token, rpcUrls, nativeDecimals: suppliedDecimals, blockHash, blockHeight } = {}) {
    const readOnly = Array.isArray(rpcUrls) && rpcUrls.length > 0;
    if(readOnly && (!validChain(chainId)||rpcUrls.length>4||rpcUrls.some(value=>{
      try { const url=new URL(value); return !['http:','https:'].includes(url.protocol); } catch { return true; }
    }))) throw new RuntimeError('INVALID_ARGUMENT','Invalid read-only RPC configuration');
    const key=readOnly?JSON.stringify([chainId,rpcUrls]):null;
    this.digestPools??=new Map();
    if(key&&!this.digestPools.has(key)) {
      if(this.digestPools.size>=24) this.digestPools.delete(this.digestPools.keys().next().value);
      this.digestPools.set(key,this.createReadPool(chainId,rpcUrls));
    }
    const pool = readOnly?this.digestPools.get(key):this.pool(chainId);
    if (!/^0x[0-9a-fA-F]{64}$/.test(txHash ?? '')) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid transaction hash');
    const [tx, receipt] = await Promise.all([
      pool.call('eth_getTransactionByHash', [txHash]),
      pool.call('eth_getTransactionReceipt', [txHash])
    ]);
    if (!tx || !receipt) throw new RuntimeError('SOURCE_NOT_FOUND', 'Transaction or receipt unavailable');
    const same=(value,expected)=>typeof value==='string'&&value.toLowerCase()===expected?.toLowerCase();
    if(readOnly&&(!same(tx.hash,txHash)||!same(receipt.transactionHash,txHash)||!same(tx.blockHash,receipt.blockHash)||
      (blockHash&&!same(tx.blockHash,blockHash))||
      (blockHeight!=null&&(!/^0x[\da-f]+$/i.test(receipt.blockNumber??'')||BigInt(receipt.blockNumber)!==BigInt(blockHeight)))||
      !Array.isArray(receipt.logs)))
      throw new RuntimeError('SOURCE_MISMATCH','Transaction identity or block changed');
    const finality = readOnly ? Promise.resolve(pool.confirmsFinalizedBlock?.(receipt.blockNumber, receipt.blockHash)).catch(() => false) : null;
    const actor = wallet && /^0x[0-9a-fA-F]{40}$/.test(wallet) ? getAddress(wallet).toLowerCase() : (tx.from ? getAddress(tx.from).toLowerCase() : '');
    const target = tx.to ? getAddress(tx.to).toLowerCase() : '';
    const selector = typeof tx.input === 'string' && tx.input.length >= 10 ? tx.input.slice(0, 10).toLowerCase() : '';
    const txValue = BigInt(tx.value ?? 0);
    const nativeDecimals = readOnly&&Number.isInteger(suppliedDecimals)&&suppliedDecimals>=0&&suppliedDecimals<=255
      ?suppliedDecimals:this.nativeDecimals?.get(chainId) ?? 18;
    const nativeSymbol = NATIVE_SYMBOL_BY_CHAIN[chainId] ?? '原生币';
    const net = new Map();
    const wrapped = WRAPPED_NATIVE_BY_CHAIN[chainId];
    let unwrappedNative = 0n;
    let hasSwapEvent = false;
    let hasNftTransfer = false;
    let sawWrappedTransfer = false;
    let okxNativeReturn = 0n;
    let okxFromToken = '';
    let okxFromAmount = 0n;
    let curveNativeCost = 0n;
    const v4Swaps = [];
    const erc1155SingleTopic = '0xc3d58168c5ae7397731d063d5bbf3d657854427343f4c083240f7aacaa2d0f62';
    const erc1155BatchTopic = '0x4a39dc06d4c0dbc64b70af90fd698a233a518aa5d07e595d983b8c0526c8f7fb';
    for (const log of receipt.logs ?? []) {
      const topic0 = log.topics?.[0]?.toLowerCase();
      if (SWAP_TOPICS.has(topic0)) hasSwapEvent = true;
      if ((topic0 === transferTopic && log.topics?.length === 4) || topic0 === erc1155SingleTopic || topic0 === erc1155BatchTopic) {
        hasNftTransfer = true;
      }
      if (topic0 === transferTopic && log.topics?.length === 3 && /^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) {
        const asset = getAddress(log.address).toLowerCase();
        if (wrapped && asset === wrapped) sawWrappedTransfer = true;
        const from = `0x${log.topics[1].slice(-40)}`.toLowerCase();
        const to = `0x${log.topics[2].slice(-40)}`.toLowerCase();
        const amt = BigInt(log.data);
        if (from === actor || to === actor) {
          net.set(asset, (net.get(asset) ?? 0n) + (to === actor ? amt : 0n) - (from === actor ? amt : 0n));
        }
      } else if (wrapped && log.address?.toLowerCase() === wrapped && topic0 === withdrawalTopic && /^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) {
        unwrappedNative += BigInt(log.data);
      } else if (topic0 === orderRecordTopic) {
        try {
          const parsed = digestEventsIface.parseLog(log);
          if (parsed?.name === 'OrderRecord' && parsed.args.sender.toLowerCase() === actor && parsed.args.toToken.toLowerCase() === NATIVE_SENTINEL && parsed.args.returnAmount > 0n) {
            okxFromToken = parsed.args.fromToken.toLowerCase();
            okxFromAmount = parsed.args.fromAmount;
            okxNativeReturn = parsed.args.returnAmount;
            hasSwapEvent = true;
          }
        } catch {}
      } else if (topic0 === v4SwapTopic) {
        try {
          const parsed = digestEventsIface.parseLog(log);
          if (parsed?.name === 'Swap') v4Swaps.push({ a0: parsed.args.amount0, a1: parsed.args.amount1 });
        } catch {}
      } else if (topic0 === fourPurchaseTopic || topic0 === flapBoughtTopic) {
        try {
          const parsed = digestEventsIface.parseLog(log);
          const buyer = (parsed?.args.account ?? parsed?.args.buyer ?? '').toLowerCase();
          if (buyer === actor && parsed?.args.cost > 0n) curveNativeCost += parsed.args.cost;
        } catch {}
      }
    }
    const positives = [...net].filter(([, v]) => v > 0n);
    const negatives = [...net].filter(([, v]) => v < 0n).map(([a, v]) => [a, -v]);
    const canTrace=readOnly&&receipt.status==='0x1'&&actor&&(txValue>0n||negatives.length&&!positives.length);
    const trace=canTrace?Promise.resolve(pool.readTrace?.(txHash)).then(value=>traceNativeDelta(value,actor,tx)).catch(()=>null):null;
    const quotes = QUOTE_TOKENS_BY_CHAIN[chainId] ?? new Set();
    let targetToken = token && /^0x[0-9a-fA-F]{40}$/.test(token) ? getAddress(token).toLowerCase() : '';
    if (!targetToken) {
      const nonQuoteIn = positives.find(([a]) => !quotes.has(a));
      const nonQuoteOut = negatives.find(([a]) => !quotes.has(a));
      targetToken = nonQuoteIn?.[0] ?? nonQuoteOut?.[0] ?? positives[0]?.[0] ?? negatives[0]?.[0] ?? '';
    }
    const assetsToFetch = [...new Set([targetToken, positives[0]?.[0], negatives[0]?.[0]].filter(Boolean))];
    const metas = new Map(await Promise.all(assetsToFetch.map(async a => [a, await this.readTokenMeta(pool, chainId, a)])));
    const targetMeta = targetToken ? metas.get(targetToken) : null;
    const formatLeg = (asset, raw, estimated = false) => {
      if (asset === 'native') return { amount: formatUnitsExact(raw, nativeDecimals), symbol: nativeSymbol, asset: '', estimated };
      const m = metas.get(asset) ?? { decimals: null, symbol: '' };
      if(m.decimals==null) return {amount:raw.toString(),symbol:(m.symbol||`${asset.slice(0,6)}…${asset.slice(-4)}`)+' 原子单位',asset,estimated,atomic:true};
      return { amount: formatUnitsExact(raw, m.decimals), symbol: m.symbol || `${asset.slice(0, 6)}…${asset.slice(-4)}`, asset, estimated };
    };
    let outLeg = null;
    let inLeg = null;
    let v4NativeIn = 0n;
    const nativeDelta=await trace;
    if (nativeDelta!=null&&nativeDelta<0n) outLeg = formatLeg('native', -nativeDelta);
    else if (nativeDelta==null && txValue > 0n && actor===tx.from?.toLowerCase() && receipt.status!=='0x0') {
      if (curveNativeCost > 0n && curveNativeCost <= txValue) outLeg = formatLeg('native', curveNativeCost, false);
      else outLeg = formatLeg('native', txValue, true);
    } else if (negatives.length) {
      const primaryOut = negatives.find(([a]) => a === targetToken) ?? negatives[0];
      outLeg = formatLeg(primaryOut[0], primaryOut[1]);
    }
    if (positives.length) {
      const primaryIn = positives.find(([a]) => a === targetToken) ?? positives[0];
      inLeg = formatLeg(primaryIn[0], primaryIn[1]);
    } else if (nativeDelta!=null && nativeDelta>0n) {
      inLeg = formatLeg('native', nativeDelta);
    } else if (nativeDelta==null && txValue === 0n && negatives.length === 1) {
      const [spentAddr, spentAmt] = negatives[0];
      if (okxNativeReturn > 0n && okxFromToken === spentAddr && okxFromAmount === spentAmt) {
        inLeg = formatLeg('native', okxNativeReturn, false);
      } else if (unwrappedNative > 0n) {
        inLeg = formatLeg('native', unwrappedNative, true);
      } else if (v4Swaps.length === 1) {
        const { a0, a1 } = v4Swaps[0];
        if (a0 === -spentAmt && a1 > 0n) v4NativeIn = a1;
        else if (a1 === -spentAmt && a0 > 0n) v4NativeIn = a0;
        if (v4NativeIn > 0n) inLeg = formatLeg('native', v4NativeIn, false);
      } else if (v4Swaps.length > 1 && sawWrappedTransfer) {
        const first = v4Swaps[0], last = v4Swaps.at(-1);
        if (first.a0 === -spentAmt || first.a1 === -spentAmt) {
          if (last.a0 > 0n && last.a1 < 0n) v4NativeIn = last.a0;
          else if (last.a1 > 0n && last.a0 < 0n) v4NativeIn = last.a1;
          if (v4NativeIn > 0n) inLeg = formatLeg('native', v4NativeIn, false);
        }
      }
    }
    let walletTokenBalance = null;
    let myTokenBalance = null;
    if (targetToken && targetMeta?.decimals!=null) {
      const [wBal, mBal] = await Promise.all([
        actor ? this.readUint(pool, targetToken, 'balanceOf', [actor]).catch(() => null) : Promise.resolve(null),
        this.address ? this.readUint(pool, targetToken, 'balanceOf', [this.address]).catch(() => null) : Promise.resolve(null)
      ]);
      if (wBal != null) walletTokenBalance = formatUnitsExact(wBal, targetMeta.decimals);
      if (mBal != null) myTokenBalance = formatUnitsExact(mBal, targetMeta.decimals);
    }
    const methodPromise = selector ? resolveMethodSignature(tx.input, { allowRemote: true }).catch(() => null) : Promise.resolve(null);
    const methodInfo = await methodPromise;
    return {
      chainId,
      txHash: txHash.toLowerCase(),
      blockHeight: /^0x[\da-f]+$/i.test(receipt.blockNumber ?? '') && Number.isSafeInteger(Number(receipt.blockNumber))
        ? Number(receipt.blockNumber) : undefined,
      blockHash: receipt.blockHash,
      finalized: await finality === true,
      wallet: actor,
      target,
      selector,
      methodSignature: methodInfo?.signature ?? '',
      methodArgsSummary: methodInfo?.argsSummary ?? '',
      token: targetToken,
      tokenSymbol: targetMeta?.symbol ?? '',
      tokenName: targetMeta?.name ?? '',
      outLeg,
      inLeg,
      walletTokenBalance,
      myTokenBalance,
      note: readOnly ? [
        receipt.status==='0x0'?'交易执行失败':null,
        selector && !methodInfo?.signature ? (()=>{
          const candidates=[...new Set((tx.input.length<=16384?decodeCatalog(tx.input):[]).map(match=>match.signature))];
          if (candidates.length>1) return `ABI 签名冲突（${candidates.length} 个候选）`;
          return (hasSwapEvent || hasNftTransfer || (outLeg && inLeg)) ? null : '未匹配本地 ABI';
        })():null,
        v4NativeIn>0n?'原生币流入来自 V4 Swap 事件':null,
        okxNativeReturn>0n&&!inLeg?.estimated&&!nativeDelta?'原生币流入来自 OKX 路由事件':null,
        unwrappedNative>0n&&inLeg?.estimated?'原生币流入为解包估算，未核实最终收款方':null,
        txValue>0n&&outLeg?.estimated?'原生币为交易附带金额，未扣退款':null,
      ].filter(Boolean).join(' · '):undefined
    };
  }
  async analyzeMint({ chainId, txHash, wallet } = {}) {
    const pool = this.pool(chainId);
    const nativeDecimals = this.nativeDecimals?.get(chainId) ?? 18;
    const nativeSymbol = NATIVE_SYMBOL_BY_CHAIN[chainId] ?? '原生币';
    const result = await analyzeSimpleMint(pool, {
      chainId,
      txHash,
      wallet,
      myAddress: this.address || '',
      nativeDecimals,
      nativeSymbol,
      readTokenMeta: (p, cid, addr) => this.readTokenMeta(p, cid, addr)
    });
    const analysisId = randomUUID();
    this.mintPlans ??= new Map();
    if (this.mintPlans.size >= 64) this.mintPlans.delete(this.mintPlans.keys().next().value);
    this.mintPlans.set(analysisId, result);
    return { analysisId, ...result };
  }
  async executeMint({ analysisId, count = 1, gasMultiplierBps = 13000 } = {}) {
    if (!this.signer || !this.address) throw new RuntimeError('NOT_INITIALIZED', '主钱包未加载，请先检查 WalletVault 配置');
    const plan = this.mintPlans?.get(analysisId);
    if (!plan) throw new RuntimeError('ANALYSIS_NOT_FOUND', 'Mint 解析结果已过期，请点击刷新重新解析');
    const pool = this.pool(plan.chainId);
    const previous = this.queues.get(plan.chainId) ?? Promise.resolve();
    const current = previous.catch(() => {}).then(() => executeSimpleMint(pool, {
      chainId: plan.chainId,
      plan,
      count,
      gasMultiplierBps,
      signer: this.signer,
      address: this.address,
      nonces: this.nonces,
      journal: this.journal,
      feesFn: (p, m) => this.fees(p, m)
    }));
    this.queues.set(plan.chainId, current);
    current.finally(() => { if (this.queues.get(plan.chainId) === current) this.queues.delete(plan.chainId); }).catch(() => {});
    return current;
  }
  async portfolio({ chainId, discoverHoldings=false, credentialsFile, proxy } = {}) {
    if (!this.signer || !this.journal) throw new RuntimeError('NOT_INITIALIZED', 'Call init first');
    const ids=[...this.chains.keys()].filter(id=>chainId==null||id===chainId);
    const optionsKey=JSON.stringify([credentialsFile||'',proxy||'']);
    if(discoverHoldings&&(!this.walletHoldings||this.walletHoldingsConfig!==optionsKey)) {
      let client;
      this.walletHoldings=new EvmWalletHoldings({proxy,credentialsFile,client:()=>client??=this.createOuter({
        ...(credentialsFile?{envPath:credentialsFile}:{}),...(proxy?{proxy}:{})
      })});
      this.walletHoldingsConfig=optionsKey;
    }
    const refresh=discoverHoldings?this.walletHoldings.refresh(this.address,ids):null;
    const mine = this.journal.entries.filter(e => e.wallet === this.address && (chainId == null || e.chainId === chainId));
    const orders = mine.slice().reverse().slice(0, 100).map(e => ({
      intentId: e.intentId,
      chainId: e.chainId,
      nonce: e.nonce,
      txHash: e.txHash,
      status: e.status,
      kind: e.kind,
      token: e.token ?? '',
      amount: e.amount ?? '',
      payment: e.payment ?? null,
      entry: e.entry ?? '',
      createdAt: e.createdAt ?? '',
      assetReceived: e.assetReceived ?? null,
      sourceTxHash: e.sourceTxHash ?? '',
      route: e.route ?? '',
      replacesTxHash: e.replacesTxHash ?? '',
      replacedBy: e.replacedBy ?? ''
    }));
    const tokenMap = new Map();
    for (const e of mine) {
      if (!e.token || !/^0x[0-9a-fA-F]{40}$/.test(e.token)) continue;
      const key = `${e.chainId}:${e.token.toLowerCase()}`;
      let rec = tokenMap.get(key);
      if (!rec) {
        rec = {
          chainId: e.chainId,
          token: e.token.toLowerCase(),
          buyCount: 0,
          sellCount: 0,
          pendingCount: 0,
          lastActivityAt: e.createdAt ?? '',
          lastEntry: e.entry ?? '',
          lastRoute: e.route ?? '',
          lastSourceTxHash: e.sourceTxHash ?? ''
        };
        tokenMap.set(key, rec);
      }
      if (e.kind === 'buy' && e.status === 'confirmed') rec.buyCount += 1;
      if (e.kind === 'sell' && e.status === 'confirmed') rec.sellCount += 1;
      if (['signed', 'pending', 'broadcast_unknown'].includes(e.status)) rec.pendingCount += 1;
      if ((e.createdAt ?? '') >= rec.lastActivityAt) {
        rec.lastActivityAt = e.createdAt ?? rec.lastActivityAt;
        if (e.entry && e.entry !== 'self-cancel') rec.lastEntry = e.entry;
        if (e.route) rec.lastRoute = e.route;
        if (e.sourceTxHash) rec.lastSourceTxHash = e.sourceTxHash;
      }
    }
    const candidates = [...tokenMap.values()]
      .sort((a, b) => (b.lastActivityAt || '').localeCompare(a.lastActivityAt || ''))
      .slice(0, 40);
    const knownHoldings = await Promise.all(candidates.map(async item => {
      const pool = this.chains.get(item.chainId);
      if (!pool) return { ...item, symbol: '', decimals: null, balance: null, balanceRaw: null, balanceError: 'CHAIN_NOT_CONFIGURED' };
      try {
        const [rawBal, decRaw, sym] = await Promise.all([
          this.readUint(pool, item.token, 'balanceOf', [this.address]),
          this.readUint(pool, item.token, 'decimals', []),
          pool.call('eth_call', [{ to: item.token, data: erc20.encodeFunctionData('symbol', []) }, 'latest'])
            .then(res => String(erc20.decodeFunctionResult('symbol', res)[0]).slice(0, 24))
            .catch(() => '')
        ]);
        const decimals = Number(decRaw);
        return {
          ...item,
          symbol: sym,
          decimals,
          balance: formatUnitsExact(rawBal, decimals),
          balanceRaw: rawBal.toString(),
          balanceError: null
        };
      } catch {
        return { ...item, symbol: '', decimals: null, balance: null, balanceRaw: null, balanceError: 'BALANCE_UNAVAILABLE' };
      }
    }));
    await refresh;
    const inventory=this.walletHoldings?.snapshot(ids);
    const holdings=mergeWalletHoldings(knownHoldings,inventory?.holdings??[]).map(valuedHolding);
    holdings.sort((a, b) => {
      const aPos = /[1-9]/.test(a.balanceRaw??a.balance??'') ? 1 : 0;
      const bPos = /[1-9]/.test(b.balanceRaw??b.balance??'') ? 1 : 0;
      if (aPos !== bPos) return bPos - aPos;
      return (b.lastActivityAt || '').localeCompare(a.lastActivityAt || '');
    });
    const blocked = [...this.blocked.entries()]
      .filter(([cid]) => chainId == null || cid === chainId)
      .map(([cid, info]) => ({ chainId: cid, txHash: info.hash, kind: info.kind }));
    return { account: this.address, holdings, orders, blocked, walletCoverage:inventory?.coverage??[] };
  }
  async status({ chainId, txHash } = {}) {
    const pool = this.pool(chainId);
    if (!/^0x[0-9a-fA-F]{64}$/.test(txHash ?? '')) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid transaction hash');
    const [receipt, tx] = await Promise.all([pool.call('eth_getTransactionReceipt', [txHash]), pool.call('eth_getTransactionByHash', [txHash])]);
    const entry = this.journal.entries.find(e => e.chainId === chainId && e.txHash.toLowerCase() === txHash.toLowerCase());
    let status = receipt ? BigInt(receipt.status) === 1n ? 'confirmed' : 'reverted' : tx ? 'pending' : entry?.status === 'abandoned' ? 'abandoned' : entry?.status === 'replaced' ? 'replaced' : entry ? 'broadcast_unknown' : 'unknown';
    if (!receipt && !tx && entry && !TERMINAL_STATUSES.includes(entry.status)) {
      const peerWon = this.journal.entries.find(e =>
        e.wallet === this.address && e.chainId === chainId && e.nonce === entry.nonce &&
        e.txHash.toLowerCase() !== entry.txHash.toLowerCase() && ['confirmed', 'reverted'].includes(e.status)
      );
      if (peerWon) status = 'replaced';
    }
    const received = assetReceived(receipt, entry);
    if (entry) {
      this.journal.update(txHash, { status, ...(received ? { assetReceived: received } : {}) });
      if (receipt) this.markNoncePeersReplaced(chainId, entry.nonce, entry.txHash);
    }
    this.refreshBlocks();
    return { status, chainId, txHash, ...(entry ? {kind:entry.kind} : {}), ...(receipt ? { receipt: cleanReceipt(receipt) } : {}), ...(received ? { assetReceived: received } : {}) };
  }
  async inspectUnresolved({chainId, txHash} = {}) {
    const pool = this.pool(chainId);
    if (!/^0x[0-9a-fA-F]{64}$/.test(txHash ?? '')) throw new RuntimeError('INVALID_ARGUMENT','Invalid transaction hash');
    const entry = this.journal.entries.find(e => e.chainId === chainId && e.wallet === this.address && e.txHash.toLowerCase() === txHash.toLowerCase());
    if (!entry || !['signed','broadcast_unknown','pending'].includes(entry.status)) throw new RuntimeError('INVALID_ARGUMENT','No unresolved local transaction with this hash');
    const [receipt, tx, latest, pending] = await Promise.all([pool.call('eth_getTransactionReceipt',[txHash]), pool.call('eth_getTransactionByHash',[txHash]),
      pool.call('eth_getTransactionCount',[this.address,'latest']), pool.call('eth_getTransactionCount',[this.address,'pending'])]);
    const latestNonce = Number(BigInt(latest)), pendingNonce = Number(BigInt(pending));
    return {txHash, nonce:entry.nonce, localStatus:entry.status, seen:!!tx, mined:!!receipt, latestNonce, pendingNonce,
      canRelease:!receipt && !tx && latestNonce <= entry.nonce && pendingNonce <= entry.nonce};
  }
  async releaseUnresolved({chainId, txHash, confirmed} = {}) {
    if (confirmed !== true) throw new RuntimeError('INVALID_ARGUMENT','Explicit confirmation required');
    if (this.queues.has(chainId)) throw new RuntimeError('BUSY','An execution is in progress');
    let finish;
    const gate = new Promise(resolve => { finish = resolve; });
    this.queues.set(chainId, gate);
    try {
      const result = await this.inspectUnresolved({chainId,txHash});
      if (!result.canRelease) throw new RuntimeError('TRANSACTION_UNRESOLVED','Transaction or nonce is already visible; cannot release');
      this.journal.update(txHash, {status:'abandoned', abandonedAt:new Date().toISOString()});
      this.nonces.delete(chainId); this.refreshBlocks();
      return {txHash, status:'abandoned'};
    } finally { if (this.queues.get(chainId) === gate) this.queues.delete(chainId); finish(); }
  }
  async bumpedFees(pool, prevFees, rpcTx, bumpBps) {
    const net = await this.fees(pool, bumpBps);
    const minBump = Math.max(bumpBps, 11500);
    const bump = v => ceilMul(BigInt(v), minBump) + 1n;
    const prevMax = prevFees?.maxFeePerGas ?? rpcTx?.maxFeePerGas;
    const prevPrio = prevFees?.maxPriorityFeePerGas ?? rpcTx?.maxPriorityFeePerGas;
    const prevGasPrice = prevFees?.gasPrice ?? rpcTx?.gasPrice;
    if (net.type === 'eip1559' || (prevMax != null && prevPrio != null)) {
      let maxPriorityFeePerGas = net.type === 'eip1559' ? net.maxPriorityFeePerGas : net.gasPrice;
      let maxFeePerGas = net.type === 'eip1559' ? net.maxFeePerGas : net.gasPrice;
      if (prevPrio != null) {
        const p = bump(prevPrio);
        if (p > maxPriorityFeePerGas) maxPriorityFeePerGas = p;
      }
      if (prevMax != null) {
        const m = bump(prevMax);
        if (m > maxFeePerGas) maxFeePerGas = m;
      } else if (prevGasPrice != null) {
        const m = bump(prevGasPrice);
        if (m > maxFeePerGas) maxFeePerGas = m;
      }
      if (maxFeePerGas < maxPriorityFeePerGas) maxFeePerGas = maxPriorityFeePerGas;
      return { type: 'eip1559', maxPriorityFeePerGas, maxFeePerGas };
    }
    let gasPrice = net.gasPrice;
    if (prevGasPrice != null) {
      const g = bump(prevGasPrice);
      if (g > gasPrice) gasPrice = g;
    }
    return { type: 'legacy', gasPrice };
  }
  async replacePendingTx({ chainId, txHash, gasBumpBps = 13000, mode }) {
    const pool = this.pool(chainId);
    if (!/^0x[0-9a-fA-F]{64}$/.test(txHash ?? '')) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid transaction hash');
    if (!Number.isInteger(gasBumpBps) || gasBumpBps < 11500 || gasBumpBps > 50000) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid gas bump multiplier');
    if (this.queues.has(chainId)) throw new RuntimeError('BUSY', 'An execution is in progress on this chain');
    let finish;
    const gate = new Promise(resolve => { finish = resolve; });
    this.queues.set(chainId, gate);
    try {
      const entry = this.journal.entries.find(e => e.chainId === chainId && e.wallet === this.address && e.txHash.toLowerCase() === txHash.toLowerCase());
      if (!entry || !['pending', 'signed', 'broadcast_unknown'].includes(entry.status)) {
        throw new RuntimeError('INVALID_ARGUMENT', 'No pending local transaction with this hash');
      }
      const [receipt, rpcTx] = await Promise.all([
        pool.call('eth_getTransactionReceipt', [txHash]).catch(() => null),
        pool.call('eth_getTransactionByHash', [txHash]).catch(() => null)
      ]);
      if (receipt) {
        await this.status({ chainId, txHash });
        throw new RuntimeError('ALREADY_MINED', 'Transaction is already mined');
      }
      const fees = await this.bumpedFees(pool, entry.fees, rpcTx, gasBumpBps);
      let payload;
      let kind;
      if (mode === 'cancel') {
        payload = { to: this.address, data: '0x', value: 0n, gas: 21000n };
        kind = 'cancel';
      } else {
        const to = entry.tx?.to ?? rpcTx?.to;
        const data = entry.tx?.data ?? rpcTx?.input ?? rpcTx?.data ?? '0x';
        const value = entry.tx?.value != null ? BigInt(entry.tx.value) : BigInt(rpcTx?.value ?? 0);
        if (!to) throw new RuntimeError('TX_DATA_UNAVAILABLE', 'Original transaction payload is unavailable for speed-up');
        let gas = entry.tx?.gas != null ? BigInt(entry.tx.gas) : rpcTx?.gas != null ? BigInt(rpcTx.gas) : null;
        if (gas == null) {
          const est = BigInt(await pool.call('eth_estimateGas', [{ from: this.address, to, data, value: hex(value) }]));
          gas = ceilMul(est, 12000);
        }
        payload = { to, data, value, gas };
        kind = entry.kind;
      }
      const raw = await this.signer.signTransaction({ chainId, nonce: entry.nonce, to: payload.to, data: payload.data, value: payload.value, gas: payload.gas, ...fees });
      const newHash = keccak256(raw);
      this.journal.add({
        intentId: `${entry.intentId}-${mode}-${randomUUID().slice(0, 8)}`,
        chainId,
        nonce: entry.nonce,
        txHash: newHash,
        status: 'signed',
        kind,
        wallet: this.address,
        token: entry.token,
        amount: mode === 'cancel' ? '0' : entry.amount,
        payment: entry.payment,
        entry: mode === 'cancel' ? 'self-cancel' : entry.entry,
        sourceTxHash: entry.sourceTxHash,
        route: entry.route,
        replacesTxHash: entry.txHash,
        tx: { to: payload.to, data: payload.data, value: hex(payload.value), gas: hex(payload.gas) },
        fees: serializeFees(fees),
        createdAt: new Date().toISOString()
      });
      try {
        const returned = await pool.broadcast(raw);
        if (returned.toLowerCase() !== newHash.toLowerCase()) throw new RuntimeError('BROADCAST_UNKNOWN', 'RPC returned a different transaction hash');
      } catch (error) {
        this.journal.update(newHash, { status: 'broadcast_unknown' });
        this.refreshBlocks();
        if (error.code === 'BROADCAST_UNKNOWN') {
          return { status: 'broadcast_unknown', txHash: newHash, replacesTxHash: entry.txHash, nonce: entry.nonce, chainId, kind };
        }
        throw error;
      }
      this.journal.update(newHash, { status: 'pending' });
      this.journal.update(entry.txHash, { replacedBy: newHash });
      const started = Date.now(), timeoutMs = Math.min(this.receiptTimeoutMs, 15000);
      do {
        const [newReceipt, oldReceipt] = await Promise.all([
          pool.call('eth_getTransactionReceipt', [newHash]).catch(() => null),
          pool.call('eth_getTransactionReceipt', [entry.txHash]).catch(() => null)
        ]);
        if (newReceipt) {
          const status = BigInt(newReceipt.status) === 1n ? 'confirmed' : 'reverted';
          const received = assetReceived(newReceipt, this.journal.entries.find(e => e.txHash === newHash));
          this.journal.update(newHash, { status, ...(received ? { assetReceived: received } : {}) });
          this.markNoncePeersReplaced(chainId, entry.nonce, newHash);
          this.refreshBlocks();
          return { status, txHash: newHash, replacesTxHash: entry.txHash, nonce: entry.nonce, chainId, kind, receipt: cleanReceipt(newReceipt), ...(received ? { assetReceived: received } : {}) };
        }
        if (oldReceipt) {
          const oldStatus = BigInt(oldReceipt.status) === 1n ? 'confirmed' : 'reverted';
          const oldReceived = assetReceived(oldReceipt, entry);
          this.journal.update(entry.txHash, { status: oldStatus, ...(oldReceived ? { assetReceived: oldReceived } : {}) });
          this.markNoncePeersReplaced(chainId, entry.nonce, entry.txHash);
          this.refreshBlocks();
          return { status: 'replaced', txHash: newHash, replacesTxHash: entry.txHash, winningTxHash: entry.txHash, nonce: entry.nonce, chainId, kind };
        }
        if (Date.now() - started >= timeoutMs) break;
        await this.sleep(Math.min(1000, timeoutMs - (Date.now() - started)));
      } while (true);
      this.refreshBlocks();
      return { status: 'pending', txHash: newHash, replacesTxHash: entry.txHash, nonce: entry.nonce, chainId, kind };
    } finally { if (this.queues.get(chainId) === gate) this.queues.delete(chainId); finish(); }
  }
  async speedUp({ chainId, txHash, gasBumpBps = 13000 } = {}) {
    return this.replacePendingTx({ chainId, txHash, gasBumpBps, mode: 'speedup' });
  }
  async cancelTx({ chainId, txHash, gasBumpBps = 13500 } = {}) {
    return this.replacePendingTx({ chainId, txHash, gasBumpBps, mode: 'cancel' });
  }
  execute(params = {}) {
    const analysis = this.analyses.get(params.analysisId);
    if (!analysis) return Promise.reject(new RuntimeError('ANALYSIS_NOT_FOUND', 'Analysis is missing or expired; analyze again'));
    if (!analysis.plan) return Promise.reject(new RuntimeError('NOT_EXECUTABLE', 'Analysis did not establish an executable trade'));
    if (!['exact','unlimited'].includes(params.approvalMode ?? 'exact') || typeof (params.preApproveAfterBuy ?? false) !== 'boolean') return Promise.reject(new RuntimeError('INVALID_ARGUMENT','Invalid approval policy'));
    const intentId = params.intentId ?? randomUUID();
    if (typeof intentId !== 'string' || !/^[a-zA-Z0-9_-]{1,128}$/.test(intentId)) return Promise.reject(new RuntimeError('INVALID_ARGUMENT', 'Invalid intentId'));
    if (this.journal.entries.some(e => e.intentId === intentId) || this.activeIntents?.has(intentId)) return Promise.reject(new RuntimeError('DUPLICATE_INTENT', 'Intent already exists; inspect its transactions'));
    this.activeIntents ??= new Set(); this.activeIntents.add(intentId);
    const chainId = analysis.chainId, previous = this.queues.get(chainId) ?? Promise.resolve();
    const current = previous.catch(() => {}).then(() => this.executeQueued(analysis, { ...params, intentId }));
    this.queues.set(chainId, current);
    current.finally(() => { this.activeIntents.delete(intentId); if (this.queues.get(chainId) === current) this.queues.delete(chainId); }).catch(() => {});
    return current;
  }
  async readUint(pool, to, functionName, args) {
    const data = erc20.encodeFunctionData(functionName, args);
    const result = await pool.call('eth_call', [{ to, data }, 'latest']);
    return erc20.decodeFunctionResult(functionName, result)[0];
  }
  async postBuyApproval(pool,chainId,result,{token,spender,approvalMode,gasMultiplierBps,intent}) {
    if(result.status!=='confirmed') return {status:'not_started',reason:'Buy was not confirmed during this request'};
    if(result.assetReceived?.status!=='received') return {status:'not_started',reason:'Buy token receipt was not verified'};
    if(!spender) return {status:'unsupported',reason:'No verified sell spender is available'};
    try {
      const code=await pool.call('eth_getCode',[spender,'latest']);
      if(!code || /^0x0*$/i.test(code)) throw new RuntimeError('UNSUPPORTED_ROUTE','Sell spender has no contract code');
      const balance=await this.readUint(pool,token,'balanceOf',[this.address]);
      if(balance<=0n) return {status:'not_started',reason:'No token balance to approve'};
      const allowance=await this.readUint(pool,token,'allowance',[this.address,spender]);
      const wanted=approvalMode==='unlimited'?MAX_APPROVAL:balance;
      if(allowance>=wanted) return {status:'already_approved'};
      const approval=n=>({to:token,value:0n,data:erc20.encodeFunctionData('approve',[spender,n])});
      let reset=false;
      try { await this.simulate(pool,approval(wanted),true); } catch(e) { if(allowance>0n) reset=true; else throw e; }
      for(const n of reset?[0n,wanted]:[wanted]) {
        const tx=approval(n); await this.simulate(pool,tx,true);
        const sent=await this.send(pool,chainId,tx,gasMultiplierBps,'approval',intent);
        if(sent.status!=='confirmed') return {status:sent.status,txHash:sent.txHash};
      }
      if(await this.readUint(pool,token,'allowance',[this.address,spender])<wanted) return {status:'unverified',reason:'Allowance remained insufficient'};
      return {status:'confirmed'};
    } catch(error) { return {status:'failed',reason:error instanceof RuntimeError ? error.message : 'Approval request failed'}; }
  }
  async fees(pool, multiplier) {
    const block = await pool.call('eth_getBlockByNumber', ['latest', false]);
    if (block?.baseFeePerGas != null) {
      let priority;
      try { priority = BigInt(await pool.call('eth_maxPriorityFeePerGas')); } catch { priority = BigInt(await pool.call('eth_gasPrice')) / 10n; }
      return { type: 'eip1559', maxPriorityFeePerGas: ceilMul(priority, multiplier), maxFeePerGas: ceilMul(BigInt(block.baseFeePerGas) * 2n + priority, multiplier) };
    }
    return { type: 'legacy', gasPrice: ceilMul(BigInt(await pool.call('eth_gasPrice')), multiplier) };
  }
  async simulate(pool, tx, approval = false) {
    let result;
    try { result = await pool.call('eth_call', [{ from: this.address, to: tx.to, data: tx.data, value: hex(tx.value) }, 'latest']); }
    catch { throw new RuntimeError('SIMULATION_FAILED', approval ? 'Approval simulation failed' : 'Buy simulation failed; any earlier approval may remain effective'); }
    if (approval && result !== '0x' && BigInt(result) === 0n) throw new RuntimeError('SIMULATION_FAILED', 'Approval simulation returned false');
  }
  async quoteFromTrace(pool, tx, token) {
    let trace;
    try {
      trace = await pool.call('debug_traceCall', [{ from: this.address, to: tx.to, data: tx.data, value: hex(tx.value) },
        'latest', { tracer: 'callTracer', tracerConfig: { withLog: true } }]);
    } catch { throw new RuntimeError('QUOTE_UNAVAILABLE', 'RPC cannot trace this buy; use a trace-capable RPC or 100% slippage'); }
    if (!trace || trace.error) throw new RuntimeError('QUOTE_UNAVAILABLE', 'Buy trace failed; cannot calculate minimum output');
    let received = 0n, seen = false;
    const visit = node => {
      if (!node || node.error) return;
      for (const log of node.logs ?? []) {
        if (log.address?.toLowerCase() !== token.toLowerCase() || log.topics?.length !== 3 ||
            log.topics[0].toLowerCase() !== transferTopic || !/^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) continue;
        const from = `0x${log.topics[1].slice(-40)}`.toLowerCase(), to = `0x${log.topics[2].slice(-40)}`.toLowerCase();
        if (from === this.address || to === this.address) {
          seen = true;
          const amount = BigInt(log.data);
          received += (to === this.address ? amount : 0n) - (from === this.address ? amount : 0n);
        }
      }
      for (const child of node.calls ?? []) visit(child);
    };
    visit(trace);
    if (!seen || received <= 0n) throw new RuntimeError('QUOTE_UNAVAILABLE', 'Buy trace did not establish a positive target-token receipt');
    return received;
  }
  async send(pool, chainId, tx, multiplier, kind, intent) {
    const pendingNonce = Number(BigInt(await pool.call('eth_getTransactionCount', [this.address, 'pending'])));
    const nonce = Math.max(pendingNonce, this.nonces.get(chainId) ?? 0);
    const gas = BigInt(await pool.call('eth_estimateGas', [{ from: this.address, to: tx.to, data: tx.data, value: hex(tx.value) }]));
    const gasLimit = ceilMul(gas, 12000);
    const fees = await this.fees(pool, multiplier);
    const raw = await this.signer.signTransaction({ chainId, nonce, to: tx.to, data: tx.data, value: tx.value, gas: gasLimit, ...fees });
    const hash = keccak256(raw);
    this.journal.add({ intentId: intent.intentId, chainId, nonce, txHash: hash, status: 'signed', kind, wallet: this.address,
      token: intent.token, amount: intent.amount, payment: intent.payment, entry: intent.entry,
      ...(intent.sourceTxHash ? { sourceTxHash: intent.sourceTxHash } : {}),
      ...(intent.route ? { route: intent.route } : {}),
      tx: { to: tx.to, data: tx.data, value: hex(tx.value), gas: hex(gasLimit) },
      fees: serializeFees(fees),
      createdAt: new Date().toISOString() });
    this.blocked.set(chainId, { hash, kind });
    try {
      const returned = await pool.broadcast(raw);
      if (returned.toLowerCase() !== hash.toLowerCase()) throw new RuntimeError('BROADCAST_UNKNOWN', 'RPC returned a different transaction hash');
    } catch (error) {
      if (error.code !== 'BROADCAST_UNKNOWN') { this.journal.update(hash, { status: 'broadcast_unknown' }); throw error; }
      this.journal.update(hash, { status: 'broadcast_unknown' });
      this.nonces.set(chainId, nonce + 1); this.blocked.set(chainId, { hash, kind });
      return { status: 'broadcast_unknown', txHash: hash };
    }
    this.journal.update(hash, { status: 'pending' });
    this.nonces.set(chainId, nonce + 1);
    const started = Date.now(), timeoutMs = kind === 'approval' ? this.approvalTimeoutMs : this.receiptTimeoutMs;
    do {
      let receipt;
      try { receipt = await pool.call('eth_getTransactionReceipt', [hash]); } catch { /* A sent transaction is not resent on read failure. */ }
      if (receipt) {
        const status = BigInt(receipt.status) === 1n ? 'confirmed' : 'reverted', received = assetReceived(receipt, this.journal.entries.find(e => e.txHash === hash));
        this.journal.update(hash, { status, ...(received ? { assetReceived: received } : {}) }); this.refreshBlocks();
        return { status, txHash: hash, receipt: cleanReceipt(receipt), ...(received ? { assetReceived: received } : {}) };
      }
      if (Date.now() - started >= timeoutMs) break;
      await this.sleep(Math.min(1000, timeoutMs - (Date.now() - started)));
    } while (true);
    this.refreshBlocks();
    return { status: 'pending', txHash: hash };
  }
  async executeQueued(analysis, { amount, slippageBps = 10000, gasMultiplierBps = 13000, intentId, side, approvalMode='exact', preApproveAfterBuy=false }) {
    if (analysis.outer) return this.executeOuter(analysis, { amount, slippageBps, gasMultiplierBps, intentId, side, approvalMode, preApproveAfterBuy });
    const { chainId, plan } = analysis, pool = this.pool(chainId);
    let blocked = this.blocked.get(chainId);
    if (blocked) {
      try { await this.status({ chainId, txHash: blocked.hash }); } catch { /* Keep the unresolved state on read errors. */ }
      blocked = this.blocked.get(chainId);
    }
    if (blocked) throw new RuntimeError('TRANSACTION_UNRESOLVED', `Check transaction ${blocked.hash} before another execution`);
    const code = await pool.call('eth_getCode', [plan.to, 'latest']);
    if (!code || code === '0x' || keccak256(code) !== plan.entryCodeHash) throw new RuntimeError('ENTRY_CHANGED', 'Trading entry code changed; analyze the transaction again');
    if (plan.implementationSlot != null) {
      const slot = await pool.call('eth_getStorageAt', [plan.to, '0x360894a13ba1a3210667c828492db98dca3e2076cc3735a920a3ca505d382bbc', 'latest']);
      if (BigInt(slot) !== BigInt(plan.implementationSlot)) throw new RuntimeError('ENTRY_CHANGED', 'Proxy implementation changed; analyze the transaction again');
      if (BigInt(slot) !== 0n) {
        const implementation = `0x${slot.slice(-40)}`;
        const implCode = await pool.call('eth_getCode', [implementation, 'latest']);
        if (!implCode || implCode === '0x' || keccak256(implCode) !== plan.implementationCodeHash) throw new RuntimeError('ENTRY_CHANGED', 'Proxy implementation code changed; analyze the transaction again');
      }
    }
    if (side === 'sell') return this.sellInner(pool, chainId, plan, {amount, slippageBps, gasMultiplierBps, intentId, approvalMode, sourceTxHash: analysis.public?.sourceTxHash});
    if (!Number.isInteger(slippageBps) || slippageBps < 0 || slippageBps > 10000 || !Number.isInteger(gasMultiplierBps) || gasMultiplierBps < 1 || gasMultiplierBps > 100000) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid slippage or gas multiplier');
    if (typeof amount !== 'string' || !/^\d+(\.\d+)?$/.test(amount)) throw new RuntimeError('INVALID_ARGUMENT', 'Amount must be a positive decimal string');
    let units;
    try { units = parseUnitsExact(amount, plan.payment.decimals); } catch { throw new RuntimeError('INVALID_AMOUNT', 'Invalid amount or payment asset precision'); }
    if (units <= 0n) throw new RuntimeError('INVALID_AMOUNT', 'Amount must be positive');
    const approvalTxHashes = [];
    const intent = { intentId, token: plan.token, amount, payment: plan.payment, entry: plan.to, route: 'inner', sourceTxHash: analysis.public?.sourceTxHash };
    const output = (result, stage = 'buy') => ({ ...result, stage, intentId, chainId, token: plan.token, amount, approvalTxHashes });
    const finishBuy=async result => {
      const value=output(result);
      if(preApproveAfterBuy) value.postApproval=await this.postBuyApproval(pool,chainId,result,{token:plan.token,spender:['asciienv','rhfun','fourclassic','flap'].includes(plan.kind)?plan.to:null,approvalMode,gasMultiplierBps,intent});
      return value;
    };
    const nativeBalance = BigInt(await pool.call('eth_getBalance', [this.address, 'pending']));
    if (plan.payment.kind === 'native' && nativeBalance < units) throw new RuntimeError('INSUFFICIENT_BALANCE', 'Insufficient native payment balance');
    if (plan.payment.kind === 'erc20') {
      if (await this.readUint(pool, plan.payment.token, 'balanceOf', [this.address]) < units) throw new RuntimeError('INSUFFICIENT_BALANCE', 'Insufficient payment token balance');
      const allowance = await this.readUint(pool, plan.payment.token, 'allowance', [this.address, plan.spender]);
      if (allowance < units) {
        const approval = n => ({ to: plan.payment.token, value: 0n, data: erc20.encodeFunctionData('approve', [plan.spender, n]) });
        const approvalAmount=approvalMode==='unlimited'?MAX_APPROVAL:units;
        let requiresReset = false;
        try { await this.simulate(pool, approval(approvalAmount), true); } catch (e) { if (allowance > 0n) requiresReset = true; else throw e; }
        for (const n of requiresReset ? [0n, approvalAmount] : [approvalAmount]) {
          const tx = approval(n); await this.simulate(pool, tx, true);
          const sent = await this.send(pool, chainId, tx, gasMultiplierBps, 'approval', intent); approvalTxHashes.push(sent.txHash);
          if (sent.status !== 'confirmed') return output(sent, 'approval');
        }
        if (await this.readUint(pool, plan.payment.token, 'allowance', [this.address, plan.spender]) < units) throw new RuntimeError('APPROVAL_FAILED', 'Approval confirmed but allowance remains insufficient');
      }
    }
    if (plan.kind === 'fourclassic') {
      const buy = await fourBuy(pool,plan,units,slippageBps);
      await this.simulate(pool,buy);
      return finishBuy(await this.send(pool,chainId,buy,gasMultiplierBps,'buy',intent));
    }
    if (plan.kind === 'flap') {
      const buy = await flapSwap(pool,plan,this.address,'buy',units,slippageBps);
      await this.simulate(pool,buy);
      return finishBuy(await this.send(pool,chainId,buy,gasMultiplierBps,'buy',intent));
    }
    if (plan.kind === 'catalog-inferred' && slippageBps !== 10000 && plan.roles.minimum.length === 0) throw new RuntimeError('QUOTE_UNAVAILABLE','Inferred ABI has no identified minimum-output parameter');
    const baseBuy = buildBuy({ ...plan, recipient: this.address }, units, 0n);
    const minOut = slippageBps === 10000 ? 0n : minimumAfterSlippage(await this.quoteFromTrace(pool, baseBuy, plan.token),slippageBps);
    if (slippageBps !== 10000 && minOut === 0n) throw new RuntimeError('QUOTE_UNAVAILABLE', 'Calculated minimum output rounds to zero');
    const buy = minOut === 0n ? baseBuy : buildBuy({ ...plan, recipient: this.address }, units, minOut);
    await this.simulate(pool, buy);
    return finishBuy(await this.send(pool, chainId, buy, gasMultiplierBps, 'buy', intent));
  }
  async sellInner(pool, chainId, plan, {amount, slippageBps, gasMultiplierBps, intentId, approvalMode='exact', sourceTxHash}) {
    if (!['asciienv','rhfun','fourclassic','flap'].includes(plan.kind)) throw new RuntimeError('UNSUPPORTED_ROUTE','No verified inner sell route for this launchpad');
    if (!Number.isInteger(slippageBps) || slippageBps<0 || slippageBps>10000 || !Number.isInteger(gasMultiplierBps) || gasMultiplierBps<1 || gasMultiplierBps>100000) throw new RuntimeError('INVALID_ARGUMENT','Invalid slippage or gas multiplier');
    if (!/^(25|50|75|100)%$/.test(amount)) throw new RuntimeError('INVALID_AMOUNT','Invalid sell percentage');
    if (plan.kind !== 'flap' && slippageBps !== 10000) throw new RuntimeError('QUOTE_UNAVAILABLE','This inner sell route does not yet have a verified quote');
    const units=(await this.readUint(pool,plan.token,'balanceOf',[this.address]))*BigInt(parseInt(amount,10))/100n;
    if (units<=0n) throw new RuntimeError('INSUFFICIENT_BALANCE','Token balance is zero');
    const intent={intentId,token:plan.token,amount,payment:plan.payment,entry:plan.to,route:'inner',sourceTxHash}, approvalTxHashes=[];
    const allowance=await this.readUint(pool,plan.token,'allowance',[this.address,plan.to]);
    if (allowance<units) {
      const approval = n=>({to:plan.token,value:0n,data:erc20.encodeFunctionData('approve',[plan.to,n])});
      const approvalAmount=approvalMode==='unlimited'?MAX_APPROVAL:units;
      let reset=false;
      try { await this.simulate(pool,approval(approvalAmount),true); } catch(e) { if(allowance>0n) reset=true; else throw e; }
      for(const n of reset?[0n,approvalAmount]:[approvalAmount]) {
        const tx=approval(n); await this.simulate(pool,tx,true);
        const sent=await this.send(pool,chainId,tx,gasMultiplierBps,'approval',intent); approvalTxHashes.push(sent.txHash);
        if(sent.status!=='confirmed') return {...sent,stage:'approval',chainId,approvalTxHashes};
      }
      if (await this.readUint(pool,plan.token,'allowance',[this.address,plan.to])<units) throw new RuntimeError('APPROVAL_FAILED','Allowance remains insufficient');
    }
    const trade=plan.kind==='fourclassic' ? await fourSell(pool,plan,units,slippageBps) : plan.kind==='flap' ? await flapSwap(pool,plan,this.address,'sell',units,slippageBps) : buildSell(plan,units,0n); await this.simulate(pool,trade);
    return {...await this.send(pool,chainId,trade,gasMultiplierBps,'sell',intent),stage:'sell',chainId,intentId,amount,approvalTxHashes};
  }
  async executeOuter({chainId, plan, dex}, {amount, slippageBps, gasMultiplierBps, intentId, side, approvalMode='exact', preApproveAfterBuy=false}) {
    const pool=this.pool(chainId);
    if (!['buy','sell'].includes(side) || !Number.isInteger(slippageBps) || slippageBps<0 || slippageBps>10000 ||
        !Number.isInteger(gasMultiplierBps) || gasMultiplierBps<1 || gasMultiplierBps>100000) throw new RuntimeError('INVALID_ARGUMENT','Invalid trade parameters');
    let blocked=this.blocked.get(chainId);
    if (blocked) { try { await this.status({chainId, txHash:blocked.hash}); } catch {} blocked=this.blocked.get(chainId); }
    if (blocked) throw new RuntimeError('TRANSACTION_UNRESOLVED', `Check transaction ${blocked.hash} before another execution`);
    const from=side==='buy'?plan.paymentToken:plan.token, to=side==='buy'?plan.token:plan.paymentToken;
    let units;
    if (side==='sell') {
      if (!/^(25|50|75|100)%$/.test(amount)) throw new RuntimeError('INVALID_AMOUNT','Invalid sell percentage');
      units=(await this.readUint(pool, plan.token, 'balanceOf', [this.address]))*BigInt(parseInt(amount,10))/100n;
    } else {
      try { units=parseUnitsExact(amount,plan.paymentDecimals); } catch { throw new RuntimeError('INVALID_AMOUNT','Invalid payment amount or asset precision'); }
    }
    if (units<=0n) throw new RuntimeError('INSUFFICIENT_BALANCE','Trade amount is zero');
    if (from===NATIVE) {
      if (BigInt(await pool.call('eth_getBalance',[this.address,'pending']))<units) throw new RuntimeError('INSUFFICIENT_BALANCE','Insufficient native balance');
    } else if (await this.readUint(pool,from,'balanceOf',[this.address])<units) throw new RuntimeError('INSUFFICIENT_BALANCE','Insufficient token balance');
    const approvalTxHashes=[];
    const quoteParams={chainId,from,to,amount:units,wallet:this.address,slippageBps,
      expectedInputDecimals:side==='buy'?plan.paymentDecimals:plan.tokenDecimals,expectedOutputDecimals:side==='buy'?plan.tokenDecimals:plan.paymentDecimals};
    const initialTrade=await dex.swap(quoteParams);
    const intent={intentId,token:plan.token,amount,payment:{kind:plan.paymentToken===NATIVE?'native':'erc20',token:plan.paymentToken},
      entry:initialTrade.dexes?.[0]||(plan.provider==='autoBest'?'Auto DEX':plan.provider),route:'outer'};
    const adaptive=plan.provider==='nativeDex'||plan.provider==='autoBest';
    const selectedProvider=adaptive?initialTrade.provider:undefined;
    const selectedSpender=plan.provider==='nativeDex'?initialTrade.to:plan.provider==='autoBest'?initialTrade.spender:plan.spender;
    if (from!==NATIVE) {
      const spender=await dex.approval({chainId,token:from,amount:units,expectedSpender:selectedSpender,provider:selectedProvider});
      const allowance=await this.readUint(pool,from,'allowance',[this.address,spender]);
      if (allowance<units) {
        const approval=n=>({to:from,value:0n,data:erc20.encodeFunctionData('approve',[spender,n])});
        const approvalAmount=approvalMode==='unlimited'?MAX_APPROVAL:units;
        let reset=false;
        try { await this.simulate(pool,approval(approvalAmount),true); } catch (e) { if(allowance>0n) reset=true; else throw e; }
        for(const n of reset?[0n,approvalAmount]:[approvalAmount]) {
          const tx=approval(n); await this.simulate(pool,tx,true);
          const sent=await this.send(pool,chainId,tx,gasMultiplierBps,'approval',intent); approvalTxHashes.push(sent.txHash);
          if(sent.status!=='confirmed') return {...sent,stage:'approval',chainId,approvalTxHashes};
        }
        if(await this.readUint(pool,from,'allowance',[this.address,spender])<units) throw new RuntimeError('APPROVAL_FAILED','Allowance remains insufficient');
      }
    }
    const trade=approvalTxHashes.length?await dex.swap({...quoteParams,preferredProvider:selectedProvider}):initialTrade;
    const nextSpender=plan.provider==='nativeDex'?trade.to:plan.provider==='autoBest'?trade.spender:plan.spender;
    if(adaptive && (trade.provider!==selectedProvider || nextSpender.toLowerCase()!==selectedSpender.toLowerCase())) throw new RuntimeError('DEX_RESPONSE_INVALID','Route changed after approval');
    const code=await pool.call('eth_getCode',[trade.to,'latest']);
    if (!code || /^0x0*$/i.test(code)) throw new RuntimeError('DEX_RESPONSE_INVALID','Swap router has no contract code');
    await this.simulate(pool,trade);
    const result=await this.send(pool,chainId,trade,gasMultiplierBps,side,intent);
    const output={...result,stage:side,chainId,intentId,token:plan.token,amount,approvalTxHashes};
    if(side==='buy' && preApproveAfterBuy) {
      if(result.status!=='confirmed' || result.assetReceived?.status!=='received') output.postApproval={status:'not_started',reason:'Buy receipt is not confirmed and verified'};
      else try {
        const spender=await dex.approval({chainId,token:plan.token,amount:1n,expectedSpender:selectedSpender,provider:selectedProvider});
        output.postApproval=await this.postBuyApproval(pool,chainId,result,{token:plan.token,spender,approvalMode,gasMultiplierBps,intent});
      } catch(error) { output.postApproval={status:'failed',reason:error instanceof RuntimeError?error.message:'Unable to verify sell spender'}; }
    }
    return output;
  }
}
