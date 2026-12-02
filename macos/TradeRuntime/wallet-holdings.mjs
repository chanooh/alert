import { formatUnitsExact } from './units.mjs';
import { portfolioProxy, positivePrice, readAggregatorKey, readPortfolioJSON } from './portfolio-prices.mjs';

const evmToken=/^0x[0-9a-f]{40}$/i;
const rawNumber=/^\d{1,78}$/;
const maxUnits=(1n<<256n)-1n;
const zero='0x'+'00'.repeat(20);
const native='0x'+'ee'.repeat(20);
const balancePath='/api/v6/dex/balance';
// Blockscout's published explorer directory; OKX is used first where supported.
const explorers={1:'eth.blockscout.com',8453:'base.blockscout.com',42161:'arbitrum.blockscout.com',
  999:'www.hyperscan.com',4663:'robinhoodchain.blockscout.com',5042:'explorer.arc.io'};
const ankrChains={1:'eth',56:'bsc',8453:'base',42161:'arbitrum',43114:'avalanche',196:'xlayer'};
export const tokenSymbol=value=>typeof value==='string'?value.replace(/[\u0000-\u001f\u007f-\u009f\u202a-\u202e\u2066-\u2069]/g,'').slice(0,24):'';
const tokenKey=(chainId,token)=>`${chainId}:${token}`;

// Indexers can return a formatted balance without decimals or raw units.
function indexedHolding(chainId,address,raw,formatted,decimals,symbol,source,risky=false,price) {
  if(typeof address!=='string'||!evmToken.test(address))return null;
  const token=address.toLowerCase();
  if(token===zero||token===native)return null;
  const precision=decimals==null||decimals===''?null:Number(decimals);
  const known=Number.isInteger(precision)&&precision>=0&&precision<=255?precision:null;
  const units=typeof raw==='string'&&rawNumber.test(raw)?BigInt(raw):null;
  if(units!=null&&units>maxUnits)return null;
  const balanceRaw=units?.toString()??null;
  let balance=typeof formatted==='string'&&/^\d{1,100}(?:\.\d{1,255})?$/.test(formatted)?formatted:null;
  if(units!==null&&known!=null)balance=formatUnitsExact(units,known);
  else if(units>0n&&balance&&!/[1-9]/.test(balance))balance=null;
  if((balanceRaw??balance)?.match(/[1-9]/)==null)return null;
  const priceUsd=risky!==true&&positivePrice(price)?String(price):null;
  return {chainId,token,symbol:tokenSymbol(symbol),balance,balanceRaw,decimals:known,inventorySource:source,risky:risky===true,
    priceUsd,priceSource:priceUsd?source:''};
}

export class EvmWalletHoldings {
  constructor({client,proxy,credentialsFile,readExplorer=(url,agent)=>readPortfolioJSON(url,{agent}),readAnkr=readPortfolioJSON,
    ankrKey=readAggregatorKey('ANKR_ADVANCED_API_KEY',credentialsFile)}) {
    this.client=client;this.proxy=proxy;this.readExplorer=readExplorer;this.cache=new Map();
    this.readAnkr=readAnkr;this.ankrKey=ankrKey;
  }
  proxyAgent() { return this.agent??=portfolioProxy(this.proxy); }
  async supported() {
    if(!this.supportedCache||Date.now()>this.supportedCache.expires) {
      const promise=this.client().request(balancePath+'/supported/chain',{}, {timeoutMs:4000}).then(rows=>{
        if(!Array.isArray(rows)||!rows.length||rows.some(x=>typeof x?.chainIndex!=='string'&&typeof x?.chainIndex!=='number'))throw Error('Invalid chain list');
        return new Set(rows.map(x=>Number(x.chainIndex)));
      });
      this.supportedCache={promise,expires:Date.now()+600000};
      promise.catch(()=>{if(this.supportedCache?.promise===promise)this.supportedCache=null;});
    }
    return this.supportedCache.promise;
  }
  async viaOKX(owner,chainIds) {
    const result=await this.client().request(balancePath+'/all-token-balances-by-address',
      {address:owner,chains:chainIds.join(','),excludeRiskToken:'1'}, {maxBytes:8_000_000,timeoutMs:8000});
    if(!Array.isArray(result)||result.some(row=>!Array.isArray(row?.tokenAssets)))throw Error('Invalid OKX inventory');
    const allowed=new Set(chainIds), byChain=new Map(chainIds.map(id=>[id,new Map()]));
    for(const item of result.flatMap(row=>row.tokenAssets)) {
      const id=Number(item?.chainIndex);
      if(!allowed.has(id)||(item.address&&String(item.address).toLowerCase()!==owner))continue;
      const row=indexedHolding(id,item.tokenContractAddress,item.rawBalance,item.balance,item.decimals,item.symbol,'OKX',item.isRiskToken,item.tokenPrice);
      if(row)byChain.get(id).set(row.token,row);
    }
    return byChain;
  }
  async viaAnkr(owner,chainIds,deadline) {
    const chainMap=new Map(chainIds.map(id=>[ankrChains[id],id]));
    const byChain=new Map(chainIds.map(id=>[id,{rows:new Map(),status:'partial',source:'Ankr'}]));
    const url=new URL('https://rpc.ankr.com/multichain/'+encodeURIComponent(this.ankrKey));
    const seen=new Set();
    let pageToken;
    for(let page=0;page<6&&Date.now()<deadline;page++) {
      try {
        const body={jsonrpc:'2.0',id:page+1,method:'ankr_getAccountBalance',params:{
          blockchain:[...chainMap.keys()],walletAddress:owner,onlyWhitelisted:false,pageSize:200,...(pageToken?{pageToken}:{})
        }};
        const data=await this.readAnkr(url,{agent:this.proxyAgent(),body,timeoutMs:Math.max(1,Math.min(4000,deadline-Date.now()))});
        if(data?.jsonrpc!=='2.0'||data.id!==body.id||data.error?.code||!Array.isArray(data.result?.assets))throw Error('Invalid Ankr response');
        for(const asset of data.result.assets) {
          const id=chainMap.get(asset?.blockchain);
          if(!id||String(asset.holderAddress).toLowerCase()!==owner||String(asset.tokenType).toUpperCase()!=='ERC20')continue;
          const row=indexedHolding(id,asset.contractAddress,asset.balanceRawInteger,asset.balance,asset.tokenDecimals,asset.tokenSymbol,'Ankr',false,asset.tokenPrice);
          if(row)byChain.get(id).rows.set(row.token,row);
        }
        pageToken=data.result.nextPageToken;
        if(!pageToken){for(const scan of byChain.values())scan.status='ready';return byChain;}
        if(typeof pageToken!=='string'||seen.has(pageToken))break;
        seen.add(pageToken);
      } catch(error) {
        if(!page)throw error;
        break;
      }
    }
    return byChain;
  }
  async viaExplorer(owner,chainId,deadline) {
    const host=explorers[chainId];
    const agent=this.proxyAgent();
    const rows=new Map(), seen=new Set();
    let cursor=null;
    for(let i=0;i<12&&Date.now()<deadline;i++) {
      const url=new URL(`https://${host}/api/v2/addresses/${owner}/tokens`);
      for(const [k,v] of Object.entries(cursor??{}))if(typeof v==='string'||(typeof v==='number'&&Number.isFinite(v)))url.searchParams.set(k,String(v));
      url.searchParams.set('type','ERC-20');
      let response;
      try {
        response=await this.readExplorer(url,agent);
        if(!Array.isArray(response?.items)||!Object.hasOwn(response,'next_page_params'))throw Error('Invalid Blockscout inventory');
      } catch(error) {
        if(i===0)throw error;
        return {rows,status:'partial'};
      }
      for(const item of response.items) {
        const token=item?.token;
        if(!token||token.type!=='ERC-20')continue;
        const row=indexedHolding(chainId,token.address_hash??token.address,item.value,null,token.decimals,token.symbol,'Blockscout',token.is_spam,token.exchange_rate);
        if(row)rows.set(row.token,row);
      }
      cursor=response.next_page_params;
      if(cursor===null)return {rows,status:'ready'};
      if(typeof cursor!=='object'||Array.isArray(cursor))break;
      const key=JSON.stringify(cursor);
      if(seen.has(key))break;
      seen.add(key);
    }
    return {rows,status:'partial'};
  }
  async refresh(owner,ids) {
    const deadline=Date.now()+18000;
    let supported=null, okx=new Map();
    try {
      supported=await this.supported();
      const batch=ids.filter(id=>supported.has(id));
      if(batch.length)okx=await this.viaOKX(owner,batch);
    } catch { /* Try public indexes for any missing chain. */ }
    let ankr=new Map();
    const ankrMissing=ids.filter(id=>!okx.has(id)&&ankrChains[id]);
    if(this.ankrKey&&ankrMissing.length&&Date.now()<deadline) {
      try {ankr=await this.viaAnkr(owner,ankrMissing,deadline);} catch {}
    }
    await Promise.all(ids.map(async id=>{
      let scan;
      if(okx.has(id))scan={rows:okx.get(id),status:'ready',source:'OKX'};
      else if(ankr.has(id))scan=ankr.get(id);
      else if(explorers[id]&&Date.now()<deadline) {
        try {scan={...await this.viaExplorer(owner,id,deadline),source:'Blockscout'};}
        catch {scan={status:'unavailable',source:'Blockscout'};}
      }
      scan??={status:supported?.has(id)||!supported||explorers[id]?'unavailable':'unsupported',source:''};
      this.update(id,scan);
    }));
  }
  update(id,scan) {
    const previous=this.cache.get(id)?.rows??new Map();
    const rows=scan.status==='ready'?scan.rows:new Map([...previous,...(scan.rows??[])]);
    this.cache.set(id,{chainId:id,source:scan.source,status:scan.status,rows});
  }
  snapshot(ids) {
    const scans=ids.flatMap(id=>this.cache.has(id)?[this.cache.get(id)]:[]);
    const holdings=scans.flatMap(scan=>[...scan.rows.values()].map(row=>({...row,inventoryStale:scan.status!=='ready'})));
    return {holdings,coverage:scans.map(({rows,...scan})=>scan)};
  }
}

export function mergeWalletHoldings(base,inventory) {
  const rows=new Map(inventory.map(row=>[tokenKey(row.chainId,row.token),row]));
  for(const known of base) {
    const key=tokenKey(known.chainId,known.token), live=rows.get(key);
    if(!live){rows.set(key,known);continue;}
    if(known.balance!=null) {
      rows.set(key,{...live,...known,symbol:known.symbol||live.symbol,inventoryStale:false});
    } else {
      rows.set(key,{...known,...live});
    }
  }
  return [...rows.values()];
}
