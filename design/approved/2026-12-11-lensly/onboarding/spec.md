# Lensly Cover, Gate and Onboarding

Area design on top of the approved foundation `../2026-12-11-lensly-foundation/spec.md`. Rendered from origin/master fe7e4f7dd. Looks only: no behaviour, default, step, refusal or keyboard change. Nothing in the repo changed.

Frames: `png/<state>-<variant>.png`, today `png/before-<state>-<variant>.png`. Variants: `d` day and `n` night at 411.43 x 914.29 dp (1.75 px/dp); `s` day and `sn` night at 360 x 800 dp, font scale 2.0 (2 px/dp). Every frame adds a 40 dp status bar above the app content. `-end` frames are scrolled to the end.

## Scope

| audit row | screen | drawn here |
|---|---|---|
| CAM-1 | - | not restyled: the camera cover keeps CoverTheme (foundation 6.3, proposal C1) |
| CAM-2 | - | not restyled (as CAM-1) |
| CAM-3 | - | not restyled (as CAM-1) |
| CAM-4 | - | not restyled (as CAM-1) |
| CAM-5 | - | not restyled (as CAM-1) |
| CAM-6 | - | grid not restyled (proposal C3). Its password gate (GalleryGate.kt:179) is the Unlock page, drawn under GATE-3 |
| CAM-7 | - | no visible screen |
| GATE-1 | Create App Password | create_password_enter_empty, create_password_enter_too_weak, create_password_confirm, create_password_creating |
| GATE-2 | Repeat Password | confirm_password, confirm_password_checking, confirm_password_warning |
| GATE-3 | Unlock | unlock_idle, unlock_biometric_off |
| GATE-4 | Unlock | unlock_refused |
| GATE-5 | - | no screen exists: after an erase the app shows the camera cover. Nothing added |
| GATE-6 | Not Available | unavailable_screen, unavailable_no_screen_lock, unavailable_wallet, unavailable_damaged |
| GATE-7 | Unreadable App | app_unreadable, wallet_detail_unreadable_app, wallets_unreadable_app |
| ONB-1 | Home Without Signatures or Wallets | home_first_run, home_no_wallets |
| ONB-2 | New Wallet | wallet_start_screen |
| ONB-3 | Seed Ceremony | ceremony_choice, ceremony_choice_expanded |
| ONB-4 | Dice and Coin Entry | dice_entry_empty, dice_entry_shuffling, dice_entry_below_minimum, dice_entry_minimum_reached, dice_entry_full_strength |
| ONB-5 | Dice and Coin Entry | coin_entry_empty, coin_entry_shuffling, coin_entry_minimum_reached |
| ONB-6 | Skip the Ceremony | skip_warning_screen |
| ONB-7 | Ceremony Result | ceremony_result |
| ONB-8 | - | drawn by the foundation (onb8); it has no other state |
| ONB-9 | Check Words | mnemonic_confirm_question, mnemonic_confirm_wrong_word |
| ONB-10 | Restore Wallet | restore_empty_screen, restore_suggestions_screen, restore_no_match_screen, restore_longest_words_screen, restore_complete_screen, restore_invalid_checksum_screen |
| ONB-11 | Passphrase | passphrase_ask_screen, passphrase_enter_screen, passphrase_empty_enter_screen, passphrase_mismatch_screen |
| ONB-12 | Passphrase | passphrase_ledger_warning_screen |
| ONB-13 | Passphrase Backup | passphrase_backup_screen |
| ONB-14 | Name Wallet | wallet_name_empty_screen, wallet_name_typed_screen, wallet_name_full_screen |
| ONB-15 | Private Key Entry | key_entry_empty, key_entry_typing, key_entry_refused |
| ONB-16 | Key Address | key_address |
| ONB-17 | Key Backup | key_backup_not_copied, key_backup_copied |
| ONB-18 | Registry Import | registry_import_idle, registry_import_checking, registry_import_installed, registry_import_refused, registry_import_refused_newer_lensly |

States already drawn by the foundation and not repeated: GATE-1 g1, g1err, g1mis; GATE-3 g3, g3busy, g3warn; ONB-1 h1empty (no wallets, day), h1backup.

## Decisions
- Decision (2026-12-11): New Wallet keeps one emphasised choice (Create) and two hairline rows.
- Decision (2026-12-11): the Not Available pages are dark, like the password pages. This matches today: all four routes sit outside the vault theme (HiddenArea.kt:147-160, WalletRoutes.kt:139).


## 1. Colour Tokens
Same as foundation section 1. No new colour.

| token | day | night |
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
| blue | #2A56A8 | #8DBBFF |
| rose | #B3261E | #FF8A80 |
| gain | #166B35 | #4CC07A |

## 2. Type Roles
Same as foundation section 2. Fonts: Archivo variable (H width 114, B width 92), JetBrains Mono variable (M). No new role.

| role | family | weight | size sp | line sp | tracking em |
|---|---|---|---|---|---|
| titleXL | H | 700 | 26 | 30 | -0.025 |
| titleL | H | 700 | 20 | 25 | -0.02 |
| topBar | H | 700 | 18 | 21 | -0.015 |
| rowTitle | H | 600 | 15 | 20 | 0 |
| button | H | 600 | 15.5 | 20 | 0 |
| body | B | 400 | 15 | 22 | 0 |
| small | B | 400 | 13 | 18 | 0 |
| caption | B | 400 | 12.5 | 17 | 0 |
| rowValue | M | 500 | 14 | 20 | -0.02 |
| address | M | 400 | 13.5 | 20 | 0 |
| label | B | 600 | 13 | 18 | 0 |
| eyebrow | B | 600 | 11 | 14 | 0.09 |

## 3. Spacing, Shapes, Surfaces
Foundation section 3. Gutter 20 dp. Radii: capsule full, note, field, panel and entry tile 16 dp, key 10 dp, checkbox 6 dp. Rows are separated by a 1 dp hairline (`line`), not cards. Panels (commitment, hashes, key hex, entry tiles) fill `raised`.

## 4. Components
| component | code today | signature (unchanged) | look |
|---|---|---|---|
| Top bar | `DetailTopBar.kt:45` | `DetailTopBar(title: String?, onBack: (() -> Unit)?, onOptions: (() -> Unit)? = null, optionsLabel: String = "Options", optionsIcon: ImageVector = Icons.Filled.MoreVert, titleModifier: Modifier = Modifier)` | foundation Top bar |
| Home top bar | `HomeTopBar.kt:36` | `HomeTopBar(wordmark: String, onLock: () -> Unit, debugNotice: String? = null, mark: (@Composable () -> Unit)? = null)` | foundation Top bar |
| Primary capsule | `PillButton.kt:27` | `PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, accent: Boolean = false, enabled: Boolean = true)` | foundation Primary capsule: ink fill, 52 dp minimum; disabled raised with ink2 |
| Warning and error note | `InlineBanner.kt:40` | `InlineBanner(message: String, tone: BannerTone, modifier: Modifier = Modifier, title: String? = null)` | foundation washes: spark for warnings, rose for errors; radius 16, padding 12 and 14 |
| Page headline (foundation gap) | `ScreenHeadline.kt:10` | `ScreenHeadline(text: String, modifier: Modifier = Modifier)` | titleXL in title case; no all capitals |
| Step segments (foundation gap) | `PasswordStep.kt:127` | `StepSegments(count: Int, filled: Int, modifier: Modifier = Modifier)` | 3 dp bars, 8 dp gaps (4 dp for 24 restore words), done ink, rest line |
| Wallet choice (foundation gap) | `WalletStartScreen.kt:86` | `ChoiceRow(title: String, description: String, onClick: () -> Unit, primary: Boolean = false)` | emphasised: pri fill, onpri text, radius 16; others hairline rows with arrow |
| Prefix field | `RestoreEntryScreen.kt:203` | `PrefixField(prefix: String, placeholder: String, invalid: Boolean, focused: Boolean, onFocus: () -> Unit)` | foundation text field (kit_textfield): 52 dp minimum, radius 16; 2 dp ink while typing, rose when no word matches; 1 dp line once complete |
| Suggestion row (foundation gap) | `RestoreEntryScreen.kt:234` | `SuggestionRow(suggestions: List<String>, onPick: (String) -> Unit)` | raised capsules; keeps its 56 dp slot when empty; two columns from font scale 1.5 |
| Word slot (foundation gap) | `RestoreEntryScreen.kt:263` | `WordSlot(index: Int, state: RestoreState, onEdit: (Int) -> Unit, reveal: BringIntoViewRequester, modifier: Modifier = Modifier)` | filled: raised capsule, number ink2, word lowercase rowValue; current: 2 dp ink border; empty: 1 dp line; one column from scale 1.5 |
| Name field | `WalletNameScreen.kt:163` | `NameField(name: String, placeholder: String?, full: Boolean, focused: Boolean, onFocus: () -> Unit)` | foundation text field (kit_textfield): 2 dp ink border, spark when the name is full |
| Password field | `PasswordField.kt:37` | `PasswordField(length: Int, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null)` | foundation text field, password variant (kit_textfield dots_n): 56 dp box, 2 dp ink border; no dot past the last slot |
| Status line | `PasswordField.kt:93` | `GateStatusLine(text: String?, modifier: Modifier = Modifier, working: Boolean = false, tone: Color = MaterialTheme.colorScheme.onSurfaceVariant)` | label role; busy shows progress dots in spark |
| Address | `AddressText.kt:51` | `AddressText(address: String, modifier: Modifier = Modifier, shown: String = groupAddress(address), style: TextStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalMonoFamily.current, fontSize = 13.5.sp, lineHeight = 20.sp), color: Color = MaterialTheme.colorScheme.onSurface, icon: Boolean = false, textAlign: TextAlign = TextAlign.Start, onClick: (() -> Unit)? = null)` | foundation: 13.5/20 mono, 0x, groups of 4 |
| Keyboard | `SecureKeyboard.kt:135` | `SecureKeyboard(onKey: (Char) -> Unit, onBackspace: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, doneHeld: Boolean = false) = KeyboardBody(onKey, onBackspace, onDone, modifier, enabled, doneHeld)` | colours only |
| Hex keyboard | `SecureKeyboard.kt:369` | `SecureHexKeyboard(onKey: (Char) -> Unit, onBackspace: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)` | colours only: keys raised, backspace spark, done pri; same key faces and touch areas |
| Dice and coin pad, last-five row, counters (foundation gap) | `DiceEntryScreen.kt:309` | `EntryPad(mode: EntropyMode, faces: List<Char>, hidden: Boolean, onTile: (Int) -> Unit)` | tiles raised, radius 16, same boxes as today; newest of last five 2 dp sparkt border; counters titleXL mono |
| Word grid | `MnemonicDisplayScreen.kt:70` | `WordGrid(words: List<String>)` | foundation onb8 |
| Check row | in PassphraseBackupScreen.kt, KeyBackupScreen.kt | inline Row with Checkbox, unchanged | foundation checkbox (kit_checkbox): 20 dp box, 5 dp corners, in a 48 dp row; on: pri fill, onpri check |
| Value panel (foundation gap) | in CeremonyChoice, CeremonyResult, KeyBackup | inline, unchanged | raised fill, radius 16, eyebrow label, rowValue groups that wrap whole |

States: pressed scales to 0.98 (ClearAirMotion.PRESS_SCALE); focus is Compose's; disabled capsule as above; disabled keys keep alpha 0.4.

## 5. Motion
Foundation section 5. No new animation or haptic. Dice and coin shuffle, progress dots and screen transitions keep today's timing; reduced motion as today.

## 6. Platform Mapping (Android, Compose)
Foundation section 6. In addition:
1. Password pages: `LenslyClearTheme(forceDark = true)`, also for UnlockScreen inside GalleryGate (HiddenBackdrop). Camera, gallery grid and their dialogs keep CoverTheme.
2. UnavailableScreen is dark on all four routes, as today.
3. Keyboards keep today's text styles (foundation 6.3).

## 7. Accessibility and Usability
Foundation section 7. In addition:
- TalkBack labels, order, headings and live regions of every screen are today's.
- At 360 dp and scale 2.0: the top bar title wraps (today it is cut); restore words take one column and suggestions two (today both are cut to "ABAN"); content scrolls, bottom buttons and keyboard stay on screen.
- Warnings and refusals keep icon and words; colour is never the only cue.

## 8. Screens, Top to Bottom
Day frame (`d`). All numbers in dp, measured from the render. `gap` is the space above the element (to the lowest element that ends above it). Repeated parts (keys, word slots, tiles) are listed once with a count.


### GATE-1 Create App Password: create_password_enter_empty
`shared/src/main/java/app/lensly/ui/gate/CreatePasswordScreen.kt:74`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 69.0 | 14 | 24 | STEP 1 OF 2 |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Set Password |
| chip | 1 | 20 | 136 | 191.3 | 32 | 16 | 12+ characters, hard to guess |
| warn | 1 | 20 | 184 | 371.4 | 44 | 16 | Removing the screen lock makes the vault unr |
| field | 1 | 20 | 392.4 | 371.4 | 56 | 164.4 |  |
| statusline | 1 | 20 | 460.4 | 371.4 | 18 | 12.0 |  |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 164.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 168.4 | 1 |

### GATE-1 Create App Password: create_password_enter_too_weak
`shared/src/main/java/app/lensly/ui/gate/CreatePasswordScreen.kt:74`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 69.0 | 14 | 24 | STEP 1 OF 2 |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Set Password |
| chip | 1 | 20 | 136 | 191.3 | 32 | 16 | 12+ characters, hard to guess |
| warn | 1 | 20 | 184 | 371.4 | 44 | 16 | Removing the screen lock makes the vault unr |
| field | 1 | 20 | 392.4 | 371.4 | 56 | 164.4 |  |
| statusline | 1 | 20 | 460.4 | 371.4 | 18 | 12.0 | Too easy to guess. Add variety. |
| status | 1 | 20 | 460.4 | 371.4 | 18 | 12.0 | Too easy to guess. Add variety. |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 164.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 168.4 | 1 |

### GATE-1 Create App Password: create_password_confirm
`shared/src/main/java/app/lensly/ui/gate/CreatePasswordScreen.kt:74`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 69.1 | 14 | 24 | STEP 2 OF 2 |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Confirm |
| chip | 1 | 20 | 136 | 132.9 | 32 | 16 | Re-enter to confirm |
| field | 1 | 20 | 362.4 | 371.4 | 56 | 194.4 |  |
| statusline | 1 | 20 | 430.4 | 371.4 | 18 | 12.0 |  |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 194.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 198.4 | 1 |

### GATE-1 Create App Password: create_password_creating
`shared/src/main/java/app/lensly/ui/gate/CreatePasswordScreen.kt:74`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 69.1 | 14 | 24 | STEP 2 OF 2 |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Confirm |
| chip | 1 | 20 | 136 | 132.9 | 32 | 16 | Re-enter to confirm |
| field | 1 | 20 | 362.4 | 371.4 | 56 | 194.4 |  |
| statusline | 1 | 20 | 430.4 | 371.4 | 18 | 12.0 | Creating Vault |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 194.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 198.4 | 1 |

### GATE-2 Repeat Password: confirm_password
`app/src/main/java/app/lensly/ui/flow/ConfirmPasswordScreen.kt:38`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Confirm |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Confirm |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| lead | 1 | 20 | 96 | 371.4 | 18 | 4 | Enter your Application Password to sign. |
| fieldblock | 1 | 20 | 333.4 | 371.4 | 56 | 219.4 |  |
| field | 1 | 20 | 333.4 | 371.4 | 56 | 219.4 |  |
| statusline | 1 | 20 | 401.4 | 371.4 | 18 | 12.0 |  |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 207.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 211.4 | 1 |

### GATE-2 Repeat Password: confirm_password_checking
`app/src/main/java/app/lensly/ui/flow/ConfirmPasswordScreen.kt:38`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Confirm |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Confirm |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| lead | 1 | 20 | 96 | 371.4 | 18 | 4 | Enter your Application Password to sign. |
| fieldblock | 1 | 20 | 333.4 | 371.4 | 56 | 219.4 |  |
| field | 1 | 20 | 333.4 | 371.4 | 56 | 219.4 |  |
| statusline | 1 | 20 | 401.4 | 371.4 | 18 | 12.0 | Checking |
| working | 1 | 20 | 401.4 | 371.4 | 18 | 12.0 | Checking |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 207.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 211.4 | 1 |

### GATE-2 Repeat Password: confirm_password_warning
`app/src/main/java/app/lensly/ui/flow/ConfirmPasswordScreen.kt:38`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Confirm |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Confirm |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| lead | 1 | 20 | 96 | 371.4 | 18 | 4 | Enter your Application Password to sign. |
| fieldblock | 1 | 20 | 333.4 | 371.4 | 56 | 219.4 |  |
| field | 1 | 20 | 333.4 | 371.4 | 56 | 219.4 |  |
| statusline | 1 | 20 | 401.4 | 371.4 | 18 | 12.0 | 3 tries left before this vault is erased |
| status | 1 | 20 | 401.4 | 371.4 | 18 | 12.0 | 3 tries left before this vault is erased |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 207.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 211.4 | 1 |

### GATE-3 Unlock: unlock_idle
`shared/src/main/java/app/lensly/ui/gate/UnlockScreen.kt:47`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 150.0 | 14 | 24 | APPLICATION PASSWORD |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Unlock |
| field | 1 | 20 | 338.4 | 371.4 | 56 | 218.4 |  |
| statusline | 1 | 20 | 406.4 | 371.4 | 18 | 12.0 |  |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 218.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 222.4 | 1 |

### GATE-3 Unlock: unlock_biometric_off
`shared/src/main/java/app/lensly/ui/gate/UnlockScreen.kt:47`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 150.0 | 14 | 24 | APPLICATION PASSWORD |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Unlock |
| field | 1 | 20 | 338.4 | 371.4 | 56 | 218.4 |  |
| statusline | 1 | 20 | 406.4 | 371.4 | 18 | 12.0 | Biometric unlock is off. Type your password. |
| status | 1 | 20 | 406.4 | 371.4 | 18 | 12.0 | Biometric unlock is off. Type your password. |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 218.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 222.4 | 1 |

### GATE-4 Unlock: unlock_refused
`shared/src/main/java/app/lensly/ui/gate/UnlockScreen.kt:47`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| eyebrow | 1 | 20 | 64 | 150.0 | 14 | 24 | APPLICATION PASSWORD |
| title | 1 | 20 | 90 | 371.4 | 30 | 12 | Unlock |
| field | 1 | 20 | 338.4 | 371.4 | 56 | 218.4 |  |
| statusline | 1 | 20 | 406.4 | 371.4 | 18 | 12.0 |  |
| keyboard | 1 | 0 | 642.9 | 411.4 | 311.4 | 218.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 646.9 | 34.3 | 54.3 | 222.4 | 1 |

### GATE-6 Not Available: unavailable_screen
`shared/src/main/java/app/lensly/ui/gate/UnavailableScreen.kt:27`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| title | 1 | 20 | 64 | 371.4 | 30 | 24 | Not Available |
| lead | 1 | 20 | 110 | 371.4 | 22 | 16 | Lensly cannot open on this device. |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 746.3 | Close |
| close | 1 | 20 | 886.3 | 371.4 | 52 | 754.3 | Close |

### GATE-6 Not Available: unavailable_no_screen_lock
`shared/src/main/java/app/lensly/ui/gate/UnavailableScreen.kt:27`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| title | 1 | 20 | 64 | 371.4 | 30 | 24 | Not Available |
| lead | 1 | 20 | 110 | 371.4 | 22 | 16 | Lensly cannot open on this device. |
| detail | 1 | 20 | 144 | 371.4 | 36 | 12 | Set a screen lock first. The vault is tied t |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 698.3 | Close |
| close | 1 | 20 | 886.3 | 371.4 | 52 | 706.3 | Close |

### GATE-6 Not Available: unavailable_wallet
`shared/src/main/java/app/lensly/ui/gate/UnavailableScreen.kt:27`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| title | 1 | 20 | 64 | 371.4 | 30 | 24 | Not Available |
| lead | 1 | 20 | 110 | 371.4 | 22 | 16 | This wallet could not be read. |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 746.3 | Close |
| close | 1 | 20 | 886.3 | 371.4 | 52 | 754.3 | Close |

### GATE-6 Not Available: unavailable_damaged
`shared/src/main/java/app/lensly/ui/gate/UnavailableScreen.kt:27`, always dark

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| title | 1 | 20 | 64 | 371.4 | 30 | 24 | Not Available |
| lead | 1 | 20 | 110 | 371.4 | 22 | 16 | Lensly cannot open on this device. |
| detail | 1 | 20 | 144 | 371.4 | 36 | 12 | The vault files are incomplete, so this devi |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 698.3 | Close |
| close | 1 | 20 | 886.3 | 371.4 | 52 | 706.3 | Close |

### GATE-7 Unreadable App: app_unreadable
`app/src/main/java/app/lensly/ui/home/AppUnreadableScreen.kt:80`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Bitcoin |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Bitcoin |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| note | 1 | 20 | 100 | 371.4 | 132 | 8 | This App Could Not Be Read Lensly could not  |
| note-title | 1 | 62 | 112 | 315.4 | 20 | 20 | This App Could Not Be Read |
| note-body | 1 | 62 | 140 | 315.4 | 54 | 8 | Lensly could not read what it stored for the |
| section | 1 | 20 | 256 | 371.4 | 20 | 24 | What You Can Do |
| footer | 1 | 0 | 830.3 | 411.4 | 124 | 554.3 | Set Up Bitcoin Again Delete Wallet |
| capsule | 1 | 20 | 838.3 | 371.4 | 52 | 562.3 | Set Up Bitcoin Again |
| textaction | 1 | 20 | 890.3 | 371.4 | 48 | 0.0 | Delete Wallet |

### GATE-7 Wallet With an Unreadable App: wallet_detail_unreadable_app
`app/src/main/java/app/lensly/ui/home/WalletDetailScreen.kt:89`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Wallet |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 255.4 | 21 | 15.5 | Wallet |
| lock | 1 | 309.4 | 42 | 48 | 48 | 2 |  |
| more | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| avatar | 1 | 20 | 125 | 56 | 56 | 33 |  |
| name | 1 | 88 | 140.5 | 122.4 | 25 | 48.5 | Seed wallet |
| section | 1 | 0 | 227 | 411.4 | 40 | 46 | Apps |
| app | 2 | 0 | 267 | 411.4 | 62 | 0 | Bitcoin Could not be read |
| manage | 1 | 0 | 391 | 411.4 | 56 | 0 | Manage Apps |

### GATE-7 Wallets With an Unreadable App: wallets_unreadable_app
`app/src/main/java/app/lensly/ui/home/WalletsScreen.kt:28`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Wallets |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Wallets |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| wallet | 5 | 0 | 92 | 411.4 | 70 | 0 | Seed wallet 3 accounts · master 1A2B3C4D Bit |
| avatar | 5 | 20 | 109 | 36 | 36 | 17 |  |
| textaction | 1 | 8 | 421 | 395.4 | 48 | 0 | Add Wallet |

### ONB-1 Home Without Signatures or Wallets: home_first_run
`app/src/main/java/app/lensly/ui/home/WalletHomeScreen.kt:98`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | LENSLY |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | LENSLY |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| scan | 1 | 20 | 100 | 371.4 | 52 | 8 | Scan to Sign |
| backup | 1 | 20 | 168 | 371.4 | 61 | 16 | Back Up Your 24 Words If this phone is lost, |
| section | 3 | 0 | 229 | 411.4 | 48 | 0 | SIGNING ACTIVITY |
| chart | 1 | 20 | 285 | 371.4 | 116 | 8 | No signatures yet — your activity chart appe |
| nothing | 1 | 0 | 449 | 411.4 | 38 | 0 | Nothing signed yet |
| wallets | 1 | 0 | 487 | 411.4 | 48 | 0 | WALLETS All Wallets |
| wallet | 1 | 0 | 535 | 411.4 | 62 | 0 | Seed wallet 3 accounts |
| avatar | 1 | 20 | 548 | 36 | 36 | 13 |  |
| wallet-title | 1 | 68 | 547.5 | 293.4 | 20 | 12.5 | Seed wallet |
| wallet-sub | 1 | 68 | 567.5 | 293.4 | 17 | 0.0 | 3 accounts |
| ready | 4 | 0 | 645 | 411.4 | 56 | 0 | Networks 12 |
| collage | 1 | 0 | 885 | 411.4 | 104 | 16 |  |
| logo | 46 | -5 | 885 | 40 | 40 | 16 |  |
| collage-caption | 1 | 0 | 993 | 411.4 | 37 | 4 | 12 networks · 48 tokens |
| dock | 1 | 0 | 890.3 | 411.4 | 64 | 21.3 | Pair Activity Wallets Settings |
| dock-item | 4 | 0 | 899.3 | 102.9 | 49 | 30.3 | Pair |

### ONB-1 Home Without Signatures or Wallets: home_no_wallets
`app/src/main/java/app/lensly/ui/home/WalletHomeScreen.kt:98`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | LENSLY |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | LENSLY |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| title | 1 | 20 | 116 | 371.4 | 60 | 24 | Create or Restore Your First Wallet |
| lead | 1 | 20 | 184 | 371.4 | 44 | 8 | Start with a new wallet of 24 words, or rest |
| capsule | 1 | 20 | 248 | 371.4 | 52 | 20 | Create |
| textaction | 1 | 20 | 300 | 371.4 | 48 | 0 | Restore |
| dock | 1 | 0 | 890.3 | 411.4 | 64 | 542.3 | Pair Activity Wallets Settings |
| dock-item | 4 | 0 | 899.3 | 102.9 | 49 | 551.3 | Pair |

### ONB-2 New Wallet: wallet_start_screen
`app/src/main/java/app/lensly/ui/wallet/WalletStartScreen.kt:39`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| title | 1 | 20 | 104 | 371.4 | 30 | 12 | New Wallet |
| choice-hero | 1 | 20 | 150 | 371.4 | 88 | 16 | Create Make a new 24-word recovery phrase on |
| choice | 2 | 20 | 238 | 371.4 | 63 | 0 | Restore Type the 24 words you already have. |
| footer | 1 | 0 | 913.3 | 411.4 | 41 | 549.3 | Nothing leaves this device. |
| foot | 1 | 20 | 921.3 | 371.4 | 17 | 557.3 | Nothing leaves this device. |

### ONB-3 Seed Ceremony: ceremony_choice
`app/src/main/java/app/lensly/ui/wallet/CeremonyChoiceScreen.kt:37`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Seed Ceremony |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Seed Ceremony |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| title | 1 | 20 | 104 | 371.4 | 30 | 12 | Mix in Yours |
| lead | 1 | 20 | 146 | 371.4 | 22 | 12 | The device has already committed to its rand |
| sub | 1 | 20 | 172 | 371.4 | 18 | 4 | Your rolls or flips are mixed in on top of i |
| commit | 1 | 20 | 206 | 371.4 | 62 | 16 | COMMITMENT. TAP TO EXPAND 9C1E 4B7A 2D8F 03E |
| commit-label | 1 | 34 | 218 | 343.4 | 14 | 28 | COMMITMENT. TAP TO EXPAND |
| commit-line | 1 | 34 | 236 | 343.4 | 20 | 4 | 9C1E 4B7A 2D8F 03E5… |
| footer | 1 | 0 | 796.3 | 411.4 | 158 | 528.3 | Roll Dice ABOUT 50 ROLLS Flip Coins 128 FLIP |
| mix | 2 | 20 | 804.3 | 179.7 | 52 | 536.3 | Roll Dice |
| mix-caption | 2 | 20 | 864.3 | 179.7 | 14 | 8.0 | ABOUT 50 ROLLS |
| skip | 1 | 20 | 886.3 | 371.4 | 52 | 8.0 | Skip |

### ONB-3 Seed Ceremony: ceremony_choice_expanded
`app/src/main/java/app/lensly/ui/wallet/CeremonyChoiceScreen.kt:37`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Seed Ceremony |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Seed Ceremony |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| title | 1 | 20 | 104 | 371.4 | 30 | 12 | Mix in Yours |
| lead | 1 | 20 | 146 | 371.4 | 22 | 12 | The device has already committed to its rand |
| sub | 1 | 20 | 172 | 371.4 | 18 | 4 | Your rolls or flips are mixed in on top of i |
| commit | 1 | 20 | 206 | 371.4 | 134 | 16 | COMMITMENT. TAP TO COLLAPSE 9C1E 4B7A 2D8F 0 |
| commit-label | 1 | 34 | 218 | 343.4 | 14 | 28 | COMMITMENT. TAP TO COLLAPSE |
| commit-line | 4 | 34 | 236 | 343.4 | 20 | 4 | 9C1E 4B7A 2D8F 03E5 |
| footer | 1 | 0 | 796.3 | 411.4 | 158 | 456.3 | Roll Dice ABOUT 50 ROLLS Flip Coins 128 FLIP |
| mix | 2 | 20 | 804.3 | 179.7 | 52 | 464.3 | Roll Dice |
| mix-caption | 2 | 20 | 864.3 | 179.7 | 14 | 8.0 | ABOUT 50 ROLLS |
| skip | 1 | 20 | 886.3 | 371.4 | 52 | 8.0 | Skip |

### ONB-4 Dice and Coin Entry: dice_entry_empty
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Roll the Dice |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Roll the Dice |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 38.8 | 14 | 8 | ROLLS |
| stat | 2 | 20 | 114 | 38.8 | 30 | 0 | 0 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 18 | 8 | Tap a face to start. |
| progress | 1 | 20 | 216 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 231 | 371.4 | 14 | 12 | AT LEAST 50 ROLLS |
| pad | 1 | 0 | 530.3 | 411.4 | 424 | 285.3 | 1 2 3 4 5 6 Undo Done |
| last | 5 | 16 | 530.3 | 69.5 | 72 | 285.3 |  |
| tile | 6 | 16 | 614.3 | 118.8 | 112 | 12.0 | 1 |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-4 Dice and Coin Entry: dice_entry_shuffling
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Roll the Dice |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Roll the Dice |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 38.8 | 14 | 8 | ROLLS |
| stat | 2 | 20 | 114 | 38.8 | 30 | 0 | 20 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 20 | 8 | 12345612345612345612 |
| progress | 1 | 20 | 218 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 233 | 371.4 | 14 | 12 | AT LEAST 50 ROLLS |
| pad | 1 | 0 | 530.3 | 411.4 | 424 | 283.3 | Shuffling… Shuffling… Shuffling… Shuffling…  |
| last | 5 | 16 | 530.3 | 69.5 | 72 | 283.3 |  |
| tile | 6 | 16 | 614.3 | 118.8 | 112 | 12.0 | Shuffling… |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-4 Dice and Coin Entry: dice_entry_below_minimum
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Roll the Dice |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Roll the Dice |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 38.8 | 14 | 8 | ROLLS |
| stat | 2 | 20 | 114 | 38.8 | 30 | 0 | 20 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 20 | 8 | 12345612345612345612 |
| progress | 1 | 20 | 218 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 233 | 371.4 | 14 | 12 | AT LEAST 50 ROLLS |
| pad | 1 | 0 | 530.3 | 411.4 | 424 | 283.3 | 1 2 3 4 5 6 Undo Done |
| last | 5 | 16 | 530.3 | 69.5 | 72 | 283.3 |  |
| tile | 6 | 16 | 614.3 | 118.8 | 112 | 12.0 | 1 |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-4 Dice and Coin Entry: dice_entry_minimum_reached
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Roll the Dice |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Roll the Dice |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 38.8 | 14 | 8 | ROLLS |
| stat | 2 | 20 | 114 | 38.8 | 30 | 0 | 60 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 20 | 8 | …56123456123456123456 |
| progress | 1 | 20 | 218 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 233 | 371.4 | 14 | 12 | MINIMUM REACHED · KEEP GOING FOR 256 BITS |
| pad | 1 | 0 | 530.3 | 411.4 | 424 | 283.3 | 1 2 3 4 5 6 Undo Done |
| last | 5 | 16 | 530.3 | 69.5 | 72 | 283.3 |  |
| tile | 6 | 16 | 614.3 | 118.8 | 112 | 12.0 | 1 |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-4 Dice and Coin Entry: dice_entry_full_strength
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Roll the Dice |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Roll the Dice |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 38.8 | 14 | 8 | ROLLS |
| stat | 2 | 20 | 114 | 38.8 | 30 | 0 | 99 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 20 | 8 | …23456123456123456123 |
| progress | 1 | 20 | 218 | 371.4 | 3 | 16 |  |
| chip | 1 | 20 | 233 | 88.6 | 24 | 12 | Full 256-bit |
| status | 1 | 116.6 | 238 | 200.2 | 14 | 17 | YOU MAY CONTINUE OR TAP DONE |
| pad | 1 | 0 | 530.3 | 411.4 | 424 | 273.3 | 1 2 3 4 5 6 Undo Done |
| last | 5 | 16 | 530.3 | 69.5 | 72 | 273.3 |  |
| tile | 6 | 16 | 614.3 | 118.8 | 112 | 12.0 | 1 |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-5 Dice and Coin Entry: coin_entry_empty
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Flip the Coins |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Flip the Coins |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 33.6 | 14 | 8 | FLIPS |
| stat | 2 | 20 | 114 | 33.6 | 30 | 0 | 0 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 18 | 8 | Tap a face to start. |
| progress | 1 | 20 | 216 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 231 | 371.4 | 14 | 12 | AT LEAST 128 FLIPS |
| pad | 1 | 0 | 626.3 | 411.4 | 328 | 381.3 | H Heads T Tails Undo Done |
| last | 5 | 16 | 626.3 | 69.5 | 72 | 381.3 |  |
| tile | 2 | 16 | 710.3 | 181.7 | 140 | 12.0 | H Heads |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-5 Dice and Coin Entry: coin_entry_shuffling
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Flip the Coins |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Flip the Coins |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 33.6 | 14 | 8 | FLIPS |
| stat | 2 | 20 | 114 | 33.6 | 30 | 0 | 40 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 20 | 8 | …HTHTHTHTHTHTHTHTHTHT |
| progress | 1 | 20 | 218 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 233 | 371.4 | 14 | 12 | AT LEAST 128 FLIPS |
| pad | 1 | 0 | 626.3 | 411.4 | 328 | 379.3 | T H T H T Shuffling… Shuffling… Undo Done |
| last | 5 | 16 | 626.3 | 69.5 | 72 | 379.3 | T |
| tile | 2 | 16 | 710.3 | 181.7 | 140 | 12.0 | Shuffling… |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-5 Dice and Coin Entry: coin_entry_minimum_reached
`app/src/main/java/app/lensly/ui/wallet/DiceEntryScreen.kt:108`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Flip the Coins |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Flip the Coins |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| stat-label | 2 | 20 | 100 | 44.9 | 14 | 8 | FLIPS |
| stat | 2 | 20 | 114 | 44.9 | 30 | 0 | 140 |
| eyebrow | 1 | 20 | 160 | 371.4 | 14 | 16 | RECENT |
| recent | 1 | 20 | 182 | 371.4 | 20 | 8 | …HTHTHTHTHTHTHTHTHTHT |
| progress | 1 | 20 | 218 | 371.4 | 3 | 16 |  |
| status | 1 | 20 | 233 | 371.4 | 14 | 12 | MINIMUM REACHED · KEEP GOING FOR 256 BITS |
| pad | 1 | 0 | 626.3 | 411.4 | 328 | 379.3 | T H T H T H Heads T Tails Undo Done |
| last | 5 | 16 | 626.3 | 69.5 | 72 | 379.3 | T |
| tile | 2 | 16 | 710.3 | 181.7 | 140 | 12.0 | H Heads |
| undo | 1 | 16 | 886.3 | 84 | 48 | 36.0 | Undo |
| done | 1 | 112 | 882.3 | 283.4 | 56 | 32.0 | Done |

### ONB-6 Skip the Ceremony: skip_warning_screen
`app/src/main/java/app/lensly/ui/wallet/SkipWarningScreen.kt:21`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Seed Ceremony |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Seed Ceremony |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | SKIP THE CEREMONY |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | No Mixing |
| lead | 1 | 20 | 164 | 371.4 | 22 | 12 | This wallet will trust only the device's ran |
| note | 1 | 20 | 202 | 371.4 | 84 | 16 | Device-Generated The wallet is labelled DEVI |
| note-title | 1 | 62 | 214 | 315.4 | 20 | 28 | Device-Generated |
| note-body | 1 | 62 | 238 | 315.4 | 36 | 4 | The wallet is labelled DEVICE-GENERATED. You |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 592.3 | Skip Anyway |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 600.3 | Skip Anyway |

### ONB-7 Ceremony Result: ceremony_result
`app/src/main/java/app/lensly/ui/wallet/CeremonyResultScreen.kt:25`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Ceremony Result |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Ceremony Result |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| title | 1 | 20 | 104 | 371.4 | 30 | 12 | Compare |
| lead | 1 | 20 | 146 | 371.4 | 44 | 12 | The first hash was fixed before your rolls.  |
| pre | 1 | 20 | 206 | 371.4 | 134 | 16 | PRE-COMMITMENT 9C1E 4B7A 2D8F 03E5 9C1E 4B7A |
| pre-label | 1 | 34 | 218 | 343.4 | 14 | 28 | PRE-COMMITMENT |
| pre-line | 4 | 34 | 236 | 343.4 | 20 | 4 | 9C1E 4B7A 2D8F 03E5 |
| mixed | 1 | 20 | 352 | 371.4 | 134 | 12 | MIXED VERIFICATION HASH E5D4 C3B2 A190 8F7E  |
| mixed-label | 1 | 34 | 364 | 343.4 | 14 | 24 | MIXED VERIFICATION HASH |
| mixed-line | 4 | 34 | 382 | 343.4 | 20 | 4 | E5D4 C3B2 A190 8F7E |
| checksum | 1 | 20 | 498 | 371.4 | 56 | 12 | CHECKSUM WORD river |
| eyebrow | 1 | 20 | 519 | 106.8 | 14 | 33 | CHECKSUM WORD |
| checksum-word | 1 | 333.4 | 513 | 58.0 | 26 | 27 | river |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 324.3 | I Compared Them |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 332.3 | I Compared Them |

### ONB-9 Check Words: mnemonic_confirm_question
`app/src/main/java/app/lensly/ui/wallet/MnemonicConfirmScreen.kt:28`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Check Words |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Check Words |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 100 | 371.4 | 14 | 8 | CHECK 2 OF 4 |
| steps | 1 | 20 | 122 | 371.4 | 3 | 8 |  |
| title | 1 | 20 | 145 | 371.4 | 30 | 20 | Word #7 |
| sub | 1 | 20 | 183 | 371.4 | 18 | 8 | Pick the word at this position. |
| word-choice | 4 | 20 | 225 | 371.4 | 52 | 24 | harbor |

### ONB-9 Check Words: mnemonic_confirm_wrong_word
`app/src/main/java/app/lensly/ui/wallet/MnemonicConfirmScreen.kt:28`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Check Words |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Check Words |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 100 | 371.4 | 14 | 8 | CHECK 1 OF 4 |
| steps | 1 | 20 | 122 | 371.4 | 3 | 8 |  |
| title | 1 | 20 | 145 | 371.4 | 30 | 20 | Word #3 |
| sub | 1 | 20 | 183 | 371.4 | 18 | 8 | Pick the word at this position. |
| error | 1 | 20 | 213 | 371.4 | 43 | 12 | Wrong word. The quiz starts again. |
| error-body | 1 | 62 | 225 | 315.4 | 18 | 24 | Wrong word. The quiz starts again. |
| word-choice | 4 | 20 | 280 | 371.4 | 52 | 24 | harbor |

### ONB-10 Restore Wallet: restore_empty_screen
`app/src/main/java/app/lensly/ui/wallet/RestoreEntryScreen.kt:77`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Restore Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Restore Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 96 | 371.4 | 14 | 4 | WORD 1 OF 24 |
| steps | 1 | 20 | 118 | 371.4 | 4 | 8 |  |
| fieldblock | 1 | 20 | 146 | 371.4 | 52 | 24 | Type word 1 |
| textfield | 1 | 20 | 146 | 371.4 | 52 | 24 | Type word 1 |
| textfield-value | 1 | 38 | 162 | 335.4 | 20 | 40 | Type word 1 |
| grid | 1 | 0 | 198 | 411.4 | 592 | 0 | 01 02 03 04 05 06 07 08 09 10 11 12 13 14 15 |
| slot | 24 | 20 | 210 | 181.7 | 40 | 12 | 01 |
| suggestion-slot | 1 | 0 | 570.9 | 411.4 | 56 | 32.9 |  |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 0.0 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 4.0 | 1 |

### ONB-10 Restore Wallet: restore_suggestions_screen
`app/src/main/java/app/lensly/ui/wallet/RestoreEntryScreen.kt:77`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Restore Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Restore Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 96 | 371.4 | 14 | 4 | WORD 6 OF 24 |
| steps | 1 | 20 | 118 | 371.4 | 4 | 8 |  |
| fieldblock | 1 | 20 | 146 | 371.4 | 52 | 24 | ab_ |
| textfield | 1 | 20 | 146 | 371.4 | 52 | 24 | ab_ |
| textfield-value | 1 | 38 | 162 | 335.4 | 20 | 40 | ab_ |
| help | 1 | 20 | 202 | 371.4 | 18 | 4 | Tap a suggestion, or press space |
| grid | 1 | 0 | 220 | 411.4 | 592 | 0 | 01 abandon 02 abandon 03 abandon 04 abandon  |
| slot | 24 | 20 | 232 | 181.7 | 40 | 12 | 01 abandon |
| suggestions | 1 | 0 | 570.9 | 411.4 | 56 | 10.9 | abandon ability able about |
| suggestion | 4 | 20 | 578.9 | 86.8 | 40 | 18.9 | abandon |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 0.0 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 4.0 | 1 |

### ONB-10 Restore Wallet: restore_no_match_screen
`app/src/main/java/app/lensly/ui/wallet/RestoreEntryScreen.kt:77`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Restore Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Restore Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 96 | 371.4 | 14 | 4 | WORD 6 OF 24 |
| steps | 1 | 20 | 118 | 371.4 | 4 | 8 |  |
| fieldblock | 1 | 20 | 146 | 371.4 | 52 | 24 | zq_ |
| textfield | 1 | 20 | 146 | 371.4 | 52 | 24 | zq_ |
| textfield-value | 1 | 38 | 162 | 335.4 | 20 | 40 | zq_ |
| help | 1 | 20 | 202 | 371.4 | 18 | 4 | No word starts with these letters |
| grid | 1 | 0 | 220 | 411.4 | 592 | 0 | 01 abandon 02 abandon 03 abandon 04 abandon  |
| slot | 24 | 20 | 232 | 181.7 | 40 | 12 | 01 abandon |
| suggestion-slot | 1 | 0 | 570.9 | 411.4 | 56 | 10.9 |  |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 0.0 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 4.0 | 1 |

### ONB-10 Restore Wallet: restore_longest_words_screen
`app/src/main/java/app/lensly/ui/wallet/RestoreEntryScreen.kt:77`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Restore Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Restore Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 96 | 371.4 | 14 | 4 | WORD 13 OF 24 |
| steps | 1 | 20 | 118 | 371.4 | 4 | 8 |  |
| fieldblock | 1 | 20 | 146 | 371.4 | 52 | 24 | Type word 13 |
| textfield | 1 | 20 | 146 | 371.4 | 52 | 24 | Type word 13 |
| textfield-value | 1 | 38 | 162 | 335.4 | 20 | 40 | Type word 13 |
| grid | 1 | 0 | 198 | 411.4 | 592 | 0 | 01 abandon 02 broccoli 03 champion 04 congre |
| slot | 24 | 20 | 210 | 181.7 | 40 | 12 | 01 abandon |
| suggestion-slot | 1 | 0 | 570.9 | 411.4 | 56 | 32.9 |  |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 0.0 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 4.0 | 1 |

### ONB-10 Restore Wallet: restore_complete_screen
`app/src/main/java/app/lensly/ui/wallet/RestoreEntryScreen.kt:77`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Restore Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Restore Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 96 | 371.4 | 14 | 4 | WORD 24 OF 24 |
| steps | 1 | 20 | 118 | 371.4 | 4 | 8 |  |
| fieldblock | 1 | 20 | 146 | 371.4 | 52 | 24 | All 24 words entered |
| textfield | 1 | 20 | 146 | 371.4 | 52 | 24 | All 24 words entered |
| textfield-value | 1 | 37 | 162 | 337.4 | 20 | 40 | All 24 words entered |
| grid | 1 | 0 | 198 | 411.4 | 592 | 0 | 01 abandon 02 abandon 03 abandon 04 abandon  |
| slot | 24 | 20 | 210 | 181.7 | 40 | 12 | 01 abandon |
| capsule | 1 | 20 | 882.3 | 371.4 | 52 | 92.3 | Check Words |

### ONB-10 Restore Wallet: restore_invalid_checksum_screen
`app/src/main/java/app/lensly/ui/wallet/RestoreEntryScreen.kt:77`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Restore Wallet |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Restore Wallet |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 96 | 371.4 | 14 | 4 | WORD 24 OF 24 |
| steps | 1 | 20 | 118 | 371.4 | 4 | 8 |  |
| fieldblock | 1 | 20 | 146 | 371.4 | 52 | 24 | All 24 words entered |
| textfield | 1 | 20 | 146 | 371.4 | 52 | 24 | All 24 words entered |
| textfield-value | 1 | 37 | 162 | 337.4 | 20 | 40 | All 24 words entered |
| error | 1 | 20 | 210 | 371.4 | 84 | 12 | Invalid Checksum These 24 words do not form  |
| error-title | 1 | 62 | 222 | 315.4 | 20 | 24 | Invalid Checksum |
| error-body | 1 | 62 | 246 | 315.4 | 36 | 4 | These 24 words do not form a valid phrase. C |
| grid | 1 | 0 | 294 | 411.4 | 592 | 0 | 01 abandon 02 abandon 03 abandon 04 abandon  |
| slot | 24 | 20 | 306 | 181.7 | 40 | 12 | 01 abandon |
| capsule | 1 | 20 | 882.3 | 371.4 | 52 | 8.3 | Check Words |

### ONB-11 Passphrase: passphrase_ask_screen
`app/src/main/java/app/lensly/ui/wallet/PassphraseScreen.kt:65`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Add Passphrase |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Add Passphrase |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | OPTIONAL STEP |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Passphrase |
| lead | 1 | 20 | 164 | 371.4 | 44 | 12 | Without the passphrase, the 24 words restore |
| note | 1 | 20 | 224 | 371.4 | 84 | 16 | Part of the Backup Write it down separately  |
| note-title | 1 | 62 | 236 | 315.4 | 20 | 28 | Part of the Backup |
| note-body | 1 | 62 | 260 | 315.4 | 36 | 4 | Write it down separately from the 24 words.  |
| footer | 1 | 0 | 818.3 | 411.4 | 136 | 510.3 | Yes, Add One Skip |
| capsule | 1 | 20 | 826.3 | 371.4 | 52 | 518.3 | Yes, Add One |
| skip | 1 | 20 | 886.3 | 371.4 | 52 | 8.0 | Skip |

### ONB-11 Passphrase: passphrase_enter_screen
`app/src/main/java/app/lensly/ui/wallet/PassphraseScreen.kt:65`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Add Passphrase |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Add Passphrase |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 113 | 296.4 | 14 | 21 | STEP 1 OF 2 |
| skip | 1 | 324.4 | 100 | 67.0 | 40 | 8 | Skip |
| steps | 1 | 20 | 152 | 371.4 | 3 | 12 |  |
| title | 1 | 20 | 171 | 371.4 | 30 | 16 | Passphrase |
| sub | 1 | 20 | 209 | 371.4 | 18 | 8 | Part of the backup. Write it down separately |
| fieldblock | 1 | 20 | 404.9 | 371.4 | 56 | 177.9 |  |
| field | 1 | 20 | 404.9 | 371.4 | 56 | 177.9 |  |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 165.9 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 169.9 | 1 |

### ONB-11 Passphrase: passphrase_empty_enter_screen
`app/src/main/java/app/lensly/ui/wallet/PassphraseScreen.kt:65`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Add Passphrase |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Add Passphrase |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 113 | 296.4 | 14 | 21 | STEP 1 OF 2 |
| skip | 1 | 324.4 | 100 | 67.0 | 40 | 8 | Skip |
| steps | 1 | 20 | 152 | 371.4 | 3 | 12 |  |
| title | 1 | 20 | 171 | 371.4 | 30 | 16 | Passphrase |
| sub | 1 | 20 | 209 | 371.4 | 18 | 8 | Part of the backup. Write it down separately |
| fieldblock | 1 | 20 | 390.4 | 371.4 | 56 | 163.4 |  |
| field | 1 | 20 | 390.4 | 371.4 | 56 | 163.4 |  |
| empty-hint | 1 | 20 | 458.4 | 371.4 | 17 | 12.0 | Leave empty for no passphrase. |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 151.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 155.4 | 1 |

### ONB-11 Passphrase: passphrase_mismatch_screen
`app/src/main/java/app/lensly/ui/wallet/PassphraseScreen.kt:65`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Add Passphrase |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Add Passphrase |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 113 | 296.4 | 14 | 21 | STEP 2 OF 2 |
| skip | 1 | 324.4 | 100 | 67.0 | 40 | 8 | Skip |
| steps | 1 | 20 | 152 | 371.4 | 3 | 12 |  |
| title | 1 | 20 | 171 | 371.4 | 30 | 16 | Confirm |
| sub | 1 | 20 | 209 | 371.4 | 18 | 8 | Type it again to check it. |
| fieldblock | 1 | 20 | 377.4 | 371.4 | 56 | 150.4 |  |
| field | 1 | 20 | 377.4 | 371.4 | 56 | 150.4 |  |
| error | 1 | 20 | 445.4 | 371.4 | 43 | 12.0 | Does not match. Try again. |
| error-body | 1 | 62 | 457.4 | 315.4 | 18 | 24.0 | Does not match. Try again. |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 138.4 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 142.4 | 1 |

### ONB-12 Passphrase: passphrase_ledger_warning_screen
`app/src/main/java/app/lensly/ui/wallet/PassphraseScreen.kt:65`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Add Passphrase |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Add Passphrase |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 113 | 296.4 | 14 | 21 | STEP 1 OF 2 |
| skip | 1 | 324.4 | 100 | 67.0 | 40 | 8 | Skip |
| steps | 1 | 20 | 152 | 371.4 | 3 | 12 |  |
| title | 1 | 20 | 171 | 371.4 | 30 | 16 | Passphrase |
| sub | 1 | 20 | 209 | 371.4 | 18 | 8 | Part of the backup. Write it down separately |
| fieldblock | 1 | 20 | 366.9 | 371.4 | 56 | 139.9 |  |
| field | 1 | 20 | 366.9 | 371.4 | 56 | 139.9 |  |
| note | 1 | 20 | 438.9 | 371.4 | 60 | 16.0 | This passphrase can't be typed on a Ledger,  |
| note-body | 1 | 62 | 450.9 | 315.4 | 36 | 28.0 | This passphrase can't be typed on a Ledger,  |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 127.9 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 131.9 | 1 |

### ONB-13 Passphrase Backup: passphrase_backup_screen
`app/src/main/java/app/lensly/ui/wallet/PassphraseBackupScreen.kt:26`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Passphrase Backup |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Passphrase Backup |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | PART OF THE BACKUP |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Write Down |
| note | 1 | 20 | 168 | 371.4 | 43 | 16 | Write it down separately from the 24 words. |
| note-body | 1 | 62 | 180 | 315.4 | 18 | 28 | Write it down separately from the 24 words. |
| sub | 1 | 20 | 223 | 371.4 | 36 | 12 | The 24 words alone restore a different, empt |
| footer | 1 | 0 | 822.3 | 411.4 | 132 | 563.3 | I wrote the passphrase down separately Creat |
| check | 1 | 20 | 830.3 | 371.4 | 48 | 571.3 | I wrote the passphrase down separately |
| checkbox | 1 | 20 | 844.3 | 20 | 20 | 585.3 |  |
| create | 1 | 20 | 886.3 | 371.4 | 52 | 8.0 | Create Wallet |

### ONB-14 Name Wallet: wallet_name_empty_screen
`app/src/main/java/app/lensly/ui/wallet/WalletNameScreen.kt:67`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Wallet Name |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Wallet Name |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | NAME |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Name It |
| sub | 1 | 20 | 160 | 371.4 | 18 | 8 | You can change it later. |
| fieldblock | 1 | 20 | 206 | 371.4 | 52 | 28 | Wallet 1 |
| textfield | 1 | 20 | 206 | 371.4 | 52 | 28 | Wallet 1 |
| textfield-value | 1 | 38 | 222 | 335.4 | 20 | 44 | Wallet 1 |
| help | 1 | 20 | 266 | 142.4 | 17 | 8 | Leave empty to use Wallet 1 |
| count | 1 | 367.8 | 266 | 23.6 | 17 | 8 | 0/32 |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 343.9 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 347.9 | 1 |

### ONB-14 Name Wallet: wallet_name_typed_screen
`app/src/main/java/app/lensly/ui/wallet/WalletNameScreen.kt:67`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Wallet Name |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Wallet Name |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | NAME |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Name It |
| sub | 1 | 20 | 160 | 371.4 | 18 | 8 | You can change it later. |
| fieldblock | 1 | 20 | 206 | 371.4 | 52 | 28 | Savings_ |
| textfield | 1 | 20 | 206 | 371.4 | 52 | 28 | Savings_ |
| textfield-value | 1 | 38 | 222 | 335.4 | 20 | 44 | Savings_ |
| help | 1 | 20 | 266 | 100.6 | 17 | 8 | Up to 32 characters |
| count | 1 | 368.2 | 266 | 23.3 | 17 | 8 | 7/32 |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 343.9 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 347.9 | 1 |

### ONB-14 Name Wallet: wallet_name_full_screen
`app/src/main/java/app/lensly/ui/wallet/WalletNameScreen.kt:67`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Wallet Name |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Wallet Name |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | NAME |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Name It |
| sub | 1 | 20 | 160 | 371.4 | 18 | 8 | You can change it later. |
| fieldblock | 1 | 20 | 206 | 371.4 | 52 | 28 | Cold storage, family vault 2026! |
| textfield | 1 | 20 | 206 | 371.4 | 52 | 28 | Cold storage, family vault 2026! |
| textfield-value | 1 | 38 | 222 | 335.4 | 20 | 44 | Cold storage, family vault 2026! |
| help | 1 | 20 | 266 | 60 | 17 | 8 | Name is full |
| count | 1 | 361.2 | 266 | 30.2 | 17 | 8 | 32/32 |
| keyboard | 1 | 0 | 626.9 | 411.4 | 327.4 | 343.9 | 1 2 3 4 5 6 7 8 9 0 q w e r t y u i o p a s  |
| key | 44 | 18 | 630.9 | 34.3 | 54.3 | 347.9 | 1 |

### ONB-15 Private Key Entry: key_entry_empty
`app/src/main/java/app/lensly/ui/wallet/KeyEntryScreen.kt:57`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Import Key |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Import Key |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 105 | 46.2 | 14 | 13 | IMPORT |
| chip | 1 | 74.2 | 100 | 52.7 | 24 | 8 | EVM |
| title | 1 | 20 | 132 | 371.4 | 30 | 8 | Private Key |
| note | 1 | 20 | 178 | 371.4 | 43 | 16 | A lost key is lost funds. Lensly cannot make |
| note-body | 1 | 62 | 190 | 315.4 | 18 | 28 | A lost key is lost funds. Lensly cannot make |
| lead | 1 | 20 | 233 | 371.4 | 22 | 12 | Type its 64 hex digits, with or without 0x. |
| count | 1 | 20 | 458.2 | 371.4 | 14 | 203.2 | 0 CHARACTERS |
| fieldblock | 1 | 20 | 492.2 | 371.4 | 56 | 20.0 |  |
| field | 1 | 20 | 492.2 | 371.4 | 56 | 20.0 |  |
| keyboard | 1 | 0 | 751.4 | 411.4 | 202.9 | 203.2 | 1 2 3 4 5 6 7 8 9 0 a b c d e f x |
| key | 20 | 18 | 755.4 | 34.3 | 54.3 | 207.2 | 1 |

### ONB-15 Private Key Entry: key_entry_typing
`app/src/main/java/app/lensly/ui/wallet/KeyEntryScreen.kt:57`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Import Key |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Import Key |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 105 | 46.2 | 14 | 13 | IMPORT |
| chip | 1 | 74.2 | 100 | 52.7 | 24 | 8 | EVM |
| title | 1 | 20 | 132 | 371.4 | 30 | 8 | Private Key |
| note | 1 | 20 | 178 | 371.4 | 43 | 16 | A lost key is lost funds. Lensly cannot make |
| note-body | 1 | 62 | 190 | 315.4 | 18 | 28 | A lost key is lost funds. Lensly cannot make |
| lead | 1 | 20 | 233 | 371.4 | 22 | 12 | Type its 64 hex digits, with or without 0x. |
| count | 1 | 20 | 458.2 | 371.4 | 14 | 203.2 | 40 CHARACTERS |
| fieldblock | 1 | 20 | 492.2 | 371.4 | 56 | 20.0 |  |
| field | 1 | 20 | 492.2 | 371.4 | 56 | 20.0 |  |
| keyboard | 1 | 0 | 751.4 | 411.4 | 202.9 | 203.2 | 1 2 3 4 5 6 7 8 9 0 a b c d e f x |
| key | 20 | 18 | 755.4 | 34.3 | 54.3 | 207.2 | 1 |

### ONB-15 Private Key Entry: key_entry_refused
`app/src/main/java/app/lensly/ui/wallet/KeyEntryScreen.kt:57`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Import Key |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Import Key |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 105 | 46.2 | 14 | 13 | IMPORT |
| chip | 1 | 74.2 | 100 | 52.7 | 24 | 8 | EVM |
| title | 1 | 20 | 132 | 371.4 | 30 | 8 | Private Key |
| note | 1 | 20 | 178 | 371.4 | 43 | 16 | A lost key is lost funds. Lensly cannot make |
| note-body | 1 | 62 | 190 | 315.4 | 18 | 28 | A lost key is lost funds. Lensly cannot make |
| lead | 1 | 20 | 233 | 371.4 | 22 | 12 | Type its 64 hex digits, with or without 0x. |
| count | 1 | 20 | 430.7 | 371.4 | 14 | 175.7 | 64 CHARACTERS |
| fieldblock | 1 | 20 | 464.7 | 371.4 | 56 | 20.0 |  |
| field | 1 | 20 | 464.7 | 371.4 | 56 | 20.0 |  |
| error | 1 | 20 | 532.7 | 371.4 | 43 | 12.0 | Not a private key. Check the 64 hex digits. |
| error-body | 1 | 62 | 544.7 | 315.4 | 18 | 24.0 | Not a private key. Check the 64 hex digits. |
| keyboard | 1 | 0 | 751.4 | 411.4 | 202.9 | 175.7 | 1 2 3 4 5 6 7 8 9 0 a b c d e f x |
| key | 20 | 18 | 755.4 | 34.3 | 54.3 | 179.7 | 1 |

### ONB-16 Key Address: key_address
`app/src/main/java/app/lensly/ui/wallet/KeyEntryScreen.kt:126`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Check Address |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Check Address |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 109 | 46.2 | 14 | 17 | IMPORT |
| chip | 1 | 74.2 | 104 | 52.7 | 24 | 12 | EVM |
| title | 1 | 20 | 136 | 371.4 | 30 | 8 | Address |
| lead | 1 | 20 | 178 | 371.4 | 44 | 12 | This key controls the address below. Check i |
| panel | 1 | 20 | 238 | 371.4 | 86 | 16 | ACCOUNT 1 0x0123 4567 89ab cdef 0123 4567 89 |
| account | 1 | 54 | 250 | 68.0 | 14 | 28 | ACCOUNT 1 |
| address | 1 | 34 | 268 | 287.4 | 40 | 4 | 0x0123 4567 89ab cdef 0123 4567 89ab cdef 01 |
| copy | 1 | 329.4 | 264 | 48 | 48 | 0 |  |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 554.3 | Confirm Address |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 562.3 | Confirm Address |

### ONB-17 Key Backup: key_backup_not_copied
`app/src/main/java/app/lensly/ui/wallet/KeyBackupScreen.kt:47`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Key Backup |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Key Backup |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | SINGLE KEY, SHOWN ONCE |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Write Down |
| note | 1 | 20 | 168 | 371.4 | 43 | 16 | Never photograph this key. |
| note-body | 1 | 62 | 180 | 315.4 | 18 | 28 | Never photograph this key. |
| sub | 1 | 20 | 223 | 371.4 | 54 | 12 | This is the only time the key is shown. Lens |
| key-hex | 1 | 20 | 293 | 371.4 | 134 | 16 | PRIVATE KEY 0123 4567 89AB CDEF 0123 4567 89 |
| key-hex-label | 1 | 34 | 305 | 343.4 | 14 | 28 | PRIVATE KEY |
| key-hex-line | 4 | 34 | 323 | 343.4 | 20 | 4 | 0123 4567 89AB CDEF |
| footer | 1 | 0 | 822.3 | 411.4 | 132 | 395.3 | I copied the key onto my backup Create Walle |
| check | 1 | 20 | 830.3 | 371.4 | 48 | 403.3 | I copied the key onto my backup |
| checkbox | 1 | 20 | 844.3 | 20 | 20 | 417.3 |  |
| create | 1 | 20 | 886.3 | 371.4 | 52 | 8.0 | Create Wallet |

### ONB-17 Key Backup: key_backup_copied
`app/src/main/java/app/lensly/ui/wallet/KeyBackupScreen.kt:47`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Key Backup |
| topbar-title | 1 | 20 | 55.5 | 337.4 | 21 | 15.5 | Key Backup |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 104 | 371.4 | 14 | 12 | SINGLE KEY, SHOWN ONCE |
| title | 1 | 20 | 122 | 371.4 | 30 | 4 | Write Down |
| note | 1 | 20 | 168 | 371.4 | 43 | 16 | Never photograph this key. |
| note-body | 1 | 62 | 180 | 315.4 | 18 | 28 | Never photograph this key. |
| sub | 1 | 20 | 223 | 371.4 | 54 | 12 | This is the only time the key is shown. Lens |
| key-hex | 1 | 20 | 293 | 371.4 | 134 | 16 | PRIVATE KEY 0123 4567 89AB CDEF 0123 4567 89 |
| key-hex-label | 1 | 34 | 305 | 343.4 | 14 | 28 | PRIVATE KEY |
| key-hex-line | 4 | 34 | 323 | 343.4 | 20 | 4 | 0123 4567 89AB CDEF |
| footer | 1 | 0 | 822.3 | 411.4 | 132 | 395.3 | I copied the key onto my backup Create Walle |
| check | 1 | 20 | 830.3 | 371.4 | 48 | 403.3 | I copied the key onto my backup |
| checkbox | 1 | 20 | 844.3 | 20 | 20 | 417.3 |  |
| create | 1 | 20 | 886.3 | 371.4 | 52 | 8.0 | Create Wallet |

### ONB-18 Registry Import: registry_import_idle
`app/src/main/java/app/lensly/ui/home/RegistryImportScreen.kt:85`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Update Catalog |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Update Catalog |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 100 | 371.4 | 14 | 8 | OFFLINE CATALOG |
| title | 1 | 20 | 118 | 371.4 | 30 | 4 | Catalog |
| lead | 1 | 20 | 160 | 371.4 | 22 | 12 | Insert removable storage with a signed packa |
| sub | 1 | 20 | 190 | 371.4 | 54 | 8 | A package adds networks and tokens, and sets |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 634.3 | Choose File |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 642.3 | Choose File |

### ONB-18 Registry Import: registry_import_checking
`app/src/main/java/app/lensly/ui/home/RegistryImportScreen.kt:85`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Update Catalog |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Update Catalog |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 100 | 371.4 | 14 | 8 | OFFLINE CATALOG |
| title | 1 | 20 | 118 | 371.4 | 30 | 4 | Catalog |
| lead | 1 | 20 | 160 | 371.4 | 22 | 12 | Insert removable storage with a signed packa |
| sub | 1 | 20 | 190 | 371.4 | 54 | 8 | A package adds networks and tokens, and sets |
| working | 1 | 20 | 260 | 371.4 | 18 | 16 | Checking the Package |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 600.3 | Choose File |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 608.3 | Choose File |

### ONB-18 Registry Import: registry_import_installed
`app/src/main/java/app/lensly/ui/home/RegistryImportScreen.kt:85`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Update Catalog |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Update Catalog |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 3 | 20 | 100 | 371.4 | 14 | 8 | OFFLINE CATALOG |
| title | 1 | 20 | 118 | 371.4 | 30 | 4 | Catalog |
| lead | 1 | 20 | 160 | 371.4 | 22 | 12 | Insert removable storage with a signed packa |
| sub | 1 | 20 | 190 | 371.4 | 54 | 8 | A package adds networks and tokens, and sets |
| installed | 1 | 20 | 264 | 371.4 | 14 | 20 | INSTALLED · SEQUENCE 7 |
| counts | 1 | 20 | 282 | 371.4 | 20 | 4 | +1 NETWORKS +1 TOKENS |
| net | 1 | 20 | 332 | 371.4 | 40 | 0 | L Linea · chain 59144 |
| token | 1 | 20 | 398 | 371.4 | 40 | 0 | USDC · chain 59144 |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 440.3 | Choose File |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 448.3 | Choose File |

### ONB-18 Registry Import: registry_import_refused
`app/src/main/java/app/lensly/ui/home/RegistryImportScreen.kt:85`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Update Catalog |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Update Catalog |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 100 | 371.4 | 14 | 8 | OFFLINE CATALOG |
| title | 1 | 20 | 118 | 371.4 | 30 | 4 | Catalog |
| lead | 1 | 20 | 160 | 371.4 | 22 | 12 | Insert removable storage with a signed packa |
| sub | 1 | 20 | 190 | 371.4 | 54 | 8 | A package adds networks and tokens, and sets |
| error | 1 | 20 | 260 | 371.4 | 84 | 16 | Refused Signature check failed. The file was |
| error-title | 1 | 62 | 272 | 315.4 | 20 | 28 | Refused |
| error-body | 1 | 62 | 296 | 315.4 | 36 | 4 | Signature check failed. The file was altered |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 534.3 | Choose File |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 542.3 | Choose File |

### ONB-18 Registry Import: registry_import_refused_newer_lensly
`app/src/main/java/app/lensly/ui/home/RegistryImportScreen.kt:85`

| element | count | x | y | w | h | gap | text |
|---|---|---|---|---|---|---|---|
| topbar | 1 | 0 | 40 | 411.4 | 52 | 0 | Update Catalog |
| back | 1 | 6 | 42 | 48 | 48 | 2 |  |
| topbar-title | 1 | 54 | 55.5 | 303.4 | 21 | 15.5 | Update Catalog |
| lock | 1 | 357.4 | 42 | 48 | 48 | 2 |  |
| eyebrow | 1 | 20 | 100 | 371.4 | 14 | 8 | OFFLINE CATALOG |
| title | 1 | 20 | 118 | 371.4 | 30 | 4 | Catalog |
| lead | 1 | 20 | 160 | 371.4 | 22 | 12 | Insert removable storage with a signed packa |
| sub | 1 | 20 | 190 | 371.4 | 54 | 8 | A package adds networks and tokens, and sets |
| error | 1 | 20 | 260 | 371.4 | 84 | 16 | Refused This phone cannot read this package. |
| error-title | 1 | 62 | 272 | 315.4 | 20 | 28 | Refused |
| error-body | 1 | 62 | 296 | 315.4 | 36 | 4 | This phone cannot read this package. It was  |
| footer | 1 | 0 | 878.3 | 411.4 | 76 | 534.3 | Choose File |
| capsule | 1 | 20 | 886.3 | 371.4 | 52 | 542.3 | Choose File |

## 9. What Changes
- Colours, fonts and shapes: Clear Air tokens; gate and vault headlines leave all capitals; sentence case labels become the roles in section 2.
- Primary buttons: amber capsules become ink capsules (cream at night). The cover-red Close becomes the gate capsule; the red backspace key becomes amber.
- Password fields: the underline becomes a 56 dp bordered field.
- Title case (design rule): "Create or Restore Your First Wallet", "I Compared Them", "Device-Generated" (today sentence case). The empty home keeps its two even lines.
- Ceremony checksum word and restore words show lowercase (foundation D4; today "RIVER", "AB_").
- New Wallet: Restore and Import Private Key lose their white cards.
- Long wallet names and top bar titles wrap instead of ending in "...".
- At font scale 1.5 and over: restore words in one column, suggestions in two.
- No new sentence, screen, step, warning or setting.

## 10. Measures Checked Against the Renders
`tools/spec_check.py` renders every frame again and compares every row of section 8, the tokens of section 1, the roles of section 2, every key with the keyboard code, the status bar, the named state in view, sideways overflow, and today's strings.

## 11. Shared with Lumio, and Distinct
| item | shared | distinct in Lensly | reason |
|---|---|---|---|
| Palette, fonts, type scale, radii, capsule, hairline rows | yes | | one family |
| Password page | field, capsule and note shapes | always dark, no logo, no app name | the camera hides the vault; nothing on the gate names it |
| Keyboard | | in-app secure and hex keyboards | no system keyboard sees a secret |
| Recovery words, dice, coins, private key | | only Lensly | only the vault makes and holds secrets |
| Camera cover | | not Clear Air | it must look like a stock camera |

## 12. Ideas Not Adopted
- Proposal C1 to C4: a restyled gallery grid and a 180 ms fade after the gesture.
- G1: both password fields on one page, strength in words, "At least 10 characters" (the app needs 12).
- G2 and G3: "Welcome Back", an Unlock button, a wrong-password message, a countdown and a tries-left line before the third try from the end. Today a wrong or refused try clears the field with no message.
- G4: an "erased its vault" page with Start Again. Today the app shows the camera.
- O1 and O2: "Your Vault Is Empty", radio rows with Continue.
- O3 to O6: radio rows for dice or coins, six large tiles without a keypad, 256 coin flips, a checkbox on skipping.
- O7: "Your Randomness Is Mixed In" with a check mark, a verdict the app does not give.
- O8 and O9: hold-to-show words in three columns, radio choices in the word check.
- O10 and O11: one field per word, a passphrase switch row.

## 13. Rule Conflicts Resolved
1. Title case rule against today's labels: title case for titles, headings and buttons.
2. "Draw the keyboard as today" against "no clipped text" at large font: keys unchanged, the content above scrolls (foundation D3).
3. "No clipped text" against today's top bar ellipsis: titles wrap.
4. "Real official logo" against the installed-result list, where Linea shows its letter L although `chain_linea.xml` is bundled: kept as today (looks only), reported as a finding.

## 14. Foundation Gaps
The foundation has no component for: page headline, step segments, wallet choice, suggestion row, word slot, dice and coin pad, value panel, hex keyboard. All are in section 4. Text fields and the check row now come from the foundation (`kit_textfield`, `kit_checkbox`); `kit_textfield` has no border colour for a full name, so this folder sets it. The hex row insets are only in this folder's `tools/gen.py`.

## 15. Known Gaps
- Not drawn: gallery grid, photo viewer, delete dialog and video error (CAM, not restyled, no screenshot); key press previews, pressed and focused states.
- Not tested: TalkBack, right-to-left, a real phone.
- Today's committed golden of the completed and invalid-checksum restore screens still shows the keyboard: it is captured before the keyboard slides away. The `before` frames here are renders after it has gone, which is what the code does (RestoreEntryScreen.kt:98).
- The frames scale text linearly; Android 14 and later scale large headings less, so a phone shows less wrapping than the `s` frames.
- Not drawn: the backup-allowed refusal under "Not Available" (a release build cannot show it).
- Wallet avatars and logos are the app's own vectors and swatches (tools/centring.py), not cuts from screenshots.

