import { createServer } from 'node:https';
import { readFileSync } from 'node:fs';
import { timingSafeEqual } from 'node:crypto';
import { pathToFileURL } from 'node:url';

const MAX_BODY = 1024 * 1024;
const MAX_RESPONSE = 4 * 1024 * 1024;
const FORWARDABLE = new Set(['x-client-id','x-api-key','ok-access-key','ok-access-sign','ok-access-timestamp','ok-access-passphrase']);

function authorized(header, secret) {
  if (typeof header !== 'string' || !header.startsWith('Bearer ')) return false;
  const actual = Buffer.from(header.slice(7));
  const expected = Buffer.from(secret);
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

async function readLimited(stream, limit) {
  const chunks = [];
  let size = 0;
  for await (const chunk of stream) {
    const part = Buffer.from(chunk);
    size += part.length;
    if (size > limit) throw new Error('size limit');
    chunks.push(part);
  }
  return Buffer.concat(chunks, size);
}

function reply(res, status, body) {
  res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' });
  res.end(JSON.stringify(body));
}

export function validateTargets(targets) {
  if (!targets || typeof targets !== 'object' || Array.isArray(targets)) throw new Error('Invalid targets');
  const validated = new Map();
  for (const [id, target] of Object.entries(targets)) {
    if (!/^[a-z0-9][a-z0-9_-]{0,63}$/.test(id) || !target || typeof target !== 'object') throw new Error('Invalid target');
    const url = new URL(target.url);
    if (url.protocol !== 'https:' || url.username || url.password || url.hash) throw new Error('Target must use HTTPS');
    const method = target.method ?? 'POST';
    if (method !== 'GET' && method !== 'POST') throw new Error('Invalid target method');
    const headers = target.headers ?? {};
    if (!headers || typeof headers !== 'object' || Array.isArray(headers)) throw new Error('Invalid target headers');
    for (const [name, value] of Object.entries(headers)) {
      if (!/^[a-z0-9-]+$/i.test(name) || typeof value !== 'string' || /[\r\n]/.test(value) || /^(host|content-length|connection|transfer-encoding)$/i.test(name)) throw new Error('Invalid target header');
    }
    const forwardHeaders = target.forwardHeaders ?? [];
    if (!Array.isArray(forwardHeaders) || forwardHeaders.some(name => !FORWARDABLE.has(name))) throw new Error('Invalid forwarded header');
    validated.set(id, { url: url.href, method, headers, forwardHeaders });
  }
  return validated;
}

export function createRelayHandler({ token, targets, fetchImpl = fetch, timeoutMs = 8000 }) {
  if (typeof token !== 'string' || Buffer.byteLength(token) < 32) throw new Error('Relay token must be at least 32 bytes');
  const upstreams = validateTargets(targets);
  return async (req, res) => {
    if (!authorized(req.headers.authorization, token)) return reply(res, 401, { error: 'unauthorized' });
    const match = /^\/v1\/relay\/([a-z0-9][a-z0-9_-]{0,63})(?:\?([^#]*))?$/.exec(req.url ?? '');
    if (!match || !upstreams.has(match[1])) return reply(res, 404, { error: 'not found' });
    const target = upstreams.get(match[1]);
    if (req.method !== target.method) return reply(res, 405, { error: 'method not allowed' });
    const url = new URL(target.url);
    if (match[2]) {
      const supplied = new URLSearchParams(match[2]);
      for (const key of new Set(supplied.keys())) {
        if (url.searchParams.has(key) || supplied.getAll(key).length !== 1) return reply(res, 400, { error: 'duplicate query parameter' });
      }
      // Keep original query encoding for APIs that sign the exact request path.
      url.search = url.search ? url.search + '&' + match[2] : '?' + match[2];
    }
    let body;
    try { body = await readLimited(req, MAX_BODY); }
    catch { return reply(res, 413, { error: 'request too large' }); }
    if (req.method === 'GET' && body.length) return reply(res, 400, { error: 'unexpected body' });
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const forwarded = Object.fromEntries(target.forwardHeaders.flatMap(name => {
        const value = req.headers[name];
        return typeof value === 'string' && value.length <= 4096 ? [[name,value]] : [];
      }));
      const headers = { 'content-type': 'application/json', ...forwarded, ...target.headers };
      const response = await fetchImpl(url, { method: target.method, headers, body: target.method === 'POST' ? body : undefined, redirect: 'manual', signal: controller.signal });
      if (response.status >= 300 && response.status < 400) return reply(res, 502, { error: 'upstream redirect refused' });
      const bytes = response.body ? await readLimited(response.body, MAX_RESPONSE) : Buffer.alloc(0);
      res.writeHead(response.status, { 'content-type': response.headers.get('content-type') ?? 'application/json', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' });
      res.end(bytes);
    } catch {
      if (!res.headersSent) reply(res, 502, { error: 'upstream unavailable' });
      else res.destroy();
    } finally { clearTimeout(timer); }
  };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const targets = JSON.parse(process.env.RELAY_TARGETS_JSON ?? '{}');
  const handler = createRelayHandler({ token: process.env.RELAY_TOKEN, targets });
  const port = Number(process.env.RELAY_PORT ?? '8443');
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Invalid relay port');
  const server = createServer({ key: readFileSync(process.env.RELAY_TLS_KEY_FILE), cert: readFileSync(process.env.RELAY_TLS_CERT_FILE) }, handler);
  server.requestTimeout = 15000;
  server.headersTimeout = 10000;
  server.listen(port, process.env.RELAY_HOST ?? '0.0.0.0', () => console.log(`Relay listening on port ${port}`));
}
