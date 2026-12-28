package app.lumio.pair

import app.airvault.chains.evm.evmAddressOf
import app.lensly.app.autoAccountName
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.fitBytes
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.WalletRecordNames
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.byteVector
import fr.acinq.bitcoin.byteVector32
import java.nio.ByteBuffer

/**
 * The bytes of one paired wallet's records, as Lumio writes them into a wallet folder. Each record starts with a version byte. The META
 * and account records hold length-prefixed text and fixed fields in big-endian order, and the Bitcoin record holds the watch-only Accounts.
 * A record holds public data only. Every decoder rejects a record it cannot read in full, including one of a version it does not know. The caller
 * wipes such a pairing and reads it as unpaired. The META and account records also read the layouts that Lumio 1.1.0 wrote, so an update keeps
 * its wallets.
 */
internal object PairRecords {
    /** The layout of the META record: the account names, the base of the Auto-Names, and the number of Ethereum accounts. */
    private const val META_VERSION: Byte = 6

    /**
     * The layout of [META_VERSION] for a wallet whose Lensly announced in its pairing that it signs a cancel with every send ([Meta.signsCancel]).
     * The version byte carries the flag, so the record keeps the size that the island's `record_bytes` counts (FS-661 P1.2).
     */
    private const val META_VERSION_SIGNS_CANCEL: Byte = 7

    /**
     * The layout of [META_VERSION] for a wallet whose accounts carry no names: a wallet that Lumio 1.1.0 paired, which its first read rewrites
     * (#3188). Each name list holds one null name per account, so the record still counts the accounts of each chain, and its accounts show no
     * name beyond their Auto-Name, as before. It has the size of version 6 and never carries a feature flag.
     */
    private const val META_VERSION_NO_NAMES: Byte = 8

    /**
     * The layout of [META_VERSION] for a wallet whose Lensly announced in its pairing that its signature responses may carry map keys beyond the
     * ones Lumio knows ([Meta.mayAddSignatureKeys]). Like the cancel flag, the version byte carries it and the record keeps its size (FS-661 P1.2).
     */
    private const val META_VERSION_MAY_ADD_SIGNATURE_KEYS: Byte = 9

    /** The layout of [META_VERSION] for a wallet whose Lensly announced both features ([Meta.signsCancel] and [Meta.mayAddSignatureKeys]). */
    private const val META_VERSION_SIGNS_CANCEL_AND_MAY_ADD_SIGNATURE_KEYS: Byte = 10

    /**
     * The first of the four layouts of [META_VERSION] for a wallet whose pairing carried the version of its Lensly ([Meta.lenslyVersion]). The version
     * text follows the account names, with its length, so it takes the room of one more name. The version byte carries the two features:
     * [SIGNS_CANCEL_BIT] and [MAY_ADD_SIGNATURE_KEYS_BIT] are added to this byte.
     */
    private const val META_VERSION_LENSLY_VERSION: Byte = 11
    private const val SIGNS_CANCEL_BIT = 1
    private const val MAY_ADD_SIGNATURE_KEYS_BIT = 2
    private val META_VERSIONS_LENSLY_VERSION = META_VERSION_LENSLY_VERSION..META_VERSION_LENSLY_VERSION + SIGNS_CANCEL_BIT + MAY_ADD_SIGNATURE_KEYS_BIT

    /** The META layout of Lumio 1.1.0, which holds the address of each Ethereum account and no account names and no base. It is read, never written. */
    private const val META_VERSION_1_1: Byte = 4

    /** The layout of the account record: the address of the Ethereum account, then its name, label and group. */
    private const val ACCOUNT_VERSION: Byte = 5

    /** The account layout of Lumio 1.1.0, which holds no address: its META record does. It is read, never written. */
    private const val ACCOUNT_VERSION_1_1: Byte = 4

    /** In a META record, the length that stands for an Auto-Name base equal to the wallet's name, which is then not stored. */
    private const val BASE_IS_NAME = 0xFF

    /** In a META record, the length that stands for an account name that is its Auto-Name cut as the pairing cuts it ([cutAutoName]). */
    private const val CUT_AUTO_NAME = 0xFF

    /** The layout of the Bitcoin record. */
    private const val BITCOIN_VERSION: Byte = 2

    /** The layout of the Solana record: the count, then the 32-byte public key of each account. */
    private const val SOLANA_VERSION: Byte = 1
    private const val SOLANA_KEY_BYTES = 32

    /** The layout of the Algorand record: the count, then the 32-byte public key of each account. */
    private const val ALGORAND_VERSION: Byte = 1
    private const val ALGORAND_KEY_BYTES = 32
    private const val COMPRESSED_KEY_BYTES = 33
    private const val CHAIN_CODE_BYTES = 32
    private const val FINGERPRINT_BYTES = 4
    private const val UINT32_MASK = 0xFFFFFFFFL
    private const val UNSIGNED_BYTE_MASK = 0xFF
    private const val ACCOUNT_PATH_LENGTH = 3
    private const val BITCOIN_ACCOUNT_BYTES = 3 + ACCOUNT_PATH_LENGTH * FINGERPRINT_BYTES + COMPRESSED_KEY_BYTES + CHAIN_CODE_BYTES

    /** An Ethereum address in its EIP-55 form, which is what a META record of Lumio 1.1.0 holds for each account: "0x" and 40 hex digits. */
    private const val ADDRESS_CHARS = 42

    /** An Ethereum address as an account record holds it: its 20 bytes. */
    private const val ADDRESS_BYTES = 20
    private const val HEX_RADIX = 16

    /** The META record's fixed part before the name: the version, the fingerprint, the creation time and the name's length. */
    private const val META_HEADER_BYTES = 1 + FINGERPRINT_BYTES + 8 + 1

    /** The META record's account count, which follows the name. */
    private const val META_COUNT_BYTES = 1

    /** The bytes that the Auto-Name base takes beyond the wallet name: none when it is the name, which it is until the wallet is renamed. */
    fun baseRoom(name: String, base: String): Int = if (base == name) 0 else base.toByteArray(Charsets.UTF_8).size

    /**
     * The name that Lensly sends for account [index] when it has its Auto-Name under [base]: the Auto-Name, cut to [PairingCodec.MAX_NAME_BYTES]
     * as Lensly cuts every name it pairs. It is the Auto-Name itself unless a long base makes that longer.
     */
    fun cutAutoName(base: String, index: Int): String = fitBytes(autoAccountName(base, index), PairingCodec.MAX_NAME_BYTES)

    /**
     * The META record: the wallet's master fingerprint, when Lumio first paired it, its creation time, its name, the base of its Auto-Names, and the number of
     * its Ethereum accounts, each of which has an account record with its address. The name of each Bitcoin, Solana and Algorand account follows, in
     * account order: null for an account that shows its Auto-Name, empty for one whose name is its Auto-Name cut as the pairing cuts it ([cutAutoName]),
     * which the reader builds from the account's index and is not stored, and otherwise the name as Lensly sent it. A record that Lumio 1.1.0 wrote holds
     * the Ethereum addresses in [addresses1_1] instead, and no names. [signsCancel] is true when the wallet's pairing announced that its Lensly signs a
     * cancel with every send; a record of version 6 or 4 reads as false. [mayAddSignatureKeys] is true when the wallet's pairing announced that its
     * Lensly may add keys to its signature responses; a record of version 6, 7 or 8 reads as false. [noNames] is true for a wallet whose accounts
     * carry no names: a record that Lumio 1.1.0 wrote, whose name lists are empty, and its rewrite, whose name lists hold one null per account.
     * [written1_1] is true for a record that Lumio 1.1.0 wrote, which is read, never written. [lenslyVersion] is the version of the Lensly that the
     * wallet's pairing carried, and null for a pairing without one, which every record of version 4 or 6 to 10 is.
     */
    class Meta(
        val fingerprint: Long,
        val createdAtMs: Long,
        val name: String,
        val autoNameBase: String,
        val ethereumCount: Int,
        val bitcoinNames: List<String?>,
        val solanaNames: List<String?>,
        val algorandNames: List<String?>,
        val addresses1_1: List<String> = emptyList(),
        val signsCancel: Boolean = false,
        val mayAddSignatureKeys: Boolean = false,
        val noNames: Boolean = false,
        val written1_1: Boolean = false,
        val lenslyVersion: String? = null,
    ) {
        val otherNames: List<List<String?>> get() = listOf(bitcoinNames, solanaNames, algorandNames)
    }

    fun encodeMeta(meta: Meta): ByteArray {
        val name = meta.name.toByteArray(Charsets.UTF_8)
        require(name.size in 1..PairingCodec.MAX_NAME_BYTES) { "A wallet name holds 1 to ${PairingCodec.MAX_NAME_BYTES} bytes." }
        val base = meta.autoNameBase.toByteArray(Charsets.UTF_8)
        require(base.size <= PairingCodec.MAX_NAME_BYTES) { "An Auto-Name base holds at most ${PairingCodec.MAX_NAME_BYTES} bytes." }
        require(meta.ethereumCount in 0..PairingCodec.MAX_ETHEREUM_ACCOUNTS) {
            "A wallet holds 0 to ${PairingCodec.MAX_ETHEREUM_ACCOUNTS} accounts."
        }
        require(meta.addresses1_1.isEmpty() && !meta.written1_1) { "Only Lumio 1.1.0 kept the addresses in the wallet record." }
        require(!meta.noNames || (!meta.signsCancel && !meta.mayAddSignatureKeys && meta.lenslyVersion == null && meta.otherNames.all { list -> list.all { it == null } })) {
            "A wallet without names holds no name, no feature flag and no Lensly version."
        }
        val lenslyVersion = meta.lenslyVersion?.toByteArray(Charsets.UTF_8)
        require(lenslyVersion == null || lenslyVersion.size in 1..PairingCodec.MAX_NAME_BYTES) { "A Lensly version holds 1 to ${PairingCodec.MAX_NAME_BYTES} bytes." }
        val names = meta.otherNames.map { list -> list.map { it.orEmpty().toByteArray(Charsets.UTF_8) } }
        require(names.all { list -> list.all { it.size <= PairingCodec.MAX_NAME_BYTES } }) {
            "A name holds at most ${PairingCodec.MAX_NAME_BYTES} bytes."
        }
        // Each chain's name count is one byte, so a count above 255 would wrap and corrupt the record (#2216).
        require(meta.otherNames.all { it.size <= UNSIGNED_BYTE_MASK }) { "A chain holds at most 255 account names." }
        val namesBytes = names.sumOf { list -> META_COUNT_BYTES + list.sumOf { 1 + it.size } }
        val sameBase = meta.autoNameBase == meta.name
        val baseBytes = if (sameBase) 0 else base.size
        val size = META_HEADER_BYTES + name.size + 1 + baseBytes + META_COUNT_BYTES + namesBytes + (lenslyVersion?.let { 1 + it.size } ?: 0)
        require(size <= WalletRecordNames.META_CAPACITY) { "The account names take more room than the wallet record holds." }
        val buffer = ByteBuffer.allocate(size)
            .put(
                when {
                    meta.noNames -> META_VERSION_NO_NAMES
                    lenslyVersion != null -> (
                        META_VERSION_LENSLY_VERSION + (if (meta.signsCancel) SIGNS_CANCEL_BIT else 0) +
                            (if (meta.mayAddSignatureKeys) MAY_ADD_SIGNATURE_KEYS_BIT else 0)
                        ).toByte()
                    meta.signsCancel && meta.mayAddSignatureKeys -> META_VERSION_SIGNS_CANCEL_AND_MAY_ADD_SIGNATURE_KEYS
                    meta.signsCancel -> META_VERSION_SIGNS_CANCEL
                    meta.mayAddSignatureKeys -> META_VERSION_MAY_ADD_SIGNATURE_KEYS
                    else -> META_VERSION
                },
            )
            .putInt(meta.fingerprint.toInt())
            .putLong(meta.createdAtMs)
            .put(name.size.toByte())
            .put(name)
            .put((if (sameBase) BASE_IS_NAME else base.size).toByte())
            .put(if (sameBase) ByteArray(0) else base)
            .put(meta.ethereumCount.toByte())
        meta.otherNames.zip(names).forEach { (list, bytes) ->
            buffer.put(list.size.toByte())
            list.zip(bytes).forEach { (text, utf8) ->
                if (text == "") buffer.put(CUT_AUTO_NAME.toByte()) else buffer.put(utf8.size.toByte()).put(utf8)
            }
        }
        lenslyVersion?.let { buffer.put(it.size.toByte()).put(it) }
        return buffer.array()
    }

    fun decodeMeta(bytes: ByteArray): Meta {
        require(
            bytes.size > META_HEADER_BYTES && (
                bytes[0] in META_VERSIONS_LENSLY_VERSION || bytes[0] in listOf(
                    META_VERSION,
                    META_VERSION_SIGNS_CANCEL,
                    META_VERSION_NO_NAMES,
                    META_VERSION_MAY_ADD_SIGNATURE_KEYS,
                    META_VERSION_SIGNS_CANCEL_AND_MAY_ADD_SIGNATURE_KEYS,
                    META_VERSION_1_1,
                )
                ),
        ) { "Not a pairing record." }
        val version = bytes[0]
        val released = version == META_VERSION_1_1
        val noNames = released || version == META_VERSION_NO_NAMES
        // The features that the version byte of a record with a Lensly version carries, and null for every other record.
        val features = if (version in META_VERSIONS_LENSLY_VERSION) version - META_VERSION_LENSLY_VERSION else null
        val buffer = ByteBuffer.wrap(bytes)
        buffer.get()
        val fingerprint = buffer.int.toLong() and UINT32_MASK
        val createdAtMs = buffer.long
        val length = buffer.get().toInt() and UNSIGNED_BYTE_MASK
        require(length in 1..PairingCodec.MAX_NAME_BYTES && buffer.remaining() >= length + 1) { "Not a pairing record." }
        val name = String(bytes, buffer.position(), length, Charsets.UTF_8)
        buffer.position(buffer.position() + length)
        // Lumio 1.1.0 stored no base: its Auto-Names were built from the wallet's name.
        val baseLength = if (released) BASE_IS_NAME else buffer.get().toInt() and UNSIGNED_BYTE_MASK
        val storedBase = if (baseLength == BASE_IS_NAME) 0 else baseLength
        require(storedBase <= PairingCodec.MAX_NAME_BYTES && buffer.remaining() >= storedBase + META_COUNT_BYTES) { "Not a pairing record." }
        val autoNameBase = if (baseLength == BASE_IS_NAME) name else String(bytes, buffer.position(), storedBase, Charsets.UTF_8)
        buffer.position(buffer.position() + storedBase)
        val accountCount = buffer.get().toInt() and UNSIGNED_BYTE_MASK
        require(accountCount in 0..PairingCodec.MAX_ETHEREUM_ACCOUNTS) { "Not a pairing record." }
        // Lumio 1.1.0 kept the addresses here; a current record keeps each in its account record.
        val addresses = if (!released) {
            emptyList()
        } else {
            require(buffer.remaining() >= accountCount * ADDRESS_CHARS) { "Not a pairing record." }
            List(accountCount) { ByteArray(ADDRESS_CHARS).also { buffer.get(it) }.toString(Charsets.US_ASCII) }
        }
        require(addresses.all { evmAddressOf(it) == it }) { "Not a pairing record." }
        val (bitcoin, solana, algorand) = List(3) { if (released) emptyList() else namesIn(buffer) }
        val lenslyVersion = features?.let { lenslyVersionIn(buffer) }
        require(!buffer.hasRemaining()) { "Not a pairing record." }
        require(!noNames || listOf(bitcoin, solana, algorand).all { list -> list.all { it == null } }) { "Not a pairing record." }
        return Meta(
            fingerprint, createdAtMs, name, autoNameBase, accountCount, bitcoin, solana, algorand, addresses,
            signsCancel = features?.let { it and SIGNS_CANCEL_BIT != 0 }
                ?: (version == META_VERSION_SIGNS_CANCEL || version == META_VERSION_SIGNS_CANCEL_AND_MAY_ADD_SIGNATURE_KEYS),
            mayAddSignatureKeys = features?.let { it and MAY_ADD_SIGNATURE_KEYS_BIT != 0 }
                ?: (version == META_VERSION_MAY_ADD_SIGNATURE_KEYS || version == META_VERSION_SIGNS_CANCEL_AND_MAY_ADD_SIGNATURE_KEYS),
            noNames = noNames,
            written1_1 = released,
            lenslyVersion = lenslyVersion,
        )
    }

    /** The Lensly version that follows the account names of a META record: its length, then its text. */
    private fun lenslyVersionIn(buffer: ByteBuffer): String {
        require(buffer.hasRemaining()) { "Not a pairing record." }
        val length = buffer.get().toInt() and UNSIGNED_BYTE_MASK
        require(length in 1..PairingCodec.MAX_NAME_BYTES && buffer.remaining() >= length) { "Not a pairing record." }
        return ByteArray(length).also { buffer.get(it) }.toString(Charsets.UTF_8)
    }

    /**
     * The account names that follow the account count of a META record: a count, then each name with its length. Empty text is a null name, and
     * [CUT_AUTO_NAME] the empty name of an Auto-Name cut as the pairing cuts it.
     */
    private fun namesIn(buffer: ByteBuffer): List<String?> {
        require(buffer.hasRemaining()) { "Not a pairing record." }
        val count = buffer.get().toInt() and UNSIGNED_BYTE_MASK
        return List(count) {
            require(buffer.hasRemaining()) { "Not a pairing record." }
            val length = buffer.get().toInt() and UNSIGNED_BYTE_MASK
            if (length == CUT_AUTO_NAME) return@List ""
            require(length <= PairingCodec.MAX_NAME_BYTES && buffer.remaining() >= length) { "Not a pairing record." }
            ByteArray(length).also { buffer.get(it) }.toString(Charsets.UTF_8).ifEmpty { null }
        }
    }

    /**
     * One Ethereum account's record: its address, in EIP-55 form, and the name, label and group that Lensly gave it. An absent field is stored
     * with length 0. The address is null only in a record that Lumio 1.1.0 wrote, whose META record holds it instead.
     */
    class Account(val address: String?, val name: String?, val label: String?, val group: String?)

    fun encodeAccount(account: Account): ByteArray {
        val address = requireNotNull(account.address) { "An account record holds its address." }
        require(evmAddressOf(address) == address) { "An account's address is an Ethereum address in EIP-55 form." }
        val fields = listOf(account.name, account.label, account.group).map { it.orEmpty().toByteArray(Charsets.UTF_8) }
        require(fields[0].size <= PairingCodec.MAX_NAME_BYTES) { "A name holds at most ${PairingCodec.MAX_NAME_BYTES} bytes." }
        require(fields[1].size <= PairingCodec.MAX_LABEL_BYTES && fields[2].size <= PairingCodec.MAX_LABEL_BYTES) {
            "A label or group holds at most ${PairingCodec.MAX_LABEL_BYTES} bytes."
        }
        val buffer = ByteBuffer.allocate(1 + ADDRESS_BYTES + fields.sumOf { 1 + it.size }).put(ACCOUNT_VERSION)
        buffer.put(ByteArray(ADDRESS_BYTES) { address.substring(2 + 2 * it, 4 + 2 * it).toInt(HEX_RADIX).toByte() })
        fields.forEach { buffer.put(it.size.toByte()).put(it) }
        return buffer.array()
    }

    fun decodeAccount(bytes: ByteArray): Account {
        require(bytes.isNotEmpty() && (bytes[0] == ACCOUNT_VERSION || bytes[0] == ACCOUNT_VERSION_1_1)) { "Not an account record." }
        val released = bytes[0] == ACCOUNT_VERSION_1_1
        var position = 1
        val address = if (released) {
            null
        } else {
            require(bytes.size >= 1 + ADDRESS_BYTES) { "Not an account record." }
            position += ADDRESS_BYTES
            val hex = bytes.copyOfRange(1, position).joinToString("") { (it.toInt() and UNSIGNED_BYTE_MASK).toString(HEX_RADIX).padStart(2, '0') }
            requireNotNull(evmAddressOf("0x$hex")) { "Not an account record." }
        }
        fun field(maxBytes: Int): String? {
            require(position < bytes.size) { "Not an account record." }
            val length = bytes[position].toInt() and UNSIGNED_BYTE_MASK
            require(length <= maxBytes && position + 1 + length <= bytes.size) { "Not an account record." }
            val text = if (length == 0) null else String(bytes, position + 1, length, Charsets.UTF_8)
            position += 1 + length
            return text
        }
        val account = Account(
            address = address,
            name = field(PairingCodec.MAX_NAME_BYTES),
            label = field(PairingCodec.MAX_LABEL_BYTES),
            group = field(PairingCodec.MAX_LABEL_BYTES),
        )
        require(position == bytes.size) { "Not an account record." }
        return account
    }

    /** The SOLANA record: the count, then the public key of each Solana account, which is an Ed25519 key of 32 bytes. Public data only. */
    fun encodeSolana(keys: List<ByteArray>): ByteArray {
        require(keys.size in 1..PairImport.MAX_SOLANA_ACCOUNTS) { "A wallet holds 1 to ${PairImport.MAX_SOLANA_ACCOUNTS} Solana accounts." }
        require(keys.all { it.size == SOLANA_KEY_BYTES }) { "Not a Solana key." }
        val buffer = ByteBuffer.allocate(2 + keys.size * SOLANA_KEY_BYTES).put(SOLANA_VERSION).put(keys.size.toByte())
        keys.forEach { buffer.put(it) }
        return buffer.array()
    }

    /** The public keys of a SOLANA record, in account order. A record that is not one it can read in full is refused. */
    fun decodeSolana(bytes: ByteArray): List<ByteArray> {
        require(bytes.size >= 2 && bytes[0] == SOLANA_VERSION) { "Not a Solana record." }
        val count = bytes[1].toInt() and UNSIGNED_BYTE_MASK
        require(count in 1..PairImport.MAX_SOLANA_ACCOUNTS && bytes.size == 2 + count * SOLANA_KEY_BYTES) { "Not a Solana record." }
        return List(count) { index -> bytes.copyOfRange(2 + index * SOLANA_KEY_BYTES, 2 + (index + 1) * SOLANA_KEY_BYTES) }
    }

    /** The ALGORAND record: the count, then the public key of each Algorand account, which is an Ed25519 key of 32 bytes. Public data only. */
    fun encodeAlgorand(keys: List<ByteArray>): ByteArray {
        val limit = PairImport.MAX_ALGORAND_ACCOUNTS
        require(keys.size in 1..limit) { "A wallet holds 1 to $limit Algorand accounts." }
        require(keys.all { it.size == ALGORAND_KEY_BYTES }) { "Not an Algorand key." }
        val buffer = ByteBuffer.allocate(2 + keys.size * ALGORAND_KEY_BYTES).put(ALGORAND_VERSION).put(keys.size.toByte())
        keys.forEach { buffer.put(it) }
        return buffer.array()
    }

    /** The public keys of an ALGORAND record, in account order. A record that is not one it can read in full is refused. */
    fun decodeAlgorand(bytes: ByteArray): List<ByteArray> {
        require(bytes.size >= 2 && bytes[0] == ALGORAND_VERSION) { "Not an Algorand record." }
        val count = bytes[1].toInt() and UNSIGNED_BYTE_MASK
        require(count in 1..PairImport.MAX_ALGORAND_ACCOUNTS && bytes.size == 2 + count * ALGORAND_KEY_BYTES) { "Not an Algorand record." }
        return List(count) { index -> bytes.copyOfRange(2 + index * ALGORAND_KEY_BYTES, 2 + (index + 1) * ALGORAND_KEY_BYTES) }
    }

    /** The BITCOIN record: each watch-only Account's network, Script Type, path, compressed public key and chain code. */
    fun encodeBitcoin(accounts: List<BtcWatchOnlyAccount>): ByteArray {
        require(accounts.size in 1..PairImport.MAX_BITCOIN_KEYS) { "A wallet holds 1 to ${PairImport.MAX_BITCOIN_KEYS} Bitcoin accounts." }
        val buffer = ByteBuffer.allocate(2 + accounts.size * BITCOIN_ACCOUNT_BYTES).put(BITCOIN_VERSION).put(accounts.size.toByte())
        for (account in accounts) {
            require(account.path.path.size == ACCOUNT_PATH_LENGTH) { "A Bitcoin account path has three levels." }
            buffer.put(networkCode(account.network))
                .put(scriptCode(account.scriptType))
                .put(ACCOUNT_PATH_LENGTH.toByte())
            account.path.path.forEach { buffer.putInt(it.toInt()) }
            buffer.put(account.xpub.publickeybytes.toByteArray()).put(account.xpub.chaincode.toByteArray())
        }
        return buffer.array()
    }

    /** The Accounts of a BITCOIN record. [fingerprint] is the wallet's master fingerprint from its META record. */
    fun decodeBitcoin(bytes: ByteArray, fingerprint: Long): List<BtcWatchOnlyAccount> {
        require(bytes.size >= 2 && bytes[0] == BITCOIN_VERSION) { "Not a Bitcoin record." }
        val buffer = ByteBuffer.wrap(bytes)
        buffer.get()
        val count = buffer.get().toInt() and UNSIGNED_BYTE_MASK
        require(count in 1..PairImport.MAX_BITCOIN_KEYS && buffer.remaining() == count * BITCOIN_ACCOUNT_BYTES) { "Not a Bitcoin record." }
        return List(count) {
            val network = networkOf(buffer.get())
            val scriptType = scriptTypeOf(buffer.get())
            require(buffer.get().toInt() == ACCOUNT_PATH_LENGTH) { "Not a Bitcoin record." }
            val path = KeyPath(List(ACCOUNT_PATH_LENGTH) { buffer.int.toLong() and UINT32_MASK })
            val publicKey = ByteArray(COMPRESSED_KEY_BYTES).also { buffer.get(it) }
            val chainCode = ByteArray(CHAIN_CODE_BYTES).also { buffer.get(it) }
            val xpub = DeterministicWallet.ExtendedPublicKey(
                publickeybytes = publicKey.byteVector(),
                chaincode = chainCode.byteVector32(),
                depth = ACCOUNT_PATH_LENGTH,
                path = path,
                parent = 0L,
            )
            BtcWatchOnlyAccount(network, scriptType, fingerprint, path, xpub)
        }
    }

    private fun networkCode(network: BtcNetwork): Byte = when (network) {
        BtcNetwork.MAINNET -> 0
        BtcNetwork.TESTNET4 -> 1
    }

    private fun networkOf(code: Byte): BtcNetwork = when (code.toInt()) {
        0 -> BtcNetwork.MAINNET
        1 -> BtcNetwork.TESTNET4
        else -> throw IllegalArgumentException("Not a Bitcoin record.")
    }

    private fun scriptCode(scriptType: ScriptType): Byte = when (scriptType) {
        ScriptType.LEGACY -> 0
        ScriptType.NESTED_SEGWIT -> 1
        ScriptType.NATIVE_SEGWIT -> 2
        ScriptType.TAPROOT -> 3
    }

    private fun scriptTypeOf(code: Byte): ScriptType = when (code.toInt()) {
        0 -> ScriptType.LEGACY
        1 -> ScriptType.NESTED_SEGWIT
        2 -> ScriptType.NATIVE_SEGWIT
        3 -> ScriptType.TAPROOT
        else -> throw IllegalArgumentException("Not a Bitcoin record.")
    }
}
