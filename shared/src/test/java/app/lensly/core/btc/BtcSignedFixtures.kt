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
import app.lensly.app.bitcoinNetworkName
import app.lensly.core.wallet.WalletKeyAccess
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The fixtures of the Bitcoin signed-bytes tests, on testnet4 and on mainnet: eight single-input PSBTs, one per Script Type with and without its
 * previous transaction, a request with two owned inputs and a foreign input, two requests that differ only in locktime (a block height and a
 * date), a testnet4 request that pays a P2WSH output, and a mainnet request that pays one output of each address type. [signedRequest] signs
 * one with a signer whose keys record each digest.
 * The signed-bytes tests of [BtcSignedBytesFromReviewTest] and [BtcSignedBytesFromRowTextTest] share these fixtures.
 */
internal object BtcSignedFixtures {
    val seed: ByteArray = BitcoinVectors.seed()
    val testnet4: BtcNetwork = BtcNetwork.TESTNET4

    /** A public BIP test vector: an address, and the scriptPubKey it pays (BIP-13, BIP-173 and BIP-350). */
    class BipVector(val address: String, val script: ByteArray)

    /** The testnet4 P2WSH address of BIP-173, which pays the 32-byte witness program of the mainnet one. */
    val testnetP2wsh = BipVector(
        "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7",
        BitcoinVectors.hexBytes("00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262"),
    )

    /** One mainnet vector per address type, in output order: P2PKH, P2SH, P2WPKH, P2WSH and P2TR. */
    val mainnetVectors: List<BipVector> = listOf(
        BipVector("1BgGZ9tcN4rm9KBzDn7KprQz87SZ26SAMH", BitcoinVectors.hexBytes("76a914751e76e8199196d454941c45d1b3a323f1433bd688ac")),
        BipVector("3EktnHQD7RiAE6uzMj2ZifT9YgRrkSgzQX", BitcoinVectors.hexBytes("a9148f55563b9a19f321c211e9b9f38cdf686ea0784587")),
        BipVector("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", BitcoinVectors.hexBytes("0014751e76e8199196d454941c45d1b3a323f1433bd6")),
        BipVector(
            "bc1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qccfmv3",
            BitcoinVectors.hexBytes("00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262"),
        ),
        BipVector(
            "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
            BitcoinVectors.hexBytes("512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798"),
        ),
    )

    /** The chain a review of [network] shows, as the manifest names it. */
    fun chainOf(network: BtcNetwork) = manifestOf(network).chainId

    /** The network label a review of [network] shows: the name the screens show, from bitcoinNetworkName (#2160). */
    fun labelOf(network: BtcNetwork): NetworkLabel =
        NetworkLabel(name = bitcoinNetworkName(network), testnet = network == BtcNetwork.TESTNET4, detail = null)

    private fun manifestOf(network: BtcNetwork) = bitcoinManifest.networks.single { it.testnet == (network == BtcNetwork.TESTNET4) }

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
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val p2wsh = BtcFixtures.psbt(
            listOf(spend),
            listOf(
                TxOut(Satoshi(30_000L), ByteVector(testnetP2wsh.script)),
                TxOut(Satoshi(60_000L), ByteVector(account.scriptPubKey(1, 0))),
            ),
        )
        add(SignedFixture("NATIVE_SEGWIT P2WSH output", p2wsh, account, InputVerificationPolicy.STRICT))
        // One output of each address type on mainnet, then the change back to the mainnet account.
        val mainnet = BtcAccount.fromSeed(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
        val mainnetSpend = BtcFixtures.Spend(BtcFixtures.funding(mainnet, 0, 0, 100_000L), mainnet, 0, 0)
        val mainnetOutputs = mainnetVectors.map { TxOut(Satoshi(6_000L), ByteVector(it.script)) } +
            TxOut(Satoshi(60_000L), ByteVector(mainnet.scriptPubKey(1, 0)))
        val mainnetPsbt = BtcFixtures.psbt(listOf(mainnetSpend), mainnetOutputs)
        add(SignedFixture("NATIVE_SEGWIT mainnet outputs of every address type", mainnetPsbt, mainnet, InputVerificationPolicy.STRICT))
        // A cancel (#2807): two coins of the account back to its own change in one output, which the review shows as a cancel.
        val cancelSpends = listOf(
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L, salt = 4), account, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(account, 1, 1, 50_000L, salt = 5), account, 1, 1),
        )
        val cancel = BtcFixtures.psbt(cancelSpends, listOf(TxOut(Satoshi(146_000L), ByteVector(account.scriptPubKey(1, 0)))))
        add(SignedFixture("NATIVE_SEGWIT cancel: one output, the account's own change", cancel, account, InputVerificationPolicy.STRICT))
    }

    /** The parsed request, its review, and the digest each owned input's signature was made over, in signing order. */
    fun signedRequest(fixture: SignedFixture): Triple<Psbt, BtcReview, List<ByteArray>> {
        val parsed = BtcPsbt.parse(Psbt.write(fixture.psbt).toByteArray())
        val account = fixture.account
        val keys = RecordingKeys(WalletKeyAccess(seed))
        val signer = BtcSigner(account.network, account.scriptType, account.accountIndex, account.masterFingerprint, keys, fixture.policy)
        val review = signer.sign(parsed, BtcParsedScripts.of(parsed), keys, unverifiedAmountsConfirmed = true).review
        return Triple(parsed, review, keys.digests)
    }

    fun reviewOf(btc: BtcReview, fixture: SignedFixture): Review = btc.toReview(
        chain = chainOf(fixture.account.network),
        network = labelOf(fixture.account.network),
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
