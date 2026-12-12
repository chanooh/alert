import { Interface, getAddress } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { minimumAfterSlippage } from './units.mjs';

export const PORTALS={56:'0xe2ce6ab80874fa9fa2aae65d277dd6b8e65c9de0',4663:'0x26605f322f7ff986f381bb9a6e3f5dab0beaeb09',
  8453:'0x0000bc1c4fd15dd79029af8f5d77d68ae4490000',196:'0xb30d8c4216e1f21f27444d2ffaee3ad577808678'};
export const flap=new Interface([
  'event TokenBought(uint256 ts,address token,address buyer,uint256 amount,uint256 cost,uint256 fee,uint256 postPrice)',
  'function quoteExactInput((address inputToken,address outputToken,uint256 inputAmount) params) returns(uint256 outputAmount)',
  'function swapExactInput((address inputToken,address outputToken,uint256 inputAmount,uint256 minOutputAmount,bytes permitData) params) payable returns(uint256 outputAmount)'
]);
const ZERO='0x0000000000000000000000000000000000000000',norm=a=>getAddress(a).toLowerCase();
export function flapPlan({chainId,logs,token,from,transfers,value}) {
  const portal=PORTALS[chainId]; if(!portal||!token) return null;
  const match=(logs??[]).some(log=>{
    if(log.address?.toLowerCase()!==portal) return false;
    try {const e=flap.parseLog(log);return e?.name==='TokenBought'&&norm(e.args.token)===token&&norm(e.args.buyer)===from;} catch{return false;}
  });
  if(!match) return null;
  const spent=[...transfers].filter(([a,n])=>a!==token&&n<0n);
  const payment=value>0n&&spent.length===0?{kind:'native',token:null,decimals:18}:
    value===0n&&spent.length===1?{kind:'erc20',token:spent[0][0],decimals:null}:null;
  if(!payment) throw new RuntimeError('UNSUPPORTED_ROUTE','Flap payment asset is ambiguous');
  return {kind:'flap',to:portal,token,payment,spender:portal};
}
export async function flapSwap(pool,plan,wallet,side,units,slippageBps) {
  const payment=plan.payment.kind==='native'?ZERO:plan.payment.token;
  const from=side==='buy'?payment:plan.token,to=side==='buy'?plan.token:payment;
  const raw=await pool.call('eth_call',[{from:wallet,to:plan.to,data:flap.encodeFunctionData('quoteExactInput',[[from,to,units]])},'latest']);
  const out=flap.decodeFunctionResult('quoteExactInput',raw)[0];
  if(out<=0n) throw new RuntimeError('QUOTE_UNAVAILABLE','Flap returned zero output');
  const min=minimumAfterSlippage(out,slippageBps);
  return {to:plan.to,value:side==='buy'&&payment===ZERO?units:0n,data:flap.encodeFunctionData('swapExactInput',[[from,to,units,min,'0x']])};
}
