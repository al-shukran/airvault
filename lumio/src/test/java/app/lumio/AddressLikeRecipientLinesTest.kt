package app.lumio

import app.airvault.core.model.AddressGroups
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.YOUR_ACCOUNT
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
import app.lumio.send.algorand.AlgorandSlot
import app.lumio.send.algorand.algorandSlotReview
import app.lumio.send.algorand.pendingLeaseLine
import app.lumio.send.algorand.pendingLeaseRow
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
 * The cancel reviews and the fee sheets' lines of pending sends name a send's recipient through [notesName]. When a name before the one shown looks like
 * part of an address ([nameDropped]), the line says why on its first line (#3437): over the address when no name is left, over the plain name that stands
 * in its place otherwise, as on the Review, Last Chance and Pending Send pages.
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

    /** Notes whose line shows a plain name in place of a dropped one: the account's Display Name under the entry's, or its Auto-Name under its Display Name. */
    private val standIn = listOf(
        AddressNotes(unnamedAccount.copy(displayName = "FelixStone"), entry) to "FelixStone",
        AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE), null) to "Air 1 0",
    )

    /** Notes whose line shows the first name it tries, plain: nothing was dropped, or only a name after it. */
    private val plain = listOf(
        AddressNotes(null, entry.copy(name = "Alice")) to "Alice",
        AddressNotes(unnamedAccount, null) to "Air 1 0",
        AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE), entry.copy(name = "Alice")) to "Alice",
    )

    private fun reasoned(line: String) = "$ADDRESS_LIKE_NAME_REASON\n$line"

    @Test
    fun aNameCountsAsDroppedWhenItComesBeforeTheOneShown() {
        dropped.forEach { notes ->
            assertEquals("", notesName(notes), "$notes")
            assertTrue(nameDropped(notes), "$notes")
        }
        standIn.forEach { (notes, name) ->
            assertEquals(name, notesName(notes), "$notes")
            assertTrue(nameDropped(notes), "$notes")
        }
        plain.forEach { (notes, name) ->
            assertEquals(name, notesName(notes), "$notes")
            assertFalse(nameDropped(notes), "$notes")
        }
        assertFalse(nameDropped(AddressNotes(null, null, lookalike = entry)), "a lookalike names nothing of this address")
    }

    @Test
    fun theCancelReviewsRecipientLineSaysWhyAndKeepsAPlainNameThatStandsIn() {
        assertEquals(reasoned("To $grouped"), cancelSendTo(friend, null, nameDropped = true))
        assertEquals(reasoned("To $grouped · ${isolated("FelixStone")}"), cancelSendTo(friend, "FelixStone", nameDropped = true))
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
        standIn.forEach { (notes, name) -> assertEquals(reasoned("To $grouped · ${isolated(name)}"), sendTo(notes), "$notes") }
        plain.forEach { (notes, name) -> assertEquals("To $grouped · ${isolated(name)}", sendTo(notes), "$notes") }
        assertEquals("To $grouped · Not in address book", sendTo(null))
    }

    /**
     * DeepSeek review of #3445, lane B: the cancel review and Pending Send name the same recipient, so they agree on whether a name was dropped. An
     * address-like Display Name with a plain Auto-Name shows the Auto-Name and says why on both.
     */
    @Test
    fun theCancelReviewAndPendingSendAgreeOnADroppedDisplayName() {
        val notes = AddressNotes(unnamedAccount.copy(displayName = ADDRESS_LIKE), null)
        assertEquals("Air 1 0" to reasoned(YOUR_ACCOUNT), recipientOf(notes))
        assertEquals(reasoned("To $grouped · ${isolated("Air 1 0")}"), cancelSendTo(friend, notesName(notes), nameDropped(notes)))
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

    /**
     * Each line takes the recipient's notes, so a route cannot name the recipient without the reason (DeepSeek review of #3445, lane A): [line] of the notes
     * is the line to the address [unnamed] with the reason when no name is left, the line to the stand-in name ([named]) with the reason, the line to a
     * plain name alone, and the line to the address alone with no notes.
     */
    private fun assertLineSaysWhy(line: (AddressNotes?) -> String, unnamed: String, named: (String) -> String) {
        dropped.forEach { notes -> assertEquals(reasoned(unnamed), line(notes), "$notes") }
        standIn.forEach { (notes, name) -> assertEquals(reasoned(named(isolated(name))), line(notes), "$notes") }
        plain.forEach { (notes, name) -> assertEquals(named(isolated(name)), line(notes), "$notes") }
        assertEquals(unnamed, line(null))
    }

    @Test
    fun theFeeSheetsLinesOfPendingSendsSayWhy() {
        val eth = attempt(TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18), 250_000_000_000_000_000L, friend, AttemptSlot.Evm(41))
        val evmLine = { to: String -> "0.25 ETH to $to · sent 14:02 · max fee 2.4 gwei" }
        assertLineSaysWhy({ evmPendingNonceLine(eth, it, ZoneOffset.UTC) }, evmLine(AddressGroups.compact(canonicalAddress(friend))), evmLine)

        val btcTo = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"
        val btc = attempt(BTC_ASSET, 73_000_000L, btcTo, AttemptSlot.Bitcoin(listOf("a".repeat(64) + ":0")))
        val btcLine = { to: String -> "0.73 BTC to $to · sent 14:02 · fee 3 sat/vB" }
        assertLineSaysWhy({ pendingCoinsLine(btc, it, ZoneOffset.UTC).text.plain() }, btcLine("bc1q xy2k gdyg jrsq tzq2 n0yr f249 3p83 kkfj hx0w lh"), btcLine)

        val solTo = "7tarkMiTDA8xwAQUo8Ft1sVnVSwyx2xbhnTXXDCAc5xr"
        val sol = attempt(TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9), 12_500_000_000L, solTo, AttemptSlot.Solana("ab"))
        val solLine = { to: String -> "12.5 SOL to $to · sent 14:02" }
        assertLineSaysWhy({ pendingNonceLine(sol, it, ZoneOffset.UTC) }, solLine(AddressGroups.compact(solTo)), solLine)
    }

    /**
     * #3444: the Algorand Lease sheet's row and the review card of a send placed in a pending send's lease take the recipient's notes, and say why on the
     * row's line, the card's line and the first line of each attempt that names the recipient.
     */
    @Test
    fun theAlgorandLeaseLinesSayWhy() {
        val algoTo = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM"
        val lease = AttemptSlot.Algorand("ab".repeat(32), 47_811_340L, 47_812_340L)
        val algo = attempt(TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6), 250_000_000L, algoTo, lease)
        val algoLine = { to: String -> "250 ALGO to $to · sent 14:02" }
        val compact = AddressGroups.compact(algoTo)
        assertLineSaysWhy({ pendingLeaseLine(algo, it, ZoneOffset.UTC) }, algoLine(compact), algoLine)
        assertLineSaysWhy({ notes -> pendingLeaseRow(listOf(algo), 47_811_000L, ZoneOffset.UTC) { notes }.line }, algoLine(compact), algoLine)

        fun review(notes: AddressNotes?) = algorandSlotReview(listOf(algo), mapOf(0 to AlgorandSlot.AttemptLanding.PENDING), ZoneOffset.UTC) { notes }
        val cardLine = "Attempt 1 · Fee 0.000627 ALGO · sent 14:02"
        assertLineSaysWhy({ review(it).card.line }, cardLine) { cardLine }
        assertLineSaysWhy({ review(it).attempts.attempts.single().lines.first() }, "250 ALGO to $compact") { "250 ALGO to $it" }
    }

    /** The line as read: its word joiners dropped and its no-break spaces as spaces. */
    private fun String.plain(): String = filterNot { it == '\u2060' }.replace('\u00A0', ' ')

    private companion object {
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
