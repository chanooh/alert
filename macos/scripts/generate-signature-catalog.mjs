import { readFileSync, readdirSync, writeFileSync, renameSync } from 'node:fs';
import { createRequire } from 'node:module';
import { homedir } from 'node:os';
import { join, relative, resolve } from 'node:path';

// Offline build tool: parse local files as data, never import project modules.
const root=resolve(process.argv[2] ?? join(homedir(), 'projects/tttbot'));
const runtime=resolve(import.meta.dirname,'../TradeRuntime');
const { parse }=createRequire(join(root,'package.json'))('acorn');
const { FunctionFragment }=createRequire(join(runtime,'package.json'))('ethers');
const roots=['Runup','Flaunch','RHdotfun','VibeVibe-mainnet','VibeVibe-v6-create','VibeVibe-testnet',
  'SushiLaunchpad','Elysium','arc/launchpads','ARCv2','FullFun','FourMemeAgent','Peakfun','Unipeg',
  'PoolsFun','Potato','StonkSafeLaunch','StonkBrokers','Candle','Yore','OneSwap','PLabs','GangFair'];
const excluded=new Set(['node_modules','evidence','audits','snapshots','.git','logs','tmp','tmp_code','dist','build']);
const records=new Map(); let parsed=0, skipped=0;
function add(value,source) {
  try {
    const f=typeof value==='string' ? FunctionFragment.from(value) : FunctionFragment.from(value);
    if(['view','pure'].includes(f.stateMutability) || !/^(?:buy(?!back)|sell|purchaseToken|saleToken|swap|launchAndBuy|createAndBuy|createTokenAndBuy)/i.test(f.name)) return;
    const signature=f.format('sighash'); let record=records.get(signature);
    if(!record) records.set(signature,record={abi:f.format('full'),sources:new Set(),names:f.inputs.map(()=>new Set())});
    record.sources.add(source);
    f.inputs.forEach((input,i)=>{if(input.name) record.names[i].add(input.name);});
  } catch { /* Non-ABI strings and invalid fragments. */ }
}
function visit(node,source) {
  if(!node || typeof node!=='object') return;
  if(node.type==='Literal' && typeof node.value==='string' && /^function\s/i.test(node.value)) add(node.value,source);
  if(node.type==='TemplateLiteral' && node.expressions.length===0 && /^function\s/i.test(node.quasis[0].value.cooked ?? '')) add(node.quasis[0].value.cooked,source);
  for(const [key,value] of Object.entries(node)) if(key!=='parent' && value && typeof value==='object') {
    if(Array.isArray(value)) value.forEach(x=>visit(x,source)); else visit(value,source);
  }
}
function json(value,source) {
  if(!value || typeof value!=='object') return;
  if(value.type==='function' && typeof value.name==='string' && Array.isArray(value.inputs)) add(value,source);
  if(Array.isArray(value)) value.forEach(x=>json(x,source));
  else for(const child of Object.values(value)) if(child && typeof child==='object') json(child,source);
}
function walk(dir) {
  let items; try {items=readdirSync(dir,{withFileTypes:true});} catch {return;}
  for(const item of items) {
    if(item.name.startsWith('.') || excluded.has(item.name)) continue;
    const path=join(dir,item.name);
    if(item.isDirectory()) {walk(path); continue;}
    if(!item.isFile() || !/\.(?:m?js|json)$/i.test(item.name) || /(?:test|fixture|lock|state)/i.test(item.name)) continue;
    const source=relative(root,path);
    try {
      const text=readFileSync(path,'utf8'); if(text.length>2_000_000) {skipped++; continue;}
      if(item.name.endsWith('.json')) { if(!/abi|protocol|profile/i.test(item.name)) continue; json(JSON.parse(text),source); }
      else visit(parse(text,{ecmaVersion:'latest',sourceType:'module',allowHashBang:true}),source);
      parsed++;
    } catch {skipped++;}
  }
}
for(const path of roots) walk(join(root,path));
const output=[...records.entries()].sort(([a],[b])=>a.localeCompare(b)).map(([signature,x])=>({signature,abi:x.abi,sources:[...x.sources].sort(),names:x.names.map(n=>[...n].sort())}));
const target=join(runtime,'signature-catalog.generated.json'), temporary=target+'.tmp';
writeFileSync(temporary,JSON.stringify({version:1,entries:output},null,2)+'\n'); renameSync(temporary,target);
console.log(JSON.stringify({filesParsed:parsed,filesSkipped:skipped,signatures:output.length,output:target}));
