package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.lensly.core.wallet.WalletKeyAccess
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.ScriptElt
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy

class BtcSignerRefusalTest {
    private val seed = BitcoinVectors.seed()
    private val testnet4 = BtcNetwork.TESTNET4
    private val native = BtcAccount.fromSeed(seed, testnet4, ScriptType.NATIVE_SEGWIT)

    @Test
    fun strictRefusesAnInputWithoutItsPreviousTransaction() {
        for (type in listOf(ScriptType.NATIVE_SEGWIT, ScriptType.TAPROOT, ScriptType.NESTED_SEGWIT)) {
            val account = BtcAccount.fromSeed(seed, testnet4, type)
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), outputs(account, 90_000L), withPreviousTransaction = false)
            assertRefusal(BtcRefusal.MissingPreviousTransaction(0)) { BtcFixtures.signerOf(account, seed).review(psbt) }
            assertRefusal(BtcRefusal.MissingPreviousTransaction(0)) { BtcFixtures.signerOf(account, seed).sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)) }
        }
    }

    @Test
    fun aPreviousTransactionForAnotherOutputIsRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val other = BtcFixtures.funding(native, 0, 0, 100_000L, salt = 9)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L)).copy(inputs = listOf(legacyInput(other)))
        assertRefusal(BtcRefusal.PreviousTransactionMismatch(0)) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun aWitnessUtxoThatDisagreesWithThePreviousTransactionIsRefused() {
        val funding = BtcFixtures.funding(native, 0, 0, 100_000L)
        val spend = BtcFixtures.Spend(funding, native, 0, 0)
        val lying = Input.WitnessInput.PartiallySignedWitnessInput(
            txOut = TxOut(Satoshi(100_001L), funding.txOut[0].publicKeyScript),
            nonWitnessUtxo = funding,
            sighashType = null,
            partialSigs = emptyMap(),
            derivationPaths = emptyMap(),
            redeemScript = null,
            witnessScript = null,
            ripemd160 = emptySet(),
            sha256 = emptySet(),
            hash160 = emptySet(),
            hash256 = emptySet(),
            taprootKeySignature = null,
            taprootDerivationPaths = emptyMap(),
            taprootInternalKey = null,
            unknown = emptyList(),
        )
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L)).copy(inputs = listOf(lying))
        assertRefusal(BtcRefusal.PreviousTransactionMismatch(0)) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun aPrevoutOfAnotherScriptTypeIsRefused() {
        val legacy = BtcAccount.fromSeed(seed, testnet4, ScriptType.LEGACY)
        val taproot = BtcAccount.fromSeed(seed, testnet4, ScriptType.TAPROOT)
        for (source in listOf(legacy, taproot)) {
            val spend = BtcFixtures.Spend(BtcFixtures.funding(source, 0, 0, 100_000L), source, 0, 0)
            val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
            assertRefusal(BtcRefusal.ScriptTypeNotUsed(0)) { BtcFixtures.signerOf(native, seed).review(psbt) }
        }
    }

    @Test
    fun companionOnlyRefusesARequestWithoutTheMarkerAndAcceptsOneWithIt() {
        val signer = BtcFixtures.signerOf(native, seed, sourcePolicy = SigningSourcePolicy.COMPANION_ONLY)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertRefusal(BtcRefusal.SourceExcluded) { signer.review(psbt) }
        assertRefusal(BtcRefusal.SourceExcluded) { signer.sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)) }
        assertEquals(
            "This request does not carry Lumio's mark. Lensly is set to sign only Bitcoin requests that carry it.",
            BtcRefusal.SourceExcluded.reason,
        )

        val marked = BtcPsbt.withCompanionMarker(psbt)
        assertEquals(10_000L, signer.review(marked).feeSats)
        assertTrue(signer.sign(marked, BtcParsedScripts.of(marked), WalletKeyAccess(seed)).psbt.inputs[0].partialSigs.isNotEmpty())
    }

    @Test
    fun anyOnlineSideIsAcceptedUnderTheDefaultSourcePolicy() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertEquals(10_000L, BtcFixtures.signerOf(native, seed).review(psbt).feeSats)
    }

    @Test
    fun sighashOtherThanAllIsRefusedForAnOwnedInput() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val none = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L), sighash = SigHash.SIGHASH_NONE)
        assertRefusal(BtcRefusal.SighashNotAll(0)) { BtcFixtures.signerOf(native, seed).sign(none, BtcParsedScripts.of(none), WalletKeyAccess(seed)) }
        val all = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L), sighash = SigHash.SIGHASH_ALL)
        assertTrue(BtcFixtures.signerOf(native, seed).sign(all, BtcParsedScripts.of(all), WalletKeyAccess(seed)).psbt.inputs[0].partialSigs.isNotEmpty())
    }

    @Test
    fun aDerivationThatDoesNotProduceTheSpentScriptIsRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0, claimedIndex = 1)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertRefusal(BtcRefusal.InconsistentOwnership(0)) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun aDerivationUnderAnotherAccountIsRefused() {
        val second = BtcAccount.fromSeed(seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(second, 0, 0, 100_000L), second, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertRefusal(BtcRefusal.InputOutsideAccount(0)) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun scriptsReadFromAnotherRequestAreRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        val other = BtcFixtures.psbt(listOf(spend), listOf(TxOut(Satoshi(90_000L), ByteVector(native.scriptPubKey(0, 6)))))
        val signer = BtcFixtures.signerOf(native, seed)
        assertFailsWith<IllegalArgumentException> { signer.review(psbt, BtcParsedScripts.of(other)) }
        assertFailsWith<IllegalArgumentException> { signer.sign(psbt, BtcParsedScripts.of(other), WalletKeyAccess(seed)) }
        // Scripts read from the same request are accepted.
        signer.review(psbt, BtcParsedScripts.of(psbt))
    }

    @Test
    fun outputsWorthMoreThanTheVerifiedInputsAreRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 200_000L))
        assertRefusal(BtcRefusal.OutputsExceedInputs) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun anOutpointSpentByTwoInputsIsRefusedBeforeItsAmountIsCountedTwice() {
        val funding = BtcFixtures.funding(native, 0, 0, 100_000L)
        val input = TxIn(OutPoint(funding.hash, 0L), ByteVector.empty, 0xFFFFFFFDL)
        val tx = Transaction(version = 2, txIn = listOf(input, input), txOut = outputs(native, 90_000L), lockTime = 0L)
        assertRefusal(BtcRefusal.DuplicateInput(1)) { BtcFixtures.signerOf(native, seed).review(Psbt(tx)) }
    }

    @Test
    fun anAmountBeyondTheSupplyIsRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 1L shl 62))
        assertRefusal(BtcRefusal.AmountOutOfRange) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun outputsThatAddUpPastTheSupplyAreRefusedWithoutWrapping() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        // Each output is within the supply, and their sum is not.
        val half = 1_500_000_000_000_000L
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, half) + outputs(native, half))
        assertRefusal(BtcRefusal.AmountOutOfRange) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun aNegativeAmountIsRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val negativeOutput = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L) + outputs(native, -1L))
        assertRefusal(BtcRefusal.AmountOutOfRange) { BtcFixtures.signerOf(native, seed).review(negativeOutput) }

        val spends = listOf(spend, BtcFixtures.Spend(BtcFixtures.funding(native, 0, 1, -1L, salt = 2), native, 0, 1))
        val negativeInput = BtcFixtures.psbt(spends, outputs(native, 90_000L))
        assertRefusal(BtcRefusal.AmountOutOfRange) { BtcFixtures.signerOf(native, seed).review(negativeInput) }
    }

    /** FS-658 P1.3: the fee is the input sum less the output sum, so an input sum past the supply is refused as an output sum is. */
    @Test
    fun inputsThatAddUpPastTheSupplyAreRefusedWithoutWrapping() {
        // Each input is within the supply, and their sum is not.
        val half = 1_500_000_000_000_000L
        val spends = listOf(
            BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, half), native, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(native, 0, 1, half, salt = 2), native, 0, 1),
        )
        val psbt = BtcFixtures.psbt(spends, outputs(native, 90_000L))
        assertRefusal(BtcRefusal.AmountOutOfRange) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun anInputBeyondTheSupplyIsRefused() {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, Long.MAX_VALUE), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertRefusal(BtcRefusal.AmountOutOfRange) { BtcFixtures.signerOf(native, seed).review(psbt) }
    }

    @Test
    fun aRequestWithNoOwnedInputIsNotSigned() {
        val foreign = BtcAccount.fromSeed(ByteArray(16) { 9 }, testnet4, ScriptType.NATIVE_SEGWIT)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(foreign, 0, 0, 100_000L), foreign, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertRefusal(BtcRefusal.NothingToSign) { BtcFixtures.signerOf(native, seed).sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)) }
    }

    @Test
    fun warningPolicyNeedsConfirmationBeforeSigningUnverifiedSegwitAmounts() {
        val signer = BtcFixtures.signerOf(native, seed, inputPolicy = InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING)
        val funding = BtcFixtures.funding(native, 0, 0, 100_000L)
        val spend = BtcFixtures.Spend(funding, native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L), withPreviousTransaction = false)

        val review = signer.review(psbt)
        assertFalse(review.inputs[0].amountVerified)
        assertEquals(100_000L, review.inputs[0].amountSats)
        assertNull(review.feeSats, "a fee is never taken from unverified amounts")
        assertTrue(review.requiresConfirmation)
        assertRefusal(BtcRefusal.ConfirmationRequired) { signer.sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)) }

        val signed = signer.sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed), unverifiedAmountsConfirmed = true).psbt
        val tx = BtcFixtures.finalize(signed, listOf(spend))
        assertTrue(BtcFixtures.verifies(tx, listOf(funding.txOut[0])))
    }

    @Test
    fun relaxedPolicyAcceptsWitnessOnlySegwitWithoutConfirmation() {
        val signer = BtcFixtures.signerOf(native, seed, inputPolicy = InputVerificationPolicy.LEGACY_STRICT_SEGWIT_RELAXED)
        val funding = BtcFixtures.funding(native, 0, 0, 100_000L)
        val spend = BtcFixtures.Spend(funding, native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L), withPreviousTransaction = false)

        val review = signer.review(psbt)
        assertFalse(review.inputs[0].amountVerified, "the amount is still shown as unverified")
        assertFalse(review.requiresConfirmation)
        assertNull(review.feeSats)
        val tx = BtcFixtures.finalize(signer.sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)).psbt, listOf(spend))
        assertTrue(BtcFixtures.verifies(tx, listOf(funding.txOut[0])))
    }

    @Test
    fun witnessOnlyLegacyInputIsRefusedUnderEveryWeakerPolicy() {
        val legacy = BtcAccount.fromSeed(seed, testnet4, ScriptType.LEGACY)
        val funding = BtcFixtures.funding(legacy, 0, 0, 100_000L)
        val spend = BtcFixtures.Spend(funding, legacy, 0, 0)
        val legacyOutputs = listOf(TxOut(Satoshi(90_000L), ByteVector(legacy.scriptPubKey(0, 5))))
        val witnessOnly = BtcFixtures.psbt(listOf(spend), legacyOutputs).copy(
            inputs = listOf(
                Input.WitnessInput.PartiallySignedWitnessInput(
                    txOut = funding.txOut[0],
                    nonWitnessUtxo = null,
                    sighashType = null,
                    partialSigs = emptyMap(),
                    derivationPaths = emptyMap(),
                    redeemScript = null,
                    witnessScript = null,
                    ripemd160 = emptySet(),
                    sha256 = emptySet(),
                    hash160 = emptySet(),
                    hash256 = emptySet(),
                    taprootKeySignature = null,
                    taprootDerivationPaths = emptyMap(),
                    taprootInternalKey = null,
                    unknown = emptyList(),
                ),
            ),
        )
        for (policy in listOf(InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING, InputVerificationPolicy.LEGACY_STRICT_SEGWIT_RELAXED)) {
            assertRefusal(BtcRefusal.MissingPreviousTransaction(0)) { BtcFixtures.signerOf(legacy, seed, inputPolicy = policy).review(witnessOnly) }
        }
    }

    @Test
    fun theTwoPoliciesAreIndependentOfEachOther() {
        // A companion-only signer under the relaxed input policy still refuses a request without the marker.
        val signer = BtcFixtures.signerOf(
            native,
            seed,
            inputPolicy = InputVerificationPolicy.LEGACY_STRICT_SEGWIT_RELAXED,
            sourcePolicy = SigningSourcePolicy.COMPANION_ONLY,
        )
        val spend = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(native, 90_000L))
        assertRefusal(BtcRefusal.SourceExcluded) { signer.review(psbt) }
        assertFalse(assertFailsWith<BtcRefusedException> { signer.review(psbt) }.refusal.reason.isBlank())
    }

    @Test
    fun aNonWitnessInputThatSpendsASegwitOutputIsRefusedForEverySegwitScriptType() {
        val nested = BtcAccount.fromSeed(seed, testnet4, ScriptType.NESTED_SEGWIT)
        val taproot = BtcAccount.fromSeed(seed, testnet4, ScriptType.TAPROOT)
        for (account in listOf(native, nested, taproot)) {
            val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
            val psbt = BtcFixtures.previousTransactionOnly(spend, outputs(account, 90_000L))
            assertRefusal(BtcRefusal.SegwitWithoutWitness(0)) { BtcFixtures.signerOf(account, seed).review(psbt) }
            assertRefusal(BtcRefusal.SegwitWithoutWitness(0)) { BtcFixtures.signerOf(account, seed).sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)) }
        }
    }

    @Test
    fun aNestedNonWitnessInputWithoutItsRedeemScriptIsRefusedBeforeAnySignature() {
        // Without a redeem script the P2SH output is not a nested P2WPKH, so the input is not of the account's script type.
        val nested = BtcAccount.fromSeed(seed, testnet4, ScriptType.NESTED_SEGWIT)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(nested, 0, 0, 100_000L), nested, 0, 0)
        val withRedeem = BtcFixtures.previousTransactionOnly(spend, outputs(nested, 90_000L))
        val input = withRedeem.inputs[0] as Input.NonWitnessInput.PartiallySignedNonWitnessInput
        val psbt = withRedeem.copy(inputs = listOf(input.copy(redeemScript = null)))
        assertRefusal(BtcRefusal.ScriptTypeNotUsed(0)) { BtcFixtures.signerOf(nested, seed).review(psbt) }
        assertRefusal(BtcRefusal.ScriptTypeNotUsed(0)) { BtcFixtures.signerOf(nested, seed).sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)) }
    }

    @Test
    fun aNonWitnessInputThatSpendsALegacyOutputIsStillSigned() {
        val legacy = BtcAccount.fromSeed(seed, testnet4, ScriptType.LEGACY)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(legacy, 0, 0, 100_000L), legacy, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs(legacy, 90_000L))
        assertTrue(BtcFixtures.signerOf(legacy, seed).sign(psbt, BtcParsedScripts.of(psbt), WalletKeyAccess(seed)).psbt.inputs[0].partialSigs.isNotEmpty())
    }

    /**
     * A PSBT whose only input gives the previous transaction of [spend] and nothing else, claimed by the key of [spend]. A nested output
     * takes [redeemScript], the P2WPKH script of its key. This is the non-witness form the refusal guards.
     */
    private fun outputs(account: BtcAccount, paid: Long): List<TxOut> = listOf(
        TxOut(Satoshi(paid), ByteVector(account.scriptPubKey(0, 5))),
    )

    /** An input that carries [previous] as its non_witness_utxo and nothing else. */
    private fun legacyInput(previous: Transaction): Input = Input.NonWitnessInput.PartiallySignedNonWitnessInput(
        inputTx = previous,
        outputIndex = 0,
        sighashType = null,
        partialSigs = emptyMap(),
        derivationPaths = emptyMap(),
        redeemScript = null,
        ripemd160 = emptySet(),
        sha256 = emptySet(),
        hash160 = emptySet(),
        hash256 = emptySet(),
        unknown = emptyList(),
    )

    private fun assertRefusal(expected: BtcRefusal, block: () -> Unit) {
        val refusal = assertFailsWith<BtcRefusedException> { block() }.refusal
        assertEquals(expected, refusal)
    }
}
