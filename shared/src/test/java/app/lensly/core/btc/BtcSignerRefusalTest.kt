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
import app.airvault.core.model.Curve
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey

/** The refusal of scripts that are not the request's own (BtcParsedScripts.kt, internal to the signer module). */
private const val NOT_THIS_REQUEST = "The scripts read before the keys were opened are not this request's."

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
     * Each refusal that the request gives alone runs before the signer reads or derives any key, so a request it refuses for such a reason reads
     * no key (Refs #2955). Every case but the first two has an input of this Account before the refused part, so a signer that checks inputs in
     * order would read that input's key first. A key that the review needs (the owner check of an input and the own Change Output) is read only
     * after every such refusal.
     */
    @Test
    fun aRefusalThatNeedsNoKeyReadsNoKey() {
        val owned = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 0, 100_000L), native, 0, 0)
        val second = BtcFixtures.Spend(BtcFixtures.funding(native, 0, 1, 50_000L, salt = 2), native, 0, 1)
        val pays = outputs(native, 90_000L)
        val two = BtcFixtures.psbt(listOf(owned, second), pays)
        val otherOutputs = BtcFixtures.psbt(listOf(owned), listOf(TxOut(Satoshi(90_000L), ByteVector(native.scriptPubKey(0, 6)))))
        val legacy = BtcAccount.fromSeed(seed, testnet4, ScriptType.LEGACY)
        val taproot = BtcAccount.fromSeed(seed, testnet4, ScriptType.TAPROOT)
        val otherAccount = BtcAccount.fromSeed(seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1)
        val foreign = BtcAccount.fromSeed(ByteArray(16) { 9 }, testnet4, ScriptType.NATIVE_SEGWIT)
        val twoClaims = (two.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput).let {
            val third = BtcFixtures.psbt(listOf(BtcFixtures.Spend(BtcFixtures.funding(native, 0, 2, 1L, salt = 3), native, 0, 2)), pays)
            it.copy(derivationPaths = it.derivationPaths + third.inputs[0].derivationPaths)
        }
        val unsigned = BtcFixtures.psbt(listOf(owned), pays)
        val withScriptSig = unsigned.copy(
            global = unsigned.global.copy(
                tx = unsigned.global.tx.copy(txIn = unsigned.global.tx.txIn.map { it.copy(signatureScript = ByteVector("00")) }),
            ),
        )
        val taprootSpend = BtcFixtures.Spend(BtcFixtures.funding(taproot, 0, 0, 100_000L), taproot, 0, 0)
        val taprootPsbt = BtcFixtures.psbt(listOf(taprootSpend), outputs(taproot, 90_000L))
        val taprootInput = taprootPsbt.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
        val legacySpend = BtcFixtures.Spend(BtcFixtures.funding(legacy, 0, 0, 100_000L), legacy, 0, 0)
        val legacyPsbt = BtcFixtures.psbt(listOf(legacySpend), outputs(legacy, 90_000L))
        val legacyInput = legacyPsbt.inputs[0] as Input.NonWitnessInput.PartiallySignedNonWitnessInput
        val legacyAsWitness = Input.WitnessInput.PartiallySignedWitnessInput(
            txOut = legacySpend.funding.txOut[0],
            nonWitnessUtxo = legacySpend.funding,
            sighashType = null,
            partialSigs = emptyMap(),
            derivationPaths = legacyInput.derivationPaths,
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
        val strict = InputVerificationPolicy.STRICT
        val cases = listOf(
            KeyFreeCase("Lumio's mark missing", native, unsigned, BtcRefusal.SourceExcluded, sourcePolicy = SigningSourcePolicy.COMPANION_ONLY),
            KeyFreeCase(
                "one output spent by two inputs",
                native,
                Psbt(unsigned.global.tx.copy(txIn = unsigned.global.tx.txIn + unsigned.global.tx.txIn)),
                BtcRefusal.DuplicateInput(1),
            ),
            KeyFreeCase(
                "input 1 without its previous transaction",
                native,
                two.copy(inputs = listOf(two.inputs[0], BtcFixtures.psbt(listOf(owned, second), pays, withPreviousTransaction = false).inputs[1])),
                BtcRefusal.MissingPreviousTransaction(1),
            ),
            KeyFreeCase(
                "input 1 with the previous transaction of another output",
                native,
                two.copy(inputs = listOf(two.inputs[0], legacyInput(BtcFixtures.funding(native, 0, 1, 50_000L, salt = 9)))),
                BtcRefusal.PreviousTransactionMismatch(1),
            ),
            KeyFreeCase(
                "input 1 of another script type",
                native,
                BtcFixtures.psbt(listOf(owned, BtcFixtures.Spend(BtcFixtures.funding(legacy, 0, 0, 50_000L, salt = 2), legacy, 0, 0)), pays),
                BtcRefusal.ScriptTypeNotUsed(1),
            ),
            KeyFreeCase(
                "input 1 under another account",
                native,
                BtcFixtures.psbt(listOf(owned, BtcFixtures.Spend(BtcFixtures.funding(otherAccount, 0, 0, 5L, salt = 2), otherAccount, 0, 0)), pays),
                BtcRefusal.InputOutsideAccount(1),
            ),
            KeyFreeCase(
                "input 1 claiming two keys",
                native,
                two.copy(inputs = listOf(two.inputs[0], twoClaims)),
                BtcRefusal.InconsistentOwnership(1),
            ),
            KeyFreeCase(
                "a segwit input with only its previous transaction",
                native,
                BtcFixtures.previousTransactionOnly(owned, pays),
                BtcRefusal.SegwitWithoutWitness(0),
            ),
            KeyFreeCase(
                "a sighash other than ALL",
                native,
                BtcFixtures.psbt(listOf(owned), pays, sighash = SigHash.SIGHASH_NONE),
                BtcRefusal.SighashNotAll(0),
            ),
            KeyFreeCase(
                "an amount beyond the supply",
                native,
                BtcFixtures.psbt(listOf(owned), outputs(native, 1L shl 62)),
                BtcRefusal.AmountOutOfRange,
            ),
            KeyFreeCase(
                "outputs worth more than the inputs",
                native,
                BtcFixtures.psbt(listOf(owned), outputs(native, 200_000L)),
                BtcRefusal.OutputsExceedInputs,
            ),
            KeyFreeCase(
                "spent scripts read from another order of inputs",
                native,
                two,
                NOT_THIS_REQUEST,
                scripts = BtcParsedScripts.of(BtcFixtures.psbt(listOf(second, owned), pays)),
            ),
            KeyFreeCase("output scripts read from another request", native, unsigned, NOT_THIS_REQUEST, scripts = BtcParsedScripts.of(otherOutputs)),
            KeyFreeCase(
                "unverified amounts not confirmed",
                native,
                BtcFixtures.psbt(listOf(owned), pays, withPreviousTransaction = false),
                BtcRefusal.ConfirmationRequired,
                inputPolicy = InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING,
                signOnly = true,
            ),
            KeyFreeCase(
                "no input of this Account",
                native,
                BtcFixtures.psbt(listOf(BtcFixtures.Spend(BtcFixtures.funding(foreign, 0, 0, 100_000L), foreign, 0, 0)), pays),
                BtcRefusal.NothingToSign,
                signOnly = true,
            ),
            KeyFreeCase(
                "reviewed fields that do not rebuild the transaction",
                native,
                withScriptSig,
                BtcRefusal.SigningFailed(0, "the reviewed fields do not rebuild the transaction"),
                signOnly = true,
            ),
            KeyFreeCase(
                "a taproot input without its internal key",
                taproot,
                taprootPsbt.copy(inputs = listOf(taprootInput.copy(taprootInternalKey = null))),
                BtcRefusal.SigningFailed(0, "the taproot input has no internal key"),
                signOnly = true,
            ),
            KeyFreeCase(
                "a legacy input with a redeem script that is not its output's",
                legacy,
                legacyPsbt.copy(inputs = listOf(legacyInput.copy(redeemScript = Script.pay2wpkh(legacy.publicKey(0, 0))))),
                BtcRefusal.SigningFailed(0, "the redeem script does not match the output"),
                signOnly = true,
            ),
            KeyFreeCase(
                "a witness input that spends a legacy output",
                legacy,
                legacyPsbt.copy(inputs = listOf(legacyAsWitness)),
                BtcRefusal.SigningFailed(0, "the output's script is not one this signer signs"),
                signOnly = true,
            ),
        )
        val keyReads = mutableListOf<String>()
        for (case in cases) {
            val keys = CountingKeys(WalletKeyAccess(seed))
            val signer = BtcSigner(
                case.account.network,
                case.account.scriptType,
                case.account.accountIndex,
                case.account.masterFingerprint,
                keys,
                case.inputPolicy,
                case.sourcePolicy,
            )
            val scripts = case.scripts ?: BtcParsedScripts.of(case.psbt)
            val calls = buildList<Pair<String, () -> Unit>> {
                if (!case.signOnly) add("review" to { signer.review(case.psbt, scripts) })
                add("sign" to { signer.sign(case.psbt, scripts, keys) })
            }
            for ((call, block) in calls) {
                val name = "${case.name} ($call)"
                val thrown = assertFailsWith<Exception>(name) { block() }
                val reason = (thrown as? BtcRefusedException)?.refusal ?: thrown.message
                assertEquals(case.refusal, reason, name)
                if (keys.reads > 0) keyReads += "$name: ${keys.reads} key reads"
                keys.reads = 0
            }
        }
        assertEquals(emptyList<String>(), keyReads, "A refusal that needs no key reads none")
    }

    /** A request [psbt] that [account]'s signer refuses with [refusal] (a BtcRefusal, or the message of any other refusal) before any key. */
    private class KeyFreeCase(
        val name: String,
        val account: BtcAccount,
        val psbt: Psbt,
        val refusal: Any,
        val scripts: BtcParsedScripts? = null,
        val inputPolicy: InputVerificationPolicy = InputVerificationPolicy.STRICT,
        val sourcePolicy: SigningSourcePolicy = SigningSourcePolicy.ANY,
        /** True for a refusal that only signing makes: the review alone accepts the request. */
        val signOnly: Boolean = false,
    )

    /** Keys that count every public key read and every signature, the two ways a signer uses a key. */
    private class CountingKeys(private val inner: KeyAccess) : KeyAccess by inner {
        var reads = 0

        override fun publicKey(curve: Curve, path: Path): PublicKey {
            reads++
            return inner.publicKey(curve, path)
        }

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature {
            reads++
            return inner.signEcdsaSecp256k1(path, digest32)
        }

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray {
            reads++
            return inner.signSchnorrBip340(path, digest32, tweak)
        }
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
