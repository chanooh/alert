import assert from 'node:assert/strict';
import test from 'node:test';
import {AbiCoder,encodeBytes32String,id} from 'ethers';
import bs58 from 'bs58';
import {TradeRuntime} from './runtime.mjs';
import {SolanaRuntime,MAINNET_GENESIS} from './solana-runtime.mjs';
import {RpcPool} from './rpc.mjs';

const addr=x=>'0x'+x.repeat(40), hash=x=>'0x'+x.repeat(64), topic=x=>'0x'+x.slice(2).padStart(64,'0');
test('finality requires the matching canonical block and finalized head',async()=>{
  const pool=new RpcPool(56,['https://unit.example']);
  pool.verified.add('https://unit.example');
  pool.direct=async(_url,_method,[tag])=>tag==='finalized'
    ?{number:'0x20',hash:hash('a')}
    :{number:'0x10',hash:hash('b')};
  assert.equal(await pool.confirmsFinalizedBlock('0x10',hash('b')),true);
  assert.equal(await pool.confirmsFinalizedBlock('0x10',hash('c')),false);
  assert.equal(await pool.confirmsFinalizedBlock('0x21',hash('a')),false);
  pool.direct=async()=>{throw Error('unsupported')};
  assert.equal(await pool.confirmsFinalizedBlock('0x10',hash('b')),false);
});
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

test('read-only digests share in-flight and cached token metadata across trades, including legacy bytes32 symbols',async()=>{
  const token=addr('c'),wallet=addr('a'),target=addr('b'),blockHash=hash('d');
  const methods={decimals:0,symbol:0,name:0};
  const signatures=Object.fromEntries(Object.keys(methods).map(method=>[id(method+'()').slice(0,10),method]));
  const coder=AbiCoder.defaultAbiCoder();
  const pool={call:async(method,params)=>{
    if(method==='eth_getTransactionByHash') return {hash:params[0],blockHash,from:wallet,to:target,value:'0x0',input:'0x'};
    if(method==='eth_getTransactionReceipt') return {transactionHash:params[0],blockHash,blockNumber:'0x20',logs:[],status:'0x1'};
    if(method==='eth_call') {
      const fn=signatures[params[0].data];
      if(fn) methods[fn]++;
      if(fn==='symbol') return encodeBytes32String('LEGACY');
      if(fn==='name') return coder.encode(['string'],['Synthetic token name']);
      return coder.encode(['uint256'],[6]);
    }
    throw Error(method);
  }};
  const r=new TradeRuntime({loadSigner:()=>assert.fail('unexpected signer load'),createReadPool:()=>pool});
  const options={chainId:56,token,wallet,blockHash,blockHeight:32,rpcUrls:['https://unit.example']};
  const [first,second]=await Promise.all(['e','f'].map(x=>r.txDigest({...options,txHash:hash(x)})));
  assert.equal(first.tokenSymbol,'LEGACY');
  assert.equal(second.tokenName,'Synthetic token name');
  assert.equal((await r.txDigest({...options,txHash:hash('1')})).tokenName,'Synthetic token name');
  assert.deepEqual(methods,{decimals:1,symbol:1,name:1});
  await r.txDigest({...options,chainId:8453,txHash:hash('2')});
  assert.deepEqual(methods,{decimals:2,symbol:2,name:2});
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

test('EVM digest resolves V4 single/multi-hop native sells, OKX OrderRecord, and suppresses ABI noise on swaps',async()=>{
  const coder=AbiCoder.defaultAbiCoder();
  const wallet=addr('a'), target=addr('b'), token=addr('c'), blockHash=hash('d'), txHash=hash('e');
  const transferSig=id('Transfer(address,address,uint256)');
  const v4Sig=id('Swap(bytes32,address,int128,int128,uint160,uint128,int24,uint24)');
  const orderSig=id('OrderRecord(address,address,address,uint256,uint256)');
  const makeRuntime=(tx,receipt)=>new TradeRuntime({loadSigner:()=>assert.fail('no signer'),createReadPool:()=>({
    call:async(method,params)=>{
      if(method==='eth_getTransactionByHash') return tx;
      if(method==='eth_getTransactionReceipt') return receipt;
      if(method==='eth_call') {
        if(params[0].data===id('decimals()').slice(0,10)) return coder.encode(['uint8'],[18]);
        if(params[0].data===id('symbol()').slice(0,10)) return coder.encode(['string'],['YIELD']);
        if(params[0].data===id('name()').slice(0,10)) return coder.encode(['string'],['Yield']);
      }
      throw Error(method);
    }
  })});

  // 1. Robinhood V4 native sell
  const rhTx={hash:txHash,blockHash,from:wallet,to:target,value:'0x0',input:'0x3593564c00'};
  const rhRc={transactionHash:txHash,blockHash,blockNumber:'0x20',status:'0x1',logs:[
    {address:token,topics:[transferSig,topic(wallet),topic(target)],data:coder.encode(['uint256'],[5000000000000000000n])},
    {address:addr('9'),topics:[v4Sig,hash('1'),topic(target)],data:coder.encode(['int128','int128','uint160','uint128','int24','uint24'],[250000000000000000n,-5000000000000000000n,1n,1n,0,3000])},
  ]};
  const rhDigest=await makeRuntime(rhTx,rhRc).txDigest({chainId:4663,txHash,wallet,rpcUrls:['https://unit.example'],blockHash,blockHeight:32});
  assert.equal(rhDigest.inLeg.symbol,'ETH');
  assert.equal(rhDigest.inLeg.amount,'0.25');
  assert.equal(rhDigest.inLeg.estimated,false);
  assert.ok(!rhDigest.note.includes('未匹配本地 ABI'));

  // 2. Elysium multi-hop V4 native sell with WHYPE transfer
  const whype='0xba876237b0f021a6c6d852d6c26e107997cc5e81';
  const elRc={transactionHash:txHash,blockHash,blockNumber:'0x20',status:'0x1',logs:[
    {address:token,topics:[transferSig,topic(wallet),topic(target)],data:coder.encode(['uint256'],[10000000000000000000n])},
    {address:addr('9'),topics:[v4Sig,hash('1'),topic(target)],data:coder.encode(['int128','int128','uint160','uint128','int24','uint24'],[-10000000000000000000n,300n,1n,1n,0,3000])},
    {address:addr('9'),topics:[v4Sig,hash('2'),topic(target)],data:coder.encode(['int128','int128','uint160','uint128','int24','uint24'],[4000000000000000000n,-290n,1n,1n,0,3000])},
    {address:whype,topics:[transferSig,topic(addr('9')),topic(target)],data:coder.encode(['uint256'],[4000000000000000000n])},
  ]};
  const elDigest=await makeRuntime({...rhTx,input:'0x4d819a2a00'},elRc).txDigest({chainId:99901,txHash,wallet,rpcUrls:['https://unit.example'],blockHash,blockHeight:32});
  assert.equal(elDigest.inLeg.symbol,'HYPE');
  assert.equal(elDigest.inLeg.amount,'4.0');
  assert.ok(!elDigest.note.includes('未匹配本地 ABI'));

  // 3. Robinhood OKX OrderRecord sell
  const okxRc={transactionHash:txHash,blockHash,blockNumber:'0x20',status:'0x1',logs:[
    {address:token,topics:[transferSig,topic(wallet),topic(target)],data:coder.encode(['uint256'],[2000000000000000000n])},
    {address:target,topics:[orderSig],data:coder.encode(['address','address','address','uint256','uint256'],[token,'0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee',wallet,2000000000000000000n,100000000000000000n])},
  ]};
  const okxDigest=await makeRuntime({...rhTx,input:'0x0c307f7600'},okxRc).txDigest({chainId:4663,txHash,wallet,rpcUrls:['https://unit.example'],blockHash,blockHeight:32});
  assert.equal(okxDigest.inLeg.symbol,'ETH');
  assert.equal(okxDigest.inLeg.amount,'0.1');
  assert.equal(okxDigest.inLeg.estimated,false);
  assert.ok(!okxDigest.note.includes('未匹配本地 ABI'));

  // 4. ERC-721 vault-custody mint with unknown selector should NOT warn "未匹配本地 ABI"
  const nftRc={transactionHash:txHash,blockHash,blockNumber:'0x20',status:'0x1',logs:[
    {address:token,topics:[transferSig,topic('0x0000000000000000000000000000000000000000'),topic(token),hash('42')],data:'0x'},
  ]};
  const nftDigest=await makeRuntime({...rhTx,to:token,input:'0xfdb4489d00000000'},nftRc).txDigest({chainId:56,txHash,wallet,token,rpcUrls:['https://unit.example'],blockHash,blockHeight:32});
  assert.ok(!nftDigest.note.includes('未匹配本地 ABI'));
});

test('Solana digest skips ComputeBudget for target program and resolves Metaplex token metadata',async()=>{
  const sig=bs58.encode(new Uint8Array(64).fill(33)),wallet=bs58.encode(new Uint8Array(32).fill(15));
  const mint=bs58.encode(new Uint8Array(32).fill(21));
  const pumpSwap='pAMMBay6oceH9fJKBRHGP5D4bD4sWpmSwMn52FMfXEA';
  const tx={slot:88,transaction:{signatures:[sig],message:{accountKeys:[wallet],instructions:[
    {programId:'ComputeBudget111111111111111111111111111111'},
    {programId:pumpSwap},
  ]}},meta:{err:null,fee:5000,preBalances:[2_000_000_000],postBalances:[1_000_000_000],
    postTokenBalances:[{owner:wallet,accountIndex:1,mint,uiTokenAmount:{decimals:6,amount:'123456789'}}]}};
  // Build minimal Borsh Metaplex metadata account buffer: 65-byte header + name + symbol
  const encodeStr=s=>{const b=Buffer.from(s,'utf8');const l=Buffer.alloc(4);l.writeUInt32LE(b.length,0);return Buffer.concat([l,b]);};
  const metaBuf=Buffer.concat([Buffer.alloc(65),encodeStr('Demo Coin'),encodeStr('DEMO')]);
  const r=new SolanaRuntime({loadSigner:()=>assert.fail('no vault'),createConnection:()=>({
    getGenesisHash:async()=>MAINNET_GENESIS,
    getSourceTransaction:async()=>tx,
    getAccountInfo:async()=>({data:metaBuf}),
  })});
  const res=await r.txDigest({txHash:sig,blockHeight:88,rpcUrls:['https://unit.example']});
  assert.equal(res.target,pumpSwap);
  assert.equal(res.tokenSymbol,'DEMO');
  assert.equal(res.tokenName,'Demo Coin');
  assert.equal(res.inLeg.symbol,'DEMO');
});
