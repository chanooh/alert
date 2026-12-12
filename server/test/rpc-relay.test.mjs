import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createRelayHandler, validateTargets } from '../rpc-relay.mjs';

const token = 'test-token-012345678901234567890123456789';
const targets = { rpc: { url: 'https://rpc.example.test/rpc?fixed=1' },
  quote: { url: 'https://api.example.test/quote', method: 'GET', forwardHeaders: ['ok-access-sign'] } };

async function withRelay(fetchImpl, fn, timeoutMs) {
  const server = createServer(createRelayHandler({ token, targets, fetchImpl, timeoutMs }));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  try { await fn(`http://127.0.0.1:${server.address().port}`); }
  finally { await new Promise(resolve => server.close(resolve)); }
}

test('requires authentication and an explicitly configured target', async () => {
  let calls = 0;
  await withRelay(async () => { calls++; return new Response('{}'); }, async base => {
    assert.equal((await fetch(`${base}/v1/relay/rpc`, { method: 'POST' })).status, 401);
    const auth = { authorization: `Bearer ${token}` };
    assert.equal((await fetch(`${base}/v1/relay/unknown`, { method: 'POST', headers: auth })).status, 404);
    assert.equal((await fetch(`${base}/v1/relay/rpc`, { headers: auth })).status, 405);
    assert.equal(calls, 0);
  });
});

test('forwards only to the configured endpoint, preserving JSON and query parameters', async () => {
  let captured;
  await withRelay(async (url, options) => {
    captured = { url: url.href, method: options.method, body: options.body.toString(), authorization: options.headers.authorization };
    return new Response('{"jsonrpc":"2.0","result":"0x1"}', { status: 200, headers: { 'content-type': 'application/json' } });
  }, async base => {
    const body = '{"jsonrpc":"2.0","method":"eth_chainId","id":1}';
    const response = await fetch(`${base}/v1/relay/rpc?extra=value`, { method: 'POST', headers: { authorization: `Bearer ${token}` }, body });
    assert.equal(response.status, 200);
    assert.equal((await response.json()).result, '0x1');
    assert.deepEqual(captured, { url: 'https://rpc.example.test/rpc?fixed=1&extra=value', method: 'POST', body, authorization: undefined });
  });
});

test('refuses redirects and oversized responses', async () => {
  await withRelay(async () => new Response(null, { status: 302, headers: { location: 'https://other.example.test/' } }), async base => {
    assert.equal((await fetch(`${base}/v1/relay/rpc`, { method: 'POST', headers: { authorization: `Bearer ${token}` } })).status, 502);
  });
  await withRelay(async () => new Response(Buffer.alloc(4 * 1024 * 1024 + 1)), async base => {
    assert.equal((await fetch(`${base}/v1/relay/rpc`, { method: 'POST', headers: { authorization: `Bearer ${token}` } })).status, 502);
  });
});

test('preserves signed query encoding and scopes client API headers to their target', async () => {
  const calls = [];
  await withRelay(async (url, options) => {
    calls.push({url: url.href, headers: options.headers});
    return new Response('{}');
  }, async base => {
    const headers = {authorization: `Bearer ${token}`, 'ok-access-sign': 'fixture-signature', cookie: 'not-forwarded'};
    assert.equal((await fetch(`${base}/v1/relay/quote?q=a%20b&other=%2B`, {headers})).status, 200);
    assert.equal(calls[0].url, 'https://api.example.test/quote?q=a%20b&other=%2B');
    assert.equal(calls[0].headers['ok-access-sign'], 'fixture-signature');
    assert.equal(calls[0].headers.authorization, undefined);
    assert.equal(calls[0].headers.cookie, undefined);
    assert.equal((await fetch(`${base}/v1/relay/rpc?fixed=2`, {headers, method:'POST'})).status, 400);
    assert.equal((await fetch(`${base}/v1/relay/quote?q=1&q=2`, {headers})).status, 400);
    assert.equal((await fetch(`${base}/v1/relay/rpc`, {headers, method:'POST'})).status, 200);
    assert.equal(calls[1].headers['ok-access-sign'], undefined);
  });
  assert.throws(() => validateTargets({x: {url:'https://api.example.test', forwardHeaders:['authorization']}}));
});

test('times out an upstream and rejects unsafe target configuration', async () => {
  await withRelay((_url, options) => new Promise((_resolve, reject) => options.signal.addEventListener('abort', () => reject(new Error('aborted')))), async base => {
    assert.equal((await fetch(`${base}/v1/relay/rpc`, { method: 'POST', headers: { authorization: `Bearer ${token}` } })).status, 502);
  }, 20);
  assert.throws(() => validateTargets({ bad: { url: 'http://internal.test/' } }));
  assert.throws(() => validateTargets({ bad: { url: 'https://user:pass@example.test/' } }));
  assert.throws(() => validateTargets({ bad: { url: 'https://example.test/', headers: { host: 'localhost' } } }));
});
