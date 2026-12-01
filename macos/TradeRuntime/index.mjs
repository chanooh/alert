import { createInterface } from 'node:readline';
import { TradeRuntime, publicError } from './runtime.mjs';

const runtime = new TradeRuntime();
const input = createInterface({ input: process.stdin, crlfDelay: Infinity });
for await (const line of input) {
  if (!line.trim()) continue;
  // Requests may overlap; execution is serialized per chain in the runtime.
  void (async () => {
    let request;
    try {
      request = JSON.parse(line);
      if (!request || !Object.hasOwn(request, 'id') || !['init', 'analyze', 'outerAnalyze', 'outerQuote', 'holdingQuote', 'balance', 'execute', 'status', 'intents', 'portfolio', 'speedUp', 'cancelTx', 'inspectUnresolved', 'releaseUnresolved'].includes(request.method)) {
        throw Object.assign(new Error('A request id and supported method are required'), { code: 'INVALID_REQUEST' });
      }
      const result = await runtime[request.method](request.params ?? {});
      process.stdout.write(`${JSON.stringify({ id: request.id, ok: true, result })}\n`);
    } catch (error) {
      process.stdout.write(`${JSON.stringify({ id: request?.id ?? null, ok: false, error: publicError(error) })}\n`);
    }
  })();
}
