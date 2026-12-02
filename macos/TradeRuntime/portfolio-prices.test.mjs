import { test } from 'node:test';
import assert from 'node:assert/strict';
import { SolanaPriceBook, valuedHolding } from './portfolio-prices.mjs';

test('valuation filters the exact $0.10 boundary without rounding low balances up',()=>{
  assert.equal(valuedHolding({balance:'0.09999999999999999999',priceUsd:'1'}).valueUsdCents,'9');
  assert.equal(valuedHolding({balanceRaw:'100000',decimals:6,balance:'0',priceUsd:'1'}).valueUsdCents,'10');
  assert.equal(valuedHolding({balanceRaw:'111111111111111111111',decimals:0,priceUsd:'9e-20'}).valueUsdCents,'999');
  assert.equal(valuedHolding({balance:'0.0000000001',priceUsd:'1e-10'}).valueUsdCents,'0');
  assert.equal(valuedHolding({balance:'250000000000',priceUsd:'0'}).valueUsdCents,null);
  assert.equal(valuedHolding({balance:'1',priceUsd:'0.5 USD'}).valueUsdCents,null);
});

test('Jupiter requests up to 50 precise mint IDs per request, caches misses, and throttles keyless calls',async()=>{
  const mints=[...'123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'].slice(0,51).map(c=>'So'+'1'.repeat(33)+c);
  let now=100000, fail=false;
  const calls=[];
  const book=new SolanaPriceBook({key:'',proxy:'direct',now:()=>now,pause:async ms=>{now+=ms;},request:async(url,options)=>{
    if(fail)throw Error('offline');
    assert.equal(url.hostname,'api.jup.ag');
    assert.deepEqual(options.headers,{});
    const ids=url.searchParams.get('ids').split(',');
    calls.push([ids.length,now]);
    return {[ids[0]]:{usdPrice:1e-8}};
  }});
  await book.refresh(mints);
  assert.deepEqual(calls,[[50,100000],[1,102050]]);
  assert.equal(book.price(mints[0]).priceUsd,'1e-8');
  assert.deepEqual(book.price(mints[1]),{});
  await book.refresh(mints);
  assert.equal(calls.length,2);
  fail=true;now+=40000;await book.refresh(mints);
  assert.equal(book.price(mints[0]).priceStale,true);
  assert.equal(book.price(mints[0]).priceUsd,'1e-8');
  now+=300000;
  assert.deepEqual(book.price(mints[0]),{});
});
