import { Interface } from 'ethers';

const address='0xca11bde05977b3631167028862be2a173976ca11';
const multicall=new Interface(['function aggregate3((address target,bool allowFailure,bytes callData)[]) payable returns((bool success,bytes returnData)[])']);
const chunkSize=12;
export async function quoteReads(pool,to,abi,method,argsList) {
  const calls=argsList.map(args=>abi.encodeFunctionData(method,args));
  const read=data=>pool.call('eth_call',[{to,data},'latest']).catch(()=>null);
  const batches=[];
  for(let i=0;i<calls.length;i+=chunkSize) batches.push(calls.slice(i,i+chunkSize));
  const replies=await Promise.all(batches.map(async batch=>{
    if(batch.length>1) {
      try {
        const data=multicall.encodeFunctionData('aggregate3',[batch.map(x=>[to,true,x])]);
        const [rows]=multicall.decodeFunctionResult('aggregate3',await pool.call('eth_call',[{to:address,data},'latest']));
        if(rows.length===batch.length) return rows.map(x=>x.success?x.returnData:null);
      } catch { /* Compatible with RPCs that reject aggregate calls. */ }
    }
    return Promise.all(batch.map(read));
  }));
  return replies.flat().map(result=>{
    if(!result)return null;
    try { return abi.decodeFunctionResult(method,result); } catch { return null; }
  });
}
