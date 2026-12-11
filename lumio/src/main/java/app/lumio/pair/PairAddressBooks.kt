package app.lumio.pair

import app.lensly.app.AddressBookEntry
import app.lensly.app.export.PairingCodec
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * The Address Book that each paired wallet holds, as Lensly sent it with the pairing. The books of all paired wallets are one vault record,
 * [NAME], sealed under the Vault Key like the other vault records, so a saved name or address is not readable from the vault files. The
 * record holds a version byte (3), the number of wallets, and for each wallet its id, its entry count and its entries. An entry is five
 * texts: id, address, name, label and group (empty when there is none). Then come the number of lost books and the wallet id of each: a lost
 * book is one that a record which did not read held, so it is unknown (#3581). A version 2 record has no lost books, and a version 1 record,
 * which also has no group, reads with an empty group. A record that fails authentication, or does not parse, is kept as it is:
 * [PairedWallets.list] reads every book as unknown, so a send review warns that its recipient was not checked for a lookalike. Lumio never
 * edits a book. A pairing replaces its wallet's book with the one it carries, and an empty book is no book.
 */
internal object PairAddressBooks {
    /** The vault record that holds the books. It is listed among the known vault record names, so a Decoy Vault removal keeps it. */
    const val NAME = "lumio-address-books"

    private const val VERSION = 3
    private const val VERSION_WITHOUT_GROUP = 1
    private const val MAX_WALLETS = 1_024
    private const val MAX_TEXT_BYTES = PairingCodec.MAX_ENTRY_NAME_BYTES

    /** The stored [books] by wallet id, where a wallet without a book is not in the map, and the wallets whose book is [lost] (unknown). */
    class Stored(val books: Map<String, List<AddressBookEntry>>, val lost: Set<String>)

    /** The stored books and lost books. @throws VaultException when the record fails authentication or does not parse. */
    fun read(session: VaultSession): Stored = session.getVaultRecord(NAME)?.let(::decode) ?: Stored(emptyMap(), emptySet())

    /** The books by wallet id. A wallet without a book is not in the map. @throws VaultException when the record cannot be read. */
    fun load(session: VaultSession): Map<String, List<AddressBookEntry>> = read(session).books

    /**
     * Replaces the book of wallet [walletId] with [entries]. The earlier book is not merged in, and an empty list removes it. The books of
     * the other wallets are kept. The book moves to the end of the record, so the record's order is the order the books were last paired in.
     * A record that fails authentication or does not parse can never be read, so it is written over: [walletId] gets [entries], and every
     * other wallet of the vault gets a lost book, so its send reviews still warn and no unknown book reads as an empty one (#3581).
     */
    fun replace(session: VaultSession, walletId: String, entries: List<AddressBookEntry>) {
        val stored = try {
            read(session)
        } catch (e: VaultException) {
            Stored(emptyMap(), session.listWallets().toSet())
        }
        val books = LinkedHashMap(stored.books)
        books.remove(walletId)
        if (entries.isNotEmpty()) books[walletId] = entries
        session.putVaultRecord(NAME, encode(books, stored.lost - walletId))
    }

    private fun encode(books: Map<String, List<AddressBookEntry>>, lost: Set<String>): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeByte(VERSION)
            out.writeInt(books.size)
            for ((walletId, entries) in books) {
                out.writeText(walletId)
                out.writeInt(entries.size)
                for (entry in entries) {
                    out.writeText(entry.id)
                    out.writeText(entry.address)
                    out.writeText(entry.name)
                    out.writeText(entry.label.orEmpty())
                    out.writeText(entry.group)
                }
            }
            out.writeInt(lost.size)
            lost.forEach { out.writeText(it) }
        }
        return buffer.toByteArray()
    }

    private fun decode(bytes: ByteArray): Stored = try {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val version = input.readUnsignedByte()
            require(version in VERSION_WITHOUT_GROUP..VERSION) { "Unknown address book version." }
            val wallets = input.readInt()
            require(wallets in 0..MAX_WALLETS) { "Too many wallets." }
            val books = LinkedHashMap<String, List<AddressBookEntry>>()
            repeat(wallets) {
                val walletId = input.readText()
                val count = input.readInt()
                require(count in 0..PairingCodec.MAX_ADDRESS_BOOK) { "Too many entries." }
                books[walletId] = List(count) {
                    AddressBookEntry(
                        id = input.readText(),
                        address = input.readText(),
                        name = input.readText(),
                        label = input.readText().ifEmpty { null },
                        group = if (version == VERSION_WITHOUT_GROUP) "" else input.readText(),
                    )
                }
            }
            val lost = if (version == VERSION) {
                val count = input.readInt()
                require(count in 0..MAX_WALLETS) { "Too many lost books." }
                List(count) { input.readText() }.toSet()
            } else {
                emptySet()
            }
            Stored(books, lost)
        }
    } catch (e: IOException) {
        throw VaultException("The address books are damaged.", e)
    } catch (e: IllegalArgumentException) {
        throw VaultException("The address books are damaged.", e)
    }

    private fun DataOutputStream.writeText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readText(): String {
        val size = readInt()
        require(size in 0..MAX_TEXT_BYTES) { "Address book text is out of range." }
        return String(ByteArray(size).also { readFully(it) }, Charsets.UTF_8)
    }
}
