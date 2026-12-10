package app.lumio

import app.airvault.core.model.AccountId
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.addressKeyOf
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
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

    private companion object {
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
