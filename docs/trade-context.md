# WalletMonitor trade context

WalletMonitor can attach an optional `trade` object to a normal Alert HTTP
request. The server validates the fields, stores the object and signs it as
part of the alert. The macOS app, macOS web client and Android retain it in alert history. Ordinary
alerts have no `trade` object and continue to use the original signature.

The current producer covers EVM `curve-buy`, `launch-buy`, `curve-candidate`
and `swap` events. Fields are `version` (1), numeric `chainId`, lowercase
`txHash`, lowercase watched `wallet`, `token`, `target` and `kind`. The token
and original transaction target may be empty if unavailable. `target` is the
original transaction's `to`, not necessarily the inner pool or a verified
trading contract. Candidate classifications are evidence, not proof of a safe
or repeatable trade. Solana events do not yet carry this object.

For signing, append the following newline-separated fields to the existing
canonical alert: `trade-v1`, `version`, `chainId`, `txHash`, `wallet`, `token`,
`target`, `kind`. Empty fields are retained. The server rejects unknown trade
fields. The Mac trading view consumes the object, but its trading engine remains
a stub: it does not fetch or modify calldata, sign or broadcast transactions.

## Rollout

Upgrade and verify all receiving clients before enabling the upgraded
WalletMonitor producer. Older clients cannot verify structured alerts and will
reject them. Upgrade the Alert server before the producer, preserve its state,
and verify ordinary alerts alongside structured alerts. Do not restart the live
monitor or send a real transaction as part of a build or test.
