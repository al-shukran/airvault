<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/readme-banner-dark.png">
  <img src="docs/brand/readme-banner-light.png" alt="AirVault: an offline Android phone signs crypto transactions by QR code for an online companion app" width="100%">
</picture>

<h1 align="center">AirVault: Free Open-Source Air-Gapped Crypto Wallet for Android</h1>

<p align="center">
  <b>Your keys stay on a phone that never goes online.<br>Only QR codes cross the gap.</b>
</p>

<p align="center">
  <a href="https://alshukran.com/products/airvault">Website</a> ·
  <a href="https://alshukran.com/docs/airvault/">Documentation</a> ·
  <a href="https://github.com/al-shukran/airvault/releases">Download</a> ·
  <a href="#install">Install</a> ·
  <a href="SECURITY.md">Security</a>
</p>

<p align="center">
  <a href="https://github.com/al-shukran/airvault/releases/latest"><img src="https://img.shields.io/github/v/release/al-shukran/airvault" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/al-shukran/airvault" alt="License: Apache-2.0"></a>
</p>

<picture>
  <source media="(max-width: 600px) and (prefers-color-scheme: dark)" srcset="docs/brand/readme-air-gap-narrow-dark.png">
  <source media="(max-width: 600px)" srcset="docs/brand/readme-air-gap-narrow-light.png">
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/readme-air-gap-dark.png">
  <img src="docs/brand/readme-air-gap-light.png" alt="AirVault is two apps on two phones, with an air gap between them. Lumio, online, runs on your everyday phone: it builds and broadcasts transactions and never sees a wallet key. Its screen shows a transaction as a QR code. Lensly, offline, runs on a spare phone: it reviews and signs, and it has no network permission. Its screen shows the review of the same transaction, a send of 0.25 ETH. Only QR codes cross the gap: the request goes to Lensly, and the signature comes back." width="100%">
</picture>

AirVault turns a spare Android phone into a cold wallet. It supports Bitcoin, Ethereum and other EVM networks, Solana and Algorand, and works as a QR hardware wallet for MetaMask and Rabby.

> [!WARNING]
> **AirVault has no token and will never ask for your recovery phrase.**
> Read the [full scam warning](#scam-warning) before you act on any message about AirVault.

## One Signature, Start to Finish

<p align="center">
  <img src="docs/brand/readme-signing-round-trip.gif" alt="How AirVault signs a transaction: Lumio, on your everyday phone, shows a QR code. Lensly, on a phone that never goes online, scans it, and you check and sign there. Lensly shows the signature as a QR code, and Lumio scans and broadcasts it." width="640">
</p>

1. **Lumio**, online, builds a transaction and shows it as QR codes.
2. **Lensly**, offline, scans the codes, shows the review, and signs once you approve.
3. **Lensly** shows the signed result as QR codes.
4. **Lumio** scans the result and broadcasts it to the network.

## Why AirVault

<picture>
  <source media="(max-width: 600px) and (prefers-color-scheme: dark)" srcset="docs/brand/readme-review-narrow-dark.png">
  <source media="(max-width: 600px)" srcset="docs/brand/readme-review-narrow-light.png">
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/readme-review-dark.png">
  <img src="docs/brand/readme-review-light.png" alt="You sign what you read. Lensly parses each request itself and shows the review before it signs. The picture is Lensly's real review screen for a native transfer, with four numbered points. 1, network and account: named at the top, with the chain ID. 2, the request as one sentence: amount, sender and the full recipient address. 3, fees: the gas limit and the most the transaction can cost. 4, warnings: where Lensly cannot show that a call is clean, it warns. Here it warns that the address has never received a transaction on this network." width="100%">
</picture>

- **Wallet keys never touch the internet.** Lensly requests no network permission, and the release build fails if its APK requests one.
- **One vault, many chains.** Bitcoin, Ethereum and other EVM networks, Solana and Algorand each have a chain app.
- **Works with the tools you use.** Pair it with MetaMask or Rabby. Move wallets to or from a Ledger with a 24-word recovery phrase.
- **Free, on a phone you already own.** No device to buy. The code is open source under Apache-2.0.
- **Honest about its limits.** No independent audit is recorded here. [Is AirVault right for you?](#is-airvault-right-for-you) says who should use a hardware wallet instead.

## Supported Chains and Wallets

| Chain | Address layout | Works with |
|---|---|---|
| **Bitcoin** | Native segwit by default. Taproot, nested segwit and legacy are also derived. | Lumio |
| **Ethereum and EVM networks** | Ledger Live | Lumio, MetaMask, Rabby |
| **Solana** | Ledger Live | Lumio |
| **Algorand** | The Ledger Algorand app. Other wallets that use the xHD standard show different addresses. | Lumio |

<details>
<summary>Derivation paths</summary>

<br>

| Chain | Derivation path (N is the account number) | Notes |
|---|---|---|
| Bitcoin | `m/84'/0'/N'` (native segwit). Taproot is `m/86'/0'/N'`, nested segwit `m/49'/0'/N'`, and legacy `m/44'/0'/N'`. | Receive addresses use `/0/i` and change addresses use `/1/i`, where `i` is the address index. |
| Ethereum and EVM networks | `m/44'/60'/N'/0/0` | Matches Ledger Live. Works with MetaMask and Rabby. |
| Solana | `m/44'/501'/N'` | Matches Ledger Live. |
| Algorand | `m/44'/283'/N'/0/0` | Matches the Ledger Algorand app. Other wallets that use the xHD standard show different addresses. |

</details>

### Use AirVault as a QR Hardware Wallet with MetaMask and Rabby

Lensly can act as a QR hardware wallet for Ethereum accounts in MetaMask and Rabby. It exports your accounts on the Ledger Live layout in a pairing code, so both wallets show the same addresses that Lensly shows. Each transaction then follows the same round trip as above. Pairing steps are in the [documentation](https://alshukran.com/docs/airvault/).

### Recover with a Ledger

A Lensly wallet and a Ledger use the same 24-word recovery phrase, so you can move a wallet in either direction. Lensly accepts only 24-word phrases. A 12- or 15-word Ledger phrase cannot be imported. If you set a passphrase, enter the same one on the other device. A lost passphrase cannot be recovered. Follow the [Ledger recovery guide](docs/recover-with-ledger.md) for the steps.

## Install

You need two Android phones: a spare one that stays offline for **Lensly**, and your everyday one for **Lumio**. Both apps are published on [GitHub Releases](https://github.com/al-shukran/airvault/releases), with one tag per app (`lensly-v*` and `lumio-v*`). Each release includes an APK and a `SHA256SUMS` file.

Lensly is not on Google Play, and it has no update check. Install it only from a release you have verified, or build it from source.

1. Download the APK and `SHA256SUMS` for the app from its release page, on an online computer.
2. Check the hash from the folder that holds both files:

   ```bash
   shasum -a 256 -c SHA256SUMS   # macOS
   sha256sum -c SHA256SUMS       # Linux
   ```

3. Check the signing certificate with `apksigner verify --print-certs <apk>` from the Android SDK build-tools. Compare its SHA-256 digest with the one in the release notes.
4. Install Lensly on the offline phone with `adb install -r <apk>` over USB, or copy the APK and install it normally.

<details>
<summary>What the checks prove, and how updates work</summary>

<br>

A matching hash shows only that the file matches its release page. To confirm the same signing key, compare the certificate digest with one from an earlier release you installed. Android installs an update only if it has the same signing certificate, and `adb install -r` keeps the app's data.

Lumio runs on the online phone and can also be tracked with Obtainium. You check each update yourself. Never install an update checker on the Lensly phone. The [distribution notes](docs/limits-and-distribution.md#installing-and-updating) cover this in full.

</details>

## Is AirVault Right for You?

For most people, a hardware wallet is safer and simpler. AirVault is a poor fit if you:

- cannot check an APK yourself. Lensly is sideloaded only, and nothing checks the file for you.
- have only one phone. Lensly must stay on a phone that never connects to a network, and Lumio needs a connected phone.
- cannot keep the Lensly phone offline all the time, for example because you need it for messages, banking or two-factor codes.
- may need help recovering a wallet.
- face a capable adversary with physical access or forensic tools. This repository records no independent audit.

> [!CAUTION]
> **The app cannot bring back an erased vault.** Lensly erases the vault when it cannot verify the vault's state, for example after a storage fault, a power cut, or when the vault's Keystore key is gone. It does this before it checks your password, so even the right password does not save a vault in that state. A Keystore fault can also be temporary: when the phone's key service fails before the password check (while the header or the Failure Delay state is read), Lensly refuses the try without checking your password, keeps the vault, and says the key service did not answer. Reboot the phone if you can, then try your right password again; the vault opens once the Keystore answers. A Keystore fault during the password check keeps the vault too, but the try counts. On the last allowed try, a hardware step that cannot finish still erases the vault, even with the right password. Lensly also erases the vault after the number of wrong passwords you chose, or when the screen lock prompt on the last allowed try is cancelled or failed, whichever password was typed. Lumio's vault follows the same rules, with a limit of 10 wrong passwords. You can erase a vault yourself: **Wipe the Vault** in Lensly's Settings asks for the App Password, and **Reset Lumio** in Lumio's Settings asks for no password. Unlocking with a Duress Password, if you set one, erases the real vault. [How a vault is erased](docs/limits-and-distribution.md#how-a-vault-is-erased) has the details. Keep a separate recovery phrase for every wallet.

Erasing a vault does not uninstall the app or remove every trace that the phone held one. [Limits and distribution](docs/limits-and-distribution.md) lists what survives an erase.

## Scam Warning

> [!WARNING]
> **AirVault does not have, and never intends to launch, any cryptocurrency, token, coin, airdrop, ICO or presale.**
>
> Anyone who contacts you on behalf of AirVault, Lensly, Lumio or [alshukran.com](https://alshukran.com) is a scammer, 100%. This is especially true for anyone who asks for a seed phrase or recovery phrase, a private key, a password, or any kind of payment. Never share these with anyone.

## What Lumio Shares and Opens

Lumio is the online side, so it talks to servers. Read this before you rely on it.

**Balances and prices.** Lumio reads balances and prices from free public servers, and it thanks the people who run them. The [chain app table](docs/creating-airvault-apps.md#111-how-each-chain-maps-onto-the-spec) lists the providers it asks. Those servers see the addresses Lumio checks and your IP address. [Limits and distribution](docs/limits-and-distribution.md) lists what else leaks.

**The marketplace.** Lumio's Explore page opens trading, swap, lending and staking sites in a browser inside Lumio. A site is listed only after it passed Lumio's automated tests. The tests use requests written for them, not the live site, and send nothing to a network.

- Except for what an allowed trading key signs, a payment or message that you approve is signed on Lensly. Lumio shows the request that it can read and passes it to Lensly.
- A listed trading site that you allow may keep a limited trading key in Lumio's browser. That key can trade for your account without Lensly, and those trades can lose your funds. Lumio does not allow a trading key for a site that is not in its list.
- Opening Explore sends every account address to Hyperliquid and Lighter, so that Lumio can read your positions there.
- A listing is not a safety check. It says that a site passed Lumio's test, not that the site is safe.
- Ethereum and Solana sites are reached through a browser inside Lumio, which gives each site a wallet provider.

## Under the Hood

<picture>
  <source media="(max-width: 600px) and (prefers-color-scheme: dark)" srcset="docs/brand/readme-code-map-narrow-dark.png">
  <source media="(max-width: 600px)" srcset="docs/brand/readme-code-map-narrow-light.png">
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/readme-code-map-dark.png">
  <img src="docs/brand/readme-code-map-light.png" alt="Code map. Two apps sit on top, split by the air gap: Lumio, the online companion wallet, in lumio/, which never sees a wallet key, and Lensly, the offline vault and signer, in app/, where CI fails the build on an INTERNET permission. Beneath them is one code base. chains/ holds one chain app per family: Bitcoin, Ethereum and EVM, Solana and Algorand; in each, wallet builds requests for Lumio, common holds addresses and encodings, and signer parses, reviews and signs. shared/ holds crypto, UR and QR transport, the parser sandbox and the address book. core/ holds the chain-neutral interfaces and the conformance test kit. abi/ is the ABI decoder, a pure JVM module. vault/ is the vault: unlock and erase. islands/ is a small Rust core for approval, fee, vault and pairing decisions, checked with Kani." width="100%">
</picture>

- **Offline is enforced by the build.** The CI `manifest` step fails if Lensly's merged release manifest holds `INTERNET` or `ACCESS_NETWORK_STATE`, or if an HTTP client reaches its release classpath.
- **Decisions live in a small Rust core.** Kani checks the decisions in `islands/`. [Formal verification](docs/formal-verification/README.md) lists every claim with the evidence it has, including what is only tested or assumed.
- **A chain is a plug-in.** [Creating AirVault chain apps](docs/creating-airvault-apps.md) shows how a blockchain becomes a chain app, starting from `chains/_template`.

<details>
<summary>Repository layout</summary>

<br>

| Path | Contents |
|---|---|
| `app/` | Lensly, the offline vault and signer. |
| `lumio/` | Lumio, the online companion wallet. |
| `shared/` | Code both apps use: crypto, UR/QR transport, the parser sandbox, and the address book. |
| `core/` | Chain-neutral interfaces (`model`, `signer-api`, `wallet-api`) and the `conformance` test kit. |
| `chains/` | One chain app per family: `algorand`, `bitcoin`, `evm`, `solana`. `_template` is a stub to copy when a new chain is added. |
| `abi/` | ABI decoder, a pure JVM module. |
| `islands/` | Rust core for decisions, checked with Kani. |
| `benchmark/` | Macrobenchmark module that measures the installed app from outside. |
| `tools/` | Helper tools for the screen gallery, icons, registry data, and registry packages. |
| `docs/` | Chain app guide, Ledger recovery guide, and testing docs. |
| `scripts/` | CI and helper scripts. |
| `gradle/` | Gradle wrapper and version catalog (`libs.versions.toml`). |
| `licenses/` | Font licenses and third-party notices. |
| `.github/workflows/` | CI workflows. |

</details>

## Build and Test

You need a JDK and the Android SDK.

```bash
# Debug builds
./gradlew :app:assembleDebug       # Lensly
./gradlew :lumio:assembleDebug     # Lumio

# Unit tests
./gradlew :shared:testDebugUnitTest
./gradlew :app:testDebugUnitTest
./gradlew :lumio:testDebugUnitTest
```

To run one CI step locally, use `scripts/ci/run-step.sh <step>`. See [docs/testing/README.md](docs/testing/README.md) for the step names.

## Documentation

| Read | To learn |
|---|---|
| [Limits and distribution](docs/limits-and-distribution.md) | Who AirVault is a poor fit for, what the entry gesture protects, how a vault is erased, the Duress Password, what an erase leaves behind, and how a release is installed and verified. |
| [Secrets held as String](docs/secrets-held-as-strings.md) | Which passwords, recovery words, passphrases and keys are held in memory that cannot be zeroed, and why. |
| [Recover your wallet with a Ledger](docs/recover-with-ledger.md) | How to move a wallet to a Ledger and back. |
| [Creating AirVault chain apps](docs/creating-airvault-apps.md) | How a blockchain becomes a chain app. |
| [Formal verification](docs/formal-verification/README.md) | Which claims a tool checks, and which are tested, argued or assumed. |
| [Testing](docs/testing/README.md) | Test layers, CI design, and local commands. |
| [Accessibility](docs/accessibility.md) | Accepted screen-reader decisions, so audits do not re-raise them. |
| [Lensly changelog](CHANGELOG-lensly.md) and [Lumio changelog](CHANGELOG-lumio.md) | What changed in each app. |

## The Names

| Name | Meaning |
|---|---|
| **AirVault** | The air gap plus a vault. It is the project and system name, and it is never an app on the phone. |
| **Lensly** | The AirVault vault. It sees the outside world only through a lens, by scanning QR codes, and never through a network. It holds the wallet keys and signs. |
| **Lumio** | From *lumen*, the Latin word for light. It is the online side of AirVault. It shows accounts and balances, and it carries signed results out to the network. It never sees a wallet key. |

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md) before you open a pull request. It covers the CLA, changelog fragments, pull request labels, the CI gate, and local checks. Report a vulnerability as [SECURITY.md](SECURITY.md) describes.

## License

Apache License 2.0. See [LICENSE](LICENSE).

AirVault is created by [alshukran.com](https://alshukran.com).
