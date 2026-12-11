package app.lensly.app

import app.airvault.core.model.AddressGroups
import app.airvault.core.model.ChainId
import app.lensly.ui.components.groupAddress

/**
 * The internal account of this device that an address is: its Display Name when it has one, its Auto-Name, and its label when it has
 * one. The Auto-Name is always there, so an account without a Display Name still has a name to show. [walletName] names the wallet the
 * account belongs to when that is another wallet of the vault. It is null for an account of the signing wallet. [index] is the place of the account
 * among its wallet's accounts, the number its Auto-Name ends with; it is null when the caller does not carry it.
 */
data class InternalAccount(val displayName: String?, val autoName: String, val label: String?, val walletName: String? = null, val index: Int? = null)

/**
 * What the device's accounts and the Address Book say of one address. Either part can be absent, and both can be present. A review shows
 * both, so an address that is an account of this device and also an entry shows its internal names and the entry's names. [lookalike] is
 * the saved entry that an address which is neither an account nor an entry looks like, see [lookalikeEntryFor]. It never names the address.
 */
data class AddressNotes(val internal: InternalAccount?, val entry: AddressBookEntry?, val lookalike: AddressBookEntry? = null)

/**
 * The notes of [address] on [chain], or null when neither the device's [internal] accounts nor the Address Book [book] know it. The entry
 * is found by [addressBookEntryFor], so it must be on [chain].
 */
fun addressNotesOf(
    address: String,
    chain: ChainId,
    internal: Map<String, InternalAccount>,
    book: List<AddressBookEntry>,
): AddressNotes? {
    val account = internal[addressKeyOf(address)]
    val entry = addressBookEntryFor(address, chain, book)
    val lookalike = if (account == null && entry == null) lookalikeEntryFor(address, chain, book, internal) else null
    return if (account == null && entry == null && lookalike == null) null else AddressNotes(account, entry, lookalike)
}

/** The notes of each of [addresses] on [chain] that either source knows, keyed by [addressKeyOf]. */
fun addressNotesOf(
    addresses: Collection<String>,
    chain: ChainId,
    internal: Map<String, InternalAccount>,
    book: List<AddressBookEntry>,
): Map<String, AddressNotes> = addresses.distinct()
    .mapNotNull { address -> addressNotesOf(address, chain, internal, book)?.let { addressKeyOf(address) to it } }
    .toMap()

/** The notes of [address] in a map that [addressNotesOf] built, or null when there are none. */
fun Map<String, AddressNotes>.notesOf(address: String): AddressNotes? = this[addressKeyOf(address)]

/** The start of the bold line of an account of this device. */
const val YOUR_ACCOUNT = "Your account"

/**
 * The bold line above an address. An account of this device takes it, as "Your account · <name> · <label>", and the label is left out when the
 * account has none. Names are plain text, see [plainNameOf]. Otherwise it is the Address Book name. Null when neither gives one.
 */
fun AddressNotes.headline(): String? {
    val account = internal ?: return plainNameOrNull(entry?.name)
    return listOfNotNull(YOUR_ACCOUNT, account.plainName(), plainNameOrNull(account.label))
        .joinToString(" · ")
}

/** The line under an account's name on a review: "Your account", and "· <wallet name>" after it for a named account whose wallet is known. An unnamed account keeps "Your account". */
fun InternalAccount.reviewDetail(): String =
    if (plainNameOrNull(displayName) == null) YOUR_ACCOUNT else listOfNotNull(YOUR_ACCOUNT, plainNameOrNull(walletName)).joinToString(" · ")

/** The place of a named account, as "#0", to draw beside its name. Null for an unnamed account, whose Auto-Name already ends with its place, and when no place is carried. */
fun InternalAccount.placeMark(): String? = index?.takeIf { plainNameOrNull(displayName) != null }?.let { "#$it" }

/** The name of an account as plain text: its Display Name, or its Auto-Name when the Display Name has nothing visible left. */
fun InternalAccount.plainName(): String? = plainNameOrNull(displayName) ?: plainNameOrNull(autoName)

/** The name of [entry] as a title: plain text, or its address in groups when the name has nothing visible left. */
fun AddressBookEntry.plainName(): String = plainNameOrNull(name) ?: groupAddress(address)

/** The label of an entry as plain text, or "Address Book" when it has none that shows. */
fun AddressBookEntry.plainLabel(): String = plainNameOrNull(label) ?: "Address Book"

/** Whether the entry's name or label is not shown because it looks like part of an address ([isAddressLikeName], #3386). */
fun AddressBookEntry.hasAddressLikeName(): Boolean = isAddressLikeName(name) || isAddressLikeName(label)

/** Whether the account's Display Name, label or wallet name is not shown because it looks like part of an address ([isAddressLikeName], #3386). */
fun InternalAccount.hasAddressLikeName(): Boolean = isAddressLikeName(displayName) || isAddressLikeName(label) || isAddressLikeName(walletName)

/** Whether a name or label of the account or the entry these notes hold is not shown because it looks like part of an address (#3386). */
fun AddressNotes.hasAddressLikeName(): Boolean = internal?.hasAddressLikeName() == true || entry?.hasAddressLikeName() == true

/**
 * [line] with [ADDRESS_LIKE_NAME_REASON] on a line above it when [addressLike]: the row shows the address or another name in place of a name that
 * looks like part of an address, and says why (#3386).
 */
fun withAddressLikeReason(line: String, addressLike: Boolean): String = if (addressLike) "$ADDRESS_LIKE_NAME_REASON\n$line" else line

/**
 * [address] in groups of 4, cut to its first two and its last two groups around an ellipsis, as "0x1234 5678 … 9abc def0", and in full when it has
 * no more than four groups. A sentence shows it after a name, so a name never stands for its address, and a lookalike that shares the start still differs at the end.
 * The router steps of a contract call show addresses the same way, through the same [AddressGroups] rule.
 */
fun addressEnds(address: String): String = AddressGroups.ends(address)
