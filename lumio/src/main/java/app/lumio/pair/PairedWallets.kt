package app.lumio.pair

import app.lensly.app.AddressBookEntry
import app.lensly.app.InternalAccount
import app.lensly.app.addressKeyOf
import app.lensly.app.autoAccountName
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.plainName
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import app.lumio.BuildConfig
import app.lumio.btc.BtcAccountRef
import app.lumio.btc.BtcUsed
import app.lumio.btc.BtcUsedIndexes
import app.lumio.evm.EvmSentNonces
import app.lumio.ui.pair.updateNeedsTick
import app.lumio.data.net.Networks
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The chain families a paired wallet can hold. */
enum class PairChain { EVM, BITCOIN, SOLANA, ALGORAND }

/**
 * One Ethereum account of a paired wallet, as Lensly names it: its number N, its [address] (EIP-55, the address of m/44'/60'/N'/0/0), and its
 * name, label and group.
 */
data class PairedAccount(val index: Int, val address: String, val name: String?, val label: String?, val group: String?)

/**
 * A paired wallet: one Lensly wallet, identified by its master fingerprint, with the public data of its Apps. It holds no wallet key material.
 * [evmAccounts] are the Ethereum accounts, each with its address. [bitcoin] holds the watch-only Bitcoin Accounts, if any.
 * [autoNameBase] is the base of the Auto-Name of an account, which Lensly keeps when the wallet is renamed, so it can differ from [name].
 * [addressBook] is the Address Book that Lensly sent with the pairing, in the order it was sent. It is empty when there is none.
 * [solana] holds the public key of each Solana account, 32 bytes, in account order. Lumio shows each one's base58 address.
 * [algorand] holds the public key of each Algorand account, 32 bytes, in account order. Lumio shows each one's address.
 * [bitcoinKeys] holds the address keys of each Bitcoin account, in account order, as [BtcAddressKeys.of] derives them.
 * [bitcoinNames], [solanaNames] and [algorandNames] are the names Lensly's owner gave those accounts, one per account in account order, and null
 * for an account that has its Auto-Name, which [bitcoinNameAt], [solanaNameAt] and [algorandNameAt] build from [autoNameBase] and the account index. They are empty only for a
 * wallet built without them. Ethereum accounts carry their names in [evmAccounts].
 * [bookRank] is how recently the wallet's Address Book was paired: the higher, the later. A wallet with no book has -1.
 * [bitcoinUsed] holds the highest used index of each Bitcoin account, in account order, as [BtcUsedIndexes] keeps it. It sets how far [bitcoinKeys] reach.
 * [signsCancel] is true when the wallet's pairing announced that its Lensly signs a cancel with every send (#2806). A wallet paired before that, or by a
 * Lensly that does not announce it, holds false until it is paired again. [mayAddSignatureKeys] is true when the wallet's pairing announced that its
 * Lensly may add keys to its signature responses (pairing feature 2). A wallet paired before that, or by a Lensly that does not announce it, holds false
 * until it is paired again; the signature decoders refuse an unknown key unless it is true.
 * [lenslyVersion] is the version of the Lensly that the wallet was last paired with, such as "2.1.0". It is null when that pairing carried none, or was
 * saved by a Lumio that did not keep it, until the wallet is paired again.
 * [addressBookUnread] is true when the wallet's Address Book is unknown: the books record failed authentication or did not parse, or a pairing wrote
 * over such a record and this wallet's book was lost with it. Its [addressBook] is then empty, and a send review warns that the recipient was not
 * checked for a lookalike (#3581).
 */
data class PairedWallet(
    val id: String,
    val name: String,
    val autoNameBase: String = name,
    val fingerprint: Long,
    val createdAtMs: Long,
    val bitcoin: List<BtcWatchOnlyAccount>,
    val evmAccounts: List<PairedAccount> = emptyList(),
    val addressBook: List<AddressBookEntry> = emptyList(),
    val solana: List<ByteArray> = emptyList(),
    val algorand: List<ByteArray> = emptyList(),
    val bitcoinNames: List<String?> = emptyList(),
    val solanaNames: List<String?> = emptyList(),
    val algorandNames: List<String?> = emptyList(),
    val bookRank: Int = -1,
    val bitcoinUsed: List<BtcUsed> = emptyList(),
    val signsCancel: Boolean = false,
    val mayAddSignatureKeys: Boolean = false,
    val addressBookUnread: Boolean = false,
    val lenslyVersion: String? = null,
) {
    /**
     * The address keys of each Bitcoin account, from [BtcAddressKeys]: its addresses out to the window of its [bitcoinUsed]. They are read when the wallet
     * is built, on the thread that reads it, so no screen derives them. A copy with other accounts gives their [bitcoinUsed] too, and an account derived
     * before is read from the cache, not derived again. Build a wallet or a copy only inside a wallet read ([BtcAddressKeys.inOneRead]): one built
     * outside it after a lock keeps what it derives (#2927). A debug build throws for a Bitcoin account built outside a read (#2992).
     */
    val bitcoinKeys: List<List<String>> = bitcoin.mapIndexed { index, account ->
        check(!BuildConfig.DEBUG || BtcAddressKeys.inRead) { "A PairedWallet with a Bitcoin account is built outside BtcAddressKeys.inOneRead (#2992)." }
        BtcAddressKeys.of(id, account, bitcoinUsed.getOrElse(index) { BtcUsed.NONE }.window)
    }

    /** The address of each Ethereum account, in account order. Empty when the wallet holds no Ethereum account. */
    val evmAddresses: List<String>
        get() = evmAccounts.map { it.address }

    val families: Set<PairChain>
        get() = buildSet {
            if (evmAccounts.isNotEmpty()) add(PairChain.EVM)
            if (bitcoin.isNotEmpty()) add(PairChain.BITCOIN)
            if (solana.isNotEmpty()) add(PairChain.SOLANA)
            if (algorand.isNotEmpty()) add(PairChain.ALGORAND)
        }

    /** The name that the Bitcoin account at [index] shows: its custom name or its Auto-Name. Null for a wallet built without names. */
    fun bitcoinNameAt(index: Int): String? = bitcoinNames.getOrElse(index) { return null } ?: bitcoinAutoNameAt(index)

    /** The Auto-Name of the Bitcoin account at [index]: [autoNameBase] and the account number in its path. */
    /** The place of the Bitcoin account at [index] among the wallet's accounts, as its path numbers it. */
    fun bitcoinPlaceAt(index: Int): Int = (bitcoin[index].path.path[ACCOUNT_STEP] and INDEX_MASK).toInt()

    fun bitcoinAutoNameAt(index: Int): String = autoAccountName(autoNameBase, bitcoinPlaceAt(index))

    /** The name that the Solana account at [index] shows: its custom name or its Auto-Name. Null for a wallet built without names. */
    fun solanaNameAt(index: Int): String? = solanaNames.getOrElse(index) { return null } ?: autoAccountName(autoNameBase, index)

    /** The name that the Algorand account at [index] shows: its custom name or its Auto-Name. Null for a wallet built without names. */
    fun algorandNameAt(index: Int): String? = algorandNames.getOrElse(index) { return null } ?: autoAccountName(autoNameBase, index)

    internal companion object {
        const val ACCOUNT_STEP = 2
        const val INDEX_MASK = 0x7FFF_FFFFL
    }
}

/**
 * The Address Book that the Address Book page of Settings shows and its row counts: the books of [wallets] as one, in the order an entry was first seen.
 * An entry that wallets share, which has the same id, shows once, as the copy of the wallet whose book was paired last (a re-pair counts), so a rename that a re-pair brought is kept.
 */
fun sharedAddressBook(wallets: List<PairedWallet>): List<AddressBookEntry> =
    wallets.sortedBy { it.bookRank }.flatMap { it.addressBook }.associateBy { it.id }.values.toList()

/**
 * The keys of the addresses that a transaction of a Bitcoin account may be stored under: its receive and its change address, at each index within the
 * account's window (see [BtcUsed.window]). Each account's keys are derived once for each window and kept, so a wallet read again derives nothing. Derivation costs two public-key derivations per
 * address, and it runs when a wallet is read, on the background thread that reads it. A screen reads [PairedWallet.bitcoinKeys] and never derives.
 */
internal object BtcAddressKeys {
    private data class Key(val walletId: String, val descriptor: String, val window: Int)

    private val keys = ConcurrentHashMap<Key, List<String>>()
    private val count = AtomicInteger()

    /** How many times [clear] ran. A call to [of] that began before a clear does not keep what it derived. */
    private val generation = AtomicLong()

    /** How many derived keys are kept. A test reads it to check how many a wipe keeps. */
    internal val size: Int get() = keys.size

    /** Internal for tests only: runs in [of] after it notes the generation and before it derives, so a test can hold a call there. */
    @Volatile
    internal var onDerive: (() -> Unit)? = null

    /** Internal for tests only: runs in [clear] between the generation move and the map clear, so a test can hold a clear there. */
    @Volatile
    internal var onClear: (() -> Unit)? = null

    /** How many derivations have run, one per account and window. A test reads it to show that a read derives nothing again. */
    internal val derivations: Int get() = count.get()

    /** The generation that the wallet read running on this thread noted when it began, or null outside a read (see [inOneRead]). */
    private val readGeneration = ThreadLocal<Long?>()

    /** Whether a wallet read is running on this thread (see [inOneRead]). */
    internal val inRead: Boolean get() = readGeneration.get() != null

    /**
     * Runs [read], a wallet read, with the generation noted once at its start: every call to [of] it makes, also one that builds a copy of a
     * wallet at its end, checks against that generation, so an account it derives after a [clear] is not kept either. A nested read keeps the outer
     * read's generation.
     */
    fun <T> inOneRead(read: () -> T): T {
        if (readGeneration.get() != null) return read()
        readGeneration.set(generation.get())
        try {
            return read()
        } finally {
            readGeneration.remove()
        }
    }

    /** The keys of [account] on wallet [walletId] within [window] indexes. The first call for a key derives them; later calls read them. */
    fun of(walletId: String, account: BtcWatchOnlyAccount, window: Int = BtcAccount.GAP_LIMIT): List<String> {
        val key = Key(walletId, account.descriptor, window)
        val seen = readGeneration.get() ?: generation.get()
        onDerive?.invoke()
        val derived = keys.computeIfAbsent(key) {
            count.incrementAndGet()
            (0 until window).flatMap { index -> listOf(addressKeyOf(account.receiveAddress(index)), addressKeyOf(account.changeAddress(index))) }
        }
        // A clear since this call, or the wallet read that made it, began: what it derived predates the wipe, so the caller gets it and the cache does not keep it.
        if (generation.get() != seen) keys.remove(key, derived)
        return derived
    }

    /**
     * Forgets every derived key. It moves the generation first, so a call to [of] that began before it and stores its keys after it removes them
     * again: once it returns, every kept key was derived by a call that began after it.
     */
    fun clear() {
        generation.incrementAndGet()
        onClear?.invoke()
        keys.clear()
    }
}

/**
 * The accounts of [wallets], each keyed by [addressKeyOf] its address, with the name and label the pairing sent for it: an Ethereum, Solana or
 * Algorand account by its address, and a Bitcoin account by each of its [PairedWallet.bitcoinKeys], since a transaction is stored under every address it touched.
 * An account with no name keeps its Auto-Name, as Lensly names it.
 */
fun ownAccountsOf(wallets: List<PairedWallet>): Map<String, InternalAccount> = buildMap {
    wallets.forEach { wallet ->
        wallet.evmAccounts.forEach { account ->
            val autoName = autoAccountName(wallet.autoNameBase, account.index)
            put(addressKeyOf(account.address), InternalAccount(displayName = account.name, autoName = autoName, label = account.label, walletName = wallet.name, index = account.index))
        }
        wallet.bitcoin.forEachIndexed { index, _ ->
            val named = InternalAccount(wallet.bitcoinNames.getOrNull(index), wallet.bitcoinAutoNameAt(index), null, wallet.name, wallet.bitcoinPlaceAt(index))
            wallet.bitcoinKeys[index].forEach { put(it, named) }
        }
        wallet.solana.forEachIndexed { index, key ->
            put(addressKeyOf(SolanaAccount.addressOf(key)), InternalAccount(wallet.solanaNames.getOrNull(index), autoAccountName(wallet.autoNameBase, index), null, wallet.name, index))
        }
        wallet.algorand.forEachIndexed { index, key ->
            put(addressKeyOf(AlgorandAccount.addressOf(key)), InternalAccount(wallet.algorandNames.getOrNull(index), autoAccountName(wallet.autoNameBase, index), null, wallet.name, index))
        }
    }
}

/** The name each account shows as plain text. An account whose names have nothing visible left is left out, so a screen falls back to the address. */
fun Map<String, InternalAccount>.plainNames(): Map<String, String> = mapNotNull { (key, account) -> account.plainName()?.let { key to it } }.toMap()

/** The result of a save: the wallet that now holds the pairing, and whether this save created it. False means an update. */
data class PairSaved(val id: String, val created: Boolean)

/**
 * Thrown by [PairedWallets.save] for an update that the owner did not compare and that adds accounts or Address Book entries ([updateNeedsTick]): a
 * pairing code carries no signature, so such an update waits for the box of the review (#3654). Nothing is written.
 */
class PairNeedsTick : IllegalStateException("The update adds accounts or Address Book entries that were not compared with Lensly.")

/**
 * The paired wallets of an open Lumio vault. Each is one wallet folder of the vault, so its records are sealed with the wallet's own key:
 * META holds the fingerprint, the creation time, the name, the address of each Ethereum account and the name of each other account, each Ethereum
 * account's record holds its name, label and group, and the BITCOIN record holds the watch-only Accounts. A pairing whose fingerprint is already paired replaces that wallet's
 * records, and never adds a second one.
 */
object PairedWallets {

    /**
     * The paired wallets, oldest first, each with its Address Book. A folder with no META record is left out, and so is one whose pairing record
     * does not read in full, which is kept as it is (see [readOrNull]). A book record that does not read is kept as it is, and every wallet reads with
     * [PairedWallet.addressBookUnread] (#3581).
     */
    fun list(session: VaultSession): List<PairedWallet> {
        onListRead?.invoke()
        return BtcAddressKeys.inOneRead { listInOneRead(session) }
    }

    private fun listInOneRead(session: VaultSession): List<PairedWallet> {
        // A record that does not read is kept, not wiped: every book is unknown, and no review may take it as an empty one (#3581).
        val stored = try {
            PairAddressBooks.read(session)
        } catch (e: VaultException) {
            null
        }
        val books = stored?.books.orEmpty()
        // The wallets are read once per write: each read costs a Keystore call, and every screen asks for them. A scan raises an account's highest used
        // index without a wallet write, and a vault record write does not move the write count, so the indexes are read at each list and compared.
        val ids = session.listWallets()
        val writes = session.writeCount
        val used = BtcUsedIndexes.read(session)
        val (cached, forgotten) = synchronized(kept) { kept[session] to forgets }
        val wallets = cached?.takeIf { it.writes == writes && it.ids == ids && it.used == used }?.wallets
            ?: ids.mapNotNull { id -> readOrNull(session, id, used) }.also {
                // A forget since this read began means the session was locked: keep nothing, or a lock would not drop it.
                synchronized(kept) { if (forgets == forgotten) kept[session] = Kept(writes, ids, used, it) }
            }
        val rank = books.keys.withIndex().associate { it.value to it.index }
        return wallets.map {
            it.copy(addressBook = books[it.id].orEmpty(), bookRank = rank[it.id] ?: -1, addressBookUnread = stored == null || it.id in stored.lost)
        }.sortedBy { it.createdAtMs }
    }

    /** The wallets read at a write count and highest used indexes, for the session that read them. A closed session drops out with its key. */
    internal class Kept(val writes: Long, val ids: List<String>, val used: Map<String, BtcUsed>, val wallets: List<PairedWallet>)

    /** Internal for tests only: production code must not touch it outside [list] and [forget]. */
    internal val kept = java.util.WeakHashMap<VaultSession, Kept>()

    /** How many times [forget] ran, guarded by [kept]. A [list] that began before a forget does not store what it read. */
    private var forgets = 0L

    /** Drops the wallets kept for [session] and the derived Bitcoin keys, so no read of them outlives a lock. [LumioVault.wipe] calls it. */
    fun forget(session: VaultSession) {
        synchronized(kept) {
            forgets++
            kept.remove(session)
            BtcAddressKeys.clear()
        }
    }

    internal fun isKept(session: VaultSession): Boolean = synchronized(kept) { kept.containsKey(session) }

    /**
     * The paired wallet in folder [id], or null when the folder is not paired or the owner removed it. A folder that [list] does not list is null
     * without reading its key. It reads that folder only, where [list] reads every folder. Its [PairedWallet.addressBook] is empty: [list] is the
     * read that holds the Address Book.
     */
    fun get(session: VaultSession, id: String): PairedWallet? = BtcAddressKeys.inOneRead {
        if (id in session.listWallets()) readOrNull(session, id, BtcUsedIndexes.read(session)) else null
    }

    /**
     * Stores [pairing], as Lensly exported it. Lensly is the source of truth: the names, labels and groups, the accounts, the keys and the
     * Address Book replace what Lumio held for the same fingerprint, so an account or an entry that Lensly no longer lists is removed. A new
     * fingerprint makes a new wallet. A pairing that gives an account path of the readable wallet of its fingerprint another key or address is
     * refused, and nothing is written (see [refusalOf]). A save that is not [compared] (the review's box is not ticked) of an update that adds accounts
     * or Address Book entries to the wallet it replaces, readable or not ([unreadableWith]), is refused too: the check reads the wallet that the save
     * writes over, under the save lock (#3654). The review passes its box; every other caller saves as compared.
     * @throws PairingRefusal with the refusal that [refusalOf] gives.
     * @throws PairNeedsTick for an update that is not [compared] and adds accounts or Address Book entries.
     */
    fun save(session: VaultSession, pairing: PairingPayload, nowMs: Long, compared: Boolean = true): PairSaved = synchronized(saveLock) {
        val stored = list(session).firstOrNull { it.fingerprint == pairing.fingerprint }
        onSaveRead?.invoke()
        // The check runs here, not only on the review, so no caller can store a changed key (issue #1901).
        refusalFor(stored, pairing)?.let { throw PairingRefusal(it) }
        val replaced = stored ?: unreadableWith(session, pairing.fingerprint)
        if (!compared && replaced != null && updateNeedsTick(PairAccountDiff.diff(replaced, pairing).added, PairBookDiff.diff(replaced.addressBook, pairing.addressBook))) {
            throw PairNeedsTick()
        }
        val id = replaced?.id ?: session.createWallet()
        try {
            session.putRecords(id, recordsFor(pairing, createdAtMs = replaced?.createdAtMs ?: nowMs), deletesFor(pairing))
            PairAddressBooks.replace(session, id, pairing.addressBook)
        } catch (e: Throwable) {
            if (replaced == null) session.deleteWallet(id)
            throw e
        }
        PairSaved(id, created = replaced == null)
    }

    /**
     * Saves run one at a time. The read of the stored wallets and the create that follows it must not interleave with another save of the
     * same fingerprint, or both create a wallet and the vault holds two (#3666, #3680).
     */
    private val saveLock = Any()

    /** Internal for tests only: runs in [save] after it reads the stored wallets, inside the save lock, so a test can hold a save there. */
    @Volatile
    internal var onSaveRead: (() -> Unit)? = null

    /** Internal for tests only: runs in [list] before it reads the wallets, so a test can hold a list read there. */
    @Volatile
    internal var onListRead: (() -> Unit)? = null

    /**
     * The refusal that [save] gives [pairing], or null when it would save it: a pairing with the fingerprint of a readable paired wallet that gives
     * one of the wallet's account paths another key or address is refused (see [PairAccountDiff]). A wallet of that fingerprint that does not read
     * is replaced, as it always was, since nothing of it can be compared.
     */
    fun refusalOf(session: VaultSession, pairing: PairingPayload): String? =
        refusalFor(list(session).firstOrNull { it.fingerprint == pairing.fingerprint }, pairing)

    /** The refusal of [pairing] against [stored], the readable wallet of its fingerprint, or null when there is none or nothing conflicts. */
    private fun refusalFor(stored: PairedWallet?, pairing: PairingPayload): String? =
        stored?.takeIf { PairAccountDiff.diff(it, pairing).conflict }?.let { PairAccountDiff.refusal(it.name) }

    /**
     * Erases the paired wallet [id], its records, its Address Book, the highest used indexes of its Bitcoin accounts and the nonces of its EVM sends.
     * The folder keeps its shape, as every wallet folder does. Deleting is the only signal that the pairing is gone, since an unreadable pairing keeps
     * its indexes.
     */
    fun delete(session: VaultSession, id: String) {
        session.deleteWallet(id)
        PairAddressBooks.replace(session, id, emptyList())
        BtcUsedIndexes.dropWallet(session, id)
        EvmSentNonces.dropWallet(session, id)
    }

    /**
     * The records that hold [pairing], written in one step: the META record, an account record for each Ethereum account with its address, and the
     * Bitcoin, Solana and Algorand records.
     */
    private fun recordsFor(pairing: PairingPayload, createdAtMs: Long): Map<String, ByteArray> {
        val ethereum = PairImport.accountsOf(pairing, Networks.EIP155)
        val meta = PairRecords.Meta(
            fingerprint = pairing.fingerprint,
            createdAtMs = createdAtMs,
            name = pairing.name,
            autoNameBase = pairing.autoNameBase,
            ethereumCount = ethereum.size,
            bitcoinNames = PairImport.storedNamesOf(pairing, Networks.BIP122),
            solanaNames = PairImport.storedNamesOf(pairing, Networks.SOLANA),
            algorandNames = PairImport.storedNamesOf(pairing, Networks.ALGORAND),
            signsCancel = pairing.signsCancel,
            mayAddSignatureKeys = pairing.mayAddSignatureKeys,
            lenslyVersion = pairing.lenslyVersion,
        )
        val records = mutableMapOf(WalletRecordNames.META to PairRecords.encodeMeta(meta))
        for ((index, address) in PairImport.ethereumAddressesOf(pairing).withIndex()) {
            val account = ethereum[index]
            records[WalletRecordNames.account(index)] = PairRecords.encodeAccount(
                PairRecords.Account(address = address, name = account.name, label = account.label, group = account.group),
            )
        }
        val bitcoin = PairImport.bitcoinAccountsOf(pairing)
        if (bitcoin.isNotEmpty()) records[WalletRecordNames.BITCOIN] = PairRecords.encodeBitcoin(bitcoin)
        val solana = PairImport.solanaPublicKeysOf(pairing)
        if (solana.isNotEmpty()) records[WalletRecordNames.SOLANA] = PairRecords.encodeSolana(solana)
        val algorand = PairImport.algorandPublicKeysOf(pairing)
        if (algorand.isNotEmpty()) records[WalletRecordNames.ALGORAND] = PairRecords.encodeAlgorand(algorand)
        return records
    }

    /**
     * The records of [pairing] that a wallet holding it must not keep: the account records past its last account, and the Bitcoin, Solana and
     * Algorand records when the pairing holds none of those accounts.
     */
    private fun deletesFor(pairing: PairingPayload): List<String> {
        val count = PairImport.accountsOf(pairing, Networks.EIP155).size
        val accounts = (count until PairingCodec.MAX_ETHEREUM_ACCOUNTS).map { WalletRecordNames.account(it) }
        val bitcoin = if (PairImport.bitcoinAccountsOf(pairing).isEmpty()) listOf(WalletRecordNames.BITCOIN) else emptyList()
        val solana = if (PairImport.solanaPublicKeysOf(pairing).isEmpty()) listOf(WalletRecordNames.SOLANA) else emptyList()
        val algorand = if (PairImport.algorandPublicKeysOf(pairing).isEmpty()) listOf(WalletRecordNames.ALGORAND) else emptyList()
        return accounts + bitcoin + solana + algorand
    }

    /**
     * The paired wallet in folder [id], or null when its record does not read in full. The folder is kept as it is. A record that
     * authenticates but does not read belongs to another format, and reading or pairing another wallet must not remove it. Such a folder
     * reads as unpaired. A pairing with its fingerprint replaces it when its META record reads (see [unreadableWith]).
     */
    private fun readOrNull(session: VaultSession, id: String, used: Map<String, BtcUsed>): PairedWallet? = try {
        read(session, id, used)
    } catch (e: IllegalArgumentException) {
        null
    }

    /**
     * The kept wallet whose META record reads and holds [fingerprint] while another of its records does not, or null. A pairing of that fingerprint
     * replaces its records, so it never adds a second wallet beside it. Nothing else of it can be compared, so it holds its folder, name and creation
     * time only, with no accounts and no Address Book: every account and entry of such a pairing is added (#3654).
     */
    internal fun unreadableWith(session: VaultSession, fingerprint: Long): PairedWallet? = session.listWallets().firstNotNullOfOrNull { id ->
        val meta = try {
            session.getRecord(id, WalletRecordNames.META)?.let { PairRecords.decodeMeta(it) }
        } catch (e: IllegalArgumentException) {
            null
        }
        meta?.takeIf { it.fingerprint == fingerprint }?.let {
            PairedWallet(id = id, name = it.name, autoNameBase = it.autoNameBase, fingerprint = it.fingerprint, createdAtMs = it.createdAtMs, bitcoin = emptyList())
        }
    }

    /**
     * The paired wallet in folder [id], or null when the folder has no META record. A record that does not read in full throws. [used] holds the highest
     * used index of each Bitcoin account, which sets the addresses that the wallet recognises (see [BtcUsedIndexes]).
     */
    private fun read(session: VaultSession, id: String, used: Map<String, BtcUsed>): PairedWallet? {
        // One call reads every record of the folder, so the wallet's key is unwrapped once, not once per record.
        val records = session.getRecords(
            id,
            listOf(WalletRecordNames.META, WalletRecordNames.BITCOIN, WalletRecordNames.SOLANA, WalletRecordNames.ALGORAND) +
                (0 until PairingCodec.MAX_ETHEREUM_ACCOUNTS).map { WalletRecordNames.account(it) },
        )
        val meta = records[WalletRecordNames.META]?.let { PairRecords.decodeMeta(it) } ?: return null
        val accounts = List(meta.ethereumCount) { index ->
            val account = PairRecords.decodeAccount(records[WalletRecordNames.account(index)] ?: return null)
            // Lumio 1.1.0 kept the address in the META record, and a current record keeps it in the account record.
            val address = requireNotNull(meta.addresses1_1.getOrNull(index) ?: account.address) { "An account record has no address." }
            PairedAccount(index, address, account.name, account.label, account.group)
        }
        val bitcoin = records[WalletRecordNames.BITCOIN]
            ?.let { PairRecords.decodeBitcoin(it, meta.fingerprint) }
            .orEmpty()
        val solana = records[WalletRecordNames.SOLANA]?.let { PairRecords.decodeSolana(it) }.orEmpty()
        val algorand = records[WalletRecordNames.ALGORAND]?.let { PairRecords.decodeAlgorand(it) }.orEmpty()
        // A record that Lumio 1.1.0 wrote holds no names, so it cannot tell a record that does not open from an absent one until its first read
        // rewrites it (see [rewrite1_1]). The rewrite holds one null name per account, and its accounts, like those of Lumio 1.1.0, show no name
        // beyond their Auto-Name.
        val named = listOf(meta.bitcoinNames to bitcoin.size, meta.solanaNames to solana.size, meta.algorandNames to algorand.size)
        require(named.all { (names, count) -> names.isEmpty() || names.size == count }) { "A name is missing from the wallet record." }
        // An empty name is an Auto-Name cut as the pairing cuts it: it is built again from the account's index, so it reads as Lensly sent it.
        fun sent(names: List<String?>, indexOf: (Int) -> Int): List<String?> =
            if (meta.noNames) emptyList() else names.mapIndexed { position, name -> if (name == "") PairRecords.cutAutoName(meta.autoNameBase, indexOf(position)) else name }
        val wallet = PairedWallet(
            id = id,
            name = meta.name,
            autoNameBase = meta.autoNameBase,
            fingerprint = meta.fingerprint,
            createdAtMs = meta.createdAtMs,
            bitcoin = bitcoin,
            evmAccounts = accounts,
            solana = solana,
            algorand = algorand,
            bitcoinNames = sent(meta.bitcoinNames) { (bitcoin[it].path.path[PairedWallet.ACCOUNT_STEP] and PairedWallet.INDEX_MASK).toInt() },
            solanaNames = sent(meta.solanaNames) { it },
            algorandNames = sent(meta.algorandNames) { it },
            bitcoinUsed = bitcoin.map { used[BtcAccountRef(id, it).key] ?: BtcUsed.NONE },
            signsCancel = meta.signsCancel,
            mayAddSignatureKeys = meta.mayAddSignatureKeys,
            lenslyVersion = meta.lenslyVersion,
        )
        if (meta.written1_1) rewrite1_1(session, id, records.getValue(WalletRecordNames.META), meta, accounts, wallet)
        return wallet
    }

    /**
     * Internal for tests only: runs during the rewrite of a wallet that Lumio 1.1.0 wrote, with false after the read and before the rewrite takes the
     * session lock, and with true under the lock, after the META record was found unchanged and before the write.
     */
    @Volatile
    internal var rewriteHook: ((locked: Boolean) -> Unit)? = null

    /**
     * Rewrites [wallet], read from a META record of Lumio 1.1.0 ([metaBytes], decoded as [meta]) and its Ethereum [accounts], in the current layout
     * (#3188). That META record counts no Bitcoin, Solana or Algorand accounts, so a record of them that does not open would read as no accounts;
     * once rewritten, the counts in the META record make it read as unreadable. The account records go first and the META record last, in one write
     * under the session lock, and only while the META record still holds [metaBytes]: one that a pairing or a removal changed since the read is left
     * as it is. A crash between the files leaves account records that the old META record still reads. A write that fails changes nothing, and the
     * next read tries again. Damage done before this first read is not seen.
     */
    private fun rewrite1_1(session: VaultSession, id: String, metaBytes: ByteArray, meta: PairRecords.Meta, accounts: List<PairedAccount>, wallet: PairedWallet) {
        rewriteHook?.invoke(false)
        val current = PairRecords.Meta(
            fingerprint = meta.fingerprint,
            createdAtMs = meta.createdAtMs,
            name = meta.name,
            autoNameBase = meta.autoNameBase,
            ethereumCount = meta.ethereumCount,
            bitcoinNames = List(wallet.bitcoin.size) { null },
            solanaNames = List(wallet.solana.size) { null },
            algorandNames = List(wallet.algorand.size) { null },
            noNames = true,
        )
        // buildMap keeps the order of its entries, which is the order putRecords writes the files in.
        val records = buildMap {
            accounts.forEach { put(WalletRecordNames.account(it.index), PairRecords.encodeAccount(PairRecords.Account(it.address, it.name, it.label, it.group))) }
            put(WalletRecordNames.META, PairRecords.encodeMeta(current))
        }
        try {
            synchronized(session) {
                if (session.getRecord(id, WalletRecordNames.META)?.contentEquals(metaBytes) == true) {
                    rewriteHook?.invoke(true)
                    session.putRecords(id, records, emptyList())
                }
            }
        } catch (e: IllegalStateException) {
            // A locked session or a vault failure: the wallet stays in the layout of Lumio 1.1.0, which reads as before.
        } catch (e: IllegalArgumentException) {
            // The wallet was removed since the read.
        } catch (e: java.io.IOException) {
            // A file that could not be written: putRecords put the others back.
        }
    }
}
