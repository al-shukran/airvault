package app.lensly.app

import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcAccountSelection
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.btc.pathRequestAccounts
import app.lensly.core.btc.pathRequestClaims
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.PrivateKey
import fr.acinq.bitcoin.PublicKey
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxHash
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.psbt.TaprootBip32DerivationPath
import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertTrue

/**
 * The island's Bitcoin request verdict ([RequestAcceptance.decideForPaths]) against the rules it replaced: the wallet named by some
 * input (the deleted `namesWallet`), the one account the selection picks, and the address paths of [app.airvault.core.islands.Islands]
 * POST-8, which are BtcSigner.claimedPath's path rule. Each seed builds a PSBT with 1 to 3 inputs and 0 to 3 claims per input, ECDSA or taproot.
 */
class BitcoinRequestFactsDifferentialTest {
    private data class Claim(val fingerprint: Long, val path: KeyPath, val key: PublicKey, val taproot: Boolean)

    private val seedBytes = ByteArray(32) { it.toByte() }

    /** One account of every network, Script Type and index in {0, 1}, all of one wallet (one seed). */
    private val pool: List<BtcAccount> = BtcNetwork.entries.flatMap { network ->
        ScriptType.entries.flatMap { scriptType ->
            (0..1).map { index -> BtcAccount.fromSeed(seedBytes, network, scriptType, index) }
        }
    }

    /** Six distinct keys for the claims. */
    private val keys: List<PublicKey> = (0 until 6).map { k -> PrivateKey(ByteArray(32) { (k + 1).toByte() }).publicKey() }

    @Test
    fun theIslandDecidesWhatTheSelectionAndTheSignerDecidedForEverySeed() {
        val bitCounts = IntArray(3)
        var accepted = 0
        for (seed in 0 until SEEDS) {
            val random = Random(seed)
            val storedIndices = pool.indices.shuffled(random).take(1 + random.nextInt(4))
            val stored = storedIndices.map { pool[it] }
            val others = pool.indices.filter { it !in storedIndices }.map { pool[it] }
            val fingerprint = stored.first().masterFingerprint
            val fingerprints = listOf(fingerprint, fingerprint xor 1L, 0L, 0xFFFFFFFFL)
            val inputs = List(1 + random.nextInt(3)) {
                keys.shuffled(random).take(random.nextInt(4)).map { key ->
                    Claim(fingerprints.random(random), randomPath(random, stored, others), key, random.nextBoolean())
                }
            }
            val psbt = psbtOf(inputs)

            val claims = psbt.inputs.flatMap { input ->
                input.derivationPaths.values.map { it.masterKeyFingerprint to it.keyPath } +
                    input.taprootDerivationPaths.values.map { it.masterKeyFingerprint to it.keyPath }
            }
            val wallet = claims.any { (claimed, _) -> claimed == fingerprint }
            val chosen = runCatching { BtcAccountSelection.select(stored, psbt) }.getOrNull()
            val matches = chosen == null || claims.filter { (claimed, _) -> claimed == fingerprint }.all { (_, path) ->
                path.path.size == 5 && path.path.take(3) == chosen.path.path && path.path[3] in 0L..1L && path.path[4] < HARDENED
            }
            val expected = (if (wallet) 0 else Islands.DIFFERENT_WALLET) or
                (if (chosen != null) 0 else Islands.UNKNOWN_ACCOUNT) or
                (if (matches) 0 else Islands.ADDRESS_MISMATCH)

            val actual = when (
                val verdict = RequestAcceptance.decideForPaths(fingerprint.toInt(), pathRequestAccounts(stored), pathRequestClaims(psbt))
            ) {
                is Verdict.Accepted -> 0
                is Verdict.Refused -> verdict.reasons
            }
            assertTrue(actual == expected, "seed $seed: the island gave $actual, the rules give $expected")

            if (expected == 0) accepted++
            if ((expected and Islands.DIFFERENT_WALLET) != 0) bitCounts[0]++
            if ((expected and Islands.UNKNOWN_ACCOUNT) != 0) bitCounts[1]++
            if ((expected and Islands.ADDRESS_MISMATCH) != 0) bitCounts[2]++
        }
        assertTrue(bitCounts.all { it > 0 } && accepted > 0, "the generator reaches every case: $accepted accepted, $bitCounts refused per bit")
    }

    /** A path of a stored or another account of the pool: its account path with a branch and an index, or a prefix of one. */
    private fun randomPath(random: Random, stored: List<BtcAccount>, others: List<BtcAccount>): KeyPath {
        val account = (if (others.isNotEmpty() && random.nextBoolean()) others else stored).random(random)
        val base = account.path.path
        val branch = random.nextInt(3).toLong()
        val index = listOf(0L, 7L, HARDENED).random(random)
        val steps = when (random.nextInt(7)) {
            0, 1 -> base + listOf(branch, index)
            2 -> base + branch
            3 -> base
            4 -> base.take(2)
            5 -> base + listOf(branch, index, 0L)
            else -> emptyList()
        }
        return KeyPath(steps)
    }

    /** A PSBT with one input per list of claims: each ECDSA claim in the input's derivations, each taproot claim in its taproot ones. */
    private fun psbtOf(inputs: List<List<Claim>>): Psbt {
        val output = TxOut(Satoshi(1_000L), ByteVector.empty)
        val outPoints = inputs.indices.map { i -> OutPoint(TxHash(ByteVector32(ByteArray(32) { (i + 1).toByte() })), 0L) }
        val tx = Transaction(
            version = 2,
            txIn = outPoints.map { TxIn(it, ByteVector.empty, 0xFFFFFFFDL) },
            txOut = listOf(output),
            lockTime = 0L,
        )
        return inputs.indices.fold(Psbt(tx)) { psbt, i ->
            val claims = inputs[i]
            val derivationPaths = claims.filter { !it.taproot }.associate { it.key to KeyPathWithMaster(it.fingerprint, it.path) }
            val taprootPaths = claims.filter { it.taproot }.associate {
                it.key.xOnly() to TaprootBip32DerivationPath(emptyList(), it.fingerprint, it.path)
            }
            checkNotNull(
                psbt.updateWitnessInput(outPoints[i], output, derivationPaths = derivationPaths, taprootDerivationPaths = taprootPaths).right,
            )
        }
    }

    private companion object {
        const val SEEDS = 20_000
        const val HARDENED = 0x80000000L
    }
}
