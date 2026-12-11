package app.lumio.send

import androidx.compose.ui.text.AnnotatedString
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.autoAccountName
import app.lumio.data.net.Networks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairRecords
import app.lumio.pair.PairedWallet
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/**
 * How the Algorand and Solana send pages name the sending account (#3159). Lensly names account N by its Display Name, else "<base> N" counted from 0.
 * The heading Lensly is said to show names no account: a released Lensly pairs these accounts with their Auto-Name whatever Display Name it shows, and
 * a carried name can be renamed on Lensly after the pairing (#3155).
 */
class SendAccountNameTest {

    /** A pairing as Lensly sends it (AlgorandPairingKeys and SolanaPairingKeys give each account its Auto-Name): the Auto-Name, and no claim. */
    @Test
    fun aPairingWithOnlyAutoNamesGivesTheAutoNameAndNoLenslyName() {
        val payload = PairFixtures.payloadOf(
            (0..2).flatMap { listOf(PairFixtures.solanaAccount(it, autoAccountName(BASE, it)), PairFixtures.algorandAccount(it, autoAccountName(BASE, it))) },
            base = BASE,
        )
        val wallet = walletOf(PairImport.storedNamesOf(payload, Networks.SOLANA), PairImport.storedNamesOf(payload, Networks.ALGORAND))

        for (index in 0..2) {
            for (name in listOf(sendAccountNameOf(wallet, wallet.solanaNames, index), sendAccountNameOf(wallet, wallet.algorandNames, index))) {
                assertEquals("$BASE $index", name.label)
                assertNull(name.lenslyName, "account $index")
            }
        }
    }

    @Test
    fun aNameThePairingCarriesIsTheNameLenslyShows() {
        val payload = PairFixtures.payloadOf(
            listOf(PairFixtures.solanaAccount(0, "Demo 0"), PairFixtures.solanaAccount(1, "Savings"), PairFixtures.algorandAccount(0, "Spending")),
            base = BASE,
        )
        val wallet = walletOf(PairImport.storedNamesOf(payload, Networks.SOLANA), PairImport.storedNamesOf(payload, Networks.ALGORAND))

        val solana = sendAccountNameOf(wallet, wallet.solanaNames, 1)
        assertEquals("Savings", solana.label)
        assertEquals("Savings", solana.lenslyName)
        val algorand = sendAccountNameOf(wallet, wallet.algorandNames, 0)
        assertEquals("Spending", algorand.label)
        assertEquals("Spending", algorand.lenslyName)
        assertNull(sendAccountNameOf(wallet, wallet.solanaNames, 0).lenslyName)
    }

    /** The Auto-Name as a stored record keeps it (empty) or reads it back (cut), and a wallet stored without names, are each the Auto-Name. */
    @Test
    fun aCutOrEmptyAutoNameAndAWalletWithoutNamesGiveTheFullAutoName() {
        // A long base of words: a run of 40 letters such as "WWW…" looks like part of an address and is dropped (#3442).
        val base = "Savings ".repeat(10).trim()
        val cut = PairRecords.cutAutoName(base, 0)
        for (names in listOf(listOf<String?>(cut), listOf<String?>(""), emptyList())) {
            val name = sendAccountNameOf(walletOf(names, names, base), names, 0)
            assertEquals(autoAccountName(base, 0), name.label, "stored ${names}")
            assertNull(name.lenslyName, "stored ${names}")
        }
    }

    /**
     * #3442: an Auto-Name of a wallet named before the address-like-name check ("0x71C7656E 1"), or a carried name that looks like part of an
     * address, is dropped as every other place drops it: the Auto-Name stands in, else "Account N". The lines under the name (the Amount page's
     * From row, an opt-in's To row) say why.
     */
    @Test
    fun anAddressLikeNameIsDroppedAndItsLinesSayWhy() {
        val old = walletOf(emptyList(), emptyList(), "0x71C7656E")
        val dropped = sendAccountNameOf(old, old.algorandNames, 1)
        assertEquals("Account 2", dropped.label)
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n12 ALGO available", dropped.line("12 ALGO available"))
        val carried = sendAccountNameOf(walletOf(listOf(ADDRESS_LIKE), emptyList()), listOf(ADDRESS_LIKE), 0)
        assertEquals("$BASE 0", carried.label)
        assertEquals("$ADDRESS_LIKE_NAME_REASON\nYour account", carried.line("Your account"))
        val plain = sendAccountNameOf(walletOf(emptyList(), emptyList()), emptyList(), 1)
        assertEquals("$BASE 1", plain.label)
        assertEquals("12 ALGO available", plain.line("12 ALGO available"))
    }

    @Test
    fun theHeadingNamesNoAccount() {
        assertEquals("Send 1.5 SOL to Bob?", sendHeading("1.5 SOL", AnnotatedString("Bob")).text)
    }

    private fun walletOf(solanaNames: List<String?>, algorandNames: List<String?>, base: String = BASE) = PairedWallet(
        id = "w",
        name = "Renamed",
        autoNameBase = base,
        fingerprint = 1L,
        createdAtMs = 0L,
        bitcoin = emptyList(),
        solanaNames = solanaNames,
        algorandNames = algorandNames,
    )

    private companion object {
        const val BASE = "Demo"
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
