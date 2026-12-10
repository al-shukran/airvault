# #2806 T6 Lensly: Also Signed: Its Cancel (Bitcoin, Solana, Algorand)

Review page: ../review.html (section 2806-t6). Generator: ../tools/gen.py (frames), ../tools/review_gen.py (page), ../tools/spec_check.py (check). Frames: html/<frame>-<w>-<scale>-<theme>.html (live), png/ (1080x2400 renders, -end when the page scrolls). Befores: before/ (Roborazzi goldens from origin/master).

Pattern: approved frame presign-lensly (design/approved/2764-2762-pending-send-and-approvals/png/presign-lensly-*.html). Build in app/src/main/java/app/lensly/ui/sign/ReviewScreen.kt:114-117 through RiskBanner (ReviewBlocks.kt:359) and ReviewSection (ReviewBlocks.kt:438); HoldToSign.kt:116 label "Hold to Sign Both". Data from the #2764 cancel frames.

## Screens, top to bottom (each chain)
0. **Status bar** (data-m statusbar, every frame; design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 and 2026-11-25-lensly-clear-air-part-1.html:136-137 (.sb), as the approved #2764/#2762 frames draw it): height 40 dp, padding 8 dp top and 30 dp each side; left the time "9:41" in JetBrains Mono 600, 13 sp, tracking -0.02 em; right the signal, Wi-Fi and battery icons, 54x12 dp; colour ink (#2B2530 day / #F2F4F7 night) on the screen background (#FBF6EC / #0A0C10). The system draws it on the phone (edge-to-edge); the app adds nothing there.
Today's review unchanged down to the banner. The banner gains one CAUTION item (last) with the chain's sentence; the count in the title includes it. After the chain's own detail sections: ReviewSection "Also Signed: Its Cancel" (L_bodyLB, hairline under, 24 dp above) with lfact rows (L_body label ink2, value ink, mono for amounts and fees, 4 dp vertical padding). Footer "Hold to Sign Both", Reject.

| Chain | Rows (label · value) |
|---|---|
| Bitcoin | Spends · Same 2 coins as this send; To · Your account · {account}; Amount · {inputs less fee}; Fee Rate · {rate} sat/vB; Network Fee · {fee} BTC |
| Solana | To · Your account · {account}; Value · 0 SOL; Nonce Account · Same as this send; Priority Fee · {n} lamports; Max Fee · {n} lamports |
| Algorand | To · Your account · {account}; Value · 0 ALGO; Lease · Same as this send; Valid Rounds · Same as this send; Fee · {fee} ALGO |

## What Lensly must check before it shows a sentence (CancelShape per chain, T3 pattern; a failed check refuses the request with READER_FALLBACK)
- Solana: same nonce account and nonce value as the send, one transfer of 0 lamports from and to the signing account, fee payer the signing account.
- Algorand: payment of 0 from and to the signing account, no close-to, no rekey, same lease, FirstValid, LastValid and genesis as the send.
- Bitcoin: inputs equal the send's outpoints in order (plan); Decision (2026-12-10, option A): exactly one output, to an address Lensly derives itself for the signing account (from the PSBT derivation data), worth the inputs less the fee, with a fee above the send's.

## Rule conflicts resolved
- "lands" for Solana, as the approved Lumio Solana cancel copy says.
- Algorand: no fee claim (#2764 decision 5.4); the existing lease caution stays until #2798 decides it.
- Solana and Algorand To and Value rows use the labels of the approved EVM frame (Decision 2026-12-10); they are existing text.
- Values that are long ids (lease, nonce account) are stated as "Same as this send", because Lensly checks equality; no shortened ids in the new rows.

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
| L_title | Archivo wdth 114 | 22/28 | -0.0136 | 700 |
| L_sentence | Archivo wdth 114 | 22/28 | -0.0136 | 400 |
| L_sentMono | JetBrains Mono | 22/28 | 0 | 400 |
| L_body | Archivo wdth 92 | 14/20 | 0 | 400 |
| L_bodyLB | Archivo wdth 92 | 16/24 | 0 | 700 |
| L_mono | JetBrains Mono | 14/20 | 0 | 400 |

## Tokens: colour
| Token | Day | Night |
|---|---|---|
| background | #FBF6EC | #0A0C10 |
| ink | #2B2530 | #F2F4F7 |
| ink2 | #5D626E | #9AA4B2 |
| hairline | #E2DDD2 | #262C36 |
| raised | #ECE8DF | #202631 |
| warning | #9C4C00 | #FF8A4C |
| positive | #107144 | #4CD69B |

## Components (checked against the 411 dp day frame)
| Element (data-m) | CSS property | Value |
|---|---|---|
| statusbar | height | 40px |
| statusbar | padding-top | 8px |
| statusbar | font-size | 13px |
| statusbar | font-weight | 600 |
| lfact | padding-top | 4px |
| lbanner | border-top-left-radius | 16px |
| lbanner | padding-top | 12px |
| hold | height | 56px |

## Copy
| Status | Where | Text |
|---|---|---|
| NEW | Bitcoin banner | Lensly also signs a cancel for this send: the same 2 coins back to this same account, fee 0.00003916 BTC. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first. |
| NEW | Solana banner | Lensly also signs a cancel for this send: 0 SOL to this same account, same nonce, max fee 105000 lamports. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it lands first. |
| NEW | Algorand banner | Lensly also signs a cancel for this send: 0 ALGO to this same account, same lease and rounds, fee 0.01 ALGO. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first. |
| existing | Section title (approved) | Also Signed: Its Cancel |
| existing | Solana and Algorand row label (approved EVM frame) | Value |

## Measured sizes (Playwright, dp)
| Frame | Element | Height (dp) |
|---|---|---|
| presign-btc-411-1.0-light | statusbar#1 | 40 |
| presign-btc-411-1.0-light | lbanner#1 | 141.5 |
| presign-btc-411-1.0-light | lsentence#1 | 113.5 |
| presign-btc-411-1.0-light | hold#1 | 56 |
| presign-btc-411-1.0-light | scroll | 137 |
| presign-btc-411-1.0-dark | statusbar#1 | 40 |
| presign-btc-411-1.0-dark | lbanner#1 | 141.5 |
| presign-btc-411-1.0-dark | lsentence#1 | 113.5 |
| presign-btc-411-1.0-dark | hold#1 | 56 |
| presign-btc-411-1.0-dark | scroll | 137 |
| presign-btc-360-1.3-light | statusbar#1 | 40 |
| presign-btc-360-1.3-light | lbanner#1 | 286.6 |
| presign-btc-360-1.3-light | lsentence#1 | 194.9 |
| presign-btc-360-1.3-light | hold#1 | 56 |
| presign-btc-360-1.3-light | scroll | 620 |
| presign-btc-360-1.3-dark | statusbar#1 | 40 |
| presign-btc-360-1.3-dark | lbanner#1 | 286.6 |
| presign-btc-360-1.3-dark | lsentence#1 | 194.9 |
| presign-btc-360-1.3-dark | hold#1 | 56 |
| presign-btc-360-1.3-dark | scroll | 620 |
| presign-sol-411-1.0-light | statusbar#1 | 40 |
| presign-sol-411-1.0-light | lbanner#1 | 141.5 |
| presign-sol-411-1.0-light | lsentence#1 | 113.5 |
| presign-sol-411-1.0-light | hold#1 | 56 |
| presign-sol-411-1.0-light | scroll | 165 |
| presign-sol-411-1.0-dark | statusbar#1 | 40 |
| presign-sol-411-1.0-dark | lbanner#1 | 141.5 |
| presign-sol-411-1.0-dark | lsentence#1 | 113.5 |
| presign-sol-411-1.0-dark | hold#1 | 56 |
| presign-sol-411-1.0-dark | scroll | 165 |
| presign-sol-360-1.3-light | statusbar#1 | 40 |
| presign-sol-360-1.3-light | lbanner#1 | 286.6 |
| presign-sol-360-1.3-light | lsentence#1 | 162.4 |
| presign-sol-360-1.3-light | hold#1 | 56 |
| presign-sol-360-1.3-light | scroll | 650 |
| presign-sol-360-1.3-dark | statusbar#1 | 40 |
| presign-sol-360-1.3-dark | lbanner#1 | 286.6 |
| presign-sol-360-1.3-dark | lsentence#1 | 162.4 |
| presign-sol-360-1.3-dark | hold#1 | 56 |
| presign-sol-360-1.3-dark | scroll | 650 |
| presign-algo-411-1.0-light | statusbar#1 | 40 |
| presign-algo-411-1.0-light | lbanner#1 | 193.5 |
| presign-algo-411-1.0-light | lsentence#1 | 141.9 |
| presign-algo-411-1.0-light | hold#1 | 56 |
| presign-algo-411-1.0-light | scroll | 229 |
| presign-algo-411-1.0-dark | statusbar#1 | 40 |
| presign-algo-411-1.0-dark | lbanner#1 | 193.5 |
| presign-algo-411-1.0-dark | lsentence#1 | 141.9 |
| presign-algo-411-1.0-dark | hold#1 | 56 |
| presign-algo-411-1.0-dark | scroll | 229 |
| presign-algo-360-1.3-light | statusbar#1 | 40 |
| presign-algo-360-1.3-light | lbanner#1 | 406.1 |
| presign-algo-360-1.3-light | lsentence#1 | 227.4 |
| presign-algo-360-1.3-light | hold#1 | 56 |
| presign-algo-360-1.3-light | scroll | 818 |
| presign-algo-360-1.3-dark | statusbar#1 | 40 |
| presign-algo-360-1.3-dark | lbanner#1 | 406.1 |
| presign-algo-360-1.3-dark | lsentence#1 | 227.4 |
| presign-algo-360-1.3-dark | hold#1 | 56 |
| presign-algo-360-1.3-dark | scroll | 818 |
