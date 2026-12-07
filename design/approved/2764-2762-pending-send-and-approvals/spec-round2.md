# Token Approvals (#2762) and Pending Send (#2764): round 2 spec

Status: mockups for approval. Nothing is built. Review page: `review.html` in this folder.
Generator: `tools/gen.py` (frames and PNGs), `tools/review.py` (review page), `tools/copy_dump.py` (copy appendix below). Kit: `tools/kit2.py`, `tools/kit_ui.py`. Screens: `tools/screens_2762.py`, `tools/screens_2764.py`.

Frames: 26 screens × 2 sizes (411 dp at 100 % font; 360 dp at 130 % font, Android 14 non-linear scale) × day and night = 104 PNGs at 1080 × 2400 px, plus an `-end.png` for each of the 66 frames that scroll. Each PNG has its live HTML beside it in `png/`. Measurements: `manifest.json`.

## 1. Affected screens (code today)

| Screen | Where it lives | What changes |
|---|---|---|
| Lumio Settings | lumio/src/main/java/app/lumio/ui/settings/LumioSettingsScreen.kt:28-31 (row list), :87-98 (ClearAirRow) | New row "Token Approvals", SHIELD glyph, after Address Book |
| Activity list | lumio/src/main/java/app/lumio/transactions/ActivityView.kt:108, :112 | Pending send row description gains "· N attempts" when N > 1 |
| Transaction detail | lumio/src/main/java/app/lumio/ui/transactions/TxDetailScreen.kt:261-280, :396-416, :487-489 | New Pending Send link card under the hero; Fee and Hash rows name the attempt |
| Send sent page (all chains) | lumio/src/main/java/app/lumio/ui/send/SendTransferPages.kt:225-275 | New Pending Send link card under "You can close this screen…" |
| Bitcoin send routes | lumio/src/main/java/app/lumio/send/SendRoutes.kt:621; lumio/src/main/java/app/lumio/btc/BtcSendRoutes.kt:128 (TIMING), :613 | Route to Pending Send / Replace Send |
| Bitcoin pending-coin refusal | lumio/src/main/java/app/lumio/btc/BtcSend.kt:140 | Copy change, see 6.3 |
| Stored transactions | lumio/src/main/java/app/lumio/data/db/TxRows.kt:20-30 (one txid per row) | Needs a list of attempts per send (new storage; behaviour, not looks) |
| Algorand send | lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt:92, :284, :288 | Last valid round shown; Send Again only after it |
| Solana send | lumio/src/main/java/app/lumio/send/solana/SolanaSend.kt:52-160 | Nonce account row on replacement review |
| New: Token Approvals, Revoke Approval, Revoke sent | none today | New screens |
| New: Pending Send, Confirmed Send, Expired Send, Replace Send, replacement and new-send reviews | none today | New screens |

Components reused as they are: ClearAirTopBars.kt:44-64 (top bar 52 dp, 44 dp icon boxes), ClearAirTimeline.kt:37-107 (mark 22 dp, line 1.5 dp), ClearAirRow.kt:55-61 (row 62 dp, compact 56, disc 36, text start 68), ClearAirNote.kt:24-65 (radius 14), ClearAirPrimaryButton.kt:26 (52 dp, radius 26), AssetIcon.kt:165-185, TokenIcon.kt:23-52 and :112 (network badge), IconBackdrop.kt:27-54 (BackdropLogo tones).

## 2. Text roles (tokens)

Fonts: Archivo variable and JetBrains Mono, the same files as lumio res/font (md5 checked when copied to `fonts/`). Colours: ClearAirColors.kt, Paper (day) and Ink (night); blue = vaultBlue.

| Role | Size/line (sp) | Tracking | Family | Weight | Used for |
|---|---|---|---|---|---|
| titleXL | 26/30 | 0 | Archivo wdth 114 | 700 | sent-screen headline ("Your ALGO Is on Its Way") |
| titleL | 20/25 | 0 | Archivo wdth 114 | 700 | review question ("Revoke This USDT Approval?"), hero title ("Sending 250 ALGO") |
| topBar | 18/23 | -0.015 em | Archivo wdth 114 | 700 | top bar title |
| rowTitle | 15/20 | 0 | Archivo wdth 114 | 600 | row title, attempt title, kv value names, link-card title |
| button | 15.5/20 | 0 | Archivo wdth 114 | 600 | primary button, text actions |
| body | 15/22 | 0 | Archivo wdth 92 | 400 | notes, lead text |
| small | 13/18 | 0 | Archivo wdth 92 | 400 | row descriptions, kv labels subs, footnotes |
| caption | 12.5/17 | 0 | Archivo wdth 92 | 400 | attempt detail lines, scan progress line |
| label | 13/18 | 0 | Archivo wdth 92 | 600 | kv labels on reviews |
| eyebrow | 11/14 | 0.07 em in HTML (token 0.09 em, see deviation 3) | Archivo wdth 92 | 600, uppercase, ink2 | "ATTEMPTS, OLDEST FIRST · 3", wallet groups |
| rowValue | 14/20 | 0 | JetBrains Mono | 500 | amounts, fees, allowances, "Unlimited" |
| address | 13.5/20 | -0.01 em | JetBrains Mono | 400 | full addresses, groups of 4, alternating ink / ink2 |
| addrSmall | 13/18 | -0.01 em | JetBrains Mono | 400 | short address under a row or in a sub line (new name for the existing 13/18 mono use, see deviation 4) |
| time | 12/17 | 0 | JetBrains Mono | 500 | timeline times, "now" |
| total | 28/34 | 0 | JetBrains Mono | 300 | not used in these frames |
| tag | 10.5/16 | 0 | JetBrains Mono | 600 | status tags (Pending, Replaced, Confirmed, Dropped, Expired) |
| index | 11.5/17 | -0.01 em | JetBrains Mono | 500 | account index (#5), scan counters |

At 130 % the sizes follow Android 14's non-linear table (`sp()` in kit2.py): 15 sp → 19.5 dp is not linear; large titles grow less than body text.

## 3. Sizes measured from the renders

Heights in dp, read from every rendered frame (`manifest.json`, `heights_dp`). Ranges mean the height follows the content.

| Element | 411 dp, 100 % | 360 dp, 130 % |
|---|---|---|
| Top bar | 52 | 52 |
| Primary button | 52 | 52, 67 (two lines when "Replace with a Higher Fee" wraps) |
| Settings row (56) | 58 | 69, 92 |
| Row (62) | 62, 78 | 69, 96 |
| Approval row (72) | 72, 75, 78, 95 | 72–163 (7 values) |
| Key-value row | 46, 47, 62, 63, 64 | 53–125 (8 values) |
| Note | 70, 92, 114, 143 | 112, 140, 169, 198, 229 |
| Recipient / spender card | 141, 143 | 197, 221 |
| Pending Send link card | 67 | 101 |
| Timeline step | 67, 88, 101, 118 | 78–190 (7 values) |

Fixed: gutter 20 dp; card radius 20, border 1.5 dp; note radius 14; network badge 19 dp on a 36 dp disc; logo at 0.7 of its backdrop disc.

Scrolling: at 411 dp, 9 of 26 screens scroll (the approvals list and failed state by about 1,400-1,800 dp; reviews and three-attempt screens by 4-10 dp, so the last line sits under the footer and scrolls in). At 360 dp / 130 % every screen with an attempt list or review scrolls; the footer (buttons) stays fixed. The `-end.png` frames show each scrolled end.

## 4. Behaviour drawn (looks only; no default, range, timeout or landing screen changed)

### 4.1 Token Approvals (#2762)
- Entry: Settings → Token Approvals (Q3 asks whether this is the right place).
- Scope: every address of every wallet; ERC-20 approve allowances of every token AirVault knows on the networks that are on (172 tokens on 5 networks in the sample: 59 + 31 + 27 + 32 + 23 from registry tokens.json) plus tokens the user added. No "Not Checked" line for a known token.
- States drawn: Checking (per-network progress, results appear as they arrive), list (23 approvals, 3 wallets, 5 networks), one approval, none, one network failed (named, with Try Again), revoke review, revoke sent. A row being revoked shows "Revoking · Confirming".
- Grouping: wallet eyebrow → account header (name, index, short address) → approval rows. Each row: token logo with network badge, token symbol, "Network · Spender", spender short address, allowance (Unlimited in red, else amount).
- Revoke only (no amount change). Revoke sets allowance to 0 with approve(spender, 0); review shows Spender card, Token, Network, From, Allowance "Unlimited → 0 USDT", Max Fee.
- Footnote once at the end: networks turned off are not checked; allowances held inside Uniswap Permit2 are not listed (Permit2 comes in a later step, ruling 2026-12-07).

### 4.2 Pending Send (#2764)
- Entries: Activity "Confirming" row; Pending Send card on the transaction page; the same card on the sent screen (shown from the start; no timer added).
- Every attempt listed oldest first: attempt number, status tag, fee (and rate on Bitcoin), sent time, txid short form with explorer link, one status line.
- Statuses: Pending; Replaced (Bitcoin, a later attempt took its place); Confirmed ("This one won."); Dropped (Solana, another attempt used the nonce); Expired (Algorand, last valid round passed).
- Footer: Close and View on Explorer; no Keep Waiting. Primary action per chain: Bitcoin "Raise the Fee" (RBF), Solana "Replace with a Higher Fee" (same durable nonce), Algorand "Send Again" only once the last valid round has passed (no lease, so two live sends could both confirm).
- Every replacement review says plainly that both are signed and only one can confirm, and lists what is already sent ("ALREADY SENT · N").
- After confirmation the hero reads "Sent …", the note names the winning attempt and what happened to the others.

## 5. Rule conflicts and deviations

1. **Addresses in mono, groups of 4, "0x" prefix (project rule).** Short forms are first two groups … last two groups, mono throughout, including inside sentences and sub lines (Archivo draws "…" as three dots, so the ellipsis stays in the mono run). Long addresses inside centred sentences wrap only between groups (`mono_wrap`). Bitcoin account addresses on the transaction page From row keep the app's current compact form (bc1qk3…7k2m), as the golden shows; that row is not redrawn.
2. **Network badge on every approval row.** TokenIcon.kt:112 draws the badge only for bridged tokens today. On a list that mixes 5 networks the badge is the fastest cue, so it is drawn on every row. Deviation from current component use; same component and size.
3. **Eyebrow tracking.** Token 0.09 em; the HTML uses 0.07 em, calibrated by eye so the eyebrow width matches the goldens in Chrome's text rendering. Builder uses the token (0.09 em).
4. **addrSmall (13/18 mono).** Not a new size: the existing 13/18 role in mono, named so the builder uses it for short addresses under rows. The project address rule says 13.5/20 for addresses; 13.5/20 is used for every full address, 13/18 only for the short form in secondary lines, as on the current transaction rows.
5. **Logos.** Real official marks from the repo (lumioMarkOf PNGs; vector XMLs converted). Dark marks (cbETH, LINK, Base, Polygon PoS) get the #E6E6E6 backdrop on night pages and pale marks (ARB, WBTC, ALGO) the #1C1C1C backdrop on day pages, as IconBackdrop.kt does.
6. **Algorand Send Again only after expiry.** A design-vs-rule conflict resolved by the warnings rule: offering it earlier would let two sends confirm. Time estimates use 2.82 s per round (dev.algorand.co, blocks page).
7. **No new timer for the Pending Send card on the sent screen.** Shown from the start, so no behaviour (threshold) is invented.
8. **Bitcoin fee units.** BTC with the rate in sat/vB, as on today's send review.

## 6. Exact copy

### 6.1 Copy that carries a claim (each checked against its source or the rule)
- "An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it." (ERC-20 transferFrom semantics.)
- "Revoking sets this approval to 0 once it confirms. It does not undo spends that already happened."
- "Lensly shows this spender, token and new allowance of 0 next." (Assumes Lensly's approve display, #2761, unchanged.)
- Bitcoin replace: "Both attempts are signed. Only one can confirm. If attempt 1 confirms first, this one is refused and you pay only attempt 1's fee."
- "Lowest Allowed 4 sat/vB — Below this, nodes can refuse the replacement" (BIP 125 rule 4: a replacement must pay at least the incremental relay fee more; 3 + 1 sat/vB with the default 1 sat/vB incremental fee; it is node policy, hence "can").
- Solana: "Both attempts are signed and use the same nonce. Only one can confirm: the first to land uses the nonce, and the other can no longer confirm."
- Algorand pending: "This send can still confirm until round 47,812,340, about 31 min from now. Lumio offers a new send only after that round, so the two can never both confirm."
- Algorand expired: "No ALGO left your account. Attempt 1 expired at round 47,812,340 and can never confirm. You can send it again: Lensly signs a new send."

### 6.2 Every frame's copy
Generated by `tools/copy_dump.py` from the 411 dp day frames (visible text, top to bottom). Sample data (names, amounts, txids, rounds, times) is illustrative.

### t-settings

```text
Settings
Finish Setting Up
2 of 3
Set a Duress Password
Display
Balances shown · USD · Follow system theme
Transactions
Spam hidden · 60 s last chance before sending
Wallets
1 wallet paired
Networks
3 chains on · Bitcoin default
Data Providers
9 of 11 sources on
Address Book
1 wallet · 2 saved addresses
Token Approvals
What apps can spend from your addresses
Security
Entry gesture: Two-finger double tap
About Lumio
Version 0.1.0 · Licences
Reset Lumio
Erase pairings and settings on this phone
Home
Accounts
Portfolio
Explore
Settings
```

### t-scanning

```text
Token Approvals
Checking 5 Networks
2 of 5
172 tokens · 6 addresses in 3 wallets
NETWORKS
Ethereum
59 tokens
9 open
Base
31 tokens
4 open
Arbitrum One
27 tokens
Checking
Optimism
32 tokens
Waiting
Polygon PoS
23 tokens
Waiting
FOUND SO FAR · 13
PulsarNova#5
0x1020 3040 … 8191 122B
USDT
Ethereum · Unknown Spender
0x9c2B 7a41 … 58E6 d70B
Unlimited
USDC
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
cbETH
Base · Aave v3 Pool
0xA238 Dd80 … 3F98 d1c5
Unlimited
WETH
Base · Uniswap Universal Router
0x6fF5 693b … 6D29 9b43
Unlimited
```

### t-list

```text
Token Approvals
OPEN APPROVALS
23
14 unlimited · 3 wallets · 5 networks
Checked 12:41
Check Again
An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it.
AIR 1 · 14 OPEN
PulsarNova#5
0x1020 3040 … 8191 122B
USDT
Ethereum · Unknown Spender
0x9c2B 7a41 … 58E6 d70B
Revoking
Confirming
USDC
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
cbETH
Base · Aave v3 Pool
0xA238 Dd80 … 3F98 d1c5
Unlimited
WETH
Base · Uniswap Universal Router
0x6fF5 693b … 6D29 9b43
Unlimited
LINK
Arbitrum One · 1inch Aggregation Router v6
0x1111 1112 … f884 2A65
Unlimited
UNI
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
1,250 UNI
CRV
Ethereum · 1inch Aggregation Router v6
0x1111 1112 … f884 2A65
18,400.5 CRV
AAVE
Ethereum · Aave v3 Pool
0x8787 0Bca … 0B4f A4E2
40 AAVE
NothingLess#1
0x1020 3040 … 2b4c 127a
DAI
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
USDC
Base · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
COMP
Ethereum · Uniswap Universal Router
0x66a9 893c … e1dB A8Af
75 COMP
FelixStone#0
0x1020 3040 … 8c9d 122d
ARB
Arbitrum One · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
WETH
Arbitrum One · Uniswap Universal Router
0xA51a fAFe … 03E3 81a3
Unlimited
USD₮0
Arbitrum One · 1inch Aggregation Router v6
0x1111 1112 … f884 2A65
500 USD₮0
FAMILY SAVINGS AND TRAVEL WALLET · 5 OPEN
Long Term Savings for the Family#0
0xf278 cF59 … f25C 1CDb
USDT
Optimism · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
USDC
Polygon PoS · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
LINK
Polygon PoS · Aave v3 Pool
0x794a 6135 … 5b48 14aD
Unlimited
WETH
Polygon PoS · 1inch Aggregation Router v6
0x1111 1112 … f884 2A65
0.75 WETH
Account 2#1
0xf278 cF59 … 7c42 0F9a
DAI
Optimism · Unknown Spender
0x4E7f 1C9a … d2C5 e91a
3,000 DAI
AIR 2 · 4 OPEN
Trading#0
0xA1b2 c3D4 … A1b2 C3d4
WBTC
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
PENDLE
Arbitrum One · Unknown Spender
0x4E7f 1C9a … d2C5 e91a
Unlimited
WETH
Ethereum · Uniswap Universal Router
0x66a9 893c … e1dB A8Af
2.5 WETH
USDC
Arbitrum One · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
10,000 USDC
WHAT LUMIO CHECKED

ERC-20 approvals of the 172 tokens Lumio knows on Ethereum, Base, Arbitrum One, Optimism and Polygon PoS, and of the tokens you added, for every address of your 3 wallets. Lumio reads each one from the network's RPC.

Networks turned off in Networks are not checked. Lumio does not list allowances that apps hold inside Uniswap Permit2.
```

### t-one

```text
Token Approvals
OPEN APPROVAL
1
Unlimited · Air 1 · Base
Checked 12:41
Check Again
An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it.
AIR 1 · 1 OPEN
PulsarNova#5
0x1020 3040 … 8191 122B
cbETH
Base · Aave v3 Pool
0xA238 Dd80 … 3F98 d1c5
Unlimited
WHAT LUMIO CHECKED

ERC-20 approvals of the 172 tokens Lumio knows on Ethereum, Base, Arbitrum One, Optimism and Polygon PoS, and of the tokens you added, for every address of your 3 wallets. Lumio reads each one from the network's RPC.

Networks turned off in Networks are not checked. Lumio does not list allowances that apps hold inside Uniswap Permit2.
```

### t-none

```text
Token Approvals
No Open Approvals
None of your 3 wallets has an open approval for the 172 tokens Lumio knows on your 5 networks.
Checked 12:41
Check Again
WHAT LUMIO CHECKED

ERC-20 approvals of the 172 tokens Lumio knows on Ethereum, Base, Arbitrum One, Optimism and Polygon PoS, and of the tokens you added, for every address of your 3 wallets. Lumio reads each one from the network's RPC.

Networks turned off in Networks are not checked. Lumio does not list allowances that apps hold inside Uniswap Permit2.
```

### t-failed

```text
Token Approvals
Arbitrum One Was Not Checked
Lumio could not reach the RPC of Arbitrum One, so approvals there are not shown. The other 4 networks are listed below.
Try Arbitrum One Again
OPEN APPROVALS
17
10 unlimited · 3 wallets · 4 of 5 networks
Checked 12:41
Check Again
An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it.
AIR 1 · 10 OPEN
PulsarNova#5
0x1020 3040 … 8191 122B
USDT
Ethereum · Unknown Spender
0x9c2B 7a41 … 58E6 d70B
Unlimited
USDC
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
cbETH
Base · Aave v3 Pool
0xA238 Dd80 … 3F98 d1c5
Unlimited
WETH
Base · Uniswap Universal Router
0x6fF5 693b … 6D29 9b43
Unlimited
UNI
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
1,250 UNI
CRV
Ethereum · 1inch Aggregation Router v6
0x1111 1112 … f884 2A65
18,400.5 CRV
AAVE
Ethereum · Aave v3 Pool
0x8787 0Bca … 0B4f A4E2
40 AAVE
NothingLess#1
0x1020 3040 … 2b4c 127a
DAI
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
USDC
Base · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
COMP
Ethereum · Uniswap Universal Router
0x66a9 893c … e1dB A8Af
75 COMP
FAMILY SAVINGS AND TRAVEL WALLET · 5 OPEN
Long Term Savings for the Family#0
0xf278 cF59 … f25C 1CDb
USDT
Optimism · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
USDC
Polygon PoS · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
LINK
Polygon PoS · Aave v3 Pool
0x794a 6135 … 5b48 14aD
Unlimited
WETH
Polygon PoS · 1inch Aggregation Router v6
0x1111 1112 … f884 2A65
0.75 WETH
Account 2#1
0xf278 cF59 … 7c42 0F9a
DAI
Optimism · Unknown Spender
0x4E7f 1C9a … d2C5 e91a
3,000 DAI
AIR 2 · 2 OPEN
Trading#0
0xA1b2 c3D4 … A1b2 C3d4
WBTC
Ethereum · Uniswap Permit2
0x0000 0000 … 3aC7 8BA3
Unlimited
WETH
Ethereum · Uniswap Universal Router
0x66a9 893c … e1dB A8Af
2.5 WETH
WHAT LUMIO CHECKED

ERC-20 approvals of the 145 tokens Lumio knows on Ethereum, Base, Optimism and Polygon PoS, and of the tokens you added, for every address of your 3 wallets. Lumio reads each one from the network's RPC.

Arbitrum One: not checked. Its RPC did not answer at 12:41.

Networks turned off in Networks are not checked. Lumio does not list allowances that apps hold inside Uniswap Permit2.
```

### t-revoke

```text
Revoke Approval
Revoke This USDT Approval?
SPENDER
Unknown Spender
No list Lumio holds names this address
0x9c2B 7a41 E0d8 3F5a 61c7 D4b0 e2A9 F13c 58E6 d70B
Token
USDT
Tether USD
Network
Ethereum · ID 1
From
PulsarNova #5
Air 1 · 0x1020 3040 … 8191 122B
Allowance
Unlimited → 0 USDT
Max Fee
0.00029 ETH
$0.98
Revoking sets this approval to 0 once it confirms. It does not undo spends that already happened.
Lensly shows this spender, token and new allowance of 0 next.
Show to Lensly
Cancel
```

### t-revoke-sent

```text
Your Revoke Is on Its Way
USDT on Ethereum, for Unknown Spender 0x9c2B 7a41 E0d8 3F5a 61c7 D4b0 e2A9 F13c 58E6 d70B
Signed on Lensly
Your keys never left it
14:02
Sent to Ethereum
The network accepted it
14:02
Confirming
Waiting for the network to confirm the transaction.
now
Allowance Becomes 0
Unknown Spender's allowance for your USDT is 0
You can close this screen. Lumio keeps watching and will tell you when it lands.
Done
View on Explorer
```

### p-activity

```text
Activity
Showing all chains, all accounts, newest first.
3 spam transactions hidden
Show
TODAY
Sent
Confirming · 3 attempts · To Lena Park · Bitcoin
-0.0042 BTC
$455.36
Sent
Confirming · To FelixStone · Arbitrum
-0.5 ETH
$2,142.85
Received
From Exchange Deposit · Base · 2 h
+1 ETH
$4,285.70
Contract Call
Ethereum · 6 h
0.0012 ETH
Fee only
YESTERDAY
Sent
Algorand · 18:20
0.001 ALGO
Fee only
Received
From Lena Park · Solana · 09:12
+12.5 SOL
$2,302.50
18 NOV
Sent
To Exchange Deposit · Ethereum · 16:45
-5,000 USDC
$5,000.00
```

### p-txdetail

```text
Sent 0.0042 BTC
Sent 0.0042 BTC
Confirming · 7 Dec · 14:02 · $455.36
Pending Send
3 attempts · none confirmed yet · newest pays 14 sat/vB
TO
LP
Lena Park
Address book
bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
FROM
SA
Savings
Your account
bc1qk3…7k2m
Network
Bitcoin Mainnet
Fee
0.00001974 BTC
Attempt 3, if it confirms
Hash
53ab 6592 … 6015 ba4c
Attempt 3
View on Explorer
```

### p-sent-btc

```text
Your BTC Is on Its Way
0.0042 BTC to bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
Signed on Lensly
Your keys never left it
14:02
Sent to Bitcoin Mainnet
The network accepted it
14:02
Confirming
Usually 10–60 minutes for the first confirmation
now
In bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and a higher fee if it is slow
Done
View on Explorer
```

### p-sent-algo

```text
Your ALGO Is on Its Way
250 ALGO to IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Signed on Lensly
Your keys never left it
14:02
Sent to Algorand Mainnet
The network accepted it
14:02
Confirming
Waiting for the network to confirm the transaction.
now
In IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and the round it expires
Done
View on Explorer
```

### p-sent-sol

```text
Your SOL Is on Its Way
12.5 SOL to 7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Signed on Lensly
Your keys never left it
14:02
Sent to Solana Mainnet
The network accepted it
14:02
Confirming
Waiting for the network to confirm the transaction.
now
In 7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Funds reach the recipient
You can close this screen. Lumio keeps watching and will tell you when it lands.
Pending Send
Every attempt, and a higher fee if it is slow
Done
View on Explorer
```

### p-btc-1

```text
Pending Send
Sending 0.0042 BTC
Not confirmed · sent 14:02, 2 h 14 min ago
TO
LP
Lena Park
Address book
bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
Its fee, 3 sat/vB, is below what blocks take now, about 14 sat/vB. It can wait for hours or days. You can replace it with a higher fee.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.00000423 BTC · 3 sat/vB
Sent 14:02 · 129b d8ac … 4dd4 685b

Waiting for a block.
Pending
Replace with a Higher Fee
View on Explorer
Close
```

### p-btc-fee

```text
Replace Send
Raise the Fee of This Send?
Lumio builds a new version of the same send: the same coins, recipient and amount, with a higher fee. Lensly signs it.
New Fee
14 sat/vB
Usually 10–60 minutes for the first confirmation
Slow
Normal
Fast
Fee
0.00001974 BTC
Was 0.00000423 BTC · 3 sat/vB
Lowest Allowed
4 sat/vB
Below this, nodes can refuse the replacement
ALREADY SENT · 1
Attempt 1
Fee 0.00000423 BTC · 3 sat/vB
Sent 14:02 · 129b d8ac … 4dd4 685b

Waiting for a block.
Pending
Review Replacement
Cancel
```

### p-btc-review

```text
Review
Replace Attempt 1 with a Higher Fee?
TO
LP
Lena Park
Address book
bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
Amount
0.0042 BTC
Same as attempt 1
Fee
0.00001974 BTC
14 sat/vB · was 3 sat/vB
Spends
2 Inputs
The same coins as attempt 1
Network
Bitcoin Mainnet
Both attempts are signed. Only one can confirm. If attempt 1 confirms first, this one is refused and you pay only attempt 1's fee.
ALREADY SENT · 1
Attempt 1
Fee 0.00000423 BTC · 3 sat/vB
Sent 14:02 · 129b d8ac … 4dd4 685b

Waiting for a block.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Cancel
```

### p-btc-3

```text
Pending Send
Sending 0.0042 BTC
Not confirmed · first sent 14:02, 1 h 51 min ago
TO
LP
Lena Park
Address book
bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
3 attempts went out. Only one can confirm, because each spends the same coins. Lena Park is paid 0.0042 BTC once.
ATTEMPTS, OLDEST FIRST · 3
Attempt 1
Fee 0.00000423 BTC · 3 sat/vB
Sent 14:02 · 129b d8ac … 4dd4 685b

Attempt 2 took its place.
Replaced
Attempt 2
Fee 0.00000846 BTC · 6 sat/vB
Sent 14:51 · 98f2 b60e … 3ea4 1ec8

Attempt 3 took its place.
Replaced
Attempt 3
Fee 0.00001974 BTC · 14 sat/vB
Sent 15:37 · 53ab 6592 … 6015 ba4c

Waiting for a block.
Pending
Replace with a Higher Fee
View on Explorer
Close
```

### p-btc-3-done

```text
Confirmed Send
Sent 0.0042 BTC
Confirmed · 15:58 · $455.36
TO
LP
Lena Park
Address book
bc1q 5nvh 3pwx gxu2 4erz jqly f4x0 67r4 yz3u my38 l0
Attempt 3 confirmed at 15:58. Lena Park received 0.0042 BTC once. Attempts 1 and 2 can no longer confirm, and their fees were never paid.
ATTEMPTS, OLDEST FIRST · 3
Attempt 1
Fee 0.00000423 BTC · 3 sat/vB
Sent 14:02 · 129b d8ac … 4dd4 685b

Attempt 2 took its place.
Replaced
Attempt 2
Fee 0.00000846 BTC · 6 sat/vB
Sent 14:51 · 98f2 b60e … 3ea4 1ec8

Attempt 3 took its place.
Replaced
Attempt 3
Fee 0.00001974 BTC · 14 sat/vB
Sent 15:37 · 53ab 6592 … 6015 ba4c

In block 874,213 at 15:58. This one won.
Confirmed
Close
View on Explorer
```

### p-algo-1

```text
Pending Send
Sending 250 ALGO
Not confirmed · sent 14:02, 16 min ago
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
This send can still confirm until round 47,812,340, about 31 min from now. Lumio offers a new send only after that round, so the two can never both confirm.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · KQ3V Z7M2 … 4TB5 LYEA

Can confirm until round 47,812,340.
Pending
Close
View on Explorer
```

### p-algo-expired

```text
Expired Send
250 ALGO Not Sent
Expired · 14:49
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
No ALGO left your account. Attempt 1 expired at round 47,812,340 and can never confirm. You can send it again: Lensly signs a new send.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · KQ3V Z7M2 … 4TB5 LYEA

Round 47,812,340 passed. It can no longer confirm.
Expired
Send Again
View on Explorer
Close
```

### p-algo-review

```text
Review
Send 250 ALGO to Lena Park Again?
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Amount
250 ALGO
Fee
0.001 ALGO
Valid Until
Round 47,813,410
About 47 min after it is sent
Network
Algorand Mainnet
Attempt 1 expired, so it can never confirm. Only this new send can pay Lena Park.
ALREADY SENT · 1
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · KQ3V Z7M2 … 4TB5 LYEA

Round 47,812,340 passed. It can no longer confirm.
Expired
Lensly shows this same address, amount and fee next.
Show to Lensly
Cancel
```

### p-algo-3-done

```text
Confirmed Send
Sent 250 ALGO
Confirmed · 15:44 · $47.50
TO
LP
Lena Park
Address book
IJBE EQSC K3RT YHWJ 6GHB Q5MJ 2NV3 XUCD LW4P GY7K ZFAO S6TE RV2Q 5XH4 AM
Attempt 3 confirmed at 15:44. Lena Park received 250 ALGO once. Attempts 1 and 2 expired without confirming, so they cost nothing.
ATTEMPTS, OLDEST FIRST · 3
Attempt 1
Fee 0.001 ALGO
Sent 14:02 · KQ3V Z7M2 … 4TB5 LYEA

Round 47,812,340 passed. It can no longer confirm.
Expired
Attempt 2
Fee 0.001 ALGO
Sent 14:55 · W5RF HT2Z … YD5F BVJE

Round 47,813,410 passed. It can no longer confirm.
Expired
Attempt 3
Fee 0.001 ALGO
Sent 15:44 · 7XNQ B2KD … HT4C YFLA

In round 47,814,502 at 15:44. This one won.
Confirmed
Close
View on Explorer
```

### p-sol-1

```text
Pending Send
Sending 12.5 SOL
Not confirmed · sent 14:02, 3 min ago
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Sends from your nonce account do not expire, so this one can still confirm at any time. A replacement with a higher fee uses the same nonce: only one of the two can confirm.
ATTEMPTS, OLDEST FIRST · 1
Attempt 1
Fee 0.000005 SOL
Sent 14:02 · 5VER v8Ln … 9pQs 3kRt

Can confirm until an attempt uses the nonce.
Pending
Replace with a Higher Fee
View on Explorer
Close
```

### p-sol-review

```text
Review
Replace Attempt 1 with a Higher Fee?
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Amount
12.5 SOL
Same as attempt 1
Fee
0.00005 SOL
Priority fee 0.000045 SOL · was 0.000005 SOL
Nonce Account
HnS1 8W5o … mQwT 3pZr
The same nonce as attempt 1
Network
Solana Mainnet
Both attempts are signed and use the same nonce. Only one can confirm: the first to land uses the nonce, and the other can no longer confirm.
ALREADY SENT · 1
Attempt 1
Fee 0.000005 SOL
Sent 14:02 · 5VER v8Ln … 9pQs 3kRt

Can confirm until an attempt uses the nonce.
Pending
Lensly shows this same address, amount and fee next.
Show to Lensly
Cancel
```

### p-sol-3

```text
Pending Send
Sending 12.5 SOL
Not confirmed · first sent 14:02, 9 min ago
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
All 3 attempts are signed and use the same nonce. Only one can confirm. Lena Park is paid 12.5 SOL once.
ATTEMPTS, OLDEST FIRST · 3
Attempt 1
Fee 0.000005 SOL
Sent 14:02 · 5VER v8Ln … 9pQs 3kRt

Can confirm until an attempt uses the nonce.
Pending
Attempt 2
Fee 0.00005 SOL
Sent 14:06 · 3hWq Z8mX … J6pE 1aGh

Can confirm until an attempt uses the nonce.
Pending
Attempt 3
Fee 0.000105 SOL
Sent 14:09 · 2Mn7 KxQv … 1pT6 aWd2

Can confirm until an attempt uses the nonce.
Pending
Replace with a Higher Fee
View on Explorer
Close
```

### p-sol-3-done

```text
Confirmed Send
Sent 12.5 SOL
Confirmed · 14:09 · $2,302.50
TO
LP
Lena Park
Address book
7tar k5iZ aRrM fGKt Ky1a qpGu Rgox bE6e c7Z5 Qa4J c5xr
Attempt 2 confirmed at 14:09. Lena Park received 12.5 SOL once. Attempts 1 and 3 can no longer confirm, and you paid only attempt 2's fee.
ATTEMPTS, OLDEST FIRST · 3
Attempt 1
Fee 0.000005 SOL
Sent 14:02 · 5VER v8Ln … 9pQs 3kRt

Attempt 2 used the nonce. It can no longer confirm.
Dropped
Attempt 2
Fee 0.00005 SOL
Sent 14:06 · 3hWq Z8mX … J6pE 1aGh

In slot 301,447,912 at 14:09. This one won.
Confirmed
Attempt 3
Fee 0.000105 SOL
Sent 14:09 · 2Mn7 KxQv … 1pT6 aWd2

Attempt 2 used the nonce. It can no longer confirm.
Dropped
Close
View on Explorer
```

### 6.3 Replacement for BtcSend.kt:140
Today: "A send that hasn't confirmed yet is using these coins. Wait for it, or speed it up." There is no way to speed it up today. With Pending Send built:

"A send that hasn't confirmed yet is using these coins. Wait for it, or raise its fee in Pending Send."

The test pin at lumio/src/test/java/app/lumio/btc/BtcSendNetworkTest.kt:453 changes with it.

## 7. Sample data and sources
- Token counts: Lensly registry tokens.json (249 tokens on 13 networks; 172 on the 5 networks shown) and Lumio default-tokens.json (44 tokens).
- Spender addresses: public deployments (Uniswap Permit2 0x000000000022D473030F116dDEE9F6B43aC78BA3; Uniswap Universal Router on Ethereum, Base, Arbitrum One; 1inch Aggregation Router v6 0x111111125421cA6dc452d289314280a0f8842A65; Aave v3 Pool on Ethereum, L2s, Base). Written from the designer's knowledge of the public deployments; not checked against the projects' pages or the chain for this mockup. A builder takes them from the list Q1 decides, never from this file.
- Txids are generated (sha256 of a seed) and do not exist on chain. Recipient addresses are well-formed sample addresses.

## 8. Known gaps
- Lensly's view when signing a replacement is not drawn (Q4; under A it is unchanged).
- No separate Bitcoin "replacement sent" screen: the sent screen pattern (p-sent-btc) is reused, with Hash naming the attempt.
- Algorand and Solana transaction detail pages are not drawn; the Bitcoin one (p-txdetail) is the pattern.
- The notification that a send confirmed or expired is not drawn.
- Filter or sort sheets for the approvals list are not drawn; the list is grouped by wallet and account only.
- Permit2 internal allowances: not listed (ruled for a later step); the spender row for Permit2 itself as an ERC-20 spender is drawn.
- Befores: Algorand and Solana sent screens exist as goldens in night only; the transaction page golden exists in day at 100 % and night at 130 % only. Missing themes are shown as "no golden".
- HTML eyebrow tracking 0.07 em vs token 0.09 em (deviation 3).
