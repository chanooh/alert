# Android EVM trading

The Trade tab handles EVM orders on the phone. Alert ingestion and ACK transport
are independent of trading, and notifications never sign or send orders.

## Setup and use

- In Settings > Trading Wallet, select the existing WalletVault envelope and
  32-byte unlock file. No Mac export is needed. If the file picker hides dot
  files, select an identically copied file with a visible name instead. Use
  trusted local transfer; delete the copies from shared mobile storage after
  verifying import. Only the EVM entry is retained, encrypted by Android
  Keystore with device-credential protection. Unlock once per app session.
- In Trade > Chain settings, import the Mac Alert settings JSON (uses only
  `trade.chainProfiles` and `trade.customChains`) or its RPC registry (uses
  `chains[].endpoints[].url`). Import the registry as well if the Mac relies on
  RPC fallbacks outside its settings file. These files can include RPC access
  tokens. Transfer them privately. Android settings are independent thereafter.
- Trading traffic attempts the phone's 10808 and 2080 local HTTP/SOCKS routes,
  reuses a recent successful route, and can fall back to the configured
  [authenticated HTTPS relay](../server/RPC_RELAY.md). There is no direct
  upstream fallback. Set the relay RPC target per chain; API credentials and
  relay authentication are stored separately from notification credentials.
- From a notice, open the Trade tab with its prefilled transaction or token.
  Manual token addresses and transaction hashes are also supported. Select
  the amount, then explicitly press Buy or Sell. The order is freshly quoted.
  Approval, when needed, is simulated and confirmed before the swap. A swap
  that does not simulate successfully is not signed. The default slippage is
  100%; this is not price protection. Lower the slippage when appropriate.
- Recent eligible structured notices and ordinary notices with an unambiguous
  explorer chain and transaction hash are pre-read without a signing key.
  Successful mined transaction/receipt snapshots are kept on the device. When
  restored from disk, the RPC chain and block hash are checked before reuse;
  mismatched snapshots are discarded and network errors do not delete them.
- Orders are stored locally and are not synced to the Mac. After an ambiguous
  send the app checks the original hash and may resend only the identical
  signed bytes. The Orders tab can refresh status, resend the original, or
  explicitly speed up/cancel a node-visible pending transaction.

## Coverage

- Implemented route families: Four.meme V1/V2, Flap, RH.fun and ASCII ENV adapters
  for buys and supported sells, and OpenFour buys. Historical ABI inference
  supports eligible static native/ERC-20 funded buy calls and an empty-permit
  `swapExactInput` tuple; a four-word unknown selector can also be inferred
  from independently corroborating nearby transactions and runtime code.
  Not every ABI shape can be rebuilt. ERC-20 input
  requires a single identifiable payment flow. Unknown inferred contracts
  remain subject to simulation before signing.
- Outer routes: native Uniswap/PancakeSwap V2/V3 and Aerodrome where deployed,
  KyberSwap and OKX on supported chains. Adding an EVM chain does not guarantee
  the existence of a supported DEX or a route for every asset.
- Holdings: chain-native balance, supported OKX/Ankr/Blockscout token inventory,
  plus chain checks for assets from local orders and manually tracked tokens.
  Ankr requires a Multichain API key in the phone's API settings. To use it via
  the HTTPS relay, the server also needs a configured `ankr` target.
  Missing index coverage or unpriced assets are not represented as zero.
  Solana is not included.

## Verification

Run `gradle :app:testDebugUnitTest :app:assembleDebug` with Android SDK 36.
Trade fixtures use fake keys and mocked transports. No live transaction is
needed to validate wallet import format, signature recovery, calldata,
simulation order, journal writes, timeout replay or nonce replacement.
Verify locked-device import/unlock and proxy behavior on a real Android device
before using an APK with a real wallet.
