import { Interface } from 'ethers';
import { readFileSync } from 'node:fs';

// Signatures are recognition hints from local historical ABI files, not proof
// of contract identity or permission to replay a transaction.
const rawEntries = [
  ['common layout','function buy(address token)'],
  ['common layout','function buy(address token,uint256 arg1)'],
  ['common layout','function buyToken(address token,uint256 amount,uint256 minimum)'],
  ['common layout','function buyToken(address token,uint256 arg1)'],
  ['common layout','function purchase(address token,uint256 amount,uint256 minimum)'],
  ['common layout','function purchase(address token,uint256 arg1)'],
  ['common layout','function buyExactETH(address token,uint256 minimum,address recipient)'],
  ['common layout','function buyExactETH(address token,uint256 minimum)'],
  ['FullFun/adapter.mjs','function buy(uint256 poolId,uint256 amountIn,uint256 minAmountOut)'],
  ['Elysium/ASCIIENV/adapter.mjs','function buy(address token,uint256 minOut,uint256 deadline)'],
  ['Elysium/ASCIIENV/adapter.mjs','function sell(address token,uint256 amount,uint256 minOut,uint256 deadline)'],
  ['Elysium/CorePad/buyer-core.mjs; VibeVibe-mainnet/abis.js','function buy(uint256 minTokensOut,uint256 deadline)'],
  ['VibeVibe-mainnet/abis.js','function buyExactIn(uint256 maxPairIn,uint256 minNetOut,address recipient,uint256 deadline)'],
  ['FourMemeAgent/core.mjs','function buyByBudget(address token,uint256 maxPayAmount,uint256 minAmountOut,uint256 options,bytes proof)'],
  ['Four.meme manager ABI','function purchaseTokenAMAP(address token,uint256 funds,uint256 minAmount)'],
  ['Four.meme manager ABI','function buyTokenAMAP(address token,uint256 funds,uint256 minAmount)'],
  ['Four.meme manager ABI','function saleToken(address token,uint256 amount)'],
  ['Four.meme manager ABI','function sellToken(address token,uint256 amount)'],
  ['RHdotfun/abi.js','function buyExactIn(uint256 minOut,address referrer)'],
  ['RHdotfun/abi.js','function buyExactIn(address token,uint256 minOut)'],
  ['RHdotfun/abi.js; arc/launchpads/abis.js','function buyExactIn(address token,uint256 minOut,address referrer)'],
  ['arc/launchpads/abis.js','function buyExactInWithRecipient(address token,address recipient,uint256 minOut,address referrer)'],
  ['RHdotfun/abi.js','function buyExactOut(uint256 amount,uint256 maximum,address referrer)'],
  ['RHdotfun/abi.js','function buyExactOut(address token,uint256 amount,uint256 maximum)'],
  ['RHdotfun/abi.js; arc/launchpads/abis.js','function buyExactOut(address token,uint256 amount,uint256 maximum,address referrer)'],
  ['RHdotfun/abi.js','function sellExactIn(uint256 amount,uint256 minimum,address referrer)'],
  ['RHdotfun/abi.js','function sellExactIn(address token,uint256 amount,uint256 minimum)'],
  ['RHdotfun/abi.js; arc/launchpads/abis.js','function sellExactIn(address token,uint256 amount,uint256 minimum,address referrer)'],
  ['RHdotfun/abi.js','function sellExactOut(uint256 maximum,uint256 amount,address referrer)'],
  ['RHdotfun/abi.js','function sellExactOut(address token,uint256 maximum,uint256 amount)'],
  ['RHdotfun/abi.js','function sellExactOut(address token,uint256 amount,uint256 maximum,address referrer)'],
  ['Runup/fixed-abi.json','function buy(uint256 maximum,uint256 minimum,address recipient,uint256 deadline,bool expectedActive)'],
  ['Runup/fixed-abi.json','function sell(uint256 input,uint256 minimum,address recipient,uint256 deadline,bool expectedActive)'],
  ['ARCv2/flipt.fun/abi.js','function buy(address token,uint256 amount,uint256 minimum)'],
  ['arc/launchpads/abis.js','function buyTokens(address token,uint256 amount,uint256 minimum)'],
  ['arc/launchpads/abis.js','function sellTokens(address token,uint256 amount,uint256 minimum)'],
  ['arc/launchpads/abis.js','function buyTokens(uint256 minimum)'],
  ['arc/launchpads/abis.js','function sellTokens(uint256 amount,uint256 minimum)'],
  ['arc/launchpads/abis.js','function buy(uint256 minimum)'],
  ['arc/launchpads/abis.js','function buy(uint256 minimum,address recipient)'],
  ['arc/launchpads/abis.js; Unipeg/abi.js','function buy(uint256 arg0,uint256 arg1)'],
  ['arc/launchpads/abis.js; Unipeg/abi.js','function sell(uint256 amount,uint256 minimum)'],
  ['arc/launchpads/abis.js','function buyExactNative(address token,uint256 minimum,address recipient)'],
  ['StonkSafeLaunch/preflight-buy.js','function buyEth(uint256 id,uint256 minTokensOut,bytes32 ref,address recipient)'],
  ['StonkBrokers/hot-path.js','function buy(uint256 minTokensOut,bytes32 refCode)'],
  ['StonkBrokers/hot-path.js','function buyWithQuote(uint256 quoteIn,uint256 minTokensOut,bytes32 refCode)'],
  ['Candle/trade.js','function buyWithQuote(uint256 quoteIn,uint256 minTokensOut)'],
  ['Potato/core.js','function swapExactInput(address token,bool buy,uint256 amount,uint256 minimum,uint256 deadline)'],
  ['Flap portal ABI','function swapExactInput((address inputToken,address outputToken,uint256 inputAmount,uint256 minOutputAmount,bytes permitData) params)'],
  ['generic ABI','function buy(address token,uint256 amountIn,uint256 minOut,address recipient)'],
  ['generic ABI','function buy(address token,uint256 amountIn,uint256 minOut,address recipient,uint256 deadline)'],
  ['FistGen','function buyWithBNB(address token,uint256 minOut,address recipient,uint256 deadline)'],
  ['generic ABI','function buyExactIn(address token,uint256 amountIn,uint256 minOut,address recipient)'],
  ['generic ABI','function buy(address token,uint256 amountIn,uint256 minOut,address recipient,bytes proof)'],
  ['Relay Depository','function depositNative(address depositor,bytes32 id)'],
  ['Relay Depository','function depositErc20(address depositor,address token,uint256 amount,bytes32 id)'],
  ['Relay Depository','function depositErc20(address depositor,address token,bytes32 id)'],
  ['Relay Depository','function depositERC20(address depositor,address token,uint256 amount,bytes32 id)'],
  ['Relay Depository','function depositERC20(address depositor,address token,bytes32 id)'],
  ['Uniswap UniversalRouter','function execute(bytes commands,bytes[] inputs,uint256 deadline)'],
  ['Uniswap UniversalRouter','function execute(bytes commands,bytes[] inputs)'],
  ['Multicall','function multicall(uint256 deadline,bytes[] data)'],
  ['Multicall','function multicall(bytes[] data)'],
  ['Common Contract','function claim(address account)'],
  ['Common Contract','function claim()'],
  ['Common Contract','function claim(uint256 amount)'],
  ['Common Contract','function claim(address to,uint256 amount)'],
  ['Common Contract','function claimNFT()'],
  ['Common Contract','function claimMint()'],
  ['Common Contract','function contribute()'],
  ['Common Contract','function contribute(uint256 amount)'],
  ['Common Contract','function stake(uint256 amount)'],
  ['Common Contract','function stake()'],
  ['Common Mint','function mint()'],
  ['Common Mint','function mint(uint256 quantity)'],
  ['Common Mint','function mint(address to)'],
  ['Common Mint','function mint(address to,uint256 quantity)'],
  ['Common Mint','function mint(uint256 id,uint256 amount)'],
  ['Common Mint','function mint(address to,uint256 id,uint256 amount)'],
  ['Common Mint','function mint(address to,uint256 id,uint256 amount,bytes data)'],
  ['Common Mint','function publicMint()'],
  ['Common Mint','function publicMint(uint256 quantity)'],
  ['Common Mint','function publicMint(address to,uint256 quantity)'],
  ['Common Mint','function freeMint()'],
  ['Common Mint','function freeMint(uint256 quantity)'],
  ['Common Mint','function freeMint(address to)'],
  ['Common Mint','function safeMint(address to)'],
  ['Common Mint','function safeMint(address to,uint256 tokenId)'],
  ['Common Mint','function batchMint(uint256 quantity)'],
  ['Common Mint','function batchMint(address to,uint256 quantity)'],
  ['Common Mint','function mintBatch(uint256 quantity)'],
  ['Common Mint','function mintBatch(address to,uint256 quantity)'],
  ['Common Mint','function mintTo(address to)'],
  ['Common Mint','function mintTo(address to,uint256 quantity)'],
  ['Common Mint','function mintNFT()'],
  ['Common Mint','function mintNFT(uint256 quantity)'],
  ['Common Mint','function mintPublic()'],
  ['Common Mint','function mintPublic(uint256 quantity)'],
  ['Common Mint','function mintTokens(uint256 quantity)'],
  ['Common Mint','function mintMany(uint256 quantity)'],
  ['Common Mint','function mintWithETH()'],
  ['Common Mint','function mintWithETH(uint256 quantity)'],
  ['Common Mint','function reserve()'],
  ['Common Mint','function reserve(uint256 quantity)'],
  ['Common Mint','function reserveMint()'],
  ['Common Mint','function reserveMint(uint256 quantity)'],
  ['Common Mint','function purchase()'],
  ['Common Mint','function purchase(uint256 quantity)'],
  ['Common Mint','function purchase(address to,uint256 quantity)'],
  ['Common Mint','function buy(uint256 quantity)']
].map(([source,abi])=>{const iface=new Interface([abi]); const fragment=iface.fragments[0]; return {source,iface,fragment,signature:fragment.format('sighash'),selector:fragment.selector.toLowerCase()};});

const entries=[];
for(const item of rawEntries) {
  const existing=entries.find(x=>x.signature===item.signature);
  if(!existing) entries.push({...item,names:item.fragment.inputs.map(p=>p.name?[p.name]:[])});
  else {
    existing.source=[...new Set([existing.source,item.source])].join('; ');
    existing.names=existing.names.map((names,i)=>[...new Set([...names,item.fragment.inputs[i].name].filter(Boolean))]);
  }
}

const generated=JSON.parse(readFileSync(new URL('./signature-catalog.generated.json',import.meta.url),'utf8'));
if(generated.version!==1 || !Array.isArray(generated.entries)) throw Error('Invalid local ABI catalog');
for(const item of generated.entries) {
  const iface=new Interface([item.abi]), fragment=iface.fragments[0], signature=fragment.format('sighash');
  if(signature!==item.signature) throw Error('Local ABI catalog signature mismatch');
  const existing=entries.find(x=>x.signature===signature);
  if(existing) {
    existing.source=[...new Set([existing.source,...item.sources])].join('; ');
    existing.names=existing.fragment.inputs.map((input,i)=>[...new Set([...(existing.names?.[i] ?? []),...(item.names?.[i] ?? [])].filter(Boolean))]);
  } else entries.push({source:item.sources.join('; '),iface,fragment,signature,selector:fragment.selector.toLowerCase(),names:item.names});
}

function plain(value) {
  if(typeof value==='bigint') return value.toString();
  if(Array.isArray(value)) return Array.from(value,plain);
  return value;
}
export function decodeCatalog(input) {
  if(typeof input!=='string' || !/^0x(?:[0-9a-fA-F]{2})+$/.test(input) || input.length<10) return [];
  const matches=[];
  for(const item of entries) {
    if(item.selector!==input.slice(0,10).toLowerCase()) continue;
    try {
      const values=item.iface.decodeFunctionData(item.fragment,input);
      if(item.iface.encodeFunctionData(item.fragment,values).toLowerCase()!==input.toLowerCase()) continue;
      matches.push({signature:item.signature,source:item.source,args:item.fragment.inputs.map((p,i)=>({name:item.names?.[i]?.length>1 ? `arg${i}` : (item.names?.[i]?.[0] || p.name || `arg${i}`),nameCandidates:item.names?.[i] ?? [],type:p.format('sighash'),value:plain(values[i])}))});
    } catch { /* Malformed or colliding calldata. */ }
  }
  return matches;
}

function formatArgValue(arg) {
  const v = arg?.value;
  if (typeof v === 'string') {
    if (/^0x[0-9a-fA-F]{40}$/.test(v)) return `${v.slice(0, 6)}…${v.slice(-4)}`;
    if (/^0x[0-9a-fA-F]{16,}$/.test(v)) return `${v.slice(0, 10)}…(${(v.length - 2) / 2}B)`;
    if (v.length > 24) return `${v.slice(0, 18)}…`;
    return v;
  }
  if (Array.isArray(v)) return `[${v.length}]`;
  return String(v ?? '');
}

export function formatArgsSummary(args) {
  if (!Array.isArray(args) || !args.length) return '';
  return args.slice(0, 4).map(arg => {
    const val = formatArgValue(arg);
    const label = arg.name && !/^arg\d+$/.test(arg.name) ? `${arg.name}=` : '';
    return `${label}${val}`;
  }).join(', ') + (args.length > 4 ? `, +${args.length - 4}` : '');
}

const remoteSelectorCache = new Map();

async function lookupRemoteSignatures(selector, fetchImpl = globalThis.fetch) {
  if (remoteSelectorCache.has(selector)) return remoteSelectorCache.get(selector);
  if (typeof fetchImpl !== 'function') return [];
  try {
    const url = `https://api.openchain.xyz/signature-database/v1/lookup?function=${encodeURIComponent(selector)}&filter=true`;
    const res = await fetchImpl(url, { signal: AbortSignal.timeout(1500) });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const body = await res.json();
    const rows = body?.result?.function?.[selector] ?? [];
    const sigs = [...new Set(rows.map(r => r?.name).filter(s => typeof s === 'string' && /^[A-Za-z_][A-Za-z0-9_]*\(.*\)$/.test(s)))];
    if (remoteSelectorCache.size >= 512) remoteSelectorCache.delete(remoteSelectorCache.keys().next().value);
    remoteSelectorCache.set(selector, sigs);
    return sigs;
  } catch {
    return [];
  }
}

function tryDecodeSignature(signature, input) {
  try {
    const iface = new Interface([`function ${signature}`]);
    const fragment = iface.fragments[0];
    if (!fragment || fragment.selector.toLowerCase() !== input.slice(0, 10).toLowerCase()) return null;
    const values = iface.decodeFunctionData(fragment, input);
    if (iface.encodeFunctionData(fragment, values).toLowerCase() !== input.toLowerCase()) return null;
    return {
      signature: fragment.format('sighash'),
      source: 'openchain',
      args: fragment.inputs.map((p, i) => ({ name: p.name || `arg${i}`, nameCandidates: [], type: p.format('sighash'), value: plain(values[i]) }))
    };
  } catch {
    return null;
  }
}

export async function resolveMethodSignature(input, { allowRemote = false, fetchImpl = globalThis.fetch } = {}) {
  if (typeof input !== 'string' || !/^0x(?:[0-9a-fA-F]{2})+$/.test(input) || input.length < 10) return null;
  const selector = input.slice(0, 10).toLowerCase();
  const local = input.length <= 16384 ? decodeCatalog(input) : [];
  if (local.length === 1) {
    return { selector, signature: local[0].signature, args: local[0].args, argsSummary: formatArgsSummary(local[0].args), source: 'local', conflictCount: 0 };
  }
  if (local.length > 1) {
    const unique = [...new Set(local.map(m => m.signature))];
    return { selector, signature: unique[0], args: local[0].args, argsSummary: unique.length === 1 ? formatArgsSummary(local[0].args) : '', source: 'local', conflictCount: unique.length > 1 ? unique.length : 0 };
  }
  if (!allowRemote || input.length > 16384) return null;
  const remoteSigs = await lookupRemoteSignatures(selector, fetchImpl);
  const decoded = remoteSigs.map(sig => tryDecodeSignature(sig, input)).filter(Boolean);
  if (!decoded.length) return null;
  const preferred = decoded.find(d => /^(mint|publicMint|freeMint|safeMint|batchMint|mintBatch|claim|reserve|buy|purchase|swap)/i.test(d.signature)) ?? decoded[0];
  return {
    selector,
    signature: preferred.signature,
    args: preferred.args,
    argsSummary: formatArgsSummary(preferred.args),
    source: 'openchain',
    conflictCount: 0
  };
}
