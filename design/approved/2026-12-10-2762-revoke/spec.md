# #2762 T6, D4: the revoke states the approved package lacks

Mockups for approval. Nothing is built. Review page: `review.html`. Code lines are origin/master 70fad8fd7.
Frames: 14 screens x (411 dp at 100 %, 360 dp at 130 %) x day and night, in `png/` (live HTML beside each PNG, `-end.png` where it scrolls). Befores in `before/`.
Rebuild: `python3 tools/gen.py && python3 tools/review.py && python3 tools/spec_check.py` (needs the repo at origin/master for goldens).

## 1. Affected screens

| Code | What changes |
|---|---|
| ui/send/SendTransferPages.kt:217 SendOnItsWayPage, :327 TransferMark | Revoke sent: landed, allowance unread, allowance above 0. Marks 76 dp as in code (the approved t-revoke-sent frame draws 66 dp) |
| ui/send/SendTransferPages.kt:360 SendOutcomePage, ui/send/SignedSendSteps.kt:161 SendFailedPage | Reverted, dropped, not taken, unknown |
| ui/send/SendTransferPages.kt:149 SendDeclinedPage, SendRoutes.kt:900 mismatchBody, ui/send/CancelPages.kt:54 | Text only, section 5 |
| New revoke review (T6; no code yet) on evm/EvmRevoke.kt:42 prepare | Four states where the review cannot be built |
| ui/approvals/TokenApprovalsScreen.kt:75 (rows), approvals/ApprovalsPage.kt:92 | Row second line: Revoke failed, Not checked, Still open |
| approvals/ApprovalsPage.kt:80 and :127 (Unchecked), TokenApprovalsScreen.kt:230 Note | No network, no address: note with a button instead of the footnote alone |

Components reused: top bar, ClearAirTimeline (ui/kit/ClearAirTimeline.kt:67), outcome note, Token Approvals Note, spender card and key-value rows of t-revoke, clear-page layout of t-none. No new component.

## 2. Text roles

Archivo and JetBrains Mono (the app's files). Colours: ClearAirColors Paper and Ink. At 130 % sizes follow Android's non-linear table.

| Role | Size/line sp | Family, weight | Colour | Used for |
|---|---|---|---|---|
| titleXL | 26/30 | Archivo 700, wdth 114 | ink | sent heading |
| outcome heading | 24/27 | titleXL with fontSize 24 (SendOutcomePage) | ink | reverted, dropped, not taken, unknown |
| titleL | 20/25 | Archivo 700 | ink | Nothing to Revoke |
| topBar | 18/23 | Archivo 700 | ink | top bar |
| rowTitle | 15/20 | Archivo 600 | ink | step, note and row titles |
| button | 15.5/20 | Archivo 600 | onPrimary / ink | buttons, note action |
| body | 15/22 | Archivo 400, wdth 92 | ink (outcome body), ink2 | bodies |
| small | 13/18 | Archivo 400 | ink2 | summary, line under timeline |
| caption | 12.5/17 | Archivo 400 | ink2; row state in sparkText | step details, row state |
| label | 13/18 | Archivo 400 (weight override) | ink | outcome note text |
| eyebrow | 11/14 | Archivo 600 caps | ink2 | What Happened |
| rowValue | 14/20 | Mono 500 | rose for Unlimited | values |
| address / addrSmall | 13.5/20, 13/18 | Mono 400 | ink2 | addresses in groups of 4 |

Marks: Allowance Is 0 = done mark in gain (wanted); Allowance Is Not 0 = off mark in rose (unwanted); Checking the Allowance = now mark in spark.

## 3. Heights measured from the renders (dp)

| Element | 411 dp, 100 % | 360 dp, 130 % |
|---|---|---|
| topbar | 52 | 52 |
| mark | 76 | 76 |
| heading | 25, 45, 48, 72, 78 | 30, 48, 77, 82 |
| step | 67, 84 | 78, 101, 104, 127 |
| button | 52 | 52 |
| outcome-note | 76, 94 | 92, 116, 139 |
| note | 115, 143 | 195, 229, 258 |
| card | 143 | 221, 225 |
| kv | 46, 47, 62, 63, 64, 81 | 53, 54, 74, 75, 77, 102, 105, 124 |
| row-72 | 78, 135 | 118, 141, 215 |

At 130 % the three sent screens, the dropped and unknown pages, the three review states with rows and the list scroll; buttons stay fixed. On the sent screens the allowance step starts below the fold, so the heading itself states the outcome.

## 4. Exact copy

{token} {network} {spender} {account} are values. Addresses are full, in groups of 4.

| Frame | State | Reuses | Copy, top to bottom (\| separates blocks) |
|---|---|---|---|
| rs-done | Landed, allowance read 0 | SendOnItsWayPage (arrived) | Your {token} Approval Is Revoked \| {token} on {network}, for {spender} {full address} \| Confirming: Confirmed by the network \| Allowance Is 0: {spender}'s allowance for your {token} is 0 \| Done \| View on Explorer |
| rs-unread | Confirmed, the allowance read fails | SendOnItsWayPage | Your Allowance Is Not Checked Yet \| Checking the Allowance: Lumio could not read it yet. It may still be above 0. \| You can close this screen. Lumio keeps trying until it reads the allowance or you lock Lumio. |
| rs-notzero | Confirmed, the allowance reads above 0 | SendOnItsWayPage | The Approval Is Still Open \| Allowance Is Not 0: It reads {Unlimited \| amount token}, so the spender can still move your {token}. \| A new revoke shows every detail again before Lensly signs it. \| Revoke Again \| Done \| View on Explorer |
| rs-reverted | Reverted | SendOutcomePage | It Did Not Go Through \| The revoke did not run, so it changed nothing. {spender} {full address} may still be able to move your {token}. \| What Happened: The network took the revoke, then did not complete it. You still paid the network fee. \| What You Can Do: The explorer shows the reason. A new revoke shows every detail again before Lensly signs it. \| Back to Token Approvals \| View on Explorer |
| rs-dropped | Dropped (its nonce was used) | SendOutcomePage | Your Revoke Did Not Confirm \| Another transaction used its nonce, so this revoke can no longer confirm. {spender} {full address} may still be able to move your {token}. \| What Happened: A confirmed transaction from {account} used nonce {n}. This revoke was dropped, and you paid no fee for it. \| What You Can Do: Check the account's activity to see what used the nonce. A new revoke shows every detail again before Lensly signs it. \| Back to Token Approvals \| View on Explorer |
| rs-nottaken | The network does not take it (not in D4, needed) | SendFailedPage | Nothing Was Sent \| The network did not take this revoke, so it changed nothing. {spender} {full address} may still be able to move your {token}. \| What Happened: {the endpoint's words, else BROADCAST_FAILED} \| What You Can Do: Try Again sends the same signed transaction. Lensly does not need to sign it again. \| Try Again \| Back to Token Approvals |
| rs-unknown | Outcome unknown (not in D4, needed) | SendFailedPage | We Couldn't Confirm It Was Sent \| Your revoke may have reached the network. Until it confirms, {spender} {full address} may still be able to move your {token}. \| What Happened: {the endpoint's words, else FAILED_AFTER_UNKNOWN} \| What You Can Do: Check the account's activity before you try again. Try Again sends the same signed transaction, and the network may answer that it already has it. \| Try Again \| Back to Token Approvals |
| rv-readfail | Review: balance, nonce, fee or allowance read fails | Token Approvals Note + t-revoke rows | Lumio Could Not Prepare This Revoke \| Lumio could not read what this revoke needs from {network}, so it did not build it. Nothing was signed or sent. \| Try Again \| Cancel |
| rv-estimate | Review: gas estimate fails (refused) | same | Lumio Did Not Build This Revoke \| Lumio got no gas estimate for it from {network}, so it could fail and still cost a fee. Nothing was signed or sent. \| Try Again \| Cancel. Estimate above the limit: same title, body = EvmRevoke.ESTIMATE_TOO_HIGH as it is. |
| rv-nofunds | Review: not enough coin for the fee (not in D4, Q1) | same, with Max Fee row | Not Enough {coin} for the Network Fee \| This account holds {balance} {coin} on {network}, and the revoke can cost up to {max fee} {coin}. Add {coin}, then try again. \| Try Again \| Cancel |
| rv-zero | Review: the allowance already reads 0 | Token Approvals clear page layout | Nothing to Revoke \| {spender} {full address} has an allowance of 0 for your {token} on {network} now. There is no fee to pay. \| Back to Token Approvals |
| list-failed | List rows after a revoke that did not finish | TokenApprovalsScreen row, second line under the value | Revoke failed (reverted, dropped or not taken) \| Not checked (confirmed, allowance not read) \| Still open (confirmed, allowance above 0) |
| no-network | No EVM network on (Q2) | Token Approvals Note | Approvals Were Not Checked \| No network with token approvals is on, so Lumio checked nothing. Turn on Ethereum, Base or another one in Networks. \| Open Networks |
| no-address | No EVM address (Q2) | Token Approvals Note | Approvals Were Not Checked \| None of your wallets has an Ethereum address, so Lumio checked nothing. Add an Ethereum account in Lensly, then pair again. \| Open Wallets |

## 5. Text-only changes in existing pages (no frame)

| Where | Send today | Revoke |
|---|---|---|
| QR scan page body | Lumio sends the cancel the moment it reads the whole reply. There is nothing else to tap. | Lumio sends the revoke the moment it reads the whole reply. There is nothing else to tap. |
| Lensly Didn't Sign: body | Nothing was sent. Your {amount} is still in {account}. | Nothing was sent. {spender} may still be able to move your {token}. |
| Lensly Didn't Sign: What You Can Do | Start a new send whenever you're ready. Lensly shows every detail again before it signs. | Start the revoke again whenever you're ready. Lensly shows every detail again before it signs. |
| Wrong signature: heading | This Signature Is for a Different Send | This Signature Is for a Different Revoke |
| Wrong signature: body | Nothing was sent, and your {amount} is still in {account}. | Nothing was sent, and the approval is not changed by this try. |
| Wrong signature: What You Can Do | On Lensly, check that it shows {amount} to {recipient}, then scan its reply again. | On Lensly, check that it shows {spender} and an allowance of 0 for {token}, then scan its reply again. |
| Wrong signature: secondary | Cancel Send | Cancel Revoke |

## 6. Notes for the build (behaviour the frames rely on)

- Landing.REFUSED (send/SendArrivals.kt:19, :128) covers both reverted and dropped. The revoke needs them apart: a receipt that failed is reverted, no receipt with a used nonce is dropped (EvmSendLanding onDropped).
- The allowance read counts only at or after the receipt's block, as the approvals scan already requires (#3179). A failed read stays pending and the watch's own backoff reads it again. No new timer.
- The row states live as long as the watch: until lock. No new storage. After lock, a new check reads the real allowance.
- A read of 0 removes the row from the list, at the review (rv-zero) and after landing.
- Not taken and unknown follow SendFailedPage's retryable rule. When a retry is no longer possible, the primary button is Back to Token Approvals, as today.

## 7. Rule conflicts resolved

- Warn unless shown clean: only a read of 0 says "Revoked" or "Allowance Is 0". Every other end says the spender may still be able to move the token.
- Approved t-revoke-sent says "Allowance Becomes 0" while pending (kept). After the receipt the step title changes to one of the three above.
- Addresses: full in groups of 4 with 0x on every outcome page; the short form only in list rows, as approved.
- A token the user added has no logo: initials disc, as the app does.
- Before images from goldens are real screenshots with the approved frames' status bar added above (goldens record none). No-network and no-address have no screenshot; their before is drawn from the code.
