export class RuntimeError extends Error {
  constructor(code, message) { super(message); this.code = code; }
}

export class RpcPool {
  constructor(chainId, urls, { fetchFn = fetch, timeoutMs = 10000 } = {}) {
    this.chainId = chainId; this.urls = urls; this.fetchFn = fetchFn; this.timeoutMs = timeoutMs;
    this.verified = new Set(); this.next = 0; this.id = 0;
  }
  async direct(url, method, params, timeoutMs=this.timeoutMs) {
    const requestId = ++this.id;
    const response = await this.fetchFn(url, { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: requestId, method, params }), signal: AbortSignal.timeout(timeoutMs) });
    if (!response.ok) throw new Error('RPC transport failure');
    const body = await response.json();
    if (!body || body.jsonrpc !== '2.0' || body.id !== requestId) throw new Error('Invalid RPC response identity');
    if (body.error) throw Object.assign(new Error(body.error.message || 'RPC error'), { rpcError: true, rpcCode: body.error.code });
    if (!Object.hasOwn(body, 'result')) throw new Error('Invalid RPC response');
    return body.result;
  }
  async verify(url) {
    if (!this.verified.has(url)) {
      if (BigInt(await this.direct(url, 'eth_chainId', [])) !== BigInt(this.chainId)) throw new Error('Wrong chain');
      this.verified.add(url);
    }
  }
  async call(method, params = []) {
    for (let i = 0; i < this.urls.length; i++) {
      const index = (this.next + i) % this.urls.length, url = this.urls[index];
      try { await this.verify(url); const result = await this.direct(url, method, params); this.next = index; return result; }
      catch (error) {
        if (error.rpcError && !(method === 'debug_traceCall' && [-32601, -32602].includes(error.rpcCode))) {
          throw new RuntimeError('RPC_ERROR', `RPC rejected ${method}`);
        }
      }
    }
    throw new RuntimeError('RPC_UNAVAILABLE', `No verified RPC available for chain ${this.chainId}`);
  }
  async readTrace(txHash) {
    const url=this.urls[this.next];
    if(!this.verified.has(url)) return null;
    try {return await this.direct(url,'debug_traceTransaction',[txHash,{tracer:'callTracer',timeout:'800ms'}],1200);}
    catch {return null;}
  }
  async confirmsFinalizedBlock(number, hash) {
    const url = this.urls[this.next];
    if (!this.verified.has(url) || !/^0x[\da-f]+$/i.test(number ?? '') || !/^0x[\da-f]{64}$/i.test(hash ?? '')) return false;
    try {
      const tip = await this.direct(url, 'eth_getBlockByNumber', ['finalized', false], 900);
      if (!/^0x[\da-f]+$/i.test(tip?.number ?? '') || BigInt(tip.number) < BigInt(number)) return false;
      const block = BigInt(tip.number) === BigInt(number) ? tip :
        await this.direct(url, 'eth_getBlockByNumber', [number, false], 900);
      return /^0x[\da-f]+$/i.test(block?.number ?? '') && BigInt(block.number) === BigInt(number)
        && block.hash?.toLowerCase() === hash.toLowerCase();
    } catch { return false; }
  }
  // Never submit signed bytes to a second endpoint after an ambiguous response.
  async broadcast(raw) {
    for (let i = 0; i < this.urls.length; i++) {
      const index = (this.next + i) % this.urls.length, url = this.urls[index];
      try { await this.verify(url); } catch { continue; }
      this.next = index;
      try { return await this.direct(url, 'eth_sendRawTransaction', [raw]); }
      catch { throw new RuntimeError('BROADCAST_UNKNOWN', 'Broadcast outcome is unknown; check the transaction hash before taking further action'); }
    }
    throw new RuntimeError('RPC_UNAVAILABLE', 'No verified RPC available for broadcast');
  }
}
