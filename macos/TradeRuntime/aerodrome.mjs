import { Interface, getAddress } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { NATIVE } from './outer.mjs';
import { minimumAfterSlippage } from './units.mjs';
import { quoteReads } from './quote-reads.mjs';

// https://github.com/aerodrome-finance/contracts#deployment
const router='0xcf77a3ba9a5ca399b7c97c74d54e5b1beb874e43',factory='0x420dd381b31aef6683db6b902084cb0ffece40da';
const wrapped='0x4200000000000000000000000000000000000006',usdc='0x833589fcd6edb6e08f4c7c32d4f71b54bda02913';
const route='(address from,address to,bool stable,address factory)[]';
const abi=new Interface(['function defaultFactory() view returns(address)','function weth() view returns(address)',
  `function getAmountsOut(uint256,${route}) view returns(uint256[])`,
  `function swapExactETHForTokensSupportingFeeOnTransferTokens(uint256,${route},address,uint256) payable`,
  `function swapExactTokensForETHSupportingFeeOnTransferTokens(uint256,uint256,${route},address,uint256)`,
  `function swapExactTokensForTokensSupportingFeeOnTransferTokens(uint256,uint256,${route},address,uint256)`]);
const norm=x=>getAddress(x).toLowerCase();
export class AerodromeClient {
  constructor({pool}) { this.pool=pool;this.checked=null; }
  async read(name,args=[]) {return abi.decodeFunctionResult(name,await this.pool.call('eth_call',[{to:router,data:abi.encodeFunctionData(name,args)},'latest']));}
  async chain(chainId) {
    if(chainId!==8453) throw new RuntimeError('DEX_UNSUPPORTED_CHAIN','Aerodrome route is only configured on Base');
    if(!this.checked) {
      this.checked=(async()=>{
        const [code,f,w]=await Promise.all([this.pool.call('eth_getCode',[router,'latest']),this.read('defaultFactory'),this.read('weth')]);
        if(!code||/^0x0*$/i.test(code)||norm(f[0])!==factory||norm(w[0])!==wrapped) throw new RuntimeError('DEX_RESPONSE_INVALID','Aerodrome router identity mismatch');
        return {dexTokenApproveAddress:router};
      })();
      this.checked.catch(()=>{this.checked=null});
    }
    return this.checked;
  }
  async approval({chainId,expectedSpender}) {
    await this.chain(chainId);
    if(norm(expectedSpender)!==router) throw new RuntimeError('DEX_RESPONSE_INVALID','Aerodrome approval spender changed');
    return router;
  }
  async swap({chainId,from,to,amount,wallet,slippageBps,expectedOutputDecimals}) {
    await this.chain(chainId);
    const source=norm(from),target=norm(to),user=norm(wallet),input=source===NATIVE?wrapped:source,output=target===NATIVE?wrapped:target;
    if(input===output||amount<=0n) throw new RuntimeError('INVALID_ARGUMENT','Invalid Aerodrome assets or amount');
    const paths=[];
    for(const stable of [false,true]) paths.push([[input,output,stable,factory]]);
    for(const bridge of [wrapped,usdc]) if(bridge!==input&&bridge!==output) for(const a of [false,true]) for(const b of [false,true]) paths.push([[input,bridge,a,factory],[bridge,output,b,factory]]);
    const results=await quoteReads(this.pool,router,abi,'getAmountsOut',paths.map(path=>[amount,path]));
    const quotes=results.map((row,i)=>row?.[0].length===paths[i].length+1&&row[0][0]===amount&&row[0].at(-1)>0n?{path:paths[i],output:row[0].at(-1)}:null);
    const best=quotes.filter(Boolean).sort((a,b)=>a.output>b.output?-1:a.output<b.output?1:0)[0];
    if(!best) throw new RuntimeError('DEX_UNAVAILABLE','No Aerodrome pool quote available');
    const min=minimumAfterSlippage(best.output,slippageBps),deadline=BigInt(Math.floor(Date.now()/1000)+300);
    const method=source===NATIVE?'swapExactETHForTokensSupportingFeeOnTransferTokens':target===NATIVE?'swapExactTokensForETHSupportingFeeOnTransferTokens':'swapExactTokensForTokensSupportingFeeOnTransferTokens';
    const args=source===NATIVE?[min,best.path,user,deadline]:[amount,min,best.path,user,deadline];
    return {to:router,value:source===NATIVE?amount:0n,data:abi.encodeFunctionData(method,args),output:best.output.toString(),minOutput:min.toString(),outputDecimals:expectedOutputDecimals,outputSymbol:'',priceImpact:'',dexes:['Aerodrome'],provider:'aerodrome'};
  }
}
