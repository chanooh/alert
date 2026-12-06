import { Interface, getAddress } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { NATIVE } from './outer.mjs';
import { minimumAfterSlippage } from './units.mjs';
import { quoteReads } from './quote-reads.mjs';

// Uniswap V2 deployments: https://developers.uniswap.org/docs/protocols/v2/deployments
// Pancake V2 deployment additionally pinned in tttbot/FourMemeAgent/seller/core.mjs.
const registry = {
  1: { name:'Uniswap V2', factory:'0x5c69bee701ef814a2b6a3edd4b1652cb9cc5aa6f', router:'0x7a250d5630b4cf539739df2c5dacb4c659f2488d', bridges:['0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48'] },
  56: { name:'PancakeSwap V2', factory:'0xca143ce32fe78f1f7019d7d551a6402fc5350c73', router:'0x10ed43c718714eb63d5aa57b78b54704e256024e', bridges:['0x55d398326f99059ff775485246999027b3197955'] },
  999: { name:'HyperSwap V2', factory:'0x724412c00059bf7d6ee7d4a1d0d5cd4de3ea1c48', router:'0xb4a9c4e6ea8e2191d2fa5b380452a634fb21240a', bridges:['0xb88339cb7199b77e23db6e890353e22632ba630f'] },
  8453: { name:'Uniswap V2', factory:'0x8909dc15e40173ff4699343b6eb8132c65e18ec6', router:'0x4752ba5dbc23f44d87826276bf6fd6b1c372ad24', bridges:['0x833589fcd6edb6e08f4c7c32d4f71b54bda02913'] },
  42161: { name:'Uniswap V2', factory:'0xf1d7cc64fb4452f05c498126312ebe29f30fbcf9', router:'0x4752ba5dbc23f44d87826276bf6fd6b1c372ad24', bridges:['0xaf88d065e77c8cc2239327c5edb3a432268e5831'] },
  43114: { name:'Uniswap V2', factory:'0x9e5a52f57b3038f1b8eee45f28b3c1967e22799c', router:'0x4752ba5dbc23f44d87826276bf6fd6b1c372ad24', bridges:['0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e'] }
};
export const routerABI=new Interface([
  'function factory() view returns(address)', 'function WETH() view returns(address)',
  'function getAmountsOut(uint256 amountIn,address[] path) view returns(uint256[] amounts)',
  'function swapExactETHForTokensSupportingFeeOnTransferTokens(uint256 amountOutMin,address[] path,address to,uint256 deadline) payable',
  'function swapExactTokensForETHSupportingFeeOnTransferTokens(uint256 amountIn,uint256 amountOutMin,address[] path,address to,uint256 deadline)',
  'function swapExactTokensForTokensSupportingFeeOnTransferTokens(uint256 amountIn,uint256 amountOutMin,address[] path,address to,uint256 deadline)'
]);
const norm=x=>getAddress(x).toLowerCase();
export class NativeV2Client {
  constructor({pool}) { this.pool=pool;this.identity=new Map(); }
  async read(to,name,args=[]) {
    const raw=await this.pool.call('eth_call',[{to,data:routerABI.encodeFunctionData(name,args)},'latest']);
    return routerABI.decodeFunctionResult(name,raw);
  }
  async chain(chainId) {
    const spec=registry[chainId];
    if(!spec) throw new RuntimeError('DEX_UNSUPPORTED_CHAIN','No verified native V2 deployment for this chain');
    if(!this.identity.has(chainId)) {
      const check=(async()=>{
        const [code,factory,wrapped]=await Promise.all([this.pool.call('eth_getCode',[spec.router,'latest']),this.read(spec.router,'factory'),this.read(spec.router,'WETH')]);
        if(!code || /^0x0*$/i.test(code) || norm(factory[0])!==spec.factory || norm(wrapped[0])==='0x'+'00'.repeat(20)) throw new RuntimeError('DEX_RESPONSE_INVALID','Native V2 router identity does not match its factory');
        return {dexTokenApproveAddress:spec.router,wrapped:norm(wrapped[0]),...spec};
      })();
      this.identity.set(chainId,check);
      check.catch(()=>this.identity.delete(chainId));
    }
    return this.identity.get(chainId);
  }
  async approval({chainId,expectedSpender}) {
    const spec=await this.chain(chainId);
    if(norm(expectedSpender)!==spec.router) throw new RuntimeError('DEX_RESPONSE_INVALID','Native V2 approval spender changed');
    return spec.router;
  }
  async swap({chainId,from,to,amount,wallet,slippageBps,expectedOutputDecimals}) {
    const spec=await this.chain(chainId), source=norm(from), target=norm(to), user=norm(wallet);
    const input=source===NATIVE?spec.wrapped:source, output=target===NATIVE?spec.wrapped:target;
    if(input===output || amount<=0n) throw new RuntimeError('INVALID_ARGUMENT','Native V2 assets or amount are invalid');
    const paths=[[input,output]];
    for(const bridge of new Set([spec.wrapped,...spec.bridges])) if(bridge!==input && bridge!==output) paths.push([input,bridge,output]);
    const results=await quoteReads(this.pool,spec.router,routerABI,'getAmountsOut',paths.map(path=>[amount,path]));
    const quotes=results.map((row,i)=>{
      const path=paths[i],values=row?.[0];
      if(values?.length!==path.length || values[0]!==amount || values.at(-1)<=0n) return null;
      return {path,output:values.at(-1)};
    });
    const best=quotes.filter(Boolean).sort((a,b)=>a.output>b.output?-1:a.output<b.output?1:0)[0];
    if(!best) throw new RuntimeError('DEX_UNAVAILABLE','No native V2 pool quote available');
    const min=minimumAfterSlippage(best.output,slippageBps), deadline=BigInt(Math.floor(Date.now()/1000)+300);
    const method=source===NATIVE?'swapExactETHForTokensSupportingFeeOnTransferTokens':target===NATIVE?'swapExactTokensForETHSupportingFeeOnTransferTokens':'swapExactTokensForTokensSupportingFeeOnTransferTokens';
    const args=source===NATIVE?[min,best.path,user,deadline]:[amount,min,best.path,user,deadline];
    return {to:spec.router,value:source===NATIVE?amount:0n,data:routerABI.encodeFunctionData(method,args),output:best.output.toString(),minOutput:min.toString(),outputDecimals:expectedOutputDecimals,outputSymbol:'',priceImpact:'',dexes:[spec.name],provider:'nativeV2'};
  }
}
