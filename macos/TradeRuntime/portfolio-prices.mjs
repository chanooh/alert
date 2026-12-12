import https from 'node:https';
import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { HttpsProxyAgent } from 'https-proxy-agent';

function decimal(value) {
  if((typeof value!=='string'&&typeof value!=='number')||String(value).length>360)return null;
  const match=String(value).match(/^(\d+)(?:\.(\d+))?(?:e([+-]?\d{1,3}))?$/i);
  if(!match)return null;
  const scale=(match[2]?.length??0)-Number(match[3]??0);
  if(Math.abs(scale)>360)return null;
  return {n:BigInt(match[1]+(match[2]??'')),scale};
}

export const positivePrice = value => (decimal(value)?.n??0n)>0n;

// Floor at the cent so a value just below $0.10 never crosses the display floor.
export function valuedHolding(item) {
  const amount=Number.isInteger(item.decimals)&&item.decimals>=0&&item.decimals<=255&&/^\d{1,100}$/.test(item.balanceRaw??'')
    ? {n:BigInt(item.balanceRaw),scale:item.decimals}:decimal(item.balance);
  const price=decimal(item.priceUsd);
  if(!amount||!price||price.n<=0n)return {...item,valueUsdCents:null};
  const scale=amount.scale+price.scale-2;
  const n=amount.n*price.n;
  return {...item,valueUsdCents:String(scale>0?n/10n**BigInt(scale):n*10n**BigInt(-scale))};
}

export function readAggregatorKey(name,path) {
  const value=process.env[name]?.trim();
  if(value)return value;
  try {
    const file=readFileSync(path?.startsWith('~/')?join(homedir(),path.slice(2)):path||join(homedir(),'projects/tttbot/.env'),'utf8');
    return file.match(new RegExp(`^[ \\t]*(?:export[ \\t]+)?${name}[ \\t]*=[ \\t]*([^\\r\\n]+)$`,'m'))?.[1].trim().replace(/^(['"])(.*)\1$/,'$2')||'';
  } catch { return ''; }
}

export function portfolioProxy(proxy) {
  return proxy==='direct'?undefined:new HttpsProxyAgent(proxy||'http://127.0.0.1:10808');
}

export function readPortfolioJSON(url,{agent,body,headers={},timeoutMs=5500,maxBytes=2_000_000}={}) {
  return new Promise((resolve,reject)=>{
    const fail=()=>reject(Error('Portfolio data endpoint unavailable'));
    const req=https.request(url,{agent,method:body?'POST':'GET',signal:AbortSignal.timeout(timeoutMs),
      headers:{accept:'application/json','user-agent':'AlertMac/1.0',...(body?{'content-type':'application/json'}:{}),...headers}},res=>{
      if(res.statusCode!==200){res.resume();fail();return;}
      let data='';res.setEncoding('utf8');
      res.on('error',fail);
      res.on('data',chunk=>{data+=chunk;if(data.length>maxBytes){fail();req.destroy();}});
      res.on('end',()=>{try{resolve(JSON.parse(data));}catch{fail();}});
    });
    req.on('error',fail);
    req.end(body?JSON.stringify(body):undefined);
  });
}

const sleep = ms => new Promise(resolve=>setTimeout(resolve,ms));
export class SolanaPriceBook {
  constructor({credentialsFile,proxy,request=readPortfolioJSON,key=readAggregatorKey('JUPITER_API_KEY',credentialsFile),now=Date.now,pause=sleep}={}) {
    Object.assign(this,{proxy,request,key,now,pause});this.cache=new Map();this.next=0;
  }
  async refresh(mints) {
    const started=this.now();
    for(const [mint,price] of this.cache)if(price.expires<started)this.cache.delete(mint);
    const uncached=[...new Set(mints)].filter(mint=>/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(mint)&&
      !(this.cache.get(mint)?.refreshAfter>started)).sort((a,b)=>(this.cache.get(a)?.refreshAfter??0)-(this.cache.get(b)?.refreshAfter??0));
    for(let i=0;i<uncached.length&&i<350&&this.now()-started<10000;i+=50) {
      if(this.next>this.now())await this.pause(this.next-this.now());
      this.next=this.now()+(this.key?300:2050);
      const ids=uncached.slice(i,i+50);
      try {
        this.agent??=portfolioProxy(this.proxy);
        const url=new URL('https://api.jup.ag/price/v3');url.searchParams.set('ids',ids.join(','));
        const data=await this.request(url,{agent:this.agent,headers:this.key?{'x-api-key':this.key}:{},timeoutMs:3500});
        if(!data||typeof data!=='object'||Array.isArray(data))break;
        for(const mint of ids) {
          const value=data[mint]?.usdPrice;
          this.cache.set(mint,{value:positivePrice(value)?String(value):null,refreshAfter:this.now()+30000,expires:this.now()+300000});
        }
      } catch { break; }
    }
  }
  price(mint) {
    const quote=this.cache.get(mint);
    if(quote?.expires>=this.now()&&quote.value)return {priceUsd:quote.value,priceSource:'Jupiter',priceStale:quote.refreshAfter<=this.now()};
    return {};
  }
}
