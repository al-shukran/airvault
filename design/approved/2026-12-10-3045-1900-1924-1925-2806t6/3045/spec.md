# #3045 Lensly: One Unreadable App Record Refuses Only That App

Review page: ../review.html (section 3045). Generator: ../tools/gen.py (frames), ../tools/review_gen.py (page), ../tools/spec_check.py (check). Frames: html/<frame>-<w>-<scale>-<theme>.html (live), png/ (1080x2400 renders, -end when the page scrolls). Befores: before/ (Roborazzi goldens from origin/master).

Decision (2026-12-09): one unreadable App record (Bitcoin, Solana or Algorand) refuses only that App; the wallet stays listed with Delete Wallet or re-derive. Frames draw Bitcoin; Solana and Algorand take the same layout with their App name and chain logo.

## Screens, top to bottom
0. **Status bar** (data-m statusbar, every frame; design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 and 2026-11-25-lensly-clear-air-part-1.html:136-137 (.sb), as the approved #2764/#2762 frames draw it): height 40 dp, padding 8 dp top and 30 dp each side; left the time "9:41" in JetBrains Mono 600, 13 sp, tracking -0.02 em; right the signal, Wi-Fi and battery icons, 54x12 dp; colour ink (#2B2530 day / #F2F4F7 night) on the screen background (#FBF6EC / #0A0C10). The system draws it on the phone (edge-to-edge); the app adds nothing there.
1. **Wallets** (app/src/main/java/app/lensly/ui/home/WalletsScreen.kt:28, row from WalletCards.kt:90). Unchanged except the affected row: under the count line ("3 accounts · master 1A2B3C4D", count of readable accounts) one more line, 2 dp below: caution triangle 14 dp + 6 dp gap + "{App} App could not be read" in L_body, colour warning. More than one unreadable App: one line per App, in the Manage Apps order.
2. **Wallet page** (WalletDetailScreen.kt:245-260, AppRow). The unreadable App keeps its row and its place; caption "Could not be read" in L_body warning, with the 14 dp triangle and 5 dp gap; the arrow stays (the row opens screen 3). Other Apps, Manage Apps, the ⋮ menu with Delete Wallet (WalletDetailScreen.kt:297) and the tip are unchanged.
3. **App could not be read** (new hidden route next to HiddenRoute.UNREADABLE_WALLET). Top bar: back, "{App}" title, lock. Scroll body, 14 dp side padding: banner 16 dp below the bar (RiskBanner look: 12% warning fill, 50% warning edge, radius 16, padding 16, gap 10): triangle 22 dp + title "This App Could Not Be Read" (L_bodyLB), then two L_body paragraphs. 24 dp: "What You Can Do" (L_bodyLB). 10 dp: option "Set Up Bitcoin Again" (L_bodyLB) and its L_body ink2 text 2 dp below. 16 dp: option "Delete Wallet" and its text. Footer pinned (padding 8/16/12): primary capsule min 56 dp, radius 28, ink fill, label L_bodyLB background colour "Set Up {App} Again"; under it a 48 dp text action "Delete Wallet" in L_bodyLB negative.
   - Set Up {App} Again: re-derives the App as Manage Apps does when it adds the App (Decision 2026-12-10, option A: Lensly erases the unreadable record first, then makes the fresh App). Delete Wallet: today's flow (ShredRoutes.kt:28, App Password, warning, confirmation).
   - A sign request for the unreadable App keeps today's refusal; other Apps sign as before.

## Rule conflicts resolved
- The Decision says "Delete Wallet or re-derive": both are offered on screen 3; Delete Wallet also stays in its current place.
- Destructive action uses Lumen negative (DayNegative #BC2637 / NightNegative #FF6B7A), as SheetOption(destructive = true) does.
- No sentence promises what the secret holds: "The wallet's other Apps are not affected" is true by the Decision (only that App is refused).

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
| L_rowTitle | Archivo wdth 114 | 18/24 | -0.01 | 600 |
| L_body | Archivo wdth 92 | 14/20 | 0 | 400 |
| L_bodyLB | Archivo wdth 92 | 16/24 | 0 | 700 |
| L_small | Archivo wdth 92 | 12/16 | 0 | 400 |
| L_section | Archivo wdth 92 | 16/22 | 0 | 500 |

## Tokens: colour
| Token | Day | Night |
|---|---|---|
| background | #FBF6EC | #0A0C10 |
| sheet | #FFFFFF | #181D24 |
| hairline | #E2DDD2 | #262C36 |
| ink | #2B2530 | #F2F4F7 |
| ink2 | #5D626E | #9AA4B2 |
| warning | #9C4C00 | #FF8A4C |
| negative | #BC2637 | #FF6B7A |

## Components (checked against the 411 dp day frame)
| Element (data-m) | CSS property | Value |
|---|---|---|
| statusbar | height | 40px |
| statusbar | padding-top | 8px |
| statusbar | font-size | 13px |
| statusbar | font-weight | 600 |
| ldestructive | color | rgb(188, 38, 55) |
| lrow | min-height | 57px |
| lcard | border-top-left-radius | 28px |
| ltopbar | min-height | 56px |
| hold | min-height | 56px |
| hold | border-top-left-radius | 28px |

## Copy
| Status | Where | Text |
|---|---|---|
| NEW | Wallets row | Bitcoin App could not be read |
| NEW | Wallet page row | Could not be read |
| NEW | App page banner title | This App Could Not Be Read |
| NEW | App page banner | Lensly could not read what it stored for the Bitcoin App of Seed wallet, so it cannot show, change or sign with its accounts. |
| NEW | App page banner | The wallet's other Apps are not affected. |
| NEW | App page heading | What You Can Do |
| NEW | App page option text | Lensly makes the Bitcoin App again from this wallet's secret, as when you first added it. Bitcoin accounts you added later, and their names, labels and groups, are not brought back. |
| NEW | App page option text | Removes Seed wallet and all its Apps from this phone. Lensly asks for your App Password first. |
| NEW | App page button | Set Up Bitcoin Again |

## Measured sizes (Playwright, dp)
| Frame | Element | Height (dp) |
|---|---|---|
| wallets-411-1.0-light | statusbar#1 | 40 |
| wallets-411-1.0-light | ltopbar#1 | 56 |
| wallets-411-1.0-light | lrow#1 | 90.8 |
| wallets-411-1.0-light | lcard#1 | 366.6 |
| wallets-411-1.0-light | lflag#1 | 20 |
| wallets-411-1.0-light | scroll | 0 |
| wallets-411-1.0-dark | statusbar#1 | 40 |
| wallets-411-1.0-dark | ltopbar#1 | 56 |
| wallets-411-1.0-dark | lrow#1 | 90.8 |
| wallets-411-1.0-dark | lcard#1 | 366.6 |
| wallets-411-1.0-dark | lflag#1 | 20 |
| wallets-411-1.0-dark | scroll | 0 |
| wallets-360-1.3-light | statusbar#1 | 40 |
| wallets-360-1.3-light | ltopbar#1 | 56 |
| wallets-360-1.3-light | lrow#1 | 163.2 |
| wallets-360-1.3-light | lcard#1 | 567.5 |
| wallets-360-1.3-light | lflag#1 | 53.7 |
| wallets-360-1.3-light | scroll | 0 |
| wallets-360-1.3-dark | statusbar#1 | 40 |
| wallets-360-1.3-dark | ltopbar#1 | 56 |
| wallets-360-1.3-dark | lrow#1 | 163.2 |
| wallets-360-1.3-dark | lcard#1 | 567.5 |
| wallets-360-1.3-dark | lflag#1 | 53.7 |
| wallets-360-1.3-dark | scroll | 0 |
| wallet-detail-411-1.0-light | statusbar#1 | 40 |
| wallet-detail-411-1.0-light | ltopbar#1 | 56 |
| wallet-detail-411-1.0-light | lrow#1 | 68.8 |
| wallet-detail-411-1.0-light | lcard#1 | 196 |
| wallet-detail-411-1.0-light | scroll | 0 |
| wallet-detail-411-1.0-dark | statusbar#1 | 40 |
| wallet-detail-411-1.0-dark | ltopbar#1 | 56 |
| wallet-detail-411-1.0-dark | lrow#1 | 68.8 |
| wallet-detail-411-1.0-dark | lcard#1 | 196 |
| wallet-detail-411-1.0-dark | scroll | 0 |
| wallet-detail-360-1.3-light | statusbar#1 | 40 |
| wallet-detail-360-1.3-light | ltopbar#1 | 56 |
| wallet-detail-360-1.3-light | lrow#1 | 80.7 |
| wallet-detail-360-1.3-light | lcard#1 | 220.3 |
| wallet-detail-360-1.3-light | scroll | 0 |
| wallet-detail-360-1.3-dark | statusbar#1 | 40 |
| wallet-detail-360-1.3-dark | ltopbar#1 | 56 |
| wallet-detail-360-1.3-dark | lrow#1 | 80.7 |
| wallet-detail-360-1.3-dark | lcard#1 | 220.3 |
| wallet-detail-360-1.3-dark | scroll | 0 |
| app-unreadable-411-1.0-light | statusbar#1 | 40 |
| app-unreadable-411-1.0-light | ltopbar#1 | 56 |
| app-unreadable-411-1.0-light | lalert#1 | 157.5 |
| app-unreadable-411-1.0-light | lopt#1 | 86 |
| app-unreadable-411-1.0-light | lopt#2 | 66 |
| app-unreadable-411-1.0-light | hold#1 | 56 |
| app-unreadable-411-1.0-light | scroll | 0 |
| app-unreadable-411-1.0-dark | statusbar#1 | 40 |
| app-unreadable-411-1.0-dark | ltopbar#1 | 56 |
| app-unreadable-411-1.0-dark | lalert#1 | 157.5 |
| app-unreadable-411-1.0-dark | lopt#1 | 86 |
| app-unreadable-411-1.0-dark | lopt#2 | 66 |
| app-unreadable-411-1.0-dark | hold#1 | 56 |
| app-unreadable-411-1.0-dark | scroll | 0 |
| app-unreadable-360-1.3-light | statusbar#1 | 40 |
| app-unreadable-360-1.3-light | ltopbar#1 | 56 |
| app-unreadable-360-1.3-light | lalert#1 | 245.5 |
| app-unreadable-360-1.3-light | lopt#1 | 167.1 |
| app-unreadable-360-1.3-light | lopt#2 | 112.9 |
| app-unreadable-360-1.3-light | hold#1 | 56 |
| app-unreadable-360-1.3-light | scroll | 62 |
| app-unreadable-360-1.3-dark | statusbar#1 | 40 |
| app-unreadable-360-1.3-dark | ltopbar#1 | 56 |
| app-unreadable-360-1.3-dark | lalert#1 | 245.5 |
| app-unreadable-360-1.3-dark | lopt#1 | 167.1 |
| app-unreadable-360-1.3-dark | lopt#2 | 112.9 |
| app-unreadable-360-1.3-dark | hold#1 | 56 |
| app-unreadable-360-1.3-dark | scroll | 62 |
