package app.lensly.core.btc

import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxHash
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.psbt.TaprootBip32DerivationPath
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import org.junit.Test

class BtcAccountSelectionTest {
    private val seed = BitcoinVectors.seed()
    private val mainnet = BtcNetwork.MAINNET
    private val testnet4 = BtcNetwork.TESTNET4
    private val hardened = 0x80000000L

    private fun account(network: BtcNetwork, index: Int) = BtcAccount.fromSeed(seed, network, ScriptType.NATIVE_SEGWIT, index)

    /** A request that spends one output of each of [from], paying the first of them. */
    private fun spending(vararg from: BtcAccount): Psbt {
        val spends = from.mapIndexed { i, account ->
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L, salt = i + 1), account, 0, 0)
        }
        return BtcFixtures.psbt(spends, BtcFixtures.paying(from.first(), paid = 30_000L, change = 60_000L))
    }

    @Test
    fun theAccountTheInputsNameIsChosen() {
        val accounts = listOf(account(mainnet, 0), account(mainnet, 1))
        assertEquals(1, BtcAccountSelection.select(accounts, spending(accounts[1])).accountIndex)
    }

    @Test
    fun inputsOfTwoAccountsOfTheWalletAreRefused() {
        val accounts = listOf(account(mainnet, 0), account(mainnet, 1))
        val refused = assertFailsWith<BtcRefusedException> { BtcAccountSelection.select(accounts, spending(accounts[0], accounts[1])) }
        assertEquals(BtcRefusal.SeveralAccounts, refused.refusal)
    }

    @Test
    fun inputsOnANetworkTheWalletHoldsNoAccountOnAreANetworkMismatch() {
        val accounts = listOf(account(mainnet, 0))
        val refused = assertFailsWith<BtcRefusedException> { BtcAccountSelection.select(accounts, spending(account(testnet4, 0))) }
        assertEquals(BtcRefusal.NetworkMismatch, refused.refusal)
    }

    @Test
    fun inputsOfAnAccountTheWalletDoesNotHoldAreNoStoredAccount() {
        val accounts = listOf(account(mainnet, 0))
        val refused = assertFailsWith<BtcRefusedException> { BtcAccountSelection.select(accounts, spending(account(mainnet, 3))) }
        assertEquals(BtcRefusal.NoStoredAccount, refused.refusal)
    }

    @Test
    fun aWalletWithNoAccountsRefusesEveryRequest() {
        val refused = assertFailsWith<BtcRefusedException> { BtcAccountSelection.select(emptyList(), spending(account(mainnet, 0))) }
        assertEquals(BtcRefusal.NoStoredAccount, refused.refusal)
    }

    @Test
    fun pathRequestClaimsWritesSevenWordsPerClaim() {
        val key = account(mainnet, 0).publicKey(0, 0)
        val output = TxOut(Satoshi(1_000L), ByteVector.empty)
        val ecdsaOutPoint = OutPoint(TxHash(ByteVector32(ByteArray(32) { 1 })), 0L)
        val taprootOutPoint = OutPoint(TxHash(ByteVector32(ByteArray(32) { 2 })), 0L)
        val tx = Transaction(
            version = 2,
            txIn = listOf(TxIn(ecdsaOutPoint, ByteVector.empty, 0xFFFFFFFDL), TxIn(taprootOutPoint, ByteVector.empty, 0xFFFFFFFDL)),
            txOut = listOf(output),
            lockTime = 0L,
        )
        val ecdsaPath = KeyPath(listOf(hardened + 84L, hardened, hardened, 1L, 7L))
        val taprootPath = KeyPath(listOf(hardened + 86L, hardened, hardened))
        val withEcdsa = checkNotNull(
            Psbt(tx).updateWitnessInput(ecdsaOutPoint, output, derivationPaths = mapOf(key to KeyPathWithMaster(0xF00DF00DL, ecdsaPath))).right,
        )
        val psbt = checkNotNull(
            withEcdsa.updateWitnessInput(
                taprootOutPoint,
                output,
                taprootInternalKey = key.xOnly(),
                taprootDerivationPaths = mapOf(key.xOnly() to TaprootBip32DerivationPath(emptyList(), 1L, taprootPath)),
            ).right,
        )
        assertContentEquals(
            intArrayOf(
                0xF00DF00DL.toInt(), 5, (hardened + 84L).toInt(), hardened.toInt(), hardened.toInt(), 1, 7,
                1, 3, (hardened + 86L).toInt(), hardened.toInt(), hardened.toInt(), 0, 0,
            ),
            pathRequestClaims(psbt),
        )
    }

    @Test
    fun pathRequestAccountsWritesEachPathInOrder() {
        val accounts = listOf(account(mainnet, 0), account(mainnet, 1))
        assertContentEquals(
            intArrayOf(
                (hardened + 84L).toInt(), hardened.toInt(), hardened.toInt(),
                (hardened + 84L).toInt(), hardened.toInt(), (hardened + 1L).toInt(),
            ),
            pathRequestAccounts(accounts),
        )
    }
}
