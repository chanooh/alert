import { createInterface } from 'node:readline';
import { TradeRuntime, publicError } from './runtime.mjs';

const runtime = new TradeRuntime();
let solana;
let btc;
const solanaMethods=['init','analyze','quote','holdingQuote','balance','execute','status','intents','portfolio','txDigest'];
const btcMethods=['inspect'];
const input = createInterface({ input: process.stdin, crlfDelay: Infinity });
for await (const line of input) {
  if (!line.trim()) continue;
  // Requests may overlap; execution is serialized per chain in the runtime.
  void (async () => {
    let request;
    try {
      request = JSON.parse(line);
      const solanaMethod=typeof request?.method==='string'&&request.method.startsWith('solana:')?request.method.slice(7):null;
      const btcMethod=typeof request?.method==='string'&&request.method.startsWith('btc:')?request.method.slice(4):null;
      if (!request || !Object.hasOwn(request, 'id') || !(solanaMethod ? solanaMethods.includes(solanaMethod) : btcMethod ? btcMethods.includes(btcMethod) : ['init', 'analyze', 'outerAnalyze', 'outerQuote', 'holdingQuote', 'balance', 'txDigest', 'analyzeMint', 'executeMint', 'execute', 'status', 'intents', 'portfolio', 'speedUp', 'cancelTx', 'inspectUnresolved', 'releaseUnresolved'].includes(request.method))) {
        throw Object.assign(new Error('A request id and supported method are required'), { code: 'INVALID_REQUEST' });
      }
      const engine=solanaMethod
        ?(await (solana??=import('./solana-runtime.mjs').then(({SolanaRuntime})=>new SolanaRuntime())))
        :btcMethod
          ?(await (btc??=import('./btc-runtime.mjs').then(({BtcRuntime})=>new BtcRuntime())))
          :runtime;
      const result = await engine[solanaMethod||btcMethod||request.method](request.params ?? {});
      process.stdout.write(`${JSON.stringify({ id: request.id, ok: true, result })}\n`);
    } catch (error) {
      process.stdout.write(`${JSON.stringify({ id: request?.id ?? null, ok: false, error: publicError(error) })}\n`);
    }
  })();
}
