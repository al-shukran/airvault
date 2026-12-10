# #1924 Lumio Bitcoin: Held Coins (as built)

Review page: ../review.html (section 1924). Generator: ../tools/gen.py (frames), ../tools/review_gen.py (page), ../tools/spec_check.py (check). Frames: html/<frame>-<w>-<scale>-<theme>.html (live), png/ (1080x2400 renders, -end when the page scrolls). Befores: before/ (Roborazzi goldens from origin/master).

Decision (2026-12-01, plan 2026-12-07): marked or unchecked coins stay out of Use Max and automatic selection unless the tick on the review confirms; the review shows a Coins row and a warning; Use Max shows a note. Built on master (PR #2841): BtcSendRoutes.kt:804 (Coins row), :851 (useMaxNote), :861 (coinsConfirm), SendPages.kt:551 (ClearAirAlertNote of the confirm row).

**No look change is proposed.** The frames draw the built screen at the sizes and themes no golden covers, for approval as built.

## Screens, top to bottom
0. **Status bar** (data-m statusbar, every frame; design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 and 2026-11-25-lensly-clear-air-part-1.html:136-137 (.sb), as the approved #2764/#2762 frames draw it): height 40 dp, padding 8 dp top and 30 dp each side; left the time "9:41" in JetBrains Mono 600, 13 sp, tracking -0.02 em; right the signal, Wi-Fi and battery icons, 54x12 dp; colour ink (#2B2530 day / #F5EFE4 night) on the screen background (#FBF6EC / #151317). The system draws it on the phone (edge-to-edge); the app adds nothing there.
1. **Review** (SendReviewPage, SendPages.kt:425): step bar (3 of 5), heading, To card, rows Amount, Fee, Spends, Coins, Change, Network, From (12 dp vertical padding, hairline under each); 18 dp; alert note (raised fill, radius 18, padding 14/16, alert glyph 18 dp); 12 dp; tick row (min 48 dp, box 22 dp, 16 dp gap). Footer: footnote, Show to Lensly (disabled: raised fill, ink2 label), hint "Tick the box to show this send." 8 dp below, Edit.
2. **Amount** (SendAmountPage): unchanged rows; the note (info glyph) 18 dp under Spends.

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
| address | JetBrains Mono | 13.5/20 | -0.01 | 400 |
| button | Archivo wdth 114 | 15.5/20 | 0 | 600 |
| eyebrow | Archivo wdth 92 | 11/14 | 0.07 | 600 |
| amountL | JetBrains Mono | 38/44 | -0.05 | 300 |

## Tokens: colour
| Token | Day | Night |
|---|---|---|
| background | #FBF6EC | #151317 |
| raised | #F2ECE0 | #2A262E |
| ink | #2B2530 | #F5EFE4 |
| ink2 | #665E6B | #ABA3AE |
| hairline | #E6DDCC | #36313B |
| spark | #F2A14A | #F2A14A |
| sparkText | #94500C | #F2A14A |

## Components (checked against the 411 dp day frame)
| Element (data-m) | CSS property | Value |
|---|---|---|
| statusbar | height | 40px |
| statusbar | padding-top | 8px |
| statusbar | font-size | 13px |
| statusbar | font-weight | 600 |
| alertnote | border-top-left-radius | 18px |
| alertnote | margin-top | 18px |
| tick | min-height | 48px |
| button | min-height | 52px |
| kvrow | padding-top | 12px |

## Copy
| Status | Where | Text |
|---|---|---|
| existing | Tick | I accept spending these coins. |
| existing | Hint | Tick the box to show this send. |

## Measured sizes (Playwright, dp)
| Frame | Element | Height (dp) |
|---|---|---|
| review-held-coins-411-1.0-light | statusbar#1 | 40 |
| review-held-coins-411-1.0-light | topbar#1 | 52 |
| review-held-coins-411-1.0-light | heading#1 | 128 |
| review-held-coins-411-1.0-light | tocard#1 | 184.3 |
| review-held-coins-411-1.0-light | kvrow#1 | 46.8 |
| review-held-coins-411-1.0-light | alertnote#1 | 109.2 |
| review-held-coins-411-1.0-light | tick#1 | 48 |
| review-held-coins-411-1.0-light | hint#1 | 26 |
| review-held-coins-411-1.0-light | button#1 | 52 |
| review-held-coins-411-1.0-light | scroll | 252 |
| review-held-coins-411-1.0-dark | statusbar#1 | 40 |
| review-held-coins-411-1.0-dark | topbar#1 | 52 |
| review-held-coins-411-1.0-dark | heading#1 | 128 |
| review-held-coins-411-1.0-dark | tocard#1 | 184.3 |
| review-held-coins-411-1.0-dark | kvrow#1 | 46.8 |
| review-held-coins-411-1.0-dark | alertnote#1 | 109.2 |
| review-held-coins-411-1.0-dark | tick#1 | 48 |
| review-held-coins-411-1.0-dark | hint#1 | 26 |
| review-held-coins-411-1.0-dark | button#1 | 52 |
| review-held-coins-411-1.0-dark | scroll | 252 |
| review-held-coins-360-1.3-light | statusbar#1 | 40 |
| review-held-coins-360-1.3-light | topbar#1 | 52 |
| review-held-coins-360-1.3-light | heading#1 | 167.2 |
| review-held-coins-360-1.3-light | tocard#1 | 280.6 |
| review-held-coins-360-1.3-light | kvrow#1 | 53.6 |
| review-held-coins-360-1.3-light | alertnote#1 | 189.1 |
| review-held-coins-360-1.3-light | tick#1 | 48 |
| review-held-coins-360-1.3-light | hint#1 | 31.8 |
| review-held-coins-360-1.3-light | button#1 | 52 |
| review-held-coins-360-1.3-light | scroll | 663 |
| review-held-coins-360-1.3-dark | statusbar#1 | 40 |
| review-held-coins-360-1.3-dark | topbar#1 | 52 |
| review-held-coins-360-1.3-dark | heading#1 | 167.2 |
| review-held-coins-360-1.3-dark | tocard#1 | 280.6 |
| review-held-coins-360-1.3-dark | kvrow#1 | 53.6 |
| review-held-coins-360-1.3-dark | alertnote#1 | 189.1 |
| review-held-coins-360-1.3-dark | tick#1 | 48 |
| review-held-coins-360-1.3-dark | hint#1 | 31.8 |
| review-held-coins-360-1.3-dark | button#1 | 52 |
| review-held-coins-360-1.3-dark | scroll | 663 |
| amount-use-max-note-411-1.0-light | statusbar#1 | 40 |
| amount-use-max-note-411-1.0-light | topbar#1 | 52 |
| amount-use-max-note-411-1.0-light | kvrow#1 | 46.8 |
| amount-use-max-note-411-1.0-light | alertnote#1 | 88.9 |
| amount-use-max-note-411-1.0-light | button#1 | 52 |
| amount-use-max-note-411-1.0-light | scroll | 0 |
| amount-use-max-note-411-1.0-dark | statusbar#1 | 40 |
| amount-use-max-note-411-1.0-dark | topbar#1 | 52 |
| amount-use-max-note-411-1.0-dark | kvrow#1 | 46.8 |
| amount-use-max-note-411-1.0-dark | alertnote#1 | 88.9 |
| amount-use-max-note-411-1.0-dark | button#1 | 52 |
| amount-use-max-note-411-1.0-dark | scroll | 0 |
| amount-use-max-note-360-1.3-light | statusbar#1 | 40 |
| amount-use-max-note-360-1.3-light | topbar#1 | 52 |
| amount-use-max-note-360-1.3-light | kvrow#1 | 53.6 |
| amount-use-max-note-360-1.3-light | alertnote#1 | 162.3 |
| amount-use-max-note-360-1.3-light | button#1 | 52 |
| amount-use-max-note-360-1.3-light | scroll | 217 |
| amount-use-max-note-360-1.3-dark | statusbar#1 | 40 |
| amount-use-max-note-360-1.3-dark | topbar#1 | 52 |
| amount-use-max-note-360-1.3-dark | kvrow#1 | 53.6 |
| amount-use-max-note-360-1.3-dark | alertnote#1 | 162.3 |
| amount-use-max-note-360-1.3-dark | button#1 | 52 |
| amount-use-max-note-360-1.3-dark | scroll | 217 |
