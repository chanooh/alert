import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
import { Keypair, SystemProgram, TransactionInstruction, VersionedTransaction } from '@solana/web3.js';
import { TOKEN_PROGRAM_ID, getAssociatedTokenAddressSync } from '@solana/spl-token';
import bs58 from 'bs58';
import { SOL, JUPITER, JupiterClient, findPumpBuy, tokenDelta } from './solana-venues.mjs';
import { SolanaRuntime, MAINNET_GENESIS, SOLANA } from './solana-runtime.mjs';

const { PUMP_PROGRAM_ID, pumpIdl, bondingCurvePda } = createRequire(import.meta.url)('@pump-fun/pump-sdk');
const owner=Keypair.fromSeed(new Uint8Array(32).fill(1)), token=Keypair.fromSeed(new Uint8Array(32).fill(2)).publicKey;
const mint=String(token), ata=getAssociatedTokenAddressSync(token,owner.publicKey), wallet=String(owner.publicKey);
const tokenRow=amount=>({owner:wallet,mint,uiTokenAmount:{amount:String(amount)}});
const usdc='EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v';
const params={from:SOL,to:mint,owner:owner.publicKey,amount:100n,slippageBps:1000};
const jupiterRow={inputMint:SOL,outputMint:mint,inAmount:'100',outAmount:'200',otherAmountThreshold:'180',swapMode:'ExactIn',
  slippageBps:1000,routePlan:[{swapInfo:{label:'test'}}],
  swapInstruction:{programId:String(JUPITER),accounts:[{pubkey:wallet,isSigner:true,isWritable:true}],data:'AQ=='},
  addressesByLookupTableAddress:{},computeBudgetInstructions:[]};

test('Jupiter uses case-sensitive mints and constructs a matching quote',async()=>{
  let request;
  const j=new JupiterClient({request:async q=>(request=q,jupiterRow)});
  const preview=await j.build({}, {...params,preview:true});
  assert.equal(preview.output,200n);assert.equal(request.taker,wallet);assert.equal(request.outputMint,mint);
  assert.equal((await j.build({}, params)).instructions[0].programId.toBase58(),String(JUPITER));
  for(const payload of [
    {...jupiterRow,outputMint:mint.toLowerCase()},{...jupiterRow,otherAmountThreshold:'179'},
    {...jupiterRow,swapInstruction:{...jupiterRow.swapInstruction,programId:String(SystemProgram.programId)}},
    {...jupiterRow,swapInstruction:{...jupiterRow.swapInstruction,accounts:[{pubkey:usdc,isSigner:true,isWritable:true}]}},
  ]) {
    await assert.rejects(new JupiterClient({request:async()=>payload}).build({},params),{code:'DEX_RESPONSE_INVALID'});
  }
});

test('Pump buy detection requires the actual instruction, curve PDA and positive token delta',()=>{
  const data=bs58.encode(Uint8Array.from(pumpIdl.instructions.find(x=>x.name==='buy_v3').discriminator));
  const ix={programId:PUMP_PROGRAM_ID,accounts:[token,owner.publicKey,bondingCurvePda(token)],data};
  const fixture={transaction:{message:{accountKeys:[{pubkey:owner.publicKey}],instructions:[ix]}},
    meta:{err:null,preTokenBalances:[tokenRow(100)],postTokenBalances:[tokenRow(130)]}};
  assert.equal(findPumpBuy(fixture),mint);assert.equal(tokenDelta(fixture.meta,wallet,mint),30n);
  assert.throws(()=>findPumpBuy(fixture,mint.toLowerCase()),{code:'UNSUPPORTED_ROUTE'});
  ix.accounts.pop();
  assert.throws(()=>findPumpBuy(fixture),{code:'UNSUPPORTED_ROUTE'});
});

function fixture() {
  const dir=mkdtempSync(join(tmpdir(),'alert-sol-'));
  const Mint=Buffer.alloc(82);Mint[44]=6;Mint[45]=1;
  const Account=Buffer.alloc(165);token.toBuffer().copy(Account);owner.publicKey.toBuffer().copy(Account,32);Account.writeBigUInt64LE(200n,64);Account[108]=1;
  const native={owner:SystemProgram.programId,lamports:1000000000,data:Buffer.alloc(0)};
  const account={owner:TOKEN_PROGRAM_ID,lamports:2039280,data:Account};
  const callBalance=x=>({...x,owner:String(x.owner),data:[x.data.toString('base64'),'base64']});
  const state={sent:0,sell:false,failed:false,tooLittle:false,timeout:false,confirmed:false,height:100,readWallet:0};
  const rpc={getGenesisHash:async()=>MAINNET_GENESIS,getBalance:async()=>native.lamports,
    getAccountInfo:async key=>key.equals(token)?{owner:TOKEN_PROGRAM_ID,data:Mint}:key.equals(ata)?account:null,
    getLatestBlockhash:async()=>({blockhash:String(token),lastValidBlockHeight:110}),
    getMultipleAccountsInfo:async keys=>keys.map(x=>x.equals(owner.publicKey)?native:state.sell?account:null),
    getRecentPrioritizationFees:async()=>[],
    simulateTransaction:async(_tx,options)=>{
      const after=Buffer.from(Account);if(state.sell)after.writeBigUInt64LE(150n,64);
      return {value:{err:state.failed?{InstructionError:[0,'InvalidArgument']}:null,unitsConsumed:20000,
        accounts:options.accounts?options.accounts.addresses.map((_,i)=>i&&state.tooLittle?null:callBalance(i?{...account,data:after}:
          {...native,lamports:native.lamports+(state.sell?100000:-100005000)})):null}};
    },
    getSignatureStatuses:async()=>({value:[state.confirmed?{confirmationStatus:'confirmed',err:null}:null]}),
    getBlockHeight:async()=>state.height,getTransaction:async()=>state.confirmed?{meta:{err:null,postTokenBalances:[tokenRow(200)]}}:null,
    sendRawTransaction:async bytes=>{
      state.sent++;
      assert.equal(JSON.parse(readFileSync(join(dir,'intents.json'),'utf8')).at(-1).status,'signed');
      if(state.timeout)throw Error('timeout');
      return bs58.encode(VersionedTransaction.deserialize(bytes).signatures[0]);
    }};
  const newRuntime=()=>new SolanaRuntime({createConnection:url=>url.includes('wrong')?{getGenesisHash:async()=>String(token)}:rpc,
    loadSigner:async()=>{state.readWallet++;return owner;},confirmationMs:0,
    createJupiter:()=>({build:async(_rpc,options)=>(state.lastRoute=options,{output:200n,minimum:180n,dexes:['Jupiter'],instructions:[
      new TransactionInstruction({programId:JUPITER,keys:[{pubkey:owner.publicKey,isSigner:true,isWritable:true}],data:Buffer.from([1])})],lookups:[]})})});
  const runtime=newRuntime();
  const init=(engine=runtime)=>engine.init({rpcUrls:['https://wrong.invalid','https://sol.invalid'],stateDirectory:dir});
  return {runtime,init,state,newRuntime,cleanup:()=>rmSync(dir,{recursive:true,force:true})};
}

test('Solana uses a mainnet RPC, exact units, simulation and persist-before-send',async()=>{
  const {runtime,init,state,cleanup}=fixture();
  try {
    await init();await init();assert.equal(state.readWallet,1);
    const analysis=await runtime.analyze({outer:true,token:mint});
    assert.equal(analysis.payment.symbol,'SOL');
    assert.equal((await runtime.quote({analysisId:analysis.analysisId,amount:'0.1',side:'buy'})).output,'0.0002');
    await assert.rejects(runtime.execute({analysisId:analysis.analysisId,amount:'0.0000000001',side:'buy'}),{code:'INVALID_AMOUNT'});
    state.failed=true;
    await assert.rejects(runtime.execute({analysisId:analysis.analysisId,amount:'0.1',side:'buy'}),{code:'SIMULATION_FAILED'});
    assert.equal(state.sent,0);state.failed=false;state.tooLittle=true;
    await assert.rejects(runtime.execute({analysisId:analysis.analysisId,amount:'0.1',side:'buy'}),{code:'SIMULATION_FAILED'});
    assert.equal(state.sent,0);state.tooLittle=false;state.confirmed=true;
    const trade=await runtime.execute({analysisId:analysis.analysisId,amount:'0.1',side:'buy',intentId:'once'});
    assert.equal(trade.status,'confirmed');assert.equal(trade.assetReceived.status,'received');
    assert.equal(trade.chainId,SOLANA);assert.equal(state.sent,1);
    await assert.rejects(runtime.execute({analysisId:analysis.analysisId,amount:'0.1',side:'buy',intentId:'once'}),{code:'DUPLICATE_INTENT'});
  }finally{cleanup();}
});

test('Solana sell uses the selected percentage of the live associated account balance',async()=>{
  const {runtime,init,state,cleanup}=fixture();
  try {
    await init();state.sell=true;state.confirmed=true;
    const {analysisId}=await runtime.analyze({outer:true,token:mint});
    const trade=await runtime.execute({analysisId,amount:'25%',side:'sell'});
    assert.equal(trade.status,'confirmed');
    assert.equal(state.lastRoute.amount,50n);assert.equal(state.lastRoute.from,mint);assert.equal(state.lastRoute.to,SOL);
    assert.equal(trade.assetReceived,undefined);assert.equal(state.sent,1);
  } finally {cleanup();}
});

test('Solana unknown submission is retained until its blockhash expires, without automatic resend',async()=>{
  const {runtime,init,state,newRuntime,cleanup}=fixture();
  try {
    await init();const {analysisId}=await runtime.analyze({outer:true,token:mint});
    state.timeout=true;
    const params={analysisId,amount:'0.1',side:'buy'};
    const trade=await runtime.execute(params);
    assert.equal(trade.status,'broadcast_unknown');
    const restarted=newRuntime();
    await init(restarted);
    const reopened=await restarted.analyze({outer:true,token:mint});
    await assert.rejects(restarted.execute({...params,analysisId:reopened.analysisId}),{code:'TRANSACTION_UNRESOLVED'});
    state.height=111;
    assert.equal((await restarted.status({txHash:trade.txHash})).status,'expired');
    assert.equal(state.sent,1);
  }finally{cleanup();}
});
