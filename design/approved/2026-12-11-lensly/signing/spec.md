# Lensly Design, Signing Area (SIGN)

Status: mockups for approval. Presentation only. No change to behaviour, strings, defaults, ranges, timeouts, navigation, warnings, refusals, haptics or keyboard layout.
Foundation: `../2026-12-11-lensly-foundation/spec.md` (approved 2026-12-11), followed as is; tokens, type roles and components are imported from its `tools/gen.py`. Today's facts: origin/master fe7e4f7dd.
Frames: `png/<state>-<variant>-<position>.html` and `.png`; today's side `before/<state>-<variant>-<position>.png`. Variants: d = 411 by 914 dp, 1.75 px per dp, day; n = night; s = 360 by 800 dp, font scale 2.0, 2 px per dp, day; sn = night. A 40 dp status bar is drawn above the app content on both sides. Positions: top, end (scrolled to the end), focus (scrolled to the named state).
"Today" is a render of today's code in a scratch copy of the repository, with the fixtures of the screenshot tests. New fixtures were added in the scratch copy only for states that have no golden: hold pressed and holding, Hold to Sign Both ready, unlimited approval (not ticked and ticked), check ticked, lookalike of an own account, decode failure, rekey refusal, 3 tries left, one-code signature.

## 1. Screens and Code
Paths are under `app/src/main/java/app/lensly` or `shared/src/main/java/app/lensly`.

| screen group | composables |
|---|---|
| SIGN-1, SIGN-2 · Scan | shared/.../ui/qr/ScanScreen.kt:41, :71, :108; QrScanner.kt:325, :343 |
| SIGN-3, SIGN-16 · Hold to Sign | app/.../ui/sign/HoldToSign.kt:98; ReviewBlocks.kt:462; ReviewRead.kt:76 |
| SIGN-4, SIGN-5 · Recipient Names and Lookalikes | ReviewBlocks.kt:514, :548, :580; ReviewScreen.kt:140 |
| SIGN-6, SIGN-18, SIGN-20 · Approvals, Router and Contract Calls | ReviewScreen.kt:53; ReviewBlocks.kt:89, :364, :416, :443 |
| SIGN-7, SIGN-8, SIGN-19 · Typed Data, Row Strips and Message | ReviewScreen.kt:140; ReviewBlocks.kt:286, :312 |
| SIGN-9, SIGN-10 · Bitcoin | ReviewScreen.kt:53; ReviewBlocks.kt:364 |
| SIGN-11 · Solana | ReviewScreen.kt:53 |
| SIGN-12 · Algorand | ReviewScreen.kt:53 |
| SIGN-16, SIGN-17 · Cancel and Presigned Cancel | ReviewScreen.kt:53; SignWalletRoute.kt:137 |
| Confirm Password (not in the audit list) | app/.../ui/flow/ConfirmPasswordScreen.kt:38 |
| SIGN-13 · Signature Code | shared/.../ui/qr/ShowQrScreen.kt:25 |
| SIGN-14 · Refused | app/.../ui/sign/SignRefusedScreen.kt:48, :120 |

One composable, `ReviewScreen`, draws every review of every chain. SIGN-19 ("strip screens", unidentified in the audit) is `ReviewScreen` drawing typed-data rows: the three row strips of `SignScreenshotTest` (a Permit deadline, an address inside a string, printable and not printable text). SIGN-15 (show the raw request) is not in the app and is not drawn.

## 2. States Drawn

| frame id | state | area id | fixture (before) | positions |
|---|---|---|---|---|
| scan-waiting | Scan, Waiting | SIGN-1, SIGN-2 | scan_waiting | top |
| scan-progress | Scan, Animated Request 40% | SIGN-1, SIGN-2 | scan_progress | top |
| scan-not-part | Scan, Not Part of the Request | SIGN-1, SIGN-2 | scan_not_part_of_request | top |
| scan-decode-failed | Scan, Code Not Readable | SIGN-1, SIGN-2 | design_decode_failed | top |
| scan-permission | Camera Access Needed | SIGN-1, SIGN-2 | scan_permission_needed | top |
| scan-refused | Camera Is Off | SIGN-1, SIGN-2 | scan_permission_refused | top |
| hold-pressed | Hold to Sign, Pressed | SIGN-3, SIGN-16 | design_hold_pressed | end |
| hold-progress | Hold to Sign, Holding | SIGN-3, SIGN-16 | design_hold_progress | end |
| native | Native Transfer (Read to End: Ready) | SIGN-3, SIGN-16 | tx_review_native | top, end |
| sign-both | Hold to Sign Both, Ready | SIGN-3, SIGN-16 | design_sign_both_enabled | end |
| to-none | First-Time Recipient | SIGN-4, SIGN-5 | tx_review_to_none | top, end |
| to-book | Recipient in Address Book | SIGN-4, SIGN-5 | tx_review_to_book | focus, top, end |
| to-internal | Recipient Is Your Account | SIGN-4, SIGN-5 | tx_review_to_internal | focus, top, end |
| lookalike-own | Lookalike of Your Own Account | SIGN-4, SIGN-5 | design_lookalike_own | focus, top, end |
| approve | Unlimited Token Approval, Not Ticked | SIGN-6, SIGN-18, SIGN-20 | design_approve_unlimited | focus, top |
| approve-ticked | Unlimited Token Approval, Ticked | SIGN-6, SIGN-18, SIGN-20 | design_approve_unlimited_ticked | end |
| blocked | Check Owed Before Signing | SIGN-6, SIGN-18, SIGN-20 | tx_review_blocked | focus, end |
| blocked-ticked | Check Ticked | SIGN-6, SIGN-18, SIGN-20 | design_blocked_ticked | focus, end |
| outside | Network Outside the Registry | SIGN-6, SIGN-18, SIGN-20 | tx_review_outside_registry | top, end |
| leftover | Router Call That Can Leave ETH | SIGN-6, SIGN-18, SIGN-20 | tx_review_router_leftover | focus, top, end |
| listed | Approved Contract Call | SIGN-6, SIGN-18, SIGN-20 | tx_review_whitelisted | top, end |
| listed-params | Approved Contract, With Parameters | SIGN-6, SIGN-18, SIGN-20 | tx_review_whitelisted_params | top, end |
| listed-proxy | Approved Proxy Contract | SIGN-6, SIGN-18, SIGN-20 | tx_review_whitelisted_proxy | focus, top, end |
| nested | Nested Calls | SIGN-6, SIGN-18, SIGN-20 | tx_review_nested | top, end |
| to-core | Move to HyperCore | SIGN-6, SIGN-18, SIGN-20 | tx_review_move_to_hypercore | top, end |
| to-evm | Move to HyperEVM | SIGN-6, SIGN-18, SIGN-20 | tx_review_move_to_hyperevm | top, end |
| aave | Aave Supply for Another Account | SIGN-6, SIGN-18, SIGN-20 | tx_review_aave_supply | focus, top, end |
| ur-steps | Router Batch, Steps | SIGN-6, SIGN-18, SIGN-20 | tx_review_ur_steps | top, end |
| ur-other | Router Batch Paying Another Account | SIGN-6, SIGN-18, SIGN-20 | tx_review_ur_steps_other | focus, top, end |
| permit2 | Permit2 Batch | SIGN-6, SIGN-18, SIGN-20 | ur_permit2_top_day_normal | focus, top, end |
| v4-swap | Uniswap v4 Swap | SIGN-6, SIGN-18, SIGN-20 | v4_swap_top_day_normal | focus, top, end |
| eip712 | Typed Data With an Empty Array | SIGN-7, SIGN-8, SIGN-19 | eip712_empty_array_top | top, end |
| eip712-domain | Typed Data, Domain | SIGN-7, SIGN-8, SIGN-19 | eip712_empty_array_domain | focus |
| deadline | Row Strip O1, Permit Deadline | SIGN-7, SIGN-8, SIGN-19 | strip_o1_deadline | focus |
| destination | Row Strip O2, Address in a String (Hyperliquid) | SIGN-7, SIGN-8, SIGN-19 | strip_o2_destination | focus |
| text | Row Strip O3, Printable and Not Printable Text | SIGN-7, SIGN-8, SIGN-19 | strip_o3_text | focus |
| message | Personal Message | SIGN-7, SIGN-8, SIGN-19 | tx_review_message | top, end |
| btc-multi | Bitcoin, Several Addresses | SIGN-9, SIGN-10 | bitcoin_review_multi_address | top, end |
| btc-testnet | Bitcoin Testnet | SIGN-9, SIGN-10 | bitcoin_review_testnet | top, end |
| btc-warnings | Bitcoin With Warnings | SIGN-9, SIGN-10 | bitcoin_review_warnings | focus, top, end |
| btc-fee | Bitcoin Fee Warnings | SIGN-9, SIGN-10 | bitcoin_review_fee_warnings | focus, top, end |
| btc-marked | Bitcoin, Marked Input | SIGN-9, SIGN-10 | bitcoin_review_risk_marked | focus, top, end |
| btc-blocked | Bitcoin, Blocked | SIGN-9, SIGN-10 | bitcoin_review_blocked | focus, top, end |
| sol-plain | Solana Transfer | SIGN-11 | solana_plain_transfer | focus, top, end |
| sol-spl | Solana Token Transfer | SIGN-11 | solana_spl_transfer_checked | top, end |
| sol-unknown | Solana Unknown Program | SIGN-11 | solana_spl_unknown_program | focus, top, end |
| algo-transfer | Algorand USDC Transfer | SIGN-12 | algorand_review_usdc_transfer | top, end |
| algo-optin | Algorand Opt-In | SIGN-12 | algorand_review_opt_in | top, end |
| algo-optout | Algorand Opt-Out | SIGN-12 | algorand_review_opt_out | top, end |
| algo-unknown | Algorand Unknown Asset | SIGN-12 | algorand_review_unknown_asset | top, end |
| cancel-eth | Cancel, EVM | SIGN-16, SIGN-17 | lensly_cancel_eth | top, end |
| cancel-btc | Cancel, Bitcoin | SIGN-16, SIGN-17 | lensly_cancel_btc | top, end |
| cancel-sol | Cancel, Solana | SIGN-16, SIGN-17 | lensly_cancel_sol | top, end |
| cancel-algo | Cancel, Algorand | SIGN-16, SIGN-17 | lensly_cancel_algo | top, end |
| presign-eth | Send With Presigned Cancel, EVM | SIGN-16, SIGN-17 | presign_lensly | top, end |
| presign-btc | Send With Presigned Cancel, Bitcoin | SIGN-16, SIGN-17 | presign_btc | top, end |
| presign-sol | Send With Presigned Cancel, Solana | SIGN-16, SIGN-17 | presign_sol | top, end |
| presign-algo | Send With Presigned Cancel, Algorand | SIGN-16, SIGN-17 | presign_algo | top, end |
| confirm | Confirm With Application Password | Confirm Password (not in the audit list) | confirm_password | top |
| confirm-checking | Checking the Password | Confirm Password (not in the audit list) | confirm_password_checking | top |
| confirm-warning | 3 Tries Left | Confirm Password (not in the audit list) | design_confirm_warning | top |
| qr-single | Signature, One Code | SIGN-13 | design_signature_single | top |
| qr-animated | Signature, Animated Codes | SIGN-13 | show_qr_animated | top |
| refused-rekey | Refused, Algorand Rekey | SIGN-14 | design_refused_rekey | top |
| refused-clawback | Refused, Algorand Clawback | SIGN-14 | algorand_review_clawback | top |

Not redrawn, because the approved foundation draws them: SIGN-3 `tx_review_native` and `tx_review_to_both` (frames s3, s3both; the native review appears here only as the ready state of Hold to Sign), SIGN-5 lookalike of an Address Book entry (s5), SIGN-14 `sign_refused_unknown_request` and `sign_refused_proxy` (s14, s14proxy).

App defect, drawn as today: a recipient that looks like a saved or own address shows the green "No warnings" row above its lookalike warning. The lookalike line belongs to the address row (`AddressNoteLines`), and `RiskBanner` counts only `review.warnings` (`ReviewScreen.kt`).

Two texts in the screenshot tests are not produced by any production code, so no frame shows them: the caution "This address has never received a transaction on this network." (`Group1Fixtures.kt`, code `evm.first-receipt`; the sample was rendered without it, so those frames show "No warnings") and the refusal "Chain ID mismatch. The request targets chain 1, but this vault is set to chain 10143." (golden `sign_refused`, also in the debug `QrPreviewActivity`; not drawn). The golden `tx_review_native` and the foundation frames of SIGN-3 still show the first one.

## 3. Colour Tokens
Values from `ClearAirColors.kt`, as the foundation lists them. Warning, error and lookalike washes are the tone at 16% over `--bg`.

| token | light | dark | use here |
|---|---|---|---|
| --bg | #FBF6EC | #151317 | page |
| --sheet | #FFFDF8 | #1F1C22 | decode failure pill |
| --raised | #F2ECE0 | #2A262E | disabled capsule, message and calldata block, scan status note, info note |
| --line | #E6DDCC | #36313B | row dividers, chip outline |
| --ink | #2B2530 | #F5EFE4 | text, scan progress fill |
| --ink2 | #665E6B | #ABA3AE | labels, captions |
| --pri | #2B2530 | #FBF6EC | Hold to Sign ready, capsules |
| --onpri | #FBF6EC | #2B2530 | label on --pri |
| --spark | #F2A14A | #F2A14A | hold fill, caution wash, backspace key |
| --sparkt | #94500C | #F2A14A | caution title and icon, testnet |
| --blue | #2A56A8 | #8DBBFF | Address Book name |
| --rose | #B3261E | #FF8A80 | danger and block warnings, refusal |
| --gain | #166B35 | #4CC07A | own-account name, "No warnings" |

Two surfaces are the same in both themes (foundation kit):

| surface | colour |
|---|---|
| scan viewport | #000000 |
| QR card | #FFFFFF |

Text on the hold fill is #2B2530 on --spark (contrast 7.07, both themes). The unfilled part keeps --onpri on --pri (13.83).

## 4. Type Roles
Foundation section 2. Each element below uses exactly this role.

| element | role | family | weight | size sp | line sp |
|---|---|---|---|---|---|
| topbar-title | topBar | Archivo 114 | 700 | 18 | 21 |
| network | titleL | Archivo 114 | 700 | 20 | 25 |
| question | titleL, weight 400 | Archivo 114 | 400 | 20 | 25 |
| section-title | titleL | Archivo 114 | 700 | 20 | 25 |
| party-name | rowTitle | Archivo 114 | 600 | 15 | 20 |
| warn-title | rowTitle | Archivo 114 | 600 | 15 | 20 |
| warn-body | small | Archivo 92 | 400 | 13 | 18 |
| chain | caption | Archivo 92 | 400 | 12.5 | 17 |
| hint | caption | Archivo 92 | 400 | 12.5 | 17 |
| caption | caption | Archivo 92 | 400 | 12.5 | 17 |
| firsttime | caption | Archivo 92 | 400 | 12.5 | 17 |
| field-value | rowValue, weight 400 | JetBrains Mono | 400 | 14 | 20 |
| address | address | JetBrains Mono | 400 | 13.5 | 20 |
| reason | body | Archivo 92 | 400 | 15 | 22 |
| status | small | Archivo 92 | 400 | 13 | 18 |

Eyebrow (11 over 14 sp, 600, capitals) only for the party and block labels From, To, Contract, Network and Calldata. Every other label is a decoded name and keeps its signed case (`destination (string)`, `spender`), in the small role.

## 5. Components

| component | code today | signature (unchanged) | look |
|---|---|---|---|
| Top bar | DetailTopBar.kt:45 | DetailTopBar(...) | foundation; the title wraps, never cut |
| Review header | ReviewBlocks.kt:89 | ReviewHeader(network, testnet, chainDetail, account, wallet, address, addressLogo, ...) | network logo 18 dp, name, testnet tag; hairline fact rows; address |
| Summary sentence | ReviewBlocks.kt:182 | ReviewSummary(sentence, facts, modifier, icon) | titleL weight 400; amounts mono; names in their role colour |
| Fact row | ReviewBlocks.kt:211 | ReviewFactRow(label, value, mono, modifier, valueColor) | label left, value right, hairline, 6 dp above and below; value of more than 22 characters goes under its label |
| Field | ReviewBlocks.kt:247 | ReviewField(label, value, logo, notes, ...) | short value: as a fact row; long value: label over value, wraps at any character |
| Message block | ReviewBlocks.kt:286 | MessageBlock(label, text, modifier, lines) | --raised, radius 16 dp, padding 12 and 14 dp, mono 400 |
| Step | ReviewBlocks.kt:326 | ReviewStep(number, text, modifier) | number --ink2, 12 dp gap, body, 12 dp below |
| Risk banner | ReviewBlocks.kt:364 | RiskBanner(items, modifier) | wash by level: caution --spark, danger and block --rose, info --raised; radius 16 dp; icon 18 dp; no border |
| Checkbox row | ReviewBlocks.kt:416 | AckCheckbox(label, checked, onCheckedChange, modifier) | 48 dp row, box 20 dp, radius 5 dp, 2 dp --ink2 border; ticked --pri with --onpri tick |
| Section | ReviewBlocks.kt:443 | ReviewSection(title, modifier, content) | titleL, 24 dp above the first, 20 dp above the rest |
| Address block | ReviewBlocks.kt:514 | ReviewAddress(address, notes, logo, ...) | name, address with logo and copy, notes; hairline; the app's row arrow stays on a tappable row |
| Lookalike | ReviewBlocks.kt:580 | LookalikeWarning(saved) | caution wash, radius 16 dp, sentence and the saved address |
| Bottom actions | ReviewBlocks.kt:462 | ReviewActions(hint, approvable, onApprove, onReject, ...) | pinned; hint, 52 dp hold capsule, 48 dp Reject; padding 8, 20 and 16 dp |
| Hold to Sign | HoldToSign.kt:98 | HoldToSignButton(enabled, onSign, modifier, label) | see section 6 |
| Scan frame | ScanScreen.kt:71 | ScanFrame(title, progress, statusText, onCancel, ...) | viewport radius 24 dp; 6 dp progress; status in a --raised note; Cancel capsule |
| Camera permission | QrScanner.kt:343 | ScanPermissionPrompt(refused, onAllow, onOpenSettings, modifier) | icon 48 dp, titleL, body, primary then tonal capsule |
| Decode failure | QrScanner.kt:325 | DecodeFailedNotice(modifier) | --sheet pill, 16 dp from the viewport edge |
| Signature code | ShowQrScreen.kt:25, AnimatedQr.kt:93 | ShowQrScreen(title, subtitle, parts, onDone, ...) | code image unchanged (size, error correction); white card, padding 16 dp, 16 dp from the screen edges, radius 16 dp (24 today); part chip |
| Refusal | SignRefusedScreen.kt:48 | SignRefusedScreen(reason, onDone, modifier, rows, networks) | foundation SIGN-14; call-detail block at most 320 dp high |
| Confirm password | ConfirmPasswordScreen.kt:38 | ConfirmPasswordScreen(length, busy, onKey, onBackspace, onSubmit, modifier, warning) | foundation password field, status line and keyboard colours |

## 6. Hold to Sign States
Timing, haptics and enabled rules are today's: 1200 ms linear fill, 150 ms run back, tick at press, Confirm haptic when full.

| state | when (code) | capsule | label | scale |
|---|---|---|---|---|
| off | not read to the end, a check owed, a block, or an uncovered field | --raised | --ink2 | 1 |
| ready | otherwise | --pri | --onpri | 1 |
| pressed | finger down, fill just started (1% in today's capture) | --pri with the --spark sliver | --onpri | 1 |
| holding | fill running (59% in the frames) | --pri with a --spark fill from the left | --onpri, #2B2530 over the fill | 1 |

Compose: draw the label twice in the `Box`; the second copy is clipped to the fill width. Reduced motion: the fill still runs (it is the only sign of progress); the scale change is dropped.

## 7. Screens, Top to Bottom
Gaps in dp at 411 dp.

### Transaction Review (all reviews)
1. Status bar. Top bar.
2. Padding 4 above, 20 at the sides. Network row (logo 18, gap 8); testnet tag radius 6; chain detail.
3. Gap 8: optional network row, Account or Key, Wallet, optional name note. Gap 6, "Address", address.
4. Gap 12, summary sentence. Gap 12, fact rows.
5. Gap 16, risk banner, or the "No warnings" line.
6. Sections: gap 24 (then 20), title, rows. 16 below the last.
7. Pinned: hint (when today shows one), hold capsule, Reject.
The list scrolls; the bottom actions never move. Today's fade over the cut-off edge stays.

### Scan
Top bar, 4 gap, viewport filling the space, gap 16, progress (only for an animated request) and gap 12, status note, Cancel.

### Signature, Refusal, Confirm Password
Signature: top bar, subtitle, code centred, part chip 16 below, Done pinned. Refusal and confirm: foundation SIGN-14 and the foundation password screen with a top bar.

At font scale 1.5 and over (foundation D3): the address takes the full width and the logo and copy button move under it; short addresses inside a sentence may wrap between groups; every list scrolls, bottom actions stay.

## 8. Platform Mapping, Accessibility, Motion
- Compose: foundation section 6 (`LenslyClearTheme`). No new Material role. Insets `WindowInsets.safeDrawing` as today. RTL mirrors layout; addresses, hashes and calldata stay left to right.
- TalkBack labels, order, headings, the long-press action of Hold to Sign and the QR part announcements are today's.
- Colour is never the only cue: every warning keeps its icon, count title and sentence; every name keeps its words.
- Touch targets 48 dp or more.
- Motion: foundation section 5. No new animation, no new haptic.

## 9. Measures Checked Against the Renders
`tools/spec_check.py` also checks, on every frame, that every text of today's render is in the proposed frame and nothing else is, that the named state is in view on both sides, that nothing spills sideways and that the confirm keyboard matches the code constants. It checks each row on every day frame at 411 dp that has the element. ">=" is a minimum.

| element | property | value |
|---|---|---|
| statusbar | h | 40 |
| topbar | h | >=52 |
| lock | h | 48 |
| lock | w | 48 |
| hold | h | 52 |
| reject | h | 48 |
| copy | h | 48 |
| copy | w | 48 |
| warning | radius | 16 |
| warning | pt | 12 |
| warning | pl | 14 |
| lookalike | radius | 16 |
| error | radius | 16 |
| message-block | radius | 16 |
| message-block | pl | 14 |
| statusbanner | radius | 16 |
| ack | h | >=48 |
| checkbox | h | 20 |
| checkbox | w | 20 |
| checkbox | radius | 5 |
| progress | h | 6 |
| viewport | radius | 24 |
| back-to-wallet | h | 52 |
| cancel | h | 52 |
| done | h | 52 |
| field | h | 56 |
| field | radius | 16 |
| key | radius | 10 |
| address | fs | 13.5 |
| address | lh | 20 |

Other numbers named above.

| use | dp |
|---|---|
| variants | 411 by 914, 360 by 800 |
| status bar | 40 |
| logo | 16, 18 |
| gaps | 4, 6, 8, 12, 16, 20, 24 |
| capsule, row | 52, 48 |
| radii | 5, 6, 16, 24 |
| key label at 200% (frames, phone) | 44, 35 |
| QR card padding, edge | 16 |
| icon | 18, 48 |
| box, progress, border | 20, 6, 2 |
| padding | 14 |
| block max height | 320 |

| type | sp |
|---|---|
| eyebrow | 11, 14 |

## 10. Foundation Gaps
Built in this folder; the foundation was not edited. Hold to Sign fill (amber), checkbox, scan viewport and QR card come from the foundation components `kit_hold`, `kit_checkbox`, `kit_scanframe` and `kit_qr` (delta 2026-12-11); the viewport is black, 24 dp.

1. No message block, step row or call-detail block.
2. No camera permission screen.
3. `address()` in `gen.py` always draws the Monad logo; this area draws the request's network logo.
4. The foundation's SIGN-3 frame sets sans fee values ("52.5 gwei") in mono. The app sets them in sans (`ReviewScreen.kt`, `fact()`); this area follows the app.
5. Text at 200%: `gen.py` scales text linearly (22 sp becomes 44 dp). Android 14 and later scale large text less (today's renders: about 35 dp), so the proposed side of the 200% frames, key labels included, looks larger than on a phone. It is kept to match the foundation frames and is the harsher test. Key rectangles match today's constants.

## 11. Rule Conflicts Resolved
1. Capital eyebrows against signed field names: capitals only for From, To, Contract, Network, Calldata.
2. `HoldToSign.kt` has no press scale: pressed and holding are drawn without one. The foundation component `kit_hold` carries scale 0.98; this area takes it out.
3. A logo for every chain against the networks "Hyperliquid Mainnet" and an unknown network having no bundled logo: they keep today's letter mark. Not checked whether the bundled HyperEVM mark is also right for Hyperliquid.
4. Today's sentence keeps short addresses on one line; at 200% they cannot fit, so they wrap between groups.
5. The project rule "no clipped text": long review titles and the erase warning wrap where today they are cut.

## 12. What Changes
| item | today | proposed |
|---|---|---|
| Look | Lumen | Clear Air foundation |
| Network logo on review | none (name only) | the network's logo before the name |
| Labels of From, To | sentence case | capital eyebrow |
| Fact and short field rows | no divider; fields stacked | hairline rows, label left, value right |
| Warning banner | outlined, 12% fill | 16% wash, no border |
| Hold fill | primary (amber) over ink | amber over ink, label drawn dark over the fill |
| Cancel, Done, Back to Wallet | tonal capsule | primary capsule (foundation) |
| Signature code card corner | 24 dp | 16 dp |
| Open Settings | amber | primary capsule (foundation) |
| Long titles, erase warning at 200% | cut | wrap |
| Copy | none | none |
| Behaviour | none | none |

## 13. Shared with Lumio, and Distinct
| item | shared | distinct in Lensly | reason |
|---|---|---|---|
| Palette, fonts, type scale, radii, capsule | yes | | one family |
| Address grouping and 13.5/20 | yes | | the same address must read the same in both apps |
| Chain logos | yes | | same bundled drawables |
| Review | sentence, then rows | every decoded field on screen, read-to-end gate | the vault is the last check |
| Warnings | wash and icon | counted banner with checkboxes, refusals | only the vault refuses |
| Hold to Sign | | yes | only the vault signs |
| Scan | viewport and status | no gallery, no torch change | air-gapped signer |
| Codes | animated parts | centre of the flow | the only way out of the phone |

## 14. Ideas Not Adopted
Dropped from the Clear Air proposal because each changes behaviour, content or copy: close button on review; a short question without the addresses; dimmed middle address groups; "I checked all ten groups" checkbox; lookalike comparison with highlighted groups, its explanation and checkbox; "Keep Holding" label; haptic changes; "Lensly Didn't Sign This"; "Show the Raw Request" (SIGN-15, not in the app); "Back to Home"; "Save to Address Book" after signing or on a code that is not a request; hiding fields behind a details fold.
