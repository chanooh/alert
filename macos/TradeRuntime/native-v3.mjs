import { Interface, getAddress, solidityPacked } from 'ethers';
import { RuntimeError } from './rpc.mjs';
import { NATIVE } from './outer.mjs';
import { minimumAfterSlippage } from './units.mjs';
import { quoteReads } from './quote-reads.mjs';

// Deployments from the Uniswap and PancakeSwap V3 official documentation.
const registry={
  1:{name:'Uniswap V3',router:'0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45',quoter:'0x61ffe014ba17989e743c5f6cb21bf9697530b21e',factory:'0x1f98431c8ad98523631ae4a59f267346ea31f984',wrapped:'0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2',bridges:['0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48'],fees:[100,500,3000,10000]},
  56:{name:'PancakeSwap V3',router:'0x1b81d678ffb9c0263b24a97847620c99d213eb14',quoter:'0xb048bbc1ee6b733fffcfb9e9cef7375518e25997',factory:'0x0bfbcf9fa4f9c56b0f40a671ad40e0805a091865',wrapped:'0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c',bridges:['0x55d398326f99059ff775485246999027b3197955'],fees:[100,500,2500,10000],pancake:true},
  999:{name:'HyperSwap V3',router:'0x4e2960a8cd19b467b82d26d83facb0fae26b094d',quoter:'0x03a918028f22d9e1473b7959c927ad7425a45c7c',factory:'0xb1c0fa0b789320044a6f623cfe5ebda9562602e3',wrapped:'0x5555555555555555555555555555555555555555',bridges:['0xb88339cb7199b77e23db6e890353e22632ba630f'],fees:[100,500,3000,10000],pancake:true},
  8453:{name:'Uniswap V3',router:'0x2626664c2603336e57b271c5c0b26f421741e481',quoter:'0x3d4e44eb1374240ce5f1b871ab261cd16335b76a',factory:'0x33128a8fc17869897dce68ed026d694621f6fdfd',wrapped:'0x4200000000000000000000000000000000000006',bridges:['0x833589fcd6edb6e08f4c7c32d4f71b54bda02913'],fees:[100,500,3000,10000]},
  42161:{name:'Uniswap V3',router:'0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45',quoter:'0x61ffe014ba17989e743c5f6cb21bf9697530b21e',factory:'0x1f98431c8ad98523631ae4a59f267346ea31f984',wrapped:'0x82af49447d8a07e3bd95bd0d56f35241523fbab1',bridges:['0xaf88d065e77c8cc2239327c5edb3a432268e5831'],fees:[100,500,3000,10000]},
  43114:{name:'Uniswap V3',router:'0xbb00ff08d01d300023c629e8ffffcb65a5a578ce',quoter:'0xbe0f5544ec67e9b3b2d979aaa43f18fd87e6257f',factory:'0x740b1c1de25031c31ff4fc9a62f554a55cdc1bad',wrapped:'0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7',bridges:['0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e'],fees:[100,500,3000,10000]}
};
const quoter=new Interface(['function quoteExactInput(bytes path,uint256 amountIn) returns(uint256,uint160[],uint32[],uint256)']);
const common=['function factory() view returns(address)','function WETH9() view returns(address)','function unwrapWETH9(uint256,address) payable','function refundETH() payable','function multicall(bytes[]) payable returns(bytes[])','function multicall(uint256,bytes[]) payable returns(bytes[])'];
const uni=new Interface([...common,'function exactInput((bytes path,address recipient,uint256 amountIn,uint256 amountOutMinimum)) payable returns(uint256)']);
const pancake=new Interface([...common,'function exactInput((bytes path,address recipient,uint256 deadline,uint256 amountIn,uint256 amountOutMinimum)) payable returns(uint256)']);
const norm=x=>getAddress(x).toLowerCase();
const packed=(tokens,fees)=>solidityPacked(tokens.flatMap((x,i)=>i<fees.length?['address','uint24']:['address']),tokens.flatMap((x,i)=>i<fees.length?[x,fees[i]]:[x]));

export class NativeV3Client {
  constructor({pool}) { this.pool=pool; this.identity=new Map(); }
  async chain(chainId) {
    const spec=registry[chainId];
    if(!spec) throw new RuntimeError('DEX_UNSUPPORTED_CHAIN','No verified native V3 deployment for this chain');
    if(!this.identity.has(chainId)) {
      const check=(async()=>{
        const read=async name=>uni.decodeFunctionResult(name,await this.pool.call('eth_call',[{to:spec.router,data:uni.encodeFunctionData(name)},'latest']))[0];
        const [code,qcode,factory,wrapped]=await Promise.all([this.pool.call('eth_getCode',[spec.router,'latest']),this.pool.call('eth_getCode',[spec.quoter,'latest']),read('factory'),read('WETH9')]);
        if(!code || /^0x0*$/i.test(code) || !qcode || /^0x0*$/i.test(qcode) || norm(factory)!==spec.factory || norm(wrapped)!==spec.wrapped) throw new RuntimeError('DEX_RESPONSE_INVALID','Native V3 router identity mismatch');
        return {...spec,dexTokenApproveAddress:spec.router};
      })();
      this.identity.set(chainId,check);
      check.catch(()=>this.identity.delete(chainId));
    }
    return this.identity.get(chainId);
  }
  async approval({chainId,expectedSpender}) {
    const spec=await this.chain(chainId);
    if(norm(expectedSpender)!==spec.router) throw new RuntimeError('DEX_RESPONSE_INVALID','Native V3 approval spender changed');
    return spec.router;
  }
  async swap({chainId,from,to,amount,wallet,slippageBps,expectedOutputDecimals}) {
    const spec=await this.chain(chainId), source=norm(from), target=norm(to), user=norm(wallet);
    const input=source===NATIVE?spec.wrapped:source, output=target===NATIVE?spec.wrapped:target;
    if(input===output || amount<=0n) throw new RuntimeError('INVALID_ARGUMENT','Native V3 assets or amount are invalid');
    const candidates=spec.fees.map(f=>packed([input,output],[f]));
    for(const bridge of new Set([spec.wrapped,...spec.bridges])) if(bridge!==input && bridge!==output) for(const a of spec.fees) for(const b of spec.fees) candidates.push(packed([input,bridge,output],[a,b]));
    const results=await quoteReads(this.pool,spec.quoter,quoter,'quoteExactInput',candidates.map(path=>[path,amount]));
    const quotes=results.map((row,i)=>row?.[0]>0n?{path:candidates[i],output:row[0]}:null);
    const best=quotes.filter(Boolean).sort((a,b)=>a.output>b.output?-1:a.output<b.output?1:0)[0];
    if(!best) throw new RuntimeError('DEX_UNAVAILABLE','No native V3 pool quote available');
    const min=minimumAfterSlippage(best.output,slippageBps), deadline=BigInt(Math.floor(Date.now()/1000)+300), abi=spec.pancake?pancake:uni;
    const recipient=target===NATIVE?spec.router:user;
    const args=spec.pancake?[best.path,recipient,deadline,amount,min]:[best.path,recipient,amount,min];
    const calls=[abi.encodeFunctionData('exactInput',[args])];
    if(target===NATIVE) calls.push(abi.encodeFunctionData('unwrapWETH9',[min,user]));
    if(source===NATIVE) calls.push(abi.encodeFunctionData('refundETH'));
    const data=spec.pancake?abi.encodeFunctionData('multicall(bytes[])',[calls]):abi.encodeFunctionData('multicall(uint256,bytes[])',[deadline,calls]);
    return {to:spec.router,value:source===NATIVE?amount:0n,data,output:best.output.toString(),minOutput:min.toString(),outputDecimals:expectedOutputDecimals,outputSymbol:'',priceImpact:'',dexes:[spec.name],provider:'nativeV3'};
  }
}
