# Authenticated RPC relay

This separate HTTPS process forwards requests only to explicitly configured HTTPS endpoints. It does not load wallet keys or sign transactions. Do not place actual tokens, upstream credentials, TLS keys, or private RPC URLs in the repository.

Configuration is provided through the process environment:

- `RELAY_TOKEN`: a random bearer token of at least 32 bytes.
- `RELAY_TARGETS_JSON`: an object mapping target IDs to `{ "url": "https://...", "method": "POST" }`; `method` may be `GET` or `POST`. Optional static `headers` and a per-target `forwardHeaders` allowlist are configured by the operator. The device bearer token is never forwarded.
- `RELAY_TLS_CERT_FILE` and `RELAY_TLS_KEY_FILE`: certificate and private-key paths for the relay's public hostname.
- `RELAY_HOST` and `RELAY_PORT`: listen address and port; defaults are `0.0.0.0` and `8443`.

Start with `node rpc-relay.mjs` after providing these values securely. Clients send the configured HTTP method to `/v1/relay/<target-id>` with `Authorization: Bearer <token>`. Query parameters are appended without changing their encoding; repeated keys and overrides of configured keys are rejected. The host and path cannot be selected by clients. RPC POST bodies are passed through unchanged.

Android sets the RPC target ID per chain for the first configured RPC URL. Provider API targets are separate:

| Target ID | Method | Upstream path |
| --- | --- | --- |
| `kyber-<chainId>-routes` | GET | `/<slug>/api/v1/routes` |
| `kyber-<chainId>-build` | POST | `/<slug>/api/v1/route/build` |
| `okx-chains` | GET | `/api/v6/dex/aggregator/supported/chain` |
| `okx-swap` | GET | `/api/v6/dex/aggregator/swap` |
| `okx-approve` | GET | `/api/v6/dex/aggregator/approve-transaction` |
| `okx-holdings` | GET | `/api/v6/dex/balance/all-token-balances-by-address` |
| `ankr` | POST | `/multichain/<server-configured-key>` |

Use `https://web3.okx.com` for OKX and explicitly allow the four `ok-access-*` headers used by the client. For KyberSwap, match the base URL used by the app: `https://api.kyberswap.com/swap` with an API key, or `https://aggregator-api.kyberswap.com` without one. Allow `x-client-id` and optionally `x-api-key` only for the Kyber targets. Configure `ankr` with the complete private upstream URL on the server; it is never supplied by the device as a relay path. Avoid request logging that records headers, bodies, or private upstream URLs.

Use a valid certificate trusted by Android, restrict access at the firewall when possible, and rotate the bearer token if exposed. The relay must not be configured as an open proxy. Do not retry a transaction by constructing a new signed transaction after a timeout; clients may query the transaction hash and resend the same signed bytes.

Run `node --test test/rpc-relay.test.mjs` for isolated tests. Tests use local HTTP only and never access configured services.
