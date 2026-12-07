# Round 5 (#2764): Bitcoin "Coins" field on the Network Fee sheet

One frame, four variants: `png/us-sheet-btc-{411-1.0,360-1.3}-{light,dark}.png` with the live HTML beside each (`-end.png` for 360 dp / 130%, which scrolls 161 dp).
Generator: `tools/screens_btc_slot.py` (imports the round 4 kit and `screens_slot.py` helpers `sheet_frame`, `sheet_head`, `choice`, `warn`, `field` unchanged, so the Bitcoin frame uses the same components as us-sheet-eth/-sol/-algo). Run: `cd round5/out && python3 tools/screens_btc_slot.py`.

Before: `lumio/src/test/screenshots/bitcoin_advanced_sheet.png` (Roborazzi golden, night, 360 dp at density 2). The sheet is `lumio/src/main/java/app/lumio/ui/send/FeeRateSheet.kt:63-95` (the brief names `btc/BtcAdvanced.kt`; that file holds only the far-above warning rule).

## Frame, top to bottom

| # | Element | Copy | Role / colour | Source |
|---|---|---|---|---|
| 1 | Title + value | Network Fee · 0.00003762 BTC | titleL ink · rowValue ink | FeeRateSheet.kt:63-64 (unchanged) |
| 2 | Timing | Usually 10–60 minutes for the first confirmation | body ink2 | :66 (unchanged) |
| 3 | Slider | Slow / Normal / **Fast** | label ink on the picked stop, small ink2 others | unchanged |
| 4 | **NEW** eyebrow | COINS | eyebrow ink2, 22 dp above | same as ETH "NONCE IN USE AT …" |
| 5 | **NEW** option, off | New Coins / Does not replace anything | rowTitle ink / caption ink2; 1 dp hairline border, radius 18 | ETH "Next Nonce · 42" option |
| 6 | **NEW** option, on | Coins of Your Pending Send / 0.73 BTC to `bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh` · sent 14:02 · fee 3 sat/vB | rowTitle ink / caption ink2, address in addrSmall mono groups of 4 (wraps only between groups); 2 dp ink border | ETH "Nonce 41 · Your Pending Send" option |
| 7 | **NEW** status mark | ! These coins belong to a send that is still pending. This send can replace it if it pays a higher fee. | label sparkText (ClearAirStatusMark, Pending tone) | ETH nonce note |
| 8 | Fee Rate field | Fee Rate · 18 · sat/vB | label ink2, body ink, rowValue ink2 | :75-80 (value raised from the pending 3) |
| 9 | Helper | Any whole number from 1 to 1,000 | body ink2 | :82-83 (unchanged) |
| 10 | Helper | A slow fee can take hours to confirm when Bitcoin is busy. | body ink2 | :89 (unchanged) |
| 11 | Footer | Changes apply when you close this sheet. | body ink2 | :95 (unchanged) |

No far-above warning: 18 sat/vB is the current rate, not more than 3 times it (BtcAdvanced.FAR_ABOVE).

## Measured (Playwright, `manifest.json`)

| Variant | Option off | Option on | Field | Sheet scroll |
|---|---|---|---|---|
| 411 dp, 100% | 69 dp | 107 dp | 56 dp | none |
| 360 dp, 130% | 80 dp | 180 dp | 56 dp | 161 dp (end frame) |

Gaps: eyebrow 22 dp above, options 8 dp apart, status mark 8 dp below the option, field 18 dp below. No horizontal overflow at either size.

## Data
Round 3 Bitcoin frames: 0.73 BTC to bc1qxy2k… (not in the address book), 2 coins, sent 14:02 at 3 sat/vB (0.00000627 BTC = 209 vB); blocks take about 18 sat/vB. Fee at 18 sat/vB: 209 × 18 = 3,762 sat = 0.00003762 BTC. BIP125: the replacement must pay a higher absolute fee; 3,762 sat > 627 sat.

## Deviations
- Pending fee reads 3 sat/vB (round 3 data), not the brief's 4 sat/vB.
- Caption reads "fee 3 sat/vB" (the brief has "4 sat/vB" with no word), matching ETH's "max fee 2.4 gwei".
- Full address in the caption (no short form), wrapping per group of 4.
- The page behind the sheet ("Send 0.73 BTC?" review) is context only, as in the round 4 sheet frames.
