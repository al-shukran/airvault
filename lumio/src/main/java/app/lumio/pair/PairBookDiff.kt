package app.lumio.pair

import app.lensly.app.AddressBookEntry
import app.lensly.app.addressKeyOf
import app.lensly.app.export.PairingPayload
import app.lensly.core.vault.VaultSession

/**
 * An entry of the scanned book that alters an entry of the stored book on its network: [entry] is the scanned entry, [wasAddress] the address the
 * stored entry of its name held, and [wasName] the name the stored entry of its address held, each only when it differs. Both are null when only
 * the label or the group differs.
 */
data class BookChange(val entry: AddressBookEntry, val wasAddress: String?, val wasName: String?)

/**
 * What a pairing changes in the Address Book that Lumio holds for its wallet (issue #1900). [changed] and [new] are scanned entries in the order
 * Lensly sent them, [removed] are stored entries in their stored order, and [unchanged] counts the scanned entries the stored book already holds.
 */
data class BookDiff(val changed: List<BookChange>, val new: List<AddressBookEntry>, val removed: List<AddressBookEntry>, val unchanged: Int)

/**
 * Compares the Address Book of a scanned pairing with the stored book, entry by entry on each network (issue #1900). The network of an entry is the
 * chain family of its address, and two addresses are the same when their [addressKeyOf] keys are, as the Address Book matches them. A scanned entry
 * with the name, the address, the label and the group of a stored entry is unchanged. Otherwise it is Changed when a stored entry has its name (another address) or its
 * address (another name), or its name and address with another label or group, and New when none has either. A stored entry that no scanned
 * entry holds by its name or its address is Removed.
 */
object PairBookDiff {

    /** What [scanned] changes in [stored], the book Lumio holds for the pairing's wallet (empty when it holds none). */
    fun diff(stored: List<AddressBookEntry>, scanned: List<AddressBookEntry>): BookDiff {
        // Each scanned entry that the stored book holds as it is takes one stored entry, so a name kept twice is counted once per stored copy.
        val left = stored.toMutableList()
        val rest = scanned.filter { entry ->
            val same = left.indexOfFirst { sameNetwork(it, entry) && it.name == entry.name && sameAddress(it, entry) && sameLabels(it, entry) }
            if (same >= 0) left.removeAt(same)
            same < 0
        }
        val changed = mutableListOf<BookChange>()
        val new = mutableListOf<AddressBookEntry>()
        rest.forEach { entry ->
            val byName = left.firstOrNull { sameNetwork(it, entry) && it.name == entry.name }
            val byAddress = left.firstOrNull { sameNetwork(it, entry) && sameAddress(it, entry) }
            if (byName == null && byAddress == null) {
                new += entry
            } else {
                changed += BookChange(entry, byName?.address?.takeUnless { sameAddress(byName, entry) }, byAddress?.name?.takeUnless { it == entry.name })
            }
        }
        val removed = left.filter { held -> rest.none { sameNetwork(it, held) && (it.name == held.name || sameAddress(it, held)) } }
        return BookDiff(changed, new, removed, unchanged = scanned.size - rest.size)
    }

    /**
     * What [pairing] changes in the book of the readable paired wallet of its fingerprint in [session]. With no such wallet, or one that does not read,
     * the stored book is empty, so every scanned entry is New.
     */
    fun of(session: VaultSession, pairing: PairingPayload): BookDiff {
        val stored = runCatching { PairedWallets.list(session).firstOrNull { it.fingerprint == pairing.fingerprint }?.addressBook }.getOrNull()
        return diff(stored.orEmpty(), pairing.addressBook)
    }

    private fun sameNetwork(a: AddressBookEntry, b: AddressBookEntry): Boolean = a.chain?.namespace == b.chain?.namespace

    private fun sameAddress(a: AddressBookEntry, b: AddressBookEntry): Boolean = addressKeyOf(a.address) == addressKeyOf(b.address)

    // The save writes the label and the group too, so an entry whose label or group differs is Changed. A stored empty label reads as none.
    private fun sameLabels(a: AddressBookEntry, b: AddressBookEntry): Boolean = a.label.orEmpty() == b.label.orEmpty() && a.group == b.group
}
