package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lumio.pair.PairFixtures
import app.lumio.useMaxNote
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The note under the amount after Use Max: it names the held coins that Use Max left out, and their total (issue #1924). */
class BtcAmountNoteTest {
    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)

    private fun coin(sats: Long, index: Int, marked: Boolean = false): BtcCoin =
        BtcCoin(BtcFixtures.funding(account, 0, index, sats, salt = index + 1), 0, 0, index, riskMarked = marked)

    private fun spendableOf(states: Map<BtcCoin, OrdState>): BtcSpendable =
        BtcSpendable(states.keys.toList(), nextChangeIndex = 0, states = states.mapKeys { (coin, _) -> coin.previous.txid.toString() to coin.vout })

    @Test
    fun useMaxNamesTheCoinsItLeftOut() {
        val plain = listOf(coin(100_000, 0), coin(50_000, 1), coin(20_000, 2)).associateWith { OrdState.PLAIN }
        val spendable = spendableOf(plain + mapOf(coin(60_000, 3, marked = true) to OrdState.MARKED, coin(30_000, 4) to OrdState.UNCHECKED))

        assertEquals(HeldCoins(marked = 1, unchecked = 1, sats = 90_000), spendable.heldLeftOut)
        assertEquals(
            "Use Max left out 1 coin with an inscription or rune and 1 coin that could not be checked. They stay in your wallet, 0.0009 BTC in total.",
            useMaxNote(spendable.heldLeftOut),
        )
        assertEquals(
            "Use Max left out 2 coins with inscriptions or runes. They stay in your wallet, 0.0011 BTC in total.",
            useMaxNote(HeldCoins(marked = 2, unchecked = 0, sats = 110_000)),
        )
        assertEquals(
            "Use Max left out 3 coins that could not be checked. They stay in your wallet, 0.00003 BTC in total.",
            useMaxNote(HeldCoins(marked = 0, unchecked = 3, sats = 3_000)),
        )
    }

    @Test
    fun useMaxOverPlainCoinsShowsNoNote() {
        val spendable = spendableOf(listOf(coin(100_000, 0), coin(50_000, 1)).associateWith { OrdState.PLAIN })

        assertEquals(HeldCoins.NONE, spendable.heldLeftOut)
        assertNull(useMaxNote(spendable.heldLeftOut))
    }
}
