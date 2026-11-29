package app.lumio.pair

import app.airvault.core.signer.AccountExport
import app.lensly.app.AddressBookEntry
import app.lensly.app.autoAccountName
import app.lensly.app.export.LabelledPairingGolden
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.data.net.Networks
import java.io.File
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * FS-661 P1 on Lumio: a pairing that Lensly encodes reads back through Lumio's import and its wallet records. Each of [SEEDS] seeds draws one
 * pairing with every field the payload has, at its empty and its largest sizes, within the limits that Lumio keeps. The pairing goes through the
 * frames that Lumio's camera scans, then [PairImport], then [PairedWallets.save] and [PairedWallets.list]. A failure names its seed.
 */
class PairReadBackPropertyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun generatedPairingsReadBackThroughTheImportAndTheWalletRecords() {
        for (seed in 0 until SEEDS) {
            try {
                val sent = generatedPairing(seed)
                val read = pairingOf(PairingCodec.urParts(sent, brotli = null))
                assertSamePairing(sent, read)
                assertStored(read, saveAndLoad(read, tmp.newFolder("seed-$seed")))
            } catch (failure: Throwable) {
                throw AssertionError("The generated pairing of seed $seed does not read back: ${failure.message}", failure)
            }
        }
    }

    /** The pairing that Lensly exported for a labelled wallet, read back the same way. */
    @Test
    fun theLensllyGoldenReadsBackThroughTheImportAndTheWalletRecords() {
        val read = pairingOf(LabelledPairingGolden.FRAMES)

        assertStored(read, saveAndLoad(read, tmp.newFolder("golden")))
    }

    /**
     * One pairing drawn from [seed]. Single-key chains are numbered from 0, so their accounts are the first ones of their pool, as Lumio requires. The
     * Bitcoin accounts are drawn from their pool at random. Names, labels and groups are random; a custom name of a Bitcoin, Solana or Algorand account
     * is kept only while it fits the room the wallet record has for them, and otherwise the account has its Auto-Name.
     */
    private fun generatedPairing(seed: Int): PairingPayload {
        val random = Random(seed)
        val name = text(random, NAME_PIECES)
        val base = when (random.nextInt(3)) {
            0 -> name
            1 -> text(random, NAME_PIECES)
            else -> ""
        }
        var ethereum = countOf(random, PairingCodec.MAX_ETHEREUM_ACCOUNTS)
        val bitcoin = countOf(random, PairImport.MAX_BITCOIN_KEYS)
        val solana = countOf(random, PairImport.MAX_SOLANA_ACCOUNTS)
        val algorand = countOf(random, PairImport.MAX_ALGORAND_ACCOUNTS)
        if (ethereum + bitcoin + solana + algorand == 0) ethereum = 1

        var room = PairRecords.MAX_NAME_ROOM - PairRecords.baseRoom(name, base) - (bitcoin + solana + algorand)
        fun account(export: AccountExport, sharesRoom: Boolean): PairingAccount {
            val auto = autoAccountName(base, export.signer.path[ACCOUNT_LEVEL].index)
            var custom = if (random.nextBoolean()) text(random, NAME_PIECES) else auto
            if (sharesRoom) {
                val size = custom.toByteArray(Charsets.UTF_8).size
                if (size <= room) room -= size else custom = auto
            }
            return PairingAccount(
                export = export,
                name = custom,
                label = if (random.nextBoolean()) text(random, LABEL_PIECES) else null,
                group = if (random.nextBoolean()) text(random, LABEL_PIECES) else null,
            )
        }

        val accounts = pools.ethereum.take(ethereum).map { account(it, sharesRoom = false) } +
            pools.bitcoin.shuffled(random).take(bitcoin).map { account(it, sharesRoom = true) } +
            pools.solana.take(solana).map { account(it, sharesRoom = true) } +
            pools.algorand.take(algorand).map { account(it, sharesRoom = true) }
        val addressBook = List(countOf(random, PairingCodec.MAX_ADDRESS_BOOK)) { index ->
            AddressBookEntry(
                id = if (random.nextBoolean()) UUID(random.nextLong(), random.nextLong()).toString() else "entry-$index-${text(random, ID_PIECES)}",
                address = pools.addresses[random.nextInt(pools.addresses.size)],
                name = text(random, ENTRY_NAME_PIECES),
                label = if (random.nextBoolean()) text(random, LABEL_PIECES) else null,
                group = if (random.nextBoolean()) text(random, LABEL_PIECES) else "",
            )
        }
        return PairingPayload(
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and UINT32_MASK,
            name = name,
            autoNameBase = base,
            accounts = accounts,
            addressBook = addressBook,
        )
    }

    /** Saves [read] into a new vault in [folder], and lists the one wallet it holds. */
    private fun saveAndLoad(read: PairingPayload, folder: File): PairedWallet {
        val session = VaultSession(VaultLayout(folder), MemoryKeystore(), VAULT_KEY)
        PairedWallets.save(session, read, nowMs = NOW)
        return PairedWallets.list(session).single()
    }

    /** Every field of the pairing that [read] holds is the field that [sent] encoded, on every account. */
    private fun assertSamePairing(sent: PairingPayload, read: PairingPayload) {
        assertEquals(sent.fingerprint, read.fingerprint)
        assertEquals(sent.name, read.name)
        assertEquals(sent.autoNameBase, read.autoNameBase)
        assertEquals(sent.accounts.map { it.fields() }, read.accounts.map { it.fields() })
        assertEquals(sent.addressBook, read.addressBook)
    }

    /**
     * What the wallet record keeps of [read]: the wallet, its Ethereum accounts with their names, labels and groups, its Bitcoin accounts with their
     * names, its Solana and Algorand keys with their names, and its Address Book. The labels and groups of Bitcoin, Solana and Algorand accounts have
     * no field in the wallet record, so they are not compared here.
     */
    private fun assertStored(read: PairingPayload, wallet: PairedWallet) {
        assertEquals(read.fingerprint, wallet.fingerprint)
        assertEquals(read.name, wallet.name)
        assertEquals(read.autoNameBase, wallet.autoNameBase)
        assertEquals(PairImport.ethereumAddressesOf(read), wallet.evmAddresses)
        assertEquals(
            PairImport.accountsOf(read, Networks.EIP155).map { listOf(it.name, it.label, it.group) },
            wallet.evmAccounts.map { listOf(it.name, it.label, it.group) },
        )
        assertEquals(PairImport.bitcoinAccountsOf(read).map { it.shape() }, wallet.bitcoin.map { it.shape() })
        assertEquals(PairImport.accountsOf(read, Networks.BIP122).map { it.name }, wallet.bitcoin.indices.map { wallet.bitcoinNameAt(it) })
        assertEquals(PairImport.solanaPublicKeysOf(read).map { it.toHex() }, wallet.solana.map { it.toHex() })
        assertEquals(PairImport.accountsOf(read, Networks.SOLANA).map { it.name }, wallet.solana.indices.map { wallet.solanaNameAt(it) })
        assertEquals(PairImport.algorandPublicKeysOf(read).map { it.toHex() }, wallet.algorand.map { it.toHex() })
        assertEquals(PairImport.accountsOf(read, Networks.ALGORAND).map { it.name }, wallet.algorand.indices.map { wallet.algorandNameAt(it) })
        assertEquals(read.addressBook, wallet.addressBook)
    }

    /** Every field of an account that the pairing carries. A key has no equality, so it is compared as hex. */
    private fun PairingAccount.fields(): List<Any?> = listOf(
        export.chain,
        export.signer,
        export.kind,
        export.publicKey.curve,
        export.publicKey.bytes.toHex(),
        export.chainCode?.toHex(),
        name,
        label,
        group,
    )

    private companion object {
        const val SEEDS = 200
        const val NOW = 1L
        const val ACCOUNT_LEVEL = 2
        const val NAME_PIECES = 24
        const val LABEL_PIECES = 16
        const val ENTRY_NAME_PIECES = 32
        const val ID_PIECES = 8
        const val BITCOIN_INDEXES = 13
        const val UINT32_MASK = 0xFFFF_FFFFL

        val VAULT_KEY = ByteArray(32) { (it * 7 + 3).toByte() }
    }
}

/**
 * The accounts that the generated pairings draw from, each within Lumio's limit for its chain: Ethereum, Solana and Algorand accounts numbered
 * from 0, and the Bitcoin accounts of both networks and all four Script Types. Each export is built once, from the fixture wallet.
 */
private val pools: Pools by lazy {
    Pools(
        ethereum = (0 until PairingCodec.MAX_ETHEREUM_ACCOUNTS).map { PairFixtures.ethereumAccount(it, "").export },
        bitcoin = BtcNetwork.entries.flatMap { network ->
            ScriptType.entries.flatMap { scriptType ->
                (0 until 13).map { index -> PairFixtures.bitcoinAccount(BtcAccount.fromSeed(PairFixtures.seed, network, scriptType, index).watchOnly(), "").export }
            }
        }.take(PairImport.MAX_BITCOIN_KEYS),
        solana = (0 until PairImport.MAX_SOLANA_ACCOUNTS).map { PairFixtures.solanaAccount(it, "").export },
        algorand = (0 until PairImport.MAX_ALGORAND_ACCOUNTS).map { PairFixtures.algorandAccount(it, "").export },
        addresses = (0 until PairingCodec.MAX_ETHEREUM_ACCOUNTS).map { PairFixtures.address(PairFixtures.seed, it) },
    )
}

private class Pools(
    val ethereum: List<AccountExport>,
    val bitcoin: List<AccountExport>,
    val solana: List<AccountExport>,
    val algorand: List<AccountExport>,
    val addresses: List<String>,
)

/** The number of items of one list: none, the largest, one, or a count drawn at random up to [max]. */
private fun countOf(random: Random, max: Int): Int = when (random.nextInt(4)) {
    0 -> 0
    1 -> max
    2 -> 1
    else -> random.nextInt(0, max + 1)
}

/** The pieces that a generated text is made of: Latin, accented, Cyrillic, CJK and one character beyond the BMP, all plain. */
private val TEXT_PIECES = listOf("A", "z", "0", " ", "é", "ß", "ж", "中", "Ü", "ï", "Ω", "😀")

/** A text of 1 to [maxPieces] pieces, never empty, and with no control or format character. */
private fun text(random: Random, maxPieces: Int): String =
    (0 until random.nextInt(1, maxPieces + 1)).joinToString("") { TEXT_PIECES[random.nextInt(TEXT_PIECES.size)] }.trim().ifEmpty { "A" }
