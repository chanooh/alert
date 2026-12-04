import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {connectAsync} from 'mqtt';
import {signAlert} from './dist/security.js';
import {parseWalletEvent} from './dist/wallet-event.js';

const url='http://127.0.0.1:8787/api/alerts', key={'x-api-key':'fixture-admin'};
const post=(body,auth=key)=>fetch(url,{method:'POST',headers:{'content-type':'application/json',...auth},
  body:JSON.stringify(body),signal:AbortSignal.timeout(2000)});
const client=await connectAsync('mqtt://mqtt-test',{reconnectPeriod:0});
const seen=[];
client.on('message',(_topic,payload)=>seen.push(JSON.parse(payload)));
const until=async(predicate)=>{
  for(let i=0;i<60;i++) {if(predicate()) return;await new Promise(resolve=>setTimeout(resolve,50));}
  assert.fail('MQTT delivery was not observed');
};
try {
  await client.subscribeAsync('alert/fixture-device/events',{qos:1});
  const legacy={level:'info',title:'Staged wallet event',message:'Legacy fixture'};
  const ctx={version:1,eventId:'smoke',family:'evm',chain:'bsc',chainId:56,txId:'0x'+'a'.repeat(64),blockHeight:100,
    observedAt:Date.now(),kind:'swap',groups:['test'],direction:'sell',state:'tentative',
    flows:[{direction:'in',asset:'native',atoms:'1230000000000000000',decimals:18,symbol:'BNB'}]};
  assert.equal((await post({...legacy,walletEvent:{...ctx,version:2}})).status,400);
  assert.equal((await post(legacy,{'x-wm-watchdog-key':'wrong'})).status,401);
  const scoped={'x-wm-watchdog-key':(await readFile('/tmp/wm-token','utf8')).trim()};
  assert.equal((await post(legacy,scoped)).status,400);
  const response=await post({...legacy,walletEvent:ctx});
  assert.equal(response.status,202);
  const id=(await response.json()).id;
  const status=await post({health:'locked',scope:'wallet-monitor',level:'critical',deviceId:'not-the-target'},scoped);
  assert.equal(status.status,202);
  const scopedId=(await status.json()).id;
  await until(()=>seen.some(x=>x.id===id)&&seen.some(x=>x.id===scopedId));
  const onWire=seen.find(x=>x.id===id);
  const {signature,walletEventSignature,walletEvent,level,title,message,deviceId,createdAt}=onWire;
  const base={id,level,title,message,deviceId,createdAt};
  assert.equal(walletEvent,parseWalletEvent(ctx));
  assert.equal(signature,signAlert(base,'fixture-secret').signature);
  assert.equal(walletEventSignature,signAlert({...base,walletEvent},'fixture-secret').walletEventSignature);
  const alarm=seen.find(x=>x.id===scopedId);
  assert.equal(alarm.level,'warning');
  assert.equal(alarm.deviceId,'fixture-device');
  const recovered=await post({health:'recovered',scope:'wallet-monitor'},scoped);
  assert.equal(recovered.status,202);
  const recoveredId=(await recovered.json()).id;
  await until(()=>seen.some(x=>x.id===recoveredId));
  assert.match(seen.find(x=>x.id===recoveredId).message,/故障期间未能送出告警，现已恢复/);
  console.log('Isolated HTTP + MQTT staging: legacy signature, wallet extension, and scoped health notification passed');
} finally {await client.endAsync(true);}
