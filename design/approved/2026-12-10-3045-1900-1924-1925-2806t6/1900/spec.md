# #1900 Lumio: Pairing Review Lists Address Book Changes

Review page: ../review.html (section 1900). Generator: ../tools/gen.py (frames), ../tools/review_gen.py (page), ../tools/spec_check.py (check). Frames: html/<frame>-<w>-<scale>-<theme>.html (live), png/ (1080x2400 renders, -end when the page scrolls). Befores: before/ (Roborazzi goldens from origin/master).

Decision (2026-12-07): the review lists New, Changed and Removed entries with name, network and full address in groups of 4, and "{n} unchanged". Save and Update are not gated. Behaviour and texts are on master (PairScreens.kt:198-252, PairBookDiff.kt); this spec changes looks only.

## Screens, top to bottom (Pair with Lensly, step 2 of 2, PairScreens.kt:112-163)
0. **Status bar** (data-m statusbar, every frame; design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 and 2026-11-25-lensly-clear-air-part-1.html:136-137 (.sb), as the approved #2764/#2762 frames draw it): height 40 dp, padding 8 dp top and 30 dp each side; left the time "9:41" in JetBrains Mono 600, 13 sp, tracking -0.02 em; right the signal, Wi-Fi and battery icons, 54x12 dp; colour ink (#2B2530 day / #F5EFE4 night) on the screen background (#FBF6EC / #151317). The system draws it on the phone (edge-to-edge); the app adds nothing there.
Top bar, eyebrow "Pair · 2 of 2", "Add {name}?" titleXL, "Read from Lensly just now", App rows, Address Book row: unchanged. Then BookSections:
1. Eyebrow per group, 22 dp above, 2 dp below, 20 dp gutter: "CHANGED · n" in **sparkText** (was ink2); "NEW · n", "REMOVED · n" stay ink2.
2. Entry (data-m bookentry): padding 12 dp top and bottom, 20 dp side margins; a 1 dp hairline above every entry but the first of its group. Name rowTitle ink; network caption ink2; 10 dp; address in the address role (13.5/20 mono), groups of 4, alternating ink/ink2 as ClearAirAddressGrid does.
3. Changed entry note (data-m was): 10 dp below the address, 12 dp start padding behind a 2 dp hairline rule: "Was" caption ink2 on its own line, then the old address in the address role, ink2. "Was named {name}" uses the same block with no address.
4. Removed entries: address in ink2 (all groups), as they leave the book.
5. "{n} unchanged" body ink2, 10 dp below the last group. Then the existing footer texts and Update / Cancel.

## Rule conflicts resolved
- Addresses mono 13.5/20 groups of 4 (project rule) as built.
- No tick, no gate (Decision).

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
| caption | Archivo wdth 92 | 12.5/17 | 0 | 400 |
| eyebrow | Archivo wdth 92 | 11/14 | 0.07 | 600 |
| address | JetBrains Mono | 13.5/20 | -0.01 | 400 |
| rowValue | JetBrains Mono | 14/20 | -0.02 | 500 |
| button | Archivo wdth 114 | 15.5/20 | 0 | 600 |

## Tokens: colour
| Token | Day | Night |
|---|---|---|
| background | #FBF6EC | #151317 |
| ink | #2B2530 | #F5EFE4 |
| ink2 | #665E6B | #ABA3AE |
| hairline | #E6DDCC | #36313B |
| sparkText | #94500C | #F2A14A |
| primary | #2B2530 | #FBF6EC |
| onPrimary | #FBF6EC | #2B2530 |

## Components (checked against the 411 dp day frame)
| Element (data-m) | CSS property | Value |
|---|---|---|
| statusbar | height | 40px |
| statusbar | padding-top | 8px |
| statusbar | font-size | 13px |
| statusbar | font-weight | 600 |
| bookentry | padding-top | 12px |
| bookentry | padding-bottom | 12px |
| was | margin-top | 10px |
| was | padding-left | 12px |
| button | min-height | 52px |

## Copy
| Status | Where | Text |
|---|---|---|
| existing | Eyebrow | CHANGED · 1 |
| existing | Count line | 1 unchanged |
| existing | Button | Update |

## Measured sizes (Playwright, dp)
| Frame | Element | Height (dp) |
|---|---|---|
| pair-review-changes-411-1.0-light | statusbar#1 | 40 |
| pair-review-changes-411-1.0-light | topbar#1 | 52 |
| pair-review-changes-411-1.0-light | bookentry#1 | 178 |
| pair-review-changes-411-1.0-light | was#1 | 57 |
| pair-review-changes-411-1.0-light | bookentry#2 | 111 |
| pair-review-changes-411-1.0-light | bookentry#3 | 111 |
| pair-review-changes-411-1.0-light | bookentry#4 | 111.8 |
| pair-review-changes-411-1.0-light | unchanged#1 | 32 |
| pair-review-changes-411-1.0-light | button#1 | 52 |
| pair-review-changes-411-1.0-light | scroll | 323 |
| pair-review-changes-411-1.0-dark | statusbar#1 | 40 |
| pair-review-changes-411-1.0-dark | topbar#1 | 52 |
| pair-review-changes-411-1.0-dark | bookentry#1 | 178 |
| pair-review-changes-411-1.0-dark | was#1 | 57 |
| pair-review-changes-411-1.0-dark | bookentry#2 | 111 |
| pair-review-changes-411-1.0-dark | bookentry#3 | 111 |
| pair-review-changes-411-1.0-dark | bookentry#4 | 111.8 |
| pair-review-changes-411-1.0-dark | unchanged#1 | 32 |
| pair-review-changes-411-1.0-dark | button#1 | 52 |
| pair-review-changes-411-1.0-dark | scroll | 323 |
| pair-review-changes-360-1.3-light | statusbar#1 | 40 |
| pair-review-changes-360-1.3-light | topbar#1 | 52 |
| pair-review-changes-360-1.3-light | bookentry#1 | 221.3 |
| pair-review-changes-360-1.3-light | was#1 | 75.6 |
| pair-review-changes-360-1.3-light | bookentry#2 | 135.6 |
| pair-review-changes-360-1.3-light | bookentry#3 | 135.6 |
| pair-review-changes-360-1.3-light | bookentry#4 | 163.3 |
| pair-review-changes-360-1.3-light | unchanged#1 | 38.6 |
| pair-review-changes-360-1.3-light | button#1 | 52 |
| pair-review-changes-360-1.3-light | scroll | 667 |
| pair-review-changes-360-1.3-dark | statusbar#1 | 40 |
| pair-review-changes-360-1.3-dark | topbar#1 | 52 |
| pair-review-changes-360-1.3-dark | bookentry#1 | 221.3 |
| pair-review-changes-360-1.3-dark | was#1 | 75.6 |
| pair-review-changes-360-1.3-dark | bookentry#2 | 135.6 |
| pair-review-changes-360-1.3-dark | bookentry#3 | 135.6 |
| pair-review-changes-360-1.3-dark | bookentry#4 | 163.3 |
| pair-review-changes-360-1.3-dark | unchanged#1 | 38.6 |
| pair-review-changes-360-1.3-dark | button#1 | 52 |
| pair-review-changes-360-1.3-dark | scroll | 667 |
