package app.lumio

import app.airvault.core.model.AddressGroups
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.isolated
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.BTC_ASSET
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.send.solana.pendingNonceLine
import app.lumio.ui.kit.canonicalAddress
import app.lumio.ui.send.cancelSendTo
import java.math.BigInteger
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The cancel reviews and the fee sheets' lines of pending sends name a send's recipient through [notesName]. When its only name looks like part of an
 * address, the line shows the address and says why on its first line (#3437); when a plain name stands in its place, it says nothing of it.
 */
class AddressLikeRecipientLinesTest {
    private val friend = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
    private val grouped = "0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2"
    private val entry = AddressBookEntry("5f0c2a1e-0001", friend, ADDRESS_LIKE, null)
    private val unnamedAccount = InternalAccount(displayName = null, autoName = "Air 1 0", label = null, walletName = "Air 1", index = 0)

    /** Notes whose only names look like part of an address: the entry's name, the Display Name, an Auto-Name with no Display Name, and all of them. */
    private val dropped = listOf(
        AddressNotes(null, entry),
        AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE, autoName = "$ADDRESS_LIKE 0"), null),
        AddressNotes(unnamedAccount.copy(autoName = "$ADDRESS_LIKE 0"), null),
        AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE, autoName = "$ADDRESS_LIKE 0"), entry),
    )

    /** Notes whose line shows a plain name, also where a name before it was dropped: the line then names someone and says nothing of the dropped name. */
    private val shown = listOf(
        AddressNotes(null, entry.copy(name = "Alice")),
        AddressNotes(unnamedAccount, null),
        AddressNotes(unnamedAccount.copy(displayName = "FelixStone"), entry),
        AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE), null),
        AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE), entry.copy(name = "Alice")),
    )

    private fun reasoned(line: String) = "$ADDRESS_LIKE_NAME_REASON\n$line"

    @Test
    fun aNameCountsAsDroppedOnlyWhenNoPlainNameStandsInItsPlace() {
        dropped.forEach { notes ->
            assertEquals("", notesName(notes), "$notes")
            assertTrue(nameDroppedAsAddressLike(notes), "$notes")
        }
        shown.forEach { notes ->
            assertTrue(notesName(notes).isNotEmpty(), "$notes")
            assertFalse(nameDroppedAsAddressLike(notes), "$notes")
        }
        assertFalse(nameDroppedAsAddressLike(null))
        assertFalse(nameDroppedAsAddressLike(AddressNotes(null, null, lookalike = entry)), "a lookalike names nothing of this address")
    }

    @Test
    fun theCancelReviewsRecipientLineSaysWhyAndNamesTheAddressAlone() {
        assertEquals(reasoned("To $grouped"), cancelSendTo(friend, null, nameDropped = true))
        assertEquals("To $grouped · Not in address book", cancelSendTo(friend, null, nameDropped = false))
        assertEquals("To $grouped · ${isolated("Alice")}", cancelSendTo(friend, "Alice", nameDropped = false))
    }

    @Test
    fun theEvmCancelCopyTakesTheReasonFromTheRecipientsNotes() {
        val chain = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
        val me = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val send = attempt(TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18), 4_850_000_000_000_000_000L, friend, AttemptSlot.Evm(41))
        val cancel = PreparedSend(
            chain, 4, me, me, BigInteger.ZERO, 41, BigInteger.valueOf(21_000), BigInteger.valueOf(14_000_000_000L), BigInteger.valueOf(1_000_000_000L),
            BigInteger.TEN.pow(18), sendId = "pending-send",
        )
        fun sendTo(notes: AddressNotes?) = evmCancelCopyOf(cancel, send, "PulsarNova", "PulsarNova #5", notes).sendTo
        dropped.forEach { notes -> assertEquals(reasoned("To $grouped"), sendTo(notes), "$notes") }
        assertEquals("To $grouped · ${isolated("FelixStone")}", sendTo(AddressNotes(unnamedAccount.copy(displayName = "FelixStone"), entry)))
        assertEquals("To $grouped · Not in address book", sendTo(null))
    }

    private fun attempt(asset: TxAsset, amount: Long, recipient: String, slot: AttemptSlot) = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "tx",
        plannedFee = BigInteger.valueOf(627),
        // 14:02 UTC.
        sentAtMs = 1_765_288_920_000L,
        status = AttemptStatus.PENDING,
        chain = "chain",
        slot = slot,
        amount = BigInteger.valueOf(amount),
        asset = asset,
        recipient = recipient,
        maxFeePerGas = if (slot is AttemptSlot.Evm) BigInteger.valueOf(2_400_000_000L) else null,
        feeDetail = if (slot is AttemptSlot.Bitcoin) AttemptFeeDetail.Bitcoin(209) else null,
        sendId = "pending-send",
    )

    @Test
    fun theFeeSheetsLinesOfPendingSendsSayWhy() {
        val eth = attempt(TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18), 250_000_000_000_000_000L, friend, AttemptSlot.Evm(41))
        val evmLine = "0.25 ETH to ${AddressGroups.compact(canonicalAddress(friend))} · sent 14:02 · max fee 2.4 gwei"
        assertEquals(reasoned(evmLine), evmPendingNonceLine(eth, null, ZoneOffset.UTC, nameDropped = true))
        assertEquals(evmLine, evmPendingNonceLine(eth, null, ZoneOffset.UTC))

        val btcTo = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"
        val btc = attempt(BTC_ASSET, 73_000_000L, btcTo, AttemptSlot.Bitcoin(listOf("a".repeat(64) + ":0")))
        val btcLine = "0.73 BTC to bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh · sent 14:02 · fee 3 sat/vB"
        assertEquals(reasoned(btcLine), pendingCoinsLine(btc, null, ZoneOffset.UTC, nameDropped = true).text.plain())
        assertEquals(btcLine, pendingCoinsLine(btc, null, ZoneOffset.UTC).text.plain())

        val solTo = "7tarkMiTDA8xwAQUo8Ft1sVnVSwyx2xbhnTXXDCAc5xr"
        val sol = attempt(TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9), 12_500_000_000L, solTo, AttemptSlot.Solana("ab"))
        val solLine = "12.5 SOL to ${AddressGroups.compact(solTo)} · sent 14:02"
        assertEquals(reasoned(solLine), pendingNonceLine(sol, null, ZoneOffset.UTC, nameDropped = true))
        assertEquals(solLine, pendingNonceLine(sol, null, ZoneOffset.UTC))
    }

    /** The line as read: its word joiners dropped and its no-break spaces as spaces. */
    private fun String.plain(): String = filterNot { it == '\u2060' }.replace('\u00A0', ' ')

    private companion object {
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
