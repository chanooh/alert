import { RuntimeError } from './rpc.mjs';

export class AutoDexClient {
  constructor({native,okx,toleranceBps=30}) {
    if(!Number.isInteger(toleranceBps) || toleranceBps<0 || toleranceBps>10000) throw new RuntimeError('INVALID_ARGUMENT','Invalid native route tolerance');
    this.native=native;this.okx=okx;this.toleranceBps=toleranceBps;this.chains=new Map();
  }
  async chain(chainId) {
    const results=await Promise.allSettled([this.native.chain(chainId),this.okx.chain(chainId)]);
    const native=results[0].status==='fulfilled'?results[0].value:null;
    const okx=results[1].status==='fulfilled'?results[1].value:null;
    if(!native && !okx) throw new RuntimeError('DEX_UNAVAILABLE','Native and OKX routes are unavailable');
    this.chains.set(chainId,{native,okx});
    return {dexTokenApproveAddress:(native||okx).dexTokenApproveAddress};
  }
  async swap(params) {
    const chains=this.chains.get(params.chainId) || (await this.chain(params.chainId),this.chains.get(params.chainId));
    const quote=async kind=>{
      if(kind==='okx') {
        if(!chains.okx) throw new RuntimeError('DEX_UNAVAILABLE','OKX route unavailable');
        return {...await this.okx.swap(params),provider:'okx',spender:chains.okx.dexTokenApproveAddress};
      }
      if(!chains.native) throw new RuntimeError('DEX_UNAVAILABLE','Native route unavailable');
      const trade=await this.native.swap({...params,preferredProvider:kind==='nativeV2'||kind==='nativeV3'?kind:undefined});
      return {...trade,spender:trade.to};
    };
    if(params.preferredProvider) return quote(params.preferredProvider);
    const results=await Promise.allSettled([quote('native'),quote('okx')]);
    const native=results[0].status==='fulfilled'?results[0].value:null,okx=results[1].status==='fulfilled'?results[1].value:null;
    if(!native&&!okx) throw new RuntimeError('DEX_UNAVAILABLE','No native or OKX quote available');
    if(!native)return okx;if(!okx)return native;
    const best=BigInt(okx.output)>BigInt(native.output)?BigInt(okx.output):BigInt(native.output);
    return BigInt(native.output)*10000n>=best*BigInt(10000-this.toleranceBps)?native:okx;
  }
  async approval({provider,...params}) {
    return provider==='okx'?this.okx.approval(params):this.native.approval({provider,...params});
  }
}
