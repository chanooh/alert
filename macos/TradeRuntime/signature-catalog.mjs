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
  ['Common Contract','function contribute()'],
  ['Common Contract','function contribute(uint256 amount)'],
  ['Common Contract','function stake(uint256 amount)'],
  ['Common Contract','function stake()']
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
