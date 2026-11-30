package app.lensly.core.btc

import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.toReview
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.lensly.core.wallet.WalletKeyAccess
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The fixtures of the Bitcoin signed-bytes tests, on testnet4: eight single-input PSBTs, one per Script Type with and without its previous
 * transaction, a request with two owned inputs and a foreign input, and two requests that differ only in locktime (a block height and a
 * date). [signedRequest] signs one with a signer whose keys record each digest.
 * The signed-bytes tests of [BtcSignedBytesFromReviewTest] and [BtcSignedBytesFromRowTextTest] share these fixtures.
 */
internal object BtcSignedFixtures {
    val seed: ByteArray = BitcoinVectors.seed()
    val testnet4: BtcNetwork = BtcNetwork.TESTNET4
    val chain = bitcoinManifest.networks.single { it.testnet }.chainId
    val network = NetworkLabel(name = "Bitcoin Testnet4", testnet = true, detail = null)

    fun fixtures(): List<SignedFixture> = buildList<SignedFixture> {
        for (type in ScriptType.entries) {
            val account = BtcAccount.fromSeed(seed, testnet4, type)
            for (withPrevious in listOf(true, false)) {
                // A legacy input always carries its previous transaction, so it has no witness-only variant.
                if (type == ScriptType.LEGACY && !withPrevious) continue
                val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
                val psbt = BtcFixtures.psbt(
                    listOf(spend),
                    BtcFixtures.paying(account, paid = 30_000L, change = 60_000L),
                    withPreviousTransaction = withPrevious,
                )
                // A witness UTXO alone verifies nothing, so only the weaker input policy reviews it.
                val policy = if (withPrevious) InputVerificationPolicy.STRICT else InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING
                add(SignedFixture("${type.name} previousTransaction=$withPrevious", psbt, account, policy))
            }
        }
        val account = BtcAccount.fromSeed(seed, testnet4, ScriptType.NATIVE_SEGWIT)
        val foreign = BtcAccount.fromSeed(ByteArray(16) { 9 }, testnet4, ScriptType.NATIVE_SEGWIT)
        val spends = listOf(
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 40_000L, salt = 1), account, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(foreign, 0, 0, 30_000L, salt = 2), foreign, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(account, 1, 2, 70_000L, salt = 3), account, 1, 2),
        )
        val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(account, paid = 100_000L, change = 35_000L))
        add(SignedFixture("NATIVE_SEGWIT two owned inputs and a foreign input", psbt, account, InputVerificationPolicy.STRICT))
        // The Locktime row reads a locktime below the threshold as a block height and from it up as a date: both readings are rebuilt.
        for (lockTime in listOf(499_999_999L, 500_000_000L)) {
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(
                listOf(spend),
                BtcFixtures.paying(account, paid = 30_000L, change = 60_000L),
                lockTime = lockTime,
            )
            add(SignedFixture("NATIVE_SEGWIT locktime $lockTime", psbt, account, InputVerificationPolicy.STRICT))
        }
    }

    /** The parsed request, its review, and the digest each owned input's signature was made over, in signing order. */
    fun signedRequest(fixture: SignedFixture): Triple<Psbt, BtcReview, List<ByteArray>> {
        val parsed = BtcPsbt.parse(Psbt.write(fixture.psbt).toByteArray())
        val account = fixture.account
        val keys = RecordingKeys(WalletKeyAccess(seed))
        val signer = BtcSigner(account.network, account.scriptType, account.accountIndex, account.masterFingerprint, keys, fixture.policy)
        val review = signer.sign(parsed, BtcParsedScripts.of(parsed), unverifiedAmountsConfirmed = true).review
        return Triple(parsed, review, keys.digests)
    }

    fun reviewOf(btc: BtcReview, fixture: SignedFixture): Review = btc.toReview(
        chain = chain,
        network = network,
        scriptType = fixture.account.scriptType.name,
        from = fixture.account.receiveAddress(0),
    )
}

/** A PSBT, the account whose keys sign its owned inputs, and the input policy the request is reviewed under. */
internal class SignedFixture(val name: String, val psbt: Psbt, val account: BtcAccount, val policy: InputVerificationPolicy)

/** A key access that records each digest the signer passes to a signature, in signing order. */
internal class RecordingKeys(private val inner: KeyAccess) : KeyAccess by inner {
    val digests = mutableListOf<ByteArray>()

    override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature {
        digests += digest32
        return inner.signEcdsaSecp256k1(path, digest32)
    }

    override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray {
        digests += digest32
        return inner.signSchnorrBip340(path, digest32, tweak)
    }
}
