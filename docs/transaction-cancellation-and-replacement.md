# Transaction Cancellation and Replacement

A send that has not confirmed yet can be cancelled or replaced. The pre-signed cancel is the main protection: Lensly signs it together with the send, so Lumio can cancel at once without a trip to Lensly.

This page explains the pre-signed cancel, its limits, and each chain. Lensly is the offline signer app. Lumio is the companion app: it builds and broadcasts transactions and holds no wallet key.

## The pre-signed cancel

When Lensly signs a send, it also signs a cancel for the same slot (the part of the chain that only one transaction can take; see Terms below). Lumio stores the signed cancel.

The user signs once in Lensly. A single "Hold to Sign Both" signs the send and its cancel together. There is no second signing step and no second QR round trip.

Lumio's send review shows the cancel that the request carries, with the most its fee can be. The cancel is priced from the fee the review shows, so its fee can be higher than the send's. A Solana cancel always has the priority fee on, and an Algorand cancel pays ten times the minimum fee, or more when the send's fee or the fee per byte needs it.

If the user panics after a send, Cancel is one tap in Lumio: there is no trip to Lensly, and the cancel is broadcast at once.

A replacement carries no pre-signed cancel on any chain: Cancel uses a stored cancel only for a send with one attempt.

A cancel must reuse the send's slot, and wallet keys stay offline, so a cancel made only after the mistake would need Lensly. The pre-signed cancel removes that trip.

What the pre-signed cancel is on each chain:

- **EVM:** a transfer of zero to the sender's own address, at the same nonce.
- **Bitcoin:** the coins that the send's pending attempt spends, sent to one change address of the sending account (`BtcCancel`). Lensly signs only that shape (`BtcCancelShape`). Coins that cannot pay the Fast fee pay what leaves the dust limit, while that still replaces the send.
- **Solana:** the send's durable nonce advanced, then 0 SOL from the account to itself (`SolanaCancel`).
- **Algorand:** a payment of 0 ALGO to the sender's own address in the send's lease and rounds (`AlgorandCancel`). It needs the send's lease, and Lumio sets one on every send (`AlgorandSend.newLease()`).

Limits:

- **The fee is fixed when the cancel is signed.** After a fee rise, the stored cancel can be too low to replace the send. Lumio then offers a fresh cancel, signed by Lensly at the network's current Fast fee, raised if needed to the minimum a replacement must pay. Change Fee stays available on that cancel.
- **A cancel can still lose.** If the original confirms first, the cancel cannot confirm. On EVM and Bitcoin the higher fee most likely wins. On Solana the first one the network processes wins. On Algorand the docs do not say which one confirms; in runs on testnet and on a one-node LocalNet, the first was kept and the second refused, even at a higher fee (see Algorand below).
- **A confirmed send cannot be cancelled.**

## Terms

- **Slot.** The part of a chain that only one transaction can take. On EVM it is the account nonce. On Bitcoin it is the coin being spent. On Solana it is a durable nonce value. On Algorand it is a lease.
- **Cancel.** A second signed transaction in the same slot that returns the funds to the sender. If it confirms first, the original cannot confirm.
- **Replace.** A second signed transaction in the same slot that pays a new recipient or amount, or a new fee.
- **Pending.** Broadcast, not yet confirmed.

## Support by chain

| Chain | Cancel | Replace | Which transaction confirms |
|---|---|---|---|
| EVM | Yes | Yes | The one with the higher fee most likely wins, if it pays the pool's price bump. |
| Bitcoin | Yes, if the original signals replaceability | Yes, under the same condition | The one with the higher fee most likely wins. No replacement can confirm once a block holds the original. |
| Solana | Yes, through a durable nonce | Yes, through a durable nonce | The first one the network processes wins. The fee does not decide it. |
| Algorand | Yes, through the send's lease (every Lumio send has one) | Yes, through the send's lease | Only one can confirm. The docs do not say which. In runs on testnet and LocalNet, the first was kept and the second refused, even at a higher fee. |

## What the screens show

Decision (2026-12-07): the screens are to follow these rules. The chain sections name the code that builds each cancel and replace on master.

- Cancel comes first and is straight-through. Every field is prefilled. The user reads once, top to bottom, taps Cancel, and the cancel is broadcast at once. The path has the fewest taps the chain allows.
- Replace is the advanced path. It is supported and less prominent than Cancel. It is used for a send stuck on a low fee or after a sudden fee rise.
- The cancel fee for a fresh cancel is the network's current Fast fee, raised if needed to the minimum a replacement must pay. Change Fee stays available.
- Every transaction broadcast for a send is shown, with its transaction ID, fee, time and status. Each attempt is green when its outcome is the one the user wanted and red when it is the opposite. After the outcome, the history shows which one confirmed.
- The screens say plainly that both transactions are signed and that only one can confirm.
- A sentence about what can happen says "can", never "will".
- Wallet keys stay offline. Lensly signs every cancel and every replacement.

Replace through a new transaction: any transaction can reuse the pending send's slot. The mechanism differs by chain (see each chain below).

## EVM

An EVM account numbers its transactions with a nonce. The node's transaction pool, the list of transactions waiting to be included, keeps one pending transaction per nonce. A second transaction with the same nonce replaces the pending one only if it pays at least `PriceBump` percent more, the pool's price-bump setting.

The default is 10. The go-ethereum source describes the setting as the "minimum price bump percentage to replace an already existing transaction (nonce)" (core/txpool/legacypool/legacypool.go:147, default at :163, at commit 91bc0a9482cbab7c2f05696eb73dd4b9a0fea5b1, https://github.com/ethereum/go-ethereum/blob/91bc0a9482cbab7c2f05696eb73dd4b9a0fea5b1/core/txpool/legacypool/legacypool.go).

- **Cancel:** a transfer of zero to the sender's own address, at the same nonce, with the higher fee.
- **Replace:** a transfer to a new recipient or amount, at the same nonce, with the higher fee. A new transaction reuses the pending send's nonce through the custom nonce field (#2763).
- **Which one confirms:** the higher fee most likely wins, because it takes the pool slot. Once a block includes one of them, the other cannot confirm. Other clients' pool rules were not checked.
- **Limit:** a replacement must be broadcast before a block includes the original.
- **Lumio today:** the send reads the pending count (`EvmSend`, `reads.pendingNonce`), and the nonce reader returns it when asked (`EvmCalls`, function `nonce`). Cancel is built (`EvmCancel`). Replace is built through the Nonce field of the network fee sheet's Advanced section, which starts at the pending count (`NetworkFeeSheet`).

## Bitcoin

A Bitcoin transaction spends coins. Two transactions that spend the same coin conflict, so at most one can be in a block.

BIP125 is the Bitcoin rule for replace-by-fee (RBF). It sets when a transaction may be replaced (https://github.com/bitcoin/bips/blob/master/bip-0125.mediawiki). A transaction signals that it may be replaced when any input has an nSequence below 0xFFFFFFFE.

A replacement must pay an absolute fee at least equal to the sum paid by the originals, plus the bandwidth of its own size at the node's minimum relay fee. A replacement may include an unconfirmed input only if one of the originals spent that input.

Lumio sets nSequence to 0xFFFFFFFD on every input of the unsigned transaction (`RBF_SEQUENCE` in shared/src/main/java/app/lensly/core/btc/BtcUnsignedPsbt.kt). That value is below 0xFFFFFFFE, so every transaction built from that unsigned form signals replaceability.

Bitcoin Core 28.0 changed the default of `-mempoolfullrbf` from 0 to 1, so a node on that default accepts a replacement even of a transaction that does not signal (https://bitcoincore.org/en/releases/28.0/). The signal still matters for nodes that do not run full-RBF.

- **Cancel:** spend the same coins to an address of the sender, at a higher absolute fee.
- **Replace:** spend the same coins as the pending attempt (`BtcSend.canReplace`: its inputs are exactly the coins it holds) to a new recipient or amount, at a higher absolute fee. The fee sheet offers this as "Coins of Your Pending Send" (`PENDING_COINS_TITLE`).
- **Which one confirms:** the higher fee most likely wins, because a replacement must pay more than the original. Once a block includes the original, no replacement can confirm.
- **Lumio today:** Cancel is built (`BtcCancel`). Replace is built: `BtcSend.canReplace` accepts a pending attempt whose inputs are exactly the coins it holds, and the fee sheet offers those coins under `PENDING_COINS_TITLE` (`FeeRateSheet`).

## Solana

A Solana transaction names a recent blockhash. The network rejects it once the blockhash is more than 150 slots old (https://solana.com/docs/core/transactions/durable-nonces).

A durable nonce replaces the blockhash with a stored nonce value that has no such window (same page). Lumio's sends after the one-time setup use a durable nonce (`SolanaNoncePath.Durable` in lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt).

- **Cancel and replace:** a second transaction signed with the same nonce value. The docs say that a transaction signed with the previous nonce cannot be submitted again, and that the account must be refetched before the next transaction is built (durable nonces page). Only one of the two can land.
- **Replace through a new transaction:** the send's one nonce is reused automatically. The screen shows this as "Nonce Reused · Your Pending Send" (`NONCE_REUSED_TITLE`, `SolanaFeeSheet`).
- **How the nonce is used:** when the first transaction with a nonce is processed, the nonce advances before execution begins (durable nonces page). The second transaction with that nonce is then no longer valid.
- **Which one lands:** the first one the network processes. The fee does not decide it. The durable nonces page describes no fee-based replacement.
- **Sends on a recent blockhash:** these have no slot to share. They expire at the 150 slot window and cannot be cancelled or replaced. A send that names a nonce does not expire (`SolanaSend`). The one-time setup is dropped once the block height passes its window (`SetupWindow.lastValidBlockHeight`, `SolanaSend`).
- **Lumio today:** a send whose nonce has moved since it was prepared is refused with `NONCE_MOVED` ("The nonce no longer matches this send. Prepare the send again."). Cancel is built (`SolanaCancel`). Replace is built through the reused nonce (`reusedNonceAttempt`).

## Algorand

An Algorand transaction can carry a lease: a 32-byte value. Once the transaction is confirmed, the pair of sender and lease is held until the transaction's last valid round. While a transaction holds the lease, no other transaction from the same sender with the same lease can be confirmed (https://dev.algorand.co/concepts/transactions/reference/, field Lease). A transaction with no lease takes no slot, so nothing can be placed against it.

The docs give the case of a resend with a higher fee and the same lease. They say that only one of those transactions gets confirmed during the validity period. They do not say which one. Kept runs on testnet and on LocalNet (Lease race runs, below) show that the first transaction is kept and the second refused on arrival, even at a higher fee. The screens state no winner: they say only that one can confirm (#2797).

- **Cancel and replace:** possible only if the original carries a lease. The new transaction uses the same lease and the same first and last valid rounds.
- **Replace through a new transaction:** the lease field is reused (#2797).
- **Lumio today:** every ALGO and ASA send carries a 32-byte lease: `AlgorandSend.newLease()` is the default lease of the payment and asset-transfer builders (`AlgorandSend`, `AsaSend`). Each send's validity window is 1,000 rounds from its first valid round (`AlgorandSend.VALID_ROUNDS`). Cancel is built (`AlgorandCancel`, a 0 ALGO payment to the sender in the send's lease and rounds). Replace is built through the lease: a new send can take a pending send's lease (`AlgorandLeaseSheet`, "Lease of Your Pending Send").
- **Sends with no lease:** these cannot be cancelled or replaced.

### Lease race run on testnet (2026-12-10)

`scripts/algorand/lease-race.py` ran against Algorand testnet (`https://testnet-api.algonode.cloud`, no token) through a wrapper that loads the throwaway testnet sender key from a file and sets `ALGO_SENDER_MNEMONIC` in the process environment. The script's output is copied unchanged, minus the wrapper's sender line.

- **Network:** testnet-v1.0 (genesis hash SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI=), algod 5.1.1 AVAIL commit 0cb826e3+.
- **Outcome:** the same as the LocalNet run below. Same lease: A confirmed in round 70093612, and B was refused on arrival with the overlapping-lease error, again after A confirmed. Different leases: A and B both confirmed in round 70093614.

Same lease:

```text
date (UTC): 2026-12-10 22:28:42
network: testnet-v1.0 SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI=
algod: 5.1.1 AVAIL commit 0cb826e3+
mode: same lease
rounds: first 70093610 last 70094610 (both)
A: LANSBJMXOYLYIF7K2XFVVMHEOT7NHQWAWVVKISJYS3EUGCRSTPWA pay 1 ALGO to EVF5IAHPISFI2NDT263BDZW4GGEH7W3BJQI7HEIFLVKSTEPAEQQMQK5PP4, fee 1000 microAlgos, lease de1454d6d649f2858fb9e7bae81384dd1d91472627744ecddbd22289961850f2
B: LUAUZIJGBE54S7OOLIT3O7O7EPD6CS3EZXBGQC754WELT4OGENHQ pay 0 ALGO to sender, fee 10000 microAlgos, lease de1454d6d649f2858fb9e7bae81384dd1d91472627744ecddbd22289961850f2
A submit: accepted
B submit: refused, HTTP 400: TransactionPool.Remember: transaction LUAUZIJGBE54S7OOLIT3O7O7EPD6CS3EZXBGQC754WELT4OGENHQ using an overlapping lease (sender, lease):(RY3TZJSYAUFX7UCA3QLMPMK6IURZFWBF6KP4G63L34P7UC5SPNX5EHYVO4, 3YKFJVWWJHZILD5Z465OQE4E3UOZCRZGE52E5TO32IRITFQYKDZLOZIO44)
A: confirmed in round 70093612
B again, after A confirmed submit: refused, HTTP 400: TransactionPool.Remember: transaction LUAUZIJGBE54S7OOLIT3O7O7EPD6CS3EZXBGQC754WELT4OGENHQ using an overlapping lease (sender, lease):(RY3TZJSYAUFX7UCA3QLMPMK6IURZFWBF6KP4G63L34P7UC5SPNX5EHYVO4, 3YKFJVWWJHZILD5Z465OQE4E3UOZCRZGE52E5TO32IRITFQYKDZLOZIO44)
outcome: A confirmed
result: as expected for this mode
```

Different leases (bite):

```text
date (UTC): 2026-12-10 22:28:48
network: testnet-v1.0 SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI=
algod: 5.1.1 AVAIL commit 0cb826e3+
mode: different leases (bite)
rounds: first 70093612 last 70094612 (both)
A: 4R65FBTNY3NUHHJNOG7K6P2WOAWX2M64ACJF4CVP4BBLKHJJKLHA pay 1 ALGO to UWQDXNIVJOUFIEJI35YWAUDZYYRLHSQSZT6G7IKUYYADKKKMHZPRNYLIDE, fee 1000 microAlgos, lease 49436b1653c1cdd99fed10b3a7c76c7321e284d6220508a2d7c0bf69a3cfb1fc
B: KIS5GRATHHEI3NWUR3QUFWCVHDRS6UOICNP2LGD4QC54AWHIFEMA pay 0 ALGO to sender, fee 10000 microAlgos, lease 549601a0edc20261ffb4bd92826399f4c23eb16fc19f01530d886a419a920137
A submit: accepted
B submit: accepted
A: confirmed in round 70093614
B: confirmed in round 70093614
outcome: A, B confirmed
result: as expected for this mode
```

### Lease race run on LocalNet (2026-12-10)

`scripts/algorand/lease-race.py` (run with `python3 -I`, py-algorand-sdk 2.12.0) sends A, a 1 ALGO payment with a lease at the minimum fee, then at once B, a 0 ALGO payment from the sender to the sender with the same lease and the same first and last valid rounds at ten times the minimum fee (the cancel's fee, `ReplacementFee.algorandCancelFee`). It then waits for A and submits B once more.

- **Network:** a private Algorand network of one node (`goal network create`) on claudeserver01, with algod bound to 127.0.0.1. It is not testnet: no funded testnet key was available. The node runs go-algorand 5.1.1-stable (commit 0cb826e3, node_stable_linux-amd64_5.1.1.tar.gz, SHA-256 d4b1519ab3e7270591e5c0feccc573c23545b85e31208aa52874c5f3740ea2f5), the build that a mainnet algod (mainnet-api.algonode.cloud/versions) reported the same day. AlgoKit LocalNet was not used, as the box has no Docker.
- **Outcome:** the node kept A, the transaction it received first, and refused B on arrival at its higher fee. A confirmed. B was refused again after A confirmed. Two runs gave the same outcome.
- **Bite:** with `--different-leases`, B gets its own lease and both confirm, so the run tells the two cases apart.
- **Limit:** one node received both. The run does not show which one confirms when the two reach different nodes first.

Same lease:

```text
date (UTC): 2026-12-10 18:12:42
network: leaserace-v1 kViiaAHGT8jlDK774ZTvYQjrv7BY3ZCcv8zYNBYu2V0=
algod: 5.1.1 stable commit 0cb826e3
mode: same lease
rounds: first 26 last 1026 (both)
A: BUH5MUDUQNLWHWQLMD55EFZA3NOGIYULVJGVOFV32WM47FGXGPTQ pay 1 ALGO to ZWCPBUM27LXCCEV4KPZGPQQZ7ZAY5HKQE2TXXMVELJXCQRG4MKZEX3QQXQ, fee 1000 microAlgos, lease e333e38ddd8614ef05ed113cc2df1811fb9195a2540cc8f331313a4706974968
B: YJL2VDSJYC5V6WTNGYHV3JR23QJOP5QBKPZNOHRHBL4GAGPX2R2Q pay 0 ALGO to sender, fee 10000 microAlgos, lease e333e38ddd8614ef05ed113cc2df1811fb9195a2540cc8f331313a4706974968
A submit: accepted
B submit: refused, HTTP 400: TransactionPool.Remember: transaction YJL2VDSJYC5V6WTNGYHV3JR23QJOP5QBKPZNOHRHBL4GAGPX2R2Q using an overlapping lease (sender, lease):(NYEHZHXVCPN7UE7ESEQDW42DNUX2AHWATNQKJ2D5RAGGTWOKS2K4W7M5IY, 4MZ6HDO5QYKO6BPNCE6MFXYYCH5ZDFNCKQGMR4ZRGE5EOBUXJFUHT5OFKY)
A: confirmed in round 28
B again, after A confirmed submit: refused, HTTP 400: TransactionPool.Remember: transaction YJL2VDSJYC5V6WTNGYHV3JR23QJOP5QBKPZNOHRHBL4GAGPX2R2Q using an overlapping lease (sender, lease):(NYEHZHXVCPN7UE7ESEQDW42DNUX2AHWATNQKJ2D5RAGGTWOKS2K4W7M5IY, 4MZ6HDO5QYKO6BPNCE6MFXYYCH5ZDFNCKQGMR4ZRGE5EOBUXJFUHT5OFKY)
outcome: A confirmed
result: as expected for this mode
```

Different leases (bite):

```text
date (UTC): 2026-12-10 18:12:55
network: leaserace-v1 kViiaAHGT8jlDK774ZTvYQjrv7BY3ZCcv8zYNBYu2V0=
algod: 5.1.1 stable commit 0cb826e3
mode: different leases (bite)
rounds: first 30 last 1030 (both)
A: 3IU2HP2SUO6ICJ2Y3JN2RIF4RJ7JMKXFL65RNXKZ5WIUUG4WUCHA pay 1 ALGO to MFXGOIHLKZPWBYVEEMORMN63JVB7GITLB56OVMJD4SGZNRVVCTHUZNOMKQ, fee 1000 microAlgos, lease 33b53d6aa16e2e6213257f9b8ff1f1d885c447a75e7f42263774e1b95dd2e83b
B: R7EO35F7FZPQHB4DSLMNRITAMALDKE4CRDWBGFF4FAPL3SUSFNIQ pay 0 ALGO to sender, fee 10000 microAlgos, lease dda72657603eb408c9d62d8f0e176c9b3bdc12af4c79ac03390337b655144f14
A submit: accepted
B submit: accepted
A: confirmed in round 32
B: confirmed in round 32
outcome: A, B confirmed
result: as expected for this mode
```

## Reference

| Item | EVM | Bitcoin | Solana | Algorand |
|---|---|---|---|---|
| Slot | Account nonce | Spent coins | Durable nonce value | Sender and lease pair |
| Lumio sets today | Pending nonce | Replaceable signal on every input | Durable nonce after setup | A 32-byte lease on every send |
| Pre-signed cancel | Zero transfer at the same nonce | Pending coins to one change address | Advance nonce, then 0 SOL to self | 0 ALGO to self in the same lease and rounds |
| Replace through a new transaction | Custom nonce field (#2763) | "Coins of Your Pending Send" | "Nonce Reused · Your Pending Send" | "Lease of Your Pending Send" |
| Cancel built | Yes (`EvmCancel`) | Yes (`BtcCancel`) | Yes (`SolanaCancel`) | Yes (`AlgorandCancel`) |
| Lensly signs them | Yes, offline | Yes, offline | Yes, offline | Yes, offline |
| Evidence | go-ethereum source; Lumio source | BIP125; Bitcoin Core 28.0 notes; Lumio source | Solana durable nonces page; Lumio source | Algorand developer docs; lease race runs on testnet and LocalNet (2026-12-10) |

## Related

Issue #2764 covers the Pending Send screen. Issue #2796 covers Algorand leases. Issue #2797 covers cancel and replace through the Algorand lease. Issue #2763 covers the custom nonce field in the network fee sheet.

## Sources

- BIP125, Opt-in Full Replace-by-Fee Signaling: https://github.com/bitcoin/bips/blob/master/bip-0125.mediawiki
- Bitcoin Core 28.0 release notes: https://bitcoincore.org/en/releases/28.0/
- go-ethereum legacy transaction pool at commit 91bc0a9482cbab7c2f05696eb73dd4b9a0fea5b1: https://github.com/ethereum/go-ethereum/blob/91bc0a9482cbab7c2f05696eb73dd4b9a0fea5b1/core/txpool/legacypool/legacypool.go
- Solana durable nonces: https://solana.com/docs/core/transactions/durable-nonces
- Algorand transaction reference, field Lease: https://dev.algorand.co/concepts/transactions/reference/
- Repository (on origin/master): lumio/src/main/java/app/lumio/evm/EvmCancel.kt, lumio/src/main/java/app/lumio/evm/EvmReads.kt, lumio/src/main/java/app/lumio/ui/send/NetworkFeeSheet.kt, lumio/src/main/java/app/lumio/btc/BtcCancel.kt, lumio/src/main/java/app/lumio/btc/BtcSend.kt, lumio/src/main/java/app/lumio/ui/send/FeeRateSheet.kt, shared/src/main/java/app/lensly/core/btc/BtcUnsignedPsbt.kt, lumio/src/main/java/app/lumio/send/solana/SolanaCancel.kt, lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt, lumio/src/main/java/app/lumio/ui/send/SolanaFeeSheet.kt, lumio/src/main/java/app/lumio/send/algorand/AlgorandCancel.kt, lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt, lumio/src/main/java/app/lumio/send/algorand/AsaSend.kt, lumio/src/main/java/app/lumio/ui/send/AlgorandLeaseSheet.kt, lumio/src/main/java/app/lumio/send/cancel/ReplacementFee.kt, app/src/main/java/app/lensly/ui/sign/HoldToSign.kt
