# #1925 Lumio Bitcoin: Effective Fee Rate Row

Review page: ../review.html (section 1925). Generator: ../tools/gen.py (frames), ../tools/review_gen.py (page), ../tools/spec_check.py (check). Frames: html/<frame>-<w>-<scale>-<theme>.html (live), png/ (1080x2400 renders, -end when the page scrolls). Befores: before/ (Roborazzi goldens from origin/master).

Decision (2026-12-01): when the effective rate is above the chosen one, the review shows it with a short reason; the row appears only then. Built on master: BtcSendRoutes.kt:801 (row), :810-815 (value and note).


## Screens, top to bottom
0. **Status bar** (data-m statusbar, every frame; design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 and 2026-11-25-lensly-clear-air-part-1.html:136-137 (.sb), as the approved #2764/#2762 frames draw it): height 40 dp, padding 8 dp top and 30 dp each side; left the time "9:41" in JetBrains Mono 600, 13 sp, tracking -0.02 em; right the signal, Wi-Fi and battery icons, 54x12 dp; colour ink (#2B2530 day / #F5EFE4 night) on the screen background (#FBF6EC / #151317). The system draws it on the phone (edge-to-edge); the app adds nothing there.
1. Today's review below it, unchanged except the row note under Change.

## Change
The row note (small 13/18 ink2, 4 dp under the row) starts with the chosen rate: "You chose {rate} sat/vB. " then today's sentence. {rate} uses the same one-decimal format as the row value (effectiveRateText), here 12.0. Nothing else moves: row order Amount, Fee, Effective Rate, Spends, Network, From.

## Rule conflicts resolved
- Wording fix within the decided row (rule K): without the chosen rate the reader cannot see that 15.0 sat/vB is above anything. Marked NEW for the owner.

## Platform mapping (Android, Compose)
- Theme: Lumio frames use ClearAirTheme (shared/.../theme/ClearAirColors.kt:56-92, ClearAirType.kt:60-170); Lensly frames use LumenTheme (LumenColors.kt, LumenType.kt:62-78). No new token.
- Insets: content sits inside the system bars as today (edge-to-edge, status bar 40 dp in the frames). Footers stay pinned above the navigation bar as today.
- RTL: rows mirror (label start, value end); addresses stay LTR (mono groups of 4, no-break groups).
- Font scale: sizes are sp and follow Android 14 non-linear scaling (frames at 130% use the AOSP table in kit2.sp). Nothing clips: every text wraps.
- Reduced motion: no animation is added. Accessibility: each new text is a plain Text node read in order; caution glyphs are decorative (contentDescription null) because the text says it; touch targets stay 48 dp.
- UI only: no default, range, timeout, landing screen or navigation changes beyond the Decision named above.

## Tokens: type
| Role | Font | Size/line (sp at 100%) | Tracking (em) | Weight |
|---|---|---|---|---|
| titleXL | Archivo wdth 114 | 26/30 | -0.025 | 700 |
| rowTitle | Archivo wdth 114 | 15/20 | 0 | 600 |
| body | Archivo wdth 92 | 15/22 | 0 | 400 |
| small | Archivo wdth 92 | 13/18 | 0 | 400 |
| rowValue | JetBrains Mono | 14/20 | -0.02 | 500 |
| button | Archivo wdth 114 | 15.5/20 | 0 | 600 |

## Tokens: colour
| Token | Day | Night |
|---|---|---|
| background | #FBF6EC | #151317 |
| ink | #2B2530 | #F5EFE4 |
| ink2 | #665E6B | #ABA3AE |
| hairline | #E6DDCC | #36313B |
| primary | #2B2530 | #FBF6EC |
| onPrimary | #FBF6EC | #2B2530 |

## Components (checked against the 411 dp day frame)
| Element (data-m) | CSS property | Value |
|---|---|---|
| statusbar | height | 40px |
| statusbar | padding-top | 8px |
| statusbar | font-size | 13px |
| statusbar | font-weight | 600 |
| rownote | margin-top | 4px |
| kvrow | padding-top | 12px |
| button | min-height | 52px |

## Copy
| Status | Where | Text |
|---|---|---|
| NEW | Effective Rate note | You chose 12.0 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee. |

## Measured sizes (Playwright, dp)
| Frame | Element | Height (dp) |
|---|---|---|
| review-effective-rate-411-1.0-light | statusbar#1 | 40 |
| review-effective-rate-411-1.0-light | topbar#1 | 52 |
| review-effective-rate-411-1.0-light | heading#1 | 128 |
| review-effective-rate-411-1.0-light | tocard#1 | 184.3 |
| review-effective-rate-411-1.0-light | kvrow#3 | 86.8 |
| review-effective-rate-411-1.0-light | rownote#1 | 36 |
| review-effective-rate-411-1.0-light | button#1 | 52 |
| review-effective-rate-411-1.0-light | scroll | 32 |
| review-effective-rate-411-1.0-dark | statusbar#1 | 40 |
| review-effective-rate-411-1.0-dark | topbar#1 | 52 |
| review-effective-rate-411-1.0-dark | heading#1 | 128 |
| review-effective-rate-411-1.0-dark | tocard#1 | 184.3 |
| review-effective-rate-411-1.0-dark | kvrow#3 | 86.8 |
| review-effective-rate-411-1.0-dark | rownote#1 | 36 |
| review-effective-rate-411-1.0-dark | button#1 | 52 |
| review-effective-rate-411-1.0-dark | scroll | 32 |
| review-effective-rate-360-1.3-light | statusbar#1 | 40 |
| review-effective-rate-360-1.3-light | topbar#1 | 52 |
| review-effective-rate-360-1.3-light | heading#1 | 167.2 |
| review-effective-rate-360-1.3-light | tocard#1 | 280.6 |
| review-effective-rate-360-1.3-light | kvrow#3 | 129 |
| review-effective-rate-360-1.3-light | rownote#1 | 71.4 |
| review-effective-rate-360-1.3-light | button#1 | 52 |
| review-effective-rate-360-1.3-light | scroll | 387 |
| review-effective-rate-360-1.3-dark | statusbar#1 | 40 |
| review-effective-rate-360-1.3-dark | topbar#1 | 52 |
| review-effective-rate-360-1.3-dark | heading#1 | 167.2 |
| review-effective-rate-360-1.3-dark | tocard#1 | 280.6 |
| review-effective-rate-360-1.3-dark | kvrow#3 | 129 |
| review-effective-rate-360-1.3-dark | rownote#1 | 71.4 |
| review-effective-rate-360-1.3-dark | button#1 | 52 |
| review-effective-rate-360-1.3-dark | scroll | 387 |
