import { test } from 'node:test';
import assert from 'node:assert/strict';
import { Keypair } from '@solana/web3.js';
import { TOKEN_PROGRAM_ID, TOKEN_2022_PROGRAM_ID, getAssociatedTokenAddressSync } from '@solana/spl-token';
import { EvmWalletHoldings, mergeWalletHoldings } from './wallet-holdings.mjs';
import { splWalletHoldings, SolanaRuntime, MAINNET_GENESIS } from './solana-runtime.mjs';
import { valuedHolding } from './portfolio-prices.mjs';

const address = n => '0x'+n.repeat(40);
const owner = address('1'), token = address('a'), second = address('b');
test('OKX inventories retain nonzero balances without chain history or decimal metadata, including dust',async()=>{
  let data=[{tokenAssets:[
    {chainIndex:'56',address:owner,tokenContractAddress:token.toUpperCase().replace('0X','0x'),balance:'0.000000000000000001',symbol:'T\u202eEST',isRiskToken:true,tokenPrice:'1000000000000000000'},
    {chainIndex:'56',address:owner,tokenContractAddress:second,balance:'0',rawBalance:'0'},
    {chainIndex:'56',address:second,tokenContractAddress:second,balance:'12',rawBalance:'12'},
    {chainIndex:'1',address:owner,tokenContractAddress:second,balance:'12',rawBalance:'12'},
    {chainIndex:'56',address:owner,tokenContractAddress:address('0'),balance:'12',rawBalance:'12'}
  ]}];
  const wallet=new EvmWalletHoldings({client:()=>({request:async(path,p)=>{
    if(path.endsWith('/supported/chain'))return [{chainIndex:'56'}];
    assert.equal(p.excludeRiskToken,'1');assert.equal(p.address,owner);assert.equal(p.chains,'56');
    if(!data)throw Error('network down');
    return data;
  }})});
  await wallet.refresh(owner,[56,33002]);
  const found=wallet.snapshot([56,33002]);
  assert.deepEqual(found.coverage.map(x=>x.status),['ready','unsupported']);
  assert.deepEqual(found.holdings.map(x=>[x.token,x.balance,x.risky,x.symbol]),[[token,'0.000000000000000001',true,'TEST']]);
  assert.equal(valuedHolding(found.holdings[0]).valueUsdCents,null);
  data=null;
  await wallet.refresh(owner,[56,33002]);
  assert.equal(wallet.snapshot([56]).holdings[0].inventoryStale,true);
  data=[];
  await wallet.refresh(owner,[56]);
  assert.deepEqual(wallet.snapshot([56]).holdings,[]);
  assert.equal(wallet.snapshot([56]).coverage[0].status,'ready');
});

test('Explorer pagination preserves partial results and merges on-chain order balances without duplicate rows',async()=>{
  let breakPage=false;
  const wallet=new EvmWalletHoldings({proxy:'direct',client:()=>({request:async()=>[{chainIndex:'56'}]}),
    readExplorer:async url=>{
      assert.equal(url.searchParams.get('type'),'ERC-20');
      const page=url.searchParams.get('items_count');
      if(breakPage&&page)throw Error('later page unavailable');
      return {items:[{value:page?'200':'20',token:{address_hash:page?second:token,type:'ERC-20',decimals:'1',symbol:'A',exchange_rate:'1.25'}}],
        next_page_params:page?null:{items_count:50,value:'20'}};
    }});
  await wallet.refresh(owner,[1]);assert.equal(wallet.snapshot([1]).holdings.length,2);
  breakPage=true;await wallet.refresh(owner,[1]);
  const snap=wallet.snapshot([1]);
  assert.equal(snap.coverage[0].status,'partial');assert.equal(snap.holdings.length,2);
  const merged=mergeWalletHoldings([{chainId:1,token,balance:'0',balanceRaw:'0',buyCount:1}],snap.holdings);
  assert.equal(merged.length,2);assert.equal(merged.find(x=>x.token===token).balance,'0');
  assert.equal(merged.find(x=>x.token===token).inventoryStale,false);
  assert.equal(valuedHolding(merged.find(x=>x.token===token)).valueUsdCents,'0');
  assert.equal(valuedHolding(merged.find(x=>x.token===second)).valueUsdCents,'2500');
});

test('Ankr fallback scopes balances to the same chain and wallet and paginates',async()=>{
  const calls=[];
  const wallet=new EvmWalletHoldings({client:()=>({request:async()=>{throw Error('OKX unavailable');}}),proxy:'direct',ankrKey:'fixture',
    readAnkr:async(url,{body})=>{
      assert.equal(url.hostname,'rpc.ankr.com');
      assert.equal(body.method,'ankr_getAccountBalance');
      assert.deepEqual(body.params.blockchain,['bsc']);
      calls.push(body.params.pageToken);
      const asset={blockchain:'bsc',holderAddress:owner,contractAddress:body.params.pageToken?second:token,
        balanceRawInteger:'50000000',tokenDecimals:8,tokenSymbol:'A',tokenType:'ERC20',tokenPrice:'0.20'};
      return {jsonrpc:'2.0',id:body.id,result:{assets:[asset,{...asset,contractAddress:address('c'),holderAddress:second}],
        nextPageToken:body.params.pageToken?'':'cursor'}};
    }});
  await wallet.refresh(owner,[56]);
  const {holdings,coverage}=wallet.snapshot([56]);
  assert.deepEqual(calls,[undefined,'cursor']);
  assert.equal(coverage[0].source,'Ankr');
  assert.deepEqual(holdings.map(x=>valuedHolding(x).valueUsdCents),['10','10']);
});

const key=n=>Keypair.fromSeed(new Uint8Array(32).fill(n)).publicKey;
const solOwner=key(10), solMint=key(11), altMint=key(12);
const splRow=(program,mint,pubkey,amount,state='initialized')=>({pubkey,account:{owner:program,data:{parsed:{info:{
  mint:String(mint),owner:String(solOwner),state,tokenAmount:{amount,decimals:6}
}}}}});
test('Solana groups case-sensitive mints and does not promise sale of non-ATA or frozen balances',()=>{
  const ata=getAssociatedTokenAddressSync(solMint,solOwner,false,TOKEN_PROGRAM_ID);
  const one=splRow(TOKEN_PROGRAM_ID,solMint,ata,'500'), two=splRow(TOKEN_PROGRAM_ID,solMint,key(13),'10');
  const result=splWalletHoldings([one,two,one],solOwner,TOKEN_PROGRAM_ID);
  assert.equal(result.partial,false);assert.equal(result.holdings.get(String(solMint)).balanceRaw,'510');
  assert.equal(result.holdings.get(String(solMint)).sellableRaw,'500');
  assert.equal(splWalletHoldings([{...one,account:{...one.account,data:{}}}],solOwner,TOKEN_PROGRAM_ID).partial,true);
  assert.equal(splWalletHoldings([splRow(TOKEN_PROGRAM_ID,solMint,ata,'10','frozen')],solOwner,TOKEN_PROGRAM_ID).holdings.get(String(solMint)).sellableRaw,'0');
});

test('Solana scans both token programs and keeps successful last-known rows if one backend fails',async()=>{
  let failed=false;
  const runtime=new SolanaRuntime({createPriceBook:()=>({refresh:async()=>{},price:()=>({priceUsd:'0.5',priceSource:'Jupiter'})})});
  runtime.signer={publicKey:solOwner};runtime.journal={entries:[]};
  runtime.endpoints.set('test',{connection:{getGenesisHash:async()=>MAINNET_GENESIS,getParsedTokenAccountsByOwner:async(_, {programId})=>{
    if(programId.equals(TOKEN_2022_PROGRAM_ID)&&failed)throw Error('RPC unavailable');
    const mint=programId.equals(TOKEN_2022_PROGRAM_ID)?altMint:solMint;
    return {value:[splRow(programId,mint,getAssociatedTokenAddressSync(mint,solOwner,false,programId),'5')]};
  }}});
  const good=await runtime.portfolio({discoverHoldings:true});
  assert.equal(good.holdings.length,2);assert.equal(good.walletCoverage[0].status,'ready');
  failed=true;const partial=await runtime.portfolio({discoverHoldings:true});
  assert.equal(partial.walletCoverage[0].status,'partial');
  assert.equal(partial.holdings.find(x=>x.token===String(altMint)).inventoryStale,true);
  assert.equal(partial.holdings.find(x=>x.token===String(solMint)).inventoryStale,undefined);
});
