package app.lumio.send

import androidx.compose.ui.text.AnnotatedString
import app.lensly.app.autoAccountName
import app.lensly.app.isolated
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
 * The heading Lensly is said to show names the account only by a name the pairing carries, since Lensly pairs these accounts with their Auto-Name
 * whatever Display Name it shows (#3155).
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
        val base = "W".repeat(80)
        val cut = PairRecords.cutAutoName(base, 0)
        for (names in listOf(listOf<String?>(cut), listOf<String?>(""), emptyList())) {
            val name = sendAccountNameOf(walletOf(names, names, base), names, 0)
            assertEquals(autoAccountName(base, 0), name.label, "stored ${names}")
            assertNull(name.lenslyName, "stored ${names}")
        }
    }

    @Test
    fun theHeadingNamesTheAccountOnlyByLenslysName() {
        val bob = AnnotatedString("Bob")

        assertEquals("Send 1.5 SOL to Bob?", sendHeading("1.5 SOL", null, bob).text)
        assertEquals("Send 1.5 SOL from ${isolated("Savings")} to Bob?", sendHeading("1.5 SOL", "Savings", bob).text)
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
    }
}
