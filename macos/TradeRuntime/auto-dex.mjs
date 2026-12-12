import { RuntimeError } from './rpc.mjs';

export class AutoDexClient {
  constructor({native,okx,kyber,toleranceBps=30}) {
    if(!Number.isInteger(toleranceBps) || toleranceBps<0 || toleranceBps>10000) throw new RuntimeError('INVALID_ARGUMENT','Invalid native route tolerance');
    this.native=native;this.okx=okx;this.kyber=kyber;this.toleranceBps=toleranceBps;
  }
  async chain(chainId) {
    try { return await Promise.any([this.native,this.kyber,this.okx].filter(Boolean).map(client=>client.chain(chainId))); }
    catch { throw new RuntimeError('DEX_UNAVAILABLE','No supported DEX provider is available'); }
  }
  async swap(params) {
    const quote=async kind=>{
      if(kind==='okx'||kind==='kyberSwap') {
        const client=kind==='okx'?this.okx:this.kyber;
        if(!client) throw new RuntimeError('DEX_UNAVAILABLE','Aggregator route unavailable');
        const chain=await client.chain(params.chainId);
        return {...await client.swap(params),provider:kind,spender:chain.dexTokenApproveAddress,source:kind};
      }
      const trade=await this.native.swap({...params,preferredProvider:kind==='native'?undefined:kind});
      return {...trade,spender:trade.to,source:'nativeDex'};
    };
    if(params.preferredProvider) {
      try { return await quote(params.preferredProvider); }
      catch(error) {
        if(error instanceof RuntimeError) throw error;
        throw new RuntimeError('DEX_UNAVAILABLE','Selected DEX route is unavailable');
      }
    }
    const sources=['native',...(this.kyber?['kyberSwap']:[]),'okx'];
    const results=await Promise.allSettled(sources.map(quote));
    const candidates=results.flatMap((r,i)=>r.status==='fulfilled'?[r.value]:
      [{source:sources[i]==='native'?'nativeDex':sources[i],error:r.reason instanceof RuntimeError?r.reason.code:'DEX_UNAVAILABLE'}]);
    const available=candidates.filter(q=>!q.error);
    if(!available.length) throw new RuntimeError('DEX_UNAVAILABLE','No DEX source returned a usable quote');
    const native=available.find(q=>q.source==='nativeDex');
    const best=available.reduce((a,b)=>BigInt(b.output)>BigInt(a.output)?b:a);
    const selected=native&&native!==best&&BigInt(native.output)*10000n>=BigInt(best.output)*BigInt(10000-this.toleranceBps)?native:best;
    return {...selected,candidates};
  }
  async approval({provider,...params}) {
    if(provider==='okx') return this.okx.approval(params);
    if(provider==='kyberSwap'&&this.kyber) return this.kyber.approval(params);
    return this.native.approval({provider,...params});
  }
}
