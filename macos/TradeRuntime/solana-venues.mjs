import https from 'node:https';
import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
import { AddressLookupTableAccount, ComputeBudgetProgram, PublicKey, SystemProgram, SystemInstruction, TransactionInstruction } from '@solana/web3.js';
import { ASSOCIATED_TOKEN_PROGRAM_ID, NATIVE_MINT, TOKEN_PROGRAM_ID, TOKEN_2022_PROGRAM_ID, getAssociatedTokenAddressSync } from '@solana/spl-token';
import BN from 'bn.js';
import bs58 from 'bs58';
import { RuntimeError } from './rpc.mjs';
import { minimumAfterSlippage } from './units.mjs';
import { HttpsProxyAgent } from 'https-proxy-agent';

// The SDK's CJS entry also works on the Node 20 bundled with Alert.
const { PUMP_PROGRAM_ID, PUMP_SDK, OnlinePumpSdk, pumpIdl, bondingCurvePda, getBuyV3TokenAmountFromQuoteAmount, getSellSolAmountFromTokenAmount }
  = createRequire(import.meta.url)('@pump-fun/pump-sdk');

export const SOL = NATIVE_MINT.toBase58();
export const JUPITER = new PublicKey('JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4');
export const PUMP = PUMP_PROGRAM_ID.toBase58();
const U64 = (1n << 64n) - 1n;
const swapDiscs = new Set(pumpIdl.instructions.filter(ix=>/^buy(_|$)/.test(ix.name)).map(ix=>Buffer.from(ix.discriminator).toString('hex')));
const quoteError = () => new RuntimeError('DEX_RESPONSE_INVALID','Jupiter returned an unsupported or mismatched route');
const bn = n => new BN(String(n));
export const symbolFor = mint => mint===SOL?'SOL':mint==='EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'?'USDC':'';
export function u64(value) {
  if(typeof value!=='bigint'&&(typeof value!=='string'||!/^\d{1,20}$/.test(value)))throw quoteError();
  const amount=BigInt(value);
  if(amount<0n||amount>U64)throw quoteError();
  return amount;
}
export function signature(value) {
  try { if(typeof value==='string' && value.length<=88 && bs58.decode(value).length===64)return value; } catch {}
  throw new RuntimeError('INVALID_ARGUMENT','Invalid Solana transaction signature');
}
export function pubkey(value) {
  try { if(typeof value==='string'&&value.length<=44){const key=new PublicKey(value);if(key.toBase58()===value)return key;} } catch {}
  throw new RuntimeError('INVALID_ARGUMENT','Invalid Solana mint or public key');
}

export function tokenDelta(meta, owner, mint) {
  const sum = rows => rows.filter(x=>x.owner===owner&&x.mint===mint)
    .reduce((total,x)=>total+u64(x.uiTokenAmount.amount),0n);
  return sum(meta.postTokenBalances??[])-sum(meta.preTokenBalances??[]);
}

export function findPumpBuy(tx, wanted, sourceWallet) {
  if(!tx?.meta||tx.meta.err)throw new RuntimeError('SOURCE_UNAVAILABLE','Source transaction is missing or failed');
  const message=tx.transaction.message;
  const owner=sourceWallet||String(message.accountKeys?.[0]?.pubkey);
  const instructions=[...message.instructions,...(tx.meta.innerInstructions??[]).flatMap(x=>x.instructions)];
  const buys=instructions.filter(ix=>{
    try { return String(ix.programId)===PUMP&&swapDiscs.has(Buffer.from(bs58.decode(ix.data)).subarray(0,8).toString('hex')); } catch { return false; }
  });
  const mints=[...new Set((tx.meta.postTokenBalances??[]).filter(x=>x.owner===owner).map(x=>x.mint))];
  const candidates=mints.filter(mint=>(!wanted||mint===wanted)&&tokenDelta(tx.meta,owner,mint)>0n&&buys.some(ix=>{
    const accounts=ix.accounts.map(String);
    return accounts.includes(mint)&&accounts.includes(owner)&&accounts.includes(String(bondingCurvePda(pubkey(mint))));
  }));
  if(candidates.length!==1)throw new RuntimeError('UNSUPPORTED_ROUTE','No unique Pump.fun bonding-curve buy was found for the source wallet');
  return candidates[0];
}

export async function pumpState(connection, mint, owner, tokenProgram, withQuote=false) {
  const online=new OnlinePumpSdk(connection);
  const state=await online.fetchBuyState(mint,owner,tokenProgram);
  if(!state.bondingCurveAccountInfo.owner.equals(PUMP_PROGRAM_ID))throw new RuntimeError('UNSUPPORTED_ROUTE','Pump bonding curve owner does not match');
  if(state.bondingCurve.complete)throw new RuntimeError('UNSUPPORTED_ROUTE','Pump curve has completed; use Jupiter for the migrated pool');
  if(state.bondingCurve.isCashbackCoin)throw new RuntimeError('UNSUPPORTED_ROUTE','Pump v3 does not support this cashback curve');
  if(!withQuote)return state;
  const [global,feeConfig]=await Promise.all([online.fetchGlobal(),online.fetchFeeConfig()]);
  return {...state,global,feeConfig};
}

export async function preparePump(state,{mint,owner,tokenProgram,amount,side,slippageBps}) {
  const {bondingCurve,global,feeConfig,quoteTokenProgram,curveBaseTokenBalance,quoteTransferFee}=state;
  const parts={global,feeConfig,mintSupply:bondingCurve.tokenTotalSupply,bondingCurve,amount:bn(amount),quoteTransferFee};
  const spend=side==='buy';
  const output=BigInt(String(spend?getBuyV3TokenAmountFromQuoteAmount({...parts,curveBaseTokenBalance}):getSellSolAmountFromTokenAmount(parts)));
  if(output<=0n)throw new RuntimeError('DEX_UNAVAILABLE','Pump.fun did not return a positive quote');
  const minimum=minimumAfterSlippage(output,slippageBps);
  const common={bondingCurve,mint,user:owner,tokenProgram,quoteTokenProgram,slippage:0};
  const instructions=spend?await PUMP_SDK.buyExactQuoteInV3Instructions({...common,associatedUserAccountInfo:state.associatedUserAccountInfo,amount:bn(minimum),quoteAmount:bn(amount),partialFill:false})
    :await PUMP_SDK.sellV3Instructions({...common,amount:bn(amount),quoteAmount:bn(minimum)});
  return {instructions,lookups:[],output,minimum,dexes:['Pump.fun']};
}

function readKey(path) {
  if(process.env.JUPITER_API_KEY)return process.env.JUPITER_API_KEY.trim();
  try {
    const file=readFileSync(path?.startsWith('~/')?join(homedir(),path.slice(2)):path||join(homedir(),'projects/tttbot/.env'),'utf8');
    return file.match(/^[ \t]*(?:export[ \t]+)?JUPITER_API_KEY[ \t]*=[ \t]*([^\r\n]+)$/m)?.[1].trim().replace(/^(['"])(.*)\1$/,'$2')||'';
  } catch { return ''; }
}

export class JupiterClient {
  constructor({credentialsFile,proxy,request}={}) { this.credentialsFile=credentialsFile;this.proxy=proxy;this.requestOverride=request; }
  async request(query) {
    if(this.requestOverride)return this.requestOverride(query);
    this.key??=readKey(this.credentialsFile);
    if(!this.key)throw new RuntimeError('DEX_CONFIG','Set JUPITER_API_KEY in the aggregator credentials file to trade Solana outer swaps');
    let agent;
    try { agent=this.proxy&&this.proxy!=='direct'?(this.agent??=new HttpsProxyAgent(this.proxy)):undefined; }
    catch { throw new RuntimeError('DEX_CONFIG','Invalid Jupiter proxy configuration'); }
    return new Promise((resolve,reject)=>{
      const req=https.get('https://api.jup.ag/swap/v2/build?'+new URLSearchParams(query),{
        agent,signal:AbortSignal.timeout(8000),headers:{'x-api-key':this.key,accept:'application/json','user-agent':'AlertMac/1.0'}
      },res=>{
        if(res.statusCode!==200){res.resume();return reject(new RuntimeError('DEX_UNAVAILABLE',`Jupiter quote unavailable (HTTP ${res.statusCode})`));}
        let body='';res.setEncoding('utf8');
        res.on('data',s=>{body+=s;if(body.length>1_000_000)req.destroy();});
        res.on('error',()=>reject(new RuntimeError('DEX_UNAVAILABLE','Jupiter connection failed')));
        res.on('end',()=>{try{resolve(JSON.parse(body));}catch{reject(quoteError());}});
      });
      req.on('error',()=>reject(new RuntimeError('DEX_UNAVAILABLE','Jupiter connection failed')));
    });
  }
  async build(connection,{from,to,owner,amount,slippageBps,preview=false}) {
    const wallet=owner.toBase58();
    const row=await this.request({inputMint:from,outputMint:to,taker:wallet,amount:String(amount),slippageBps:String(slippageBps),transactionVersion:'0',wrapAndUnwrapSol:'true'});
    const output=u64(row?.outAmount),minimum=u64(row?.otherAmountThreshold);
    if(row.inputMint!==from||row.outputMint!==to||u64(row.inAmount)!==amount||row.swapMode!=='ExactIn'||Number(row.slippageBps)!==slippageBps||
      output<=0n||minimum<(output*BigInt(10000-slippageBps)/10000n)||minimum>output||!row.routePlan?.length)throw quoteError();
    const dexes=['Jupiter',...new Set(row.routePlan.map(p=>p.swapInfo?.label).filter(s=>typeof s==='string'))].slice(0,6);
    if(preview)return {output,minimum,dexes};
    const ix = value => {
      if(!value||!Array.isArray(value.accounts)||typeof value.data!=='string'||value.data.length>10000)throw quoteError();
      return new TransactionInstruction({programId:pubkey(value.programId),data:Buffer.from(value.data,'base64'),keys:value.accounts.map(a=>{
        if(typeof a.isWritable!=='boolean'||typeof a.isSigner!=='boolean'||(a.isSigner&&a.pubkey!==wallet))throw quoteError();
        return {pubkey:pubkey(a.pubkey),isWritable:a.isWritable,isSigner:a.isSigner};
      })});
    };
    const swap=ix(row.swapInstruction);
    if(!swap.programId.equals(JUPITER)||!swap.keys.some(k=>k.isSigner&&k.pubkey.equals(owner))||row.tipInstruction||row.otherInstructions?.length)throw quoteError();
    const wrappedAccount=getAssociatedTokenAddressSync(NATIVE_MINT,owner);
    const setup=(row.setupInstructions??[]).map(ix);
    for(const setupIx of setup) {
      const [payer,ata,recipient,mint,,program]=setupIx.keys;
      if(setupIx.programId.equals(ASSOCIATED_TOKEN_PROGRAM_ID)&&payer?.pubkey.equals(owner)&&recipient?.pubkey.equals(owner)&&
        [from,to].includes(String(mint?.pubkey))&&[TOKEN_PROGRAM_ID,TOKEN_2022_PROGRAM_ID].some(x=>x.equals(program?.pubkey??PublicKey.default))&&
        ata?.pubkey.equals(getAssociatedTokenAddressSync(mint.pubkey,owner,false,program.pubkey))&&
        (setupIx.data.length===0||(setupIx.data.length===1&&setupIx.data[0]===1)))continue;
      if(setupIx.programId.equals(SystemProgram.programId)&&from===SOL&&SystemInstruction.decodeInstructionType(setupIx)==='Transfer') {
        const transfer=SystemInstruction.decodeTransfer(setupIx);
        if(transfer.fromPubkey.equals(owner)&&transfer.toPubkey.equals(wrappedAccount)&&BigInt(transfer.lamports)===amount)continue;
      }
      if(setupIx.programId.equals(TOKEN_PROGRAM_ID)&&from===SOL&&setupIx.data.length===1&&setupIx.data[0]===17&&
        setupIx.keys.length===1&&setupIx.keys[0].pubkey.equals(wrappedAccount))continue;
      throw quoteError();
    }
    const cleanup=row.cleanupInstruction?ix(row.cleanupInstruction):null;
    if(cleanup&&((from!==SOL&&to!==SOL)||!cleanup.programId.equals(TOKEN_PROGRAM_ID)||cleanup.data.length!==1||cleanup.data[0]!==9||cleanup.keys.length!==3||
      !cleanup.keys[0].pubkey.equals(wrappedAccount)||!cleanup.keys[1].pubkey.equals(owner)||!cleanup.keys[2].pubkey.equals(owner)))throw quoteError();
    const tables=Object.entries(row.addressesByLookupTableAddress??{});
    if(tables.length>12)throw quoteError();
    const lookupKeys=tables.map(([address])=>pubkey(address));
    const ownedTables=lookupKeys.length?await connection.getMultipleAccountsInfo(lookupKeys,'confirmed'):[];
    const lookups=tables.map(([,keys],i)=>{
      const key=lookupKeys[i],info=ownedTables[i];
      if(!info?.owner.equals(new PublicKey('AddressLookupTab1e1111111111111111111111111')))throw quoteError();
      const state=AddressLookupTableAccount.deserialize(info.data);
      const actual=new Set(state.addresses.map(String));
      if(!Array.isArray(keys)||keys.some(k=>!actual.has(k)))throw quoteError();
      return new AddressLookupTableAccount({key,state});
    });
    const prices=(row.computeBudgetInstructions??[]).map(ix);
    if(prices.length>1||prices.some(x=>!x.programId.equals(ComputeBudgetProgram.programId)||x.keys.length||x.data.length!==9||x.data[0]!==3))throw quoteError();
    return {output,minimum,dexes,instructions:[...setup,swap,...(cleanup?[cleanup]:[])],lookups,computePrice:prices[0]?.data.readBigUInt64LE(1)};
  }
}
