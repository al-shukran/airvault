# Lensly Home Area: Home, Wallets, Accounts, Activity, Address Book, Pairing (2026-12-11)

Status: drawn, awaiting approval. No app code changed. Code facts are from origin/master fe7e4f7dd.
Applies the approved foundation (`../2026-12-11-lensly-foundation/spec.md`) to the rest of the area. Where this file is silent, the foundation holds.
Frames: `png/<state>-<variant>.html` and `.png`; `-end` is the same frame scrolled to the end. Befores: `before/<state>-<variant>.png` (Robolectric renders of today's code, harness in `tools/DesignHomeTest.kt`).

HOME-2 is drawn: `ActivityChartSection` (`HomeChart.kt:206`) and `LogoCollageSection` (`HomeCollage.kt:117`) are still reached from `WalletHomeScreen` on origin/master.

## Decisions Already Made

- Clear Air look only; application and core logic do not change.
- Foundation approved: always-dark gate, "Scan to Sign" in ink, at large text content scrolls with controls on screen and the warning first, recovery words lowercase.

- Pairing step 1 shows rows.
- The Account Names heading and the reveal warning keep today's wording.

## 1. Colour Tokens (Foundation, Unchanged)
| token | Kotlin name | light | dark | use |
|---|---|---|---|---|
| --bg | background | #FBF6EC | #151317 | page |
| --sheet | sheet | #FFFDF8 | #1F1C22 | selected segment, sheets |
| --raised | raised | #F2ECE0 | #2A262E | keys, discs, disabled and tonal capsule |
| --line | hairline | #E6DDCC | #36313B | dividers only |
| --ink | ink | #2B2530 | #F5EFE4 | text, field border |
| --ink2 | ink2 | #665E6B | #ABA3AE | secondary text |
| --ink3 | ink3 | #706973 | #938B96 | chevrons, glyphs |
| --pri | primary | #2B2530 | #FBF6EC | primary capsule, slider fill |
| --onpri | onPrimary | #FBF6EC | #2B2530 | label on primary |
| --spark | spark | #F2A14A | #F2A14A | backspace key, wait bars at the cap, warning wash |
| --sparkt | sparkText | #94500C | #F2A14A | warning text and icon, testnet |
| --blue | vaultBlue | #2A56A8 | #8DBBFF | Address Book name |
| --rose | rose | #B3261E | #FF8A80 | refusal, field error |
| --gain | gain | #166B35 | #4CC07A | own-account name, signed |

### Contrast (WCAG ratio)

| pair | light | dark |
|---|---|---|
| ink on bg | 13.83 | 16.13 |
| ink2 on bg | 5.77 | 7.54 |
| ink2 on raised | 5.28 | 6.06 |
| onpri on pri | 13.83 | 13.83 |
| sparkt on bg | 5.71 | 8.77 |
| blue on bg | 6.51 | 9.39 |
| gain on bg | 6.11 | 8.03 |
| rose on bg | 6.07 | 8.09 |
| ink on raised | 12.66 | 12.97 |
| sparkt on spark wash | 5.15 | 6.57 |
| ink on spark wash | 12.46 | 12.09 |
| ink on rose wash | 10.67 | 12.31 |
| spark fill, glyph #2B2530 | 7.07 | 7.07 |

## 2. Type Roles (Foundation, Unchanged)

| role | family | weight | size sp | line sp | tracking em | replaces today's Lumen role |
|---|---|---|---|---|---|---|
| titleXL | Archivo 114 | 700 | 26 | 30 | -0.025 | headlineLarge, gate ScreenHeadline |
| titleL | Archivo 114 | 700 | 20 | 25 | -0.02 | review question and network (22 sp today) |
| topBar | Archivo 114 | 700 | 18 | 21 | -0.015 | titleLarge in top bars |
| rowTitle | Archivo 114 | 600 | 15 | 20 | 0 | titleMedium, titleSmall |
| button | Archivo 114 | 600 | 15.5 | 20 | 0 | labelLarge on capsules |
| body | Archivo 92 | 400 | 15 | 22 | 0 | bodyLarge |
| small | Archivo 92 | 400 | 13 | 18 | 0 | bodyMedium in rows |
| caption | Archivo 92 | 400 | 12.5 | 17 | 0 | bodySmall |
| rowValue | JetBrains Mono | 500 | 14 | 20 | -0.02 | mono values |
| address | JetBrains Mono | 400 | 13.5 | 20 | 0 | AddressText (unchanged: 13.5/20) |
| label | Archivo 92 | 600 | 13 | 18 | 0 | labelMedium |
| eyebrow | Archivo 92, all capitals | 600 | 11 | 14 | 0.09 | section headings |

## 3. Frames and Spacing

| variant | width dp | content height dp | px per dp | font scale |
|---|---|---|---|---|
| d | 411.43 | 914.29 | 1.75 | 1 |
| n | 411.43 | 914.29 | 1.75 | 1 |
| s | 360 | 800 | 2 | 2 |
| sn | 360 | 800 | 2 | 2 |

| spacing | dp |
|---|---|
| status bar above the content | 40 |
| gutter | 20 |
| row inner gap, lead to text | 12 |
| row minimum height, row lead column | 62, 36 |
| hairline inset after a lead, without a lead | 68, 20 |
| top bar minimum height, icon button | 52, 48 |
| capsule minimum height, footer padding top and bottom | 52, 8 and 16 |
| gap between stacked footer capsules | 8 |
| menu row, readiness row | 56, 56 |
| field minimum height, field radius, gap above a field | 52, 16, 12 |
| chip touch height, chip pill height | 48, 36 |
| sheet and dialog radius, scrim padding | 24, 24 |
| sheet handle | 32 by 4 |
| panel and banner radius | 16 |
| step segment height | 3 |
| avatar in a row, on the wallet page, on a profile | 36, 56, 40 |
| colour swatch, icon tile, icon tile radius | 36, 44, 12 |
| viewport radius, QR card radius, QR card padding | 24, 16, 16 |
| large text threshold (font scale) | 1.5 |

## 4. Components

Signatures do not change; only colours, type roles, shapes and spacing do. "Gap" marks a component the foundation does not define.

| component | code today | signature (unchanged) | look | foundation gap |
|---|---|---|---|---|
| Home top bar | `HomeTopBar.kt:36` | `HomeTopBar(wordmark, onLock, debugNotice, mark)` | topBar role, debug notice as a bordered tag in --sparkt | no |
| Screen top bar | `DetailTopBar.kt:45` | `DetailTopBar(...)` | back, title wraps, lock, options as three dots | options button |
| Section heading | `HomeSections.kt:217` | `SectionHeader(...)` | eyebrow, link with arrow at the end | no |
| List row | `LumioRow.kt:35` | `LumioRow(...)` | no card, hairline, rowTitle and caption | no |
| Activity chart | `HomeChart.kt:242` | `ChartCard(...)` | no card; bars keep today's geometry and colours on --bg; legend two per line | yes |
| Segmented control | `HomeChart.kt:206`, `BulkGenerateScreen.kt:60` | inline | --raised track, --sheet selected | yes |
| Filter chips | `ActivityScreen.kt:153`, `BitcoinAccountsScreen.kt:80` | `FilterChip(option, chosen, onClick)` | foundation `kit_chips` | no |
| Account row | `WalletAppParts.kt:144` | `AccountRow(...)` | avatar and name, address below; checkbox in select mode | checkbox |
| Tag | `PillChip.kt:17` | `PillChip(...)` | caption, 1 dp --line border, radius 6 dp | no |
| Bottom sheet | `WalletDetailScreen.kt:351`, `:374`, `:409` | `OptionsSheet`, `SheetHeader`, `SheetOption` | foundation `kit_sheet`; destructive rows --rose | no |
| Dialog | `WalletAppsScreen.kt:83`, `AddressBookRoutes.kt:249` | `AlertDialog` | foundation `kit_dialog`; area variant: today's red confirm text for Uninstall and address Delete (neither is a red-button action) | red text confirm |
| Text field | `ProfileParts.kt:326`, `AddressField.kt:27` | `ProfileFieldRow(label, value, placeholder, focused, maxLength, onFocus)` | foundation `kit_textfield` | no |
| Colour and icon pickers | `ProfileParts.kt:233`, `:272` | `ProfileColourRow`, `ProfileIconRow` | 8 and 6 per line as today; selected ring --ink | yes |
| Banner | `InlineBanner.kt:40` | `InlineBanner(message, tone)` | foundation wash; neutral tone uses --raised | neutral tone |
| Empty state | `EmptyState.kt:28` | `EmptyState(icon, title, body)` | outline icon, titleL, body | yes |
| Progress | `ProgressTrack.kt:15`, `DotProgress.kt:30` | unchanged | 4 dp --line track with --ink fill; dots --spark | yes |
| Toast | `WalletHomeScreen.kt:299` | `HomeNotice(notice, onShown)` | --pri capsule, same 2400 ms | yes |
| Step indicator | `PairWalletScreen.kt:492`, `PasswordStep.kt:116` | `StepHeader(step, count)` | segments --ink and --line, eyebrow | no |
| Pairing option | `PairWalletScreen.kt:693` | `PairOptionCard(format, onClick)` | row with Recommended tag | no |
| Pairing wallet pick | `WalletCards.kt:75` | `WalletCard(...)` | row with avatar and kind tag (approved) | no |
| QR panel | `AnimatedQr.kt:64` | `AnimatedQr(...)` | foundation `kit_qr`, side as today or the card width, code unchanged | no |
| Scan viewport | `ScanScreen.kt:41` | `ScanFrame(...)` | foundation `kit_scanframe`, banner and tonal Cancel | no |
| Keyboard | `SecureKeyboard.kt:135` | `SecureKeyboard(...)` | foundation colours only | no |
| Dock | `ActionDock.kt:59` | `ActionDock(...)` | foundation | no |

## 5. Measurements

Day frames, in dp. `gap:X` is the distance from the bottom of element X.

| frame | element | property | value |
|---|---|---|---|
| hmany-d | statusbar | h | 40 |
| hmany-d | topbar | h | 52 |
| hmany-d | scan | h | 52 |
| hmany-d | scan | x | 20 |
| hmany-d | activity | h | 62 |
| hready-d | ready | h | 56 |
| hready-d | wallet | h | 62 |
| wallets-d | topbar | h | 52 |
| wallets-d | wallet | h | 62 |
| wallets-d | avatar | w | 36 |
| detail-d | avatar | w | 56 |
| detail-d | app | h | 62 |
| wopts-d | menu | h | 56 |
| wopts-d | handle | w | 32 |
| wopts-d | handle | h | 4 |
| wopts-d | sheet | radius | 24 |
| uninstall-d | dialog | radius | 24 |
| uninstall-d | dialog | x | 24 |
| evm-d | copy | w | 48 |
| evm-d | copy | h | 48 |
| evm-d | address | fs | 13.5 |
| evm-d | address | lh | 20 |
| btc-d | chip | h | 48 |
| bulk-d | textfield | h | 52 |
| bulk-d | generate | h | 52 |
| bulk-d | footer | h | 76 |
| bulkbtc-d | segmented | h | 48 |
| pidle-d | swatch | w | 36 |
| pidle-d | icontile | w | 44 |
| pidle-d | textfield | h | 52 |
| activity-d | review | h | 62 |
| ab-d | footer | h | 136 |
| ab-d | capsule-outline | h | 52 |
| abedit-d | delete | h | 62 |
| abscan-d | viewport | radius | 24 |
| abscan-d | viewport | x | 20 |
| pair3-d | primary | h | 52 |
| pair3entry-d | entrypanel | radius | 16 |
| pair4-d | qr-card | radius | 16 |
| export-d | primary | h | 52 |

## 6. Screens, Top to Bottom

All screens: status bar, top bar, content on --bg with the gutter, footer or keyboard pinned. Content scrolls; footers and keyboards never do.

### Home: `WalletHomeScreen.kt:98`
Home top bar; "Scan to Sign" capsule with scan icon; backup banner when a wallet needs it (--spark wash, shield, title, sentence, chevron); "Signing Activity" with the 7 and 30 days control, chart, two dates, legend, Status and App control; "Recent Activity" and "See All" over rows (outcome disc, line, wallet and age); "Wallets" and "All Wallets" over wallet rows; "Readiness" rows (name, value, status dot --gain or --spark, chevron); logo collage as today with its caption; dock. "Wallet Paired" toast sits above the dock for 2400 ms; this is the paired confirmation (PAIR-6, `PairWalletScreen.kt:190-195`). Long press on a wallet row opens the wallet menu sheet.

### Wallets: `WalletsScreen.kt:28`
Rows of avatar, name, "N accounts · master XXXXXXXX", the unreadable-app line in --sparkt when present, chevron; "Add Wallet" text action.

### Wallet: `WalletDetailScreen.kt:89`
Eyebrow (wallet kind); avatar and name; master or "Single Key"; groups; "Apps" with app rows (real chain logo) or the neutral banner; "Manage Apps"; tip. Options sheet (`:287`): header, Edit Wallet Profile, History, Show Secret Phrase or Show Private Key (--rose), Delete Wallet (--rose). Reveal step: heading, "Keep It Private" warning, Cancel (outlined) and Reveal; at large text they stack with Reveal first.

### Apps: `WalletAppsScreen.kt:32`
Refusal banner when set; rows of logo, name, state, Install or Uninstall. At large text the action moves under the state. Uninstall dialog (`:83`).

### Account Lists: `EthereumAccountsScreen.kt:68`, `BitcoinAccountsScreen.kt:80`, `SolanaAccountsScreen.kt:42`, `AlgorandAccountsScreen.kt:42`
App header (logo, wallet name, count); "Accounts" (select mode: "2 SELECTED", "Done"); Bitcoin filter chips; group headings; account rows (checkbox, avatar, name, label, network, script type, then the address in groups of 4 with copy). Pinned foot: refusal or single-key banner, add action, tip; in select mode the five actions in one sideways row. Options sheets: `WalletAppParts.kt:182` and `AccountOptionsSheet.kt:14`.

### Bulk Generate: `BulkGenerateScreen.kt:60`
Subtitle; Bitcoin adds the Mainnet and Testnet control, single-key warning and "Script Type" row; "Count" field with "accounts"; cap sentence; preview sentence; progress or failure banner; pinned capsule, disabled when it cannot run.

### Profiles and Names: `ProfileScreens.kt:53`, `:150`, `:244`, `WalletNameScreen.kt:67`
Top bar without back (as today); avatar and name; Name, Label, Group fields with counters; group chips; "Colour" swatches; "Icon" sections; reset actions; pinned "Save", or the keyboard while a field is focused. The focused field is scrolled into view. Batch rename: eyebrow, "Name It", line, field, helper and counter, keyboard.

### Activity and History: `ActivityScreen.kt:75`, `WalletHistoryScreen.kt:102`
"Reviews" eyebrow and four chips, or the wallet name heading; day eyebrows; rows of outcome mark, chain logo, title, wallet and time, amount (under the row at large text). Empty states as written. Record sheet (`:237`): outcome disc, word, time, then labelled blocks with hairlines, in today's order.

### Address Book: `AddressBookScreen.kt:37`, `AddressBookFormScreen.kt:55`, `AddressBookRoutes.kt:134`
List: over-cap line, "Saved Addresses", entries (name, network and label, full address, copy, chevron), pinned "Add by Scanning" (outlined) and "Add Address". Form: "Entry", address field (a saved address is read-only text in groups of 4), Network, four fields, "Delete Address" on edit, pinned "Save" or keyboard. Delete dialog. Scan: title, black viewport, banner, Cancel.

### Pair Wallet and Export: `PairWalletScreen.kt:403`, `PasswordStep.kt:41`, `AccountExportScreen.kt:61`
Step segments and "STEP N OF 4"; wallet rows; online-wallet rows; single-key warning; illustration (two phones, QR, scan corners in --spark), instruction, sentence, Wallet Entry panel, "Show Code"; code step (logo and sentence, QR panel, "Done"); app-missing banner and "Open Apps"; "Loading Wallets" dots. Password step: "Password", prompt, boxed field with dots above the keyboard. Export: logo and "Public — safe to share", counter, Code and Text chips, QR with address and derivation path, or labelled fields; pinned tonal "Done" or "Next".

## 7. Platform Mapping (Android, Compose)

| item | mapping |
|---|---|
| colours | `ClearAirPaperPalette` and `ClearAirInkPalette` by system dark theme; no theme setting |
| type | foundation roles in `LumenType.kt` scale; sp follows the system font scale |
| large text | switch layouts at fontScale 1.5 (`LocalDensity.current.fontScale`) |
| sheets and dialogs | `ModalBottomSheet` and `AlertDialog` with containerColor --sheet |
| icons | outline Material icons; chain logos from `shared/src/main/res/drawable`; profile glyphs from `ProfileIcons.kt` |
| system bars | edge to edge, `WindowInsets.safeDrawing` as today |
| screenshots | FLAG_SECURE unchanged |

## 8. Motion

| motion | rule |
|---|---|
| sheet and dialog | Compose defaults, unchanged |
| toast | unchanged, 2400 ms |
| dot progress and QR frames | unchanged |
| chips, segmented, selection | colour change only, no new animation |
| reduced motion | nothing new to reduce |

## 9. Accessibility

| check | rule |
|---|---|
| touch targets | at least 48 dp; chips and swatches keep a 48 dp target around a smaller pill |
| contrast | foundation pairs (section 1); state is never colour alone: outcome marks have different shapes, selected swatch has a ring |
| TalkBack | content descriptions unchanged (Lock the vault, Wallet options, Copy Address, colour and icon names, chart summary) |
| large text | titles wrap; lists scroll; footers stay; dialog body scrolls above its buttons |

## 10. Rule Conflicts Resolved

| conflict | resolution |
|---|---|
| the brief gives address 14/20; the foundation and `AddressText.kt:55` give 13.5/20 | 13.5/20 (code and approved foundation) |
| Clear Air proposals add a four-tab bar and delete chart and collage | app wins: today's dock, chart and collage |
| groups-of-4 address rule against the ungrouped read-only address in the edit form | grouped (look only) |
| title case against all capitals | display headings (Password, Name It) are title case. Section headings and field labels are the eyebrow role of §2 and §4: written in title case, drawn all capitals, as the foundation draws them. The wallet name on History and "STEP N OF 4" keep the code's capitals. |
| test fixtures filled Review Record fields that production never writes (function, recipient, amount, fee on EVM; `AppReviewRecord.kt:100-103`) | frames and befores follow production: a history row reads "Request" (messages too, `WalletHistoryScreen.kt:185`), "Bitcoin Transaction" or the refusal reason; "Message" is the sheet's Kind and the Home summary line; an amount on Bitcoin records only; the sheet lists the review rows under "Details" |
| two strings for an unreadable app | both are production: "Bitcoin App could not be read" on the Wallets list (`WalletCards.kt:196`), "Could not be read" on the wallet page (`AppUnreadableScreen.kt:45`) |
| two spellings of a script type | both are production: "Nested SegWit BIP49" on the account list (`BitcoinAccountsScreen.kt:52-63`), "Nested Segwit" without BIP on Bulk Generate (`BulkGenerateScreen.kt:242`) |
| "no cards" against the pairing art cards | rows (approved) |

## What Changes

- Island cards become hairline rows on the page colour on every screen of the area.
- Primary actions are ink capsules: Scan to Sign, Show Code, Done on the code step, Reveal, Generate.
- Chart, legend and collage lose their cards; geometry and colours are unchanged.
- Pairing step 1 shows wallet rows instead of art cards.
- A saved address in the edit form is grouped in 4s; the address field wraps instead of cutting off.
- Display headings read in title case; the focused password field is boxed.
- At 200% text: top bar titles wrap, actions move under their rows, stacked buttons, chips scroll sideways, amounts move under the row.

## Ideas Not Adopted

- Four-tab bar and a reordered Home (behaviour).
- Removing the chart and the logo collage (they are reached in the app today).
- A logo in the middle of the pairing QR (the Lensly pairing code has none).
- New wording anywhere. Decision (2026-12-11): the Account Names heading and the reveal warning stay as today.

## Shared with Lumio, and Distinct

| topic | shared with Lumio | distinct in Lensly |
|---|---|---|
| look | warm paper and ink, hairline rows, capsules, Archivo and JetBrains Mono | no cards, no theme setting, follows the phone |
| addresses | "0x" and groups of 4, mono 13.5/20, same size as Lumio | none |
| logos | real chain logos from the shipped set | no network calls |
| navigation | back and title bar | lock button on every screen, four-item dock, in-app keyboard |
| signing | warnings in the same tones | offline: scan and show codes only |

No Lumio file changes.

## Design Review

Checked: `tools/spec_check.py` compares the tables above with the rendered frames and with `ClearAirColors.kt`, every key with today's keyboard code, requires the named state in view, a status bar on every frame, no sideways overflow, and every string of today's screen in the proposed one.

Known gaps:
- Not drawn: pressed, focused-button and key-preview states; the dot progress and QR animation frames; the camera picture.
- Not tested: TalkBack, right-to-left, a real phone.
- The chart bars, collage and QR codes are cut from today's renders (same art), not redrawn.
- The delete-wallet confirmation (`ShredRoutes.kt:145`) is not in this area's rows and is not drawn here.
- "Could not be read" wallet and App pages (`AppUnreadableScreen.kt:80`) belong to the gate area and are not drawn here.
- The over-cap Address Book frame shows the first eight of 502 entries and has no scrolled-to-end frame.
- Foundation gaps listed in section 4 need a single source for the shared version across the four area folders.
- At 200% text the select-mode action row and the filter chips scroll sideways, so "Rename", "Style" and "Reset Name" start off screen, as today. Wrapping the row would change the layout and is not drawn.
- At 200% text "Scan to Sign" scrolls with Home's content, as today and as the approved foundation draws it.

## States

| state | audit row | screen | what it shows |
|---|---|---|---|

## Icons and logos
- Avatars, icon tiles, logo discs, the Home logo collage and the export QR centre mark are drawn from the app's vectors, never cut from a screenshot. tools/centre_check.py (run by spec_check.py) fails on a cut or an off-centre glyph.
- Known app behaviour, not changed: Coffee, Bed, Gift and Bicycle sit off centre in their own 24 dp box (ProfileIcons.kt:378, 408, 462, 496); see before/pstyle-d.png. The mockups draw the app's vectors.
