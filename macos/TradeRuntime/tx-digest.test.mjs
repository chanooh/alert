import assert from 'node:assert/strict';
import test from 'node:test';
import {id} from 'ethers';
import bs58 from 'bs58';
import {TradeRuntime} from './runtime.mjs';
import {SolanaRuntime,MAINNET_GENESIS} from './solana-runtime.mjs';

const addr=x=>'0x'+x.repeat(40), hash=x=>'0x'+x.repeat(64), topic=x=>'0x'+x.slice(2).padStart(64,'0');
test('EVM digest reads without a vault, verifies the receipt anchor and does not guess token precision',async()=>{
  const wallet=addr('a'),target=addr('b'),token=addr('c'),blockHash=hash('d'),txHash=hash('e');
  const tx={hash:txHash,blockHash,from:wallet,to:target,value:'0x64',input:'0x12345678'};
  const receipt={transactionHash:txHash,blockHash,blockNumber:'0x20',status:'0x1',
    logs:[{address:token,topics:[id('Transfer(address,address,uint256)'),topic(target),topic(wallet)],data:'0x'+(9007199254740993n).toString(16).padStart(64,'0')}]};
  let signerLoads=0;
  const r=new TradeRuntime({loadSigner:()=>{signerLoads++;throw Error('no signer');},createReadPool:()=>({
    call:async method=>{
      if(method==='eth_getTransactionByHash')return tx;
      if(method==='eth_getTransactionReceipt')return receipt;
      throw Error('metadata down');
    },
    readTrace:async()=>({type:'CALL',from:wallet,to:target,value:'0x64',
      calls:[{type:'CALL',from:target,to:wallet,value:'0x14'},{type:'CALL',from:target,to:wallet,value:'0x20',error:'reverted'}]}),
  })});
  const opts={chainId:56,txHash,wallet,token,rpcUrls:['https://unit.example'],nativeDecimals:0,blockHeight:32,blockHash};
  const result=await r.txDigest(opts);
  assert.equal(signerLoads,0);
  assert.equal(result.inLeg.amount,'9007199254740993');
  assert.equal(result.inLeg.atomic,true);
  assert.equal(result.outLeg.amount,'80');
  assert.equal(result.outLeg.estimated,false);
  await assert.rejects(r.txDigest({...opts,blockHash:hash('1')}),{code:'SOURCE_MISMATCH'});
});

test('Solana digest rotates past an unrelated network; signature and large SPL amounts remain exact',async()=>{
  const sig=bs58.encode(new Uint8Array(64).fill(32)),wallet=bs58.encode(new Uint8Array(32).fill(14));
  const mint='EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v';
  const tx={slot:42,transaction:{signatures:[sig],message:{accountKeys:[wallet],instructions:[]}},
    meta:{err:null,fee:5000,preBalances:[10000],postBalances:[4999],
      postTokenBalances:[{owner:wallet,accountIndex:1,mint,uiTokenAmount:{decimals:6,amount:'9007199254740993'}}]}};
  let sourceCalls=0;
  const r=new SolanaRuntime({loadSigner:()=>assert.fail('unexpected vault load'),createConnection:url=>({
    getGenesisHash:async()=>url.endsWith('one')?'devnet':MAINNET_GENESIS,
    getSourceTransaction:async actual=>{assert.equal(actual,sig);sourceCalls++;return tx;}
  })});
  const opts={txHash:sig,blockHeight:42,rpcUrls:['https://unit.example/one','https://unit.example/two']};
  const result=await r.txDigest(opts);
  assert.equal(result.txHash,sig);
  assert.equal(result.inLeg.amount,'9007199254.740993');
  assert.equal(result.inLeg.symbol,'USDC');
  assert.equal(result.outLeg.amount,'0.000000001');
  assert.equal(sourceCalls,1);
  await assert.rejects(r.txDigest({...opts,blockHeight:43}),{code:'SOURCE_NOT_FOUND'});
});
