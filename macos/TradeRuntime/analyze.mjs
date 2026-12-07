import { Interface, id, getAddress, toUtf8String, keccak256 } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { formatUnitsExact } from './units.mjs';
import { fourPlan } from './fourclassic.mjs';
import { flapPlan } from './flap.mjs';
import { decodeCatalog } from './signature-catalog.mjs';
import { inferCatalogPlan, buildCatalogBuy } from './catalog-inference.mjs';

const four = new Interface([
  'function buyByBudget(address token,uint256 maxPayAmount,uint256 minAmountOut,uint256 options,bytes proof) payable',
  'event TradeExecuted(address indexed token,address indexed trader,uint256 indexed presetId,bool isBuy,address quoteAsset,address vault,uint256 requestedTokenAmount,uint256 tokenAmount,uint256 curveQuoteAmount,uint256 traderQuoteAmount,uint256 lastPrice,uint256 slippageLimit,uint256 protocolFee,uint256 taxFee,uint256 devFee,uint256 antiSniperFee,uint256 totalRaised,uint256 remainingForSale)',
]);
const rh = new Interface([
  'function buyExactIn(address token,uint256 minOut) payable',
  'function buyExactIn(address token,uint256 minOut,address referrer) payable',
  'function sellExactIn(address token,uint256 tokenAmount,uint256 minOut)',
]);
const ascii = new Interface(['function buy(address token,uint256 minOut,uint256 deadline) payable',
  'function sell(address token,uint256 amount,uint256 minOut,uint256 deadline) returns (uint256)']);
const fistgen = new Interface([
  'function buyWithBNB(address token,uint256 minOut,address recipient,uint256 deadline) payable returns (uint256)',
  'function buy(address token,uint256 amountIn,uint256 minOut,address recipient,uint256 deadline) returns (uint256)',
]);
const generic = new Interface([
  'function buy(address token,uint256 amountIn,uint256 minOut,address recipient) payable',
  'function buyExactIn(address token,uint256 amountIn,uint256 minOut,address recipient) payable',
  'function buy(address token,uint256 amountIn,uint256 minOut,address recipient,bytes proof) payable',
]);
const genericFunctions = ['buy(address,uint256,uint256,address)', 'buyExactIn(address,uint256,uint256,address)', 'buy(address,uint256,uint256,address,bytes)'];
const FOUR_CORE = '0xebe7b6c1089d9f72ad07f34e36d898e44e5e27f3';
const WBNB = '0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c';
const RH_ROUTER = '0x32a00df7c511a882f3a7a18bcd69367880239726';
const ASCII_PAD = '0x1dcbe79af216b6c3cd5c20aed3e4cc90d75325ec';
const FISTGEN_ZAP = '0xdeac5a84570ec14d88da6d39ffebc65d8767abaf';
const FISTGEN_ROUTER = '0x14ebbb25bb15ce06d8b097a9e1361a1fc7013cd9';
const ZERO = '0x0000000000000000000000000000000000000000';
const TRANSFER = id('Transfer(address,address,uint256)').toLowerCase();
const SWAPS = new Set([id('Swap(address,uint256,uint256,uint256,uint256,address)').toLowerCase(), id('Swap(address,address,int256,int256,uint160,uint128,int24)').toLowerCase()]);
const CREATE_BUY_SELECTORS = new Set([
  'launchAndBuy(string,string,string)', 'launchAndBuy(string,string,string,uint256)',
  'createAndBuy(string,string,string)', 'createAndBuy(string,string,string,uint256)',
  'createTokenAndBuy(string,string,string)', 'createTokenAndBuy(string,string,string,uint256)',
].map(signature => id(signature).slice(0, 10).toLowerCase()));
const norm = x => getAddress(x).toLowerCase();
const topicAddress = x => norm(`0x${x.slice(-40)}`);
const quantity = x => BigInt(x ?? '0x0');
function hasPush4(code, selector) {
  const bytes = Buffer.from(code.slice(2), 'hex'), wanted = selector.slice(2).toLowerCase();
  for (let i = 0; i < bytes.length; i++) {
    const op = bytes[i], size = op >= 0x60 && op <= 0x7f ? op - 0x5f : 0;
    if (op === 0x63 && bytes.subarray(i + 1, i + 5).toString('hex') === wanted) return true;
    i += size;
  }
  return false;
}

export async function analyzeTransaction(pool, { chainId, txHash, token: candidate, wallet, sampleTxHashes = [], allowLaunchSearch = true }) {
  if (!/^0x[0-9a-fA-F]{64}$/.test(txHash ?? '')) throw new RuntimeError('INVALID_ARGUMENT', 'Invalid transaction hash');
  if (!Array.isArray(sampleTxHashes) || sampleTxHashes.length > 4 || sampleTxHashes.some(h => !/^0x[0-9a-fA-F]{64}$/.test(h))) throw new RuntimeError('INVALID_ARGUMENT', 'sampleTxHashes must contain at most four transaction hashes');
  if (candidate) { try { candidate = norm(candidate); } catch { throw new RuntimeError('INVALID_ARGUMENT', 'Invalid token address'); } }
  const [tx, receipt] = await Promise.all([pool.call('eth_getTransactionByHash', [txHash]), pool.call('eth_getTransactionReceipt', [txHash])]);
  if (!tx || !receipt) throw new RuntimeError('SOURCE_NOT_FOUND', 'Source transaction or receipt not available');
  if (tx.hash?.toLowerCase() !== txHash.toLowerCase() || receipt.transactionHash?.toLowerCase() !== txHash.toLowerCase()) throw new RuntimeError('SOURCE_MISMATCH', 'Source transaction and receipt do not match');
  if (quantity(receipt.status) !== 1n) throw new RuntimeError('SOURCE_FAILED', 'Source transaction did not succeed');
  if (!tx.from || !tx.to) throw new RuntimeError('UNSUPPORTED_SOURCE', 'Contract creation is not a replayable buy');
  const txFrom = norm(tx.from), to = norm(tx.to), value = quantity(tx.value), input = tx.input ?? tx.data ?? '0x';
  const catalogMatches = decodeCatalog(input);
  if (wallet) { try { wallet = norm(wallet); } catch { throw new RuntimeError('INVALID_ARGUMENT', 'Invalid monitored wallet'); } }
  const from = wallet ?? txFrom;
  const [code, storage] = await Promise.all([pool.call('eth_getCode', [to, 'latest']),
    pool.call('eth_getStorageAt', [to, '0x360894a13ba1a3210667c828492db98dca3e2076cc3735a920a3ca505d382bbc', 'latest']).catch(() => null)]);
  const transfers = new Map();
  for (const log of receipt.logs ?? []) {
    if (log.topics?.length !== 3 || log.topics[0].toLowerCase() !== TRANSFER || !/^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) continue;
    const asset = norm(log.address), sender = topicAddress(log.topics[1]), receiver = topicAddress(log.topics[2]), amount = quantity(log.data);
    const prev = transfers.get(asset) ?? 0n;
    transfers.set(asset, prev + (receiver === from ? amount : 0n) - (sender === from ? amount : 0n));
  }
  const incoming = [...transfers].filter(([, amount]) => amount > 0n).map(([address]) => address);
  const reasons = [], evidence = [`selector:${input.slice(0, 10).toLowerCase()}`, `source-value:${value}`, `incoming-assets:${incoming.length}`, code && code !== '0x' ? 'entry-has-code' : 'entry-has-no-code'];
  if (storage && quantity(storage) !== 0n) evidence.push(`eip1967-implementation:${topicAddress(storage)}`);
  let plan = null, protocol = 'unknown', method = null, sourceAmount = null, token = candidate ?? (incoming.length === 1 ? incoming[0] : null), payment = null;
  if (receipt.logs?.some(log => SWAPS.has(log.topics?.[0]?.toLowerCase()))) evidence.push('pool-swap-event-observed');
  if (!code || code === '0x') reasons.push('Transaction entry has no contract code');
  if (!token || !incoming.includes(token)) reasons.push('Target token was not received by the monitored wallet');
  if (incoming.length !== 1 && !candidate) reasons.push('Monitored wallet has an ambiguous set of incoming tokens');

  if (allowLaunchSearch && CREATE_BUY_SELECTORS.has(input.slice(0, 10).toLowerCase()) && reasons.length === 0 &&
      (receipt.logs ?? []).some(log => log.address?.toLowerCase() === token && log.topics?.length === 3 &&
        log.topics[0].toLowerCase() === TRANSFER && topicAddress(log.topics[1]) === ZERO && topicAddress(log.topics[2]) === from)) {
    const buy = await findOrdinaryBuy(pool, { chainId, tx, txHash, token });
    if (buy) return { public: { ...buy.public, sourceTxHash: txHash.toLowerCase(), sourceFrom: txFrom, sourceReference: 'ordinary-buy',
      monitoredWallet: wallet ?? from, evidence: [...buy.public.evidence, `creation-source:${txHash.toLowerCase()}`,
        `ordinary-buy-source:${buy.public.sourceTxHash}`, 'creation-call-not-replayed'] }, plan: buy.plan };
    reasons.push('Creation-and-buy detected, but no supported ordinary buy for this token was found');
  }

  if (chainId === 56 && to === FOUR_CORE) {
    protocol = 'openfour';
    let decoded;
    try { decoded = four.parseTransaction({ data: input, value }); } catch { /* Unsupported selector. */ }
    if (!decoded || decoded.name !== 'buyByBudget') reasons.push('OpenFour source is not a supported ordinary buyByBudget call');
    else {
      method = decoded.signature;
      sourceAmount = decoded.args[1].toString();
      const sourceToken = norm(decoded.args[0]), events = [];
      for (const log of receipt.logs ?? []) {
        if (norm(log.address) !== to) continue;
        try { const event = four.parseLog(log); if (event?.name === 'TradeExecuted') events.push(event); } catch { /* Different event. */ }
      }
      const matching = events.filter(e => norm(e.args.token) === sourceToken && norm(e.args.trader) === from && e.args.isBuy);
      if (token !== sourceToken || matching.length !== 1) reasons.push('OpenFour token, trader, or buy event does not match');
      if (decoded.args[3] !== 0n || decoded.args[4] !== '0x') reasons.push('OpenFour options or proof require unsupported reconstruction');
      if (matching.length === 1) {
        const quote = norm(matching[0].args.quoteAsset);
        if (value > 0n && quote === WBNB && decoded.args[1] === value) payment = { kind: 'native', token: null, decimals: 18 };
        else if (value === 0n && quote !== ZERO && quote !== sourceToken && (transfers.get(quote) ?? 0n) < 0n) payment = { kind: 'erc20', token: quote, decimals: null };
        else reasons.push('OpenFour payment asset or source amount is not established');
      }
      if (payment) plan = { kind: 'openfour', to, token: sourceToken, payment, spender: to };
    }
  } else if (chainId === 4663 && to === RH_ROUTER) {
    protocol = 'rhfun';
    let decoded;
    try { decoded = rh.parseTransaction({ data: input, value }); } catch { /* Unsupported selector. */ }
    if (!decoded || decoded.name !== 'buyExactIn') reasons.push('RH.fun source is not a supported ordinary buyExactIn call');
    else {
      method = decoded.signature;
      sourceAmount = value.toString();
      const sourceToken = norm(decoded.args[0]);
      if (sourceToken !== token) reasons.push('RH.fun token does not match source token receipt');
      if (value === 0n) reasons.push('RH.fun source did not pay native currency');
      payment = { kind: 'native', token: null, decimals: 18 };
      plan = { kind: 'rhfun', to, token: sourceToken, payment, spender: null, withReferrer: decoded.args.length === 3 };
    }
  } else if (chainId === 56 && (to === FISTGEN_ZAP || to === FISTGEN_ROUTER)) {
    protocol = 'fistgen';
    let decoded;
    try { decoded = fistgen.parseTransaction({ data: input, value }); } catch { /* Unsupported selector. */ }
    if (to === FISTGEN_ZAP && decoded?.name === 'buyWithBNB' && norm(decoded.args.token) === token && value > 0n) {
      method = 'FistGen buyWithBNB';
      sourceAmount = value.toString();
      payment = { kind: 'native', token: null, decimals: 18 };
      plan = { kind: 'fistgen-zap', to: FISTGEN_ZAP, token, payment, spender: null };
      evidence.push('fistgen-zap-buy-verified');
    } else if (to === FISTGEN_ROUTER && decoded?.name === 'buy' && norm(decoded.args.token) === token) {
      // Route through FistGen's official BNB Zap entry so main wallet can follow immediately using BNB without holding FIST.
      method = 'FistGen buyWithBNB (BNB Zap)';
      sourceAmount = null;
      payment = { kind: 'native', token: null, decimals: 18 };
      plan = { kind: 'fistgen-zap', to: FISTGEN_ZAP, token, payment, spender: null };
      evidence.push('fistgen-router-buy-to-bnb-zap');
    } else {
      reasons.push('FistGen source is not a supported buyWithBNB or buy call');
    }
  } else if (chainId === 99901 && to === ASCII_PAD) {
    protocol = 'asciienv';
    let decoded;
    try { decoded = ascii.parseTransaction({data:input,value}); } catch { /* Unknown method. */ }
    if (!decoded || decoded.name !== 'buy' || norm(decoded.args.token) !== token || value <= 0n) reasons.push('ASCII ENV source token or native payment does not match');
    else {
      method = decoded.signature; sourceAmount = value.toString();
      payment = {kind:'native', token:null, decimals:18};
      plan = {kind:'asciienv', to, token, payment, spender:to};
    }
  } else {
    let classic = null, flap = null, openFourDirect = null;
    try { classic = await fourPlan(pool,{chainId,logs:receipt.logs,token,from,transfers,value}); }
    catch (error) { reasons.push(error.message); }
    try { if(!classic) flap=flapPlan({chainId,logs:receipt.logs,token,from,transfers,value}); }
    catch(error) {reasons.push(error.message);}
    if(!classic&&!flap&&chainId===56&&token) {
      openFourDirect=openFourEventPlan({logs:receipt.logs,token,from,txFrom,to,transfers,value});
    }
    const established=classic??flap??openFourDirect;
    let inferred = established ? {
      method: classic ? 'Four.meme AMAP' : flap ? 'Flap swapExactInput' : 'OpenFour buyByBudget (proxy bypass)',
      sourceAmount: openFourDirect ? openFourDirect.sourceAmount : (established.payment.kind==='native'?value:-(transfers.get(established.payment.token)??0n)).toString(),
      payment: established.payment,
      plan: openFourDirect ? openFourDirect.plan : established,
      evidence: classic ? ['fourclassic-purchase-event','helper-manager-and-curve-verified']
        : flap ? ['flap-portal-purchase-event']
        : ['openfour-trade-event','proxy-entry-bypassed']
    } : await inferGeneric(pool, { tx, receipt, txHash, token, code, storage, sampleTxHashes });
    if (!inferred) inferred = await inferCatalogPlan(pool,{matches:catalogMatches,tx,token,from,txFrom,transfers});
    if (!inferred) {
      if (!sampleTxHashes.length) sampleTxHashes = await nearbySamples(pool, tx, txHash);
      inferred = await inferStaticWords(pool, { tx, receipt, txHash, token, code, storage, sampleTxHashes });
    }
    if (!inferred && allowLaunchSearch && reasons.length === 0 && token && !receipt.logs?.some(log => SWAPS.has(log.topics?.[0]?.toLowerCase()))) {
      const bypassed = await findProxyBypassBuy(pool, { chainId, tx, receipt, txHash, token, to, from });
      if (bypassed) return { public: { ...bypassed.public, sourceTxHash: txHash.toLowerCase(), sourceFrom: txFrom,
        sourceReference: 'proxy-bypass-ordinary-buy', monitoredWallet: wallet ?? from,
        evidence: [...bypassed.public.evidence, `proxy-source:${txHash.toLowerCase()}`, `direct-buy-source:${bypassed.public.sourceTxHash}`, 'proxy-entry-bypassed'] },
        plan: bypassed.plan };
    }
    if (inferred) {
      protocol = classic ? 'fourclassic' : flap ? 'flap' : openFourDirect ? 'openfour' : inferred.plan.kind==='catalog-inferred' ? 'historical-abi-inference' : 'inferred-buy'; method = inferred.method; payment = inferred.payment; plan = inferred.plan; sourceAmount = inferred.sourceAmount;
      evidence.push(...inferred.evidence);
    } else reasons.push('No verified adapter or sufficiently established reconstruction for this entry and selector');
  }
  if (payment?.kind === 'erc20') {
    try {
      const decimals = quantity(await pool.call('eth_call', [{ to: payment.token, data: '0x313ce567' }, 'latest']));
      if (decimals > 255n) throw Error('Invalid decimals');
      payment.decimals = Number(decimals);
    } catch { reasons.push('Unable to establish payment token decimals'); }
    payment.symbol = null;
    try {
      const symbol = await pool.call('eth_call', [{ to: payment.token, data: '0x95d89b41' }, 'latest']);
      try { payment.symbol = new Interface(['function symbol() view returns (string)']).decodeFunctionResult('symbol', symbol)[0]; }
      catch { payment.symbol = toUtf8String(symbol).replace(/\0+$/, ''); }
      if (!payment.symbol || payment.symbol.length > 64) payment.symbol = null;
    } catch { /* The token address remains available. */ }
  }
  if (payment?.kind === 'native') payment.symbol = null;
  if (plan && code && code !== '0x') {
    const planCode = plan.to === to ? code : await pool.call('eth_getCode',[plan.to,'latest']);
    const planStorage = plan.to === to ? storage : await pool.call('eth_getStorageAt',[plan.to,'0x360894a13ba1a3210667c828492db98dca3e2076cc3735a920a3ca505d382bbc','latest']).catch(()=>null);
    if (!planCode || planCode === '0x') reasons.push('Trading entry has no code');
    else plan.entryCodeHash = keccak256(planCode);
    plan.implementationSlot = planStorage;
    if (planStorage && quantity(planStorage) !== 0n) {
      try {
        const implementation = await pool.call('eth_getCode', [topicAddress(planStorage), 'latest']);
        if (!implementation || implementation === '0x') reasons.push('Proxy implementation has no code');
        else plan.implementationCodeHash = keccak256(implementation);
      } catch { reasons.push('Unable to read proxy implementation code'); }
    }
  }
  if (catalogMatches.length) {
    evidence.push(`local-abi-signatures:${catalogMatches.map(m=>m.signature).join(',')}`);
    evidence.push('local-abi-match-is-not-contract-identity-or-parameter-proof');
    if (!method) method = catalogMatches.map(m=>m.signature).join(' / ');
  }
  evidence.push(from===txFrom?'source-from-and-net-token-transfers-checked':'monitored-wallet-and-sender-are-distinct');
  let sourceSpend = null;
  try { if (sourceAmount != null && payment?.decimals != null) sourceSpend = formatUnitsExact(BigInt(sourceAmount), payment.decimals); } catch { /* Keep the raw value available. */ }
  const assetChanges=[...transfers].filter(([,amount])=>amount!==0n).map(([asset,amount])=>({asset,amount:amount.toString()}));
  const publicRoles=plan?.kind==='catalog-inferred' ? Object.fromEntries(Object.entries(plan.roles).map(([key,indices])=>[key,[...new Set(indices.map(i=>plan.paths[i][0]))]])) : null;
  return { public: { chainId, sourceTxHash: txHash.toLowerCase(), sourceFrom: txFrom, monitoredWallet: from, entry: to, sourceValue: value.toString(), sourceAmount, sourceSpend, selector: input.slice(0, 10), sourceCalldata: input, token, payment, protocol, method, assetChanges,
    catalogMatches, inferredRoles:publicRoles, inferredNested:plan?.kind==='catalog-inferred' && plan.paths.some(p=>p.length>1), inferredFeeRatio:plan?.kind==='catalog-inferred' ? plan.amountRatio : null, canExecute: reasons.length === 0 && !!plan, canSell: reasons.length === 0 && ['asciienv','rhfun','fourclassic','flap'].includes(plan?.kind), reasons, evidence }, plan: reasons.length === 0 ? plan : null };
}

export function buildSell(plan, amount, minOut) {
  if (plan.kind === 'asciienv') return {to:plan.to,value:0n,
    data:ascii.encodeFunctionData('sell',[plan.token,amount,minOut,BigInt(Math.floor(Date.now()/1000)+300)])};
  if (plan.kind === 'rhfun') return {to:plan.to,value:0n,
    data:rh.encodeFunctionData('sellExactIn(address,uint256,uint256)',[plan.token,amount,minOut])};
  throw new RuntimeError('UNSUPPORTED_ROUTE','No verified sell route for this launchpad');
}

export function buildBuy(plan, amount, minOut) {
  if (plan.kind === 'catalog-inferred') return buildCatalogBuy(plan,amount,minOut,plan.recipient);
  if (plan.kind === 'asciienv') return {to:plan.to,value:amount,
    data:ascii.encodeFunctionData('buy',[plan.token,minOut,BigInt(Math.floor(Date.now()/1000)+300)])};
  if (plan.kind === 'fistgen-zap') return { to: plan.to, value: amount,
    data: fistgen.encodeFunctionData('buyWithBNB', [plan.token, minOut, plan.recipient, BigInt(Math.floor(Date.now() / 1000) + 300)]) };
  if (plan.kind === 'openfour') return { to: plan.to, value: plan.payment.kind === 'native' ? amount : 0n,
    data: four.encodeFunctionData('buyByBudget', [plan.token, amount, minOut, 0n, '0x']) };
  if (plan.kind === 'rhfun') {
    const signature = plan.withReferrer ? 'buyExactIn(address,uint256,address)' : 'buyExactIn(address,uint256)';
    return { to: plan.to, value: amount, data: rh.encodeFunctionData(signature, plan.withReferrer ? [plan.token, minOut, ZERO] : [plan.token, minOut]) };
  }
  if (plan.kind === 'inferred-buy') return { to: plan.to, value: plan.payment.kind === 'native' ? amount : 0n,
    data: generic.encodeFunctionData(plan.signature, [plan.token, amount, minOut, plan.recipient, ...(plan.proof ? ['0x'] : [])]) };
  if (plan.kind === 'inferred-static-words') {
    const words = [...plan.words];
    words[plan.roles.token] = plan.token.slice(2).padStart(64, '0');
    words[plan.roles.recipient] = plan.recipient.slice(2).toLowerCase().padStart(64, '0');
    words[plan.roles.amount] = amount.toString(16).padStart(64, '0');
    words[plan.roles.minOut] = minOut.toString(16).padStart(64, '0');
    return { to: plan.to, value: plan.payment.kind === 'native' ? amount : 0n, data: `${plan.selector}${words.join('')}` };
  }
  throw new RuntimeError('UNSUPPORTED_ROUTE', 'No supported buy route');
}

// Four static arguments can be mapped without the function name when the
// exact same layout is corroborated by independent buys and asset flows.
async function inferStaticWords(pool, { tx, receipt, txHash, token, code, storage, sampleTxHashes }) {
  const input = tx.input ?? tx.data ?? '';
  if (!token || !/^0x[0-9a-fA-F]{264}$/.test(input) || !sampleTxHashes.length) return null;
  const selector = input.slice(0, 10).toLowerCase();
  let implementationCode = code;
  if (storage && quantity(storage) !== 0n) implementationCode = await pool.call('eth_getCode', [topicAddress(storage), 'latest']);
  if (!implementationCode || !hasPush4(implementationCode, selector)) return null;
  const samples = [[tx, receipt, txHash.toLowerCase()]];
  for (const hash of [...new Set(sampleTxHashes.map(h => h.toLowerCase()))].filter(h => h !== txHash.toLowerCase())) {
    try {
      const [t, r] = await Promise.all([pool.call('eth_getTransactionByHash', [hash]), pool.call('eth_getTransactionReceipt', [hash])]);
      if (t && r && t.hash?.toLowerCase() === hash && r.transactionHash?.toLowerCase() === hash && quantity(r.status) === 1n) samples.push([t, r, hash]);
    } catch { /* Optional evidence. */ }
  }
  const evidence = [];
  let inferredRoles = null, payment = null, originalWords = null;
  const distinctAmounts = new Set(), distinctMinimums = new Set();
  for (const [sample, rec, hash] of samples) {
    let result = null;
    try {
      const data = sample.input ?? sample.data ?? '';
      if (!sample.from || !sample.to || norm(sample.to) !== norm(tx.to) || data.slice(0, 10).toLowerCase() !== selector || !/^0x[0-9a-fA-F]{264}$/.test(data)) continue;
      const sender = norm(sample.from), target = norm(sample.to);
      const words = data.slice(10).match(/.{64}/g).map(w => w.toLowerCase());
      const nums = words.map(w => BigInt(`0x${w}`));
      const changes = new Map(), direct = new Map();
      for (const log of rec.logs ?? []) {
        if (log.topics?.length !== 3 || log.topics[0].toLowerCase() !== TRANSFER || !/^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) continue;
        const asset = norm(log.address), from = topicAddress(log.topics[1]), to = topicAddress(log.topics[2]), amount = quantity(log.data);
        changes.set(asset, (changes.get(asset) ?? 0n) + (to === sender ? amount : 0n) - (from === sender ? amount : 0n));
        if (from === sender && to === target) direct.set(asset, (direct.get(asset) ?? 0n) + amount);
      }
      const received = changes.get(token) ?? 0n;
      const spent = [...changes].filter(([a, n]) => a !== token && n < 0n);
      const value = quantity(sample.value);
      let asset, amount;
      if (value > 0n && spent.length === 0) { asset = { kind: 'native', token: null, decimals: 18 }; amount = value; }
      else if (value === 0n && spent.length === 1 && direct.get(spent[0][0]) === -spent[0][1]) {
        asset = { kind: 'erc20', token: spent[0][0], decimals: null }; amount = -spent[0][1];
      } else continue;
      const candidates = { token: [], recipient: [], amount: [], minOut: [] };
      for (let i = 0; i < words.length; i++) {
        if (words[i] === token.slice(2).padStart(64, '0')) candidates.token.push(i);
        if (words[i] === sender.slice(2).padStart(64, '0')) candidates.recipient.push(i);
        if (nums[i] === amount) candidates.amount.push(i);
      }
      if (received <= 0n || Object.values(candidates).slice(0, 3).some(a => a.length !== 1)) continue;
      const used = new Set([candidates.token[0], candidates.recipient[0], candidates.amount[0]]);
      if (used.size !== 3) continue;
      const leftover = [0, 1, 2, 3].filter(i => !used.has(i));
      if (leftover.length !== 1 || nums[leftover[0]] > received) continue;
      const roles = { token: candidates.token[0], recipient: candidates.recipient[0], amount: candidates.amount[0], minOut: leftover[0] };
      result = { roles, asset, amount, minOut:nums[leftover[0]], words };
    } catch { result = null; }
    if (!result) { if (hash === txHash.toLowerCase()) return null; continue; }
    if (inferredRoles && (JSON.stringify(inferredRoles) !== JSON.stringify(result.roles) ||
        payment.kind !== result.asset.kind || payment.token !== result.asset.token)) continue;
    inferredRoles = result.roles; payment = result.asset;
    distinctAmounts.add(result.amount.toString()); distinctMinimums.add(result.minOut.toString()); evidence.push(hash);
    if (hash === txHash.toLowerCase()) originalWords = result.words;
  }
  if (!originalWords || evidence.length < 2 || distinctAmounts.size < 2) return null;
  const to = norm(tx.to);
  return { method: `${selector} (四个静态参数推断)`, sourceAmount: BigInt(`0x${originalWords[inferredRoles.amount]}`).toString(), payment,
    plan: { kind: 'inferred-static-words', to, token, payment, spender: to, selector, words: originalWords, roles: inferredRoles },
    evidence: [`multi-sample-count:${evidence.length}`, `sample-tx-hashes:${evidence.join(',')}`, `inferred-word-roles:${JSON.stringify(inferredRoles)}`,
      'implementation-contains-selector', 'amount-token-recipient-and-minout-cross-checked', 'launchpad-identity-unverified'] };
}

async function inferGeneric(pool, { tx, receipt, txHash, token, code, storage, sampleTxHashes }) {
  const selector = (tx.input ?? tx.data ?? '').slice(0, 10).toLowerCase();
  const signature = genericFunctions.find(s => generic.getFunction(s).selector.toLowerCase() === selector);
  if (!token || !signature) return null;
  const hashes = [...new Set(sampleTxHashes.map(h => h.toLowerCase()).filter(h => h !== txHash.toLowerCase()))];
  let implementationCode = code;
  if (storage && quantity(storage) !== 0n) implementationCode = await pool.call('eth_getCode', [topicAddress(storage), 'latest']);
  if (!implementationCode || !hasPush4(implementationCode, selector)) return null;
  const samples = [[tx, receipt, txHash.toLowerCase()]];
  for (const hash of hashes) {
    try {
      const [t, r] = await Promise.all([pool.call('eth_getTransactionByHash', [hash]), pool.call('eth_getTransactionReceipt', [hash])]);
      if (t && r && t.hash?.toLowerCase() === hash && r.transactionHash?.toLowerCase() === hash && quantity(r.status) === 1n) samples.push([t, r, hash]);
    } catch { /* A candidate is optional evidence, not a requirement. */ }
  }
  let payment = null;
  const amounts = new Set(), accepted = [];
  function inspect(t, r) {
    if (!t.from || !t.to || norm(t.to) !== norm(tx.to)) return null;
    const sender = norm(t.from), target = norm(t.to);
    let decoded;
    try { decoded = generic.parseTransaction({ data: t.input ?? t.data, value: quantity(t.value) }); } catch { return null; }
    if (decoded?.signature !== signature || generic.encodeFunctionData(signature, [...decoded.args]).toLowerCase() !== (t.input ?? t.data).toLowerCase()) return null;
    if (decoded.args.length === 5 && decoded.args.proof !== '0x') return null;
    if (!decoded || norm(decoded.args.token) !== token || norm(decoded.args.recipient) !== sender || decoded.args.amountIn <= 0n) return null;
    const changes = new Map(), directPayments = new Map();
    for (const log of r.logs ?? []) {
      if (log.topics?.length !== 3 || log.topics[0].toLowerCase() !== TRANSFER || !/^0x[0-9a-fA-F]{64}$/.test(log.data ?? '')) continue;
      const asset = norm(log.address), from = topicAddress(log.topics[1]), to = topicAddress(log.topics[2]), n = quantity(log.data);
      changes.set(asset, (changes.get(asset) ?? 0n) + (to === sender ? n : 0n) - (from === sender ? n : 0n));
      if (from === sender && to === target) directPayments.set(asset, (directPayments.get(asset) ?? 0n) + n);
    }
    const received = changes.get(token) ?? 0n;
    if (received <= 0n || decoded.args.minOut > received) return null;
    let asset;
    if (quantity(t.value) === decoded.args.amountIn && quantity(t.value) > 0n && ![...changes].some(([a, n]) => a !== token && n < 0n)) asset = { kind: 'native', token: null, decimals: 18 };
    else if (quantity(t.value) === 0n) {
      const spent = [...changes].filter(([a, n]) => a !== token && n < 0n);
      if (spent.length !== 1 || -spent[0][1] !== decoded.args.amountIn || directPayments.get(spent[0][0]) !== decoded.args.amountIn) return null;
      asset = { kind: 'erc20', token: spent[0][0], decimals: null };
    } else return null;
    return { asset, amount: decoded.args.amountIn, minOut: decoded.args.minOut };
  }
  for (const [t, r, hash] of samples) {
    let item;
    try { item = inspect(t, r); } catch { item = null; }
    if (!item || (payment && (payment.kind !== item.asset.kind || payment.token !== item.asset.token))) {
      if (hash === txHash.toLowerCase()) return null;
      continue;
    }
    payment = item.asset; amounts.add(item.amount.toString()); accepted.push(hash);
  }
  if (!accepted.includes(txHash.toLowerCase())) return null;
  const to = norm(tx.to);
  const sourceAmount = generic.parseTransaction({ data: tx.input ?? tx.data }).args.amountIn.toString();
  return { method: signature, sourceAmount, payment, plan: { kind: 'inferred-buy', signature, proof: signature.endsWith(',bytes)'), to, token, payment, spender: to },
    evidence: [`multi-sample-count:${accepted.length}`, `sample-tx-hashes:${accepted.join(',')}`, `candidate-abi:${signature}; roles:token,amountIn,minOut,recipient${signature.endsWith(',bytes)') ? ',empty-proof' : ''}`, 'implementation-contains-selector', 'amount-token-recipient-and-minout-cross-checked', 'launchpad-identity-unverified'] };
}

async function nearbySamples(pool, tx, sourceHash) {
  if (!tx.blockNumber || !tx.to) return [];
  let number;
  try { number = BigInt(tx.blockNumber); } catch { return []; }
  const selector = (tx.input ?? tx.data ?? '').slice(0, 10).toLowerCase(), found = [];
  for (const blockNumber of [number, number > 0n ? number - 1n : number]) {
    let block;
    try { block = await pool.call('eth_getBlockByNumber', [`0x${blockNumber.toString(16)}`, true]); } catch { continue; }
    for (const item of block?.transactions ?? []) {
      if (typeof item !== 'object' || !item.to || item.to.toLowerCase() !== tx.to.toLowerCase() || (item.input ?? item.data ?? '').slice(0, 10).toLowerCase() !== selector || !/^0x[0-9a-fA-F]{64}$/.test(item.hash ?? '') || item.hash.toLowerCase() === sourceHash.toLowerCase()) continue;
      if (!found.includes(item.hash.toLowerCase())) found.push(item.hash.toLowerCase());
      if (found.length >= 4) return found;
    }
  }
  return found;
}

async function findOrdinaryBuy(pool, { chainId, tx, txHash, token }) {
  let number;
  try { number = BigInt(tx.blockNumber); } catch { return null; }
  let inspected = 0;
  for (const blockNumber of [number, number + 1n]) {
    let block;
    try { block = await pool.call('eth_getBlockByNumber', [`0x${blockNumber.toString(16)}`, true]); } catch { continue; }
    for (const candidate of block?.transactions ?? []) {
      const input = candidate?.input ?? candidate?.data ?? '';
      if (typeof candidate !== 'object' || candidate.to?.toLowerCase() !== tx.to.toLowerCase() ||
          !/^0x[0-9a-fA-F]{64}$/.test(candidate.hash ?? '') || candidate.hash.toLowerCase() === txHash.toLowerCase() ||
          CREATE_BUY_SELECTORS.has(input.slice(0, 10).toLowerCase()) || !input.toLowerCase().includes(token.slice(2))) continue;
      if (++inspected > 4) return null;
      try {
        const result = await analyzeTransaction(pool, { chainId, txHash:candidate.hash, token, allowLaunchSearch:false });
        if (result.public.canExecute && result.plan) return result;
      } catch { /* Try another bounded candidate. */ }
    }
  }
  return null;
}

function openFourEventPlan({ logs, token, from, txFrom, to, transfers, value }) {
  const events = [];
  for (const log of logs ?? []) {
    if (norm(log.address) !== FOUR_CORE) continue;
    try { const ev = four.parseLog(log); if (ev?.name === 'TradeExecuted') events.push(ev); } catch {}
  }
  const actors = new Set([from, txFrom, to].filter(Boolean));
  const matching = events.filter(e => norm(e.args.token) === token && e.args.isBuy && actors.has(norm(e.args.trader)));
  if (matching.length !== 1) return null;
  const quote = norm(matching[0].args.quoteAsset);
  const amount = matching[0].args.traderQuoteAmount;
  if (amount <= 0n) return null;
  let payment = null;
  if (quote === WBNB && (value > 0n || (transfers.get(WBNB) ?? 0n) < 0n)) {
    payment = { kind: 'native', token: null, decimals: 18 };
  } else if (quote !== ZERO && quote !== token && (transfers.get(quote) ?? 0n) < 0n) {
    payment = { kind: 'erc20', token: quote, decimals: null };
  }
  if (!payment) return null;
  return { sourceAmount: amount.toString(), payment, plan: { kind: 'openfour', to: FOUR_CORE, token, payment, spender: FOUR_CORE } };
}

async function findProxyBypassBuy(pool, { chainId, tx, receipt, txHash, token, to, from }) {
  let number;
  try { number = BigInt(tx.blockNumber); } catch { return null; }
  // Identify non-router contracts that transferred the target token in this transaction (likely the real launchpad).
  const senders = new Set();
  for (const log of receipt.logs ?? []) {
    if (log.topics?.length !== 3 || log.topics[0].toLowerCase() !== TRANSFER || norm(log.address) !== token) continue;
    const sender = topicAddress(log.topics[1]);
    if (sender && sender !== ZERO && sender !== to && sender !== from) senders.add(sender);
  }
  if (!senders.size) return null;
  let inspected = 0;
  for (const blockNumber of [number, number > 0n ? number - 1n : number, number + 1n]) {
    let block;
    try { block = await pool.call('eth_getBlockByNumber', [`0x${blockNumber.toString(16)}`, true]); } catch { continue; }
    for (const candidate of block?.transactions ?? []) {
      const target = candidate?.to?.toLowerCase();
      const input = candidate?.input ?? candidate?.data ?? '';
      if (typeof candidate !== 'object' || !target || !senders.has(target) ||
          !/^0x[0-9a-fA-F]{64}$/.test(candidate.hash ?? '') || candidate.hash.toLowerCase() === txHash.toLowerCase() ||
          CREATE_BUY_SELECTORS.has(input.slice(0, 10).toLowerCase())) continue;
      if (++inspected > 4) return null;
      try {
        const result = await analyzeTransaction(pool, { chainId, txHash: candidate.hash, token, allowLaunchSearch: false });
        if (result.public.canExecute && result.plan) return result;
      } catch { /* Try another bounded candidate. */ }
    }
  }
  return null;
}
