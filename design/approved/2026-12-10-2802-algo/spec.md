# #2802 Algorand activity and transaction page: spec

Mockups for approval. Code cited at origin/master 164700a93, paths under lumio/src/main/java/app/lumio/.
Review page: review.html. Frames: png/<screen>-<width>-<scale>-<theme>[-end].png and the live .html beside each.
Regenerate: `python3 tools/gen.py [before-render dir] && python3 tools/spec_check.py && python3 tools/review.py`.

## Affected screens

| Frames | Screen | Code | Change |
|---|---|---|---|
| a-rows, a-long | Account page, Activity tab | ui/wallets/AccountScreen.kt:287-300, ui/transactions/ActivityRows.kt:82 | Algorand rows replace "Activity is not read for Algorand yet." (:298) |
| a-loading | same | ui/wallets/WalletLoading.kt LoadingRow | existing |
| a-empty | same | AccountScreen.kt:300 | existing line, only after a read that answered |
| a-failed, a-stale | same | ui/wallets/WalletRows.kt:301 ChainFailureNote | "Algorand activity could not be read." + Retry, above any stored rows |
| t-sent, t-pending, t-received, t-failed, t-optin | Transaction page | ui/transactions/TxDetailScreen.kt:100-215, :272, :404 | Algorand data in the existing page |
| (not drawn) | All-accounts Activity and Asset page | ActivityScreen.kt, AssetScreen.kt | same rows from the same store; no layout of their own |

The transaction page has no loading or "could not be read" state: it reads the stored row, and a row that is gone leaves the screen (TransactionRoutes.kt).

## Row and page text

| Case | Row title | Row detail | Row amount | Page title | Page extras |
|---|---|---|---|---|---|
| Sent | Sent | To {name} · Algorand · {HH:mm}; unknown party: "To" address line | -{amount} {unit} | Sent {amount} {unit} | tick |
| Received | Received | Algorand · {HH:mm} + From line | +{amount} {unit}, blue | Received ... | |
| Asset transfer | as sent or received | | unit = AlgorandAssets.symbolOf (:60): unit name, else "ASA {id}" | | "Asset ID" details row in place of "Token Contract" |
| Opt-in (axfer, 0, to self) | Opted In | {unit} · Algorand · {HH:mm} | Fee only (today's rule) | Opted In to {unit} | no other-party card |
| Pending (Lumio's own send) | Sent | Confirming · To {name} · Algorand | -amount | Sent ... | Pending Send card "{n} attempt(s) · not confirmed yet"; Fee note and Hash note name the attempt |
| Never confirmed | Not Sent | To {name} · Algorand · {HH:mm} | {amount} {unit}, ink2, no sign | Not Sent {amount} {unit} | rose ring, "This transaction was not confirmed and can no longer confirm. It moved nothing and paid no fee.", Fee "None", no Block, Hash or explorer link |
| App call | Contract Call (existing) | as sent | as EVM | | |
| Key registration, asset config or freeze (not drawn) | Other Transaction | Algorand · {HH:mm} | Fee only | Other Transaction | |

## Text roles (Clear Air, shared/.../ClearAirType.kt; font files fonts/)

| Role | Used for | Size/line sp, weight, face | Colour token |
|---|---|---|---|
| topBar | page title | 18/23, 700, Archivo 114 | ink |
| titleL | hero title | 20/25, 700, Archivo 114 | ink |
| rowTitle | row title, card name, card rows | 15/20, 600, Archivo 114 | ink |
| body | row detail, dollar value, hero summary, labels, notes | 15/22, 400, Archivo 92 | ink2; Not Sent line ink |
| rowValue | amounts, details values, hash | 14/20, 500, JetBrains Mono | ink; incoming blue (vaultBlue); Not Sent ink2 |
| address | address line in rows | 13.5/20, 400, mono | ink, ellipsis ink2 |
| address grid | other party on the page | 14.5/22, mono | groups alternate ink / ink2 |
| caption | card sublines, "Attempt 1" | 12.5/17 | ink2 |
| eyebrow | TOTAL, TO, FROM | 11/14, 600, +0.07em | ink2 |
| button | Retry, View on Explorer | 15.5/20, 600 | ink |

Surfaces: background; raised (disc, Pending Send card, Not Sent note); sheet with 1.5 dp ink border (check card); hairline (dividers); spark (pending, failure dot); rose (failed ring, alert). No new token.

## Sizes measured from the renders (dp)

| Element | 411 dp, 100% | 360 dp, 130% |
|---|---|---|
| Activity row (disc, title, detail) | 80, 82, 64 | 157, 159, 128, 130, 99 |
| Activity row, long amounts (stacked) | 126, 104, 102 | 159, 157, 128 |
| Could-not-be-read note | 48 | 65 |
| Hero | 104 | 178 |
| Pending Send card | 152 | 202 |
| Check card | 154 | 239 |
| Own account row | 80 | 99 |
| Details row | 38, 54 | 45, 66 |
| Not Sent line | 70 | 140 |

Gutter 20, disc 36, hero disc 56, disc-to-text 12, row padding 8, stacked amount 2 below the detail.

## Rule conflicts resolved

1. Large amounts: the activity row stays unchanged (coordinator ruling, #1796) but then cuts "Received". Drawn with the approved large-text D3 C (every row of the list stacks when one title would be cut). Open as decision 1.
2. "Failed": Algorand never puts a failed transaction in a block, so the history source returns none. "Failed" exists only for Lumio's own send. Mark it only after the indexer has read past the last valid round; a pool error before that stays pending (send/SendArrivals.kt:157 reports REFUSED earlier), so the sentence is true in every case it shows.
3. "Token Contract" is false for an Algorand asset (a number, not an address): replaced by an "Asset ID" details row.
4. Max Fee is an EVM word: Algorand shows "Fee" (existing rule, TxDetailScreen.kt:404).

## Where history comes from

Algonode indexer, already configured for one-transaction lookups (data/provider/algorand/AlgorandAlgod.kt:260 INDEXERS):
GET https://{mainnet|testnet}-idx.algonode.cloud/v2/accounts/{address}/transactions?limit=50[&next={next-token}]
Checked live on testnet 2026-12-10 (limit=1): current-round, next-token, transactions[] with id, tx-type, sender, fee, round-time (seconds), confirmed-round, first-valid, last-valid, payment-transaction. Asset transfers carry asset-transfer-transaction {amount, asset-id, receiver, close-amount}. Names and decimals: GET /v2/assets/{id} (the existing AsaAssetInfo). Keyless. The pool is not included: pending rows come from Lumio's own record.

## What a builder needs

1. A request and parser: data/provider/Request.kt, AlgorandAlgod.execute (:82), fail closed on a missing field. Include inner transactions (inner-txns) that move this account's coins.
2. A mapping to LumioTx (new data/tx/AlgorandTxMapping.kt): fee only when this account is the sender; SELF for opt-in; app call sets inputData so the title reads "Contract Call"; amounts include close-amount (decision 2).
3. An asset whose decimals cannot be read fails the whole read (failure note), never a guessed scale.
4. Read path: TxSyncPlan and TxSync.run (transactions/TxSync.kt:19, :29), WalletRoutes.kt:465-490 (Algorand falls to emptySet today), AccountScreen.kt:298 (remove the Algorand branch; Solana keeps it).
5. A read failure must reach the screen: TxSync swallows every failure today.
6. Traps: TxStore.feeDecimals (data/tx/TxStore.kt:349) returns 18 for Algorand, must be 6; finalityOf (:346) returns 64; chainLabel (transactions/TxFeed.kt:34) would print "mainnet" instead of "Algorand" / "Algorand Testnet".
7. Spam check (data/tx/TxSpam.kt:26): an opt-in is a zero-value asset row and would be hidden on mainnet. Own transactions must not be flagged.
8. Pending: write a pending row when recordAlgorandBroadcast stores the attempt (send/algorand/AlgorandSendRoute.kt:891), as recordEvmPending does; the landing watch and the history read end it.
9. Page: pageAttemptOf and feeText/explorerUrl (transactions/TxDetail.kt:74-105) take an EVM chain; add Algorand (AlgorandSend.explorerUrl). cancelRouteOf (TransactionRoutes.kt:130) needs the Algorand cancel route; a cancel attempt or an opt-in shows no Cancel This Send.
10. Dollar value: ALGO and priced assets only, none on testnet (existing rule).

## Check

`python3 tools/spec_check.py`: every frame has the status bar, nothing past the screen edge, no split address group, every variant present.
