import { NativeV2Client } from './native-v2.mjs';
import { NativeV3Client } from './native-v3.mjs';
import { AerodromeClient } from './aerodrome.mjs';
import { RuntimeError } from './rpc.mjs';

export class NativeDexClient {
  constructor({pool}) { this.clients={nativeV2:new NativeV2Client({pool}),nativeV3:new NativeV3Client({pool}),aerodrome:new AerodromeClient({pool})}; }
  async chain(chainId) {
    try { return await Promise.any(Object.values(this.clients).map(client=>client.chain(chainId))); }
    catch { throw new RuntimeError('DEX_UNAVAILABLE','No native DEX deployment is available'); }
  }
  async swap(params) {
    if(params.preferredProvider) {
      const client=this.clients[params.preferredProvider];
      if(!client) throw new RuntimeError('DEX_RESPONSE_INVALID','Unknown selected native route');
      return client.swap(params);
    }
    const results=await Promise.allSettled(Object.values(this.clients).map(client=>client.swap(params)));
    const quotes=results.filter(x=>x.status==='fulfilled').map(x=>x.value);
    if(!quotes.length) throw new RuntimeError('DEX_UNAVAILABLE','No native V2 or V3 quote available');
    return quotes.sort((a,b)=>BigInt(a.output)>BigInt(b.output)?-1:BigInt(a.output)<BigInt(b.output)?1:0)[0];
  }
  async approval({provider,...params}) {
    const client=this.clients[provider];
    if(!client) throw new RuntimeError('DEX_RESPONSE_INVALID','Unknown selected native approval route');
    return client.approval(params);
  }
}
