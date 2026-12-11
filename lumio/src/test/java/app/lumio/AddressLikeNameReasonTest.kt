package app.lumio

import app.airvault.core.model.AccountId
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.YOUR_ACCOUNT
import app.lensly.app.addressKeyOf
import app.lensly.ui.components.groupAddress
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.pair.PairedAccount
import app.lumio.pair.PairedWallet
import app.lumio.portfolio.PortfolioReads
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.receive.accountDetail
import app.lumio.ui.receive.receiveAccountOf
import app.lumio.ui.send.ownAccountDetail
import app.lumio.ui.send.sendChoice
import app.lumio.ui.settings.entryRowDescription
import app.lumio.ui.transactions.AccountFace
import app.lumio.ui.transactions.activityLineOf
import app.lumio.ui.transactions.counterpartyLine
import app.lumio.ui.transactions.ownLine
import app.lumio.wallets.AccountCoin
import app.lumio.wallets.WalletAccount
import java.math.BigInteger
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Every Lumio screen that shows an address or an Auto-Name in place of a name that looks like part of an address says why, in its existing line
 * (#3386). Each test pins one place, and a plain name keeps its line as it was.
 */
class AddressLikeNameReasonTest {
    private val address = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val entry = AddressBookEntry("5f0c2a1e-0001", address, ADDRESS_LIKE, null)
    private val plain = entry.copy(name = "Alice")
    private val account = InternalAccount(displayName = ADDRESS_LIKE, autoName = "Air 1 0", label = null, walletName = "Air 1", index = 0)
    private val named = account.copy(displayName = "FelixStone")

    private fun reasoned(line: String) = "$ADDRESS_LIKE_NAME_REASON\n$line"

    @Test
    fun aRecipientChoiceFromTheAddressBookSaysWhy() {
        assertEquals(reasoned("Address Book"), entry.sendChoice().detail)
        assertEquals("Address Book", plain.sendChoice().detail)
    }

    @Test
    fun anOwnAccountChoiceSaysWhy() {
        assertEquals(reasoned("Your account"), ownAccountDetail(account))
        assertEquals("Your account", ownAccountDetail(named))
    }

    @Test
    fun theRecipientLineOfTheAmountAndReviewPagesSaysWhy() {
        assertEquals(reasoned(notesDetail(AddressNotes(null, plain))), notesDetail(AddressNotes(null, entry)))
        assertEquals(reasoned("Your account"), notesDetail(AddressNotes(account, null)))
        assertFalse(notesDetail(AddressNotes(null, plain)).contains(ADDRESS_LIKE_NAME_REASON))
        assertEquals("Your account · Air 1", notesDetail(AddressNotes(named, null)))
    }

    @Test
    fun theFromRowSaysWhy() {
        assertEquals(ADDRESS_LIKE_NAME_REASON, fromRowOf(address, account, "Air 1 0", 0, "Air 1").note)
        assertNull(fromRowOf(address, account.copy(displayName = null), "Air 1 0", 0, "Air 1").note)
        assertNull(fromRowOf(address, named, "FelixStone", 0, "Air 1").note)
    }

    @Test
    fun thePendingSendRecipientSaysWhy() {
        assertEquals(reasoned(EvmPendingSend.ADDRESS_BOOK), recipientOf(AddressNotes(null, entry)).second)
        assertEquals(reasoned("Your account"), recipientOf(AddressNotes(account, null)).second)
        assertEquals(EvmPendingSend.ADDRESS_BOOK, recipientOf(AddressNotes(null, plain)).second)
    }

    @Test
    fun theAddressBookListSaysWhyAndShowsNoAddressLikeLabel() {
        assertEquals(reasoned("Friends"), entryRowDescription(entry.copy(label = "Friends")))
        assertEquals("Friends", entryRowDescription(plain.copy(label = "Friends")))
        val label = entryRowDescription(plain.copy(label = ADDRESS_LIKE)).orEmpty()
        assertTrue(label.startsWith(ADDRESS_LIKE_NAME_REASON), label)
        assertFalse(ADDRESS_LIKE in label, label)
    }

    @Test
    fun theTransactionPageSaysWhyForTheOtherSideAndTheAccount() {
        assertTrue(counterpartyLine(entry).detail.startsWith(ADDRESS_LIKE_NAME_REASON))
        assertFalse(counterpartyLine(plain).detail.startsWith(ADDRESS_LIKE_NAME_REASON))
        assertEquals(reasoned("Your account"), ownLine(address, "Air 1 0", AccountFace.UNKNOWN, addressLike = true).detail)
        assertEquals("Your account", ownLine(address, "FelixStone", AccountFace.UNKNOWN).detail)
    }

    @Test
    fun theReceiveAccountSaysWhy() {
        val wallet = PairedWallet(id = "wallet-1", name = "Air 1", fingerprint = 1L, createdAtMs = 1L, bitcoin = emptyList())
        val network = NetworkId(Networks.evm(1), testnet = false)
        val receiving = WalletAccount(
            walletId = "wallet-1",
            id = AccountId.of(Networks.evm(1), address),
            index = 0,
            networkName = "Ethereum",
            coin = AccountCoin(symbol = "ETH", name = "Ether", network = network),
            balance = null,
        )
        val shown = receiveAccountOf(receiving, listOf(wallet), mapOf(addressKeyOf(address) to account))
        assertEquals("Air 1", shown.name)
        assertEquals(reasoned("No label"), accountDetail(shown))
        assertEquals("No label", accountDetail(receiveAccountOf(receiving, listOf(wallet), mapOf(addressKeyOf(address) to named))))
    }

    @Test
    fun anActivityRowSaysWhy() {
        val wallet = PairedWallet(id = "a", name = "a", fingerprint = 1L, createdAtMs = 1L, bitcoin = emptyList(), addressBook = listOf(entry))
        val parties = PortfolioReads.addressLikeParties(listOf(wallet))
        assertEquals(setOf(addressKeyOf(address)), parties)
        assertNull(PortfolioReads.partyNames(listOf(wallet))[addressKeyOf(address)])
        assertEquals(emptySet(), PortfolioReads.addressLikeParties(listOf(wallet.copy(addressBook = listOf(plain)))))

        val item = TxFeedItem(
            tx = LumioTx(
                id = "tx-1",
                network = NetworkId(Networks.evm(1), testnet = false),
                account = "0x" + "a1".repeat(20),
                hash = "02".repeat(32),
                timestampMs = 1_700_000_000_000L,
                asset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18),
                amount = BigInteger.TEN.pow(17),
                direction = TxDirection.IN,
                fee = null,
                counterparty = address,
                status = TxStatus.CONFIRMED,
                confirmations = 0L,
                inputData = null,
                memo = null,
            ),
            chain = "Ethereum",
        )
        val utc = ZoneId.of("UTC")
        val line = activityLineOf(item, party = null, addressLike = true, zone = utc, nowMs = null, dayHeaders = false)
        val before = activityLineOf(item, party = null, addressLike = false, zone = utc, nowMs = null, dayHeaders = false)
        assertEquals(reasoned(before.detail), line.detail)
    }

    // DeepSeek review of #3415, lane B: a row says why only when a name it would show is dropped, never for a label, wallet name or entry it does not show.
    @Test
    fun aLineSaysNothingOfANameItDoesNotShow() {
        // Pending Send shows the account's name or the entry's name, and never a label or a wallet name.
        assertEquals("Your account", recipientOf(AddressNotes(named.copy(label = ADDRESS_LIKE), null)).second)
        assertEquals("Your account", recipientOf(AddressNotes(named.copy(walletName = ADDRESS_LIKE), null)).second)
        assertEquals(EvmPendingSend.ADDRESS_BOOK, recipientOf(AddressNotes(null, plain.copy(label = ADDRESS_LIKE))).second)
        // The transaction page's other side shows the entry's name over its source, never its label.
        assertFalse(ADDRESS_LIKE_NAME_REASON in counterpartyLine(plain.copy(label = ADDRESS_LIKE)).detail)
        // The recipient line of an own account: the entry's name is the title when it has one, and neither labels nor that entry's label show.
        assertEquals("Your account · Air 1", notesDetail(AddressNotes(named.copy(label = ADDRESS_LIKE), null)))
        assertEquals("Your account · Air 1", notesDetail(AddressNotes(named, plain.copy(label = ADDRESS_LIKE))))
        assertEquals("Your account", notesDetail(AddressNotes(account, plain)))
        // A name it would show is dropped: the entry's name over the account's, or the wallet name of a named account.
        assertEquals(reasoned("Your account · Air 1"), notesDetail(AddressNotes(named, entry)))
        assertEquals(reasoned("Your account"), notesDetail(AddressNotes(named.copy(walletName = ADDRESS_LIKE), null)))
    }

    @Test
    fun anActivityRowSaysWhyOnlyWhenTheNameItWouldShowIsDropped() {
        val key = addressKeyOf(address)
        val own = PairedAccount(index = 0, address = address, name = ADDRESS_LIKE, label = null, group = null)
        val wallet = PairedWallet(id = "a", name = "a", fingerprint = 1L, createdAtMs = 1L, bitcoin = emptyList(), evmAccounts = listOf(own))
        // The own account's name is dropped and its Auto-Name stands in.
        assertEquals(setOf(key), PortfolioReads.addressLikeParties(listOf(wallet)))
        // The Address Book's plain name is the one the row shows, so the account's name was never going to show.
        val booked = wallet.copy(addressBook = listOf(plain))
        assertEquals("Alice", PortfolioReads.partyNames(listOf(booked))[key])
        assertEquals(emptySet(), PortfolioReads.addressLikeParties(listOf(booked)))
        // Two entries of one address: the later one is the name the row would show.
        val laterPlain = PairedWallet(id = "b", name = "b", fingerprint = 2L, createdAtMs = 1L, bitcoin = emptyList(), addressBook = listOf(entry, plain.copy(id = "5f0c2a1e-0002")))
        assertEquals("Alice", PortfolioReads.partyNames(listOf(laterPlain))[key])
        assertEquals(emptySet(), PortfolioReads.addressLikeParties(listOf(laterPlain)))
        val laterAddressLike = laterPlain.copy(addressBook = laterPlain.addressBook.reversed())
        assertEquals("Alice", PortfolioReads.partyNames(listOf(laterAddressLike))[key])
        assertEquals(setOf(key), PortfolioReads.addressLikeParties(listOf(laterAddressLike)))
    }

    /** #3423: the Last Chance, On Its Way and mismatch pages say why only when the name [nameWithAddress] would show is dropped. */
    @Test
    fun theSignedSendPagesCountOnlyTheNameTheyWouldShow() {
        assertTrue(nameDropped(AddressNotes(null, entry)))
        assertTrue(nameDropped(AddressNotes(account, null)))
        assertTrue(nameDropped(AddressNotes(named, entry)))
        assertFalse(nameDropped(AddressNotes(account, plain)))
        assertFalse(nameDropped(AddressNotes(null, plain.copy(label = ADDRESS_LIKE))))
        assertFalse(nameDropped(AddressNotes(named.copy(walletName = ADDRESS_LIKE), null)))
        assertFalse(nameDropped(AddressNotes(account.copy(displayName = null), null)))
        assertFalse(nameDropped(null))
    }

    /**
     * DeepSeek review of #3438, lane A: an unnamed account whose Auto-Name looks like part of an address (its wallet was named so before the check)
     * is shown as the bare address on Last Chance, On Its Way, the mismatch page and the Review page's recipient line, so each says why.
     */
    @Test
    fun anAddressLikeAutoNameCountsAsDropped() {
        val unnamed = account.copy(displayName = null, autoName = "0x71C7656E 0")
        assertEquals("", notesName(AddressNotes(unnamed, null)))
        assertTrue(nameDropped(AddressNotes(unnamed, null)))
        assertEquals(reasoned("Your account"), notesDetail(AddressNotes(unnamed, null)))
        val mismatch = mismatchNotes("0.25 MON", nameWithAddress(AddressNotes(unnamed, null), address), nameDropped(AddressNotes(unnamed, null)))
        assertTrue(mismatch[1].second.startsWith(ADDRESS_LIKE_NAME_REASON), mismatch[1].second)
        // A plain entry name is shown in its place, so no name is dropped.
        assertFalse(nameDropped(AddressNotes(unnamed, plain)))
        assertEquals("Your account", notesDetail(AddressNotes(unnamed, plain)))
    }

    /**
     * #3442: an unnamed account of a wallet named before the check (Lensly 1.3.0, "0x71C7656E") has an address-like Auto-Name, "0x71C7656E 0". Every
     * place that names an own account says why, as for a dropped Display Name, and Receive does not show the wallet name.
     */
    @Test
    fun anAddressLikeAutoNameSaysWhyWhereverAnOwnAccountIsNamed() {
        val unnamed = account.copy(displayName = null, autoName = "0x71C7656E 0", walletName = "0x71C7656E")
        val key = addressKeyOf(address)
        // Send, own-account recipient choice.
        assertEquals(reasoned("Your account"), ownAccountDetail(unnamed))
        assertEquals("Your account", ownAccountDetail(account.copy(displayName = null)))
        // Review, From row.
        assertEquals(ADDRESS_LIKE_NAME_REASON, fromRowOf(address, unnamed, "Account 1", 0, "0x71C7656E").note)
        // Pending Send: no name left; with an Address Book entry, its name (or the address in groups) is the title, never "Not in address book".
        assertEquals(null to reasoned(YOUR_ACCOUNT), recipientOf(AddressNotes(unnamed, null)))
        assertEquals("Alice" to reasoned(YOUR_ACCOUNT), recipientOf(AddressNotes(unnamed, plain)))
        assertEquals(groupAddress(address) to reasoned(YOUR_ACCOUNT), recipientOf(AddressNotes(unnamed, entry)))
        assertEquals("Air 1 0" to YOUR_ACCOUNT, recipientOf(AddressNotes(account.copy(displayName = null), plain)))
        // Transaction page.
        assertEquals(setOf(key), addressLikeNamedOf(mapOf(key to unnamed)))
        assertEquals(setOf(key), addressLikeNamedOf(mapOf(key to account)))
        assertEquals(emptySet(), addressLikeNamedOf(mapOf(key to named.copy(autoName = "0x71C7656E 0"))))
        // Activity rows.
        val own = PairedAccount(index = 0, address = address, name = null, label = null, group = null)
        val wallet = PairedWallet(id = "a", name = "0x71C7656E", fingerprint = 1L, createdAtMs = 1L, bitcoin = emptyList(), evmAccounts = listOf(own))
        assertEquals(setOf(key), PortfolioReads.addressLikeParties(listOf(wallet)))
        assertNull(PortfolioReads.partyNames(listOf(wallet))[key])
        assertEquals(emptySet(), PortfolioReads.addressLikeParties(listOf(wallet.copy(name = "Air 1", autoNameBase = "Air 1"))))
        // Receive: the wallet name is dropped for "Account", and the line says why.
        val receiving = WalletAccount(
            walletId = "a",
            id = AccountId.of(Networks.evm(1), address),
            index = 0,
            networkName = "Ethereum",
            coin = AccountCoin(symbol = "ETH", name = "Ether", network = NetworkId(Networks.evm(1), testnet = false)),
            balance = null,
        )
        val shown = receiveAccountOf(receiving, listOf(wallet), mapOf(key to unnamed))
        assertEquals(AccountFace.UNKNOWN.title, shown.name)
        assertEquals(reasoned("No label"), accountDetail(shown))
        val plainWallet = receiveAccountOf(receiving, listOf(wallet.copy(name = "Air 1", autoNameBase = "Air 1")), mapOf(key to account.copy(displayName = null)))
        assertEquals("Air 1", plainWallet.name)
        assertEquals("No label", accountDetail(plainWallet))
        // Token Approvals: the account's header, and a spender that is the account.
        val header = approvalAccountsOf(listOf(wallet)).single()
        assertEquals(AccountFace.UNKNOWN.title, header.name)
        assertTrue(header.addressLikeName)
        assertEquals(setOf(address.lowercase()), approvalAddressLikeOf(listOf(wallet)))
        assertNull(approvalNamesOf(listOf(wallet))[address.lowercase()])
        val plainHeader = approvalAccountsOf(listOf(wallet.copy(name = "Air 1", autoNameBase = "Air 1"))).single()
        assertEquals("Air 1 0", plainHeader.name)
        assertFalse(plainHeader.addressLikeName)
        assertEquals(emptySet(), approvalAddressLikeOf(listOf(wallet.copy(name = "Air 1", autoNameBase = "Air 1"))))
    }

    private companion object {
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
