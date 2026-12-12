import { Interface, getAddress } from 'ethers';
import { RuntimeError } from './rpc.mjs';

const norm=x=>getAddress(x).toLowerCase();
const normalized=x=>String(x).toLowerCase().replace(/^_+|[^a-z0-9]/g,'');
const kind=name=>{
  const n=normalized(name);
  if(/^(deadline|expiry|expiration|expiresat|validuntil|endtime)$/.test(n)) return 'deadline';
  if(/^(min(out|amount|tokens|token|net|eth|usdc|quote|arc|collateral)|amountoutmin|minimum|slippagelimit)/.test(n)) return 'minimum';
  if(/^(amount|amountin|inputamount|maxpayamount|maxpairin|maxtotalcost|quotein|usdcin|funds|maximum)$/.test(n)) return 'amount';
  if(/^(id|poolid|marketid|options|option|flags|mode|preset|presetid|profile|profileid)$/.test(n)) return 'constant';
  if(/^(recipient|receiver|beneficiary|to)$/.test(n)) return 'recipient';
  if(/^(referrer|tradereferrer|ref|refcode)$/.test(n)) return 'referrer';
  return null;
};
function semantic(arg) {
  const names=(arg.nameCandidates?.length?arg.nameCandidates:[arg.name]).map(kind).filter(Boolean);
  const types=[...new Set(names)]; return types.length===1?types[0]:types.includes('constant')?'ambiguous-constant':null;
}
function sourceTime(block) {
  try { return block?.timestamp == null ? null : BigInt(block.timestamp); } catch {return null;}
}

export async function inferCatalogPlan(pool,{matches,tx,token,from,txFrom=from,transfers}) {
  if(!token || matches.length!==1) return null;
  const match=matches[0], name=match.signature.slice(0,match.signature.indexOf('('));
  if(!/^(?:buy(?:ExactIn|ExactInWithRecipient|ExactNative|ExactETH|Eth|Token|Tokens|WithQuote|TokenAMAP|ByBudget)?|purchase(?:TokenAMAP)?|swapExactInput)$/i.test(name)) return null;
  let args=match.args, paths=args.map((_,i)=>[i]);
  const tupleSwap=match.signature==='swapExactInput((address,address,uint256,uint256,bytes))';
  if(tupleSwap) {
    if(!Array.isArray(args[0]?.value) || args[0].value.length!==5) return null;
    const [inputToken,outputToken,inputAmount,minOutputAmount,permitData]=args[0].value;
    args=[['inputToken','address',inputToken],['outputToken','address',outputToken],['inputAmount','uint256',inputAmount],['minOutputAmount','uint256',minOutputAmount],['permitData','bytes',permitData]].map(([name,type,value])=>({name,type,value,nameCandidates:[name]}));
    paths=args.map((_,i)=>[0,i]);
  } else if(name.toLowerCase()==='swapexactinput') {
    const direction=args.find(a=>a.type==='bool' && normalized(a.name)==='buy');
    if(!direction || direction.value!==true) return null;
  }
  if(args.some(a=>!(/^(address|uint(?:[0-9]+)?|bool|bytes32|bytes)$/.test(a.type)) || a.type==='bytes' && a.value!=='0x')) return null;
  const value=BigInt(tx.value??0), spent=[...transfers].filter(([asset,n])=>asset!==token && n<0n);
  const received=transfers.get(token)??0n;
  if(received<=0n || value>0n && spent.length || value===0n && spent.length!==1) return null;
  const payment=value>0n?{kind:'native',token:null,decimals:18}:{kind:'erc20',token:spent[0][0],decimals:null};
  const paid=value>0n?value:-spent[0][1];
  const roles={token:[],recipient:[],amount:[],minimum:[],deadline:[],constant:[]}, to=norm(tx.to);
  if(tupleSwap) {
    const expectedInput=payment.kind==='native'?'0x0000000000000000000000000000000000000000':payment.token;
    if(norm(args[0].value)!==expectedInput || norm(args[1].value)!==token) return null;
  }
  let amountRatio=null;
  let blockTime=null;
  if(tx.blockNumber && args.some(a=>a.type.startsWith('uint') && BigInt(a.value)>=1000000000n)) {
    try { blockTime=sourceTime(await pool.call('eth_getBlockByNumber',[tx.blockNumber,false])); } catch { /* Names and other evidence can still establish roles. */ }
  }
  for(let i=0;i<args.length;i++) {
    const a=args[i], hint=semantic(a);
    if(hint==='ambiguous-constant') return null;
    if(a.type==='address') {
      const address=norm(a.value);
      if(address===token) roles.token.push(i);
      else if((address===from || address===txFrom) && hint!=='referrer' && normalized(a.name)!=='inputtoken') roles.recipient.push(i);
      else if(hint==='recipient' && address!==from) return null;
      continue;
    }
    if(!a.type.startsWith('uint')) continue;
    const n=BigInt(a.value), timeMatch=blockTime!==null && n>=blockTime && n<=blockTime+31536000n;
    if(hint==='constant') {roles.constant.push(i); continue;}
    if(hint==='deadline' || timeMatch && hint!=='amount' && hint!=='minimum') {
      if(!timeMatch) return null;
      roles.deadline.push(i); continue;
    }
    if(hint==='amount') {
      if(n!==paid) {
        if(payment.kind!=='native' || n>paid) return null;
        if(n===0n) {roles.constant.push(i); continue;}
        amountRatio={numerator:n.toString(),denominator:paid.toString()};
      }
      roles.amount.push(i); continue;
    }
    if(hint==='minimum') {if(n>received) return null; roles.minimum.push(i); continue;}
    if(n===paid && n>0n) roles.amount.push(i);
  }
  if(['amount','minimum','deadline'].some(role=>roles[role].length>1)) return null;
  // Unresolved words cannot safely be copied or rewritten by their numeric value alone.
  const unknown=args.map((a,i)=>({a,i})).filter(({a,i})=>a.type.startsWith('uint') && ![...roles.amount,...roles.minimum,...roles.deadline,...roles.constant].includes(i));
  const possibleConstant=a=>(a.nameCandidates??[]).some(n=>kind(n)==='constant');
  const possibleMinimum=a=>(a.nameCandidates??[]).some(n=>kind(n)==='minimum');
  const possibleAmount=a=>(a.nameCandidates??[]).some(n=>kind(n)==='amount');
  if(!roles.minimum.length && unknown.length===1 && !possibleConstant(unknown[0].a) && !possibleAmount(unknown[0].a) && possibleMinimum(unknown[0].a) && BigInt(unknown[0].a.value)<=received) roles.minimum.push(unknown[0].i);
  else if(unknown.length) return null;
  if(payment.kind==='erc20' && roles.amount.length!==1) return null;
  return {method:`${match.signature}（历史 ABI 推断）`,sourceAmount:paid.toString(),payment,
    plan:{kind:'catalog-inferred',to,token,payment,spender:to,signature:match.signature,args:match.args.map(a=>a.value),roles,paths,amountRatio},
    evidence:['historical-abi-single-source-inference',`inferred-parameter-roles:${JSON.stringify(roles)}`,...(amountRatio?[`native-fee-ratio-estimate:${amountRatio.numerator}/${amountRatio.denominator}`]:[]),'receipt-token-and-payment-flow-checked','contract-identity-unverified']};
}

export function buildCatalogBuy(plan,amount,minOut,recipient,now=Math.floor(Date.now()/1000)) {
  const iface=new Interface([`function ${plan.signature}`]), values=structuredClone(plan.args);
  const set=(index,value)=>{const path=plan.paths?.[index] ?? [index]; let current=values; for(const part of path.slice(0,-1)) current=current[part]; current[path.at(-1)]=value;};
  const input=plan.amountRatio ? amount*BigInt(plan.amountRatio.numerator)/BigInt(plan.amountRatio.denominator) : amount;
  if(plan.roles.amount.length && input<=0n) throw new RuntimeError('INVALID_AMOUNT','Estimated input amount is zero');
  for(const i of plan.roles.token) set(i,plan.token);
  for(const i of plan.roles.recipient) set(i,recipient);
  for(const i of plan.roles.amount) set(i,input);
  for(const i of plan.roles.minimum) set(i,minOut);
  for(const i of plan.roles.deadline) set(i,BigInt(now)+300n);
  try {return {to:plan.to,value:plan.payment.kind==='native'?amount:0n,data:iface.encodeFunctionData(plan.signature,values)};}
  catch {throw new RuntimeError('UNSUPPORTED_ROUTE','Cannot encode inferred buy parameters');}
}
