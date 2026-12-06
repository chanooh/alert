import { randomUUID } from 'node:crypto';
import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';
import { ComputeBudgetProgram, Connection, Keypair, PublicKey, TransactionMessage, VersionedTransaction } from '@solana/web3.js';
import { TOKEN_PROGRAM_ID, TOKEN_2022_PROGRAM_ID, getAssociatedTokenAddressSync, unpackAccount, unpackMint } from '@solana/spl-token';
import bs58 from 'bs58';
import { RuntimeError } from './rpc.mjs';
import { Journal } from './journal.mjs';
import { formatUnitsExact, parseUnitsExact } from './units.mjs';
import { SolanaPriceBook, valuedHolding } from './portfolio-prices.mjs';
import { JupiterClient, SOL, PUMP, findPumpBuy, pumpState, preparePump, pubkey, signature, symbolFor, tokenDelta, u64 } from './solana-venues.mjs';

export const SOLANA = -101; // Local portfolio/UI identifier; never passed to an EVM RPC.
export const MAINNET_GENESIS = '5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d';
export const DEFAULT_RPC = 'https://api.mainnet-beta.solana.com';
const terminal = new Set(['confirmed','reverted','expired']);
const wait = ms => new Promise(resolve=>setTimeout(resolve,ms));
const fail = (code,message) => new RuntimeError(code,message);

async function vaultSigner(directory) {
  const bundled=new URL('./WalletVault/loader.mjs',import.meta.url);
  const {createWalletLoader}=await import(existsSync(bundled)?bundled.href:join(homedir(),'projects/tttbot/WalletVault/loader.mjs'));
  return createWalletLoader({directory}).load('SOL_PRIVATE_KEY', secret=>{
    const s=secret.trim();
    const bytes=s.startsWith('[')?JSON.parse(s):bs58.decode(s);
    if(![32,64].includes(bytes.length)||!Array.from(bytes).every(x=>Number.isInteger(x)&&x>=0&&x<=255))throw Error('Invalid key encoding');
    return bytes.length===32?Keypair.fromSeed(Uint8Array.from(bytes)):Keypair.fromSecretKey(Uint8Array.from(bytes));
  });
}

const METAPLEX_METADATA_PROGRAM = new PublicKey('metaqbxxUerdq28cj1RbAWkYQm3ybzjb6a8bt518x1s');
const SOLANA_INFRA_PROGRAMS = new Set([
  'ComputeBudget111111111111111111111111111111',
  '11111111111111111111111111111111',
  'ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL',
  'TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA',
  'TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb',
  'MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr',
  'Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo',
]);
const SOLANA_PRIORITY_VENUES = new Set([
  PUMP,
  'pAMMBay6oceH9fJKBRHGP5D4bD4sWpmSwMn52FMfXEA', // PumpSwap
  'JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4', // Jupiter v6
  '675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8', // Raydium AMM
  'CPMMoo8L3F4NbTegBCKVNunggL7H1ZpdTHKxQB5qKP1C', // Raydium CPMM
  'LBUZKhRxPF3XUpBCjp4YzTKgLccjZhTSDM9YuVaPwxo', // Meteora DLMM
  'whirLbMiicVdio4qvUfM5KAg6Ct8VwpYzGff3uctyCc', // Orca Whirlpool
]);

function parseMetaplexMetadata(buffer) {
  if (!buffer || buffer.length < 73) return null;
  let offset = 65; // key(1) + updateAuthority(32) + mint(32)
  const readBorshString = () => {
    if (offset + 4 > buffer.length) return '';
    const len = buffer.readUInt32LE(offset);
    offset += 4;
    if (len > 256 || offset + len > buffer.length) return '';
    const text = buffer.subarray(offset, offset + len).toString('utf8').replace(/\0/g, '').trim();
    offset += len;
    return text;
  };
  const name = readBorshString();
  const symbol = readBorshString();
  return name || symbol ? { name, symbol } : null;
}

class MainnetConnection extends Connection {
  constructor(url) {
    super(url,{commitment:'confirmed',disableRetryOnRateLimit:true,fetch:(input,init)=>fetch(input,{...init,signal:AbortSignal.timeout(8000)})});
  }
  async digestRpc(method, params, timeout = 8000) {
    const id=randomUUID();
    const response=await fetch(this.rpcEndpoint,{method:'POST',headers:{'content-type':'application/json'},
      signal:AbortSignal.timeout(timeout),body:JSON.stringify({jsonrpc:'2.0',id,method,params})});
    if(!response.ok)throw Error('Source RPC unavailable');
    const body=await response.json();
    if(body.jsonrpc!=='2.0'||body.id!==id||body.error||!Object.hasOwn(body,'result'))throw Error('Invalid source RPC response');
    return body.result;
  }
  // web3.js v1's parsed response validator only recognizes legacy and v0.
  async getSourceTransaction(txHash) {
    const result=await this.digestRpc('getTransaction',[txHash,{commitment:'confirmed',encoding:'jsonParsed',maxSupportedTransactionVersion:1}]);
    if(result&&(result.transaction?.signatures?.[0]!==txHash||!Array.isArray(result.transaction?.message?.instructions)))
      throw Error('Invalid source transaction identity');
    return result;
  }
  async confirmsFinalizedSignature(signature, slot) {
    try {
      const result=await this.digestRpc('getSignatureStatuses',[[signature],{searchTransactionHistory:true}],1200);
      const status=result?.value?.[0];
      return status?.slot===slot&&status.confirmationStatus==='finalized';
    } catch {return false;}
  }
}
const connectionFor = url => new MainnetConnection(url);
const safeLamports = n => {
  if(!Number.isSafeInteger(n)||n<0)throw fail('RPC_ERROR','Invalid Solana lamport balance');
  return BigInt(n);
};
const noHash = ()=>fail('INVALID_ARGUMENT','Transaction is not in the Solana order journal');

export function splWalletHoldings(rows, owner, program) {
  const tokens=new Map(), seen=new Set();
  let partial=false;
  for(const row of rows) {
    try {
      const info=row.account?.data?.parsed?.info, account=String(row.pubkey);
      if(!info||info.owner!==String(owner)||!program.equals(row.account.owner))throw Error('Invalid account');
      if(seen.has(account))continue;
      seen.add(account);
      const mint=pubkey(info.mint), decimals=info.tokenAmount.decimals, amount=u64(info.tokenAmount.amount);
      if(!Number.isInteger(decimals)||decimals<0||decimals>255)throw Error('Invalid mint precision');
      if(amount===0n)continue;
      const token=String(mint), previous=tokens.get(token)??{decimals,balance:0n,sellable:0n};
      if(previous.decimals!==decimals)throw Error('Inconsistent mint precision');
      previous.balance+=amount;
      if(token!==SOL&&info.state==='initialized'&&account===String(getAssociatedTokenAddressSync(mint,owner,false,program)))previous.sellable+=amount;
      tokens.set(token,previous);
    } catch { partial=true; }
  }
  const holdings=new Map([...tokens].map(([token,{decimals,balance,sellable}])=>[token,{
    chainId:SOLANA,token,decimals,symbol:token===SOL?'WSOL':symbolFor(token),balance:formatUnitsExact(balance,decimals),
    balanceRaw:String(balance),sellableRaw:String(sellable),sellableBalance:formatUnitsExact(sellable,decimals),
    inventorySource:'Solana RPC'
  }]));
  return {holdings,partial};
}

export class SolanaRuntime {
  constructor({loadSigner=vaultSigner,createConnection=connectionFor,createJupiter=opts=>new JupiterClient(opts),
    createPriceBook=opts=>new SolanaPriceBook(opts),sleep=wait,confirmationMs=18000}={}) {
    Object.assign(this,{loadSigner,createConnection,createJupiter,createPriceBook,sleep,confirmationMs});
    this.analyses=new Map();this.endpoints=new Map();this.walletHoldings=new Map();
  }
  async init({rpcUrls=[DEFAULT_RPC],vaultDirectory=join(homedir(),'projects/tttbot/WalletVault/private'),
    stateDirectory=join(homedir(),'Library/Application Support/Alert/TradeRuntime/Solana')}={}) {
    if(!Array.isArray(rpcUrls)||!rpcUrls.every(x=>typeof x==='string')||typeof vaultDirectory!=='string'||typeof stateDirectory!=='string')
      throw fail('INVALID_ARGUMENT','Invalid Solana configuration');
    const urls=[...new Set(rpcUrls)];
    if(!urls.length||urls.length>12||urls.some(x=>{try{return !['http:','https:'].includes(new URL(x).protocol);}catch{return true;}}))
      throw fail('INVALID_ARGUMENT','Solana needs a valid HTTP RPC URL');
    const dir=resolve(vaultDirectory), state=resolve(stateDirectory), key=JSON.stringify([dir,state,urls]);
    if(this.config===key&&this.signer)return {account:String(this.signer.publicKey)};
    if(this.vaultDirectory&&(this.vaultDirectory!==dir||this.stateDirectory!==state))throw fail('WALLET_CHANGED','Restart Alert after changing the wallet or order directory');
    if(this.initTask) {
      await this.initTask;
      if(this.config===key)return {account:String(this.signer.publicKey)};
      return this.init({rpcUrls:urls,vaultDirectory:dir,stateDirectory:state});
    }
    if(this.executing)throw fail('BUSY','A Solana order is still processing');
    this.initTask=(async()=>{
      let signer=this.signer;
      if(!signer)try{signer=await this.loadSigner(dir);}catch{throw fail('WALLET_LOAD_FAILED','WalletVault does not have a usable SOL_PRIVATE_KEY');}
      const journal=this.journal??new Journal(state);
      this.endpoints=new Map(urls.map(url=>[url,this.endpoints.get(url)??{connection:this.createConnection(url)}]));
      this.vaultDirectory=dir;this.stateDirectory=state;this.config=key;this.signer=signer;this.journal=journal;
      this.analyses.clear();
    })();
    try{await this.initTask;return {account:String(this.signer.publicKey)};}finally{this.initTask=null;}
  }
  async read(run) {
    if(!this.signer)throw fail('NOT_INITIALIZED','Solana wallet is not initialized');
    for(const endpoint of this.endpoints.values()) {
      try {
        endpoint.verify??=endpoint.connection.getGenesisHash().then(hash=>hash===MAINNET_GENESIS);
        if(!await endpoint.verify)continue;
        return await run(endpoint.connection);
      } catch(error) {
        if(error instanceof RuntimeError)throw error;
        endpoint.verify=null;
      }
    }
    throw fail('RPC_UNAVAILABLE','No verified Solana mainnet RPC could complete the request');
  }
  async txDigest({txHash,wallet,token,rpcUrls=[DEFAULT_RPC],blockHeight}={}) {
    signature(txHash);
    if(wallet) pubkey(wallet);
    if(token) pubkey(token);
    if(!Array.isArray(rpcUrls)||!rpcUrls.length||rpcUrls.length>4||rpcUrls.some(value=>{
      try{return !['http:','https:'].includes(new URL(value).protocol);}catch{return true;}
    })) throw fail('INVALID_ARGUMENT','Invalid read-only Solana RPC configuration');
    this.digestEndpoints??=new Map();
    for(const url of new Set(rpcUrls)) {
      try {
        if(!this.digestEndpoints.has(url)) {
          if(this.digestEndpoints.size>=16) this.digestEndpoints.delete(this.digestEndpoints.keys().next().value);
          this.digestEndpoints.set(url,{rpc:this.createConnection(url)});
        }
        const entry=this.digestEndpoints.get(url);
        entry.verify??=entry.rpc.getGenesisHash().then(hash=>hash===MAINNET_GENESIS).catch(()=>{
          entry.verify=null;return false;
        });
        if(!await entry.verify)continue;
        const tx=await entry.rpc.getSourceTransaction(txHash);
        if(tx?.transaction?.signatures?.[0]!==txHash||!tx.meta||blockHeight!=null&&tx.slot!==blockHeight) continue;
        const finalized=await entry.rpc.confirmsFinalizedSignature?.(txHash,tx.slot);
        const digest=digestSolanaTransaction(tx,{txHash,wallet,token});
        if(digest.token&&!digest.tokenSymbol) {
          const meta=await this.readMintMetadata(entry.rpc,digest.token);
          if(meta) {
            if(meta.symbol) {
              digest.tokenSymbol=meta.symbol;
              if(digest.inLeg&&digest.inLeg.asset===digest.token&&!digest.inLeg.atomic) digest.inLeg.symbol=meta.symbol;
              if(digest.outLeg&&digest.outLeg.asset===digest.token&&!digest.outLeg.atomic) digest.outLeg.symbol=meta.symbol;
            }
            if(meta.name) digest.tokenName=meta.name;
          }
        }
        return {...digest,blockHeight:tx.slot,finalized:finalized===true};
      } catch { /* A missing receipt or unavailable provider may be available on the next RPC. */ }
    }
    throw fail('SOURCE_NOT_FOUND','Solana transaction unavailable or slot changed');
  }
  async readMintMetadata(rpc, mint) {
    if(!mint||mint===SOL) return null;
    this.mintMetaCache??=new Map();
    if(this.mintMetaCache.has(mint)) return this.mintMetaCache.get(mint);
    try {
      const [pda]=PublicKey.findProgramAddressSync(
        [Buffer.from('metadata'),METAPLEX_METADATA_PROGRAM.toBuffer(),pubkey(mint).toBuffer()],
        METAPLEX_METADATA_PROGRAM
      );
      let raw=null;
      if(typeof rpc.digestRpc==='function') {
        const res=await rpc.digestRpc('getAccountInfo',[pda.toBase58(),{encoding:'base64',commitment:'confirmed'}],1800);
        if(typeof res?.value?.data?.[0]==='string') raw=Buffer.from(res.value.data[0],'base64');
      } else if(typeof rpc.getAccountInfo==='function') {
        const info=await rpc.getAccountInfo(pda);
        if(info?.data) raw=Buffer.from(info.data);
      }
      const parsed=parseMetaplexMetadata(raw);
      if(this.mintMetaCache.size>=512) this.mintMetaCache.delete(this.mintMetaCache.keys().next().value);
      if(parsed) this.mintMetaCache.set(mint,parsed);
      return parsed;
    } catch { return null; }
  }
  async asset(rpc,mint) {
    if(mint===SOL)return {mint,decimals:9,symbol:'SOL',program:TOKEN_PROGRAM_ID};
    const publicKey=pubkey(mint), info=await rpc.getAccountInfo(publicKey);
    if(!info||![TOKEN_PROGRAM_ID,TOKEN_2022_PROGRAM_ID].some(x=>x.equals(info.owner)))throw fail('INVALID_ARGUMENT','Address is not a verified SPL token mint');
    let data;
    try{data=unpackMint(publicKey,info,info.owner);}catch{throw fail('INVALID_ARGUMENT','Invalid SPL token mint');}
    if(!data.isInitialized)throw fail('INVALID_ARGUMENT','SPL token mint is not initialized');
    return {mint,decimals:data.decimals,symbol:symbolFor(mint),program:info.owner};
  }
  async tokenBalance(rpc,asset) {
    const owner=this.signer.publicKey;
    if(asset.mint===SOL)return safeLamports(await rpc.getBalance(owner));
    const ata=getAssociatedTokenAddressSync(pubkey(asset.mint),owner,false,asset.program), account=await rpc.getAccountInfo(ata);
    return account?unpackAccount(ata,account,asset.program).amount:0n;
  }
  async balance({token}={}) {
    return this.read(async rpc=>{
      const owner=this.signer.publicKey, native={amount:formatUnitsExact(safeLamports(await rpc.getBalance(owner)),9)};
      if(!token)return {account:String(owner),native,payment:null};
      const asset=await this.asset(rpc,token);
      return {account:String(owner),native,payment:{token,amount:formatUnitsExact(await this.tokenBalance(rpc,asset),asset.decimals)}};
    });
  }
  async analyze({token,txHash,wallet,paymentToken,credentialsFile,proxy,outer=false}={}) {
    return this.read(async rpc=>{
      const owner=this.signer.publicKey;
      let mint=token, state;
      if(!outer) {
        signature(txHash);
        const tx=rpc.getSourceTransaction?await rpc.getSourceTransaction(txHash):await rpc.getParsedTransaction(txHash,{maxSupportedTransactionVersion:0,commitment:'confirmed'});
        mint=findPumpBuy(tx,token,wallet?String(pubkey(wallet)):undefined);
      }
      if(mint===SOL)throw fail('INVALID_ARGUMENT','Select an SPL mint, not the native SOL mint');
      const asset=await this.asset(rpc,mint);
      if(!outer)state=await pumpState(rpc,pubkey(mint),owner,asset.program);
      const payment=await this.asset(rpc,outer?(paymentToken||SOL):String(state.quoteMint));
      if(mint===payment.mint)throw fail('INVALID_ARGUMENT','Payment mint and output mint must differ');
      const analysisId=randomUUID(), route=outer?'outer':'inner', venue=outer?'Jupiter':'Pump.fun';
      if(this.analyses.size>=256)this.analyses.delete(this.analyses.keys().next().value);
      this.analyses.set(analysisId,{asset,payment,route,venue,sourceTxHash:txHash||'',jupiter:outer?this.createJupiter({credentialsFile,proxy}):null});
      return {analysisId,account:String(owner),token:mint,sourceTxHash:txHash||'',method:venue,protocol:venue,entry:outer?'':PUMP,
        payment:{kind:payment.mint===SOL?'native':'spl',token:payment.mint===SOL?'':payment.mint,symbol:payment.symbol||payment.mint.slice(0,6)},
        canExecute:true,canSell:true};
    });
  }
  async trade(rpc,plan,{side,amount,slippageBps=10000},preview=false) {
    if(!['buy','sell'].includes(side)||!Number.isInteger(slippageBps)||slippageBps<0||slippageBps>10000)throw fail('INVALID_ARGUMENT','Invalid trade side or slippage');
    const owner=this.signer.publicKey, buy=side==='buy',from=buy?plan.payment:plan.asset,to=buy?plan.asset:plan.payment;
    let units;
    if(buy) {
      try {units=u64(parseUnitsExact(amount,from.decimals));}catch{throw fail('INVALID_AMOUNT','Amount does not match the Solana asset precision');}
      if(!preview&&await this.tokenBalance(rpc,from)<units)throw fail('INSUFFICIENT_BALANCE','Insufficient wallet balance');
    } else {
      if(!/^(25|50|75|100)%$/.test(amount))throw fail('INVALID_AMOUNT','Invalid sell percentage');
      units=await this.tokenBalance(rpc,from)*BigInt(parseInt(amount,10))/100n;
    }
    if(units<=0n)throw fail('INVALID_AMOUNT','Trade amount is zero');
    let trade;
    if(plan.jupiter)trade=await plan.jupiter.build(rpc,{from:from.mint,to:to.mint,amount:units,owner,slippageBps,preview});
    else {
      const mint=pubkey(plan.asset.mint);
      const state=await pumpState(rpc,mint,owner,plan.asset.program,true);
      if(String(state.quoteMint)!==plan.payment.mint)throw fail('UNSUPPORTED_ROUTE','Curve payment asset changed; reanalyze the trade');
      trade=await preparePump(state,{mint,owner,tokenProgram:plan.asset.program,amount:units,side,slippageBps});
    }
    return {...trade,from,to,units};
  }
  async quote({analysisId,...params}) {
    const plan=this.analyses.get(analysisId);
    if(!plan)throw fail('INVALID_ARGUMENT','Reanalyze the Solana trade first');
    const {output,to,dexes}=await this.read(rpc=>this.trade(rpc,plan,params,true));
    return {output:formatUnitsExact(output,to.decimals),symbol:to.symbol,dexes,source:plan.jupiter?'jupiter':'pump'};
  }
  async holdingQuote({token,...settings}) {
    const {analysisId}=await this.analyze({token,outer:true,...settings});
    try {return await this.quote({analysisId,side:'sell',amount:'100%',slippageBps:10000});}finally{this.analyses.delete(analysisId);}
  }
  async prepareTransaction(rpc,plan,params) {
    const trade=await this.trade(rpc,plan,params);
    const owner=this.signer.publicKey;
    const {blockhash,lastValidBlockHeight}=await rpc.getLatestBlockhash('confirmed');
    const localPrice=trade.computePrice??BigInt(await rpc.getRecentPrioritizationFees().then(rows=>{
      const values=rows.map(x=>x.prioritizationFee).filter(n=>Number.isSafeInteger(n)&&n>=0).sort((a,b)=>a-b);
      return values[Math.floor(values.length*0.75)]??0;
    }).catch(()=>0));
    const multiplier=params.gasMultiplierBps??13000;
    if(!Number.isInteger(multiplier)||multiplier<1||multiplier>100000)throw fail('INVALID_ARGUMENT','Invalid priority fee multiplier');
    const price=localPrice*BigInt(multiplier)/10000n;
    if(price>10_000_000n)throw fail('FEE_LIMIT','Solana priority fee exceeds the current safety limit');
    const create=units=>new VersionedTransaction(new TransactionMessage({payerKey:owner,recentBlockhash:blockhash,instructions:[
      ComputeBudgetProgram.setComputeUnitLimit({units}),
      ...(price?[ComputeBudgetProgram.setComputeUnitPrice({microLamports:price})]:[]),...trade.instructions
    ]}).compileToV0Message(trade.lookups));
    const simulate=async(tx,addresses=[])=>{
      const {value}=await rpc.simulateTransaction(tx,{commitment:'confirmed',sigVerify:false,
        ...(addresses.length?{accounts:{encoding:'base64',addresses}}:{})});
      if(value.err)throw fail('SIMULATION_FAILED','Solana simulation failed; no transaction was sent');
      return value;
    };
    const first=await simulate(create(1400000));
    const units=Math.min(1400000,Math.max(10000,Math.ceil((first.unitsConsumed??1166666)*1.2)));
    const tx=create(units);
    const addresses=[String(owner)];
    for(const asset of [trade.from,trade.to]) if(asset.mint!==SOL) addresses.push(String(getAssociatedTokenAddressSync(pubkey(asset.mint),owner,false,asset.program)));
    const before=await rpc.getMultipleAccountsInfo(addresses.map(x=>new PublicKey(x)));
    const {accounts:after}=await simulate(tx,addresses);
    if(!Array.isArray(after)||after.length!==addresses.length)throw fail('SIMULATION_FAILED','Unable to verify simulated Solana balance changes');
    const snapshot=(asset,index)=>{
      const key=pubkey(addresses[index]), old=before[index], data=after[index];
      if(data&&(!Array.isArray(data.data)||data.data[1]!=='base64'))throw fail('SIMULATION_FAILED','Invalid simulated account output');
      const next=data?{...data,owner:pubkey(data.owner),data:Buffer.from(data.data[0],'base64')}:null;
      if(asset.mint===SOL)return safeLamports(next?.lamports??0)-safeLamports(old?.lamports??0);
      const tokenAmount=account=>{
        if(!account)return 0n;
        const token=unpackAccount(key,account,asset.program);
        if(!token.owner.equals(owner)||!token.mint.equals(pubkey(asset.mint)))throw fail('SIMULATION_FAILED','Simulated token account does not belong to the wallet');
        return token.amount;
      };
      return tokenAmount(next)-tokenAmount(old);
    };
    const inIndex=trade.from.mint===SOL?0:1, outIndex=trade.to.mint===SOL?0:(inIndex===0?1:2);
    const debit=-snapshot(trade.from,inIndex), credit=snapshot(trade.to,outIndex);
    // SOL balance also includes transaction fees and account rent, unlike token balances.
    const lamportsDelta=snapshot({mint:SOL},0);
    const rentAllowance=20_000_000n;
    const feeAllowance=5000n+(BigInt(units)*price+999999n)/1000000n;
    if(!(trade.from.mint===SOL?debit>0n&&debit<=trade.units+feeAllowance+rentAllowance:debit>0n&&debit<=trade.units)||
      !(trade.to.mint===SOL?credit+feeAllowance+rentAllowance>=trade.minimum&&credit+feeAllowance>0n:credit>0n&&credit>=trade.minimum)||
      (trade.from.mint!==SOL&&trade.to.mint!==SOL&&-lamportsDelta>feeAllowance+rentAllowance))
      throw fail('SIMULATION_FAILED','Simulated spend or received asset did not match the Solana order');
    if(tx.message.header.numRequiredSignatures!==1||!tx.message.staticAccountKeys[0].equals(owner))throw fail('SIMULATION_FAILED','Unexpected Solana signer or fee payer');
    return {rpc,tx,blockhash,lastValidBlockHeight};
  }
  async execute({analysisId,intentId=randomUUID(),...params}) {
    const plan=this.analyses.get(analysisId);
    if(!plan)throw fail('INVALID_ARGUMENT','Reanalyze the Solana trade first');
    if(typeof intentId!=='string'||!/^[a-zA-Z0-9_-]{1,128}$/.test(intentId)||this.journal.entries.some(x=>x.intentId===intentId))
      throw fail('DUPLICATE_INTENT','This Solana order already exists');
    if(this.executing)throw fail('BUSY','A Solana order is still processing');
    this.executing=true;
    try {
      for(const entry of this.mine().filter(x=>!terminal.has(x.status))) {
        const result=await this.status({txHash:entry.txHash});
        if(!terminal.has(result.status))throw fail('TRANSACTION_UNRESOLVED',`Check Solana transaction ${entry.txHash} before another order`);
      }
      const {rpc,tx,blockhash,lastValidBlockHeight}=await this.read(conn=>this.prepareTransaction(conn,plan,params));
      tx.sign([this.signer]);
      const hash=bs58.encode(tx.signatures[0]);
      if(this.journal.entries.some(x=>x.txHash===hash))throw fail('DUPLICATE_INTENT','Identical Solana transaction is already recorded; wait for the next blockhash');
      this.journal.add({chainId:SOLANA,txHash:hash,intentId,wallet:String(this.signer.publicKey),kind:params.side,amount:params.amount,
        token:plan.asset.mint,entry:plan.venue,route:plan.route,sourceTxHash:plan.sourceTxHash,status:'signed',
        blockhash,lastValidBlockHeight,createdAt:new Date().toISOString()});
      let broadcast='pending';
      try {
        if(await rpc.sendRawTransaction(tx.serialize(),{skipPreflight:false,preflightCommitment:'confirmed',maxRetries:0})!==hash)throw Error('Signature mismatch');
      } catch {broadcast='broadcast_unknown';}
      this.journal.update(hash,{status:broadcast});
      const expire=Date.now()+this.confirmationMs;
      do {
        const result=await this.status({txHash:hash}).catch(()=>null);
        if(result&&terminal.has(result.status))return result;
        if(Date.now()>=expire||broadcast==='broadcast_unknown')break;
        await this.sleep(1000);
      } while(Date.now()<expire);
      return {txHash:hash,status:broadcast,stage:params.side};
    } finally {this.executing=false;}
  }
  mine() {return this.journal.entries.filter(x=>x.wallet===String(this.signer.publicKey));}
  intents() {return {intents:this.mine()};}
  async status({txHash}) {
    signature(txHash);
    const entry=this.mine().find(x=>x.txHash===txHash);
    if(!entry)throw noHash();
    if(terminal.has(entry.status)&&entry.status!=='confirmed')return {...entry};
    return this.read(async rpc=>{
      const {value:[status]}=await rpc.getSignatureStatuses([txHash],{searchTransactionHistory:true});
      if(status&&['confirmed','finalized'].includes(status.confirmationStatus)) {
        if(status.err)this.journal.update(txHash,{status:'reverted'});
        else {
          const tx=await rpc.getTransaction(txHash,{commitment:'confirmed',maxSupportedTransactionVersion:0});
          if(tx?.meta?.err)this.journal.update(txHash,{status:'reverted'});
          else if(tx?.meta) {
            const net=tokenDelta(tx.meta,entry.wallet,entry.token);
            this.journal.update(txHash,{status:'confirmed',assetReceived:entry.kind==='buy'?{status:net>0n?'received':'zero',amountRaw:String(net)}:undefined});
          }
        }
      } else if(!status&&entry.status!=='confirmed'&&await rpc.getBlockHeight('finalized')>entry.lastValidBlockHeight) {
        const tx=await rpc.getTransaction(txHash,{commitment:'finalized',maxSupportedTransactionVersion:0});
        if(!tx)this.journal.update(txHash,{status:'expired'});
        else if(tx.meta?.err)this.journal.update(txHash,{status:'reverted'});
        else if(tx.meta) {
          const net=tokenDelta(tx.meta,entry.wallet,entry.token);
          this.journal.update(txHash,{status:'confirmed',assetReceived:entry.kind==='buy'?{status:net>0n?'received':'zero',amountRaw:String(net)}:undefined});
        }
      }
      return {...entry};
    });
  }
  async refreshWalletHoldings() {
    const owner=this.signer.publicKey, programs=[TOKEN_PROGRAM_ID,TOKEN_2022_PROGRAM_ID];
    const results=await Promise.allSettled(programs.map(program=>this.read(async rpc=>{
      const {value}=await rpc.getParsedTokenAccountsByOwner(owner,{programId:program},'confirmed');
      if(!Array.isArray(value))throw Error('Invalid Solana token inventory');
      return splWalletHoldings(value,owner,program);
    })));
    const ready=results.filter(x=>x.status==='fulfilled'&&!x.value.partial).length;
    this.walletCoverage={chainId:SOLANA,source:'Solana RPC',
      status:ready===results.length?'ready':results.every(x=>x.status==='rejected')?'unavailable':'partial'};
    for(const [i,result] of results.entries()) {
      const key=String(programs[i]), previous=this.walletHoldings.get(key)??new Map();
      if(result.status==='fulfilled'&&!result.value.partial)this.walletHoldings.set(key,result.value.holdings);
      else {
        const old=[...previous].map(([k,row])=>[k,{...row,inventoryStale:true}]);
        const fresh=result.status==='fulfilled'?result.value.holdings:[];
        this.walletHoldings.set(key,new Map([...old,...fresh]));
      }
    }
  }
  async portfolio({discoverHoldings=false,credentialsFile,proxy}={}) {
    if(!this.signer)throw fail('NOT_INITIALIZED','Solana wallet is not initialized');
    const refresh=discoverHoldings?this.refreshWalletHoldings():null;
    const orders=this.mine().slice().reverse().slice(0,100);
    const pending=orders.filter(x=>!terminal.has(x.status)).slice(0,5);
    await Promise.allSettled(pending.map(x=>this.status({txHash:x.txHash})));
    const tokens=new Map();
    for(const order of orders) {
      const item=tokens.get(order.token)??{chainId:SOLANA,token:order.token,buyCount:0,sellCount:0,pendingCount:0,
        lastActivityAt:order.createdAt,lastEntry:order.entry,lastRoute:order.route,lastSourceTxHash:order.sourceTxHash};
      if(order.status==='confirmed')item[order.kind==='buy'?'buyCount':'sellCount']++;
      if(!terminal.has(order.status))item.pendingCount++;
      tokens.set(order.token,item);
    }
    await refresh;
    const inventory=new Map([...this.walletHoldings.values()].flatMap(rows=>[...rows]));
    const knownHoldings=await Promise.all([...tokens.values()].slice(0,40).map(async item=>{
      try {return await this.read(async rpc=>{
        const asset=await this.asset(rpc,item.token), amount=await this.tokenBalance(rpc,asset);
        return {...item,symbol:asset.symbol,balanceRaw:String(amount),balance:formatUnitsExact(amount,asset.decimals),decimals:asset.decimals};
      });} catch {return {...item,balanceError:'SOLANA_BALANCE_UNAVAILABLE'};}
    }));
    for(const known of knownHoldings) {
      const live=inventory.get(known.token);
      if(!live)inventory.set(known.token,known);
      else if(known.balanceRaw==null)inventory.set(known.token,{...known,...live});
      else {
        const updateATA=!discoverHoldings&&live.sellableRaw===live.balanceRaw;
        inventory.set(known.token,updateATA?{...live,...known,sellableRaw:known.balanceRaw,sellableBalance:known.balance,symbol:known.symbol||live.symbol}
          :{...known,...live});
      }
    }
    const holdings=[...inventory.values()];
    if(discoverHoldings&&holdings.length) {
      const config=JSON.stringify([credentialsFile||'',proxy||'']);
      if(this.priceConfig!==config){this.priceBook=this.createPriceBook({credentialsFile,proxy});this.priceConfig=config;}
      const positive=holdings.filter(row=>/[1-9]/.test(row.balanceRaw??''));
      const recent=new Set(orders.map(order=>order.token));
      const mints=positive.filter(row=>recent.has(row.token)).concat(positive.filter(row=>!recent.has(row.token))).map(row=>row.token);
      await this.priceBook.refresh(mints);
    }
    return {account:String(this.signer.publicKey),holdings:holdings.map(row=>valuedHolding({...row,...this.priceBook?.price(row.token)})),orders,blocked:[],
      walletCoverage:this.walletCoverage?[this.walletCoverage]:[]};
  }
}

export function digestSolanaTransaction(tx,{txHash,wallet,token}={}) {
  const msg=tx.transaction.message, meta=tx.meta;
  const keys=msg.accountKeys.map(key=>String(key.pubkey??key));
  const actor=wallet||keys[0]||'', i=keys.indexOf(actor), net=new Map(), decimals=new Map();
  const owners=new Map([...meta.preTokenBalances??[],...meta.postTokenBalances??[]]
    .filter(row=>row.owner).map(row=>[row.accountIndex,row.owner]));
  for(const [delta,rows] of [[-1n,meta.preTokenBalances??[]],[1n,meta.postTokenBalances??[]]]) {
    for(const row of rows) {
      if((row.owner??owners.get(row.accountIndex))!==actor) continue;
      const ui=row.uiTokenAmount, amount=ui?.amount;
      if(typeof amount!=='string'||!/^\d{1,20}$/.test(amount)) continue;
      net.set(row.mint,(net.get(row.mint)??0n)+delta*BigInt(amount));
      if(Number.isInteger(ui.decimals)&&ui.decimals>=0&&ui.decimals<=255)
        decimals.set(row.mint,decimals.has(row.mint)&&decimals.get(row.mint)!==ui.decimals?null:ui.decimals);
    }
  }
  const pre=meta.preBalances?.[i], post=meta.postBalances?.[i];
  if(i>=0&&Number.isSafeInteger(pre)&&Number.isSafeInteger(post)&&(i!==0||Number.isSafeInteger(meta.fee))) {
    net.set(SOL,BigInt(post)-BigInt(pre)+(i===0?BigInt(meta.fee):0n));decimals.set(SOL,9);
  }
  const signed=direction=>[...net].filter(([,value])=>value*direction>0n);
  const primary=(rows)=>rows.find(([mint])=>mint===token)??rows[0];
  const out=primary(signed(-1n)), incoming=primary(signed(1n));
  const known=mint=>mint==='So11111111111111111111111111111111111111112'?'WSOL':
    mint==='Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB'?'USDT':symbolFor(mint);
  const leg=entry=>{
    if(!entry)return null;
    const [mint,value]=entry, scale=decimals.get(mint), symbol=known(mint)||`${mint.slice(0,6)}…${mint.slice(-4)}`;
    const atoms=value<0n?-value:value;
    return {asset:mint===SOL?'':mint,amount:scale==null?atoms.toString():formatUnitsExact(atoms,scale),
      symbol:scale==null?symbol+' 原子单位':symbol,atomic:scale==null,estimated:false};
  };
  const primaryMint=token||[incoming?.[0],out?.[0]].find(mint=>mint&&mint!==SOL)||'';
  const programIdOf=ix=>ix?.programId??keys[ix?.programIdIndex]??'';
  const instructions=(msg.instructions??[]).filter(ix=>{
    const pid=programIdOf(ix);
    return ix.program!=='system'&&ix.program!=='spl-token'&&ix.program!=='spl-associated-token-account'&&!SOLANA_INFRA_PROGRAMS.has(pid);
  });
  const innerInstructions=(meta.innerInstructions??[]).flatMap(x=>x.instructions??[]).filter(ix=>!SOLANA_INFRA_PROGRAMS.has(programIdOf(ix)));
  const allActionable=[...instructions,...innerInstructions];
  const action=allActionable.find(ix=>SOLANA_PRIORITY_VENUES.has(programIdOf(ix)))??instructions[0]??innerInstructions[0];
  const target=programIdOf(action);
  return {txHash,wallet:actor,token:primaryMint,tokenSymbol:known(primaryMint),tokenName:'',target,selector:action?.parsed?.type??'',
    outLeg:meta.err?null:leg(out),inLeg:meta.err?null:leg(incoming),
    note:meta.err?'交易执行失败':action?.parsed?.type?`Solana 指令：${action.parsed.type}`:'资金流根据交易前后余额；SOL 可能包含账户租金'};
}
