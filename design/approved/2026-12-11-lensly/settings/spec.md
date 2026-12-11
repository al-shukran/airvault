# Lensly Design, Settings and Secrets (SET-1 to SET-19), 2026-12-11

Status: mock for approval. No app code changed. Look: the approved foundation (`../2026-12-11-lensly-foundation/spec.md`); this file lists only what these screens use and what they add. Content: today's app, origin/master fe7e4f7dd.

## 1. Render basis

- Before: Roborazzi renders of the app composables with the screenshot test fixtures. A 40 dp status bar is added above both sides.
- Frames: `d` 411.43 x 914.29 dp at density 1.75 (day), `n` same (night), `s` 360 x 800 dp at density 2.0 and font scale 2.0 (day), `sn` same (night). All PNGs are 720 x 1670 px or 720 x 1680 px.
- File names: `<state>-<variant>[-<position>].png` in `before-framed/` and `png/` (with the live `.html` beside each after).

## 2. Decision (2026-12-11)

Erase, Delete Wallet and Remove Duress use the foundation's red button, `kit_destructive` (`PillButton(style = Destructive)`): rose fill, sheet-colour text. Contrast of the label: 6.43:1 light, 7.37:1 dark.

## 3. Colour tokens

From the foundation, unchanged. Compared with the CSS variables of the rendered frames.

| token | light | dark |
|---|---|---|
| bg | #FBF6EC | #151317 |
| sheet | #FFFDF8 | #1F1C22 |
| raised | #F2ECE0 | #2A262E |
| line | #E6DDCC | #36313B |
| ink | #2B2530 | #F5EFE4 |
| ink2 | #665E6B | #ABA3AE |
| ink3 | #706973 | #938B96 |
| pri | #2B2530 | #FBF6EC |
| onpri | #FBF6EC | #2B2530 |
| spark | #F2A14A | #F2A14A |
| sparkt | #94500C | #F2A14A |
| rose | #B3261E | #FF8A80 |
| gain | #166B35 | #4CC07A |

## 4. Text roles used

Size and line height in sp at font scale 1.0. Fonts: Archivo (shipped variable font), JetBrains Mono (JBM).

| role | font | weight | width | size | line | used for |
|---|---|---|---|---|---|---|
| titleXL | Archivo | 700 | 114 | 26 | 30 | step headline, big values |
| titleL | Archivo | 700 | 114 | 20 | 25 | step headline at large text |
| topBar | Archivo | 700 | 114 | 18 | 21 | header title, dialog title |
| rowTitle | Archivo | 600 | 114 | 15 | 20 | row title, warning title |
| body | Archivo | 400 | 92 | 15 | 22 | warning text, search text |
| small | Archivo | 400 | 92 | 13 | 18 | row description, intro text |
| caption | Archivo | 400 | 92 | 12.5 | 17 | licence text, chain id, field error |
| rowValue | JBM | 500 | 100 | 14 | 20 | numbers in fields, selector, key groups |
| address | JBM | 400 | 100 | 13.5 | 20 | full addresses, "0x" and groups of 4 |
| label | Archivo | 600 | 92 | 13 | 18 | chips, status line |
| eyebrow | Archivo | 600 | 92 | 11 | 14 | section labels, "Step 1 of 2" (caps, 0.09 em) |

## 5. Spacing and shapes

Gutter 20 dp. Steps 4, 8, 12, 16, 24 dp. Status bar 40, header 52, back and lock targets 48 x 48. Settings row: min 62 dp, padding 10 x 20, 1 dp hairline inset 20. Radio row: padding 12 x 20, ring 20 dp, dot 10 dp. Number field and password field: min 56 dp, radius 16, 2 dp border, padding 8 x 16. Notes: radius 16. Capsules: min 52 dp, fully round. Keys: radius 10. Step bars: 3 dp high, 4 dp apart. Dialog: radius 24.

## 6. Components

| component | today (file, signature) | change |
|---|---|---|
| Screen and header | `LenslyScreen(title, onBack, scrollable, bottomAction, content)`, `DetailTopBar(title, onBack, ...)` | title wraps, never ellipsizes |
| Section label | `SettingsIsland(title, content)`, `WalletEyebrow(text)` | island card removed; label then full-width rows |
| Row | `SettingsRow(title, description, onClick, loading, preview, enabled, destructive, modifier, divided)` | hairline rows; at large text the logo preview moves under the description |
| Radio row | `RadioRow(title, description, selected, onSelect, modifier, enabled, divided)` | ink radio at the end (foundation gap) |
| Number field | `NumberField(title, text, onText, suffix, modifier, enabled, error)` | 2 dp field shape (foundation gap) |
| Step header | `StepHeader(step, count)`, `StepSegments(count, filled)` | ink and line colours; 3 bars on Show Secret (foundation gap) |
| Password step | `PasswordStep(busy, length, onKey, onBackspace, onSubmit, onBack, modifier, title, prompt, stepCount, step, warning)` | large text: text scrolls, field, status and keyboard stay |
| Change password | `ChangePasswordScreen(state, onKey, onBackspace, onSubmit, onBack, onDone, modifier, copy)` | same layout rule; remove the fixed `STATUS_HEIGHT` 88 dp clip and the fixed `HEADLINE_HEIGHT` 136 dp box at large text |
| Password field | `PasswordField(length, modifier, onClick)` | field shape; dots past the last slot stay undrawn |
| Note | `InlineBanner(message, tone, modifier, title)` | foundation tinted note |
| Hint chip | `PillChip(text)` | foundation chip |
| Progress | `DotProgress`, `LoadingState(modifier, label)` | spark dots |
| Buttons | `WalletPill(text, onClick, modifier, style, size, enabled)`, `PillButton` | ink capsules; Destructive variant (`kit_destructive`) |
| Dialog | Material 3 `AlertDialog` | `kit_dialog`: sheet colour, radius 24 |
| Search field | Material 3 text field | field shape (foundation gap) |
| Segmented filter | `FilterChip` row | foundation segmented control |
| Chip, outlined | `WalletWarningChip(text)` | `sparkt` outline, "Never Photograph" |
| Keyboard | `SecureKeyboard(onKey, onBackspace, onDone, enabled)` | colour only: keys, sizes, labels, positions unchanged |

## 7. Screens, top to bottom

Every screen: status bar, header (back arrow, title, lock), then the content below. "Pinned" means outside the scroll area. Texts are the app's strings and are not repeated here.

### SET-1 Settings: `app/src/main/java/app/lensly/ui/settings/SettingsScreen.kt:73`
Sections in order: Entry, Bulk Generation, Dice and Coin Entry, Bitcoin, Lockout, Catalog, Address Book, Whitelist, Wipe, About. Section label: eyebrow, 20 above, 8 below, gutter 20. Rows: title, description 2 below, preview, arrow in ink3, 12 apart. Loading: seven spark dots replace the arrow; Bulk Cap and Unknown Contract Calls are at 40% opacity. Unverified update adds the "Installed Update" row without an arrow. Dialogs (Bulk Cap, Unknown Contract Calls): `kit_dialog`, black 45% scrim, 24 margin; options 48 high, radio first; "Cancel" text button at the end. Frames show the default Bulk Cap (50) and the build's version, "1.3.0 (5023)" (commit count of fe7e4f7dd).

### SET-2 Change Application Password and SET-3 Duress Password: `shared/src/main/java/app/lensly/ui/settings/ChangePasswordScreen.kt:99`
Eyebrow "Step n of 3" at 8; headline 12 below; hint chip 16 below; on SET-3 the spark note with the duress warning 16 below the chip (above the chip at large text). Field centred in the free space; status line 8 below it (88 dp reserved at normal text, none at large text): dots and label, or rose note. Keyboard pinned. At large text the top block scrolls and the field, status and keyboard are pinned. SET-3 large text opens with the warning at the top of the scroll area. Done step: eyebrow "Complete", 48 dp gain check 20 below, "Changed" 12 below, body 16 below, "Done" pinned.

### SET-4 Remove Duress: `app/src/main/java/app/lensly/ui/navigation/ShredRoutes.kt:79`
Step 1 of 2 is the password step of SET-18. Step 2 of 2 is the warning step of SET-16 with the action "Remove".

### SET-5 Wrong Password Lockout: `app/src/main/java/app/lensly/ui/settings/FailureCapScreen.kt:83`
Drawn by the foundation; added states only: changed values (wait bars, top aligned, bar height 6 + 50 x wait / longest, spark for the longest), loading (dash values, sliders at 40%), password step busy and "3 tries left".

### SET-6 Hide Delay: `app/src/main/java/app/lensly/ui/settings/HideDelayScreen.kt:20`
Intro at 8; eyebrow "Range"; two number fields (title, field 8 below, suffix "ms" at the end), 12 x 20 padding, hairline between. Error: rose border and caption 4 below. Loading: empty fields with line-colour border.

### SET-7 Hidden Entry Gesture: `shared/src/main/java/app/lensly/ui/settings/EntryGestureScreen.kt:53`
Intro at 12; eyebrow "Choose One"; four blocks: demo drawing (unchanged app animation, 240 dp wide at most; finger and ripple colour follows `primary`, so ink), caption 8 below, then icon, title, description, "Current" tag. The current block has a 2 dp ink border, radius 16, inset 12; the others a top hairline.

### SET-8 Gesture change flow: `app/src/main/java/app/lensly/ui/navigation/EntryGestureRoutes.kt:50`
Password step (SET-18 layout, 2 steps), then Practice: step header, headline, instruction 8 below; the camera practice pad below keeps every control at today's position.

### SET-9 Proxy Policy: `app/src/main/java/app/lensly/ui/settings/ProxyPolicyScreen.kt:58`
Step header, "Proxies", intro 8 below, eyebrow "Policy", three radio rows, "Continue" pinned (disabled until the choice differs). Then the password step.

### SET-10 Bitcoin Policy: `app/src/main/java/app/lensly/ui/settings/BitcoinPolicyScreen.kt:18`
Eyebrow "Input Amounts", three radio rows; eyebrow "Signing Source", two radio rows. Loading: all at 40%.

### SET-11 Fee Warnings: `app/src/main/java/app/lensly/ui/settings/FeeWarningScreen.kt:23`
Intro at 8; eyebrow "Limits"; number field "Fee Rate Above"; hairline; "Fee Share Above", value in titleXL JBM, slider (today's range 1 to 100; no stop dots at 100 stops).

### SET-12 Networks: `app/src/main/java/app/lensly/ui/settings/NetworksScreen.kt:74`
Intro at 12; segmented All, Mainnets, Testnets 16 below; both pinned at normal text, scrolled at large text. Eyebrow "Networks"; rows: 40 dp logo, name, "Chain ID n · SYM", Testnet tag (radius 6, sparkt), arrow; hairline inset 72. Expanded row: Fee Model and Supported Tokens indented to 72.

### SET-13 Tokens: `app/src/main/java/app/lensly/ui/settings/TokensScreen.kt:57`
Intro, chain chips (`kit_chips`: 36 pill in a 48 target, logo 20; selected has pri fill), eyebrow "Tokens", chain head (logo, name, count), token rows: 40 dp logo, symbol, name, decimals, full address with copy.

### SET-14 Approved Contracts: `app/src/main/java/app/lensly/ui/settings/ApprovedContractsScreen.kt:56`
Intro, search field 16 below, eyebrow "Approved Calls", chain head with "Chain 1" tag, one block per call: short address and copy, signature, Contract, Selector, Approved Meaning, Approved Implementation (proxy only), each with an eyebrow 12 above. "Update Catalog" at the end. Empty: headline "No Approved Contracts", text, "Update Catalog".

### SET-15 Third-Party Licences: `shared/src/main/java/app/lensly/ui/settings/ThirdPartyLicencesScreen.kt:68`
Headings in rowTitle 24 above, paragraphs in caption 12 above, gutter 20. Loading: seven spark dots.

### SET-16 Erase Lensly, SET-17 Delete Wallet warning: `app/src/main/java/app/lensly/ui/navigation/ShredRoutes.kt:56` and `:32`
Step header 2 of 2, "Warning", rose note (title, text) 16 below; footer pinned: "Cancel" tonal and the action capsule, equal width, 12 apart, both wrap. While erasing both are at 40%.

### SET-18 Shred screen password step: `app/src/main/java/app/lensly/ui/wallet/ShredScreen.kt:34`
Step header 1 of 2, "Password", prompt 8 below, field centred in the free space, status 8 below, keyboard pinned.

### SET-19 Show Recovery Words: `app/src/main/java/app/lensly/ui/wallet/ShowSecretScreen.kt:52`
Password step (3 steps); warning step (spark note, "Show" pinned); words: countdown and "Hide" (outlined pill 40 high, as `WalletPillSize.Compact`, in a 48 touch target; countdown in sparkt at 10 s or less), eyebrow "Recovery Phrase. Word n of 24", 24 progress marks, the word centred in JBM 500, size min(64 x font scale, (width - 40) / (letters x 0.6)), lowercase (foundation D4), "Never Photograph" chip, "Previous" and "Next" or "Done" pinned. Passphrase adds the segmented Words, Passphrase. Single key: groups of 4 in a raised box, 4 per line, 2 at large text.

## 8. What changes, and what does not

Changes: colours, type, radii; cards to hairline rows; headline case; filter chips to segmented control; large-text scrolling; recovery word case and size. Unchanged: every string, order, step, default, limit, timeout, navigation, keyboard layout.

## 9. Platform mapping (Compose)

Colours go through `MaterialTheme.colorScheme` and `LocalLumenPalette`: bg = background and surface, sheet = surfaceContainerLow, raised = surfaceContainerHighest, line = outlineVariant, ink = onSurface, ink2 = onSurfaceVariant, pri = primary, rose = error, gain = positive. Text goes through `MaterialTheme.typography` roles of the foundation. Insets: `systemBarsPadding` as `LenslyScreen` does today; the keyboard stays above the navigation bar. RTL: rows mirror through start and end; arrows use the auto-mirrored icon; addresses, words and keys stay left to right.

## 10. Accessibility and motion

- Touch targets: 48 dp or more for back, lock, copy, Hide, options; rows 62 dp or more.
- TalkBack: unchanged semantics. Step bars keep "n of m"; the password field keeps "n characters entered".
- Colour is never the only signal: warnings keep an icon and a title; the destructive button keeps its verb.
- Large text: content scrolls, controls stay, warning first (foundation D3).
- Motion: no new motion. The gesture demos and progress dots keep today's animation and stop with the system reduced-motion setting as they do today.

## 11. Measures checked against the renders

| frame | element | property | value |
|---|---|---|---|
| set1-d | statusbar | h | 40 |
| set1-d | topbar | h | 52 |
| set1-d | back | h | 48 |
| set1-d | back | w | 48 |
| set1-d | lock | h | 48 |
| set1-d | lock | w | 48 |
| set1-d | row-title | fs | 15 |
| set1-d | row-title | lh | 20 |
| set1-d | row-title | x | 20 |
| set1-d | row-desc | fs | 13 |
| set1-d | row-desc | lh | 18 |
| set1-s | row-title | fs | 30 |
| set2cur-d | eyebrow | fs | 11 |
| set2cur-d | eyebrow | gap:topbar | 8 |
| set2cur-d | title | fs | 26 |
| set2cur-d | title | lh | 30 |
| set2cur-d | title | gap:eyebrow | 12 |
| set2cur-d | chip | gap:title | 16 |
| set2cur-d | chip | h | 32 |
| set2cur-d | field | h | 56 |
| set2cur-d | field | radius | 16 |
| set2cur-d | field | x | 20 |
| set2cur-d | statusline | gap:field | 8 |
| set2cur-d | statusline | h | 88 |
| set2cur-d | key | radius | 10 |
| set3cur-d | warning | gap:chip | 16 |
| set3cur-d | warning | radius | 16 |
| set6-d | numfield | h | 56 |
| set6-d | numfield | radius | 16 |
| set9-d | radio | h | 20 |
| set9-d | radio | w | 20 |
| set9-d | continue | h | 52 |
| set10-d | radiorow | x | 0 |
| set12-d | netrow | h | 62 |
| set12-d | testnet | radius | 6 |
| set16conf-d | cancel | h | 52 |
| set16conf-d | action | h | 52 |
| set16conf-d | cancel | x | 20 |
| set16conf-d | action | radius | 999 |
| set16conf-d | stepbars | h | 3 |
| set1dbulk-d | dialog | radius | 24 |
| set1dbulk-d | option | h | 48 |
| set19words-d | hide | h | 40 |
| set19words-d | word | fs | 64 |
| set19warn-d | show | h | 52 |

## 12. Foundation gaps (built in `tools/gen_set.py`)

Dialog, filter chips and destructive button come from the foundation delta of 2026-12-11. Still local: radio row; number field; search field; step header with 3 steps; outlined chip and compact outline button; selectable block (gesture list); disabled slider.

## 13. Shared with Lumio, and distinct

| item | shared | distinct in Lensly |
|---|---|---|
| Palette, fonts, type scale, hairline rows, capsules | yes | |
| Secure keyboard, password steps, step bars | | yes, offline vault only |
| Action dock, prices, network state | | not in Lensly |

## 14. Ideas not adopted

Proposal rows, steps, warnings, defaults or limits that differ from the app; a shred progress screen with an overwrite counter (the app has none); a theme setting; a "Try It" link on the gesture list.

## 15. Rule conflicts resolved

- Address size: brief says 14/20, `AddressText.kt` and the project rules say 13.5/20. Code wins.
- "No clipped or wrapped text" against 200% text: header titles and button labels wrap; nothing is clipped sideways.
- "Mockups govern looks, never behaviour": today's large-text layout of the Set Duress Password screen hides keys; the new layout (D3, already approved) restores them. No step or logic changes.

## 16. Known gaps

- Gesture demos are drawn from `GestureDemo.kt` at one instant (1000 ms) of the loop, in the new theme colours; "today" may show another instant.
- Logos are the app's bundled vector drawables (`kit_vector`) with the `IconBackdrop.kt` disc rule; tokens with no logo show the app's "?" disc (the project rule asks for real logos).
- The settings fixture `settings_loaded` omits some values; both sides use the full default values.
- Nothing checked on a phone or emulator.
