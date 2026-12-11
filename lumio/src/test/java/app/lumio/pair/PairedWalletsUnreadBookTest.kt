package app.lumio.pair

import app.lensly.app.AddressBookEntry
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * An Address Book record that fails authentication or does not parse is kept as it is, not wiped, and every paired wallet reads its book as unknown
 * ([PairedWallet.addressBookUnread]), so no review takes it as an empty book (#3581). A pairing writes over such a record: its own book is known
 * again, and the book of every other wallet stays unknown. A record that reads, in any released version, gives no unknown book.
 */
class PairedWalletsUnreadBookTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    private val otherSeed = ByteArray(16) { (it * 13 + 5).toByte() }

    @Test
    fun aBookRecordThatFailsAuthenticationIsKeptAndEveryBookIsUnknown() {
        pair("Demo", PairFixtures.seed, listOf(ADDRESS_BOOK_ALICE), nowMs = 100L)
        pair("Other", otherSeed, listOf(ADDRESS_BOOK_COLD), nowMs = 200L)
        assertEquals(mapOf("Demo" to false, "Other" to false), unread())
        // Every file of the record folder is damaged, so the books record fails its tag.
        val records = VaultLayout(tmp.root).vaultRecords
        records.listFiles().orEmpty().forEach { file -> file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }) }
        val damaged = filesOf(records)

        val wallets = PairedWallets.list(session)

        assertEquals(mapOf("Demo" to true, "Other" to true), unread())
        assertEquals(listOf(emptyList<AddressBookEntry>(), emptyList()), wallets.map { it.addressBook })
        assertEquals(damaged, filesOf(records), "A list wrote over the damaged record.")
    }

    @Test
    fun aBookRecordThatDoesNotParseIsKeptAndItsBookIsUnknown() {
        pair("Demo", PairFixtures.seed, listOf(ADDRESS_BOOK_ALICE), nowMs = 100L)
        session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))

        val wallet = PairedWallets.list(session).single()

        assertEquals(true, wallet.addressBookUnread)
        assertEquals(emptyList<AddressBookEntry>(), wallet.addressBook)
        assertEquals(listOf<Byte>(9), session.getVaultRecord(PairAddressBooks.NAME)!!.toList(), "A list wrote over the record that does not parse.")
    }

    @Test
    fun aPairingOverAnUnreadableBookKnowsItsOwnBookAndKeepsTheOthersUnknown() {
        pair("Demo", PairFixtures.seed, listOf(ADDRESS_BOOK_ALICE), nowMs = 100L)
        pair("Other", otherSeed, listOf(ADDRESS_BOOK_COLD), nowMs = 200L)
        session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))

        pair("Demo", PairFixtures.seed, listOf(ADDRESS_BOOK_FAUCET), nowMs = 300L)

        assertEquals(mapOf("Demo" to false, "Other" to true), unread())
        assertEquals(mapOf("Demo" to listOf(ADDRESS_BOOK_FAUCET), "Other" to emptyList()), books())

        pair("Other", otherSeed, listOf(ADDRESS_BOOK_COLD), nowMs = 400L)

        assertEquals(mapOf("Demo" to false, "Other" to false), unread())
        assertEquals(mapOf("Demo" to listOf(ADDRESS_BOOK_FAUCET), "Other" to listOf(ADDRESS_BOOK_COLD)), books())
    }

    @Test
    fun deletingAWalletOverAnUnreadableBookKeepsTheOtherBooksUnknown() {
        val demo = pair("Demo", PairFixtures.seed, listOf(ADDRESS_BOOK_ALICE), nowMs = 100L)
        pair("Other", otherSeed, listOf(ADDRESS_BOOK_COLD), nowMs = 200L)
        session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))

        PairedWallets.delete(session, demo.id)

        assertEquals(mapOf("Other" to true), unread())
    }

    @Test
    fun aVersionTwoBookAsLumio110WroteItReadsWithNoUnknownBook() {
        val demo = pair("Demo", PairFixtures.seed, emptyList(), nowMs = 100L)
        session.putVaultRecord(PairAddressBooks.NAME, versionTwoBooks(mapOf(demo.id to listOf(ADDRESS_BOOK_ALICE, ADDRESS_BOOK_COLD))))

        val wallet = PairedWallets.list(session).single()

        assertEquals(false, wallet.addressBookUnread)
        assertEquals(listOf(ADDRESS_BOOK_ALICE, ADDRESS_BOOK_COLD), wallet.addressBook)
    }

    @Test
    fun aWalletWithNoBookReadsItsBookAsKnown() {
        pair("Demo", PairFixtures.seed, emptyList(), nowMs = 100L)

        assertEquals(mapOf("Demo" to false), unread())
    }

    private fun pair(name: String, seed: ByteArray, book: List<AddressBookEntry>, nowMs: Long): PairSaved {
        val payload = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main", null, null, seed)), seed = seed, name = name, base = name)
        return PairedWallets.save(session, payload.copy(addressBook = book), nowMs)
    }

    private fun unread(): Map<String, Boolean> = PairedWallets.list(session).associate { it.name to it.addressBookUnread }

    private fun books(): Map<String, List<AddressBookEntry>> = PairedWallets.list(session).associate { it.name to it.addressBook }

    private fun filesOf(folder: java.io.File): Map<String, List<Byte>> = folder.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

    /** The books as Lumio 1.1.0 wrote them: the version byte 2, then each wallet's id and its entries, each as its five texts. */
    private fun versionTwoBooks(books: Map<String, List<AddressBookEntry>>): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeByte(2)
            out.writeInt(books.size)
            for ((walletId, entries) in books) {
                writeText(out, walletId)
                out.writeInt(entries.size)
                entries.forEach { entry -> listOf(entry.id, entry.address, entry.name, entry.label.orEmpty(), entry.group).forEach { writeText(out, it) } }
            }
        }
        return buffer.toByteArray()
    }

    private fun writeText(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }
}
