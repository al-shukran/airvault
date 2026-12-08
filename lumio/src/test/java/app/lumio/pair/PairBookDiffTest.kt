package app.lumio.pair

import app.lensly.app.AddressBookEntry
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * What a pairing changes in the Address Book that Lumio holds for its wallet (issue #1900): entries are matched per network by name or by address,
 * a kept name with another address is Changed, and only the entries that a save adds, alters or deletes are listed.
 */
class PairBookDiffTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun anEntryThatIsTheSameIsOnlyCounted() {
        val diff = PairBookDiff.diff(listOf(ALICE), listOf(ALICE.copy(id = "other id", address = ALICE.address.lowercase())))

        assertEquals(BookDiff(emptyList(), emptyList(), emptyList(), unchanged = 1), diff)
    }

    @Test
    fun aChangedLabelOrGroupIsListedAsChanged() {
        // The save writes the label and the group, so an entry that keeps its name and address but not them is altered (PR #2906 review).
        val relabeled = ALICE.copy(label = "Spending")
        val regrouped = COLD.copy(group = "Exchange")

        val diff = PairBookDiff.diff(listOf(ALICE, COLD), listOf(relabeled, regrouped))

        assertEquals(listOf(BookChange(relabeled, wasAddress = null, wasName = null), BookChange(regrouped, wasAddress = null, wasName = null)), diff.changed)
        assertEquals(emptyList<AddressBookEntry>(), diff.new)
        assertEquals(emptyList<AddressBookEntry>(), diff.removed)
        assertEquals(0, diff.unchanged)
    }

    @Test
    fun aStoredEmptyLabelIsTheSameAsNone() {
        assertEquals(BookDiff(emptyList(), emptyList(), emptyList(), unchanged = 1), PairBookDiff.diff(listOf(COLD.copy(label = null)), listOf(COLD.copy(label = ""))))
    }

    @Test
    fun aChangedAddressIsListedAsChanged() {
        val attacker = ALICE.copy(address = MALLORY_ADDRESS)

        val diff = PairBookDiff.diff(listOf(ALICE, COLD), listOf(attacker, COLD))

        assertEquals(listOf(BookChange(attacker, wasAddress = ALICE.address, wasName = null)), diff.changed)
        assertEquals(emptyList<AddressBookEntry>(), diff.new)
        assertEquals(emptyList<AddressBookEntry>(), diff.removed)
        assertEquals(1, diff.unchanged)
    }

    @Test
    fun aRenamedEntryIsListedAsChanged() {
        val renamed = ALICE.copy(name = "Exchange deposit")

        val diff = PairBookDiff.diff(listOf(ALICE), listOf(renamed))

        assertEquals(listOf(BookChange(renamed, wasAddress = null, wasName = "Alice")), diff.changed)
        assertEquals(emptyList<AddressBookEntry>(), diff.new)
        assertEquals(emptyList<AddressBookEntry>(), diff.removed)
        assertEquals(0, diff.unchanged)
    }

    @Test
    fun anEntryNotInTheStoredBookIsNew() {
        // The same name on another network is another entry: an Ethereum "Alice" does not change a Bitcoin "Alice".
        val bitcoinAlice = COLD.copy(name = "Alice")

        val diff = PairBookDiff.diff(listOf(ALICE), listOf(ALICE, bitcoinAlice))

        assertEquals(emptyList<BookChange>(), diff.changed)
        assertEquals(listOf(bitcoinAlice), diff.new)
        assertEquals(emptyList<AddressBookEntry>(), diff.removed)
        assertEquals(1, diff.unchanged)
    }

    @Test
    fun aStoredEntryMissingFromTheScanIsRemoved() {
        val diff = PairBookDiff.diff(listOf(ALICE, COLD, FAUCET), listOf(COLD))

        assertEquals(emptyList<BookChange>(), diff.changed)
        assertEquals(emptyList<AddressBookEntry>(), diff.new)
        assertEquals(listOf(ALICE, FAUCET), diff.removed)
        assertEquals(1, diff.unchanged)
    }

    @Test
    fun aFirstPairingListsEveryEntryAsNew() {
        val book = twelve()

        val diff = PairBookDiff.diff(emptyList(), book)

        assertEquals(BookDiff(emptyList(), book, emptyList(), unchanged = 0), diff)
    }

    @Test
    fun anIdenticalBookListsNothing() {
        val book = twelve()

        val diff = PairBookDiff.diff(book, book)

        assertEquals(BookDiff(emptyList(), emptyList(), emptyList(), unchanged = 12), diff)
    }

    @Test
    fun noBookShowsNothing() {
        assertEquals(BookDiff(emptyList(), emptyList(), emptyList(), unchanged = 0), PairBookDiff.diff(emptyList(), emptyList()))
    }

    /** A wallet whose records no longer read is left out of the paired wallets, so its book counts as empty and every scanned entry is New. */
    @Test
    fun anUnreadableStoredBookCountsAsEmpty() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"))).copy(addressBook = listOf(ALICE, COLD))
        val saved = PairedWallets.save(session, pairing, nowMs = 1L)
        assertEquals(2, PairBookDiff.of(session, pairing).unchanged)
        val record = session.getRecord(saved.id, WalletRecordNames.account(0))!!
        record[0] = (record[0] - 1).toByte()
        session.putRecords(saved.id, mapOf(WalletRecordNames.account(0) to record), emptyList())
        assertTrue(PairedWallets.list(session).isEmpty())

        val diff = PairBookDiff.of(session, pairing)

        assertEquals(BookDiff(emptyList(), listOf(ALICE, COLD), emptyList(), unchanged = 0), diff)
    }

    /** A kept name whose address moved to another stored entry's address names both old values, so neither stored entry drops out unseen. */
    @Test
    fun aNameMovedOntoAnotherEntrysAddressShowsBothOldValues() {
        val bob = AddressBookEntry("5f0c2a1e-0009", MALLORY_ADDRESS, "Bob", null)
        val moved = ALICE.copy(address = MALLORY_ADDRESS)

        val diff = PairBookDiff.diff(listOf(ALICE, bob), listOf(moved))

        assertEquals(listOf(BookChange(moved, wasAddress = ALICE.address, wasName = "Bob")), diff.changed)
        assertEquals(emptyList<AddressBookEntry>(), diff.removed)
    }

    private fun twelve(): List<AddressBookEntry> = (0 until 12).map { i ->
        AddressBookEntry("id-$i", "0x" + "%040x".format(i + 1), "Entry $i", null)
    }

    private companion object {
        val ALICE = ADDRESS_BOOK_ALICE
        val COLD = ADDRESS_BOOK_COLD
        val FAUCET = ADDRESS_BOOK_FAUCET
        const val MALLORY_ADDRESS = "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359"
    }
}
