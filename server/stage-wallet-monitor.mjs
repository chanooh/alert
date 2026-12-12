import {spawnSync} from 'node:child_process';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';

const [tag,action]=process.argv.slice(2);
if(!/^[a-z0-9][a-z0-9-]{5,39}$/.test(tag??'')) throw Error('usage: stage-wallet-monitor.mjs TAG');
const local=fileURLToPath(new URL('.',import.meta.url));
const host=process.env.ALERT_DEPLOY_HOST, keyPath=process.env.ALERT_DEPLOY_SSH_KEY;
if(!host || !keyPath) throw Error('Set ALERT_DEPLOY_HOST and ALERT_DEPLOY_SSH_KEY');
const dest='/home/ubuntu/alert/releases/'+tag;
const opts=['-i',keyPath,'-o','IdentitiesOnly=yes','-o','BatchMode=yes','-o','ConnectTimeout=10'];
const run=(cmd,args)=>{
  const r=spawnSync(cmd,args,{stdio:'inherit',timeout:180000});
  if(r.status!==0) throw Error(cmd+' failed ('+(r.status??'timeout')+')');
};
const ssh=script=>run('ssh',['-T',...opts,host,script]);
const files=['index.ts','mqtt.ts','security.ts','store.ts','wallet-event.ts'];
if(action==='test') {
  run('scp',[...opts,join(local,'test','staging-wallet-monitor.sh'),host+':'+dest+'/']);
  run('scp',[...opts,join(local,'test','staging-wallet-monitor.mjs'),host+':'+dest+'/']);
  ssh("bash '"+dest+"/staging-wallet-monitor.sh' '"+tag+"' '"+dest+"'");
  process.exit(0);
}
if(action) throw Error('unsupported staging action');
ssh("install -d -m 700 '"+dest+"/src'");
run('scp',[...opts,...['Dockerfile','package.json','tsconfig.json'].map(file=>join(local,file)),host+':'+dest+'/']);
run('scp',[...opts,...files.map(file=>join(local,'src',file)),host+':'+dest+'/src/']);
ssh("set -eu; docker build -t 'server-alert-server:"+tag+"' '"+dest+"'; docker image inspect --format '{{.Id}}' 'server-alert-server:"+tag+"'");
