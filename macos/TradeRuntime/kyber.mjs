import https from 'node:https';
import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { Interface, getAddress } from 'ethers';
import { HttpsProxyAgent } from 'https-proxy-agent';
import { NATIVE } from './outer.mjs';
import { RuntimeError } from './rpc.mjs';

const chains={1:'ethereum',56:'bsc',42161:'arbitrum',8453:'base'};
export const kyberRouter='0x6131b5fae19ea4f9d964eac0408e4408b66337b5';
const desc='(address srcToken,address dstToken,address[] srcReceivers,uint256[] srcAmounts,address[] feeReceivers,uint256[] feeAmounts,address dstReceiver,uint256 amount,uint256 minReturnAmount,uint256 flags,bytes permit)';
// Verified MetaAggregationRouterV2 ABI; refuse unrecognized encodings before approval.
export const kyberABI=new Interface([
  `function swap((address callTarget,address approveTarget,bytes targetData,${desc} desc,bytes clientData) execution) payable returns(uint256,uint256)`,
  `function swapSimpleMode(address caller,${desc} desc,bytes executorData,bytes clientData) returns(uint256,uint256)`
]);
const norm=value=>getAddress(value).toLowerCase();
const invalid=()=>new RuntimeError('DEX_RESPONSE_INVALID','KyberSwap response does not match the requested trade');
const positiveUint=value=>typeof value==='string' && /^\d{1,78}$/.test(value) && BigInt(value)>0n && BigInt(value)<(1n<<256n);

function apiKey(path) {
  if(process.env.KYBERSWAP_API_KEY) return process.env.KYBERSWAP_API_KEY.trim();
  try {
    const file=readFileSync(path.startsWith('~/')?join(homedir(),path.slice(2)):path,'utf8');
    return file.match(/^\s*(?:export\s+)?KYBERSWAP_API_KEY\s*=\s*([^\r\n]+)$/m)?.[1].trim().replace(/^(['"])(.*)\1$/,'$2') || '';
  } catch { return ''; }
}

export class KyberClient {
  constructor({pool, envPath=join(homedir(),'projects/tttbot/.env'),proxy='http://127.0.0.1:10808',request}={}) {
    this.pool=pool;this.envPath=envPath;this.proxy=proxy;this.requestOverride=request;this.identity=new Map();
  }
  async chain(chainId) {
    const slug=chains[chainId];
    if(!slug) throw new RuntimeError('DEX_UNSUPPORTED_CHAIN','KyberSwap is not configured on this chain');
    if(!this.identity.has(chainId)) {
      const check=this.pool.call('eth_getCode',[kyberRouter,'latest']).then(code=>{
        if(!code||/^0x0*$/i.test(code)) throw invalid();
        return {slug,dexTokenApproveAddress:kyberRouter};
      });
      this.identity.set(chainId,check);
      check.catch(()=>this.identity.delete(chainId));
    }
    return this.identity.get(chainId);
  }
  async request(slug,endpoint,{params,body}={}) {
    if(this.requestOverride) return this.requestOverride(slug,endpoint,{params,body});
    this.key??=apiKey(this.envPath);
    try { this.agent??=this.proxy==='direct'?false:new HttpsProxyAgent(this.proxy); }
    catch { throw new RuntimeError('DEX_CONFIG','Invalid KyberSwap proxy URL'); }
    const host=this.key?'https://api.kyberswap.com/swap':'https://aggregator-api.kyberswap.com';
    const url=`${host}/${slug}/api/v1/${endpoint}${params?'?'+new URLSearchParams(params):''}`;
    const headers={'x-client-id':'alert-app','user-agent':'AlertMac/1.0',accept:'application/json',
      ...(this.key?{'X-Api-Key':this.key}:{}),...(body?{'content-type':'application/json'}:{})};
    return new Promise((resolve,reject)=>{
      const failure=(message='KyberSwap connection failed')=>reject(new RuntimeError('DEX_UNAVAILABLE',message));
      const req=https.request(url,{agent:this.agent,headers,method:body?'POST':'GET',signal:AbortSignal.timeout(5000)},res=>{
        if(res.statusCode!==200) { res.resume();return failure(`KyberSwap request failed (HTTP ${res.statusCode})`); }
        let text='';res.setEncoding('utf8');
        res.on('error',()=>failure());
        res.on('data',chunk=>{text+=chunk;if(text.length>2_000_000)req.destroy();});
        res.on('end',()=>{
          try {
            const row=JSON.parse(text);
            if(row.code!==0 || !row.data) return failure('KyberSwap did not return a route');
            resolve(row.data);
          } catch { failure('Invalid KyberSwap response'); }
        });
      });
      req.on('error',()=>failure());req.end(body?JSON.stringify(body):undefined);
    });
  }
  async approval({chainId,expectedSpender}) {
    await this.chain(chainId);
    if(norm(expectedSpender)!==kyberRouter) throw invalid();
    return kyberRouter;
  }
  async swap({chainId,from,to,amount,wallet,slippageBps,expectedOutputDecimals,preview=false}) {
    const {slug}=await this.chain(chainId), user=norm(wallet), input=norm(from), output=norm(to);
    const data=await this.request(slug,'routes',{params:{tokenIn:input,tokenOut:output,amountIn:String(amount),excludeRFQSources:'true'}});
    const summary=data?.routeSummary;
    try {
      if(norm(data.routerAddress)!==kyberRouter||norm(summary.tokenIn)!==input||norm(summary.tokenOut)!==output||
         !positiveUint(summary.amountIn)||BigInt(summary.amountIn)!==amount||!positiveUint(summary.amountOut)||!Array.isArray(summary.route)||!summary.route.length) throw invalid();
    } catch { throw invalid(); }
    const dexes=['KyberSwap',...new Set(summary.route.flat().map(step=>step?.exchange).filter(s=>typeof s==='string'))].slice(0,6);
    const quote={provider:'kyberSwap',spender:kyberRouter,output:summary.amountOut,outputDecimals:expectedOutputDecimals,outputSymbol:'',priceImpact:'',dexes};
    if(preview) return quote;
    const built=await this.request(slug,'route/build',{body:{routeSummary:summary,sender:user,recipient:user,slippageTolerance:slippageBps,
      ignoreCappedSlippage:slippageBps>2000,enableGasEstimation:false,deadline:Math.floor(Date.now()/1000)+300}});
    try {
      const value=input===NATIVE?amount:0n;
      if(norm(built.routerAddress)!==kyberRouter||built.amountIn!==summary.amountIn||!positiveUint(built.amountOut)||BigInt(built.transactionValue)!==value) throw invalid();
      const parsed=kyberABI.parseTransaction({data:built.data});
      const order=parsed?.name==='swap'?parsed.args.execution.desc:parsed?.args.desc;
      if(!order || norm(order.srcToken)!==input || norm(order.dstToken)!==output || norm(order.dstReceiver)!==user ||
        order.amount!==amount || order.permit!=='0x' || order.feeAmounts.some(x=>x!==0n) || (order.flags&0x1bn)!==0n ||
        order.minReturnAmount<1n || order.minReturnAmount<BigInt(built.amountOut)*BigInt(10000-slippageBps)/10000n) throw invalid();
      return {...quote,to:kyberRouter,value,data:built.data,output:built.amountOut,minOutput:String(order.minReturnAmount)};
    } catch { throw invalid(); }
  }
}
