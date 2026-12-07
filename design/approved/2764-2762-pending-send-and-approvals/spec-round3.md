# #2764 round 3: Cancel and Replace a pending send, on every chain — spec

Status: mockups for approval. Nothing is built. Review page: `review.html` in this folder (local, not published).
Base: round 2 (`../../../round2/out/spec.md`, `review.html`), kept where nothing changes. Philosophy: the brief's text of docs/transaction-cancellation-and-replacement.md (#2799); the file is not on any branch yet (see Known gaps).
Generator: `tools/gen3.py` (frames and PNGs), `tools/screens_cancel.py` (screens), `tools/lensly_kit.py` (Lensly review), `tools/review3.py` + `review_text.py` + `review.css` + `review.js` (review page), `tools/copy_dump3.py` (copy appendix and size table). Round-2 kit reused unchanged: `tools/kit2.py` (only its OUT path changed), `tools/kit_ui.py`, `tools/screens_2764.py`, `tools/screens_2762.py`.
Run: `cd tools && python3 gen3.py && python3 copy_dump3.py && python3 review3.py`.

Frames: 46 screens (variants per chain) × 2 sizes (411 dp at 100 % font; 360 dp at 130 % font, Android 14 non-linear scale) × day and night = 184 PNGs at 1080 × 2400 px, each with its live HTML beside it in `png/`, plus an `-end.png` for every frame that scrolls. Measurements: `manifest.json`. Code references are at local master d48c4e1e4; `git diff --stat d48c4e1e4 origin/master` (6e2d3b224) shows no change in lumio/ui/send, lumio/ui/transactions, app/ui/sign or SendRoutes.kt.

## 1. Affected screens (code today)

| Screen | Where it lives | What changes |
|---|---|---|
| Lumio sent screen (every chain) | lumio/src/main/java/app/lumio/ui/send/SendTransferPages.kt:271 (close line), :225-275 (page) | Round-2 Pending Send card gains a second row, Cancel This Send, while the send is not confirmed |
| Lumio transaction page | lumio/src/main/java/app/lumio/ui/transactions/TxDetailScreen.kt:262 (status line), :490 ("Confirming") | Same card under the hero |
| Lumio Show to Lensly | lumio/src/main/java/app/lumio/ui/send/SendPages.kt:589-595 | Heading "Show This Cancel to Lensly", 3-step bar, one line naming what Lensly shows, "Go Back" for "Cancel Send" (:590) |
| Lumio scan of Lensly's reply | lumio/src/main/java/app/lumio/SendRoutes.kt:168, BtcSendRoutes.kt:121, send/algorand/AlgorandSendRoute.kt:121, send/solana/SolanaSendRoute.kt:133 (SCAN_READ) | For a cancel: broadcast at once when the reply is read; SCAN_READ and its send step are not shown |
| Lumio review "Cancel Send" / "Edit" | lumio/src/main/java/app/lumio/ui/send/SendScreens.kt:60, SendPages.kt:590 | In the cancel and replace flows the way out is "Go Back" |
| Lensly review | app/src/main/java/app/lensly/ui/sign/ReviewScreen.kt:51, :114 (RiskBanner); ReviewBlocks.kt:95-130 (header), :180-200 (sentence), :355-400 (banner); HoldToSign.kt:116 | Cancel shape per chain: header, sentence, slot rows, one banner sentence (proposal); Q1 B only: "Also Signed: Its Cancel" section and "Hold to Sign Both" |
| Lensly Algorand lease caution | chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandReview.kt:105 | #2798 decides; the cancel frame shows a proposal that keeps today's round sentence |
| EVM nonce warning | lumio/src/main/java/app/lumio/evm/EvmAdvanced.kt:69 | Unchanged here (#2763 owns it) |
| Bitcoin RBF signal | shared/src/main/java/app/lensly/core/btc/BtcUnsignedPsbt.kt:17, :49 | None: every input already signals RBF |
| Bitcoin pending-coin refusal | lumio/src/main/java/app/lumio/btc/BtcSend.kt:140 | Round 2 copy change (round-2 spec 6.3) still applies; "raise its fee" becomes "replace or cancel it": "A send that hasn't confirmed yet is using these coins. Wait for it, or replace or cancel it in Pending Send." |
| Solana durable send | lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt:91-97, :137-146, :149-159; shared/.../core/solana/SolanaNonce.kt:82-100 | Cancel and replace reuse the same nonce path |
| Algorand send | lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt:92, :284, :288; AsaSend.kt:133, :137 | Lease on every send (#2796); cancel and replace reuse lease, FirstValid, LastValid (#2797) |
| New screens | none today | Cancel review, Cancel sent, Pending Send while cancelling, Cancelled Send, The Cancel Came Too Late, Replace Send (general), Replace review with a new recipient, pre-signed variants (Q1 B only) |

Components reused as they are (round-2 list): top bar 52 dp, timeline marks 22 dp, row 62 dp, note radius 14, primary button 52 dp / radius 26, To card (radius 20, 1.5 dp ink border), link card radius 20. Lensly: kv rows (bodyMedium 14/20), address row (16 dp logo, mono 14/20, copy icon), RiskBanner (12 % fill, 50 % edge, radius 16), Hold to Sign 56 dp.

## 2. Text roles (tokens)

Lumio: unchanged from round 2 (round-2 spec section 2): titleXL 26/30, titleL 20/25, topBar 18/23, rowTitle 15/20, button 15.5/20, body 15/22, small 13/18, caption 12.5/17, label 13/18, eyebrow 11/14 uppercase, rowValue 14/20 mono 500, address 13.5/20 mono, addrSmall 13/18 mono, time 12/17 mono, tag 10.5/16 mono, index 11.5/17 mono. Archivo wdth 114 for heads, 92 for body; JetBrains Mono for every address, amount, fee and txid.

Lensly (shared/src/main/java/app/lensly/ui/theme/LumenType.kt:62-78; colours LumenColors.kt Day/Night):

| Role | Size/line (sp) | Family | Weight | Used for |
|---|---|---|---|---|
| L_title (titleLarge) | 22/28, -0.3 sp | Archivo wdth 114 | 700 | header ("Cancel Transaction", "Review"), network name |
| L_sentence (titleLarge, Normal) | 22/28 | Archivo wdth 114, mono runs JetBrains Mono | 400 | the sentence "Send 0 ETH from … to …?" |
| L_body (bodyMedium) | 14/20 | Archivo wdth 92 | 400 | fact labels and values, banner text |
| L_bodyLB (bodyLarge bold) | 16/24 | Archivo wdth 92 | 700 | banner title, section title, Hold to Sign, Reject |
| L_mono | 14/20 | JetBrains Mono | 400 | addresses, amounts, nonce, lamports |
| L_label (labelSmall) | 11/14, 0.2 sp | Archivo wdth 92 | 600 | proposal marker only (not a product element) |

Lensly colours: Day background #FBF6EC, text #2B2530, secondary #5D626E, hairline #E2DDD2, warning #9C4C00, positive #107144; Night background #0A0C10, text #F2F4F7, secondary #9AA4B2, hairline #262C36, warning #FF8A4C, positive #4CD69B. Spacing 4/8/12/16/24 (Tokens.kt:9-15); side padding 16 dp.

## 3. Sizes measured from the renders

Heights in dp from every rendered frame (`manifest.json`, `heights_dp`); several values = the height follows the content.

| Element | 411 dp, 100 % | 360 dp, 130 % |
|---|---|---|
| button | 52 | 52, 67 |
| card | 133, 140, 151, 188, 206 | 185, 186, 210, 279, 303 |
| hold | 56 | 56 |
| kv | 46, 62, 63, 80, 87 | 53–127 (10 values) |
| lbanner | 150, 170, 222 | 256, 283, 310, 403 |
| lfact | 28 | 35, 62 |
| link-card | 67 | 101 |
| lsentence | 85, 114 | 130, 162, 195 |
| note | 70, 92, 114, 115, 136, 159 | 112–284 (7 values) |
| outcome | 257, 258 | 431, 435, 459, 483 |
| pending-card | 152 | 225 |
| row-62 | 76 | 93 |
| step | 67, 88, 101, 118, 135 | 78–238 (9 values) |
| topbar | 52 | 52 |

New elements: pending-card (two rows: Pending Send, Cancel This Send; cancel disc 32 dp on the page background; radius 20; hairline between rows inset 18/16 dp); outcome box (radius 20, 1 dp hairline border, sheet fill, two lines with 22 dp marks, fact line in a raised box radius 12); "Your send" card (eyebrow, amount rowTitle, fee caption, recipient small). Fixed: gutter 20 dp (Lumio), 16 dp (Lensly).
Scrolling at 411 dp: cancel-algo, cancel-btc, cancel-eth, cancel-sol, cancel-usdc, history-btc, late-algo, late-btc, late-eth, late-sol, lensly-algo, lensly-btc, lensly-eth, lensly-sol, presign-cancel, presign-lensly, presign-low, rreview-algo, rreview-btc, rreview-eth, rreview-sol. At 360 dp / 130 % every screen with an attempt list or review scrolls; the footer stays fixed and Cancel This Send is visible without scrolling on every Pending Send and cancel review.

## 4. Behaviour drawn (looks only; new behaviour is an open decision or an owner ruling)

### 4.1 Where Cancel is
- Pending Send (every chain, while any attempt can still confirm and no cancel is out): primary button "Cancel This Send". Text actions: "Replace Send", "View on Explorer", "Close".
- Sent screen and transaction page: row "Cancel This Send" inside the Pending Send card, shown only while the send is not confirmed. Done stays primary (decision 5.1).
- Algorand send without a lease (made before #2796): no Cancel, no Replace; Close and View on Explorer.
- Pending Send while a cancel is out: primary Close; text actions Replace Send, View on Explorer.

### 4.2 The cancel, flow A (main path)
1. Cancel This Send → cancel review, every field prefilled.
2. Cancel This Send → Show This Cancel to Lensly (QR).
3. Lensly: scan, review the cancel, Hold to Sign.
4. Next: Scan Lensly's Reply → Lumio broadcasts the moment the reply is read (owner ruling 2026-12-07: "broadcast at once").
5. Cancel sent screen → Pending Send lists both attempts and marks the one that confirms.
Lumio taps: 3. Change Fee (behind a link) opens the existing fee sheet; nothing else is editable on the main path.

### 4.3 What a cancel is, per chain (facts from replacement-avenues.md and solana/source-findings.md)
| Chain | Cancel transaction | Slot | Fact line on the review |
|---|---|---|---|
| EVM (ETH and tokens) | 0 ETH to the sender's own address, same nonce, higher fee (a token send's cancel moves no token) | Nonce | "The higher fee most likely wins, but your send can still confirm first." |
| Bitcoin | All inputs of the send to one output of the same account, higher absolute fee (BIP 125) | The send's coins | "The higher fee most likely wins, but if a block already holds your send, the cancel is refused." |
| Solana | 0 SOL to the sender's own address, signed with the same durable nonce (decision 5.3) | Nonce account value | "The one a leader processes first lands, not the one with the higher fee. A higher priority fee can get it processed sooner." |
| Algorand | 0 ALGO to the sender's own address, same lease, FirstValid and LastValid, higher fee | Lease | "Only one can confirm, until round 47,812,340." (no fee claim, decision 5.4) |

### 4.4 Outcomes
- Cancel confirmed: title "Cancelled Send", hero "Send Cancelled", note names where the funds are and what the cancel cost; send "Replaced" (Solana "Dropped"), cancel "Confirmed · This one won."
- Send confirmed first: title "Confirmed Send", note "The Cancel Came Too Late" (the cancel cost nothing; a confirmed send cannot be reversed), note "What You Can Do Now" (only the holder of the address can send it back; contact them with the transaction ID); primary "Copy Transaction ID". Cancel "Dropped".
- Three attempts (Bitcoin): send, replace, cancel; replaced attempts say which attempt took their place.

### 4.5 Replace (advanced)
Replace Send: prefilled To, Amount, Fee, each with Change; the slot row is fixed ("Fixed: this is what makes it a replacement"). Replace review: To card shows "Changed · attempt 1 goes to …"; note "Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and … reaches …". Show to Lensly (today's send flow after that).

### 4.6 Pre-signed cancel (Q1 B only, drawn for the decision)
Lensly at send time: send review plus a second banner sentence and an "Also Signed: Its Cancel" section; "Hold to Sign Both". Lumio cancel review: fee "Set at 14:02, when Lensly signed it", no Change Fee, footnote "Lensly signed this cancel with your send at 14:02. Lumio sends it the moment you tap." If today's fee is above the stored cancel's: note "This Cancel's Fee Is Low Now", primary "Sign a New Cancel on Lensly", text actions "Send the Signed Cancel Now", "Go Back".

## 5. Rule conflicts and decisions taken here (rule K)

1. **Cancel on the sent screen and the transaction page is a card row, not the primary button.** The brief asks for Cancel as the clear first action "from Pending Send (and from the screens that lead to it)". On Pending Send it is the primary button. On the sent screen most sends are correct; a primary Cancel there would invite a mistaken cancel, so Done stays primary and Cancel This Send is one tap away in the card.
2. **"Go Back" instead of "Cancel Send" / "Edit" in the cancel and replace flows.** Two meanings of Cancel on one screen is a trap for a user in panic.
3. **Solana cancel uses the same nonce, with a 0 SOL self-transfer.** Source findings Q4: an advance-only cancel can use a recent blockhash; then it lands even after the send landed and pays a fee for nothing. Signed with the same nonce, it is refused if the send lands first, so "costs nothing" stays true. The 0 SOL transfer keeps Lumio's durable-send shape (SolanaNonce.kt:82-100), which Lensly already reads. ARGUED: a 0-lamport System transfer is accepted by the runtime (not run); the code-fable plan confirms or switches to an advance-only same-nonce transaction (same screens, Lensly shows 2 instructions).
4. **Algorand makes no claim about the higher fee.** The brief says "higher fee likely wins (Algorand docs; testnet run pending in #2797)"; replacement-avenues.md A2 (go-algorand transactionPool.go and cow.go reading) says the pool refuses the second leased transaction on arrival. Until #2797's kept run decides, the Algorand fact line is only "Only one can confirm, until round N."
5. **Lensly uses its existing warning banner** (RiskBanner, warning tone) for the cancel sentence. No new tone or component. The header "Cancel Transaction" (EVM), the banner sentences and "Hold to Sign Both" are proposals: safety-critical, final text by code-fable.
6. **"Same Nonce / Same Coins / Same Lease"** label the slot row, not "Same Slot": the user's chain words, no new term.
7. **Bitcoin cancel returns the whole input value less the fee** to the same account (one output). Lensly shows "Outputs 1 · this wallet".
8. **Auto-broadcast after scan applies to cancels only.** Replace keeps today's review-then-send path (the owner's ruling covers Cancel).
9. **No new timer.** The sent-screen card shows from the start, as round 2.
10. **Ethereum sent-screen timing line.** Today SendRoutes.kt:627 sets "Usually about 1 second on ${chain.name}" for every EVM chain, which is false on Ethereum mainnet (12 s slots). The frames use the line Lumio already shows on Algorand and Solana, "Waiting for the network to confirm the transaction."; a per-chain timing line is a separate code fix.
11. **Fee units** as round 2 and Lensly today: Bitcoin in BTC with sat/vB; EVM max fee in ETH with gwei; Solana SOL in Lumio, lamports in Lensly (as solana_plain_transfer golden); Algorand ALGO.

## 6. Exact copy

### 6.1 Sentences that carry a claim (each true in every case it shows)
- "Only one of the two can confirm." / Solana "can land": BIP 125 same inputs; EVM same nonce; Solana same nonce (source findings Q2); Algorand same lease (F3).
- "If your send confirms first: The cancel is refused and costs nothing." A refused transaction is not included and pays no fee (EVM nonce used; Bitcoin conflict; Solana durable-nonces.mdx:104-106; Algorand pool refusal).
- "If the cancel confirms first: Your 4.85 ETH stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH." (EVM: the cancel's max fee bounds what it pays.)
- "The higher fee most likely wins, but your send can still confirm first." (EVM, Bitcoin: brief facts, "most likely".)
- "The one a leader processes first lands, not the one with the higher fee. A higher priority fee can get it processed sooner." (Solana: source findings Q3.)
- "Wrong address or amount? Lumio can try to stop it before it confirms." ("can try": no promise.)
- "A confirmed send cannot be reversed." "Only whoever holds … can send the ETH back."
- Lensly (proposal, safety-critical, final text by code-fable):
  - EVM: "Cancel of nonce 41. This sends 0 ETH to this same account. It can stop a pending transaction that uses nonce 41, but only if this one confirms first."
  - Bitcoin: "Every output goes back to this wallet. This spends 2 coins: it can stop a pending send that spends any of them, but only if this one confirms first."
  - Solana: "This uses the durable nonce of your nonce account and sends 0 SOL to this same account. A pending send that uses the same nonce can no longer land if this one lands first."
  - Algorand (#2798): "This uses a lease and sends 0 ALGO to this same account. A pending transaction with the same lease can no longer confirm if this one confirms first. Until round 47,812,340, no other transaction with this lease can confirm."
  - Pre-signed (Q1 B): "Lensly also signs a cancel for this send: 0 ETH to this same account, nonce 41, max fee 0.000294 ETH. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."

### 6.2 Every frame's copy
Generated by `tools/copy_dump3.py` from the 411 dp day frames (visible text, top to bottom). Sample data (names, amounts, fees, txids, rounds, times) is illustrative; the Lensly proposal marker line is not product copy.

### sent-eth

```text
Your ETH Is on Its Way
4.85 ETH to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Signed on Lensly
Your keys never left it
14:02
Sent to Ethereum
The network accepted it
14:02
Confirming
Waiting for the network to confirm the transaction.
now
In 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and what you can still change
Cancel This Send
Wrong address or amount? Lumio can try to stop it before it confirms.
Done
View on Explorer
```

### sent-btc

```text
Your BTC Is on Its Way
0.73 BTC to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
Signed on Lensly
Your keys never left it
14:02
Sent to Bitcoin Mainnet
The network accepted it
14:02
Confirming
Usually 10–60 minutes for the first confirmation
now
In bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and what you can still change
Cancel This Send
Wrong address or amount? Lumio can try to stop it before it confirms.
Done
View on Explorer
```

### sent-sol

```text
Your SOL Is on Its Way
2,400 SOL to 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
Signed on Lensly
Your keys never left it
14:02
Sent to Solana Mainnet
The network accepted it
14:02
Confirming
Waiting for the network to confirm the transaction.
now
In 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and what you can still change
Cancel This Send
Wrong address or amount? Lumio can try to stop it before it confirms.
Done
View on Explorer
```

### sent-algo

```text
Your ALGO Is on Its Way
18,000 ALGO to MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
Signed on Lensly
Your keys never left it
14:02
Sent to Algorand Mainnet
The network accepted it
14:02
Confirming
Waiting for the network to confirm the transaction.
now
In MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and what you can still change
Cancel This Send
Wrong address or amount? Lumio can try to stop it before it confirms.
Done
View on Explorer
```

### txdetail-eth

```text
Sent 4.85 ETH
Sent 4.85 ETH
Confirming · 7 Dec · 14:02 · $20,785.65
Pending Send
1 attempt · not confirmed yet · max fee 2.4 gwei
Cancel This Send
Wrong address or amount? Lumio can try to stop it before it confirms.
TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
FROM
PN
PulsarNova
#5
Your account · Air 1
0x1020 3040 … 8191 122D
Network
Ethereum
Max Fee
0.0000504 ETH
Attempt 1, if it confirms
Hash
0x9c68 9365 … dba9 957f
Attempt 1
View on Explorer
```

### pend-eth

```text
Pending Send
Sending 4.85 ETH
Not confirmed · sent 14:02, 9 min ago
TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Its max fee, 2.4 gwei, is below what blocks take now, about 6.8 gwei, so it can wait for a long time.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Max fee 0.0000504 ETH · 2.4 gwei
Sent 14:02 · 0x9c68 9365 … dba9 957f

Waiting for a block.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```

### pend-usdc

```text
Pending Send
Sending 25,000 USDC
Not confirmed · sent 14:02, 9 min ago
TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Its max fee, 2.4 gwei, is below what blocks take now, about 6.8 gwei, so it can wait for a long time.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Max fee 0.000156 ETH · 2.4 gwei
Sent 14:02 · 0x5432 a4af … ca93 2845

Waiting for a block.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```

### pend-btc

```text
Pending Send
Sending 0.73 BTC
Not confirmed · sent 14:02, 38 min ago
TO
N
Not in address book
bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
Its fee, 3 sat/vB, is below what blocks take now, about 18 sat/vB, so it can wait for hours or days.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.00000627 BTC · 3 sat/vB
Sent 14:02 · 3741 a8ce … b41b 1957

Waiting for a block.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```

### pend-sol

```text
Pending Send
Sending 2,400 SOL
Not confirmed · sent 14:02, 2 min ago
TO
N
Not in address book
4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
Sends from your nonce account do not expire, so this one can still land at any time.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.0000059 SOL
Sent 14:02 · 5hJJ g5cg … 5wTG CZMj

Can land until an attempt uses the nonce.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```

### pend-algo

```text
Pending Send
Sending 18,000 ALGO
Not confirmed · sent 14:02, 16 min ago
TO
N
Not in address book
MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
It can confirm until round 47,812,340, about 31 min from now. After that round it can never confirm.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · OTF4 BGPR … 7YFY NXWF

Can confirm until round 47,812,340.
Pending
Cancel This Send
Replace Send
View on Explorer
Close
```

### pend-algo-nolease

```text
Pending Send
Sending 18,000 ALGO
Not confirmed · sent 14:02, 16 min ago
TO
N
Not in address book
MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
This send was made before Lumio added a lease to its Algorand sends, so it cannot be cancelled or replaced. It can confirm until round 47,812,340, about 31 min from now. After that round it can never confirm.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · OTF4 BGPR … 7YFY NXWF

Can confirm until round 47,812,340.
Pending
Close
View on Explorer
```

### cancel-eth

```text
Cancel Send
Cancel Your 4.85 ETH Send?
Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.
YOUR SEND · ATTEMPT 1 · PENDING
4.85 ETH
Max fee 0.0000504 ETH · 2.4 gwei
To 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 · Not in address book
Cancel Sends
0 ETH
To PulsarNova #5, your own address
Same Nonce
Nonce 41
The nonce of your send
Fee
0.000294 ETH
At most · 14 gwei, above your send's 2.4 gwei
Change Fee
Network
Ethereum
If the Cancel Confirms First
Your 4.85 ETH stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH.
If Your Send Confirms First
The cancel is refused and costs nothing. The 4.85 ETH reaches 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.
The higher fee most likely wins, but your send can still confirm first.
Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.
Cancel This Send
Go Back
```

### cancel-usdc

```text
Cancel Send
Cancel Your 25,000 USDC Send?
Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.
YOUR SEND · ATTEMPT 1 · PENDING
25,000 USDC
Max fee 0.000156 ETH · 2.4 gwei
To 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 · Not in address book
Cancel Sends
0 ETH
To PulsarNova #5, your own address. No USDC moves.
Same Nonce
Nonce 41
The nonce of your send
Fee
0.000294 ETH
At most · 14 gwei, above your send's 2.4 gwei
Change Fee
Network
Ethereum
If the Cancel Confirms First
Your 25,000 USDC stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH.
If Your Send Confirms First
The cancel is refused and costs nothing. The 25,000 USDC reaches 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.
The higher fee most likely wins, but your send can still confirm first.
Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.
Cancel This Send
Go Back
```

### cancel-btc

```text
Cancel Send
Cancel Your 0.73 BTC Send?
Lumio spends the same 2 coins as your send, back to your own address, with a higher fee. Only one of the two can confirm.
YOUR SEND · ATTEMPT 1 · PENDING
0.73 BTC
Fee 0.00000627 BTC · 3 sat/vB
To bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh · Not in address book
Cancel Sends
0.74996084 BTC
Both coins, less the fee, to Savings, your own address
Same Coins
2 Coins
The coins your send spends
Fee
0.00003916 BTC
22 sat/vB, above your send's 3 sat/vB
Change Fee
Network
Bitcoin Mainnet
If the Cancel Confirms First
The 0.73 BTC stays with you: 0.74996084 BTC comes back to Savings, both coins less the cancel's fee.
If Your Send Confirms First
The cancel is refused and costs nothing. The 0.73 BTC reaches bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh.
The higher fee most likely wins, but if a block already holds your send, the cancel is refused.
Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.
Cancel This Send
Go Back
```

### cancel-sol

```text
Cancel Send
Cancel Your 2,400 SOL Send?
Lumio sends 0 SOL to your own address with the same nonce as your send. Only one of the two can land.
YOUR SEND · ATTEMPT 1 · PENDING
2,400 SOL
Fee 0.0000059 SOL
To 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T · Not in address book
Cancel Sends
0 SOL
To Sol 0, your own address
Same Nonce
HnS1 8W5o … mQwT 3pZr
Your nonce account, as your send uses it
Fee
0.000105 SOL
Priority fee 0.0001 SOL
Change Fee
Network
Solana Mainnet
If the Cancel Lands First
The 2,400 SOL stays in Sol 0. You pay only the cancel's fee, 0.000105 SOL.
If Your Send Lands First
The cancel is refused and costs nothing. The 2,400 SOL reaches 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T.
The one a leader processes first lands, not the one with the higher fee. A higher priority fee can get it processed sooner.
Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.
Cancel This Send
Go Back
```

### cancel-algo

```text
Cancel Send
Cancel Your 18,000 ALGO Send?
Lumio sends 0 ALGO to your own address with your send's lease and rounds, and a higher fee. Only one of the two can confirm.
YOUR SEND · ATTEMPT 1 · PENDING
18,000 ALGO
Fee 0.001 ALGO
To MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ · Not in address book
Cancel Sends
0 ALGO
To Algo 0, your own address
Same Lease
K7f2 Qm9x …
Your send's lease, until round 47,812,340
Fee
0.01 ALGO
Above your send's 0.001 ALGO
Change Fee
Network
Algorand Mainnet
If the Cancel Confirms First
The 18,000 ALGO stays in Algo 0. You pay only the cancel's fee, 0.01 ALGO.
If Your Send Confirms First
The cancel is refused and costs nothing. The 18,000 ALGO reaches MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ.
Only one can confirm, until round 47,812,340.
Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.
Cancel This Send
Go Back
```

### cancel-qr

```text
Lensly Signs
Lumio
Lensly
Show This Cancel to Lensly
This code moves. Hold steady until Lensly shows the details.
Brightness raised while the code shows
Lensly shows: send 0 ETH to PulsarNova, nonce 41, max fee 0.000294 ETH.
Next: Scan Lensly's Reply
Go Back
```

### lensly-eth

```text
Cancel Transaction
Ethereum
Chain ID 1
Account
PulsarNova
Wallet
Air 1
Address
0x1020 3040 5060 7080 9011 2131 4151 6171 8191 122D
Send 0 ETH from PulsarNova (0x1020 3040 … 8191 122D) to PulsarNova (0x1020 3040 … 8191 122D)?
Nonce
41
Gas Limit
21000
Max Fee per Gas
14 gwei
Max Priority Fee
2 gwei
Max Fee
0.000294 ETH
1 Warning — Review before Signing
Cancel of nonce 41. This sends 0 ETH to this same account. It can stop a pending transaction that uses nonce 41, but only if this one confirms first.
PROPOSAL · SAFETY-CRITICAL · FINAL TEXT BY CODE-FABLE
Transaction
From
Your account · PulsarNova
0x1020 3040 5060 7080 9011 2131 4151 6171 8191 122D
To
Your account · PulsarNova
0x1020 3040 5060 7080 9011 2131 4151 6171 8191 122D
Value
0 ETH
Scroll to the end to review everything
Hold to Sign
Reject
```

### lensly-btc

```text
Review
Bitcoin
Account
Savings
Wallet
Air 1
Address
bc1q k3v8 d2x7 m9wq 4hn5 tz6y j0pr 8cfe 3lsa 2u7k 2m
Send 0.74996084 BTC from Savings (bc1q k3v8 … 2u7k 2m) to Savings (bc1q k3v8 … 2u7k 2m)?
Network Fee
0.00003916 BTC
Fee Rate
22.0 sat/vB
Inputs
2
Outputs
1 · this wallet
1 Warning — Review before Signing
Every output goes back to this wallet. This spends 2 coins: it can stop a pending send that spends any of them, but only if this one confirms first.
PROPOSAL · SAFETY-CRITICAL · FINAL TEXT BY CODE-FABLE
Inputs
Input 0
0.50000000 BTC
Owned by this wallet, so Lensly signs it
Input 1
0.25000000 BTC
Owned by this wallet, so Lensly signs it
Scroll to the end to review everything
Hold to Sign
Reject
```

### lensly-sol

```text
Review
Solana
Account
Sol 0
Wallet
Air 1
Address
9wQd KwHV P9aW LTHv WMMS BKtM aHtm WZw1 L2To sqBA Vb8a
Send 0 SOL from Sol 0 (9wQd KwHV … sqBA Vb8a) to Sol 0 (9wQd KwHV … sqBA Vb8a)?
Instructions
3
Nonce Account
HnS1 8W5o … mQwT 3pZr
Base Fee
5000 lamports
Priority Fee
100000 lamports
Max Fee
105000 lamports
1 Warning — Review before Signing
This uses the durable nonce of your nonce account and sends 0 SOL to this same account. A pending send that uses the same nonce can no longer land if this one lands first.
PROPOSAL · SAFETY-CRITICAL · FINAL TEXT BY CODE-FABLE
Instructions
1.
Advance Nonce
2.
Set Compute Unit Price
3.
Transfer 0 SOL
Scroll to the end to review everything
Hold to Sign
Reject
```

### lensly-algo

```text
Review
Algorand Mainnet
Genesis ID mainnet-v1.0
Account
Algo 0
Wallet
Air 1
Address
QW3T E4E2 R6NV SINY 7GH3 ATTH YRFX 6CVU NMEH XZNR EXUA 5JSW 4FLI 52KY G4
Send 0 ALGO from Algo 0 (QW3T E4E2 … 52KY G4) to Algo 0 (QW3T E4E2 … 52KY G4)?
Fee
0.01 ALGO
Valid Rounds
47,811,340 – 47,812,340
Lease
K7f2 Qm9x …
1 Warning — Review before Signing
This uses a lease and sends 0 ALGO to this same account. A pending transaction with the same lease can no longer confirm if this one confirms first. Until round 47,812,340, no other transaction with this lease can confirm.
PROPOSAL · SAFETY-CRITICAL · FINAL TEXT BY CODE-FABLE
Transaction
Sender
Your account · Algo 0
QW3T E4E2 R6NV SINY 7GH3 ATTH YRFX 6CVU NMEH XZNR EXUA 5JSW 4FLI 52KY G4
Receiver
Your account · Algo 0
QW3T E4E2 R6NV SINY 7GH3 ATTH YRFX 6CVU NMEH XZNR EXUA 5JSW 4FLI 52KY G4
Amount
0 ALGO
Scroll to the end to review everything
Hold to Sign
Reject
```

### cancel-scan

```text
Lensly Signs
Reading Lensly's reply · 6 of 9
Point at Lensly's Reply
Lumio sends the cancel the moment it reads the whole reply. There is nothing else to tap.
Lensly showed something you didn't expect? Reject it there.
Go Back
```

### csent-eth

```text
Your Cancel Is on Its Way
If it confirms first, your 4.85 ETH send to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can no longer confirm.
Signed on Lensly
Your keys never left it
14:11
Sent to Ethereum
The network accepted it
14:11
Confirming
Only one can confirm: your send or this cancel.
now
4.85 ETH Stays With You
If the cancel confirms first
You can close this screen. Lumio keeps watching and will tell you which one confirmed.
Pending Send
Your send and the cancel, and which one confirms
Done
View on Explorer
```

### csent-btc

```text
Your Cancel Is on Its Way
If it confirms first, your 0.73 BTC send to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh can no longer confirm.
Signed on Lensly
Your keys never left it
14:11
Sent to Bitcoin Mainnet
The network accepted it
14:11
Confirming
Only one can confirm: your send or this cancel.
now
0.73 BTC Stays With You
If the cancel confirms first
You can close this screen. Lumio keeps watching and will tell you which one confirmed.
Pending Send
Your send and the cancel, and which one confirms
Done
View on Explorer
```

### csent-sol

```text
Your Cancel Is on Its Way
If it lands first, your 2,400 SOL send to 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T can no longer land.
Signed on Lensly
Your keys never left it
14:11
Sent to Solana Mainnet
The network accepted it
14:11
Confirming
Only one can land: your send or this cancel.
now
2,400 SOL Stays With You
If the cancel lands first
You can close this screen. Lumio keeps watching and will tell you which one confirmed.
Pending Send
Your send and the cancel, and which one confirms
Done
View on Explorer
```

### csent-algo

```text
Your Cancel Is on Its Way
If it confirms first, your 18,000 ALGO send to MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ can no longer confirm.
Signed on Lensly
Your keys never left it
14:11
Sent to Algorand Mainnet
The network accepted it
14:11
Confirming
Only one can confirm: your send or this cancel.
now
18,000 ALGO Stays With You
If the cancel confirms first
You can close this screen. Lumio keeps watching and will tell you which one confirmed.
Pending Send
Your send and the cancel, and which one confirms
Done
View on Explorer
```

### cancelling-eth

```text
Pending Send
Cancelling Your Send
Not confirmed · cancel sent 14:11
TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Both are signed and use nonce 41, so only one can confirm. If the cancel confirms first, your 4.85 ETH stays in PulsarNova.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Max fee 0.0000504 ETH · 2.4 gwei
Sent 14:02 · 0x9c68 9365 … dba9 957f

Can confirm until an attempt uses nonce 41.
Pending
Attempt 2 · Cancel
Max fee 0.000294 ETH · 14 gwei
Sent 14:11 · 0x3fd4 6b7f … 468c d017

Can confirm until an attempt uses nonce 41.
Pending
Close
Replace Send
View on Explorer
```

### cancelled-eth

```text
Cancelled Send
Send Cancelled
Cancel confirmed · 14:12
WAS GOING TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Your cancel confirmed at 14:12, so your send to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can no longer confirm. The 4.85 ETH is still in PulsarNova. The cancel cost 0.000189 ETH.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Max fee 0.0000504 ETH · 2.4 gwei
Sent 14:02 · 0x9c68 9365 … dba9 957f

The cancel used nonce 41. It can no longer confirm.
Replaced
Attempt 2 · Cancel
Max fee 0.000294 ETH · 14 gwei
Sent 14:11 · 0x3fd4 6b7f … 468c d017

In block 21,404,117 at 14:12. This one won.
Confirmed
Close
View on Explorer
```

### cancelled-sol

```text
Cancelled Send
Send Cancelled
Cancel landed · 14:12
WAS GOING TO
N
Not in address book
4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
Your cancel landed at 14:12, so your send to 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T can no longer land. The 2,400 SOL is still in Sol 0. The cancel cost 0.000105 SOL.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Fee 0.0000059 SOL
Sent 14:02 · 5hJJ g5cg … 5wTG CZMj

The cancel used the nonce. It can no longer land.
Dropped
Attempt 2 · Cancel
Fee 0.000105 SOL
Sent 14:11 · Xneu gZFN … NGxm gWJt

In slot 301,447,912 at 14:12. This one won.
Confirmed
Close
View on Explorer
```

### cancelled-algo

```text
Cancelled Send
Send Cancelled
Cancel confirmed · 14:12
WAS GOING TO
N
Not in address book
MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
Your cancel confirmed at 14:12, so your send to MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ can no longer confirm. The 18,000 ALGO is still in Algo 0. The cancel cost 0.01 ALGO.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Fee 0.001 ALGO
Sent 14:02 · OTF4 BGPR … 7YFY NXWF

The cancel used the lease. It can no longer confirm.
Replaced
Attempt 2 · Cancel
Fee 0.01 ALGO
Sent 14:11 · 2KIN D6F5 … N47Z 7LKL

In round 47,811,766 at 14:12. This one won.
Confirmed
Close
View on Explorer
```

### history-btc

```text
Cancelled Send
Send Cancelled
Cancel confirmed · 15:06
WAS GOING TO
N
Not in address book
bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
The cancel, attempt 3, confirmed at 15:06. Attempts 1 and 2 can no longer confirm, and their fees were never paid. 0.74995728 BTC is back in Savings: both coins, less the cancel's fee of 0.00004272 BTC.
ATTEMPTS, OLDEST FIRST · 3
Attempt 1 · Your send
Fee 0.00000627 BTC · 3 sat/vB
Sent 14:02 · 3741 a8ce … b41b 1957

Attempt 2 took its place.
Replaced
Attempt 2 · Replace
Fee 0.00001881 BTC · 9 sat/vB
Sent 14:31 · 7af6 4153 … aa17 4e87

Attempt 3 took its place.
Replaced
Attempt 3 · Cancel
Fee 0.00004272 BTC · 24 sat/vB
Sent 14:48 · 9e35 f2cc … d399 14f3

In block 874,302 at 15:06. This one won.
Confirmed
Close
View on Explorer
```

### late-eth

```text
Confirmed Send
Sent 4.85 ETH
Confirmed · 14:11 · $20,785.65
TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
The Cancel Came Too Late
Your send confirmed at 14:11, just before the cancel. The cancel was refused and cost nothing. A confirmed send cannot be reversed.
What You Can Do Now
Only whoever holds 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can send the ETH back. If you know who that is, or it is an exchange's deposit address, contact them and give them the transaction ID.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Max fee 0.0000504 ETH · 2.4 gwei
Sent 14:02 · 0x9c68 9365 … dba9 957f

In block 21,404,117 at 14:11. This one won.
Confirmed
Attempt 2 · Cancel
Max fee 0.000294 ETH · 14 gwei
Sent 14:11 · 0x3fd4 6b7f … 468c d017

Your send used nonce 41 first. The cancel can no longer confirm.
Dropped
Copy Transaction ID
View on Explorer
Close
```

### late-btc

```text
Confirmed Send
Sent 0.73 BTC
Confirmed · 14:11 · $79,145.87
TO
N
Not in address book
bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
The Cancel Came Too Late
Your send confirmed at 14:11, just before the cancel. The cancel was refused and cost nothing. A confirmed send cannot be reversed.
What You Can Do Now
Only whoever holds bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh can send the BTC back. If you know who that is, or it is an exchange's deposit address, contact them and give them the transaction ID.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Fee 0.00000627 BTC · 3 sat/vB
Sent 14:02 · 3741 a8ce … b41b 1957

In block 874,302 at 14:11. This one won.
Confirmed
Attempt 2 · Cancel
Fee 0.00003916 BTC · 22 sat/vB
Sent 14:11 · 7af6 4153 … aa17 4e87

Your send used the coins first. The cancel can no longer confirm.
Dropped
Copy Transaction ID
View on Explorer
Close
```

### late-sol

```text
Confirmed Send
Sent 2,400 SOL
Landed · 14:11 · $442,080.00
TO
N
Not in address book
4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
The Cancel Came Too Late
Your send landed at 14:11, just before the cancel. The cancel was refused and cost nothing. A landed send cannot be reversed.
What You Can Do Now
Only whoever holds 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T can send the SOL back. If you know who that is, or it is an exchange's deposit address, contact them and give them the transaction ID.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Fee 0.0000059 SOL
Sent 14:02 · 5hJJ g5cg … 5wTG CZMj

In slot 301,447,912 at 14:11. This one won.
Confirmed
Attempt 2 · Cancel
Fee 0.000105 SOL
Sent 14:11 · Xneu gZFN … NGxm gWJt

Your send used the nonce first. The cancel can no longer land.
Dropped
Copy Transaction ID
View on Explorer
Close
```

### late-algo

```text
Confirmed Send
Sent 18,000 ALGO
Confirmed · 14:11 · $3,420.00
TO
N
Not in address book
MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
The Cancel Came Too Late
Your send confirmed at 14:11, just before the cancel. The cancel was refused and cost nothing. A confirmed send cannot be reversed.
What You Can Do Now
Only whoever holds MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ can send the ALGO back. If you know who that is, or it is an exchange's deposit address, contact them and give them the transaction ID.
ATTEMPTS, OLDEST FIRST · 2
Attempt 1 · Your send
Fee 0.001 ALGO
Sent 14:02 · OTF4 BGPR … 7YFY NXWF

In round 47,811,766 at 14:11. This one won.
Confirmed
Attempt 2 · Cancel
Fee 0.01 ALGO
Sent 14:11 · 2KIN D6F5 … N47Z 7LKL

Your send used the lease first. The cancel can no longer confirm.
Dropped
Copy Transaction ID
View on Explorer
Close
```

### redit-eth

```text
Replace Send
Replace Your 4.85 ETH Send
The replacement uses your send's nonce, 41, so only one of the two can confirm. Change what you need.
TO
N
Not in address book
0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Change Recipient
Amount
4.85 ETH
Same as attempt 1
Change
Fee
0.000294 ETH
Fast · 14 gwei · was 2.4 gwei
Change
Same Nonce
Nonce 41
Fixed: this is what makes it a replacement
ALREADY SENT · 1
Attempt 1
Max fee 0.0000504 ETH · 2.4 gwei
Sent 14:02 · 0x9c68 9365 … dba9 957f

Waiting for a block.
Pending
Review Replacement
Go Back
```

### redit-btc

```text
Replace Send
Replace Your 0.73 BTC Send
The replacement spends the same 2 coins as your send, so only one of the two can confirm. Change what you need.
TO
N
Not in address book
bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
Change Recipient
Amount
0.73 BTC
Same as attempt 1
Change
Fee
0.00003916 BTC
Fast · 22 sat/vB · was 3 sat/vB
Change
Same Coins
2 Coins
Fixed: this is what makes it a replacement
ALREADY SENT · 1
Attempt 1
Fee 0.00000627 BTC · 3 sat/vB
Sent 14:02 · 3741 a8ce … b41b 1957

Waiting for a block.
Pending
Review Replacement
Go Back
```

### redit-sol

```text
Replace Send
Replace Your 2,400 SOL Send
The replacement uses the same nonce as your send, so only one of the two can land. Change what you need.
TO
N
Not in address book
4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
Change Recipient
Amount
2,400 SOL
Same as attempt 1
Change
Fee
0.000105 SOL
Priority fee 0.0001 SOL · was 0.0000009 SOL
Change
Same Nonce
HnS1 8W5o … mQwT 3pZr
Fixed: this is what makes it a replacement
ALREADY SENT · 1
Attempt 1
Fee 0.0000059 SOL
Sent 14:02 · 5hJJ g5cg … 5wTG CZMj

Can land until an attempt uses the nonce.
Pending
Review Replacement
Go Back
```

### redit-algo

```text
Replace Send
Replace Your 18,000 ALGO Send
The replacement uses your send's lease and rounds, so only one of the two can confirm. Change what you need.
TO
N
Not in address book
MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
Change Recipient
Amount
18,000 ALGO
Same as attempt 1
Change
Fee
0.01 ALGO
Was 0.001 ALGO
Change
Same Lease
K7f2 Qm9x …
Fixed: this is what makes it a replacement
ALREADY SENT · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · OTF4 BGPR … 7YFY NXWF

Can confirm until round 47,812,340.
Pending
Review Replacement
Go Back
```

### rreview-eth

```text
Review
Replace Your Send with 4.85 ETH to Lena Park?
TO
LP
Lena Park
Address book
0x5aAe b605 3F3E 94C9 b9A0 9f33 6694 35E7 Ef1B eAed
Changed · attempt 1 goes to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2
Amount
4.85 ETH
Same as attempt 1
Fee
0.000294 ETH
At most · 14 gwei · was 2.4 gwei
Same Nonce
Nonce 41
Same as attempt 1
Network
Ethereum
Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and 4.85 ETH reaches 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.
ALREADY SENT · 1
Attempt 1
Max fee 0.0000504 ETH · 2.4 gwei
Sent 14:02 · 0x9c68 9365 … dba9 957f

Waiting for a block.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Go Back
```

### rreview-btc

```text
Review
Replace Your Send with 0.73 BTC to Lena Park?
TO
LP
Lena Park
Address book
bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
Changed · attempt 1 goes to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh
Amount
0.73 BTC
Same as attempt 1
Fee
0.00003916 BTC
22 sat/vB · was 3 sat/vB
Same Coins
2 Coins
Same as attempt 1
Network
Bitcoin Mainnet
Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and 0.73 BTC reaches bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh.
ALREADY SENT · 1
Attempt 1
Fee 0.00000627 BTC · 3 sat/vB
Sent 14:02 · 3741 a8ce … b41b 1957

Waiting for a block.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Go Back
```

### rreview-sol

```text
Review
Replace Your Send with 2,400 SOL to Lena Park?
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Changed · attempt 1 goes to 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T
Amount
2,400 SOL
Same as attempt 1
Fee
0.000105 SOL
Priority fee 0.0001 SOL
Same Nonce
HnS1 8W5o … mQwT 3pZr
Same as attempt 1
Network
Solana Mainnet
Both are signed. Only one can land. If attempt 1 lands first, this replacement is refused and costs nothing, and 2,400 SOL reaches 4Nd1 aNST VAdH GB5B WaTN zFS8 oQ8z BiBN ggZY 6CEG DB4T.
ALREADY SENT · 1
Attempt 1
Fee 0.0000059 SOL
Sent 14:02 · 5hJJ g5cg … 5wTG CZMj

Can land until an attempt uses the nonce.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Go Back
```

### rreview-algo

```text
Review
Replace Your Send with 18,000 ALGO to Lena Park?
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Changed · attempt 1 goes to MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ
Amount
18,000 ALGO
Same as attempt 1
Fee
0.01 ALGO
Was 0.001 ALGO
Same Lease
K7f2 Qm9x …
Same as attempt 1
Network
Algorand Mainnet
Both are signed. Only one can confirm. If attempt 1 confirms first, this replacement is refused and costs nothing, and 18,000 ALGO reaches MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ.
ALREADY SENT · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · OTF4 BGPR … 7YFY NXWF

Can confirm until round 47,812,340.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Go Back
```

### presign-lensly

```text
Native Transfer
Ethereum
Chain ID 1
Account
PulsarNova
Wallet
Air 1
Address
0x1020 3040 5060 7080 9011 2131 4151 6171 8191 122D
Send 4.85 ETH from PulsarNova (0x1020 3040 … 8191 122D) to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2?
Nonce
41
Gas Limit
21000
Max Fee per Gas
2.4 gwei
Max Fee
0.0000504 ETH
2 Warnings — Review before Signing
This address has never received a transaction on this network.
Lensly also signs a cancel for this send: 0 ETH to this same account, nonce 41, max fee 0.000294 ETH. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.
PROPOSAL · SAFETY-CRITICAL · FINAL TEXT BY CODE-FABLE
Also Signed: Its Cancel
To
Your account · PulsarNova
Value
0 ETH
Nonce
41
Max Fee per Gas
14 gwei
Max Fee
0.000294 ETH
Scroll to the end to review everything
Hold to Sign Both
Reject
```

### presign-cancel

```text
Cancel Send
Cancel Your 4.85 ETH Send?
Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.
YOUR SEND · ATTEMPT 1 · PENDING
4.85 ETH
Max fee 0.0000504 ETH · 2.4 gwei
To 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 · Not in address book
Cancel Sends
0 ETH
To PulsarNova #5, your own address
Same Nonce
Nonce 41
The nonce of your send
Fee
0.000294 ETH
Set at 14:02, when Lensly signed it
Network
Ethereum
If the Cancel Confirms First
Your 4.85 ETH stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH.
If Your Send Confirms First
The cancel is refused and costs nothing. The 4.85 ETH reaches 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.
The higher fee most likely wins, but your send can still confirm first.
Lensly signed this cancel with your send at 14:02. Lumio sends it the moment you tap.
Cancel This Send
Go Back
```

### presign-low

```text
Cancel Send
Cancel Your 4.85 ETH Send?
Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.
YOUR SEND · ATTEMPT 1 · PENDING
4.85 ETH
Max fee 0.0000504 ETH · 2.4 gwei
To 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 · Not in address book
This Cancel's Fee Is Low Now
Fees rose since 14:02. Blocks take about 16 gwei now, above this cancel's 14 gwei, so it can wait too. A new cancel signed on Lensly can pay more.
Cancel Sends
0 ETH
To PulsarNova #5, your own address
Same Nonce
Nonce 41
The nonce of your send
Fee
0.000294 ETH
Set at 14:02, when Lensly signed it
Network
Ethereum
If the Cancel Confirms First
Your 4.85 ETH stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH.
If Your Send Confirms First
The cancel is refused and costs nothing. The 4.85 ETH reaches 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.
The higher fee most likely wins, but your send can still confirm first.
Lensly signs a new cancel at today's fee.
Sign a New Cancel on Lensly
Send the Signed Cancel Now
Go Back
```

## 7. Sample data and sources
- Prices: ETH $4,285.70 and SOL $184.20 and ALGO $0.19 and BTC $108,419 per coin (derived from the Lumio goldens and round 2). Fees: illustrative values in each chain's units; Bitcoin sizes 209 vB for the 2-input send, 178 vB for the 1-output cancel.
- Txids and the lease are generated (sha256/sha512 of a seed) and do not exist on chain. Addresses are well-formed samples; the EVM addresses are the ones in the Lumio and Lensly goldens.
- Block and round times: Algorand 2.82 s per round (dev.algorand.co, as in round 2); Solana 400 ms slots (round-3 Solana source findings); Bitcoin about 10 minutes and Ethereum's 12 s slots are general chain facts, not re-fetched in this round.

## 8. Known gaps
- docs/transaction-cancellation-and-replacement.md is not on any branch or PR yet (`git ls-remote` and `gh pr list --search 2799` found nothing); the brief's own text of its philosophy was used.
- Lensly frames are drawn from LumenType/LumenColors and the review goldens, not from a Lensly design-system page; no generator calibration (overlay with a golden) was run for Lensly. Lumio frames reuse the round-2 kit.
- Before pictures: Lumio sent, QR and scan goldens exist in night only; Lensly review goldens in day only; the missing theme shows "No day/night golden".
- The fee sheet behind Change Fee is not redrawn (existing sheet, #2763's "Fee and Nonce").
- The QR and scan frames are drawn for ETH only; other chains change only the line naming what Lensly shows.
- The notification that a cancel confirmed or came too late is not drawn.
- Lensly's cancel header for Bitcoin, Solana and Algorand stays "Review" (as today); only EVM gets "Cancel Transaction" as a proposal: code-fable decides one rule for all chains.
- The least-over-the-send fee rule per chain (Q2 A) is not given numbers; the code-fable plan states them with sources.
- Algorand fact line waits on #2797's run.
