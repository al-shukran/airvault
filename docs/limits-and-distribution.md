# Limits and Distribution

This page covers who AirVault is a poor fit for, what the entry gesture protects, how a vault is erased, what the Duress Password does and does not do, what survives when a vault is erased, and how Lensly reaches a phone. Each claim points to the code or to a platform document. Claims we could not support are left out.

## Who AirVault Makes Less Safe

For most people, a hardware wallet is safer and simpler than AirVault. A hardware wallet is one device built to hold keys and sign. AirVault needs two phones, a sideloaded APK and QR codes in both directions (`README.md`). A hardware wallet from a maker you can check avoids most of that work. If you can use one, use it.

AirVault is a poor fit if any of these apply:

- You are not comfortable installing and checking APKs yourself. Lensly is only distributed as a sideloaded APK, and nothing checks the file for you. See [Installing and Updating](#installing-and-updating).
- You have only one phone. Lensly must stay on a phone that never connects to a network, and Lumio needs a connected phone. If both run on one phone, the phone that holds your keys is online.
- You cannot keep the Lensly phone offline all the time, for example because you need it for daily messages, banking or two-factor codes.
- You may need help recovering. Lensly erases the vault when it cannot verify the vault's state, and when you reach the wrong-password limit you chose (`README.md`, `vault/src/main/java/app/lensly/core/vault/Vault.kt`). The app cannot bring back an erased vault. Your recovery phrase is what restores a wallet.
- A capable adversary with physical access or forensic tools is among the people you need to protect against. The threat model is tested by a project-run playbook, [auditing-airvault.md](auditing-airvault.md). This repository records no independent audit, and the playbook lists assumptions the team does not control.

If you still choose AirVault, keep a separate recovery phrase for every wallet, and keep the Lensly phone offline. [Recover your wallet with a Ledger](recover-with-ledger.md) shows how a Lensly wallet can move to a hardware wallet.

## What the Entry Gesture Protects

Lensly and Lumio start as a camera. The Hidden Entry Gesture, a sequence of touches on the camera, opens the way to the rest of the app.

The gesture keeps that way out of sight of someone who picks up the phone and sees a camera. It protects nothing else. **The Hidden Entry Gesture is not a password.**

- It opens only the password screen, or the first setup when there is no vault. It unlocks nothing and encrypts nothing (`vault-gate/src/main/java/app/lensly/ui/navigation/CoverNavHost.kt`, `HiddenArea.kt`).
- There are only four gestures to choose from in Settings, and their source is public (`shared/src/main/java/app/lensly/ui/camera/EntryGesture.kt`). Someone who watches you can repeat it.
- Wrong tries are not counted, delayed or limited (`shared/src/main/java/app/lensly/ui/camera/ViewfinderGestures.kt`).
- The choice is stored unencrypted, because the app reads it before any unlock (`shared/src/main/java/app/lensly/app/EntryGestureStore.kt`).
- With a screen reader or Switch Access, the camera offers the same entry as an action named Camera options ([accessibility](accessibility.md)).
- It does not hide that the app is installed. See [Residual Traces](#residual-traces).
- It does not lock an open app. Lensly locks when you leave it and comes back as the camera. Lumio's Auto-Lock is After 30 Minutes until you change it: before then, switching to another app keeps Lumio unlocked, and it comes back where you left it, with no camera and no password. Choose Immediately under Settings, Security, Auto-Lock to change that (`lumio/src/main/java/app/lumio/data/config/LockSettings.kt`, `CoverNavHost.kt`).

Your App Password is what protects the vault.

## How a Vault Is Erased

The app cannot bring back an erased vault. To get a wallet back, you need its recovery phrase or private key, and its passphrase if you set one. Every erase below, except the one by the Duress Password, removes the whole vault: the Decoy Vault and the photos and videos taken with the app go with it.

You can erase it yourself:

- **Wipe the Vault** (Lensly: Settings, Wipe). It asks for the App Password, then for a confirmation. It erases every wallet and the App Password, and sets the Hidden Entry Gesture back to the default (`app/src/main/java/app/lensly/ui/navigation/ShredRoutes.kt`, `vault-gate/src/main/java/app/lensly/ui/flow/WipeVaultPorts.kt`).
- **Reset Lumio** (Lumio: Settings). **It asks for no password**, only a checked box and a confirmation, so anyone who has Lumio unlocked can do it. It erases pairings, settings, cached balances, history and the in-app browser's website data, and keeps the Hidden Entry Gesture. Lensly and your keys are not affected (`lumio/src/main/java/app/lumio/LumioReset.kt`, `lumio-gate/src/main/java/app/lumio/gate/LumioGate.kt`).

The app erases it:

- When you reach the wrong-password limit: the number you chose in Lensly (10 by default), and 10 in Lumio. Every place that asks for the password counts toward it.
- When the screen lock prompt on the last allowed try is cancelled or fails, or a hardware step on that try cannot finish, even with the right password.
- When it cannot verify the vault's state, for example after a storage fault or a power cut, or when the vault's Keystore key is gone. This happens before your password is checked.
- When a Duress Password setup fails while it writes the second vault's records, and that half-made vault cannot be removed.
- When you unlock with the Duress Password (below).

The rules for the last four are in `vault/src/main/java/app/lensly/core/vault/Vault.kt`.

## The Duress Password

A Duress Password is an optional second password, for when someone forces you to unlock your phone. **Unlocking with it erases your real vault and opens a Decoy Vault in its place. This cannot be undone** (`vault/src/main/java/app/lensly/core/vault/Vault.kt`, `unlock`).

You set it in Lensly under Settings, Duress Password, and remove it with Remove Duress Password. You set it in Lumio at first setup, or under Settings, Security, Duress Password. Lumio has no way to remove it; setting it again replaces it. It must pass the same rules as the App Password and differ from it.

After the unlock you have:

- **In Lensly:** one new wallet, Everyday, with 24 random words that share nothing with your wallets, and a copy of your settings. None of your wallets or addresses (`app/src/main/java/app/lensly/app/DecoyVault.kt`). You cannot add anything to it beforehand.
- **In Lumio:** an app with no pairing and default settings. Your pairings, cached data, history and website data are removed (`lumio/src/main/java/app/lumio/DuressPassword.kt`, `lumio/src/main/java/app/lumio/LumioApp.kt`).
- **No Duress Password.** Set a new one if you still need it.

Its limits:

- **It erases. It does not move funds.** Your coins stay on the chain, and anyone with your recovery phrase or private key, and the passphrase if you set one, can still spend them. Store them safely before you rely on it.
- **The decoy is thin.** A new wallet with no history, or an empty app, may not convince someone who knows what you hold.
- **Only unlocking erases the real vault.** Where the app asks for your password again after you are in, the Duress Password counts as a wrong password. On the last allowed try, that erases both vaults.
- **A Failure Delay blocks it too.** No password is checked until the delay ends. The delay and the erase count are shared with the App Password.
- **Photos and videos stay.** The Decoy Vault gets a copy of everything you took with the camera, including shots taken before you set the password (`shared/src/main/java/app/lensly/ui/camera/PhotoStore.kt`, `Vault.kt`). Delete what must not be seen.
- **Biometric unlock goes around it (Lumio).** With Device Protection on, your fingerprint or face opens your real vault with no password, so someone who can force that does not need a password. Turn it off if you rely on the Duress Password. After a Duress unlock it stays on and opens the decoy (`vault/src/main/java/app/lensly/core/vault/BiometricUnlock.kt`, `Vault.kt`).
- **Lumio shows whether one is set.** The Security page reads Set or Not Set to anyone who has Lumio unlocked (`lumio/src/main/java/app/lumio/ui/settings/SettingsPages.kt`).
- **A failed setup can leave it set.** If a failed setup could not record that it still has to be undone, and the app ends before your vault is next unlocked, the new Duress Password can stay set (`vault/src/main/java/app/lensly/core/vault/Vault.kt`, `installDecoy`).
- **Each app has its own.** Using it in Lensly changes nothing on the Lumio phone, which still holds pairings to your real accounts. Set one in Lumio too if you need it there.
- **Traces can remain.** The erase has the limits in [Residual Traces](#residual-traces).

## Residual Traces

Erasing a vault deletes the vault's data. It does not remove every trace that the phone held one. These traces can survive an erase:

- **The app.** The installed app keeps its package name and its launcher icon. Android records the first install time and the last update time of each app (`PackageInfo.firstInstallTime` and `lastUpdateTime`). Erasing the vault does not uninstall the app.
- **Usage history.** Android places each app in an App Standby Bucket based on how recently and how often it is used. Anyone with adb access can read the bucket with `adb shell am get-standby-bucket <package>` ([App Standby Buckets](https://developer.android.com/topic/performance/appstandby)).
- **Recents.** AirVault turns off recents screenshots for its screens (`shared/src/main/java/app/lensly/ui/SecureWindow.kt`).
- **Storage remnants.** On erase, AirVault deletes the Keystore keys first, then overwrites each vault file with random bytes before it deletes the file (`Vault.kt`, `wipeVault`). On flash storage, an overwrite may not reach every old block, because the controller remaps writes. NIST gives the same warning for overwriting wear-levelled flash ([NIST SP 800-88 Rev. 1 bulletin](https://csrc.nist.gov/files/pubs/shared/itlb/itlbul2015-02.pdf)). The overwrite is therefore not a guarantee. What matters is key deletion: the vault's key material is sealed under Keystore keys, so leftover bytes are meant to be unreadable without them. The app cannot prove that a deleted key stays deleted (`FailureStore.kt`).
- **Backups you make.** Lensly's data is excluded from Android cloud backup and device transfer (`allowBackup` is false, and `app/src/main/res/xml/data_extraction_rules.xml` excludes the app's data domains). A copy made by another tool, such as a full image of the phone, is outside those rules.
- **Lumio's network use.** Lumio sends the addresses it checks to RPC providers, block explorers and price services such as CoinGecko and DefiLlama. Those services see the addresses and your IP address. Anyone on the network path can see which hosts you contact, through DNS and the TLS server name field ([RFC 6066, section 3](https://www.rfc-editor.org/rfc/rfc6066)).
- **Lumio's check for Lensly fixes.** A build of Lumio that holds a key for the list of Lensly's security fixes asks GitHub for that list once each time you unlock it (`lumio/src/main/java/app/lumio/update/SafeVersionFile.kt`). GitHub sees your IP address and the time. The request carries no address, no wallet and no version: Lumio compares the versions on the phone. Lumio holds such a key from 2.2.0. While no list is published, GitHub answers that the file does not exist and Lumio shows no warning. The signed list of Lensly fixes has no expiry. Lumio warns from the last list it verified. A newer list that does not arrive, or does not verify, raises no warning, so a blocked request leaves the warning as it was.
- **Lumio's marketplace.** Opening Explore sends every account address to Hyperliquid and Lighter. A site that you open in Lumio's browser sees the address that you connect to it and your IP address. A listing is not a safety check: it says that a site passed Lumio's test, not that the site is safe. A listed trading site that you allow may keep a limited trading key in Lumio's browser. That key can trade for your account without Lensly, and those trades can lose your funds.
- **Shared receive codes.** When you share a receive code from Lumio, the app that you send it to gets the address as text and the code as an image. Erasing Lumio does not reach that copy. Lumio itself keeps the image in memory only, and drops it when Lumio locks. With Auto-lock set to Immediately, Lumio locks as you leave it for the other app, so that app may get no image (`lumio/src/main/java/app/lumio/ui/receive/ReceiveShareProvider.kt`).
- **QR codes.** A code shown on either screen can be photographed with another camera. Lensly's pairing codes carry only public keys (`shared/src/main/java/app/lensly/app/export/PairingExport.kt`), but they show the addresses of your accounts. A signing request shows the transaction it asks you to sign. The Android reference for `FLAG_SECURE` covers screenshots and non-secure displays, not a photo taken with a second camera ([WindowManager.LayoutParams](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)).
- **The download.** Downloading the APK from GitHub sends a request from your network to GitHub, which can see your IP address and the time of the download.

AirVault does not claim that an erased phone looks like one that never held a vault. Two open checks in [auditing-airvault.md](auditing-airvault.md) ask whether a vault can be detected: the on-disk file names and the app's other stored data. Neither check is settled.

## Installing and Updating

Lensly is not on Google Play. It has no account, no push service and no update check. It reaches a phone only as a signed APK from GitHub Releases, or as a build you make from source.

- Lensly's manifest requests no `INTERNET` permission, and it removes `ACCESS_NETWORK_STATE`, which a library would otherwise add (`app/src/main/AndroidManifest.xml`). The release workflow fails if either permission is in the APK (`.github/workflows/release.yml`). Lensly cannot open a network connection, so it cannot check for updates. Its catalog updates arrive as signed packages on removable storage (`shared/src/main/java/app/lensly/core/registry/update/RegistryUpdate.kt`).
- Lumio is released the same way, and it does use the network.
- Each release publishes the APK and `SHA256SUMS`, a build provenance attestation, and the APK and signing-certificate SHA-256 digests in its notes (`docs/releasing.md`).

To install Lensly:

1. On an online computer, download the APK and `SHA256SUMS` from the release page.
2. Check the APK's hash against `SHA256SUMS`: `shasum -a 256 <apk>` on macOS, or `sha256sum <apk>` on Linux.
3. Check the signing certificate with `apksigner verify --print-certs <apk>`, from the Android SDK build-tools. Compare the certificate SHA-256 digest with the one in the release notes.
4. Move the APK to the offline phone by USB with `adb install <apk>`, or by file copy and a normal install. To update, uninstall the old version first (`adb uninstall app.lensly`, or in Android settings), then install the new APK.

A hash from the same release page shows that the file matches that page. It does not show who signed the file. Only the certificate digest, compared with the digest of an earlier release you installed, shows that the signing key is the same.

For updates:

- Android installs an update only if it is signed with the same certificate as the installed app. A different certificate is refused ([Android app signing](https://developer.android.com/studio/publish/app-signing)).
- Lensly is air-gapped, so an update is a fresh install. Uninstall the old version first. Its stored data does not carry over, because Lensly has no in-place upgrade.
- Lumio updates signed with the same key keep Lumio's data. `adb install -r` says so: it reinstalls "an existing app, keeping its data" ([adb reference](https://developer.android.com/tools/adb)).

### Keeping Android Open

An offline app depends on sideloading staying possible. If Android stopped people from installing apps outside Google Play, Lensly could not be installed on a phone without a store account.

Google has announced developer verification for sideloaded apps. Its 19 March 2026 post describes an advanced flow for experienced users who want to keep installing apps from unverified developers. The flow needs developer mode, a restart, and a one-day wait before you confirm with a biometric or PIN. It is a one-time process ([Android Developers Blog](https://developer.android.com/blog/posts/android-developer-verification-balancing-openness-and-choice-with-safety)). Check [the developer verification page](https://developer.android.com/developer-verification) for the current schedule.

If Android requires developer verification for sideloaded apps, AirVault will register its signing identity with Android rather than move to Google Play.

Obtainium applies to Lumio only, the companion app on the online phone. It can track Lumio's GitHub releases and install their APKs. It is an optional way to update Lumio, and the checks above are then yours to make for each update.

Never install Obtainium, or any other app that checks for updates over a network, on the Lensly phone. Lensly is updated only by manual sideload transfer: follow the steps above, then uninstall the old version and move the APK to the offline phone over USB with `adb install`, after the hash and signing-certificate checks pass.
