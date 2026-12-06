package app.lumio.pair

import app.airvault.core.signer.AccountExport
import app.lensly.app.ADDRESS_NOTES_MAX_LENGTH
import app.lensly.app.AddressBookEntry
import app.lensly.app.autoAccountName
import app.lensly.app.export.BrotliCompressor
import app.lensly.app.export.BrotliDecompressor
import app.lensly.app.export.LabelledPairingGolden
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.data.net.Networks
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * FS-661 P1 on Lumio: a pairing that Lensly encodes reads back through Lumio's import and its wallet records. Each of [SEEDS] seeds draws one
 * pairing with every field the pairing carries, at its empty and its largest sizes, within the limits that Lumio keeps. Address Book notes are
 * not carried (#1989), so they are drawn and asserted absent. The pairing goes through the frames that Lumio's camera scans, then [PairImport],
 * then [PairedWallets.save] and [PairedWallets.list]. A failure names its seed.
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

    /**
     * #2048: the pairing with the most names Lensly can send reads back with every name as Lensly sent it. The wallet name and the base take 96
     * bytes each, so Lensly cuts every Auto-Name to the base. Each Ethereum account has a name of 96 bytes, a label and a group. The Bitcoin
     * accounts with the shortest addresses are named with 96 bytes each, as many as Lensly's own Bitcoin record holds ([lenslyBitcoinAccountBytes]),
     * and the others fill it up to 100 accounts. 100 Solana and 100 Algorand accounts show their Auto-Names, which is all Lensly sends for them.
     */
    @Test
    fun theMostNamesLenslyCanSendReadBackAsSent() {
        val name = "中".repeat(PairingCodec.MAX_NAME_BYTES / 3)
        val base = "基".repeat(PairingCodec.MAX_NAME_BYTES / 3)
        val longest = "名".repeat(PairingCodec.MAX_NAME_BYTES / 3)
        val label = "L".repeat(PairingCodec.MAX_LABEL_BYTES)
        val bitcoin = mutableListOf<Pair<PoolBitcoin, String?>>()
        var record = LENSLY_BITCOIN_HEADER
        for (candidate in pools.bitcoin.sortedBy { it.address.length }) {
            val named = lenslyBitcoinAccountBytes(candidate.address, longest, null, null)
            val unnamed = lenslyBitcoinAccountBytes(candidate.address, null, null, null)
            val custom = when {
                record + named <= LENSLY_BITCOIN_CAPACITY -> longest
                record + unnamed <= LENSLY_BITCOIN_CAPACITY -> null
                else -> break
            }
            record += if (custom == null) unnamed else named
            bitcoin += candidate to custom
        }
        fun sentBy(export: AccountExport, custom: String?, label: String? = null): PairingAccount =
            PairingAccount(export, cut(custom ?: autoAccountName(base, export.signer.path[ACCOUNT_LEVEL].index)), label, label)
        val sent = PairingPayload(
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and UINT32_MASK,
            name = name,
            autoNameBase = base,
            accounts = pools.ethereum.map { sentBy(it, longest, label) } +
                bitcoin.sortedBy { pools.bitcoin.indexOf(it.first) }.map { (account, custom) -> sentBy(account.export, custom) } +
                pools.solana.map { sentBy(it, null) } +
                pools.algorand.map { sentBy(it, null) },
        )
        // More than the 3800 bytes that Lumio kept for these names before #2048, when it gave the rest their Auto-Names.
        assertTrue(bitcoin.count { it.second != null } * PairingCodec.MAX_NAME_BYTES > 3800)

        val read = pairingOf(PairingCodec.urParts(sent, brotli = null))
        assertSamePairing(sent, read)
        assertStored(read, saveAndLoad(read, tmp.newFolder("lensly-maximum")))
    }

    /**
     * The Brotli fixtures of [BROTLI_FIXTURES] seeds, encoded by the repo's own Brotli encoder (scripts/fixtures/make-pairing-brotli-fixtures.sh).
     * Each one is compressed (encoding 2), and reads back through the real import to the payload the generator draws for its seed. A stale fixture
     * fails here, because its payload no longer matches the generator's.
     */
    @Test
    fun theBrotliFixturesReadBackThroughTheImportAndTheWalletRecords() {
        val seeds = resourceLines("pair-brotli/seeds.txt").map { it.toInt() }
        assertEquals(BROTLI_FIXTURES, seeds.size)
        for (seed in seeds) {
            try {
                val frames = resourceLines("pair-brotli/seed-$seed.txt")
                assertCompressed(frames)
                val sent = generatedPairing(seed)
                val read = pairingOf(frames)
                assertSamePairing(sent, read)
                assertStored(read, saveAndLoad(read, tmp.newFolder("brotli-$seed")))
            } catch (failure: Throwable) {
                throw AssertionError("The Brotli fixture of seed $seed does not read back: ${failure.message}", failure)
            }
        }
    }

    /**
     * Writes the fixtures that the test above reads, and the list of their seeds. The seeds are chosen by [fixtureSeeds] from the seeds whose body
     * Brotli makes smaller. It runs only when scripts/fixtures/make-pairing-brotli-fixtures.sh sets PAIR_BROTLI_FIXTURES and PAIR_BROTLI_HOST.
     */
    @Test
    fun writesThePairBrotliFixtures() {
        val folder = System.getenv("PAIR_BROTLI_FIXTURES")?.let(::File)
        assumeTrue("set by scripts/fixtures/make-pairing-brotli-fixtures.sh", folder != null)
        val encoder = HostBrotli(requireNotNull(System.getenv("PAIR_BROTLI_HOST")))
        val compressible = (0 until SEEDS).mapNotNull { seed ->
            val payload = generatedPairing(seed)
            val frames = PairingCodec.urParts(payload, encoder)
            if (encoder.lastOutput < encoder.lastInput) FixtureCandidate(seed, frames, encoder.lastInput, payload) else null
        }
        val chosen = fixtureSeeds(compressible, BROTLI_FIXTURES)
        val out = requireNotNull(folder)
        out.mkdirs()
        for (candidate in chosen) File(out, "seed-${candidate.seed}.txt").writeText(candidate.frames.joinToString("\n", postfix = "\n"))
        File(out, "seeds.txt").writeText(chosen.joinToString("\n", postfix = "\n") { it.seed.toString() })
        assertEquals(BROTLI_FIXTURES, chosen.size)
    }

    /** A host encoder that never finishes fails within its timeout, and the caller does not wait for it (#2211). */
    @Test
    fun aHungHostEncoderFailsWithinItsTimeout() {
        // The script sits under the module's build directory: the temp folder is mounted noexec on the remote test boxes.
        val hung = File.createTempFile("hung-encoder", ".sh", File("build").apply { mkdirs() })
        hung.deleteOnExit()
        hung.writeText("#!/bin/sh\nexec sleep 600\n")
        hung.setExecutable(true)
        val encoder = HostBrotli(hung.path, timeoutMs = 1_000L)
        var failure: Throwable? = null
        val caller = Thread { failure = runCatching { encoder.compress(ByteArray(16)) }.exceptionOrNull() }
        caller.isDaemon = true
        caller.start()
        caller.join(30_000L)

        assertFalse("compress did not return within 30 s", caller.isAlive)
        assertTrue("a hung encoder is a failure", failure is IllegalStateException)
    }

    /** The pairing that Lensly exported for a labelled wallet, read back the same way. */
    @Test
    fun theLensllyGoldenReadsBackThroughTheImportAndTheWalletRecords() {
        val read = pairingOf(LabelledPairingGolden.FRAMES)

        assertStored(read, saveAndLoad(read, tmp.newFolder("golden")))
    }

    /**
     * One pairing drawn from [seed], as Lensly makes it. Single-key chains are numbered from 0, so their accounts are the first ones of their pool, as
     * Lumio requires. The Bitcoin accounts are drawn from their pool at random. Names, labels, groups and notes are random, and every account name is
     * cut to Lensly's longest name as Lensly cuts it ([cut]). An Ethereum account has a custom name or its Auto-Name. A Bitcoin account has a custom
     * name, a label or a group only while Lensly's own Bitcoin record holds them ([lenslyBitcoinAccountBytes]), and a Solana or Algorand account has its
     * Auto-Name, since Lensly keeps no other name for them.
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

        fun account(export: AccountExport, custom: String?, label: String?, group: String?): PairingAccount =
            PairingAccount(export, cut(custom ?: autoAccountName(base, export.signer.path[ACCOUNT_LEVEL].index)), label, group)
        fun maybe(draw: () -> String): String? = if (random.nextBoolean()) draw() else null
        fun drawn(export: AccountExport, named: Boolean): PairingAccount =
            account(export, if (named) maybe { customName(random) } else null, maybe { text(random, LABEL_PIECES) }, maybe { text(random, LABEL_PIECES) })

        val ethereumAccounts = pools.ethereum.take(ethereum).map { drawn(it, named = true) }
        // Lensly's Bitcoin record holds every drawn account, and the profiles that still fit it.
        val chosen = pools.bitcoin.shuffled(random).take(bitcoin)
        var record = LENSLY_BITCOIN_HEADER + chosen.sumOf { lenslyBitcoinAccountBytes(it.address, null, null, null) }
        val bitcoinAccounts = chosen.map { candidate ->
            val profile = drawn(candidate.export, named = true)
            val custom = profile.name.takeUnless { profile.name == cut(autoAccountName(base, candidate.index)) }
            val more = lenslyBitcoinAccountBytes(candidate.address, custom, profile.label, profile.group) -
                lenslyBitcoinAccountBytes(candidate.address, null, null, null)
            if (record + more <= LENSLY_BITCOIN_CAPACITY) {
                record += more
                profile
            } else {
                account(candidate.export, null, null, null)
            }
        }
        val accounts = ethereumAccounts + bitcoinAccounts +
            pools.solana.take(solana).map { drawn(it, named = false) } +
            pools.algorand.take(algorand).map { drawn(it, named = false) }
        val addressBook = List(countOf(random, PairingCodec.MAX_ADDRESS_BOOK)) { index ->
            AddressBookEntry(
                id = if (random.nextBoolean()) UUID(random.nextLong(), random.nextLong()).toString() else "entry-$index-${text(random, ID_PIECES)}",
                address = pools.addresses[random.nextInt(pools.addresses.size)],
                name = text(random, ENTRY_NAME_PIECES),
                label = if (random.nextBoolean()) text(random, LABEL_PIECES) else null,
                notes = if (random.nextBoolean()) text(random, NOTE_PIECES) else null,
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

    /** The lines of the test resource at [path], without blank ones. */
    private fun resourceLines(path: String): List<String> =
        javaClass.getResource("/$path")?.readText()?.lines()?.filter { it.isNotBlank() }
            ?: error("The fixture $path is missing. Run scripts/fixtures/make-pairing-brotli-fixtures.sh.")

    /** Fails unless the body of [frames] is compressed: a stored body never runs the decompressor. */
    private fun assertCompressed(frames: List<String>) {
        val scanner = UrScanner()
        frames.forEach { scanner.receive(it) }
        val ur = requireNotNull(scanner.result())
        var decompressed = false
        PairingCodec.decode(ur.cborBytes, BrotliDecompressor { bytes, max -> decompressed = true; BrotliDecoder.decompress(bytes, max) })
        assertTrue("The fixture is not compressed (encoding 2).", decompressed)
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
        assertEquals(sent.addressBook.map { it.carried() }, read.addressBook.map { it.carried() })
        assertTrue("Address Book notes are not carried", read.addressBook.all { it.notes == null })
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
        assertEquals(read.addressBook.map { it.carried() }, wallet.addressBook.map { it.carried() })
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

    /** Every field of an Address Book entry that the pairing carries. Its notes are not carried (#1989). */
    private fun AddressBookEntry.carried(): List<Any?> = listOf(id, address, name, label, group)

    private companion object {
        const val SEEDS = 200
        const val BROTLI_FIXTURES = 20
        const val NOW = 1L
        const val ACCOUNT_LEVEL = 2
        /** Each piece is at most 4 UTF-8 bytes, so a name of this many pieces is at most Lensly's longest name, [PairingCodec.MAX_NAME_BYTES]. */
        const val NAME_PIECES = PairingCodec.MAX_NAME_BYTES / 4
        /** Each piece is at most 2 UTF-16 characters, so notes of this many pieces are at most [ADDRESS_NOTES_MAX_LENGTH] characters. */
        const val NOTE_PIECES = ADDRESS_NOTES_MAX_LENGTH / 2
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
                (0 until 13).map { index ->
                    val account = BtcAccount.fromSeed(PairFixtures.seed, network, scriptType, index)
                    PoolBitcoin(PairFixtures.bitcoinAccount(account.watchOnly(), "").export, index, account.receiveAddress(0))
                }
            }
        }.take(PairImport.MAX_BITCOIN_KEYS),
        solana = (0 until PairImport.MAX_SOLANA_ACCOUNTS).map { PairFixtures.solanaAccount(it, "").export },
        algorand = (0 until PairImport.MAX_ALGORAND_ACCOUNTS).map { PairFixtures.algorandAccount(it, "").export },
        addresses = (0 until PairingCodec.MAX_ETHEREUM_ACCOUNTS).map { PairFixtures.address(PairFixtures.seed, it) },
    )
}

private class Pools(
    val ethereum: List<AccountExport>,
    val bitcoin: List<PoolBitcoin>,
    val solana: List<AccountExport>,
    val algorand: List<AccountExport>,
    val addresses: List<String>,
)

/** A Bitcoin account of the pool: its export, its account index, and its first receive address, which Lensly's Bitcoin record keeps. */
private class PoolBitcoin(val export: AccountExport, val index: Int, val address: String)

/** The bytes of Lensly's Bitcoin record before its accounts: the version, the account count and the count of kept profiles (none here). */
private const val LENSLY_BITCOIN_HEADER = 1 + 4 + 4

/** The plaintext Lensly's Bitcoin record holds (WalletFolder.BITCOIN_CAPACITY): Lensly saves no Bitcoin profile that would not fit it. */
private const val LENSLY_BITCOIN_CAPACITY = 8192

/**
 * The bytes one Bitcoin account takes in Lensly's Bitcoin record, as WalletRecords.encodeBitcoinRecord writes it (app, Lensly): its network,
 * Script Type and index (6), its first receive address (writeUTF), a byte for its profile, and the profile when it has a field: a version and a
 * flags byte, then the name, label and group it has, each written with writeUTF (modified UTF-8 after a 2-byte length).
 */
private fun lenslyBitcoinAccountBytes(address: String, name: String?, label: String?, group: String?): Int {
    fun utf(text: String): Int = ByteArrayOutputStream().also { DataOutputStream(it).writeUTF(text) }.size()
    val fields = listOfNotNull(name, label, group)
    return 6 + utf(address) + 1 + if (fields.isEmpty()) 0 else 2 + fields.sumOf { utf(it) }
}

/** [text] cut to Lensly's longest name at a character boundary, as Lensly cuts every name it pairs (fitBytes in PairingKeys.kt). */
private fun cut(text: String): String {
    var end = text.length
    while (text.substring(0, end).toByteArray(Charsets.UTF_8).size > PairingCodec.MAX_NAME_BYTES) end = text.offsetByCodePoints(end, -1)
    return text.substring(0, end)
}

/**
 * Brotli through the repo's own encoder, built for this host by scripts/fixtures/make-pairing-brotli-fixtures.sh. It is used only to write the
 * fixtures; the tests read them and never run an encoder. [lastInput] and [lastOutput] are the sizes of the last body it compressed.
 */
private class HostBrotli(private val binary: String, private val timeoutMs: Long = 60_000L) : BrotliCompressor {
    var lastInput = 0
        private set
    var lastOutput = 0
        private set

    override fun compress(bytes: ByteArray): ByteArray {
        val process = ProcessBuilder(binary).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val packed = ByteArrayOutputStream()
        // The writing and the reading run on their own thread, so the timeout covers both and a hung encoder cannot hold the caller (#2211).
        val copier = Thread {
            process.outputStream.use { it.write(bytes) }
            process.inputStream.use { it.copyTo(packed) }
        }
        copier.isDaemon = true
        copier.start()
        copier.join(timeoutMs)
        if (copier.isAlive) {
            process.destroyForcibly()
            error("The host Brotli encoder did not finish within $timeoutMs ms.")
        }
        check(process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) && process.exitValue() == 0) { "The host Brotli encoder failed." }
        lastInput = bytes.size
        lastOutput = packed.size()
        return packed.toByteArray()
    }
}

/** A seed whose body Brotli makes smaller, with what [fixtureSeeds] ranks it by: the body in bytes, and the payload. */
private class FixtureCandidate(val seed: Int, val frames: List<String>, val bodyBytes: Int, val payload: PairingPayload)

/**
 * The seeds of the Brotli fixtures, in order: the largest body, the most Address Book entries, a name at Lensly's longest length, and then the first
 * compressible seeds. Each criterion takes the first seed of its ranking that is not chosen yet, and a tie goes to the lower seed.
 */
private fun fixtureSeeds(compressible: List<FixtureCandidate>, count: Int): List<FixtureCandidate> {
    val chosen = mutableListOf<FixtureCandidate>()
    fun take(ranked: List<FixtureCandidate>) {
        ranked.firstOrNull { it !in chosen }?.let { chosen += it }
    }
    take(compressible.sortedWith(compareByDescending<FixtureCandidate> { it.bodyBytes }.thenBy { it.seed }))
    take(compressible.sortedWith(compareByDescending<FixtureCandidate> { it.payload.addressBook.size }.thenBy { it.seed }))
    chosen += checkNotNull(compressible.firstOrNull { it.payload.hasNameAtMaximum() && it !in chosen }) {
        "No compressible seed has a name of ${PairingCodec.MAX_NAME_BYTES} bytes."
    }
    for (candidate in compressible) {
        if (chosen.size == count) break
        if (candidate !in chosen) chosen += candidate
    }
    return chosen.sortedBy { it.seed }
}

/** Whether the wallet name, or a custom name of one of its accounts, takes Lensly's longest name, [PairingCodec.MAX_NAME_BYTES] UTF-8 bytes. */
private fun PairingPayload.hasNameAtMaximum(): Boolean {
    fun atMaximum(text: String): Boolean = text.toByteArray(Charsets.UTF_8).size == PairingCodec.MAX_NAME_BYTES
    return atMaximum(name) || accounts.any { account -> PairImport.customNameOf(account, autoNameBase)?.let { atMaximum(it) } == true }
}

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

/** One draw in this many is a custom name of the longest length, [PairingCodec.MAX_NAME_BYTES] bytes, so that length is generated. */
private const val LONGEST_ONE_IN = 32

/**
 * A custom account name: usually a text of up to [PairingCodec.MAX_NAME_BYTES] bytes, and one draw in [LONGEST_ONE_IN] the longest. Only custom
 * names take the longest length, because an Auto-Name is the base followed by the index, and the codec refuses an account name over the maximum.
 */
private fun customName(random: Random): String =
    if (random.nextInt(LONGEST_ONE_IN) == 0) "😀".repeat(PairingCodec.MAX_NAME_BYTES / 4) else text(random, PairingCodec.MAX_NAME_BYTES / 4)
