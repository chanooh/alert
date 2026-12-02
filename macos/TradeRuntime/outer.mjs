import { createHmac } from 'node:crypto';
import { readFileSync } from 'node:fs';
import https from 'node:https';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';
import { getAddress, Interface } from 'ethers';
import { HttpsProxyAgent } from 'https-proxy-agent';
import { RuntimeError } from './rpc.mjs';

export const NATIVE = '0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee';
const approve = new Interface(['function approve(address spender,uint256 amount) returns (bool)']);
const norm = value => getAddress(value).toLowerCase();

function credentials(path) {
  let text;
  try { text = readFileSync(path, 'utf8'); } catch { throw new RuntimeError('DEX_CONFIG', 'OKX credentials are unavailable'); }
  const wanted = new Set(['OKX_API_KEY', 'OKX_SECRET_KEY', 'OKX_PASSPHRASE']);
  const result = {};
  for (const line of text.split(/\r?\n/)) {
    const match = line.match(/^\s*(?:export\s+)?([A-Z0-9_]+)\s*=\s*(.*?)\s*$/);
    if (match && wanted.has(match[1])) result[match[1]] = match[2].replace(/^(['"])(.*)\1$/, '$2');
  }
  if ([...wanted].some(key => !result[key])) throw new RuntimeError('DEX_CONFIG', 'OKX credentials are incomplete');
  return result;
}

export class OuterDexClient {
  constructor({ envPath = join(homedir(), 'projects/tttbot/.env'), proxy = 'http://127.0.0.1:10808', request } = {}) {
    this.envPath = resolve(envPath.startsWith('~/') ? join(homedir(), envPath.slice(2)) : envPath);
    try { this.agent = proxy === 'direct' ? undefined : new HttpsProxyAgent(proxy); }
    catch { throw new RuntimeError('DEX_CONFIG', 'Invalid OKX proxy URL'); }
    this.requestOverride = request; this.chainCache = new Map();
  }
  async request(path, params = {}, {maxBytes=2_000_000, timeoutMs=12000}={}) {
    if (this.requestOverride) return this.requestOverride(path, params);
    this.auth ??= credentials(this.envPath);
    const query = new URLSearchParams(Object.entries(params).map(([k,v]) => [k, String(v)])).toString();
    const requestPath = `${path}${query ? `?${query}` : ''}`;
    const timestamp = new Date().toISOString();
    const signature = createHmac('sha256', this.auth.OKX_SECRET_KEY).update(`${timestamp}GET${requestPath}`).digest('base64');
    const headers = { 'OK-ACCESS-KEY':this.auth.OKX_API_KEY, 'OK-ACCESS-SIGN':signature,
      'OK-ACCESS-TIMESTAMP':timestamp, 'OK-ACCESS-PASSPHRASE':this.auth.OKX_PASSPHRASE };
    return new Promise((resolve, reject) => {
      const req = https.get(`https://web3.okx.com${requestPath}`, { agent:this.agent, headers, signal:AbortSignal.timeout(timeoutMs) }, res => {
        let body='';
        res.setEncoding('utf8');
        res.on('data', chunk => {
          body += chunk;
          if(body.length>maxBytes){reject(new RuntimeError('DEX_UNAVAILABLE','OKX response exceeded size limit'));req.destroy();}
        });
        res.on('error',()=>reject(new RuntimeError('DEX_UNAVAILABLE','OKX response interrupted')));
        res.on('end', () => {
          try {
            const value = JSON.parse(body);
            if (res.statusCode !== 200 || String(value.code) !== '0' || !Array.isArray(value.data)) {
              return reject(new RuntimeError('DEX_UNAVAILABLE', `OKX request failed (${res.statusCode}, ${String(value.code ?? 'unknown')})`));
            }
            resolve(value.data);
          } catch { reject(new RuntimeError('DEX_UNAVAILABLE', 'Invalid OKX response')); }
        });
      });
      req.on('error', () => reject(new RuntimeError('DEX_UNAVAILABLE', 'OKX connection failed')));
    });
  }
  async chain(chainId) {
    const cached = this.chainCache.get(chainId);
    if (cached && Date.now() < cached.expires) return cached.promise;
    const promise = this.request('/api/v6/dex/aggregator/supported/chain', { chainIndex:chainId }).then(rows => {
      const row = rows.find(x => String(x.chainIndex) === String(chainId));
      if (!row) throw new RuntimeError('DEX_UNSUPPORTED_CHAIN', 'OKX does not support swaps on this chain');
      return row;
    });
    this.chainCache.set(chainId, {promise, expires:Date.now()+60000});
    try { return await promise; } catch (error) { if (this.chainCache.get(chainId)?.promise === promise) this.chainCache.delete(chainId); throw error; }
  }
  async swap({ chainId, from, to, amount, wallet, slippageBps, expectedInputDecimals, expectedOutputDecimals }) {
    const [row] = await this.request('/api/v6/dex/aggregator/swap', { chainIndex:chainId, fromTokenAddress:from,
      toTokenAddress:to, amount:amount.toString(), userWalletAddress:wallet, slippagePercent:(slippageBps / 100).toString(), swapMode:'exactIn' });
    const route=row?.routerResult, tx=row?.tx;
    try {
      if (!route || !tx || String(route.chainIndex) !== String(chainId) || norm(route.fromToken.tokenContractAddress) !== norm(from) ||
          norm(route.toToken.tokenContractAddress) !== norm(to) || BigInt(route.fromTokenAmount) !== amount || norm(tx.from) !== norm(wallet) ||
          BigInt(tx.value || 0) !== (norm(from) === NATIVE ? amount : 0n) || !/^0x[\da-f]{8,}$/i.test(tx.data) || !Array.isArray(route.dexRouterList) || !route.dexRouterList.length ||
          BigInt(route.toTokenAmount) <= 0n || Number(tx.slippagePercent) !== slippageBps / 100 ||
          (expectedInputDecimals != null && route.fromToken.decimal != null && Number(route.fromToken.decimal)!==expectedInputDecimals) ||
          (expectedOutputDecimals != null && Number(route.toToken.decimal)!==expectedOutputDecimals) ||
          String(route.swapMode ?? 'exactIn').toLowerCase() !== 'exactin' ||
          (slippageBps<10000 && BigInt(tx.minReceiveAmount)===0n) ||
          BigInt(tx.minReceiveAmount) < BigInt(route.toTokenAmount)*BigInt(10000-slippageBps)/10000n) throw Error('mismatch');
      return { to:norm(tx.to), value:BigInt(tx.value || 0), data:tx.data, output:route.toTokenAmount,
        minOutput:String(tx.minReceiveAmount), outputDecimals:Number(route.toToken.decimal), outputSymbol:String(route.toToken.tokenSymbol ?? '').slice(0,32),
        priceImpact:String(route.priceImpactPercent ?? ''), dexes:route.dexRouterList.map(x=>x.dexProtocol?.dexName).filter(x=>typeof x==='string').slice(0,6) };
    } catch { throw new RuntimeError('DEX_RESPONSE_INVALID', 'OKX swap response does not match the requested trade'); }
  }
  async approval({chainId, token, amount, expectedSpender}) {
    const [row] = await this.request('/api/v6/dex/aggregator/approve-transaction', {chainIndex:chainId, tokenContractAddress:token, approveAmount:amount.toString()});
    try {
      const decoded = approve.decodeFunctionData('approve', row.data);
      if (norm(decoded.spender) !== norm(row.dexContractAddress) || norm(decoded.spender) !== norm(expectedSpender) || decoded.amount !== amount) throw Error('mismatch');
      return norm(decoded.spender);
    } catch { throw new RuntimeError('DEX_RESPONSE_INVALID', 'OKX approval does not match the requested amount or spender'); }
  }
}
