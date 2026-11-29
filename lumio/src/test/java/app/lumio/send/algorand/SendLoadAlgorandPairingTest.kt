package app.lumio.send.algorand

import app.airvault.core.model.AccountId
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioApp
import app.lumio.data.net.Networks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import java.io.File
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The route lookup of an Algorand send, [loadAlgorandSend]. A send reads its wallet and its account from the stored pair record, and loads nothing when
 * that record does not hold the account the send names: no record at all, a record for another wallet or account, or a record the owner removed. Each
 * refusal is generated over [CASES] seeds, and the stored record loads for its own account on either network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class SendLoadAlgorandPairingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KDF) }
    private lateinit var session: VaultSession

    @Test
    fun aSendWithNoPairingStoredLoadsNoSend() = runBlocking {
        openVault()
        val before = stateOfVault()

        forEachSeed { random ->
            val account = AccountId.of(Networks.ALGO_MAINNET, addressOf(PairFixtures.seed, random.nextInt(ACCOUNT_RANGE)))
            assertNoSend("wallet-${random.nextInt()}", account)
        }

        assertEquals(before, stateOfVault())
    }

    @Test
    fun aSendNamingAnotherWalletOrAnotherAccountLoadsNoSend() = runBlocking {
        openVault()
        val stored = storePairing()
        val before = stateOfVault()

        forEachSeed { random ->
            when (random.nextInt(3)) {
                // Another wallet, which the vault does not hold, names the stored account.
                0 -> assertNoSend("wallet-${random.nextInt()}", STORED_ACCOUNT)
                // The stored wallet names a key of another wallet.
                1 -> assertNoSend(stored.id, AccountId.of(Networks.ALGO_MAINNET, addressOf(PairFixtures.otherSeed, random.nextInt(ACCOUNT_RANGE))))
                // The stored wallet names an account that its pairing does not hold.
                else -> assertNoSend(stored.id, AccountId.of(Networks.ALGO_MAINNET, addressOf(PairFixtures.seed, 1 + random.nextInt(ACCOUNT_RANGE))))
            }
        }

        assertEquals(before, stateOfVault())
    }

    @Test
    fun aSendNamingARemovedPairingLoadsNoSend() = runBlocking {
        openVault()
        val stored = storePairing()
        // The owner removes the wallet on its Wallet settings page, which calls this.
        PairedWallets.delete(session, stored.id)
        val before = stateOfVault()

        forEachSeed { random ->
            val account = if (random.nextBoolean()) STORED_ACCOUNT else AccountId.of(Networks.ALGO_MAINNET, addressOf(PairFixtures.seed, random.nextInt(ACCOUNT_RANGE)))
            assertNoSend(stored.id, account)
        }

        assertEquals(before, stateOfVault())
    }

    /**
     * The control for the cases above: the stored record loads for its own account on each network, so a send can load at all. The route does not
     * check the network part of the id, so the account is found on either side.
     */
    @Test
    fun theStoredPairingLoadsForTheAccountItNamesOnEitherNetwork() = runBlocking {
        openVault()
        val stored = storePairing()

        for (network in listOf(Networks.ALGO_MAINNET, Networks.ALGO_TESTNET)) {
            val loaded = assertNotNull(loadAlgorandSend(PairedWallets.list(session), stored.id, AccountId.of(network, STORED_ADDRESS)), network.toString())
            assertEquals(stored.id, loaded.first.id, network.toString())
            assertEquals(0, loaded.second, network.toString())
        }
    }

    private fun assertNoSend(walletId: String, account: AccountId) {
        assertNull(loadAlgorandSend(PairedWallets.list(session), walletId, account), "$walletId ${account.address}")
    }

    /** Runs [check] for each of [CASES] seeds. A failure names the seed, so the case can be run again. */
    private fun forEachSeed(check: (Random) -> Unit) {
        for (seed in 0 until CASES) {
            try {
                check(Random(seed))
            } catch (failure: AssertionError) {
                throw AssertionError("The pairing property failed at seed $seed: ${failure.message}", failure)
            }
        }
    }

    /** What the vault holds: its write count, its wallet folders and the pairings they read as. A send must leave all of it as it was. */
    private fun stateOfVault(): Triple<Long, List<String>, List<String>> = Triple(
        session.writeCount,
        session.listWallets(),
        PairedWallets.list(session).map { "${it.id} ${it.name} ${it.algorand.map(AlgorandAccount::addressOf)}" },
    )

    /** Stores the wallet of [PairFixtures.seed] with its one Algorand account, as Lensly pairs it, and returns the wallet the vault holds. */
    private fun storePairing(): PairedWallet {
        PairedWallets.save(session, roundTrip(PairFixtures.payloadOf(listOf(PairFixtures.algorandAccount(0, "Main")))), nowMs = 100L)
        return PairedWallets.list(session).single()
    }

    /** The pairing as Lumio reads it: the code is encoded as Lensly writes it, and checked by [PairImport]. */
    private fun roundTrip(payload: PairingPayload): PairingPayload =
        PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null)))

    /** Creates the vault with [OPENER] and opens it. */
    private suspend fun openVault() {
        assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
        session = unlocked(vault.unlock(OPENER.toCharArray()))
    }

    private fun unlocked(result: UnlockResult): VaultSession {
        assertIs<UnlockResult.Unlocked>(result)
        return result.session
    }

    private companion object {
        /** The number of seeds that each generated case runs over. */
        const val CASES = 200
        /** The Algorand account numbers a send may name: the stored account 0 and the accounts that are not stored. */
        const val ACCOUNT_RANGE = 20
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val STORED_ADDRESS: String = addressOf(PairFixtures.seed, 0)
        val STORED_ACCOUNT: AccountId = AccountId.of(Networks.ALGO_MAINNET, STORED_ADDRESS)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}

/** The Algorand address of account [index] of [seed], as a pairing carries its key: the address the route names an account by. */
private fun addressOf(seed: ByteArray, index: Int): String = AlgorandAccount.addressOf(AlgorandAccount.publicKey(seed, index))
