import { Interface, getAddress } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { minimumAfterSlippage } from './units.mjs';

export const HELPER='0xf251f83e40a78868fcfa3fa4599dad6494e46034';
export const MANAGERS={1:'0xec4549cadce5da21df6e6422d448034b5233bfbc',2:'0x5c952063c7fc8610ffdb798152d69f0b9550762b'};
export const helper=new Interface([
  'function getTokenInfo(address token) view returns(uint256 version,address tokenManager,address quote,uint256 lastPrice,uint256 tradingFeeRate,uint256 minTradingFee,uint256 launchTime,uint256 offers,uint256 maxOffers,uint256 funds,uint256 maxFunds,bool liquidityAdded)',
  'function tryBuy(address token,uint256 amount,uint256 funds) view returns(address tokenManager,address quote,uint256 estimatedAmount,uint256 estimatedCost,uint256 estimatedFee,uint256 amountMsgValue,uint256 amountApproval,uint256 amountFunds)',
  'function trySell(address token,uint256 amount) view returns(address tokenManager,address quote,uint256 funds,uint256 fee)'
]);
export const managers=new Interface([
  'event TokenPurchase(address token,address account,uint256 amount,uint256 cost)',
  'event TokenPurchase(address token,address account,uint256 price,uint256 amount,uint256 cost,uint256 fee,uint256 offers,uint256 funds)',
  'function purchaseTokenAMAP(address token,uint256 funds,uint256 minAmount) payable',
  'function buyTokenAMAP(address token,uint256 funds,uint256 minAmount) payable',
  'function saleToken(address token,uint256 amount)',
  'function sellToken(address token,uint256 amount)'
]);
const norm=a=>getAddress(a).toLowerCase();
async function query(pool,name,args) {
  const raw=await pool.call('eth_call',[{to:HELPER,data:helper.encodeFunctionData(name,args)},'latest']);
  return helper.decodeFunctionResult(name,raw);
}
export async function fourPlan(pool,{chainId,logs,token,from,transfers,value}) {
  if(chainId!==56 || !token) return null;
  const match=(logs??[]).some(log=>{
    if (!Object.values(MANAGERS).includes(log.address?.toLowerCase())) return false;
    try { const e=managers.parseLog(log); return e?.name==='TokenPurchase' && norm(e.args.token)===token && norm(e.args.account)===from; } catch {return false;}
  });
  if(!match) return null;
  const info=await query(pool,'getTokenInfo',[token]), version=Number(info.version), manager=norm(info.tokenManager), quote=norm(info.quote);
  if(MANAGERS[version]!==manager || info.liquidityAdded) throw new RuntimeError('UNSUPPORTED_ROUTE','Four.meme token is graduated or manager does not match');
  const native=quote==='0x0000000000000000000000000000000000000000';
  if(native && value<=0n || !native && (transfers.get(quote)??0n)>=0n) throw new RuntimeError('UNSUPPORTED_ROUTE','Four.meme source payment could not be established');
  return {kind:'fourclassic',version,to:manager,token,payment:native?{kind:'native',token:null,decimals:18}:{kind:'erc20',token:quote,decimals:null},spender:manager};
}
export async function fourBuy(pool,plan,units,slippageBps) {
  const info=await query(pool,'tryBuy',[plan.token,0n,units]);
  const expectedQuote=plan.payment.kind==='native'?'0x0000000000000000000000000000000000000000':plan.payment.token;
  if(norm(info.tokenManager)!==plan.to || norm(info.quote)!==expectedQuote || info.estimatedAmount<=0n ||
    (plan.payment.kind==='native' && info.amountMsgValue>units) || (plan.payment.kind==='erc20' && (info.amountApproval>units || info.amountMsgValue!==0n))) throw new RuntimeError('QUOTE_UNAVAILABLE','Four.meme quote changed or exceeds budget');
  const minimum=minimumAfterSlippage(info.estimatedAmount,slippageBps);
  const fn=plan.version===1?'purchaseTokenAMAP':'buyTokenAMAP';
  return {to:plan.to,value:info.amountMsgValue,data:managers.encodeFunctionData(fn,[plan.token,info.amountFunds,minimum])};
}
export async function fourSell(pool,plan,units,slippageBps) {
  if(slippageBps!==10000) throw new RuntimeError('QUOTE_UNAVAILABLE','Four.meme sell minimum needs gross-quote handling; select 100%');
  const info=await query(pool,'trySell',[plan.token,units]);
  const expectedQuote=plan.payment.kind==='native'?'0x0000000000000000000000000000000000000000':plan.payment.token;
  if(norm(info.tokenManager)!==plan.to || norm(info.quote)!==expectedQuote || info.funds<=0n) throw new RuntimeError('QUOTE_UNAVAILABLE','Four.meme sell quote unavailable');
  const fn=plan.version===1?'saleToken':'sellToken';
  return {to:plan.to,value:0n,data:managers.encodeFunctionData(fn,[plan.token,units])};
}
