package app.lumio

import app.airvault.core.model.AccountId
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.btc.networkId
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
 * The route lookup of a Bitcoin send, [bitcoinSendAccount]. A send reads its wallet and its account from the stored pair record, and loads nothing when
 * that record does not hold the account the send names: no record at all, a record for another wallet or account, or a record the owner removed. Each
 * refusal is generated over [CASES] seeds, and the stored record loads for its own account on its own network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class SendLoadBitcoinPairingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KDF) }
    private lateinit var session: VaultSession

    /** The eight Accounts of the stored wallet, and the eight of another wallet. */
    private val seedAccounts by lazy { PairFixtures.allAccounts(PairFixtures.seed) }
    private val otherWalletAccounts by lazy { PairFixtures.allAccounts(PairFixtures.otherSeed) }

    /** The Account the stored wallet holds: mainnet, Native SegWit. The other seven Accounts of the wallet are the ones its pairing lacks. */
    private val storedAccount by lazy { PairFixtures.account(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT) }
    private val lackedAccounts by lazy { seedAccounts.filterNot { it.receiveAddress(0) == storedAccount.receiveAddress(0) } }

    @Test
    fun aSendWithNoPairingStoredLoadsNoSend() = runBlocking {
        openVault()
        val before = stateOfVault()

        forEachSeed { random ->
            assertNoSend(sendOn("wallet-${random.nextInt()}", seedAccounts[random.nextInt(seedAccounts.size)]))
        }

        assertEquals(before, stateOfVault())
    }

    @Test
    fun aSendNamingAnotherWalletOrAnotherAccountLoadsNoSend() = runBlocking {
        openVault()
        val stored = storePairing()
        val before = stateOfVault()

        forEachSeed { random ->
            val send = when (random.nextInt(3)) {
                // Another wallet, which the vault does not hold, names the stored account.
                0 -> sendOn("wallet-${random.nextInt()}", storedAccount)
                // The stored wallet names a key of another wallet.
                1 -> sendOn(stored.id, otherWalletAccounts[random.nextInt(otherWalletAccounts.size)])
                // The stored wallet names an account that its pairing does not hold.
                else -> sendOn(stored.id, lackedAccounts[random.nextInt(lackedAccounts.size)])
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
        val before = stateOfVault()

        forEachSeed { random ->
            val account = if (random.nextBoolean()) storedAccount else seedAccounts[random.nextInt(seedAccounts.size)]
            assertNoSend(sendOn(stored.id, account))
        }

        assertEquals(before, stateOfVault())
    }

    /**
     * The control for the cases above: the stored record loads for its own account on its own network, so a send can load at all. The send names the
     * network through its account, and the side it is read on is the side that network is on.
     */
    @Test
    fun theStoredPairingLoadsForTheAccountItNamesOnItsNetwork() = runBlocking {
        openVault()
        val stored = storePairing()

        val send = sendOn(stored.id, storedAccount)
        val loaded = assertNotNull(bitcoinSendAccount(session, send.walletId, send.account, send.mode))
        assertEquals(stored.id, loaded.walletId)
        assertEquals(storedAccount.receiveAddress(0), loaded.account.receiveAddress(0))
    }

    /** What a send names: a wallet, an account on a network, and the side that network is on. */
    private class Send(val walletId: String, val account: AccountId, val mode: NetworkMode)

    private fun sendOn(walletId: String, account: BtcWatchOnlyAccount): Send = Send(
        walletId,
        AccountId.of(account.network.networkId().chain, account.receiveAddress(0)),
        NetworkMode.entries.single { it.holds(account.network) },
    )

    private fun assertNoSend(send: Send) {
        assertNull(bitcoinSendAccount(session, send.walletId, send.account, send.mode), "${send.walletId} ${send.account.address}")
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
        PairedWallets.list(session).map { "${it.id} ${it.name} ${it.bitcoin.map { account -> account.receiveAddress(0) }}" },
    )

    /** Stores the wallet of [PairFixtures.seed] with its one Bitcoin account, as Lensly pairs it, and returns the wallet the vault holds. */
    private fun storePairing(): PairedWallet {
        PairedWallets.save(session, roundTrip(PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(storedAccount, "Main")))), nowMs = 100L)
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
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
