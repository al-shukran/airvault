# Spec: #2764 and #2762, Round 4 (mockups for approval, 2026-12-07)

Review page: review.html (tools/review4.py, copy in tools/review_text4.py). Frames: tools/gen4.py renders every frame of rounds 2, 3 and 4
(352 renders: 88 frames x 411 dp / 100% and 360 dp / 130% x day and night, plus an -end PNG for every frame that scrolls) into png/.
Base: round 3 tools copied unchanged except the edits listed here. Code pointers are at the local checkout d48c4e1e4 (origin/master 6e2d3b224 at the start of this round); re-resolve before a build.

## 1. Labels removed from frames
- tools/lensly_kit.py lbanner(): the "Proposal · safety-critical · final text by code-fable" line and its parameter are deleted.
  Frames affected: lensly-eth, lensly-btc, lensly-sol, lensly-algo, presign-lensly. The Lensly banner text is unchanged.
- The review page has no "prop" badge any more; questions live only in its Decisions section.

## 2. Outcome colour rule
Rule (owner, 2026-12-07): green for an outcome the user wanted, red for the opposite, on check and cross icons; the colour follows the outcome, not the icon.
| Case | Mark | Status text | Hero icon | Note mark |
|---|---|---|---|---|
| Wanted outcome confirmed (cancel won, replacement won, send confirmed) | done disc filled gain, check in background colour | gain | CHECK gain | CHECK gain |
| Unwanted outcome confirmed (The Cancel Came Too Late) | send: done disc rose; cancel: off ring and cross rose | rose | CHECK rose | INFO rose |
| Send expired, nothing confirmed (Expired Send; its row on the new send's review) | off ring and cross rose | rose | CLOCK rose | INFO ink2 (unchanged) |
| Attempt replaced or dropped by the user's own choice; attempts expired before a later one confirmed | off ring and cross ink3 (unchanged) | ink3 | | |
| Possible outcomes on the cancel review | cancel wins: done gain; send wins: off rose | | | |
| Not outcomes (sent-screen progress steps, Pending, #2762) | unchanged | | | |
Tokens: ClearAirColors.kt:56-92, gain #166B35 / #4CC07A, rose #B3261E / #FF8A80. No new token. gain's KDoc ("A price that rose") widens to "an outcome the user wanted": update the KDoc in the build.
Code that draws them: ClearAirTimeline.kt:37-107 (marks; add an outcome tone), the hero and attempt rows of Pending Send (not built; round 2 spec).
Mock implementation: kit_ui.F.mark(state, tone); timeline steps take an optional 6th value (tone); screens_cancel.attempts and screens_2764.attempt_steps rows take an optional tone; hero(tone).

## 3. New flow: Use This Nonce for Another Transaction
### Screens (all new; Pending Send itself is a round 2/3 design, not built)
| Frame | Screen | Code it touches when built |
|---|---|---|
| us-pend-eth, -sol, -algo | Pending Send + Advanced link card | Pending Send (round 2/3, new) |
| us-choose-eth | Chooser: What Goes in Nonce 41? (Send, Approve a Token, Revoke an Approval) | new; Approve = #2761, Revoke = #2762 |
| us-approve-eth | Approve a Token with the slot fixed | new (#2761 amount choice) |
| us-review-eth, -sol, -algo | Review with the "Replaces Your Pending Send" card (also the review after a pick, entry b) | Lumio review pages |
| us-closed-eth | Review: Nonce row closed, next nonce 42 | #2763 Nonce field |
| us-sheet-eth | Fee and Nonce sheet: nonces in use at the account | lumio/.../ui/send/NetworkFeeSheet.kt:100-136 (Advanced, Nonce per #2763) |
| us-sheet-sol | Network Fee sheet: Durable Nonce section (read-only, Q3 A) | lumio/.../ui/send/SolanaFeeSheet.kt:45-52; SolanaNonce.kt:17; SolanaSend.kt:137-146 |
| us-sheet-algo | Lease sheet: New Lease or a pending send's lease and rounds | new; lease is null today: AlgorandSend.kt:288, AsaSend.kt:137 (#2796) |
| us-racing-eth | Pending Send while both race (Attempt 2 · Approval) | Pending Send |
| us-done-eth, -sol, -algo | Replaced Send outcome | Pending Send |

### Data (illustrative)
Ethereum: PulsarNova #5; pending 1,000 USDC to Bob (0x71C7 656E C7ab 88b0 98de fB75 1B74 01B5 f6d8 976F), nonce 41, max fee 0.000156 ETH at 2.4 gwei.
Replacement: approve 10 XAUT (Tether Gold, 0x6874 9665 FF8D 2d11 2Fa8 59AA 293F 07A6 2278 2F38, tokens.json:60) for Uniswap Permit2
(0x0000 0000 0022 D473 030F 116d DEE9 F6B4 3aC7 8BA3), 14 gwei, max fee 0.000644 ETH (46,000 gas, illustrative). EIP-55 case checked with keccak.
Solana: Sol 0; pending 12.5 SOL to Lena Park; replacement 2,300 USDC (SPL) to Lena Park, same durable nonce; fee 0.0000256 SOL = 5,000 lamports + priority 20,600 lamports
(SolanaSplSend.kt:61-63: 2 x 3,000 + 200,000 units at 0.1 lamport; recipient token account exists).
Algorand: Algo 0; pending 250 ALGO to Lena Park with a lease, rounds 47,811,340 to 47,812,340; replacement 47.50 USDC (ASA 31566704), same lease and rounds, fee 0.001 ALGO.
XAUT logo: logos/xaut-trustwallet.png from trustwallet/assets (fetched 2026-12-07). The registry has icon null for XAUT, so the build must bundle it (project rule: official logo, bundled at build time).

### Text roles (ClearAirType via kit2.ROLES; colours ClearAirColors.kt)
| Element | Role | Size/line sp | Colour |
|---|---|---|---|
| Slot card eyebrow ("Replaces Your Pending Send · Nonce 41") | eyebrow, caps | 11/14, Archivo 600 | sparkText |
| Slot card title ("Send 1,000 USDC to Bob") | rowTitle | 15/20, Archivo 600 | ink |
| Slot card line (attempt, fee, time) | caption | 12.5/17 | ink2 |
| Slot card sentence | small | 13/18 | ink |
| Slot card box | border 1.5 dp spark, fill 8% spark over sheet, radius 20, padding 14/16/16 | | |
| Slot strip (Approve a Token) | small, CLOCK glyph 18 sparkText | 13/18 | ink; border 1.5 dp spark, fill 8% spark over background, radius 14 |
| Link card title / line | rowTitle / caption | 15/20 / 12.5/17 | ink / ink2; raised fill, radius 20 (round 2 link_card) |
| Choice row title / line | rowTitle / caption | 15/20 / 12.5/17 | ink / ink2; 2 dp ink edge when selected, 1 dp hairline otherwise, radius 18 |
| Field label (notch) / value / unit | label / body / rowValue | 13/18 / 15/22 / 14/20 mono | ink2 / ink / ink2; edge 1.5 dp ink3, radius 16, min 56 (#2763) |
| Warning under the Nonce field | label | 13/18, 600 | sparkText ("!" hanging, #2763 spec) |
| Attempt kind ("· Approval") | rowTitle | 15/20 | ink2 |
Deviation: the field label is drawn at label 13/18; #2763 uses ClearAirType.label 11.5/21 in the notch. The build follows #2763's ClearAirField as is.

### Sizes measured from the renders (dp; heights of the tagged elements)
| Element | 411 dp, 100% | 360 dp, 130% |
|---|---|---|
| slot-card | 157 | 255, 281, 282 |
| slot-strip | 58 | 118 |
| link-card | 104 | 149 |
| choice | 69, 71, 139 | 80, 103, 108, 131, 150 |
| field | 56 | 56 |
| note | 70, 92, 114 | 112, 140, 169, 198 |
Pending Send grows by the Advanced eyebrow (32 dp) plus the link card; at 360 / 130% it scrolls 295 to 353 dp (end PNGs). No frame overflows sideways (overflow_x 0 in manifest.json for all 352 renders).

### Rule conflicts resolved
- Round 3 footer accepted as is: the new action is a link card in the body, not a footer text action.
- "No claim that is not true": the chooser lists only kinds Lumio can build (Send; Approve a Token and Revoke when #2761/#2762 are built). No contract call or app request row.
- Solana: no picker is drawn, because Lumio's one nonce account makes every new transaction use the pending send's nonce (SolanaSend.kt:137-146). The sheet says so (Q3).
- #2763 warning text is used word for word ("This send can replace it if it pays a higher fee.") even on an approval review.
- No timing line on the Fee and Nonce sheet: the EVM line in code ("Usually about 1 second", SendRoutes.kt:627) is false on Ethereum mainnet, and no true line was found.
- Algorand: no claim that a higher fee wins (round 3 rule, #2797 pending); the new transaction keeps the replaced send's rounds, and the sheet says it can confirm only until that round.
- Spender name "Uniswap Permit2": as drawn in #2762 round 2 (its Q1 on spender names is still open).

## 4. Every text per state (411 dp, day; innerText of each new frame)
### us-pend-eth
```
Pending Send
Sending 1,000 USDC
Not confirmed · sent 14:02, 9 min ago
TO
B
Bob
Address book
0x71C7 656E C7ab 88b0 98de fB75 1B74 01B5 f6d8 976F
Its max fee, 2.4 gwei, is below what blocks take now, about 6.8 gwei, so it can wait for a long time.
ADVANCED
Use This Nonce for Another Transaction
Nonce 41 · send, approve or revoke in this send's place. Only one of the two can confirm.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Max fee 0.000156 ETH · 2.4 gwei
Sent 14:02 · 0xc11a 6d32 … 194f 9f46

Waiting for a block.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```
### us-choose-eth
```
Use Nonce 41
What Goes in Nonce 41?
Whatever you build uses nonce 41, the nonce of your pending send, so only one of the two can confirm. The higher fee most likely wins, but your send can still confirm first.
YOUR SEND · ATTEMPT 1 · PENDING
1,000 USDC to Bob
Max fee 0.000156 ETH · 2.4 gwei · sent 14:02
BUILD IN NONCE 41
Send
Any coin or token on Ethereum, to any address
Approve a Token
Let a contract spend a token of yours, up to an amount you set
Revoke an Approval
Set an approval of this account to 0
Go Back
```
### us-approve-eth
```
Approve a Token
Nonce 41: this approval takes the place of your pending 1,000 USDC send to Bob. Only one of the two can confirm.
TOKEN
XAUT
Tether Gold · Ethereum
0x6874 9665 … 2278 2F38
SPENDER
Uniswap Permit2
Named in Lumio's spender list
0x0000 0000 0022 D473 030F 116d DEE9 F6B4 3aC7 8BA3
Change Spender
AMOUNT
Unlimited
The contract can spend all your XAUT
Set an Amount
Approve only what you plan to use
10
XAUT
Review Approval
Go Back
```
### us-review-eth
```
Review Approval
ETHEREUM · PULSARNOVA #5
Approve Uniswap Permit2 to Spend 10 XAUT?
REPLACES YOUR PENDING SEND · NONCE 41
Send 1,000 USDC to Bob
Attempt 1 · Max fee 0.000156 ETH · 2.4 gwei · sent 14:02
Both are signed. Only one can confirm. If your send confirms first, this one is refused and costs nothing, and 1,000 USDC reaches Bob.
SPENDER
Uniswap Permit2
Named in Lumio's spender list
0x0000 0000 0022 D473 030F 116d DEE9 F6B4 3aC7 8BA3
Token
XAUT
Tether Gold · 0x6874 9665 … 2278 2F38
Amount
10 XAUT
Limited
Max Fee
0.000644 ETH
At most · 14 gwei, above your send's 2.4 gwei
Change
Nonce
41
Same as your pending send
Change
Network
Ethereum
ALREADY SENT IN NONCE 41 · 1
Attempt 1 · Send
1,000 USDC to Bob
Max fee 0.000156 ETH · 2.4 gwei
Sent 14:02 · 0xc11a 6d32 … 194f 9f46

Waiting for a block.
Pending
Lensly shows this same spender, amount, fee and nonce next.
Show to Lensly
Go Back
```
### us-closed-eth
```
Review Approval
ETHEREUM · PULSARNOVA #5
Approve Uniswap Permit2 to Spend 10 XAUT?
SPENDER
Uniswap Permit2
Named in Lumio's spender list
0x0000 0000 0022 D473 030F 116d DEE9 F6B4 3aC7 8BA3
Token
XAUT
Tether Gold · 0x6874 9665 … 2278 2F38
Amount
10 XAUT
Limited
Max Fee
0.000322 ETH
At most · 7 gwei
Change
Nonce
42
Next nonce · your send at nonce 41 is pending
Change
Network
Ethereum
Lensly shows this same spender, amount, fee and nonce next.
Show to Lensly
Go Back
```
### us-sheet-eth
```
Review Approval
ETHEREUM · PULSARNOVA #5
Approve Uniswap Permit2 to Spend 10 XAUT?
SPENDER
Uniswap Permit2
Named in Lumio's spender list
0x0000 0000 0022 D473 030F 116d DEE9 F6B4 3aC7 8BA3
Fee and Nonce
Up to 0.000644 ETH
Slow
Normal
Fast
Advanced
Nonce
41
NONCE IN USE AT PULSARNOVA #5
Next Nonce · 42
Does not replace anything
Nonce 41 · Your Pending Send
1,000 USDC to Bob · sent 14:02 · max fee 2.4 gwei
!
Nonce 41 belongs to a transaction that is still pending. This send can replace it if it pays a higher fee.
Max Fee per Gas
14
gwei
Priority Fee
2
gwei
Max Fee
0.000644 ETH
Changes apply when you close this sheet.
```
### us-racing-eth
```
Pending Send
Replacing Your Send
Not confirmed · approval sent 14:11
TO
B
Bob
Address book
0x71C7 656E C7ab 88b0 98de fB75 1B74 01B5 f6d8 976F
Both are signed and use nonce 41, so only one can confirm. If the approval confirms first, your 1,000 USDC stays in PulsarNova.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Send
1,000 USDC to Bob
Max fee 0.000156 ETH · 2.4 gwei
Sent 14:02 · 0xc11a 6d32 … 194f 9f46

Can confirm until an attempt uses nonce 41.
Pending
Attempt 2 · Approval
10 XAUT for Uniswap Permit2
Max fee 0.000644 ETH · 14 gwei
Sent 14:11 · 0x35f0 6a3c … c6ad 8d93

Can confirm until an attempt uses nonce 41.
Pending
Close
Replace Send
View on Explorer
```
### us-done-eth
```
Replaced Send
Approval Confirmed
Nonce 41 · confirmed 14:12
YOUR SEND WAS GOING TO
B
Bob
Address book
0x71C7 656E C7ab 88b0 98de fB75 1B74 01B5 f6d8 976F
Your XAUT approval for Uniswap Permit2 confirmed at 14:12 with nonce 41, so your 1,000 USDC send to Bob can no longer confirm. The 1,000 USDC is still in PulsarNova.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Send
1,000 USDC to Bob
Max fee 0.000156 ETH · 2.4 gwei
Sent 14:02 · 0xc11a 6d32 … 194f 9f46

The approval used nonce 41. It can no longer confirm.
Replaced
Attempt 2 · Approval
10 XAUT for Uniswap Permit2
Max fee 0.000644 ETH · 14 gwei
Sent 14:11 · 0x35f0 6a3c … c6ad 8d93

In block 21,404,117 at 14:12. This one won.
Confirmed
Close
View on Explorer
```
### us-pend-sol
```
Pending Send
Sending 12.5 SOL
Not confirmed · sent 14:02, 3 min ago
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Sends from your nonce account do not expire, so this one can still land at any time.
ADVANCED
Use This Durable Nonce for Another Transaction
Send SOL or a token in this send's place, with the same nonce. Only one of the two can land.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.0000059 SOL
Sent 14:02 · 63Ep bBPD … aXku EHo8

Can land until an attempt uses the nonce.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```
### us-sheet-sol
```
Review
Send 2,300 USDC to Lena Park?
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Network Fee
Priority Fee
A priority fee of 0.0000206 SOL can get it processed sooner.
DURABLE NONCE
Nonce of Sol 0's Nonce Account
HnS1 8W5o qY7u Rb2f Dz3J N6tP cGi4 Lk9V eXa2 mQwT 3pZr
Your pending 12.5 SOL send to Lena Park uses this nonce, so this send takes its place: only one of the two can land. The one a leader processes first lands, not the one with the higher fee.
Changes apply when you close this sheet.
```
### us-review-sol
```
Review
Send 2,300 USDC to Lena Park?
REPLACES YOUR PENDING SEND · SAME DURABLE NONCE
Send 12.5 SOL to Lena Park
Attempt 1 · Fee 0.0000059 SOL · sent 14:02
Both are signed. Only one can land. If your send lands first, this one is refused and costs nothing, and 12.5 SOL reaches Lena Park.
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Amount
2,300 USDC
$2,300.00
Fee
0.0000256 SOL
Priority fee 0.0000206 SOL
Change
Durable Nonce
HnS1 8W5o … mQwT 3pZr
Same nonce as your pending send
Network
Solana Mainnet
The one a leader processes first lands, not the one with the higher fee. A higher priority fee can get it processed sooner.
ALREADY SENT WITH THIS NONCE · 1
Attempt 1 · Send
12.5 SOL to Lena Park
Fee 0.0000059 SOL
Sent 14:02 · 63Ep bBPD … aXku EHo8

Can land until an attempt uses the nonce.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Go Back
```
### us-done-sol
```
Replaced Send
Sent 2,300 USDC
Landed · 14:09 · $2,300.00
YOUR SEND WAS GOING TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Your 2,300 USDC send landed at 14:09 with the nonce, so your 12.5 SOL send can no longer land. The 12.5 SOL is still in Sol 0.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Send
12.5 SOL to Lena Park
Fee 0.0000059 SOL
Sent 14:02 · 63Ep bBPD … aXku EHo8

The USDC send used the nonce. It can no longer land.
Dropped
Attempt 2 · Send
2,300 USDC to Lena Park
Fee 0.0000256 SOL
Sent 14:06 · MZ1D 915P … Sfmf xQ4a

In slot 301,447,912 at 14:09. This one won.
Confirmed
Close
View on Explorer
```
### us-pend-algo
```
Pending Send
Sending 250 ALGO
Not confirmed · sent 14:02, 16 min ago
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
It can confirm until round 47,812,340, about 31 min from now. After that round it can never confirm.
ADVANCED
Use This Lease for Another Transaction
Send ALGO or an asset in this send's place, with its lease and rounds. Only one of the two can confirm.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · CGP3 65EA … XPBP XFW5

Can confirm until round 47,812,340.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```
### us-sheet-algo
```
Review
Send 47.50 USDC to Lena Park?
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Lease
A lease lets only one transaction with it confirm, until its last round.
New Lease
Does not replace anything
Lease of Your Pending Send
250 ALGO to Lena Park · sent 14:02
Lease
K7f2 Qm9x …
Same as your pending send
Valid Rounds
47,811,340 – 47,812,340
Same as your pending send
This send takes your pending send's place: only one of the two can confirm. It can confirm only until round 47,812,340, about 31 min from now, like the send it replaces.
Changes apply when you close this sheet.
```
### us-review-algo
```
Review
Send 47.50 USDC to Lena Park?
REPLACES YOUR PENDING SEND · SAME LEASE
Send 250 ALGO to Lena Park
Attempt 1 · Fee 0.001 ALGO · sent 14:02
Both are signed. Only one can confirm, until round 47,812,340. If your send confirms first, this one is refused and costs nothing, and 250 ALGO reaches Lena Park.
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Amount
47.50 USDC
Asset ID 31566704
Fee
0.001 ALGO
Lease
K7f2 Qm9x …
Same as your pending send
Change
Valid Rounds
47,811,340 – 47,812,340
Same as your pending send
Network
Algorand Mainnet
ALREADY SENT WITH THIS LEASE · 1
Attempt 1 · Send
250 ALGO to Lena Park
Fee 0.001 ALGO
Sent 14:02 · CGP3 65EA … XPBP XFW5

Can confirm until round 47,812,340.
Pending
Lensly shows this same address, amount and lease next.
Show to Lensly
Go Back
```
### us-done-algo
```
Replaced Send
Sent 47.50 USDC
Confirmed · 14:21 · $47.50
YOUR SEND WAS GOING TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Your 47.50 USDC send confirmed at 14:21 with the lease, so your 250 ALGO send can no longer confirm. The 250 ALGO is still in Algo 0.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Send
250 ALGO to Lena Park
Fee 0.001 ALGO
Sent 14:02 · CGP3 65EA … XPBP XFW5

The USDC send used the lease. It can no longer confirm.
Replaced
Attempt 2 · Send
47.50 USDC to Lena Park
Fee 0.001 ALGO
Sent 14:19 · AXJD O33E … QVQA NXOJ

In round 47,811,766 at 14:21. This one won.
Confirmed
Close
View on Explorer
```

## 5. Known gaps
- Lensly's review of the XAUT approval in nonce 41 is not drawn: it is #2761's Lensly approve review with Nonce 41; Lensly cannot see the chain and says nothing about a replacement.
- Revoke an Approval and Send in a slot (EVM) are listed in the chooser but their slot screens are not drawn: they are the #2762 revoke review and the send review with the same slot card.
- Round 2's open questions on #2762 (spender names, discovery, entry point) and on Lensly showing a replacement are not repeated on this page; they stay open in the round 2 package.
- The chooser on Solana and Algorand is skipped (Send only); when Lumio builds other kinds there, the chooser applies with "Durable Nonce" and "Lease" wording.
