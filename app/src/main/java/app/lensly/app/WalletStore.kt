package app.lensly.app

import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.evm.signer.EvmSigner
import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.airvault.core.model.Curve
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.PublicKeyAccess
import app.airvault.core.signer.ScopedPublicKeyAccess
import app.lensly.BuildConfig
import app.lensly.app.export.BrotliCompressor
import app.lensly.app.export.BrotliEncoder
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingExport
import app.lensly.app.export.PairingPayload
import app.lensly.app.export.fitBytes
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcAccountSelection
import app.lensly.core.btc.claimsAccount
import app.lensly.core.btc.pathRequestAccounts
import app.lensly.core.btc.pathRequestClaims
import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcFeeThresholds
import app.lensly.core.btc.BtcNetwork
import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.lensly.core.btc.BtcSigner
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.lensly.core.btc.ScriptType
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.AccountXpub
import app.lensly.core.wallet.SingleKeyAccess
import app.lensly.core.wallet.WalletKeyAccess
import app.lensly.core.wallet.BulkPolicy
import app.lensly.core.wallet.BulkRun
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.PrivateKey
import app.lensly.ui.flow.guardedDecode
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.psbt.Psbt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.UTFDataFormatException
import java.util.Arrays

/** The mask of an unsigned 32-bit value, which a master fingerprint is when it is read as a Long. */
private const val UINT32_MASK = 0xFFFFFFFFL

/**
 * The keys a Bitcoin review reads, from [seed]: the wallet's public keys behind the core's scope check for the Bitcoin app (spec 2.2 rule 6),
 * as signing gets them in `VaultSignPorts.appSign`. A curve or path outside `bitcoinManifest.keys` throws `KeyScopeViolation` before the
 * wallet's keys see the call (#2656). The object is a `ScopedPublicKeyAccess`, not a `KeyAccess`, so the review cannot sign (#2658).
 */
internal fun bitcoinReviewKeys(seed: ByteArray): PublicKeyAccess = ScopedPublicKeyAccess(bitcoinManifest.keys, WalletKeyAccess(seed))

/** Keys for checks that read none: every read throws, so a key read added to them fails instead of opening a seed (#2977). */
private object NoPublicKeys : PublicKeyAccess {
    override fun publicKey(curve: Curve, path: Path): PublicKey = throw IllegalStateException("The key-free checks read no key.")
}

/** The name a pairing carries for a wallet that has none. */
private const val DEFAULT_PAIRING_NAME = "Lensly"

/** The records [WalletStore.meta] reads, in one batch. */
private val META_READ =
    listOf(WalletRecords.META, WalletRecords.BITCOIN, WalletRecordNames.SOLANA, WalletRecordNames.ALGORAND, WalletRecords.BASE_NAME, WalletRecords.PROFILE)

/** A Bitcoin Bulk Run refused because the wallet would keep more Bitcoin accounts than [PairingCodec.MAX_BITCOIN_ACCOUNTS]. Nothing is saved. */
class BitcoinCapReached : IllegalArgumentException("A wallet keeps at most ${PairingCodec.MAX_BITCOIN_ACCOUNTS} Bitcoin accounts.")

/** An Ethereum account refused because the wallet would keep more than [PairingCodec.MAX_ETHEREUM_ACCOUNTS]. Nothing is saved. */
class EthereumCapReached : IllegalArgumentException("A wallet keeps at most ${PairingCodec.MAX_ETHEREUM_ACCOUNTS} Ethereum accounts.")

/** A Solana account refused because the wallet would keep more than [WalletRecords.SOLANA_MAX_ACCOUNTS]. Nothing is saved. */
class SolanaCapReached : IllegalArgumentException("A wallet keeps at most ${WalletRecords.SOLANA_MAX_ACCOUNTS} Solana accounts.")

/** An Algorand account refused because the wallet would keep more than [WalletRecords.ALGORAND_MAX_ACCOUNTS]. Nothing is saved. */
class AlgorandCapReached : IllegalArgumentException("A wallet keeps at most ${WalletRecords.ALGORAND_MAX_ACCOUNTS} Algorand accounts.")

/** A request for an App that is not installed in the wallet, such as a pairing for Ethereum in a wallet without it. Nothing is saved. */
class AppNotInstalled(val app: WalletApp) : Exception("The ${app.label} app is not installed in this wallet.")

/** A pairing that needs an account of the wallet, such as Lumio's, for a wallet with no App installed. Nothing is saved. */
class NoAppsInstalled : Exception("No app is installed in this wallet.")

/**
 * The stored secret of a wallet that cannot be read: its record is there but does not open, it does not decode (a form writeUTF or the record
 * format never writes), or its words decode but make no seed. The wallet is unreadable: every screen that reads its seed shows the notice
 * that the wallet could not be read, and nothing is derived or saved. It is an [IOException], so a caller that treats any unreadable record
 * as an unreadable wallet keeps doing so.
 */
class UnreadableSecret(cause: Exception? = null) : IOException("The wallet's secret could not be read.", cause)

/**
 * A change, or a read of a profile, refused because records of a wallet that this vault holds cannot be read: the metadata, the base name,
 * the Bitcoin, Solana or Algorand record, or an account or wallet profile record the metadata names (#3187). Nothing is saved, so no write
 * replaces a record that cannot be read, and no profile reads as the default in its place. A change to a wallet or an account that is no longer
 * there is refused the same way (#3700). A screen that does not handle the refusal itself
 * shows the notice that the wallet could not be read (#3033, #3043). It is an [IllegalArgumentException] with the message such a refusal
 * always had, so a caller that handles any refused change keeps doing so, with the same text.
 */
class UnreadableWallet(message: String) : IllegalArgumentException(message)

/**
 * What a wallet's secret is. A Mnemonic wallet holds a 24-word Mnemonic and an optional Passphrase, and every account
 * derives from them. A Single Key wallet holds one imported private key. It has exactly one account, and no derivation
 * path.
 */
enum class WalletKind(val wire: Int) {
    MNEMONIC(0),
    SINGLE_KEY(1);

    companion object {
        /** The kind stored as [wire] in a record. An unknown value is refused. */
        fun fromWire(wire: Int): WalletKind = entries.firstOrNull { it.wire == wire }
            ?: throw IllegalArgumentException("Unknown wallet kind.")
    }
}

/**
 * Public facts about one wallet. None of them can spend funds.
 *
 * A Mnemonic wallet has a master fingerprint and an account public key. A Single Key wallet has neither, and both are null.
 */
data class WalletMeta(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val deviceGenerated: Boolean,
    val accountCount: Int,
    /** Master fingerprint as 8 lowercase hex characters. Null for a Single Key, which has no master key. */
    val masterFingerprintHex: String?,
    /**
     * The public account key of each account, m/44'/60'/N' for account N, in account order: one for each of the [accountCount] accounts. It is
     * enough to derive every address without the secret. Empty for a Single Key.
     */
    val accountKeys: List<AccountXpub>,
    /** The kind of secret the wallet holds. */
    val kind: WalletKind = WalletKind.MNEMONIC,
    /**
     * The wallet's name at creation, which its accounts' Auto-Names are built from. [WalletStore.meta] reads it from its own record.
     */
    val autoNameBase: String = name,
    /**
     * True when the owner has backed up the seed phrase. The create ceremony sets it once its quiz passes, a restore sets it, and so does a
     * Single Key import. A wallet with it false is asked for a backup on Home.
     */
    val seedBackedUp: Boolean = true,
    /**
     * True once the wallet's first accounts are written. [WalletStore.create] saves a Mnemonic wallet incomplete and then completes it.
     * [WalletStore.list] shows only complete wallets, and [WalletStore.dropIncomplete] removes the others when a vault opens.
     */
    val complete: Boolean = true,
    /**
     * The compressed public key (33 bytes) of a Single Key wallet's key, stored when the wallet is added, so its address is read without the
     * key (#2661). Null for a Mnemonic wallet, whose addresses come from [accountKeys].
     */
    val singleKeyPublicKey: ByteArray? = null,
    /**
     * The Apps whose own record the wallet holds: Bitcoin, Solana and Algorand each keep their accounts in a record of their own, and this
     * set is written with it. A record of an App not in the set is absent, whatever its file holds. A record of an App in the set that does
     * not open or does not decode cannot be read, and never reads as a record with no accounts: an erased record and one that does not open
     * are both random bytes on disk (see [app.lensly.core.vault.WalletFolder], #3044). Ethereum keeps its accounts in this record, so the set
     * never holds it.
     */
    val appRecords: Set<WalletApp> = emptySet(),
    /**
     * The accounts whose profile record the wallet holds, by account index, written with each such record (#3187). The profile record of an
     * account not in the set is absent, whatever its file holds, and the account has the empty profile. A record in the set that does not
     * open or does not decode cannot be read: it never reads as the empty profile, and no edit replaces it. An Ethereum uninstall keeps the
     * records, so it keeps the set.
     */
    val accountProfileRecords: Set<Int> = emptySet(),
    /** True when the wallet holds its profile record, which is then read as a record in [accountProfileRecords] is (#3187). */
    val walletProfileRecord: Boolean = false,
    /**
     * The Apps whose own record the META record names and that does not open or does not decode, in [WalletApp] order (#3045). [WalletStore.meta]
     * reads it; no record stores it. Only such an App is refused: it shows no account, every write of its record is refused, and so is a sign
     * request for it, while the wallet stays listed and its other Apps work as before. [WalletStore.setUpAppAgain] erases its record and makes
     * the App again.
     */
    val unreadableApps: Set<WalletApp> = emptySet(),
) {
    /**
     * The address of [singleKeyPublicKey], derived from it, so no stored text is shown as the address (#3142). Null for a Mnemonic wallet.
     *
     * @throws IllegalArgumentException on construction when [singleKeyPublicKey] is not a compressed public key on the curve.
     */
    val singleKeyAddress: String? = singleKeyPublicKey?.let(AccountAddresses::addressOfPublicKey)
}

/**
 * Test seam: called with the wallet id each time [WalletStore.secret] reads a secret record, so a test can count the reads. Null in the app, and
 * a test that sets it clears it again.
 */
@Volatile
internal var secretReadSeam: ((walletId: String) -> Unit)? = null

/**
 * The public view of a wallet's Ethereum accounts: its metadata, the profiles of the accounts that have one, by index, and the address
 * of each account, in order. It holds no secret, so the session may keep it until the vault locks.
 */
class EthereumAccounts(val meta: WalletMeta, val profiles: Map<Int, AccountProfile>, val addresses: List<String>)

/** The secret part of a wallet, as it is stored. */
sealed interface WalletSecret {
    /**
     * The 24 words, each in its own character array, and the BIP39 passphrase (null when there is none). [wipe] zeroes
     * them, and the caller wipes them once the wallet has been used.
     */
    class Mnemonic(val words: List<CharArray>, val passphrase: CharArray?) : WalletSecret {
        /** Zeroes the words and the passphrase. */
        fun wipe() {
            words.forEach { it.fill('\u0000') }
            passphrase?.fill('\u0000')
        }
    }

    /** The 32-byte private key. The caller zeroes it once it has been used. */
    class SingleKey(val privateKey: ByteArray) : WalletSecret
}

/**
 * Wallets kept in an open [VaultSession]. Each wallet has a meta and a secret record and a base-name record. An account with
 * a profile has one more, and so does a wallet with a profile. All of them use DataOutputStream and DataInputStream behind
 * a version byte. None is JSON.
 *
 * - `meta`, version 8: kind (byte), name (UTF), created-at ms (long), device-generated (boolean), account count (int), seed backed up
 *   (boolean), complete (boolean), the Apps whose own record the wallet holds (byte: 1 Bitcoin, 2 Solana, 4 Algorand; see
 *   [WalletMeta.appRecords]), whether the wallet holds its profile record (boolean), and the accounts whose profile record it holds (13
 *   bytes, account N in bit N % 8 of byte N / 8; see [WalletMeta.accountProfileRecords]). A Mnemonic wallet then has master fingerprint hex
 *   (UTF), account public key and chain code (each an int length, then bytes), and parent fingerprint (int). A Single Key wallet then has the compressed public key of its key (33 bytes), written when it is added; its address is derived from that
 *   key on every read (#3142).
 * - `secret`, version 1 for a Mnemonic wallet: word count (byte), each word (UTF), has-passphrase (boolean), then the
 *   passphrase (UTF) when present. Version 2 for a Single Key wallet: the 32-byte private key.
 * - `account-<index>`, version 2: a flags byte, then each field the flags name, in order: the Display Name (UTF), the colour
 *   and the icon (one byte each, a code from [ProfileColour] or [ProfileIcon]), the label (UTF) and the group (UTF). An account
 *   whose fields are all defaults has no record, so an account that keeps its Auto-Name and its generated look costs nothing.
 * - `profile`, version 1, for a wallet: a flags byte for the colour, icon and label, then those fields that are set, then the
 *   group count (byte) and each group (UTF). A wallet whose fields are all defaults has no record.
 * - `base-name`, version 1: the wallet's name at creation (UTF), which its accounts' Auto-Names are built from. It is
 *   written once, at creation. A wallet without one is not listed.
 * - `bitcoin`, version 4: the count (int), then each Bitcoin account: its network as its BIP44 coin type (byte), its Script Type as
 *   its BIP43 purpose (byte), its index (int), its account key (65 bytes: the compressed public key, then the chain code), and a byte that
 *   is 1 when it has a profile, which then follows in the layout of an account record. Then the kept count (int) and each profile kept for
 *   an account that is not installed: its network, Script Type and index as above, then its profile in the layout of an account record.
 *   Uninstalling Bitcoin moves the profiles of its accounts here, and an account that returns takes its profile back. The record stores
 *   no address: an account's first receive address is derived from its key on every read (#3103). A record of another version is not
 *   read. A wallet with no record has no Bitcoin account and no kept profile. The record is one fixed size, so the profiles share the room
 *   the accounts leave: 100 accounts take 7,209 bytes of its 8,192.
 *
 * No record stores which Apps a wallet has installed. An App is installed in a wallet when the wallet holds at least one of its accounts
 * (see [installedApps]). The `meta` record names the Apps whose own record (Bitcoin, Solana, Algorand) the wallet holds, and each such
 * record is written or erased in one write with it, so a record it names that does not open reads as unreadable, not as empty (#3044). It
 * names the account and wallet profile records the wallet holds in the same way, so a profile record it names that does not open never reads
 * as the default profile (#3187).
 *
 * Encoded bytes are zeroed after they are written or parsed, including the internal buffer of the stream
 * that produced them. The words and the passphrase are read from the record into character arrays, never Strings, and carried in them to
 * the seed; every key use zeroes them with the seed (see [withKeys]). The private key of a Single Key secret is the caller's to zero.
 *
 * Every call does file or crypto work, so none of them belongs on the main thread.
 */
class WalletStore(
    private val session: VaultSession,
    /**
     * Test seam: a refusal that [bitcoinReview] takes in place of the island's verdict, so a test can reach the handling of an island
     * refusal that no request reaches through the review's own checks. It can only refuse: null, the default, asks the island.
     */
    private val islandRefusalSeam: () -> Verdict.Refused? = { null },
    /** Test seam: called with each secret that [secret] reads, so a test can inspect its arrays after the call. */
    private val secretSeam: (WalletSecret) -> Unit = {},
) {

    /** Complete wallets whose metadata reads cleanly, oldest first. A wallet whose first accounts are not written yet is not listed. */
    fun list(): List<WalletMeta> = session.listWallets()
        .mapNotNull { id -> meta(id) }
        .filter { it.complete }
        .sortedBy { it.createdAtMs }

    /**
     * Removes every wallet whose META record says it is not complete, or has no META record: one a crash left before its first accounts
     * were written. Called when a vault opens. Only the META record decides, so a wallet whose META is complete is never removed because
     * another record cannot be read. A META record that is present but cannot be read or decoded is kept, since it is unreadable and not
     * incomplete. A wallet that cannot be read or deleted now is kept for the next open, so an unreadable folder never stops the vault
     * opening.
     */
    fun dropIncomplete() {
        for (id in session.listWallets()) {
            try {
                val bytes = session.getRecord(id, WalletRecords.META)
                val incomplete = if (bytes != null) decodesAsIncomplete(id, bytes) else !session.hasRecord(id, WalletRecords.META)
                if (incomplete) session.deleteWallet(id)
            } catch (e: IOException) {
                continue
            } catch (e: VaultException) {
                continue
            }
        }
    }

    /** True when META record [bytes] of wallet [id] decodes as incomplete. A record that cannot be decoded is not incomplete. */
    private fun decodesAsIncomplete(id: String, bytes: ByteArray): Boolean = try {
        !WalletRecords.decodeMeta(id, bytes).complete
    } catch (e: IOException) {
        false
    } catch (e: IllegalArgumentException) {
        false
    }

    /**
     * The metadata of wallet [id], or null if it does not exist or cannot be read. A Bitcoin, Solana or Algorand record that cannot be read
     * refuses only its App (#3045): the App is in [WalletMeta.unreadableApps], it is never shown as an App without those accounts, and no
     * write replaces the record (#2995, #3033). A wallet whose profile record its metadata names and that cannot be read cannot be read, so
     * the wallet never shows the default look in place of its own, and no profile save replaces the record (#3187).
     */
    fun meta(id: String): WalletMeta? {
        // One batch, so the Keystore unwraps the wallet's key once for the six records, not once per record.
        val records = session.getRecords(id, META_READ)
        val bytes = records[WalletRecords.META] ?: return null
        return try {
            val meta = WalletRecords.decodeMeta(id, bytes)
            val unreadable = WalletApp.entries.filterTo(LinkedHashSet()) { app ->
                when (app) {
                    WalletApp.BITCOIN -> decodedBitcoinRecord(meta, records[WalletRecords.BITCOIN]) == null
                    WalletApp.ETHEREUM -> false
                    WalletApp.SOLANA -> decodedSolanaKeys(meta, records[WalletRecordNames.SOLANA]) == null
                    WalletApp.ALGORAND -> decodedAlgorandKeys(meta, records[WalletRecordNames.ALGORAND]) == null
                }
            }
            decodedWalletProfile(meta, records[WalletRecords.PROFILE]) ?: return null
            meta.copy(autoNameBase = decodedBaseName(records[WalletRecords.BASE_NAME]) ?: return null, unreadableApps = unreadable)
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * The metadata of wallet [id] for a change to it.
     *
     * @throws UnreadableWallet if the vault holds the wallet but [meta] cannot read it, or holds no wallet [id]. A change to a wallet that is no
     * longer there is refused as one that cannot be read, so no screen shows the wallet id the message names (#3700).
     */
    private fun requireMeta(id: String): WalletMeta = meta(id) ?: throw UnreadableWallet("No wallet $id.")

    /**
     * The secret of wallet [id], or null if it has no secret record. Throws [UnreadableSecret] when the record is there but does not open,
     * or when it cannot be decoded.
     */
    fun secret(id: String): WalletSecret? {
        secretReadSeam?.invoke(id)
        // getRecord gives null both for a record that is not there and for one that does not open. Only the first means no secret.
        val bytes = session.getRecord(id, WalletRecords.SECRET)
            ?: if (session.hasRecord(id, WalletRecords.SECRET)) throw UnreadableSecret() else return null
        try {
            return WalletRecords.decodeSecret(bytes).also(secretSeam)
        } catch (e: IOException) {
            throw UnreadableSecret(e)
        } catch (e: IllegalArgumentException) {
            throw UnreadableSecret(e)
        } finally {
            bytes.fill(0)
        }
    }

    /**
     * Saves a new wallet with one Bitcoin account and returns its id. The other Apps are installed afterwards with [installApp]. The secret
     * is written first, then the name and the metadata. The metadata is saved incomplete, the Bitcoin account is added, and the metadata is
     * saved complete last, so a crash before that leaves a wallet [list] does not show. If a write fails, the partial wallet is removed.
     *
     * @throws IllegalArgumentException if [name] is not a valid Display Name or looks like part of an address (see [typedDisplayNameOf]), or [words]
     * is not a valid 24-word mnemonic. Nothing is
     * written then.
     */
    fun create(
        name: String,
        deviceGenerated: Boolean,
        words: List<String>,
        passphrase: String?,
        nowMs: Long,
        seedBackedUp: Boolean = true,
    ): String {
        val clean = typedDisplayNameOf(name)
        val fingerprint = fingerprintOf(words, passphrase.orEmpty())
        val id = session.createWallet()
        try {
            val secret = WalletRecords.encodeSecret(words, passphrase)
            try {
                session.putRecord(id, WalletRecords.SECRET, secret)
            } finally {
                secret.fill(0)
            }
            val meta = WalletMeta(
                id = id,
                name = clean,
                createdAtMs = nowMs,
                deviceGenerated = deviceGenerated,
                accountCount = 0,
                masterFingerprintHex = fingerprint,
                accountKeys = emptyList(),
                seedBackedUp = seedBackedUp,
                complete = false,
            )
            session.putRecord(id, WalletRecords.BASE_NAME, WalletRecords.encodeName(clean))
            session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(meta))
            WalletApp.BITCOIN.firstAccount(this, id)
            val done = requireNotNull(this.meta(id)) { "No wallet $id." }
            session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(done.copy(complete = true)))
        } catch (e: Throwable) {
            session.deleteWallet(id)
            throw e
        }
        return id
    }

    /**
     * Saves a new Single Key wallet with its one account, and returns its id. [privateKey] is read here and not zeroed, so
     * the caller keeps its copy. The secret is written first and the metadata last, as in [create]. The metadata holds the public key of the key,
     * so the key is read again only to sign with it or to reveal it (#2661).
     *
     * @throws IllegalArgumentException if [name] is not a valid Display Name or looks like part of an address (see [typedDisplayNameOf]), or
     * [privateKey] is not a valid key (see
     * [PrivateKey.isValid]). Nothing is written then.
     */
    fun createSingleKey(name: String, privateKey: ByteArray, nowMs: Long): String {
        val clean = typedDisplayNameOf(name)
        require(PrivateKey.isValid(privateKey)) { "Not a valid private key." }
        val id = session.createWallet()
        try {
            val secret = WalletRecords.encodeSingleKeySecret(privateKey)
            try {
                session.putRecord(id, WalletRecords.SECRET, secret)
            } finally {
                secret.fill(0)
            }
            val meta = WalletMeta(
                id = id,
                name = clean,
                createdAtMs = nowMs,
                deviceGenerated = false,
                accountCount = 1,
                masterFingerprintHex = null,
                accountKeys = emptyList(),
                kind = WalletKind.SINGLE_KEY,
                singleKeyPublicKey = AccountAddresses.publicKeyOfPrivateKey(privateKey),
            )
            session.putRecord(id, WalletRecords.BASE_NAME, WalletRecords.encodeName(clean))
            session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(meta))
        } catch (e: Throwable) {
            session.deleteWallet(id)
            throw e
        }
        return id
    }

    /**
     * The Apps wallet [id] has installed, in [WalletApp] order. An App is installed when the wallet holds at least one of its accounts, so
     * no record stores the set: installing an App adds its account at index 0, and uninstalling it removes all of its accounts. A Single Key
     * wallet has its Ethereum account only. A wallet that does not exist has none.
     */
    fun installedApps(id: String): Set<WalletApp> = accountCounts(id).filterValues { it > 0 }.keys

    /** The number of accounts of each App that wallet [id] holds, in [WalletApp] order. A wallet that does not exist holds none. */
    fun accountCounts(id: String): Map<WalletApp, Int> = WalletApp.entries.associateWith { app ->
        when (app) {
            WalletApp.BITCOIN -> bitcoinAccounts(id).size
            WalletApp.ETHEREUM -> meta(id)?.accountCount ?: 0
            WalletApp.SOLANA -> solanaKeys(id).size
            WalletApp.ALGORAND -> algorandKeys(id).size
        }
    }

    /**
     * Installs [app] in Mnemonic wallet [id] by adding its account at index 0. The seed always derives that account to the same address.
     * An App that is already installed is left as it is. Nothing is saved if the account cannot be derived. Two installs of one App cannot
     * both write, because each first account checks under the session's lock that it is still the only change.
     *
     * @throws IllegalArgumentException if the wallet is missing, or is a Single Key wallet and [app] is not its Ethereum account.
     */
    fun installApp(id: String, app: WalletApp) {
        if (app !in installedApps(id)) app.firstAccount(this, id)
    }

    /**
     * Uninstalls [app] from Mnemonic wallet [id]: removes all of its accounts in one atomic write. Nothing else changes, and the secret record
     * is never touched, so [installApp] derives the same accounts again. The profile records of the removed Ethereum accounts stay, and the
     * profiles of the removed Bitcoin accounts move to the Bitcoin record's kept profiles, so their names, labels and groups come back when the
     * accounts do, and only deleting the wallet erases them. Only the newest [PairingCodec.MAX_BITCOIN_ACCOUNTS] fit, and when the record is
     * full the oldest are dropped, so an uninstall is never refused for them. An App that is not installed is left as it is.
     *
     * @throws IllegalArgumentException if the wallet is missing or is a Single Key wallet, whose one account is its Ethereum account.
     * @throws UnreadableWallet if [app]'s record cannot be read. Nothing is written then.
     */
    fun uninstallApp(id: String, app: WalletApp) {
        synchronized(session) {
            val current = requireMeta(id)
            require(current.kind == WalletKind.MNEMONIC) { SINGLE_KEY_NO_UNINSTALL }
            // A record that cannot be read is never replaced or erased here: only [setUpAppAgain] erases it (#3045).
            if (app in current.unreadableApps) throw UnreadableWallet("The ${app.label} record of wallet $id cannot be read.")
            if (app !in installedApps(id)) return
            when (app) {
                WalletApp.BITCOIN -> {
                    val record = bitcoinRecord(id)
                    val kept = record.kept + record.accounts.filterNot { it.profile.isEmpty }.associate { it.key to it.profile }
                    if (kept.isEmpty()) {
                        eraseAppRecord(id, WalletApp.BITCOIN, WalletRecords.BITCOIN)
                    } else {
                        putBitcoinRecord(id, BitcoinRecord(emptyList(), kept))
                    }
                }
                WalletApp.ETHEREUM -> {
                    val cleared = current.copy(accountCount = 0, accountKeys = emptyList())
                    session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(cleared))
                }
                WalletApp.SOLANA -> eraseAppRecord(id, WalletApp.SOLANA, WalletRecordNames.SOLANA)
                WalletApp.ALGORAND -> eraseAppRecord(id, WalletApp.ALGORAND, WalletRecordNames.ALGORAND)
            }
        }
    }

    /**
     * Sets up [app] of wallet [id] again when its record cannot be read ([WalletMeta.unreadableApps], #3045): replaces the record with the
     * App's account at index 0, the one [installApp] makes. The App's other accounts, and for Bitcoin their profiles and the kept profiles,
     * are not made again. The account is derived before anything is written, and the record is replaced in one write, so a failure leaves
     * the App unreadable as it was and never erased without its new record (#3208 review). The wallet's other records are not touched.
     *
     * @throws IllegalArgumentException if the wallet is missing, or [app]'s record can be read. Nothing is written then.
     * @throws UnreadableSecret if the wallet's secret cannot be read or makes no seed. Nothing is written then.
     */
    fun setUpAppAgain(id: String, app: WalletApp) {
        val name = recordNameOf(app)
        val seed = seedOf(id)
        val bytes = try {
            firstAppRecord(app, seed)
        } finally {
            seed.fill(0)
        }
        synchronized(session) {
            val current = requireMeta(id)
            require(app in current.unreadableApps) { "The ${app.label} record of wallet $id can be read." }
            putAppRecord(id, app, name, bytes)
        }
    }

    /** The record of [app] holding only its account at index 0 from [seed], as [WalletApp.firstAccount] makes it. */
    private fun firstAppRecord(app: WalletApp, seed: ByteArray): ByteArray = when (app) {
        WalletApp.BITCOIN -> WalletRecords.encodeBitcoinRecord(
            BitcoinRecord(bitcoinAccountRecords(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, BulkPolicy.indexRange(0, 1))),
        )
        WalletApp.SOLANA -> WalletRecords.encodeSolanaKeys(listOf(SolanaAccount.publicKey(seed, 0)))
        WalletApp.ALGORAND -> WalletRecords.encodeAlgorandKeys(listOf(AlgorandAccount.publicKey(seed, 0)))
        WalletApp.ETHEREUM -> throw IllegalArgumentException("Ethereum keeps its accounts in the META record.")
    }

    /** The name of the record that holds [app]'s accounts. Ethereum keeps its accounts in the META record, so it has none. */
    private fun recordNameOf(app: WalletApp): String = when (app) {
        WalletApp.BITCOIN -> WalletRecords.BITCOIN
        WalletApp.SOLANA -> WalletRecordNames.SOLANA
        WalletApp.ALGORAND -> WalletRecordNames.ALGORAND
        WalletApp.ETHEREUM -> throw IllegalArgumentException("Ethereum keeps its accounts in the META record.")
    }

    /**
     * Adds the next account of wallet [id] and returns the updated metadata. It runs under the session's lock,
     * so two quick taps cannot claim the same index. A Single Key wallet has one account and refuses this, and so does a wallet
     * that already keeps [PairingCodec.MAX_ETHEREUM_ACCOUNTS] Ethereum accounts.
     */
    fun addAccount(id: String): WalletMeta = synchronized(session) {
        val current = requireMeta(id)
        require(current.kind == WalletKind.MNEMONIC) { SINGLE_KEY_ONE_ACCOUNT }
        if (current.accountCount == 0) throw AppNotInstalled(WalletApp.ETHEREUM)
        if (current.accountCount >= PairingCodec.MAX_ETHEREUM_ACCOUNTS) throw EthereumCapReached()
        val key = accountKeyOf(id, current.accountCount)
        val updated = current.copy(accountCount = current.accountCount + 1, accountKeys = current.accountKeys + key)
        session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(updated))
        updated
    }

    /**
     * A Bulk Run: adds [count] accounts after the ones wallet [id] already has, and returns the updated metadata.
     *
     * Every new account is derived before anything is saved, so the saved count never covers an account that cannot
     * be derived. The count is then written with the same META record write as [addAccount], under the session's lock.
     * If the account count changed while the run was deriving, nothing is saved and the result is null.
     * [onProgress] receives the number of accounts derived so far. Derivation is slow for large counts, so call this
     * off the main thread. [cap] is the owner's configured Bulk Cap, which the caller reads from [SettingsStore].
     *
     * @throws IllegalArgumentException if [count] is outside 1 to [cap], the wallet is missing, it is a Single Key wallet, or it would keep
     * more than [PairingCodec.MAX_ETHEREUM_ACCOUNTS] Ethereum accounts. Nothing is saved then.
     */
    fun addAccounts(id: String, count: Int, cap: Int, onProgress: (Int) -> Unit = {}): WalletMeta? {
        val current = requireMeta(id)
        if (current.accountCount == 0) throw AppNotInstalled(WalletApp.ETHEREUM)
        return deriveEthereumAccounts(id, count, cap, onProgress)
    }

    /** The first Ethereum account of wallet [id], which is how installing Ethereum adds it. Only the App's install calls this. */
    internal fun addFirstEthereumAccount(id: String): WalletMeta? = deriveEthereumAccounts(id, count = 1, cap = 1) {}

    private fun deriveEthereumAccounts(id: String, count: Int, cap: Int, onProgress: (Int) -> Unit): WalletMeta? {
        require(BulkPolicy.checkCount(count, cap) is BulkPolicy.CountCheck.Valid) {
            "A Bulk Run makes 1 to $cap accounts."
        }
        val before = requireMeta(id)
        require(before.kind == WalletKind.MNEMONIC) { SINGLE_KEY_ONE_ACCOUNT }
        val start = before.accountCount
        if (start + count > PairingCodec.MAX_ETHEREUM_ACCOUNTS) throw EthereumCapReached()
        val indices = BulkPolicy.indexRange(start, count)
        val seed = seedOf(id)
        val keys = try {
            // A failure in any of them stops the run here, before anything is saved.
            BulkRun.accountKeys(HdWallet(seed), indices, onProgress)
        } finally {
            seed.fill(0)
        }
        return synchronized(session) {
            val current = requireMeta(id)
            if (current.accountCount != start) {
                null
            } else {
                val updated = current.copy(accountCount = start + count, accountKeys = current.accountKeys + keys)
                session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(updated))
                updated
            }
        }
    }

    /**
     * The Bitcoin accounts of wallet [id], in the order they were added. A wallet with none, or with a record that cannot be read,
     * has an empty list. A record that cannot be read refuses only its App (see [meta], #3045).
     */
    fun bitcoinAccounts(id: String): List<BitcoinAccountRecord> = readBitcoinRecord(id)?.accounts.orEmpty()

    /**
     * The Bitcoin record of wallet [id] for a write of it: its accounts and the profiles kept for uninstalled ones. A record the META record
     * does not name is empty.
     *
     * @throws UnreadableWallet if the stored record cannot be read, so no write replaces it and loses its accounts and profiles.
     */
    private fun bitcoinRecord(id: String): BitcoinRecord = readBitcoinRecord(id) ?: throw UnreadableWallet("The Bitcoin record of wallet $id cannot be read.")

    /** The Bitcoin record of wallet [id]: empty when the wallet holds none, and null when it cannot be read (see [readAppRecord]). */
    private fun readBitcoinRecord(id: String): BitcoinRecord? =
        readAppRecord(id, WalletRecords.BITCOIN) { meta, bytes -> decodedBitcoinRecord(meta, bytes) }

    /** The Bitcoin record of the wallet [meta] describes, in [bytes]: empty when [meta] names none, and null when it cannot be read. */
    private fun decodedBitcoinRecord(meta: WalletMeta, bytes: ByteArray?): BitcoinRecord? =
        decodedRecord(WalletApp.BITCOIN in meta.appRecords, bytes, BitcoinRecord(), WalletRecords::decodeBitcoinRecord)

    /**
     * The derivation path m/purpose'/coin'/account' of each Bitcoin account of wallet [id], in the order they were added. A request names the account
     * it spends from by such a path, so the sign flow matches requests against these.
     */
    fun storedAccountPaths(id: String): List<Path> = bitcoinAccounts(id).map { it.storedPath }

    /**
     * A Bitcoin Bulk Run: adds [count] accounts of [scriptType] on [network] to wallet [id], numbered after the ones it already has
     * for that Script Type and network, and returns them. Every account is derived before anything is saved, so a failure stops the
     * run with nothing written. The record is written under the session's lock. If the wallet's Bitcoin accounts changed while the run
     * was deriving, nothing is saved and the result is null. [onProgress] receives the number of accounts derived so far.
     *
     * @throws IllegalArgumentException if [count] is outside 1 to [cap], the wallet is missing, or it is a Single Key wallet, which has no
     * seed.
     * @throws BitcoinCapReached if it would keep more than [PairingCodec.MAX_BITCOIN_ACCOUNTS] Bitcoin accounts. Nothing is saved then.
     */
    fun addBitcoinAccounts(
        id: String,
        scriptType: ScriptType,
        network: BtcNetwork,
        count: Int,
        cap: Int,
        onProgress: (Int) -> Unit = {},
    ): List<BitcoinAccountRecord>? {
        require(BulkPolicy.checkCount(count, cap) is BulkPolicy.CountCheck.Valid) {
            "A Bulk Run makes 1 to $cap accounts."
        }
        val current = requireMeta(id)
        require(current.kind == WalletKind.MNEMONIC) { SINGLE_KEY_NO_BITCOIN }
        val existing = bitcoinAccounts(id)
        if (existing.size + count > PairingCodec.MAX_BITCOIN_ACCOUNTS) throw BitcoinCapReached()
        val indices = BulkPolicy.indexRange(nextBitcoinIndex(existing, scriptType, network), count)
        val seed = seedOf(id)
        val derived = try {
            bitcoinAccountRecords(seed, network, scriptType, indices, onProgress)
        } finally {
            seed.fill(0)
        }
        return synchronized(session) {
            // The profiles are read again here, so a name saved while the run derived is kept. A change of accounts is not.
            val record = bitcoinRecord(id)
            if (record.accounts.map { it.key } != existing.map { it.key }) {
                null
            } else {
                // An account that returns takes back the profile that its uninstall kept.
                val restored = derived.map { it.copy(profile = record.kept[it.key] ?: it.profile) }
                putBitcoinRecord(id, BitcoinRecord(record.accounts + restored, record.kept - restored.map { it.key }.toSet()))
                restored
            }
        }
    }

    /**
     * The public keys of the Solana accounts of wallet [id], in account order: account N is the key at position N. A wallet with none, or
     * with a record that cannot be read, has an empty list. A record that cannot be read refuses only its App (see [meta], #3045). The
     * record holds no secret.
     */
    fun solanaKeys(id: String): List<ByteArray> = readSolanaKeys(id).orEmpty()

    /**
     * The Solana keys of wallet [id] for a write of its record. A record the META record does not name is empty.
     *
     * @throws UnreadableWallet if the stored record cannot be read, so no write replaces it and loses its accounts.
     */
    private fun storedSolanaKeys(id: String): List<ByteArray> = readSolanaKeys(id) ?: throw UnreadableWallet("The Solana record of wallet $id cannot be read.")

    /** The Solana keys of wallet [id]: empty when the wallet holds no Solana record, and null when it cannot be read (see [readAppRecord]). */
    private fun readSolanaKeys(id: String): List<ByteArray>? =
        readAppRecord(id, WalletRecordNames.SOLANA) { meta, bytes -> decodedSolanaKeys(meta, bytes) }

    /** The Solana keys of the wallet [meta] describes, in [bytes]: empty when [meta] names no Solana record, and null when it cannot be read. */
    private fun decodedSolanaKeys(meta: WalletMeta, bytes: ByteArray?): List<ByteArray>? =
        decodedRecord(WalletApp.SOLANA in meta.appRecords, bytes, emptyList(), WalletRecords::decodeSolanaKeys)

    /**
     * A Solana Bulk Run: adds [count] Solana accounts to wallet [id], numbered after the ones it already has, and returns their public keys.
     * Each key is m/44'/501'/N' from the seed, and the seed is zeroed after the run. Every key is derived before anything is saved, so a
     * failure stops the run with nothing written. The record is written under the session's lock. If the wallet's Solana accounts changed
     * while the run derived, nothing is saved and the result is null. [onProgress] receives the number of accounts derived so far.
     *
     * @throws IllegalArgumentException if [count] is outside 1 to [cap], the wallet is missing, it is a Single Key wallet, which has no
     * seed, or it would keep more than [WalletRecords.SOLANA_MAX_ACCOUNTS] Solana accounts. Nothing is saved then.
     * @throws UnreadableWallet if the wallet's records, or its Solana record read again before the write, cannot be read. Nothing is saved then.
     */
    fun addSolanaAccounts(id: String, count: Int, cap: Int, onProgress: (Int) -> Unit = {}): List<ByteArray>? {
        require(BulkPolicy.checkCount(count, cap) is BulkPolicy.CountCheck.Valid) {
            "A Bulk Run makes 1 to $cap accounts."
        }
        val current = requireMeta(id)
        require(current.kind == WalletKind.MNEMONIC) { SINGLE_KEY_NO_SOLANA }
        val start = storedSolanaKeys(id).size
        if (start + count > WalletRecords.SOLANA_MAX_ACCOUNTS) throw SolanaCapReached()
        val seed = seedOf(id)
        val derived = try {
            (start until start + count).mapIndexed { done, index ->
                SolanaAccount.publicKey(seed, index).also { onProgress(done + 1) }
            }
        } finally {
            seed.fill(0)
        }
        return synchronized(session) {
            val now = storedSolanaKeys(id)
            if (now.size != start) {
                null
            } else {
                putSolanaKeys(id, now + derived)
                derived
            }
        }
    }

    /**
     * Writes the Solana record of wallet [id] as [keys]. The record has a fixed size, so a write that would not fit is refused before anything
     * is written, and the record is left as it was.
     */
    private fun putSolanaKeys(id: String, keys: List<ByteArray>) {
        val bytes = WalletRecords.encodeSolanaKeys(keys)
        require(bytes.size <= WalletRecordNames.SOLANA_CAPACITY) { NO_ROOM_FOR_SOLANA }
        putAppRecord(id, WalletApp.SOLANA, WalletRecordNames.SOLANA, bytes)
    }

    /**
     * The public keys of the Algorand accounts of wallet [id], in account order: account N is the key at position N. A wallet with none, or
     * with a record that cannot be read, has an empty list. A record that cannot be read refuses only its App (see [meta], #3045). The
     * record holds no secret.
     */
    fun algorandKeys(id: String): List<ByteArray> = readAlgorandKeys(id).orEmpty()

    /**
     * The Algorand keys of wallet [id] for a write of its record. A record the META record does not name is empty.
     *
     * @throws UnreadableWallet if the stored record cannot be read, so no write replaces it and loses its accounts.
     */
    private fun storedAlgorandKeys(id: String): List<ByteArray> = readAlgorandKeys(id) ?: throw UnreadableWallet("The Algorand record of wallet $id cannot be read.")

    /** The Algorand keys of wallet [id]: empty when the wallet holds no Algorand record, and null when it cannot be read (see [readAppRecord]). */
    private fun readAlgorandKeys(id: String): List<ByteArray>? =
        readAppRecord(id, WalletRecordNames.ALGORAND) { meta, bytes -> decodedAlgorandKeys(meta, bytes) }

    /**
     * The Algorand keys of the wallet [meta] describes, in [bytes]: empty when [meta] names no Algorand record, and null when it cannot be
     * read.
     */
    private fun decodedAlgorandKeys(meta: WalletMeta, bytes: ByteArray?): List<ByteArray>? =
        decodedRecord(WalletApp.ALGORAND in meta.appRecords, bytes, emptyList(), WalletRecords::decodeAlgorandKeys)

    /**
     * Record [name] of wallet [id], read in one batch with its META record and decoded by [decode]. Null when the META record is missing or
     * cannot be read, since it alone says whether the record is there.
     */
    private fun <T> readAppRecord(id: String, name: String, decode: (WalletMeta, ByteArray?) -> T?): T? {
        val records = session.getRecords(id, listOf(WalletRecords.META, name))
        val metaBytes = records[WalletRecords.META] ?: return null
        val meta = try {
            WalletRecords.decodeMeta(id, metaBytes)
        } catch (e: IOException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        return decode(meta, records[name])
    }

    /**
     * A record in [bytes], decoded by [decode]: [empty] when the META record does not name it ([named] is false), whatever its file holds, and
     * null when the META record names it and it does not open ([bytes] is null) or does not decode. An erased record and one that does not
     * open are both random bytes on disk, so only the META record tells them apart (#3044, #3187).
     */
    private fun <T> decodedRecord(named: Boolean, bytes: ByteArray?, empty: T, decode: (ByteArray) -> T): T? {
        if (!named) return empty
        if (bytes == null) return null
        return try {
            decode(bytes)
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * Writes record [name] of [app] in wallet [id] as [bytes], and the META record naming the App's record, in one write. The App's record is
     * written first, so a crash between the two files leaves a record the META record does not name yet, which reads as absent, and never a
     * named record that is not there (#3044).
     */
    private fun putAppRecord(id: String, app: WalletApp, name: String, bytes: ByteArray) = synchronized(session) {
        val meta = requireMeta(id)
        val named = WalletRecords.encodeMeta(meta.copy(appRecords = meta.appRecords + app))
        session.putRecords(id, linkedMapOf(name to bytes, WalletRecords.META to named), emptyList())
    }

    /**
     * Erases record [name] of [app] in wallet [id], and drops the App's record from the META record, in one write. The META record is
     * written first (a put comes before a delete), so a crash between the two files leaves a record the META record no longer names, which
     * reads as absent, and never a named record that has been erased (#3044).
     */
    private fun eraseAppRecord(id: String, app: WalletApp, name: String) = synchronized(session) {
        val meta = requireMeta(id)
        val unnamed = WalletRecords.encodeMeta(meta.copy(appRecords = meta.appRecords - app))
        session.putRecords(id, mapOf(WalletRecords.META to unnamed), listOf(name))
    }

    /**
     * An Algorand Bulk Run: adds [count] Algorand accounts to wallet [id], numbered after the ones it already has, and returns their public keys.
     * Account N is the Ledger Algorand key of m/44'/283'/N'/0/0 ([AlgorandAccount.publicKey]), and the seed is zeroed after the run. Every key is
     * derived before anything is saved, so a failure stops the run with nothing written. The record is written under the session's lock. If the
     * wallet's Algorand accounts changed while the run derived, nothing is saved and the result is null. [onProgress] receives the number of
     * accounts derived so far.
     *
     * @throws IllegalArgumentException if [count] is outside 1 to [cap], the wallet is missing, or it is a Single Key wallet, which has no seed.
     * @throws UnreadableWallet if the wallet's records, or its Algorand record read again before the write, cannot be read. Nothing is saved then.
     * @throws AlgorandCapReached if it would keep more than [WalletRecords.ALGORAND_MAX_ACCOUNTS] Algorand accounts. Nothing is saved then.
     */
    fun addAlgorandAccounts(id: String, count: Int, cap: Int, onProgress: (Int) -> Unit = {}): List<ByteArray>? {
        require(BulkPolicy.checkCount(count, cap) is BulkPolicy.CountCheck.Valid) {
            "A Bulk Run makes 1 to $cap accounts."
        }
        val current = requireMeta(id)
        require(current.kind == WalletKind.MNEMONIC) { SINGLE_KEY_NO_ALGORAND }
        val start = storedAlgorandKeys(id).size
        if (start + count > WalletRecords.ALGORAND_MAX_ACCOUNTS) throw AlgorandCapReached()
        val seed = seedOf(id)
        val derived = try {
            (start until start + count).mapIndexed { done, index ->
                AlgorandAccount.publicKey(seed, index).also { onProgress(done + 1) }
            }
        } finally {
            seed.fill(0)
        }
        return synchronized(session) {
            val now = storedAlgorandKeys(id)
            if (now.size != start) {
                null
            } else {
                putAlgorandKeys(id, now + derived)
                derived
            }
        }
    }

    /**
     * Writes the Algorand record of wallet [id] as [keys]. The record has a fixed size, so a write that would not fit is refused before anything
     * is written, and the record is left as it was.
     */
    private fun putAlgorandKeys(id: String, keys: List<ByteArray>) {
        val bytes = WalletRecords.encodeAlgorandKeys(keys)
        require(bytes.size <= WalletRecordNames.ALGORAND_CAPACITY) { NO_ROOM_FOR_ALGORAND }
        putAppRecord(id, WalletApp.ALGORAND, WalletRecordNames.ALGORAND, bytes)
    }

    /**
     * Saves the profile of Bitcoin account [account] of wallet [id]: its Display Name, colour, icon, label and group, as an Ethereum account's
     * profile is saved. The account is found by its key, and its address and every other account keep what they were. A blank name is the
     * Auto-Name, as it is for an Ethereum account.
     *
     * @throws IllegalArgumentException if a name, label or group is not valid, a new name looks like part of an address (see [requireNotAddressLike]),
     * the wallet holds no such account, or the Bitcoin record would
     * no longer fit. Nothing is saved then.
     */
    fun saveBitcoinProfile(id: String, account: BitcoinAccountRecord, profile: AccountProfile) {
        val clean = profile.checked()
        synchronized(session) {
            val record = bitcoinRecord(id)
            // An account no longer there is refused as a wallet that cannot be read, so no screen shows the wallet id (#3700).
            val stored = record.accounts.find { it.key == account.key } ?: throw UnreadableWallet("Wallet $id holds no such Bitcoin account.")
            requireNotAddressLike(clean.name, stored.profile.name)
            putBitcoinRecord(id, record.copy(accounts = record.accounts.map { if (it.key == account.key) it.copy(profile = clean) else it }))
        }
    }

    /**
     * Writes the Bitcoin record of wallet [id] as [record]. The record has a fixed size. The kept profiles are only nice to have, so when
     * there are more than [PairingCodec.MAX_BITCOIN_ACCOUNTS], or they do not fit with the accounts, the oldest are dropped, and a write
     * of the accounts never fails because of them. A write whose accounts and their own profiles do not fit is refused before anything is
     * written, and the record is left as it was.
     */
    private fun putBitcoinRecord(id: String, record: BitcoinRecord) {
        var kept = record.kept.toList().takeLast(PairingCodec.MAX_BITCOIN_ACCOUNTS)
        var bytes = WalletRecords.encodeBitcoinRecord(record.copy(kept = kept.toMap()))
        while (bytes.size > WalletRecordNames.BITCOIN_CAPACITY && kept.isNotEmpty()) {
            kept = kept.drop(1)
            bytes = WalletRecords.encodeBitcoinRecord(record.copy(kept = kept.toMap()))
        }
        require(bytes.size <= WalletRecordNames.BITCOIN_CAPACITY) { NO_ROOM_FOR_BITCOIN }
        putAppRecord(id, WalletApp.BITCOIN, WalletRecords.BITCOIN, bytes)
    }

    /**
     * The Rabby and MetaMask pairing of Mnemonic wallet [id] (see [PairingExport]), named [name]. Their importer lists accounts in whole
     * pages, so a wallet whose account count is not a multiple of [PairingExport.ACCOUNTS_PER_PAGE] first gets the accounts that complete
     * its last page, as a Bulk Run would add them. The importer then lists exactly the wallet's accounts, and Lensly signs for each of them.
     */
    fun ethereumPairingParts(id: String, name: String): List<String> {
        // Checked before anything is written, so a wallet without Ethereum gets no accounts from this pairing.
        if (WalletApp.ETHEREUM !in installedApps(id)) throw AppNotInstalled(WalletApp.ETHEREUM)
        var meta = requireMeta(id)
        val missing = PairingExport.exportedCount(meta.accountCount) - meta.accountCount
        if (missing > 0) meta = addAccounts(id, missing, cap = missing) ?: return ethereumPairingParts(id, name)
        val fingerprint = requireNotNull(meta.masterFingerprintHex) { "Only a Mnemonic wallet has a fingerprint." }.toLong(16).toInt()
        return PairingExport.urParts(meta.accountKeys, fingerprint, name)
    }

    /**
     * The frames of the AirVault pairing of wallet [id]: one `ur:x-airvault-pairing` that holds the accounts of every App in
     * [WalletApp], in its order, with the names, labels and groups Lensly shows for them. Lumio replaces what it holds for the wallet with
     * it, so Lensly is the source of truth. The Address Book goes with it, the first [PairingCodec.MAX_ADDRESS_BOOK] entries in the order they
     * were added. A book that cannot be read fails the pairing, so Lumio never replaces its book with an empty one. The code carries the version of
     * this Lensly. The seed is derived for the pairing and zeroed after it. [brotli] compresses the body of the code: Lensly passes its encoder, and null stores the body as it is,
     * which the JVM tests use. The pairing asks for no App Password, and it carries public data only.
     *
     * @throws IllegalArgumentException if the wallet is missing or is a Single Key, which has no account key to pair.
     * @throws UnreadableWallet if the record of an App cannot be read ([WalletMeta.unreadableApps]). Lumio replaces what it holds for the
     * wallet with the pairing, so a pairing without that App would drop its accounts from Lumio (#3045).
     * @throws NoAppsInstalled if no App is installed in the wallet, so it has no account to pair.
     */
    fun pairingParts(id: String, brotli: BrotliCompressor? = BrotliEncoder): List<String> {
        val meta = requireMeta(id)
        require(meta.kind == WalletKind.MNEMONIC) { "A Single Key has no account key to pair." }
        if (meta.unreadableApps.isNotEmpty()) throw UnreadableWallet("An App record of wallet $id cannot be read.")
        // Checked before the seed is derived. Lumio refuses a pairing with no account, so none is built.
        val installed = installedApps(id)
        if (installed.isEmpty()) throw NoAppsInstalled()
        val seed = seedOf(id)
        try {
            val fingerprint = HdWallet(seed).masterFingerprint.toLong() and UINT32_MASK
            val accounts = WalletApp.entries.filter { it in installed }
                .flatMap { app -> app.pairedAccounts(this, id, seed, fingerprint.toInt()) }
            val name = fitBytes(meta.name.ifBlank { DEFAULT_PAIRING_NAME }, PairingCodec.MAX_NAME_BYTES)
            val autoNameBase = fitBytes(meta.autoNameBase, PairingCodec.MAX_NAME_BYTES)
            val book = AddressBookStore(session).load().take(PairingCodec.MAX_ADDRESS_BOOK)
            val payload = PairingPayload(
                fingerprint = fingerprint,
                name = name,
                autoNameBase = autoNameBase,
                accounts = accounts,
                addressBook = book,
                lenslyVersion = BuildConfig.VERSION_NAME,
            )
            return PairingCodec.urParts(payload, brotli)
        } finally {
            seed.fill(0)
        }
    }

    /**
     * Reviews a Bitcoin request [psbt] against wallet [id]. The request must spend from exactly one of the wallet's Bitcoin accounts,
     * and the review is what the owner reads before signing. The seed is derived for the check and zeroed after it. The review holds
     * public data only, so no App Password is needed for it. A request that carries a cancel of its send (#2806) has the cancel reviewed by the
     * same account and checked by [BtcCancelShape.of]; a cancel that does not read, or is not the cancel of this send, refuses the whole request
     * with [BtcRefusal.NotItsCancel].
     *
     * @throws BtcRefusedException when a rule refuses the request. Nothing is derived for signing then.
     * @throws UnreadableWallet if a stored account key is not the one the seed gives its account (#3032, #3103).
     * @throws IllegalArgumentException if the wallet is missing or is a Single Key, which has no Bitcoin account.
     */
    fun bitcoinReview(
        id: String,
        psbt: Psbt,
        inputPolicy: InputVerificationPolicy,
        sourcePolicy: SigningSourcePolicy,
        feeThresholds: BtcFeeThresholds = BtcFeeThresholds.DEFAULT,
        book: List<AddressBookEntry> = emptyList(),
    ): BitcoinReviewed {
        val stored = bitcoinAccounts(id)
        if (stored.isEmpty()) throw BtcRefusedException(BtcRefusal.NoStoredAccount)
        // The output scripts are parsed before seedOf opens the keys, so no script of the request is parsed under them (#1930).
        val scripts = guardedDecode<BtcParsedScripts?>(null) { BtcParsedScripts.of(psbt) } ?: throw BtcRefusedException(BtcRefusal.NotAPsbt)
        // A PSBT holds a master fingerprint in four bytes, and the island reads 32 bits. A wider one, which only a request built in code can
        // carry, is not a PSBT Lensly reads, so the island is not asked (#2195).
        val fingerprints = psbt.inputs.flatMap { input ->
            input.derivationPaths.values.map { it.masterKeyFingerprint } + input.taprootDerivationPaths.values.map { it.masterKeyFingerprint }
        }
        if (fingerprints.any { it !in 0L..UINT32_MASK }) throw BtcRefusedException(BtcRefusal.NotAPsbt)
        // The cancel's bytes are read before seedOf opens the keys too (#1910, #2806).
        val cancelRead = if (BtcCancelShape.carries(psbt)) {
            guardedDecode<BtcCancelShape.Read?>(null) { BtcCancelShape.read(psbt) } ?: throw BtcRefusedException(BtcRefusal.NotItsCancel)
        } else {
            null
        }
        refuseBitcoinWithoutKeys(id, stored, psbt, scripts, inputPolicy, sourcePolicy)
        val seed = seedOf(id)
        try {
            val accounts = stored.map { BtcAccount.fromSeed(seed, it.network, it.scriptType, it.index) }
            // A stored account key that is not the one the seed gives its account is another key of the same network and Script Type, so
            // the review is refused (#3032). The review names this wallet's accounts only by the addresses the seed derives.
            if (stored.zip(accounts).any { (record, account) -> record.accountKey != accountKeyOf(account) }) {
                throw UnreadableWallet("The Bitcoin record of wallet $id does not match its seed.")
            }
            // The island decides the wallet, the account and the address from the key paths the inputs name (FS-661). The selection and
            // the review still give the words: a refusal for the wallet or the account raises the selection's own refusal, as before.
            val verdict = islandRefusalSeam() ?: RequestAcceptance.decideForPaths(
                fingerprint = accounts.first().masterFingerprint.toInt(),
                accounts = pathRequestAccounts(accounts),
                claims = pathRequestClaims(psbt),
            )
            val chosen = runCatching { BtcAccountSelection.select(accounts, psbt) }
            if (verdict is Verdict.Refused && (verdict.reasons and (Islands.DIFFERENT_WALLET or Islands.UNKNOWN_ACCOUNT)) != 0) {
                throw chosen.exceptionOrNull() ?: BtcRefusedException(BtcRefusal.KeyOutsideAccount)
            }
            val account = chosen.getOrThrow()
            val keys = bitcoinReviewKeys(seed)
            val btcSigner = BtcSigner(
                account.network,
                account.scriptType,
                account.accountIndex,
                account.masterFingerprint,
                keys,
                inputPolicy,
                sourcePolicy,
                feeThresholds,
            )
            val review = btcSigner.review(psbt, scripts)
            val cancel = cancelRead?.let { read ->
                val reviewed = try {
                    btcSigner.review(read.psbt, read.scripts)
                } catch (e: BtcRefusedException) {
                    null
                }
                reviewed?.let { BtcCancelShape.of(review, it) } ?: throw BtcRefusedException(BtcRefusal.NotItsCancel)
            }
            val acceptance = acceptanceOf(verdict)
            val record = stored.first { it.key == Triple(account.scriptType, account.network, account.accountIndex) }
            val internal = internalAccountsOf(this, id) + ownBitcoinAccounts(id, stored, accounts)
            val owner = meta(id)
            val signer = SigningAccount(
                name = record.profile.name ?: autoAccountName(owner?.autoNameBase.orEmpty(), record.index),
                walletName = owner?.name.orEmpty(),
                address = account.receiveAddress(0),
            )
            val notes = addressNotesOf(listOf(signer.address) + review.inputAddresses() + review.outputs.mapNotNull { it.address }, BITCOIN_FAMILY, internal, book)
            return BitcoinReviewed(record, review, signer, acceptance, notes, cancel)
        } finally {
            seed.fill(0)
        }
    }

    /**
     * Runs the refusals that [psbt] gives alone ([BtcSigner.refuseWithoutKeys]) before any seed is open (#2977), for the one stored account of
     * wallet [id] that the request names under the stored master fingerprint. That is the account the selection in [bitcoinReview] chooses
     * once the seed is open, so these are the refusals its review would make; a request that names no stored account, or several, is left to
     * that selection. The checks read no key, so they get keys that refuse every read.
     */
    private fun refuseBitcoinWithoutKeys(
        id: String,
        stored: List<BitcoinAccountRecord>,
        psbt: Psbt,
        scripts: BtcParsedScripts,
        inputPolicy: InputVerificationPolicy,
        sourcePolicy: SigningSourcePolicy,
    ) {
        val fingerprint = meta(id)?.masterFingerprintHex?.toLong(16) ?: return
        val record = stored.singleOrNull { claimsAccount(psbt, fingerprint, it.scriptType.accountPath(it.network, it.index)) } ?: return
        BtcSigner(record.network, record.scriptType, record.index, fingerprint, NoPublicKeys, inputPolicy, sourcePolicy).refuseWithoutKeys(psbt, scripts)
    }

    /**
     * The Bitcoin accounts of wallet [id] that [accounts] derives, keyed by the receive and change addresses within the gap limit. Only
     * this wallet's accounts are read, since only its seed is open for a review.
     */
    private fun ownBitcoinAccounts(id: String, stored: List<BitcoinAccountRecord>, accounts: List<BtcAccount>): Map<String, InternalAccount> {
        val base = meta(id)?.autoNameBase.orEmpty()
        return buildMap {
            stored.zip(accounts).forEach { (record, account) ->
                val internal = InternalAccount(record.profile.name, autoAccountName(base, record.index), record.profile.label)
                for (index in 0 until BtcAccount.GAP_LIMIT) {
                    put(addressKeyOf(account.receiveAddress(index)), internal)
                    put(addressKeyOf(account.changeAddress(index)), internal)
                }
            }
        }
    }

    /**
     * Runs [use] with the key access of wallet [id] (spec 3.2). Each call derives the key it asks for from the wallet's seed. The seed is derived
     * here and zeroed before this returns, on every path, and so are the words and the passphrase. A Single Key wallet has no seed: its one key is the account of [EvmSigner.singleKeyPath],
     * so [use] gets a [SingleKeyAccess] of that key, and the key is zeroed before this returns. A wallet with no secret record is unreadable:
     * [UnreadableWallet], whose message is never shown, so a sign refused for it shows the fixed text and not the wallet id (#3673).
     */
    fun <T> withKeys(id: String, use: (KeyAccess) -> T): T = when (val secret = secret(id) ?: throw UnreadableWallet("No wallet $id.")) {
        is WalletSecret.Mnemonic -> try {
            val seed = seedOf(secret)
            try {
                use(WalletKeyAccess(seed, requireMeta(id).accountCount))
            } finally {
                seed.fill(0)
            }
        } finally {
            secret.wipe()
        }
        is WalletSecret.SingleKey -> try {
            use(SingleKeyAccess(secret.privateKey, EvmSigner.singleKeyPath))
        } finally {
            secret.privateKey.fill(0)
        }
    }

    /**
     * The BIP39 seed of [secret], which the caller zeroes. The caller wipes [secret] too. Stored words that are not a valid 24-word Mnemonic
     * make no seed, so the wallet is unreadable: [UnreadableSecret].
     */
    private fun seedOf(secret: WalletSecret.Mnemonic): ByteArray {
        val mnemonic = try {
            Mnemonic.ofChars(secret.words)
        } catch (e: IllegalArgumentException) {
            throw UnreadableSecret(e)
        }
        return mnemonic.use { it.deriveSeed(secret.passphrase ?: CharArray(0)) }
    }

    /** The BIP39 seed of wallet [id], which the caller zeroes. Throws for a wallet that is missing or is a Single Key. */
    private fun seedOf(id: String): ByteArray {
        val secret = mnemonicSecret(id)
        try {
            return seedOf(secret)
        } finally {
            secret.wipe()
        }
    }

    /**
     * Addresses of wallet [id], in account order. A Mnemonic wallet derives the accounts 0 to [count] - 1 from its seed. A Single Key wallet
     * has one account, so [count] must be 1, and the list holds the address its metadata stores: its key is not read (#2661).
     */
    fun addresses(id: String, count: Int): List<String> {
        val meta = requireMeta(id)
        return when (meta.kind) {
            WalletKind.MNEMONIC -> {
                val seed = seedOf(id)
                try {
                    val wallet = HdWallet(seed)
                    (0 until count).map { index -> wallet.address(index) }
                } finally {
                    seed.fill(0)
                }
            }
            WalletKind.SINGLE_KEY -> {
                require(count == 1) { SINGLE_KEY_ONE_ACCOUNT }
                listOf(singleKeyAddressOf(meta))
            }
        }
    }

    /** The address of the public key Single Key wallet [meta] stores. */
    private fun singleKeyAddressOf(meta: WalletMeta): String =
        requireNotNull(meta.singleKeyAddress) { "Single Key wallet ${meta.id} stores no public key." }

    /**
     * The address of account [index] of wallet [id]. A Mnemonic wallet derives it from the public account key, so the
     * secret is not read. A Single Key wallet has one account, and its address is the address of the public key its metadata stores.
     *
     * @throws IllegalArgumentException if the wallet does not exist or has no account [index].
     */
    fun accountAddress(id: String, index: Int): String {
        val meta = requireMeta(id)
        require(index in 0 until meta.accountCount) { "No account $index in wallet $id." }
        return when (meta.kind) {
            WalletKind.MNEMONIC -> AccountAddresses.addressAt(meta.accountKeys[index], 0)
            WalletKind.SINGLE_KEY -> singleKeyAddressOf(meta)
        }
    }

    /**
     * The Ethereum view of wallet [id]: its metadata, its account profiles and the address of every account, read in two batches. The
     * metadata and base name come in the first, and the profiles in the second, so the Keystore unwraps the wallet's key twice in all,
     * not once per account. A Mnemonic wallet's addresses come from its public account key, and a Single Key wallet's is the address of the
     * public key its metadata stores, so no private key is read. Null if the wallet does not exist or its metadata cannot be read.
     *
     * @throws UnreadableWallet if the metadata names the profile record of an account and it does not open or does not decode (#3187).
     */
    fun ethereumAccounts(id: String): EthereumAccounts? {
        val head = session.getRecords(id, listOf(WalletRecords.META, WalletRecords.BASE_NAME))
        val metaBytes = head[WalletRecords.META] ?: return null
        val meta = try {
            WalletRecords.decodeMeta(id, metaBytes)
        } catch (e: IOException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        val wallet = meta.copy(autoNameBase = decodedBaseName(head[WalletRecords.BASE_NAME]) ?: return null)
        val count = wallet.accountCount
        // Only the records the metadata names are read: every other account has the empty profile.
        val named = (0 until count).filter { it in wallet.accountProfileRecords }
        val profileBytes = session.getRecords(id, named.map { index -> WalletRecords.accountRecord(index) })
        val profiles = decodedAccountProfiles(wallet, named, profileBytes).filterValues { !it.isEmpty }
        val addresses = when (wallet.kind) {
            WalletKind.MNEMONIC -> wallet.accountKeys.map { key -> AccountAddresses.addressAt(key, 0) }
            // A Single Key wallet has exactly one account, and its address is the address of the public key its metadata stores.
            WalletKind.SINGLE_KEY -> if (count == 1) listOf(singleKeyAddressOf(wallet)) else emptyList()
        }
        return EthereumAccounts(wallet, profiles, addresses)
    }

    /**
     * Renames wallet [id] to [name], trimmed, and returns the updated metadata. Only the META record changes, so the
     * secret, the account public key and every account keep what they were. Account names are not rewritten.
     *
     * @throws IllegalArgumentException if [name] is not a valid Display Name or looks like part of an address (see [typedDisplayNameOf]), or the
     * wallet does not exist.
     */
    fun renameWallet(id: String, name: String): WalletMeta {
        val clean = typedDisplayNameOf(name)
        return synchronized(session) {
            val current = requireMeta(id)
            val updated = current.copy(name = clean)
            session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(updated))
            updated
        }
    }

    /**
     * Records that the owner has backed up the seed phrase of wallet [id], and returns the updated metadata. A wallet that is backed up
     * already is returned as it is, and nothing is written.
     *
     * @throws IllegalArgumentException if the wallet does not exist.
     */
    fun markSeedBackedUp(id: String): WalletMeta = synchronized(session) {
        val current = requireMeta(id)
        if (current.seedBackedUp) {
            current
        } else {
            val updated = current.copy(seedBackedUp = true)
            session.putRecord(id, WalletRecords.META, WalletRecords.encodeMeta(updated))
            updated
        }
    }

    /**
     * Crypto-shreds wallet [id]: its folder's Keystore key goes first, so its records cannot be read even if a file survives. The
     * other wallets are not touched, and an id with no wallet changes nothing.
     *
     * @throws java.io.IOException if a file cannot be overwritten or removed.
     * @throws app.lensly.core.vault.VaultException if the Keystore could not delete the key. The wallet is removed from the list all the
     * same, and the next unlock deletes the key.
     */
    fun delete(id: String) {
        session.deleteWallet(id)
    }

    /** The name the wallet had at creation, from its record, or null if it has no readable record. */
    private fun decodedBaseName(bytes: ByteArray?): String? {
        if (bytes == null) return null
        return try {
            WalletRecords.decodeName(bytes)
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * The profile of account [index] of wallet [id]: its Display Name, colour, icon, label and group. A null field is the
     * default. An account whose profile record the wallet's metadata does not name has an empty profile and shows its defaults, whatever
     * its file holds.
     *
     * @throws UnreadableWallet if the metadata names the account's profile record and it does not open or does not decode, or the vault holds
     * the wallet and its metadata cannot be read, so a profile that cannot be read never shows as the default (#3187).
     */
    fun accountProfile(id: String, index: Int): AccountProfile = readAccountProfiles(id, listOf(index)).getValue(index)

    /**
     * The Display Name of account [index] of wallet [id], or null when the account keeps its Auto-Name.
     *
     * @throws UnreadableWallet as [accountProfile] does.
     */
    fun accountName(id: String, index: Int): String? = accountProfile(id, index).name

    /**
     * The profiles of the accounts 0 until [count] of wallet [id] that have one, by account index, read in one batch.
     *
     * @throws UnreadableWallet as [accountProfile] does, for any of the accounts.
     */
    fun accountProfiles(id: String, count: Int): Map<Int, AccountProfile> =
        readAccountProfiles(id, (0 until count).toList()).filterValues { !it.isEmpty }

    /** The Display Names of the accounts 0 until [count] of wallet [id] that have one, by account index. */
    fun accountNames(id: String, count: Int): Map<Int, String> =
        accountProfiles(id, count).mapNotNull { (index, profile) -> profile.name?.let { index to it } }.toMap()

    /**
     * Saves the whole profile of account [index] of wallet [id], in one record: its Display Name, colour, icon, label and
     * group. A null field is the default, and an empty profile removes the record. The account's address and every other
     * account stay as they are.
     *
     * @throws IllegalArgumentException if the name, label or group is not valid, a new name looks like part of an address (a stored one is kept,
     * see [requireNotAddressLike]), or the wallet has no account [index].
     * Nothing is saved then.
     * @throws UnreadableWallet if the account's profile record cannot be read (see [accountProfile]). Nothing is saved, so the record stays
     * as it is.
     */
    fun saveAccountProfile(id: String, index: Int, profile: AccountProfile) {
        val clean = profile.checked()
        changeAccountProfiles(id, listOf(index)) { _, stored -> clean.also { requireNotAddressLike(it.name, stored.name) } }
    }

    /**
     * Gives account [index] of wallet [id] the Display Name [name], trimmed. Its colour, icon, label and group are kept. The
     * account's address and every other account stay as they are.
     *
     * @throws IllegalArgumentException if [name] is not a valid Display Name or looks like part of an address (see [typedDisplayNameOf]), or the
     * wallet has no account [index].
     * @throws UnreadableWallet if the account's profile record cannot be read (see [accountProfile]). Nothing is saved then.
     */
    fun renameAccount(id: String, index: Int, name: String) {
        val clean = typedDisplayNameOf(name)
        changeAccountProfiles(id, listOf(index)) { _, profile -> profile.copy(name = clean) }
    }

    /**
     * Gives account [index] of wallet [id] its Auto-Name back. Its colour, icon, label and group are kept. The record is
     * removed once nothing else is left in it, so an account with no other data is as it was before it was renamed.
     *
     * @throws IllegalArgumentException if the wallet has no account [index].
     * @throws UnreadableWallet if the account's profile record cannot be read (see [accountProfile]). Nothing is saved then.
     */
    fun resetAccountName(id: String, index: Int) {
        changeAccountProfiles(id, listOf(index)) { _, profile -> profile.copy(name = null) }
    }

    /**
     * Batch Rename: gives each account in [indices] of wallet [id] the Display Name "<[base]> <index>", built as an Auto-Name
     * is, in one atomic write. The other accounts keep what they had, and the style of the renamed ones is kept too. [base]
     * is trimmed first.
     *
     * @throws IllegalArgumentException if [indices] is empty, [base] is not a valid batch base for them (see
     * [isValidBatchBase]), a name it gives looks like part of an address, or an index is not an account of the wallet. Nothing is saved then.
     * @throws UnreadableWallet if the profile record of one of the accounts cannot be read (see [accountProfile]). Nothing is saved then.
     */
    fun renameAccounts(id: String, indices: Collection<Int>, base: String) {
        val accounts = selectedAccounts(indices)
        val clean = base.trim()
        require(isValidBatchBase(clean, accounts)) {
            "A batch name is 1 to ${batchBaseMaxLength(accounts)} characters, with no control, hidden or question mark character."
        }
        // Each account gets "<base> <index>", so that is the name the address check reads (#3316).
        accounts.forEach { index -> requireNotAddressLike(autoAccountName(clean, index)) }
        changeAccountProfiles(id, accounts) { index, profile -> profile.copy(name = autoAccountName(clean, index)) }
    }

    /**
     * Batch reset: gives each account in [indices] of wallet [id] its Auto-Name back, in one atomic write. The other accounts
     * keep what they had, and the style of the reset ones is kept too. A record that holds nothing else is removed.
     *
     * @throws IllegalArgumentException if [indices] is empty or an index is not an account of the wallet. Nothing is changed.
     * @throws UnreadableWallet if the profile record of one of the accounts cannot be read (see [accountProfile]). Nothing is changed.
     */
    fun resetAccountNames(id: String, indices: Collection<Int>) {
        val accounts = selectedAccounts(indices)
        changeAccountProfiles(id, accounts) { _, profile -> profile.copy(name = null) }
    }

    /**
     * Batch styling: applies [changes], in order, to each account in [indices] of wallet [id], in one atomic write. Each account
     * keeps its Display Name, and every part of its style that no change touches.
     *
     * @throws IllegalArgumentException if [indices] or [changes] is empty, a label or group is not valid, or an index is not an
     * account of the wallet. Nothing is saved then.
     * @throws UnreadableWallet if the profile record of one of the accounts cannot be read (see [accountProfile]). Nothing is saved then.
     */
    fun changeAccountStyles(id: String, indices: Collection<Int>, changes: List<StyleChange>) {
        val accounts = selectedAccounts(indices)
        require(changes.isNotEmpty()) { "Choose at least one change." }
        val checked = changes.map { it.checked() }
        changeAccountProfiles(id, accounts) { _, profile -> profile.applying(checked) }
    }

    /**
     * The profile of wallet [id]: its colour, icon, label and groups. Empty when the wallet's metadata does not name its profile record,
     * whatever its file holds.
     *
     * @throws UnreadableWallet if the metadata names the profile record and it does not open or does not decode, or the vault holds the
     * wallet and its metadata cannot be read, so a profile that cannot be read never shows as the default (#3187). [meta] is null for such
     * a wallet.
     */
    fun walletProfile(id: String): WalletProfile {
        val records = session.getRecords(id, listOf(WalletRecords.META, WalletRecords.PROFILE))
        val meta = namingMeta(id, records[WalletRecords.META]) ?: return WalletProfile()
        return decodedWalletProfile(meta, records[WalletRecords.PROFILE]) ?: throw UnreadableWallet("The profile of wallet $id cannot be read.")
    }

    /**
     * Saves the profile of wallet [id]. Its name is not part of it, so [renameWallet] still changes the name and the accounts
     * keep theirs. An empty profile removes the record. The record and the metadata that names it are written in one write: the record
     * before the metadata, and the metadata before an erase, so a crash part way never leaves a named record that is not there (#3187).
     *
     * @throws IllegalArgumentException if a label or group is not valid, there are more than [WALLET_MAX_GROUPS] groups, or the
     * wallet does not exist. Nothing is saved then.
     * @throws UnreadableWallet if the wallet cannot be read, its profile record included (see [meta]). Nothing is saved, so the record stays
     * as it is.
     */
    fun saveWalletProfile(id: String, profile: WalletProfile) {
        val clean = profile.checked()
        synchronized(session) {
            val meta = requireMeta(id)
            if (clean.isEmpty) {
                val unnamed = WalletRecords.encodeMeta(meta.copy(walletProfileRecord = false))
                session.putRecords(id, mapOf(WalletRecords.META to unnamed), listOf(WalletRecords.PROFILE))
            } else {
                val named = WalletRecords.encodeMeta(meta.copy(walletProfileRecord = true))
                session.putRecords(id, linkedMapOf(WalletRecords.PROFILE to WalletRecords.encodeWalletProfile(clean), WalletRecords.META to named), emptyList())
            }
        }
    }

    /**
     * Gives each account in [accounts] of wallet [id] the profile [change] makes of its current one, in one write under the session's lock
     * (see [writeAccountProfiles]). Every current profile is read first, so nothing is written when one cannot be read (#3187).
     *
     * @throws IllegalArgumentException if an index is not an account of the wallet. Nothing is saved then.
     * @throws UnreadableWallet if the wallet, or the profile record of one of [accounts], cannot be read. Nothing is saved then.
     */
    private inline fun changeAccountProfiles(id: String, accounts: List<Int>, change: (index: Int, profile: AccountProfile) -> AccountProfile) {
        synchronized(session) {
            val meta = requireAccounts(id, accounts)
            val current = readAccountProfiles(id, accounts)
            writeAccountProfiles(meta, current.mapValues { (index, profile) -> change(index, profile) })
        }
    }

    /**
     * Writes [profiles] of the wallet [meta] describes, by account index, in one [VaultSession.putRecords] call with the metadata that names
     * the account profile records the wallet then holds: a put for a profile that is set, and an erase for one that is empty. The records
     * are written first, then the metadata, then the erases, so a crash part way leaves a record the metadata does not name yet, or no longer
     * names, which reads as absent, and never a named record that is not there (#3187). The caller holds the session's lock.
     */
    private fun writeAccountProfiles(meta: WalletMeta, profiles: Map<Int, AccountProfile>) {
        val (empty, set) = profiles.entries.partition { it.value.isEmpty }
        val puts = linkedMapOf<String, ByteArray>()
        set.forEach { (index, profile) -> puts[WalletRecords.accountRecord(index)] = WalletRecords.encodeAccountProfile(profile) }
        val named = meta.accountProfileRecords - empty.map { it.key }.toSet() + set.map { it.key }
        puts[WalletRecords.META] = WalletRecords.encodeMeta(meta.copy(accountProfileRecords = named))
        session.putRecords(meta.id, puts, empty.map { WalletRecords.accountRecord(it.key) })
    }

    /**
     * The profiles of accounts [indices] of wallet [id], by index, read in one batch with the wallet's metadata, which says which of their
     * records the wallet holds (see [decodedAccountProfiles]). A wallet this vault does not hold has empty profiles.
     *
     * @throws UnreadableWallet as [accountProfile] does.
     */
    private fun readAccountProfiles(id: String, indices: List<Int>): Map<Int, AccountProfile> {
        val records = session.getRecords(id, listOf(WalletRecords.META) + indices.map { WalletRecords.accountRecord(it) })
        val meta = namingMeta(id, records[WalletRecords.META]) ?: return indices.associateWith { AccountProfile() }
        return decodedAccountProfiles(meta, indices, records)
    }

    /**
     * The profiles of accounts [indices] of the wallet [meta] describes, by index, from the account records in [records]. An account whose
     * record [meta] does not name has the empty profile, whatever its file holds: an erased record and one that does not open are both
     * random bytes on disk, so only [meta] tells them apart (#3187).
     *
     * @throws UnreadableWallet if [meta] names the record of one of [indices] and it does not open or does not decode.
     */
    private fun decodedAccountProfiles(meta: WalletMeta, indices: List<Int>, records: Map<String, ByteArray>): Map<Int, AccountProfile> =
        indices.associateWith { index ->
            val named = index in meta.accountProfileRecords
            decodedRecord(named, records[WalletRecords.accountRecord(index)], AccountProfile(), WalletRecords::decodeAccountProfile)
                ?: throw UnreadableWallet("The profile of account $index of wallet ${meta.id} cannot be read.")
        }

    /** The wallet profile in [bytes] of the wallet [meta] describes, read as [decodedRecord] reads a record: null when it cannot be read. */
    private fun decodedWalletProfile(meta: WalletMeta, bytes: ByteArray?): WalletProfile? =
        decodedRecord(meta.walletProfileRecord, bytes, WalletProfile(), WalletRecords::decodeWalletProfile)

    /**
     * The metadata of wallet [id] decoded from [bytes], which names the profile records the wallet holds. Null when the vault holds no
     * wallet [id].
     *
     * @throws UnreadableWallet if the vault holds wallet [id] and its metadata does not open or does not decode, since then no profile record
     * can be told absent (#3187).
     */
    private fun namingMeta(id: String, bytes: ByteArray?): WalletMeta? {
        val meta = bytes?.let {
            try {
                WalletRecords.decodeMeta(id, it)
            } catch (e: IOException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }
        if (meta == null && id in session.listWallets()) throw UnreadableWallet("No wallet $id.")
        return meta
    }

    /**
     * The metadata of wallet [id] for a change to the accounts in [accounts], each of which must exist. An account no longer there is refused as
     * a wallet that cannot be read, as [requireMeta] refuses a wallet no longer there, so no screen shows the wallet id (#3700).
     */
    private fun requireAccounts(id: String, accounts: List<Int>): WalletMeta {
        val current = requireMeta(id)
        accounts.forEach { index ->
            if (index !in 0 until current.accountCount) throw UnreadableWallet("Wallet $id has no account $index.")
        }
        return current
    }

    /** The distinct account indices of a selection, in order. An empty selection is refused. */
    private fun selectedAccounts(indices: Collection<Int>): List<Int> {
        require(indices.isNotEmpty()) { "Select at least one account." }
        return indices.toSortedSet().toList()
    }

    /** The Mnemonic secret of wallet [id]. A Single Key secret is zeroed and refused, so the caller never holds a key here. */
    private fun mnemonicSecret(id: String): WalletSecret.Mnemonic =
        when (val secret = requireNotNull(secret(id)) { "No wallet $id." }) {
            is WalletSecret.Mnemonic -> secret
            is WalletSecret.SingleKey -> {
                secret.privateKey.fill(0)
                throw IllegalArgumentException(SINGLE_KEY_ONE_ACCOUNT)
            }
        }

    /** The public account key of account [account] of wallet [id], derived from its seed. The seed is zeroed here. */
    private fun accountKeyOf(id: String, account: Int): AccountXpub {
        val seed = seedOf(id)
        try {
            return HdWallet(seed).accountXpub(account)
        } finally {
            seed.fill(0)
        }
    }

    /** The master fingerprint of the wallet that [words] and [passphrase] make, as 8 lowercase hex characters. The seed is zeroed here. */
    private fun fingerprintOf(words: List<String>, passphrase: String): String {
        val seed = Mnemonic.toSeed(words, passphrase)
        try {
            return HdWallet(seed).masterFingerprintHex
        } finally {
            seed.fill(0)
        }
    }

    private companion object {
        const val SINGLE_KEY_ONE_ACCOUNT = "A Single Key wallet has exactly one account and cannot generate more."
        const val SINGLE_KEY_NO_UNINSTALL = "A Single Key wallet's one account is its Ethereum account, which cannot be uninstalled."
        const val NO_ROOM_FOR_BITCOIN =
            "The Bitcoin accounts of this wallet take too much room to save. Clear a name, label or group on one of them."
        const val NO_ROOM_FOR_SOLANA = "The Solana accounts of this wallet take too much room to save."
        const val SINGLE_KEY_NO_SOLANA = "A Single Key wallet has no seed, so it cannot hold Solana accounts."
        const val NO_ROOM_FOR_ALGORAND = "The Algorand accounts of this wallet take too much room to save."
        const val SINGLE_KEY_NO_ALGORAND = "A Single Key wallet has no seed, so it cannot hold Algorand accounts."
    }
}

/** Binary encodings of the two wallet records. See [WalletStore] for the layout. */
internal object WalletRecords {
    const val META = "meta"
    const val SECRET = "secret"

    /** The record that holds the wallet's name at creation, which its Auto-Names are built from. */
    const val BASE_NAME = "base-name"

    /** The record that holds the wallet's profile: its colour, icon, label and groups. Only a wallet with one has it. */
    const val PROFILE = "profile"

    /** The record that holds the wallet's Bitcoin accounts. Only a wallet with one has it. */
    const val BITCOIN = "bitcoin"

    /** The most Solana accounts a wallet keeps, the largest Bulk Cap. The Solana record's capacity is sized for them. */
    const val SOLANA_MAX_ACCOUNTS = 100

    /** The most Algorand accounts a wallet keeps, the largest Bulk Cap. The Algorand record's capacity is sized for them. */
    const val ALGORAND_MAX_ACCOUNTS = 100

    /** The version of the Solana record: a count, then the 32-byte public key of each account. */
    private const val SOLANA_VERSION = 1
    private const val SOLANA_KEY_BYTES = 32

    /** The version of the Algorand record: a count, then the 32-byte public key of each account. */
    private const val ALGORAND_VERSION = 1
    private const val ALGORAND_KEY_BYTES = 32

    /** The version of a meta record. */
    private const val META_VERSION = 8

    /** The bytes in which a meta record names the account profile records: one bit for each account a wallet can keep (#3187). */
    private const val ACCOUNT_PROFILE_BYTES = (PairingCodec.MAX_ETHEREUM_ACCOUNTS + 7) / 8

    /** The bit of each App whose own record a meta record names (see [WalletMeta.appRecords]). Ethereum has none. */
    private val APP_RECORD_BITS = mapOf(WalletApp.BITCOIN to 1, WalletApp.SOLANA to 2, WalletApp.ALGORAND to 4)

    /** The secret version of a Mnemonic wallet. A Single Key wallet's secret is version 2. */
    private const val MNEMONIC_SECRET_VERSION = 1
    private const val SINGLE_KEY_SECRET_VERSION = 2
    private const val NAME_VERSION = 1

    /** The version of an account profile. */
    private const val ACCOUNT_PROFILE_VERSION = 2
    private const val WALLET_PROFILE_VERSION = 1

    /** The version of the Bitcoin record, which holds each account's key and profile and the profiles kept for uninstalled accounts. */
    private const val BITCOIN_VERSION = 4

    /** The fields of an account profile, one bit each. The flags byte says which ones follow, in this order. */
    private const val FIELD_NAME = 1
    private const val FIELD_COLOUR = 2
    private const val FIELD_ICON = 4
    private const val FIELD_LABEL = 8
    private const val FIELD_GROUP = 16
    private const val ACCOUNT_FIELDS = FIELD_NAME or FIELD_COLOUR or FIELD_ICON or FIELD_LABEL or FIELD_GROUP

    /** The fields of a wallet profile that have a flag. Its groups always follow, as a count and then the names. */
    private const val WALLET_FIELD_COLOUR = 1
    private const val WALLET_FIELD_ICON = 2
    private const val WALLET_FIELD_LABEL = 4
    private const val WALLET_FIELDS = WALLET_FIELD_COLOUR or WALLET_FIELD_ICON or WALLET_FIELD_LABEL

    private const val MAX_WORDS = 24
    private const val MAX_FIELD_BYTES = 1024

    /** The record that holds the Display Name of account [index]. Only a renamed account has one. */
    fun accountRecord(index: Int): String {
        require(index >= 0) { "An account index is never negative." }
        return "account-$index"
    }

    /** A name record, of an account or of the wallet's base name: the version byte, then the name (UTF). */
    fun encodeName(name: String): ByteArray = writeBytes { out ->
        out.writeByte(NAME_VERSION)
        out.writeUTF(name)
    }

    fun decodeName(bytes: ByteArray): String = readBytes(bytes) { input ->
        when (val version = input.readUnsignedByte()) {
            NAME_VERSION -> displayNameOf(input.readUTF())
            else -> throw IllegalArgumentException("Unknown record version $version.")
        }
    }

    /**
     * An account profile record: the version byte, a flags byte, then each field the flags name, in the order of the
     * [FIELD_NAME] bits. A colour and an icon take one byte each, as their codes.
     */
    fun encodeAccountProfile(profile: AccountProfile): ByteArray = writeBytes { out -> writeAccountProfile(out, profile) }

    /** Writes [profile] as an account record does: the version byte, a flags byte, then each field the flags name. */
    private fun writeAccountProfile(out: DataOutputStream, profile: AccountProfile) {
        out.writeByte(ACCOUNT_PROFILE_VERSION)
        out.writeByte(
            fieldBit(profile.name != null, FIELD_NAME) or
                fieldBit(profile.colour != null, FIELD_COLOUR) or
                fieldBit(profile.icon != null, FIELD_ICON) or
                fieldBit(profile.label != null, FIELD_LABEL) or
                fieldBit(profile.group != null, FIELD_GROUP),
        )
        profile.name?.let { out.writeUTF(it) }
        profile.colour?.let { out.writeByte(it.wire) }
        profile.icon?.let { out.writeByte(it.wire) }
        profile.label?.let { out.writeUTF(it) }
        profile.group?.let { out.writeUTF(it) }
    }

    /**
     * Reads an account profile. A colour or icon code this build does not know reads as the default.
     */
    fun decodeAccountProfile(bytes: ByteArray): AccountProfile = readBytes(bytes) { input -> readAccountProfile(input) }

    /** Reads one account profile from [input], in the layout [writeAccountProfile] writes. */
    private fun readAccountProfile(input: DataInputStream): AccountProfile {
        val version = input.readUnsignedByte()
        require(version == ACCOUNT_PROFILE_VERSION) { "Unknown record version $version." }
        val fields = input.readUnsignedByte()
        require(fields and ACCOUNT_FIELDS.inv() == 0) { "Unknown profile field." }
        val name = if (fields has FIELD_NAME) displayNameOf(input.readUTF()) else null
        val colour = if (fields has FIELD_COLOUR) ProfileColour.fromWire(input.readUnsignedByte()) else null
        val icon = if (fields has FIELD_ICON) ProfileIcon.fromWire(input.readUnsignedByte()) else null
        val label = if (fields has FIELD_LABEL) profileTextOf(input.readUTF()) else null
        val group = if (fields has FIELD_GROUP) profileTextOf(input.readUTF()) else null
        return AccountProfile(name = name, colour = colour, icon = icon, label = label, group = group)
    }

    /**
     * A wallet profile record: the version byte, a flags byte for the colour, icon and label, those fields that are set, then
     * the group count and each group.
     */
    fun encodeWalletProfile(profile: WalletProfile): ByteArray {
        require(profile.groups.size <= WALLET_MAX_GROUPS) { "A wallet sits in at most $WALLET_MAX_GROUPS groups." }
        return writeBytes { out ->
            out.writeByte(WALLET_PROFILE_VERSION)
            out.writeByte(
                fieldBit(profile.colour != null, WALLET_FIELD_COLOUR) or
                    fieldBit(profile.icon != null, WALLET_FIELD_ICON) or
                    fieldBit(profile.label != null, WALLET_FIELD_LABEL),
            )
            profile.colour?.let { out.writeByte(it.wire) }
            profile.icon?.let { out.writeByte(it.wire) }
            profile.label?.let { out.writeUTF(it) }
            out.writeByte(profile.groups.size)
            profile.groups.forEach { out.writeUTF(it) }
        }
    }

    fun decodeWalletProfile(bytes: ByteArray): WalletProfile = readBytes(bytes) { input ->
        val version = input.readUnsignedByte()
        require(version == WALLET_PROFILE_VERSION) { "Unknown record version $version." }
        val fields = input.readUnsignedByte()
        require(fields and WALLET_FIELDS.inv() == 0) { "Unknown profile field." }
        val colour = if (fields has WALLET_FIELD_COLOUR) ProfileColour.fromWire(input.readUnsignedByte()) else null
        val icon = if (fields has WALLET_FIELD_ICON) ProfileIcon.fromWire(input.readUnsignedByte()) else null
        val label = if (fields has WALLET_FIELD_LABEL) profileTextOf(input.readUTF()) else null
        val count = input.readUnsignedByte()
        require(count <= WALLET_MAX_GROUPS) { "Too many groups." }
        val groups = List(count) { profileTextOf(input.readUTF()) }
        WalletProfile(colour = colour, icon = icon, label = label, groups = groups)
    }

    /**
     * The Bitcoin record: the version byte, the count (int), then each account: its network as its BIP44 coin type (byte), its Script Type
     * as its BIP43 purpose (byte), its index (int), its account key (65 bytes), and whether it has a profile (a byte, 1 when it does),
     * with the profile after it. No address is written: a reader derives it from the key. Then the kept count (int), and for each kept
     * profile the account's network, Script Type and index as above, with the profile after them. Two accounts, or two kept profiles, with one Script Type, network and index are refused, both when
     * written and when read, and so is a kept profile for an account the record holds.
     */
    fun encodeBitcoinRecord(record: BitcoinRecord): ByteArray {
        val accounts = record.accounts
        require(accounts.map { it.key }.distinct().size == accounts.size) {
            "A Bitcoin account is unique per Script Type, network and index."
        }
        require(accounts.size <= PairingCodec.MAX_BITCOIN_ACCOUNTS) { "A wallet keeps at most ${PairingCodec.MAX_BITCOIN_ACCOUNTS} Bitcoin accounts." }
        require(record.kept.size <= PairingCodec.MAX_BITCOIN_ACCOUNTS) { "A wallet keeps at most ${PairingCodec.MAX_BITCOIN_ACCOUNTS} Bitcoin profiles." }
        require(accounts.none { it.key in record.kept }) { "A Bitcoin account that is installed keeps its profile in its entry." }
        require(accounts.all { it.accountKey.size() == BITCOIN_ACCOUNT_KEY_BYTES }) { "A Bitcoin account key is $BITCOIN_ACCOUNT_KEY_BYTES bytes." }
        return writeBytes { out ->
            out.writeByte(BITCOIN_VERSION)
            out.writeInt(accounts.size)
            accounts.forEach { account ->
                writeBitcoinKey(out, account.key)
                out.write(account.accountKey.toByteArray())
                out.writeBoolean(!account.profile.isEmpty)
                if (!account.profile.isEmpty) writeAccountProfile(out, account.profile)
            }
            out.writeInt(record.kept.size)
            record.kept.forEach { (key, profile) ->
                writeBitcoinKey(out, key)
                writeAccountProfile(out, profile)
            }
        }
    }

    /**
     * The accounts of a Bitcoin record and the profiles kept for uninstalled ones. Each account's first receive address is derived from its
     * stored key, so no stored text can name another key's address (#3103). A key that is not a public key is refused, and so is the wallet.
     */
    fun decodeBitcoinRecord(bytes: ByteArray): BitcoinRecord = readBytes(bytes) { input ->
        val version = input.readUnsignedByte()
        require(version == BITCOIN_VERSION) { "Unknown record version $version." }
        val count = input.readInt()
        require(count in 0..PairingCodec.MAX_BITCOIN_ACCOUNTS) { "Account count out of range." }
        val accounts = List(count) {
            val key = readBitcoinKey(input)
            val accountKey = ByteVector(ByteArray(BITCOIN_ACCOUNT_KEY_BYTES).also { input.readFully(it) })
            val profile = if (input.readBoolean()) readAccountProfile(input) else AccountProfile()
            BitcoinAccountRecord(key.second, key.first, key.third, accountKey, profile = profile)
        }
        require(accounts.map { it.key }.distinct().size == accounts.size) { "Duplicate Bitcoin account." }
        val keptCount = input.readInt()
        require(keptCount in 0..PairingCodec.MAX_BITCOIN_ACCOUNTS) { "Kept profile count out of range." }
        val keptList = List(keptCount) { readBitcoinKey(input) to readAccountProfile(input) }
        val kept = keptList.toMap()
        require(kept.size == keptList.size && accounts.none { it.key in kept }) { "Duplicate Bitcoin account." }
        BitcoinRecord(accounts, kept)
    }

    private fun writeBitcoinKey(out: DataOutputStream, key: Triple<ScriptType, BtcNetwork, Int>) {
        out.writeByte(key.second.coinType)
        out.writeByte(key.first.purpose)
        out.writeInt(key.third)
    }

    private fun readBitcoinKey(input: DataInputStream): Triple<ScriptType, BtcNetwork, Int> {
        val coinType = input.readUnsignedByte()
        val network = BtcNetwork.entries.firstOrNull { it.coinType == coinType } ?: throw IllegalArgumentException("Unknown network.")
        val purpose = input.readUnsignedByte()
        val scriptType = ScriptType.entries.firstOrNull { it.purpose == purpose } ?: throw IllegalArgumentException("Unknown script type.")
        val index = input.readInt()
        require(index >= 0) { "Account index out of range." }
        return Triple(scriptType, network, index)
    }

    /** The Solana record: the version byte, the count (int), then the 32-byte public key of each account, in account order. */
    fun encodeSolanaKeys(keys: List<ByteArray>): ByteArray {
        require(keys.size <= SOLANA_MAX_ACCOUNTS) { "A wallet keeps at most $SOLANA_MAX_ACCOUNTS Solana accounts." }
        require(keys.all { it.size == SOLANA_KEY_BYTES }) { "A Solana public key is 32 bytes." }
        return writeBytes { out ->
            out.writeByte(SOLANA_VERSION)
            out.writeInt(keys.size)
            keys.forEach { out.write(it) }
        }
    }

    /** The public keys of a Solana record, in account order. */
    fun decodeSolanaKeys(bytes: ByteArray): List<ByteArray> = readBytes(bytes) { input ->
        val version = input.readUnsignedByte()
        require(version == SOLANA_VERSION) { "Unknown record version $version." }
        val count = input.readInt()
        require(count in 0..SOLANA_MAX_ACCOUNTS) { "Account count out of range." }
        List(count) { ByteArray(SOLANA_KEY_BYTES).also { input.readFully(it) } }
    }

    /** The Algorand record: the version byte, the count (int), then the 32-byte public key of each account, in account order. */
    fun encodeAlgorandKeys(keys: List<ByteArray>): ByteArray {
        require(keys.size <= ALGORAND_MAX_ACCOUNTS) { "A wallet keeps at most $ALGORAND_MAX_ACCOUNTS Algorand accounts." }
        require(keys.all { it.size == ALGORAND_KEY_BYTES }) { "An Algorand public key is 32 bytes." }
        return writeBytes { out ->
            out.writeByte(ALGORAND_VERSION)
            out.writeInt(keys.size)
            keys.forEach { out.write(it) }
        }
    }

    /** The public keys of an Algorand record, in account order. */
    fun decodeAlgorandKeys(bytes: ByteArray): List<ByteArray> = readBytes(bytes) { input ->
        val version = input.readUnsignedByte()
        require(version == ALGORAND_VERSION) { "Unknown record version $version." }
        val count = input.readInt()
        require(count in 0..ALGORAND_MAX_ACCOUNTS) { "Account count out of range." }
        List(count) { ByteArray(ALGORAND_KEY_BYTES).also { input.readFully(it) } }
    }

    /** The flag bit for a field that is set, or 0 for one that is not. */
    private fun fieldBit(set: Boolean, bit: Int): Int = if (set) bit else 0

    /** True when the flag [bit] is set in this flags byte. */
    private infix fun Int.has(bit: Int): Boolean = (this and bit) != 0

    fun encodeMeta(meta: WalletMeta): ByteArray = writeBytes { out ->
        out.writeByte(META_VERSION)
        out.writeByte(meta.kind.wire)
        out.writeUTF(meta.name)
        out.writeLong(meta.createdAtMs)
        out.writeBoolean(meta.deviceGenerated)
        out.writeInt(meta.accountCount)
        out.writeBoolean(meta.seedBackedUp)
        out.writeBoolean(meta.complete)
        out.writeByte(meta.appRecords.sumOf { app -> requireNotNull(APP_RECORD_BITS[app]) { "${app.label} has no record of its own." } })
        out.writeBoolean(meta.walletProfileRecord)
        out.write(accountProfileBits(meta.accountProfileRecords))
        when (meta.kind) {
            WalletKind.MNEMONIC -> {
                require(meta.accountKeys.size == meta.accountCount) { "A Mnemonic wallet needs a public key for each account." }
                out.writeUTF(requireNotNull(meta.masterFingerprintHex) { "A Mnemonic wallet needs its fingerprint." })
                out.writeInt(meta.accountKeys.size)
                for (key in meta.accountKeys) {
                    writeField(out, key.publicKey)
                    writeField(out, key.chainCode)
                    out.writeInt(key.parentFingerprint)
                }
            }
            WalletKind.SINGLE_KEY -> {
                require(
                    meta.accountCount == 1 && meta.accountKeys.isEmpty() && meta.masterFingerprintHex == null && meta.appRecords.isEmpty(),
                ) { "A Single Key wallet has one account, no account public key and no App record." }
                val publicKey = requireNotNull(meta.singleKeyPublicKey) { "A Single Key wallet stores the public key of its key." }
                out.write(publicKey)
            }
        }
    }

    fun decodeMeta(id: String, bytes: ByteArray): WalletMeta = readBytes(bytes) { input ->
        val version = input.readUnsignedByte()
        require(version == META_VERSION) { "Unknown record version $version." }
        val kind = WalletKind.fromWire(input.readUnsignedByte())
        val name = displayNameOf(input.readUTF())
        val createdAtMs = input.readLong()
        val deviceGenerated = input.readBoolean()
        val accountCount = input.readInt()
        val seedBackedUp = input.readBoolean()
        val complete = input.readBoolean()
        val appBits = input.readUnsignedByte()
        require(appBits and APP_RECORD_BITS.values.sum().inv() == 0) { "Unknown App record." }
        val appRecords = APP_RECORD_BITS.filterValues { appBits and it != 0 }.keys
        val walletProfileRecord = input.readBoolean()
        val profileBits = ByteArray(ACCOUNT_PROFILE_BYTES).also { input.readFully(it) }
        val accountProfileRecords = (0 until ACCOUNT_PROFILE_BYTES * 8).filter { (profileBits[it / 8].toInt() and (1 shl (it % 8))) != 0 }.toSet()
        require(accountProfileRecords.all { it < PairingCodec.MAX_ETHEREUM_ACCOUNTS }) { "Unknown account profile record." }
        when (kind) {
            WalletKind.MNEMONIC -> {
                val fingerprintHex = input.readUTF()
                require(MASTER_FINGERPRINT.matches(fingerprintHex)) { "A Mnemonic wallet stores its fingerprint as 8 lower-case hexadecimal digits." }
                val keys = List(input.readInt()) {
                    val publicKey = readField(input)
                    val chainCode = readField(input)
                    AccountXpub(publicKey, chainCode, input.readInt())
                }
                require(keys.size == accountCount) { "A Mnemonic wallet needs a public key for each account." }
                WalletMeta(
                    id = id,
                    name = name,
                    createdAtMs = createdAtMs,
                    deviceGenerated = deviceGenerated,
                    accountCount = accountCount,
                    masterFingerprintHex = fingerprintHex,
                    accountKeys = keys,
                    kind = kind,
                    seedBackedUp = seedBackedUp,
                    complete = complete,
                    appRecords = appRecords,
                    accountProfileRecords = accountProfileRecords,
                    walletProfileRecord = walletProfileRecord,
                )
            }
            WalletKind.SINGLE_KEY -> {
                require(accountCount == 1 && appRecords.isEmpty()) { "A Single Key wallet has one account and no App record." }
                val publicKey = ByteArray(SINGLE_KEY_PUBLIC_KEY_BYTES).also { input.readFully(it) }
                WalletMeta(
                    id = id,
                    name = name,
                    createdAtMs = createdAtMs,
                    deviceGenerated = deviceGenerated,
                    accountCount = accountCount,
                    masterFingerprintHex = null,
                    accountKeys = emptyList(),
                    kind = kind,
                    seedBackedUp = seedBackedUp,
                    complete = complete,
                    // Deriving the address refuses a key that is not a compressed public key on the curve, so the wallet is unreadable.
                    singleKeyPublicKey = publicKey,
                    accountProfileRecords = accountProfileRecords,
                    walletProfileRecord = walletProfileRecord,
                )
            }
        }
    }

    /** The account profile records [named] as a meta record writes them: account N is bit N % 8 of byte N / 8. */
    private fun accountProfileBits(named: Set<Int>): ByteArray = ByteArray(ACCOUNT_PROFILE_BYTES).also { bits ->
        named.forEach { index ->
            require(index in 0 until PairingCodec.MAX_ETHEREUM_ACCOUNTS) { "Account $index has no profile record." }
            bits[index / 8] = (bits[index / 8].toInt() or (1 shl (index % 8))).toByte()
        }
    }

    /** The bytes of the compressed public key a Single Key wallet stores. */
    private const val SINGLE_KEY_PUBLIC_KEY_BYTES = 33

    /** A master fingerprint as [HdWallet.masterFingerprintHex] writes it. */
    private val MASTER_FINGERPRINT = Regex("[0-9a-f]{8}")

    fun encodeSecret(words: List<String>, passphrase: String?): ByteArray {
        require(words.size in 1..MAX_WORDS) { "A wallet holds 1 to $MAX_WORDS words." }
        return writeBytes { out ->
            out.writeByte(MNEMONIC_SECRET_VERSION)
            out.writeByte(words.size)
            words.forEach { out.writeUTF(it) }
            out.writeBoolean(passphrase != null)
            if (passphrase != null) out.writeUTF(passphrase)
        }
    }

    fun encodeSingleKeySecret(privateKey: ByteArray): ByteArray {
        require(privateKey.size == PrivateKey.BYTES) { "A private key is ${PrivateKey.BYTES} bytes." }
        return writeBytes { out ->
            out.writeByte(SINGLE_KEY_SECRET_VERSION)
            out.write(privateKey)
        }
    }

    fun decodeSecret(bytes: ByteArray): WalletSecret = readBytes(bytes) { input ->
        when (val version = input.readUnsignedByte()) {
            MNEMONIC_SECRET_VERSION -> {
                val count = input.readUnsignedByte()
                require(count in 1..MAX_WORDS) { "Word count out of range." }
                val words = ArrayList<CharArray>(count)
                var built = false
                try {
                    repeat(count) { words += readUtfChars(input) }
                    val passphrase = if (input.readBoolean()) readUtfChars(input) else null
                    WalletSecret.Mnemonic(words, passphrase).also { built = true }
                } finally {
                    if (!built) words.forEach { it.fill('\u0000') }
                }
            }
            SINGLE_KEY_SECRET_VERSION -> {
                val key = ByteArray(PrivateKey.BYTES).also { input.readFully(it) }
                if (!PrivateKey.isValid(key)) {
                    key.fill(0)
                    throw IllegalArgumentException("Stored private key is out of range.")
                }
                WalletSecret.SingleKey(key)
            }
            else -> throw IllegalArgumentException("Unknown record version $version.")
        }
    }

    /** Runs [write] on a fresh stream and returns a copy of its bytes. The stream's own buffer is zeroed too. */
    internal fun writeBytes(write: (DataOutputStream) -> Unit): ByteArray {
        val buffer = WipingBuffer()
        try {
            DataOutputStream(buffer).use(write)
            return buffer.toByteArray()
        } finally {
            buffer.wipe()
        }
    }

    internal inline fun <T> readBytes(bytes: ByteArray, read: (DataInputStream) -> T): T =
        DataInputStream(ByteArrayInputStream(bytes)).use(read)

    /**
     * Reads one string that writeUTF wrote, from the same bytes readUTF reads, into a character array the caller
     * zeroes. No String is made, because a String cannot be zeroed. Bytes writeUTF cannot have written (a lead byte
     * it never writes, a raw 00 byte, a byte that is not 10xxxxxx where a continuation byte is due, an overlong form
     * other than C0 80 for U+0000) throw UTFDataFormatException.
     */
    private fun readUtfChars(input: DataInputStream): CharArray {
        val length = input.readUnsignedShort()
        val bytes = ByteArray(length)
        val chars = CharArray(length) // a character takes at least one byte, so this holds them all
        var count = 0
        try {
            input.readFully(bytes)
            var at = 0
            while (at < length) {
                val lead = bytes[at].toInt() and 0xff
                val size = when (lead shr 4) {
                    0 -> if (lead == 0) throw UTFDataFormatException("Malformed UTF-8 in a wallet secret.") else 1 // writeUTF writes U+0000 as C0 80
                    in 1..7 -> 1
                    12, 13 -> 2
                    14 -> 3
                    else -> throw UTFDataFormatException("Malformed UTF-8 in a wallet secret.")
                }
                if (at + size > length) throw UTFDataFormatException("Malformed UTF-8 in a wallet secret.")
                for (next in at + 1 until at + size) {
                    if ((bytes[next].toInt() and 0xc0) != 0x80) throw UTFDataFormatException("Malformed UTF-8 in a wallet secret.")
                }
                val code = when (size) {
                    1 -> lead
                    2 -> ((lead and 0x1f) shl 6) or (bytes[at + 1].toInt() and 0x3f)
                    else -> ((lead and 0x0f) shl 12) or ((bytes[at + 1].toInt() and 0x3f) shl 6) or
                        (bytes[at + 2].toInt() and 0x3f)
                }
                // writeUTF writes U+0000 as C0 80 and every other character in its shortest form: refuse any other overlong form.
                val overlong = (size == 2 && code in 0x01..0x7f) || (size == 3 && code < 0x800)
                if (overlong) throw UTFDataFormatException("Malformed UTF-8 in a wallet secret.")
                chars[count++] = code.toChar()
                at += size
            }
            return chars.copyOf(count)
        } finally {
            bytes.fill(0)
            chars.fill('\u0000')
        }
    }

    private fun writeField(out: DataOutputStream, bytes: ByteArray) {
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readField(input: DataInputStream): ByteArray {
        val size = input.readInt()
        require(size in 0..MAX_FIELD_BYTES) { "Field size out of range." }
        return ByteArray(size).also { input.readFully(it) }
    }

    /** A ByteArrayOutputStream that can zero its buffer, since toByteArray() leaves a copy of the data behind. */
    private class WipingBuffer : ByteArrayOutputStream() {
        fun wipe() {
            Arrays.fill(buf, 0.toByte())
            reset()
        }
    }
}

/**
 * The island's acceptance of a Bitcoin request whose review accepted it. The review refuses a key outside the account in the words it has
 * always given, so a [Verdict.Refused] reaches here only when the island refused what the review accepted. It is refused all the same, with
 * a reason about the request and never as an unreadable wallet (#2195).
 *
 * @throws BtcRefusedException with [BtcRefusal.KeyOutsideAccount] when the island refused the request
 */
internal fun acceptanceOf(verdict: Verdict<RequestAcceptance>): RequestAcceptance = when (verdict) {
    is Verdict.Accepted -> verdict.acceptance
    is Verdict.Refused -> throw BtcRefusedException(BtcRefusal.KeyOutsideAccount)
}
