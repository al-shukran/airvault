package app.lumio.pair

import app.lensly.app.export.PairingAccount
import app.lensly.core.solana.SolanaAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a pairing of an already-paired wallet changes in its accounts (issue #1901): each account path is the app and the derivation path, and its
 * value is the public key material the stored account holds.
 */
class PairAccountDiffTest {

    @Test
    fun aNewPathIsAdded() {
        val stored = wallet(evm = 1)

        val diff = PairAccountDiff.diff(stored, pairing(evm(0), evm(1)))

        assertFalse(diff.conflict)
        assertEquals(listOf(DiffAccount(PairChain.EVM, "Demo 1", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1))), diff.added)
        assertEquals(emptyList<DiffAccount>(), diff.removed)
    }

    @Test
    fun aMissingPathIsRemoved() {
        val stored = wallet(evm = 2)

        val diff = PairAccountDiff.diff(stored, pairing(evm(0)))

        assertFalse(diff.conflict)
        assertEquals(emptyList<DiffAccount>(), diff.added)
        assertEquals(listOf(DiffAccount(PairChain.EVM, "Demo 1", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1))), diff.removed)
    }

    @Test
    fun anAppLeftOutRemovesItsAccounts() {
        val stored = wallet(evm = 1, solana = 2)

        val diff = PairAccountDiff.diff(stored, pairing(evm(0)))

        assertFalse(diff.conflict)
        assertEquals(
            listOf(
                DiffAccount(PairChain.SOLANA, "Demo 0", "m/44'/501'/0'", SolanaAccount.addressOf(SolanaAccount.publicKey(PairFixtures.seed, 0))),
                DiffAccount(PairChain.SOLANA, "Demo 1", "m/44'/501'/1'", SolanaAccount.addressOf(SolanaAccount.publicKey(PairFixtures.seed, 1))),
            ),
            diff.removed,
        )
    }

    @Test
    fun anAddedBitcoinAccountIsListedWithItsPathAndItsFirstReceiveAddress() {
        val scanned = pairing(evm(0), PairFixtures.bitcoinAccounts().first())
        val diff = PairAccountDiff.diff(wallet(evm = 1), scanned)

        val added = diff.added.single()
        assertEquals(PairChain.BITCOIN, added.chain)
        // The address the user compares with Lensly: the key of the added account, not only its path (#3654).
        assertEquals(PairImport.bitcoinAccountsOf(scanned).single().receiveAddress(0), added.address)
        assertTrue(added.path, added.path.matches(Regex("m/\\d+'/\\d+'/0'")))
    }

    @Test
    fun otherNamesOnTheSamePathsChangeNothing() {
        val diff = PairAccountDiff.diff(wallet(evm = 2), pairing(PairFixtures.ethereumAccount(0, "Savings"), PairFixtures.ethereumAccount(1, "Trading")))

        assertEquals(AccountDiff(conflict = false, added = emptyList(), removed = emptyList()), diff)
    }

    @Test
    fun anotherKeyOnAStoredPathIsAConflict() {
        val changed = PairFixtures.ethereumAccount(0, "Demo 0", seed = PairFixtures.otherSeed)

        assertTrue(PairAccountDiff.diff(wallet(evm = 1), pairing(changed)).conflict)
    }

    @Test
    fun aNameShowsAsPlainTextAndANameWithNothingVisibleAsItsAutoName() {
        val stored = wallet(evm = 0)
        val scanned = pairing(PairFixtures.ethereumAccount(0, "Bob\u202E"), PairFixtures.ethereumAccount(1, " \u202E "))

        val diff = PairAccountDiff.diff(stored, scanned)

        assertEquals(
            listOf(
                DiffAccount(PairChain.EVM, "Bob", "m/44'/60'/0'/0/0", PairFixtures.address(PairFixtures.seed, 0)),
                DiffAccount(PairChain.EVM, "Demo 1", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1)),
            ),
            diff.added,
        )
    }

    @Test
    fun aStoredNameShowsAsPlainTextAndANameWithNothingVisibleAsItsAutoName() {
        val stored = wallet(evm = 0).copy(evmAccounts = PairFixtures.evmAccounts(2).mapIndexed { index, account ->
            account.copy(name = if (index == 0) "Bob\u202E" else " \u202E ")
        })

        val diff = PairAccountDiff.diff(stored, pairing())

        assertEquals(
            listOf(
                DiffAccount(PairChain.EVM, "Bob", "m/44'/60'/0'/0/0", PairFixtures.address(PairFixtures.seed, 0)),
                DiffAccount(PairChain.EVM, "Demo 1", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1)),
            ),
            diff.removed,
        )
    }

    /** An account whose name looks like part of an address is listed by its Auto-Name, and its row says why (#3386). */
    @Test
    fun aNameThatLooksLikeAnAddressShowsItsAutoNameAndIsMarked() {
        val diff = PairAccountDiff.diff(wallet(evm = 0), pairing(PairFixtures.ethereumAccount(0, "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"), evm(1)))

        assertEquals(
            listOf(
                DiffAccount(PairChain.EVM, "Demo 0", "m/44'/60'/0'/0/0", PairFixtures.address(PairFixtures.seed, 0), addressLikeName = true),
                DiffAccount(PairChain.EVM, "Demo 1", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1)),
            ),
            diff.added,
        )
    }

    /**
     * #3442: a wallet named before the address-like-name check ("0x71C7656E", Lensly 1.3.0) has Auto-Names that look like part of an address. A row
     * whose only name is such an Auto-Name, stored or scanned, is titled "Account" and says why.
     */
    @Test
    fun anAddressLikeAutoNameShowsAccountAndIsMarked() {
        val stored = wallet(evm = 2).copy(name = "0x71C7656E", autoNameBase = "0x71C7656E")

        val removed = PairAccountDiff.diff(stored, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "0x71C7656E 0")), base = "0x71C7656E")).removed
        val added = PairAccountDiff.diff(wallet(evm = 1), PairFixtures.payloadOf(listOf(evm(0), PairFixtures.ethereumAccount(1, "0x71C7656E 1")), base = "0x71C7656E")).added

        assertEquals(listOf(DiffAccount(PairChain.EVM, "Account", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1), addressLikeName = true)), removed)
        assertEquals(listOf(DiffAccount(PairChain.EVM, "Account", "m/44'/60'/1'/0/0", PairFixtures.address(PairFixtures.seed, 1), addressLikeName = true)), added)
    }

    private fun evm(index: Int): PairingAccount = PairFixtures.ethereumAccount(index, "Demo $index")

    /** The pairing of the demo seed's fingerprint that carries [accounts]. */
    private fun pairing(vararg accounts: PairingAccount) = PairFixtures.payloadOf(accounts.toList())

    /** The paired wallet of the demo seed with its first [evm] Ethereum and [solana] Solana accounts, each with its Auto-Name. */
    private fun wallet(evm: Int, solana: Int = 0) = PairedWallet(
        id = "stored",
        name = "Demo",
        fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
        createdAtMs = 1L,
        bitcoin = emptyList(),
        evmAccounts = PairFixtures.evmAccounts(evm),
        solana = (0 until solana).map { SolanaAccount.publicKey(PairFixtures.seed, it) },
    )
}
