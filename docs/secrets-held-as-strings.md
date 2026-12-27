# Secrets Held as String

A `String` cannot be zeroed. It stays in memory until the runtime reuses the space, which the app does not control. AirVault keeps secrets in byte and character arrays that it zeroes. This page lists the places where the app code holds a secret as a `String` instead. A change that adds or removes such a place updates this page.

A secret here is a password, a recovery word, a passphrase, a private key, the dice or coin input of a new wallet, or a data provider key. Public data, such as addresses and extended public keys, is not listed. Other objects that cannot be zeroed, such as a `BigInteger`, are not covered.

Each entry gives one of two reasons:

- **Interface:** Android, Compose or a library takes or returns a `String`, so one is made whatever the app holds.
- **App code:** no interface requires it. A type or a signature of the app takes a `String`, and using an array there needs a code change.

## Lensly

| Secret | Where it is a String | Why it is not a zeroed array |
|---|---|---|
| Recovery words of a new wallet, on screen | `Mnemonic.get` (`shared/src/main/java/app/lensly/core/wallet/Mnemonic.kt`) makes one per read, for `MnemonicDisplayScreen.kt`, `CeremonyResultScreen.kt` (the last word), `MnemonicQuiz.kt` and `MnemonicConfirmScreen.kt` | **Interface.** Compose `Text` draws a `String`. Between reads the words stay in the arrays of the `Mnemonic`, which `wipe` zeroes |
| Recovery words you type to restore, and the word being typed | `RestoreRoute` (`app/src/main/java/app/lensly/ui/navigation/WalletRoutes.kt`), `RestoreEntryScreen.kt` and `Bip39Autocomplete`, which matches the typed letters against the word list | **Interface.** Each typed word is drawn on screen. The route also keeps them as a list of Strings between draws |
| Dice rolls and coin flips | `EntropyRoute` (`ui/navigation/CreateRoutes.kt`), `DiceEntryScreen.kt`, `WalletDraft.mixInput`, `EntropyMixer.mix` | **App code.** The input grows as a `String`, a new one for each entry, and the screen draws the newest entries. The entries alone do not give the words: they are hashed with the phone's randomness |
| Passphrase, from entry to storage | `PassphraseEntry.submit` makes it when the two entries match. Then `WalletDraft.passphrase`, `WalletStore.create`, its fingerprint step and `WalletRecords.encodeSecret` | **App code.** The draft and the writer take a `String`. While you type, it is in arrays, and it is not drawn |
| Recovery words, on the way to storage | `WalletDraftViewModel.save` copies them to a list. `WalletStore.create` and `WalletRecords.encodeSecret` write them with `DataOutputStream.writeUTF`. The Decoy Vault's new words go the same way | **App code.** The writer takes a list of Strings. Reading a stored secret back uses character arrays |
| Recovery words, passphrase or private key that you ask to see | `VaultRevealPorts.kt` (passphrase), `RevealedSecret` in `RevealFlow.kt` (passphrase split into words, key as hex, the text of each page), `ShowSecretScreen.kt` | **Interface.** They are drawn a page at a time. `RevealedSecret.wipe` drops the references; it cannot zero a `String` |
| Private key of a Single Key import, to write down | `KeyBackupRoute` (`ui/navigation/ImportRoutes.kt`) and `KeyBackupScreen.kt` | **Interface.** The key is drawn as hex. The key bytes are a zeroed array |

## Lumio

Lumio holds no wallet key, recovery word or passphrase.

| Secret | Where it is a String | Why it is not a zeroed array |
|---|---|---|
| App Password and Duress Password, only while you choose to show them | `ClearAirKeyboardField` (`lumio/src/main/java/app/lumio/ui/kit/ClearAirField.kt`), on `FirstRunPasswordScreen.kt` and `ChangePasswordSettingsPage.kt` | **Interface.** Compose `Text` and its screen reader description take text. A hidden field draws dots from the length only (`PasswordPagesHoldNoStringTest`) |
| Data provider API key | `ApiKeyEntry` (`ui/settings/ProviderPage.kt`), `ProviderRoutes.kt`, `DataProvidersScreen.kt`, `data/config/ProviderConfig.kt` and `ProviderConfigStore.kt`, the clients in `data/provider/` and `data/rpc/RpcPlugins.kt`, the lane key in `data/sched/Scheduler.kt` | **Interface.** The system text field and the clipboard give text, the JSON decoder returns Strings, and OkHttp takes URLs and headers as Strings |
| Server addresses that can carry a key | `baseUrl` and `chainUrls` in `data/config/ProviderConfig.kt`, the custom RPC addresses in `evm/EvmSettings.kt`, and their fields in `ui/settings/` | **Interface.** The same as for the API key |

## Held in Arrays

For comparison, these are not held as a `String` by the app code:

- The App Password and the Duress Password while you type them and while they are checked, in both apps, except in a Lumio field that you chose to show (`PasswordBuffer`, `CharArray`).
- A private key while you type it (`PasswordBuffer`, `PrivateKey.parse`).
- The words and the passphrase as read back from storage (`WalletRecords`), and the BIP39 seed and private keys that Lensly signs with (`ByteArray`).
