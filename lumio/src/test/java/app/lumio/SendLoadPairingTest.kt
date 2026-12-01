package app.lumio

import androidx.test.core.app.ApplicationProvider
import app.airvault.core.model.AccountId
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.net.Networks
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettingsStore
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import java.io.File
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The route lookup of an EVM send, [loadSend]. A send reads its wallet and its account from the stored pair record, and loads nothing when that
 * record does not hold the account the send names: no record at all, a record for another wallet or account, or a record the owner removed. Each
 * refusal is generated over [CASES] seeds, and the stored record loads for its own account on every chain the route supports.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class SendLoadPairingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: LumioApp get() = ApplicationProvider.getApplicationContext<LumioApp>()
    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KDF) }
    private lateinit var session: VaultSession

    @Test
    fun aSendWithNoPairingStoredLoadsNoSend() = runBlocking {
        openVault()
        val chains = supportedChains()
        val before = stateOfVault()

        forEachSeed { random ->
            val address = PairFixtures.address(PairFixtures.seed, random.nextInt(ACCOUNT_RANGE))
            assertNoSend(sendOn(chains.random(random), "wallet-${random.nextInt()}", address))
        }

        assertEquals(before, stateOfVault())
    }

    @Test
    fun aSendNamingAnotherWalletOrAnotherAccountLoadsNoSend() = runBlocking {
        openVault()
        val stored = storePairing()
        val chains = supportedChains()
        val before = stateOfVault()

        forEachSeed { random ->
            val chain = chains.random(random)
            val send = when (random.nextInt(3)) {
                // Another wallet, which the vault does not hold, names the stored account.
                0 -> sendOn(chain, "wallet-${random.nextInt()}", STORED_ADDRESS)
                // The stored wallet names a key of another wallet.
                1 -> sendOn(chain, stored.id, PairFixtures.address(PairFixtures.otherSeed, random.nextInt(ACCOUNT_RANGE)))
                // The stored wallet names an account that its pairing does not hold.
                else -> sendOn(chain, stored.id, PairFixtures.address(PairFixtures.seed, 1 + random.nextInt(ACCOUNT_RANGE)))
            }
            assertNoSend(send)
        }

        assertEquals(before, stateOfVault())
    }

    @Test
    fun aSendNamingARemovedPairingLoadsNoSend() = runBlocking {
        openVault()
        val stored = storePairing()
        // The owner removes the wallet on its Wallet settings page, which calls this.
        PairedWallets.delete(session, stored.id)
        val chains = supportedChains()
        val before = stateOfVault()

        forEachSeed { random ->
            val address = if (random.nextBoolean()) STORED_ADDRESS else PairFixtures.address(PairFixtures.seed, random.nextInt(ACCOUNT_RANGE))
            assertNoSend(sendOn(chains.random(random), stored.id, address))
        }

        assertEquals(before, stateOfVault())
    }

    @Test
    fun aSendNamingTheWalletOfAnotherStoredPairingLoadsNoSend() = runBlocking {
        openVault()
        val first = storePairing()
        val second = storePairing(PairFixtures.otherSeed)
        val chains = supportedChains()
        val before = stateOfVault()

        assertCrossingSendsLoadNoSend(first.id, second.id, chains)
        assertEquals(before, stateOfVault())

        // The owner removes the first wallet while the second one stays, and the crossing sends still load nothing.
        PairedWallets.delete(session, first.id)
        val afterDelete = stateOfVault()
        assertCrossingSendsLoadNoSend(first.id, second.id, chains)
        assertEquals(afterDelete, stateOfVault())
    }

    /** Each wallet names an account of the other on a generated chain, so the crossing sends must load nothing. */
    private fun assertCrossingSendsLoadNoSend(firstId: String, secondId: String, chains: List<EvmChain>) {
        forEachSeed { random ->
            val chain = chains.random(random)
            assertNoSend(sendOn(chain, firstId, PairFixtures.address(PairFixtures.otherSeed, random.nextInt(ACCOUNT_RANGE))))
            assertNoSend(sendOn(chain, secondId, PairFixtures.address(PairFixtures.seed, random.nextInt(ACCOUNT_RANGE))))
        }
    }

    /**
     * The control for the crossing cases: each stored pairing loads for its own account, and the wallet it names, on each chain the route supports.
     */
    @Test
    fun eachStoredPairingLoadsItsOwnAccountOnEverySupportedChain() = runBlocking {
        openVault()
        val first = storePairing()
        val second = storePairing(PairFixtures.otherSeed)
        val chains = supportedChains()

        for (chain in chains) {
            for ((wallet, address) in listOf(first to STORED_ADDRESS, second to OTHER_STORED_ADDRESS)) {
                val send = sendOn(chain, wallet.id, address)
                val ready = assertIs<SendLoad.Ready>(loadSend(app, session, send.walletId, send.account, send.mode), chain.name).context
                assertEquals(wallet.id, ready.wallet.id, chain.name)
                assertEquals(address, ready.from, chain.name)
            }
        }
    }

    /**
     * The control for the cases above: the stored record loads for its own account on each chain the route supports, so a send can load at all. The
     * send names the chain through its account, and the side it is read on is the side that chain is on.
     */
    @Test
    fun theStoredPairingLoadsForTheAccountItNamesOnEverySupportedChain() = runBlocking {
        openVault()
        val stored = storePairing()
        val chains = supportedChains()
        assertTrue(chains.isNotEmpty(), "The route supports no EVM chain.")

        for (chain in chains) {
            val send = sendOn(chain, stored.id, STORED_ADDRESS)
            val ready = assertIs<SendLoad.Ready>(loadSend(app, session, send.walletId, send.account, send.mode), chain.name).context
            assertEquals(stored.id, ready.wallet.id, chain.name)
            assertEquals(STORED_ADDRESS, ready.from, chain.name)
        }
    }

    /** What a send names: a wallet, an account on a chain, and the side that chain is on. */
    private class Send(val walletId: String, val account: AccountId, val mode: NetworkMode)

    private fun sendOn(chain: EvmChain, walletId: String, address: String): Send =
        Send(walletId, AccountId.of(Networks.evm(chain.chainId), address), NetworkMode.entries.single { it.holds(chain) })

    private fun assertNoSend(send: Send) {
        assertIs<SendLoad.Missing>(loadSend(app, session, send.walletId, send.account, send.mode))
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

    /** The EVM chains the route supports: the chains of the settings that are on, each of which a send can name. */
    private fun supportedChains(): List<EvmChain> {
        val settings = EvmSettingsStore.read(session)
        return EvmCatalog.chains(app.registry, settings).filter { it.chainId in settings.enabled }
    }

    /** What the vault holds: its write count, its wallet folders and the pairings they read as. A send must leave all of it as it was. */
    private fun stateOfVault(): Triple<Long, List<String>, List<String>> = Triple(
        session.writeCount,
        session.listWallets(),
        PairedWallets.list(session).map { "${it.id} ${it.name} ${it.evmAddresses}" },
    )

    /** Stores the wallet of [seed] with its one Ethereum account, as Lensly pairs it, and returns the wallet the vault holds. */
    private fun storePairing(seed: ByteArray = PairFixtures.seed): PairedWallet {
        val pairing = roundTrip(PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main", seed = seed)), seed = seed))
        val id = PairedWallets.save(session, pairing, nowMs = 100L).id
        return PairedWallets.list(session).single { it.id == id }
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
        /** The Ethereum account numbers a send may name: the stored account 0 and the accounts that are not stored. */
        const val ACCOUNT_RANGE = 20
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val STORED_ADDRESS: String = PairFixtures.address(PairFixtures.seed, 0)
        /** The address of account 0 of the second stored pairing, which is of [PairFixtures.otherSeed]. */
        val OTHER_STORED_ADDRESS: String = PairFixtures.address(PairFixtures.otherSeed, 0)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
