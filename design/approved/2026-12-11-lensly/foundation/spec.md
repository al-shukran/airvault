# Lensly Design System, Foundation (2026-12-11)

Status: foundation awaiting approval; the decisions below are approved. Presentation only. No change to behaviour, strings (except the letter case listed in section 9), defaults, ranges, timeouts, navigation, warnings, refusals, haptics or keyboard layout.
Base: look of `design/system/2026-11-25-lensly-clear-air-part-1.html` and `part-2.html`. Today's facts: origin/master fe7e4f7dd.
Frames: `png/<state>-<variant>[-end].html` and `.png`. A frame whose named state is below the fold opens scrolled to it (SIGN-5 lookalike warning; the SIGN-3 saved-account question and Home wallet rows at large text); today's side is rendered at the same place. Variants: d = 411 dp wide, 1.75 px per dp, day; n = the same, night; s = 360 dp, font scale 2.0, 2 px per dp, day; sn = the same, night. App content is 914 dp high (411) or 800 dp (360); a 40 dp device status bar is drawn above it, on before and after alike. Goldens carry no inset.

| variant | width dp | content height dp | px per dp | font scale |
|---|---|---|---|---|
| d | 411.43 | 914.29 | 1.75 | 1 |
| n | 411.43 | 914.29 | 1.75 | 1 |
| s | 360 | 800 | 2 | 2 |
| sn | 360 | 800 | 2 | 2 |

Rounded in prose: 411 by 914 dp and 360 by 800 dp.

| rounded | dp |
|---|---|
| normal width | 411 |
| normal content height | 914 |
| gate top padding | 24 |

## Decisions
- Decision (2026-12-11): D1. The password screens (Create App Password, Unlock) take the new style, are always dark and show no logo.
- Decision (2026-12-11): D2. "Scan to Sign" is the ink primary capsule.
- Decision (2026-12-11): D3. At large text, content scrolls while the controls stay on screen; on Create App Password the screen-lock warning comes first.
- Decision (2026-12-11): D4. Recovery words show in lowercase.
- Decision (2026-12-11): D5. Erase, delete wallet and remove duress use a red destructive button.

## 1. Colour Tokens
Source: `shared/src/main/java/app/lensly/ui/theme/ClearAirColors.kt` (`ClearAirPaperPalette`, `ClearAirInkPalette`), values unchanged.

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

A note (warning or error) is filled with its tone at 16% over `--bg`. Identity colours keep today's meaning: green for an account of this vault, blue for an Address Book name, amber for a warning, rose for a refusal.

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

Every text pair is 4.5 or higher. `--spark` is never used for text on the light page; warning icons use `--sparkt`.

## 2. Type Roles
Fonts: Archivo variable (headings at width 114, body at width 92) and JetBrains Mono variable, both already in `shared/src/main/res/font`. Space Mono stays on the gate keyboard only (keyboards are colour only). Source: `ClearAirType.kt`.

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

## 3. Spacing, Shapes, Surfaces, Icons
- Page gutter 20 dp. Steps 4, 8, 12, 16, 24 dp (`ClearAirSpacing`). Touch targets at least 48 dp.
- Radii: capsule full; note, field and word block 16 dp; keys 10 dp (today's `KEY_CORNER`); testnet tag 6 dp (`ClearAirShapes`).
- Surfaces: one page colour. No cards on Home, review or settings: rows are separated by a 1 dp hairline (`--line`). Only notes, the field and keys are filled or outlined.
- Icons: 24 dp viewbox, 1.6 stroke, outline, round caps. Lock and back are outline versions of today's. Coin, token and chain logos are today's bundled drawables, unchanged.

## 4. Components
| component | code today | signature (unchanged) | change |
|---|---|---|---|
| Top bar | `DetailTopBar.kt:45`, `HomeTopBar.kt:36` | `DetailTopBar(...)`, `HomeTopBar(wordmark, onLock, debugNotice, mark)` | topBar role, page colour, outline icons, title wraps instead of ellipsis |
| Primary capsule | `PillButton.kt:27`, `HoldToSign.kt:98` | `PillButton(...)`, `HoldToSignButton(...)` | 52 dp minimum, `--pri`; disabled `--raised` with `--ink2` |
| Text action | `SettingsRows.kt:294` | `TextAction(...)` | 48 dp, rowTitle, `--ink` |
| List row | `SettingsRows.kt:186` | `ListRow(...)` | no card, hairline inset 68 dp, minimum 62 dp |
| Warning banner | `ReviewBlocks.kt:364` | `RiskBanner(items, modifier)` | 16% wash, radius 16 dp, padding 12 and 14 dp. With no item: a check icon and "No warnings" in `--gain`, no wash (`nowarnings()`) |
| Lookalike warning | `ReviewBlocks.kt:580` | `LookalikeWarning(saved)` | the same icon, sentence and saved address inside a warning wash |
| Error banner | `InlineBanner.kt:40` | `InlineBanner(...)` | rose wash |
| Address | `AddressText.kt:51` | `AddressText(address, ...)` | font and size unchanged. At font scale 1.5 and over the text takes the full width and the logo and copy button move under it (D3) |
| Password field | `PasswordField.kt:37` | `PasswordField(length, onClick)` | 56 dp box, 2 dp `--ink` border, radius 16 dp, in place of the underline |
| Status line | `PasswordField.kt:93` | `GateStatusLine(text, modifier, working, tone)` | label role, sentence case; `tone` stays |
| Keyboard | `SecureKeyboard.kt:135` | `SecureKeyboard(...)` | colours only: keys `--raised`, labels `--ink`, backspace `--spark` with #2B2530 glyph, done `--pri`. Layout, sizes (54 dp keys), gaps, corners, glyphs (18 dp), label text, case and text styles unchanged; the half-slot beside a and l stays touch area; disabled keys keep alpha 0.4 |
| Dock | `ActionDock.kt:59` | `ActionDock(...)` | same four items (Pair, Activity, Wallets, Settings), page colour, hairline above |

Icons and logos are the app's own vectors, centred as its composables centre them (wallet avatar: `ProfileAvatar`, glyph 0.55 of the disc; logo collage: `LogoCollageSection`), never cut from a screenshot; `tools/centring.py` checks this. States: pressed scales to 0.98 (`ClearAirMotion.PRESS_SCALE`), except Hold to Sign, which has no press scale (`HoldToSign.kt`); focused keeps Compose's focus indication; disabled capsule as above; busy gate shows today's progress dots in `--spark` and keeps today's dimmed, disabled keys.

Shared kit for the other areas (sheet, dialog, chips, text field, hold fill, checkbox, information note, scan and QR frame, destructive button): `delta-2026-12-11.md`.

Keyboards are colour only, with one exception: at large text the "123" label shrinks so it stays inside its key.

## 5. Motion
From `ClearAirMotion.kt`: press spring (damping 1.0, stiffness 1400); push 240 ms, easing 0.05, 0.7, 0.1, 1.0; reduced motion replaces a move with a 100 ms cross-fade. Hold to Sign keeps today's duration and fill (1200 ms, `HoldToSign.kt`). No new animation, no new haptic.

## 6. Platform Mapping (Android, Compose)
1. Add `LenslyClearTheme(forceDark: Boolean = false, content)` in `shared/.../ui/theme`: `MaterialTheme(colorScheme = ClearAirInkScheme or ClearAirPaperScheme, typography = LenslyClearTypography, shapes = ClearAirShapes)`, providing `LocalLumenPalette`, `LocalReducedMotion`, `LocalUppercaseLabels = false`, `LocalMonoFamily = LumenMonoFamily` and the system bar icon colour.
2. `VaultComposable.kt:27`: `LumenTheme` becomes `LenslyClearTheme`. `LumenTheme` and every Lumio file stay as they are.
3. Gate routes (`CREATE_PASSWORD`, `UNLOCK`): `LenslyClearTheme(forceDark = true)` (decision D1). The camera cover keeps `CoverTheme`. Around `SecureKeyboard` the gate keeps today's cover text styles: `CoverTheme`'s typography, `LocalMonoFamily = SpaceMonoFamily` and `LocalUppercaseLabels = true` (so the key reads "SPACE"). In the vault the keyboard keeps today's Lumen text styles; `LenslyClearTypography` must not reach its keys.
4. `LenslyClearTypography` maps the Material roles as in section 2; unlisted roles take the nearest listed style.
5. `LocalLumenPalette` values: accentInk and ring = ink; testnet and warning = sparkText; positive = gain; info = vaultBlue; chipEdge = ink3; glowCore and glowEdge = transparent.
6. Insets: `WindowInsets.safeDrawing` as today. Status and navigation bar icons follow the page colour.
7. RTL: Compose default mirroring; addresses, hashes and calldata stay left to right.

## 7. Accessibility and Usability
- Contrast as section 1. Colour is never the only cue: every warning, refusal and status keeps its icon and words.
- TalkBack labels, order, headings and custom actions are today's.
- Touch targets 48 dp or larger (keys keep today's size).
- Font scale 2.0 on 360 dp: no text is cut sideways; long content scrolls; the password field, status line, keyboard and bottom buttons stay on screen (decision D3). Recovery words take one column from scale 1.5.
- Frames scale text linearly, as the screenshot tests do. Android 14 and later scale large headings less.

## 8. Screens, Top to Bottom
Gaps are in dp at 411 dp. Section 10 lists the values the check reads from the renders.

### GATE-1 Create App Password: `CreatePasswordScreen.kt:74`
Golden: `create_password_screen`, `create_password_enter_too_short`, `create_password_mismatch`. Frames: g1, g1err, g1mis (confirm step: title "Confirm", chip "Re-enter to confirm", no warning). Theme: dark (D1).
1. Status bar. Top padding 24.
2. Eyebrow "Step 1 of 2" and two 24 by 4 bars.
3. Gap 12, titleXL "Set Password".
4. Gap 16, outline chip "12+ characters, hard to guess" (label).
5. Gap 16, body warning about the screen lock, `--ink2`.
6. Flexible space (minimum 16). Field 56.
7. Gap 12, status line: hint in `--ink2`, error in `--rose`.
8. Flexible space (minimum 12), keyboard.
At font scale 1.5 and over: items 2 to 5 scroll; field, status line and keyboard are pinned; the title takes the titleL role; the warning (item 5) comes above the chip (item 4) so it shows in full (decision D3).

### GATE-3 Unlock: `UnlockScreen.kt:47`
Goldens: `unlock_screen`, `unlock_unlocking`. Frames: g3, g3busy, g3warn ("3 tries left before this vault is erased", `--ink2`, as today). As GATE-1 with eyebrow "Application Password", title "Unlock", no chip and no warning. Wrong passwords still show no error text.

### HOME-1 Home: `WalletHomeScreen.kt:98`
Goldens: `home_two_wallets`, `home_five_wallets`, `home_no_wallets`. Frames: h1, h1five, h1empty, h1backup.
1. Status bar. Top bar: "LENSLY" (topBar), lock.
2. Gap 8, "Scan to Sign" capsule, 52, gutter 20 (`WalletHomeScreen.kt:220`).
2a. When a seed is not backed up: gap 16, warning wash with shield, "Back Up Your 24 Words", its sentence and an arrow (`HomeBackup.kt`).
3. Section header (eyebrow, minimum 48, padding 20 above and 4 below): "Signing Activity" with the 7 and 30 day segments.
4. Chart 116, dates, legend, Status and App segments (`HomeChart.kt`).
5. "Recent Activity" with "See All"; rows 62 with a 36 disc.
6. "Wallets" with "All Wallets"; rows 62 with the wallet's chosen colour and icon.
7. "Readiness"; rows 56: Networks, Tokens, Catalog, Lockout.
8. Logo collage (`HomeCollage.kt:117`, unchanged), caption.
9. Dock, pinned. Items 1 to 8 scroll.
Empty (`WalletHomeScreen.kt:261`): padding 24, titleXL "Create or Restore Your First Wallet", body, capsule "Create", text action "Restore", caption.

### SIGN-3 Transaction Review: `ReviewScreen.kt:53`, `ReviewBlocks.kt`
Goldens: `tx_review_native`, `tx_review_to_both`. Frames: s3, s3both.
1. Top bar "Native Transfer", lock.
2. Network row: chain logo 18, titleL name in `--sparkt`, testnet tag; caption chain ID.
3. Account and Wallet rows (hairline), "Address", signer address.
4. Gap 12, question sentence (titleL size, weight 400).
5. Gap 12, fee rows.
6. Gap 16, warning banner. The sample transfer raises no warning in production, so s3, s3both and s5 show the "No warnings" row; on s5 the lookalike warning is in the To block.
7. Gap 24, "Transaction"; From and To blocks, each padded 10 with a hairline; then Amount, Transaction Type, Nonce.
8. Pinned footer: hint "Scroll to the end to review everything" (until the end is read), "Hold to Sign" 52, "Reject" 48. The read-to-end gate is unchanged (`ReviewRead.kt`).

### SIGN-5 Lookalike Warning: `ReviewBlocks.kt:548` and `:580`
No golden exists. The before frame is a render of today's code on a scratch copy. Frame: s5. As SIGN-3; in the To block, in this order: address, "Not in address book", "First time. Check every group.", gap 8, warning wash with "Looks like Exchange deposit but differs" and the saved address with its copy button.

### SIGN-14 Refused: `SignRefusedScreen.kt:48`
Goldens: `sign_refused_unknown_request`, `sign_refused_proxy`. Frames: s14, s14proxy.
1. Top bar "Sign Request", lock.
2. Gap 20, titleXL "Refused" in `--rose`.
3. Gap 16, rose note with the reason (body).
4. Gap 12, next step. With call details: one block per row, eyebrow label, hairline.
5. Pinned capsule "Back to Wallet" (primary; tonal today).

### SET-5 Wrong Password Lockout: `FailureCapScreen.kt:83`
Goldens: `failure_cap_choose`, `failure_cap_password`. Frames: set5, set5pw.
1. Top bar with back; eyebrow "Step 1 of 2"; two 3 dp step bars.
2. Gap 16, intro; gap 8, first week line.
3. Gap 24, "Wait", "Longest Wait", value "1 min", "Default", slider with six stops (10 s, 30 s, 1 min, 5 min, 15 min, 1 h).
4. "Wait after Each Wrong Try", five bars: 14, 23, 40, 56, 56 high; the two at the cap in `--spark`.
5. Hairline, "Erase", "Erase After", "10 tries", "Default", slider with 18 stops (3 to 20), note.
6. Pinned "Continue", disabled until a choice changes.
Step 2 (set5pw): eyebrow, "Password", sentence, field, keyboard.

### ONB-8 Recovery Words: `MnemonicDisplayScreen.kt:36`
Golden: `mnemonic_display_screen`. Frame: onb8.
1. Top bar "Recovery Phrase", lock.
2. Eyebrow "24 words, in order"; gap 4, titleXL "Write Down".
3. Gap 16, warning banner "Never Photograph".
4. Gap 12, words in two columns (column gap 16), row by row, each row minimum 40 with a hairline: index (caption mono) and word (JetBrains Mono 500, 15 sp, lowercase, decision D4).
5. Pinned capsule "I Wrote It Down".

## 9. What Changes
- Copy: letter case only. Gate labels leave all capitals ("Step 1 of 2" and "Application Password" stay capitals as eyebrows; title, chip and status in sentence or title case, as the source strings are written). "Create or restore your first wallet" becomes "Create or Restore Your First Wallet"; "I wrote it down" becomes "I Wrote It Down"; "WRITE DOWN" becomes "Write Down"; words show lowercase (D4).
- Sizes: see section 2. Review question and network name 22 to 20 sp; row text 14 to 13 sp; Scan to Sign label 17 to 15.5 sp.
- Layout: cards removed; lookalike warning gains a wash; long wallet names wrap instead of ellipsis; large text changes in D3, including one change of order on Create App Password.
- Added: the network's logo on Transaction Review. `ReviewScreen.kt:64` already takes one and `SignWalletRoute.kt:147` passes none; the project rule asks for a logo for every chain.
- Section and field labels (Contract, Network, Calldata, From, To, Wait after Each Wrong Try) become capital eyebrows.
- Colour: the gate's backspace key changes from red to amber and its done key from white to cream; the lockout sliders change from amber to ink; "Restore" on the empty Home changes from bronze to ink; "Back to Wallet" on a refused request becomes the primary capsule; icons become outlines.
- Behaviour: none.

## 10. Measures Checked Against the Renders
| frame | element | property | value |
|---|---|---|---|
| s3-d | statusbar | h | 40 |
| s3-d | topbar | h | 52 |
| s3-d | lock | h | 48 |
| s3-d | lock | w | 48 |
| s3-d | hold | h | 52 |
| s3-d | hold | x | 20 |
| s3-d | reject | h | 48 |
| onb8-d | warning | radius | 16 |
| onb8-d | warning | pl | 14 |
| onb8-d | warning | pt | 12 |
| s3-d | address | fs | 13.5 |
| s3-d | address | lh | 20 |
| set5-d | back | h | 48 |
| h1-d | scan | h | 52 |
| h1-d | scan | x | 20 |
| h1-d | scan | gap:topbar | 8 |
| h1-d | activity | h | 62 |
| h1-d | wallet | h | 62 |
| h1-d | ready | h | 56 |
| h1-d | chart | h | 116 |
| g1-d | field | h | 56 |
| g1-d | field | radius | 16 |
| g1-d | title | gap:eyebrow | 12 |
| g1-d | chip | h | 32 |
| g1-d | key | h | 54.29 |
| g1-d | key | radius | 10 |
| s14-d | title | gap:topbar | 20 |
| s14-d | back-to-wallet | h | 52 |
| set5-d | slider-wait | h | 48 |
| onb8-d | word | h | 40 |
| g1-d | eyebrow | gap:statusbar | 24 |

## 11. Shared with Lumio, and Distinct
| item | shared | distinct in Lensly | reason |
|---|---|---|---|
| Palette, fonts, type scale | yes | | one family |
| Spacing, radii, capsule, hairline rows | yes | | one family |
| Address | grouping and 13.5/20 | | same value must read the same in both |
| Gate | | always dark, no logo | as today; nothing on it names the vault |
| Money | | no hero numeral, no price or portfolio | the vault holds keys, not market data |
| Keyboard | | in-app secure keyboard | no system IME |
| Signing | | Hold to Sign, read-to-end gate | only the vault signs |
| Navigation | | four-item dock: Pair, Activity, Wallets, Settings | today's structure |
| Testnet | amber | tag next to the network, no hatch band | today's element |

## 12. Ideas Not Adopted
Dropped from the proposal because each changes behaviour, content or copy: four-tab bar and Address Book tab; wallet picker in the Home top bar; "Ready to Sign" hero, AirVault mark and app list as Home; "Offline · Nothing leaves this device" line; "Welcome Back" and an Unlock button; both password fields on one screen, strength meter and field labels; "At least 10 characters"; close button on review; short question without the address; dimmed middle address groups; "I checked all ten groups" checkbox; lookalike comparison with highlighted groups, its explanation and its checkbox; "Keep Holding"; "Lensly Didn't Sign This", "Show the Raw Request" and "Back to Home"; wait choices as a radio list with 30 s and Never; hold-to-show words, five-step progress and three word columns; haptic changes; Save to Address Book after signing.

## 13. Rule Conflicts Resolved
1. The brief gives the Lensly address as 14/20; `AddressText.kt:55` and the project CLAUDE.md say 13.5/20. The code wins.
2. The proposal draws the gate following the phone theme; `Theme.kt` keeps the gate dark. Kept dark (D1).
3. Title case rule against today's all capitals and sentence case headings: title case for titles, headings and buttons.
4. "Draw the keyboard as today" against "no clipped text" at large font: keys unchanged, the content above them scrolls (D3).
