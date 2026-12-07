# Large-text layout: #1743, #1744, #1746, #1777, #1778, #1779, #1780 (proposal for approval)

Status: revision 2026-11-28m after the rule-F review (design-review.md, FIX-FIRST). What changed per finding: fixes-2026-11-28m.md.

Before frames are real captures of origin/master a681e582 Lumio debug (emulator, demo data mode). Two exceptions, said in the captions: the
Accounts tab wallet list and the Account page use the master golden at 360 x 640 dp / 2.0 (night only) as "before". After frames redraw the
whole screen body in HTML over the same capture (Python, then a Playwright PNG at the device's pixel size), with icons, logos and charts cropped
from the capture. Each after frame's HTML is kept beside its PNG (img/*.html). Review page: review.html (tools/page.py); its "Proposed" phones
are those HTML frames, live in sandboxed iframes inside the device shell; "Today" phones are the captures.

## Affected screens (origin/master a681e582)
| Screen | Component | file:line | Notes |
|---|---|---|---|
| Home top bar (#1743, D1) | `ClearAirRootTopBar` title `maxLines = 1, Ellipsis` | lumio/src/main/java/app/lumio/ui/kit/ClearAirTopBars.kt:82 (bar 52 dp :34, side 8 :35, icon box 44 :38, title start 6 :42, chevron gap 6 / 16 dp :43-44, style 18/23 sp :47-48) | Every root tab uses it (LumioScaffolds.kt:68). Only Home shows a wallet name (HomeRoutes.kt:96). `ClearAirPageTopBar` (:99-126) already wraps |
| Home Send capsule (#1778) | `SEND_WIDTH = 129.dp` on a hugging `ClearAirPrimaryButton` | lumio/src/main/java/app/lumio/ui/home/HomeScreen.kt:41, :115; ClearAirPrimaryButton.kt (HUG_PADDING 30 dp, capsule 52 dp) | Fix: drop the fixed width so the capsule hugs its label (30 dp sides), as its KDoc says. At 411/1.0 it still measures 129 dp |
| Home watchlist header (#1777) | Row of `ClearAirEyebrow` + two `HeaderAction`, `.height(HEADER_LINE = 21.dp)` | HomeScreen.kt:124-135 (HEADER_TOP 18, HEADER_BOTTOM 4, HEADER_LINE 21, HEADER_GAP 14, glyph 14: :49-54) | Fix: when the eyebrow can't keep its min-content beside the actions, the actions move to a second line, end-aligned, 4 dp below |
| Home watchlist rows (#1777, D3) | `WatchlistAssetRow` → `WatchRow` + `PriceColumns` | lumio/src/main/java/app/lumio/ui/home/WatchlistAssetRow.kt:123-150, :159-218 (row 62, disc 36, chart 56 x 22, value ≥ 88 dp :45-51) | D3 C on the list: once one name would break inside a word, every row moves price over change under the ticker (start, 2 dp gap). The chart stays at the end, centred |
| Tab bar (#1778, D4) | `ClearAirTabBar` label `11/13 sp, maxLines 1` in a 58 dp bar | lumio/src/main/java/app/lumio/ui/kit/ClearAirTabBar.kt:41, :88-93 | D4 A: label size min(11 sp scaled, 14.3 dp), which is the 130% size; a long-press shows the label (tooltip). Bar height unchanged |
| Receive step header (#1744, D2) | `StepHeader` = back 44 dp + `ClearAirEyebrow` (18/4 dp padding, ClearAirEyebrow.kt:19) | lumio/src/main/java/app/lumio/ui/receive/ReceiveFlowSheet.kt:307-314; labels :97, :104 | Local to StepHeader, not a shared helper. FirstRun eyebrows ("Protect · n of 3", FirstRunPasswordScreen.kt:93,103; FirstRunScreens.kt:353,382) always fit and do not change |
| Wallet page rows (#1746, #1780, D3) | `ClearAirRow` with `trailing`; address footer `HeaderWithAddress` | lumio/src/main/java/app/lumio/ui/kit/ClearAirRow.kt:107-150; WalletScreen.kt:259-282 (AccountItem), :289-313 (AccountValue), :316-327 (FoldRow); island eyebrow row :212-218 | Number joins + D3 C. The island eyebrow ("Algorand App · 2") is one label: it never wraps; when it does not fit beside its total, the total moves under it, start-aligned (the D2 A rule). Today it wraps "ALGORAND / APP · 2" at 200% |
| Wallet page top bar at 200% | `ClearAirPageTopBar` (`heightIn(min = 52.dp)`, title wraps) as the first item of `LumioPageScreen`'s Column | lumio/src/main/java/app/lumio/ui/kit/ClearAirTopBars.kt:99-126; lumio/src/main/java/app/lumio/ui/shell/LumioScaffolds.kt:118-121 | The 200% Algorand capture (scrolled to the list's end) shows the bar 85 dp tall under a 109 dp three-line title, so "Wallet" overlaps the list (title node 136-392 px against 136-464 px in the Ethereum capture). Cause not found in code: the bar is a plain Column item. The proposal shows the bar at its own wrapped height (the Ethereum capture's bar); tracked in #1802 |
| Monograms (#1779) | `ClearAirMonogram` text 12.5/16 sp in a 36 dp disc | lumio/src/main/java/app/lumio/ui/kit/ClearAirMonogram.kt:25-40 | Fix: text fixed at 12.5/16 dp (from the disc), not scaled by the system. Both letters fit at every scale. The shared fix also changes every other caller: WalletScreen.kt:275, :320; SendPages.kt:212, :225, :287, :296, :382; HoldingsPage.kt:61; AddressBookScreen.kt:128; EvmSettingsScreen.kt:250 |
| Accounts tab wallet list (finding 2) | `ClearAirRow` + `WalletValue` + chevron; header `WalletsHeader` | lumio/src/main/java/app/lumio/ui/wallets/WalletsScreen.kt:101-106, :152-160 (header), :164-169 | Golden wallets_small_font_2 breaks "4 / accounts · / 4 apps". The join makes "4 accounts" fire the trigger, and D3 C stacks all three rows. The header's "LENSLY / WALLETS · 3" eyebrow wraps beside "$2,219.56" today; it follows the island eyebrow rule |
| Account page assets (finding 2) | `ClearAirRow` with `ClearAirRowValue` | lumio/src/main/java/app/lumio/ui/wallets/AccountScreen.kt (asset rows) | Golden account_small_font_2: "Monad testnet" fits beside the value, so nothing changes. Shown as before = after |

## Decisions (recommended option first)
- **D1 Home top bar: A. Wrap by design.** The title wraps at word breaks onto as many lines as it needs and is never ellipsised. The ▾ (16 dp,
  6 dp gap) stays with the last word (word joiner). The bar grows from its 52 dp minimum, and emblem, search and lock stay vertically centred.
  B (rowTitle 15 sp, one line) still ellipsises at 130% and 200%.
- **D2 Step header: A. Split when it does not fit.** One line when the whole label fits (411/1.0 unchanged). Otherwise "STEP n OF 3" moves
  to its own line (no-break spaces inside it) and " · " is dropped. The context part wraps only at word breaks. B (shorter copy) changes copy at
  every size and still wraps at 200%.
- **D3 Rows with a value: C. Group trigger, value under the description, start-aligned.** Two rules hold in every option.
  1. Number joins: a count joins the word after it ("4 accounts", "1 asset", "2 More"), and a number that ends a text joins the word before
     it ("Algorand 0", "Account 1"), with U+00A0.
  2. Trigger: a row's text column is narrower than its min-content, the widest unbreakable run of the title line (index included) or of the
     description.
  3. Index ("#1") placement: while the title fits on one line, the index stays beside it, centred, 4 dp (`ClearAirSpacing.xxs`) after it, as
     today (ClearAirRow.kt:118-119). When the title wraps, the index follows the title's last word on the title's last line, baseline-aligned,
     4 dp after it, joined to that word so it never starts a line alone (e.g. "Family #1" in wallet-after-group-360-2.0-*). It never sits at
     the row's end, away from the name. Implementation: title and index as one `AnnotatedString` (index in the INDEX style, ClearAirRow.kt:55),
     the gap a U+00A0-joined 4 dp space, used only when the title's one-line layout overflows.
     This applies at every text size, 100% included. The index is drawn by the shared `ClearAirRow`, but only the Wallet page's account rows
     pass one (WalletScreen.kt:273; no other caller sets `index`), so the Wallet page is the only screen that changes at 100%: an account
     name that wraps at 100% ("Long-Term Savings for the Family" at 411 dp) ends in "Family #1" instead of leaving "#1" at the row's end
     (wallet-after-*-411-1.0-*). A title that fits on one line is unchanged at every size.

  Scope: D3 is built only on the Wallet page, the Accounts tab's wallet list, the Account page and the Home watchlist. Other `ClearAirRow`
  value rows (Portfolio, Holdings, Send) are out of scope here and tracked in #1795.

  C: if any account row of a group (island, wallet list, watchlist) triggers, every account row in that group moves its value column (amount
  over coins) under the description, 2 dp below and start-aligned. The address footer stays last. Eyebrow rows with a total trigger on their
  own, and their trigger is the whole label (an eyebrow never wraps). A is row by row, start-aligned; B is row by row, end-aligned. At 200% both zig-zag: "Long-Term Savings for the Family" keeps its value
  at the end between two stacked rows (finding 4).
- **D4 Tab labels: A. Stop growing at the 130% size (14.3 dp, line 16.9 dp).** All five labels fit 70 dp at that size, and a long-press shows the
  label at full size. B: icons only at large text (labels from TalkBack and long-press).

## Accessibility and motion (finding 5)
- D1: the ▾ is decorative (no content description, not read). The bar stays one button with its existing label. TalkBack reads the full name
  once, whatever the line count. The touch target is the whole bar height (≥ 52 dp).
- D1 motion: when the wallet changes, the bar's height snaps to the new name's line count in the same frame as the new name (no
  animateContentSize). The switch happens after the wallet picker closes, so nothing under the user's finger moves.
- D2: the split drops the visible " · ", so the header semantics keep a pause: contentDescription "Receive ETH on Ethereum, step 3 of 3", in
  both the one-line and the two-line form.
- D3: the move keeps the reading order: title, index, description, value, coins, address. The stacked value is the same node in the same order,
  placed lower. The trigger re-evaluates only when the width or text scale changes, and rows snap with no animation, so nothing slides under a
  finger.
- D4 A: the label stays the tab's accessible name at every size (Role.Tab, selectable). The long-press tooltip shows the label at the user's full
  text size. B would rely on TalkBack and long-press alone.
- Monograms are decorative beside the account name (the row's semantics read the name), so fixing their size hides no information.
- #1778 Send: the capsule grows with its label. Its height stays 52 dp and the touch target ≥ 48 dp.
- Contrast: no colour changes. All text keeps its token colour (ink and ink2 on paper and sheet in both themes, as today).

## Measured from the renders (dp; img/measure.json)
| Frame | Today | Proposed | Change |
|---|---|---|---|
| Home bar 411/1.0 | 52 (1 line, cut) | 52 (2 lines × 23) | 0 |
| Home bar 360/1.3 | 52 (cut "Family Saving…") | 3 lines | +30.7 |
| Home bar 360/2.0 | 52 (cut "Family Sa…") | 4 lines | +101.3 |
| Home watchlist header 360/2.0 | 43 (held, cuts "WAT") | 89 (eyebrow / actions) | +46 |
| Home watchlist row 360/1.3 | 90 ("Bitcoi / n") | 115 (price under ticker) | +25 a row |
| Home watchlist row 360/2.0 | 229-337 (one letter a line) | 158 | shorter |
| Tab bar, all sizes | 58 | 58 | 0 |
| Receive header 411/1.0, 360/1.3, 360/2.0 | 44 / 58.4 / 106 | 44 / 58.4 / 106 | 0 |
| Wallet islands | see measure.json `wallet-after-group-*`, `walleta-after-group-*` (Solana + Algorand islands); quoted on review.html | | |
| Wallet list header 360/2.0 (eyebrow row) | 73.9 (2-line eyebrow) | 82.8 (eyebrow / total) | +8.9 |
| Wallet list rows 360/2.0 | 461.2 | 438.4 | -22.8 |

Checks of the drawing against the captures:
- Home body "today" redraw vs the capture: mean abs difference 28-33 (0-765 scale) from the bar's foot to the tab bar (`homecheck-*`). Every
  row shares one value-column width, as valueColumnWidth does.
- Wallet: `tools/calib_wallet.py` compares each HTML text box with the uiautomator bounds of the same text. Rows with an address were 0.85 dp
  short, so the row pitch drifted from +1.5 to -6.4 px over three islands. Fixed in wallet.island; now within ±1.5 px.
- Receive eyebrow: `tools/calib_eyebrow.py` fits the device's word edges. Chrome draws Archivo wider than the device. With the token's
  wdth 92 / 600, a 0.07 em tracking in HTML (token: 0.09 em) puts the line end at 796 px against the device's 794 (was 816). Mean word-edge
  error: 3.4 px. Only the mockup tracking is calibrated (kit.ROLES); the token is unchanged.
- Wallet list "today" redraw vs the golden: rows 461.2 dp vs 458.9 dp, mean abs difference 19.5; eyebrow row 29.6.
- Algorand frames (walleta, Solana and Algorand islands redrawn): today's drawing fits the capture at mean abs difference 7.0-8.0 per channel,
  compared below the bar.
- Unchanged check at 411 / 100% (`wallet.unchanged`, measure.json `wallet-unchanged-411-1.0-*`): each proposed Wallet frame is compared with
  the real capture below the bar, next to today's drawing of it. The pixels where proposed and today's drawing differ fill one box around
  "Long-Term Savings for the Family #1" (the index move, D3 rule 3); nothing else changes at 100%.
- Algorand frames at 200% (walleta-after-*-360-2.0-*): the proposed list is 140 dp shorter and the full bar is taller, so the list is scrolled
  up until the bar's foot meets the Algorand group's top (`scrolled_up_px` in measure.json); the Solana total no longer peeks out under "Wallet".
- Receive 360 / 200% night: the capture's sheet list clips the "0x9414 2B4f" line through its letters, so the slice ends in the gap above
  that line (frames.uncut_end) and the sheet colour fills the rest (receive-after-{split,short}-360-2.0-dark).
- Live frames on review.html vs their PNGs (element screenshot, resized): mean abs difference 0.9-5.8 per channel at 1280 and 390 px.
- Compose non-linear font scale (Android 14+): kit.sp() uses AOSP's table, and an sp line height stays in proportion to its font size.
  Compose's default LineHeightStyle trims leading beyond the hhea ascent and descent (Archivo 878/210, JetBrains Mono 1020/300). wallet.py
  reproduces it. The watchlist styles are `whole()` (untrimmed), so home.py draws them untrimmed.

## Stress data (found in code)
- Longest wallet or account name: 32 characters (`DISPLAY_NAME_MAX_LENGTH`, app/src/main/java/app/lensly/app/DisplayName.kt:9); the wire
  allows 96 bytes (PairingCodec.kt:117). "Family Savings and Travel Wallet" is exactly 32. Account stress name: "Long-Term Savings for the Family".
- Longest Receive header: "Receive ALGO on Algorand Testnet · Step 3 of 3" (same split rule; not drawn).
- Watchlist: the demo vault's four coins, with official logos as the app bundles them (cropped from the capture).

## Token table (shared/.../ClearAirType.kt, ClearAirColors.kt:56 Paper / :76 Ink)
| Role | Face | sp size/line | Tracking | Colour |
|---|---|---|---|---|
| Top bar title | Archivo wdth 114, 700 | 18/23 (ClearAirTopBars.kt:47-48) | -0.015em | ink #2B2530 / #F5EFE4 |
| Eyebrow | Archivo wdth 92, 600, ALL CAPS | 11/14 (ClearAirType.kt:98), padding 18/4 | 0.09em (HTML 0.07, see checks) | ink2 #665E6B / #ABA3AE |
| Row title, watchlist name, Send/Receive label | Archivo wdth 114, 600 | 15/20 (:71) | 0 | ink; Send in onPrimary on primary (ClearAirColors.kt:64-65 / :84-85) |
| Watchlist header action | Archivo wdth 114, 600 | 13/18 (HomeScreen.kt:72) | 0 | ink |
| Row index "#0" | JetBrains Mono 500 | 11.5/17 (ClearAirRow.kt:55) | -0.01em | ink2 |
| Row description, watchlist ticker | Archivo wdth 92, 400 | 12.5/17 (ClearAirRow.kt:46; WatchlistAssetRow.kt:69) | 0 | ink2 |
| Row value, watchlist price | JetBrains Mono 500 | 14/20 (:80); sign Archivo 600 at 0.46em raised (:166) | -0.02em | ink, fraction ink2 |
| Watchlist change | JetBrains Mono 400 | 12/17 (WatchlistAssetRow.kt:71) | -0.02em | gain #166B35 / #4CC07A, rose #B3261E / #FF8A80 (ClearAirColors.kt:69-70, :89-90) |
| Coins under value | Archivo wdth 92, 600 | 13/18 (:92) | 0 | ink2 |
| Address | JetBrains Mono 400 | 13/19 (:89) | -0.01em | ink2 |
| Monogram | Archivo wdth 114, 700 | 12.5/16 **dp**, fixed (was sp) (ClearAirMonogram.kt:33) | 0.02em | ink on raised #F2ECE0 / #2A262E |
| Tab label | Archivo wdth 92, 700 active / 500 | 11/13 sp, capped at 14.3/16.9 dp (ClearAirTabBar.kt:90) | 0 | ink active, ink2 others |

Spacing: gutter 20, disc 36, sm 12, xs 8, row min 62, address gap 2, stacked-value gap 2, header action line gap 4 (ClearAirTokens.kt:10-20,
ClearAirRow.kt:37-43, AddressLine.kt:43). No new colour or spacing tokens.

## Deviations from the design system (each with its reason)
- Monogram text in dp instead of sp: the monogram is a mark sized by its disc, like an icon. Scaling it with sp makes it lose a letter (#1779).
- Tab label size capped at its 130% value: five single words cannot fit 70 dp at 200% and cannot wrap; the cap keeps them whole (D4 A).
- No other deviation. Copy is unchanged with the recommended options.

## Rule conflicts resolved
- "No clipped or wrapped text" means no unplanned wrap: no mid-word breaks, no orphaned numbers or fragments, no ellipsis. Line breaks by design
  at word boundaries are allowed. The issues themselves ask for "a second line by design", and a 32-character name cannot fit the root bar at 1.3.
- Addresses at 200% take two lines. They break only after the "…" (AddressLine.kt:101), so each half keeps its 0x and its groups of 4 whole.
  The Account page head address wraps in whole groups of 4 (golden comment). Both are planned breaks, and the page lists them.
- Demo data mode (public BIP39 vector, mainnet) was used instead of a vault seeded from demo-mnemonic.env. That seed path is testnet only, so it
  cannot show "RECEIVE ETH ON ETHEREUM". A throwaway, uncommitted rename of the debug fixtures gives the stress names
  (tools/debug-fixture-rename.patch).

## Files
- Before shots: tools/capture.sh, capture_wallet.sh, capture_algo.sh.
- Shared pieces: tools/kit.py (fonts, tokens, font scale).
- After frames: tools/frames.py (D1 bar, Receive, scrim composite), tools/home.py (Home body and tab bar), tools/wallet.py (Wallet islands),
  tools/wallets.py (wallet list over the golden), tools/render_rest.py (renders everything in order).
- Fidelity checks: tools/calib*.py.
- Review page: tools/page.py, and tools/shoot_page.py for the 1280/390 renders (page overflow, and every element no wider than its container; exit 1 otherwise).
