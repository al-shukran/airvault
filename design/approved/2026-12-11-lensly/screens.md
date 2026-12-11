## Missing designs list (for the new design round)
Format: id | screen | file | screenshots

**Cover and gate**
- CAM-1 | Camera cover | CameraScreen.kt:116 | camera_viewfinder_controls
- CAM-2 | Camera permission request/refused | CameraScreen.kt:116 | camera_permission_request, camera_permission_refused
- CAM-3 | Camera unavailable | — | camera_unavailable
- CAM-4 | Capture failed | — | camera_capture_failed
- CAM-5 | Video cover (C2) | — | no screenshot
- CAM-6 | Gallery | GalleryScreen.kt:76 | gallery_empty
- CAM-7 | Gesture moment (C4) | — | no screenshot
- GATE-1 | Create app password | CreatePasswordScreen.kt:74 | create_password_screen, _enter_empty, _enter_hint, _enter_too_short, _enter_too_weak, _mismatch, _confirm, _creating
- GATE-2 | Repeat password | ConfirmPasswordScreen.kt:38 | confirm_password, confirm_password_checking
- GATE-3 | Unlock | UnlockScreen.kt:47 | unlock_screen, unlock_idle, unlock_unlocking
- GATE-4 | Wrong password and delay | — | no screenshot (failure_cap_password is settings)
- GATE-5 | Vault erased | — | no composable (CoverNavHost.kt:106)
- GATE-6 | Unavailable | UnavailableScreen.kt:27 | unavailable_screen, unavailable_vault
- GATE-7 | Unreadable app or wallet | AppUnreadableScreen.kt:80 | app_unreadable, app_unreadable_night, wallet_detail_unreadable_app(+night), wallets_unreadable_app(+night)

**Onboarding and create or restore**
- ONB-1 | Empty home | WalletHomeScreen.kt:98 | home_first_run, home_no_wallets
- ONB-2 | New wallet start | WalletStartScreen.kt:39 | wallet_start_screen
- ONB-3 | Seed ceremony | CeremonyChoiceScreen.kt:37 | ceremony_choice, ceremony_choice_expanded
- ONB-4 | Dice entry | DiceEntryScreen.kt:108 | dice_entry_empty, _shuffling, _below_minimum, _minimum_reached, _full_strength
- ONB-5 | Coin entry (no separate composable found) | — | coin_entry_empty, _shuffling, _minimum_reached
- ONB-6 | Skip warning | SkipWarningScreen.kt:21 | skip_warning_screen
- ONB-7 | Ceremony result | CeremonyResultScreen.kt:25 | ceremony_result
- ONB-8 | Words display | MnemonicDisplayScreen.kt:36 | mnemonic_display_screen
- ONB-9 | Words check | MnemonicConfirmScreen.kt:28 | mnemonic_confirm_question, mnemonic_confirm_wrong_word
- ONB-10 | Restore words | RestoreEntryScreen.kt:77 | restore_empty_screen, restore_suggestions_screen, restore_longest_words_screen (+font 1.3), restore_invalid_checksum_screen, restore_no_match_screen, restore_complete_screen
- ONB-11 | Passphrase | PassphraseScreen.kt:65 | passphrase_ask_screen, passphrase_enter_screen, passphrase_empty_enter_screen, passphrase_mismatch_screen
- ONB-12 | Ledger passphrase warning | — | passphrase_ledger_warning_screen
- ONB-13 | Passphrase backup | PassphraseBackupScreen.kt:26 | passphrase_backup_screen
- ONB-14 | Name wallet | WalletNameScreen.kt:67 | wallet_name_empty_screen, wallet_name_typed_screen, wallet_name_full_screen
- ONB-15 | Private key entry | KeyEntryScreen.kt:57 | key_entry_empty, key_entry_typing, key_entry_refused
- ONB-16 | Key address preview | KeyEntryScreen.kt:126 | key_address
- ONB-17 | Key backup | KeyBackupScreen.kt:47 | key_backup_copied, key_backup_not_copied
- ONB-18 | Registry import (catalog) | RegistryImportScreen.kt:85 | registry_import_idle, _checking, _installed, _refused, _refused_newer_lensly(+night)

**Home and wallets**
- HOME-1 | Home | WalletHomeScreen.kt:98 | home_two_wallets(+night), home_five_wallets, home_readiness, home_backup_needed(+many)
- HOME-2 | Old chart and collage (Lumen) | — | home_chart_app, home_chart_empty, home_chart_status, home_chart_week, home_collage_still
- HOME-3 | Wallet pickerand WalletContextSheet | WalletsScreen.kt:28 ; WalletCards.kt:212 | wallets_five_wallets, wallets_unreadable_app(+night)
- HOME-4 | Wallet page | WalletDetailScreen.kt:89 | wallet_detail_apps, wallet_detail_single_key, wallet_detail_unreadable_app(+night)
- HOME-5 | Wallet options sheetand OptionsSheet (351) | WalletDetailScreen.kt:287  | no screenshot
- HOME-6 | Manage apps | WalletAppsScreen.kt:32 | no screenshot
- HOME-7 | Uninstall dialog | WalletAppsScreen.kt:83 | no screenshot
- HOME-8 | App options sheet | WalletAppParts.kt:182 | no screenshot
- HOME-9 | Ethereum accounts | EthereumAccountsScreen.kt:68 | ethereum_app_accounts(+night), ethereum_app_adding, ethereum_app_deriving
- HOME-10 | Bitcoin accounts | BitcoinAccountsScreen.kt:80 | bitcoin_app_accounts(+night), bitcoin_app_single_key
- HOME-11 | Solana accounts | SolanaAccountsScreen.kt:42 | solana_app_accounts(+night)
- HOME-12 | Algorand accounts | AlgorandAccountsScreen.kt:42 | algorand_app_accounts
- HOME-13 | Account options sheet | AccountOptionsSheet.kt:14 | no screenshot
- HOME-14 | Bulk generate | BulkGenerateScreen.kt:60 | bulk_generate_ready, _running, _empty, _failed, _refused, _bitcoin_single_key, _bitcoin_testnet
- HOME-15 | Profiles | ProfileScreens.kt:53, 150, 244 | profile_edit_account(+idle), profile_edit_wallet, profile_style_accounts
- HOME-16 | Rename accounts | RenameRoutes.kt:47 | no screenshot
- HOME-17 | Activity | ActivityScreen.kt:75 | activity_records
- HOME-18 | Wallet history | WalletHistoryScreen.kt:102 | wallet_history_records, wallet_history_empty
- HOME-19 | Record detail sheet | WalletHistoryScreen.kt:237 | no screenshot

**Address book**
- AB-1 | List | settings/AddressBookScreen.kt:37 | address_book_list(+night)
- AB-2 | Entry form add and edit | settings/AddressBookFormScreen.kt:55 | address_book_form_add(+night), address_book_form_edit(+night)
- AB-3 | Add by scanning | AddressBookRoutes.kt:135 | no screenshot

**Pairing and export**
- PAIR-1 | Wizard step 1 | PairWalletScreen.kt:403 | pair_wizard_step1_wallets
- PAIR-2 | Wizard step 2 (apps) | — | pair_wizard_step2_apps, pair_wizard_step2_single_key
- PAIR-3 | Wizard step 3 (instructions, wallet entry) | — | pair_wizard_step3_instructions, pair_wizard_step3_wallet_entry
- PAIR-4 | Pairing code, step 4 | — | pair_wizard_step4_code
- PAIR-5 | Loading | — | pair_wallet_loading
- PAIR-6 | Paired confirmation | — | no screenshot
- PAIR-7 | App password before code(checked) | PairWalletScreen.kt:241  | no screenshot
- PAIR-8 | Export accounts | AccountExportScreen.kt:61 | account_export_screen, account_export_single_key

**Signing**
- SIGN-1 | Scan | ScanScreen.kt:41 | scan_progress, scan_waiting, scan_permission_needed, scan_permission_refused
- SIGN-2 | Not a sign request | ScanScreen.kt:41 | scan_not_part_of_request
- SIGN-3 | EVM reviewand | ReviewScreen.kt:53 ; SignWalletRoute.kt:60 | tx_review_native, tx_review_to_book, tx_review_to_internal, tx_review_to_none, tx_review_to_both
- SIGN-4 | First-time address | — | tx_review_to_none (closest, not checked)
- SIGN-5 | Lookalike | ReviewBlocks.kt:580 | no screenshot
- SIGN-6 | Token approval (S6) | — | no specific screenshot
- SIGN-7 | Typed data, Hyperliquid (S7) | — | eip712_empty_array_top/end/stress (+night)
- SIGN-8 | Message (S8) | — | tx_review_message
- SIGN-9 | Bitcoin PSBT (S9) | — | bitcoin_review_multi_address, _warnings, _testnet, _blocked, _risk_marked
- SIGN-10 | Bitcoin fee warnings state | — | bitcoin_review_fee_warnings
- SIGN-11 | Solana (S10) | — | solana_plain_transfer, solana_spl_transfer_checked, solana_spl_unknown_program
- SIGN-12 | Algorand (S11) | — | algorand_review_usdc_transfer, _opt_in, _opt_out, _clawback, _unknown_asset
- SIGN-13 | Signature code (S12) | ShowQrScreen.kt:25 | show_qr_single, show_qr_animated
- SIGN-14 | Refused (S13) | SignRefusedScreen.kt:48 | sign_refused, sign_refused_proxy, sign_refused_unknown_request(+night)
- SIGN-15 | Show the raw request (S13) | — | no composable
- SIGN-16 | Hold to sign both | SignWalletRoute.kt:158 | lensly_cancel_eth(+stress), lensly_cancel_btc(+stress), lensly_cancel_sol(+stress), lensly_cancel_algo(+stress)
- SIGN-17 | Presigned cancels (EVM, BTC, SOL, ALGO) | — | presign_lensly, presign_btc, presign_sol, presign_algo (+end, +stress)
- SIGN-18 | Permit2 and v4 swap banners | — | ur_permit2_* (12), v4_swap_* (12)
- SIGN-19 | Strip screens, unidentified composable | — | strip_o1_deadline, strip_o2_destination, strip_o3_text (+night, +stress)
- SIGN-20 | Review states with no design | — | tx_review_blocked, _outside_registry, _router_leftover, _whitelisted(+params, +proxy), _nested, _move_to_hypercore, _move_to_hyperevm, _aave_supply, _ur_steps(+other)

**Settings and secrets**
- SET-1 | Settings root | SettingsScreen.kt:73 | settings_loaded, settings_loading
- SET-2 | Change app password | ChangePasswordScreen.kt:99 | change_password_current, _mismatch, _refused, _checking, _changing, _changed
- SET-3 | Duress password set | ChangePasswordScreen.kt:99 | duress_password_current, duress_password_new
- SET-4 | Remove duress | ShredRoutes.kt:79 | no screenshot
- SET-5 | Wrong passwords (failure cap) | FailureCapScreen.kt:83 | failure_cap_choose(+night), failure_cap_password(+night)
- SET-6 | Hide delay | HideDelayScreen.kt:20 | hide_delay_screen(+night)
- SET-7 | Hidden entry gesture | EntryGestureScreen.kt:53 | entry_gesture_choice
- SET-8 | Gesture change flow | EntryGestureRoutes.kt:50 | no screenshot
- SET-9 | Proxy policy | ProxyPolicyScreen.kt:58 | proxy_policy_choose(+night), proxy_policy_password(+night)
- SET-10 | Bitcoin policy defaults | BitcoinPolicyScreen.kt:18 | bitcoin_policy_defaults(+night)
- SET-11 | Fee warnings | FeeWarningScreen.kt:23 | fee_warnings_defaults(+night)
- SET-12 | Networks | NetworksScreen.kt:74 | networks_all(+night)
- SET-13 | Tokens | TokensScreen.kt:57 | tokens_grouped(+night)
- SET-14 | Approved contracts | ApprovedContractsScreen.kt:56 | approved_contracts_empty(+night), approved_contracts_populated(+night)
- SET-15 | Licences | ThirdPartyLicencesScreen.kt:68 | licences_screen
- SET-16 | Erase Lensly, WipeRoute | ShredRoutes.kt:56 | no screenshot
- SET-17 | Delete wallet, DeleteWalletRoute | ShredRoutes.kt:32 | no screenshot
- SET-18 | Shred progress/ ShredRoute | ShredScreen.kt:34 ; ShredRoutes.kt:91 | shred_screen
- SET-19 | Show recovery words | ShowSecretScreen.kt:52 | show_secret_password_screen, show_secret_warning_screen, show_secret_checking_screen, show_secret_words_screen, show_secret_key_screen, show_secret_passphrase_screen
