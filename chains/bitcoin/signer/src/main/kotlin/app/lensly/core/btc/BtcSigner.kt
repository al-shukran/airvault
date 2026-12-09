package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BtcFeeThresholds
import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.BtcReviewInput
import app.airvault.chains.bitcoin.signer.BtcReviewOutput
import app.airvault.chains.bitcoin.signer.BtcSigned
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.NOT_THIS_REQUEST
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.airvault.chains.bitcoin.signer.signedFields
import app.airvault.chains.bitcoin.signer.warnings
import app.airvault.core.model.Curve
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKeyAccess
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.PublicKey
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.byteVector64
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Output
import fr.acinq.bitcoin.psbt.Psbt

/** Positions of the branch and the address index inside an account path m/purpose'/coin'/account'/branch/index. */
private const val BRANCH_LEVEL = 3
private const val INDEX_LEVEL = 4

/** The most satoshis any amount may be: the whole supply of 21 million BTC. Every sum of amounts stays within it, so none wraps. */
private const val MAX_MONEY = 2_100_000_000_000_000L

/** The sigversion of a legacy digest, and of a witness v0 digest (BIP143), as bitcoin-kmp's hashForSigning takes them. */
private const val SIGVERSION_BASE = 0
private const val SIGVERSION_WITNESS_V0 = 1

/**
 * Reviews a Bitcoin request against the owner's two policies and signs the inputs this Account owns.
 *
 * The signer holds no key material. It reads the Account's public keys from [keys], which has no signing member, so [review] cannot sign
 * (#2658). [review] lists every input and output. [sign] reviews the request first, then signs only the inputs whose owner path lies under
 * this Account, each with the key at that path, which it asks of the KeyAccess its caller passes, and attaches each signature to the PSBT
 * the way bitcoin-kmp's Psbt.sign does. A refused request throws [BtcRefusedException] and nothing is signed. Every refusal that the request
 * gives alone runs before any key is read (#2961); only the checks that need a key come after the first read.
 */
class BtcSigner(
    private val network: BtcNetwork,
    private val scriptType: ScriptType,
    /** The derivation index of the Account inside its Wallet, unique for its [scriptType]. */
    private val accountIndex: Int,
    /** The first 4 bytes of HASH160 of the Wallet's master public key, as an unsigned 32-bit value. */
    private val masterFingerprint: Long,
    /** The Wallet's public keys. They have no signing member: only [sign] gets keys that sign, as its parameter. */
    private val keys: PublicKeyAccess,
    private val inputPolicy: InputVerificationPolicy = InputVerificationPolicy.STRICT,
    private val sourcePolicy: SigningSourcePolicy = SigningSourcePolicy.ANY,
    private val feeThresholds: BtcFeeThresholds = BtcFeeThresholds.DEFAULT,
) {
    /** The account path m/purpose'/coin'/[accountIndex]' of this Account, the path [BtcAccount] derives its keys under. */
    private val accountPath: KeyPath = scriptType.accountPath(network, accountIndex)

    /**
     * The review of [psbt]: every input with its verified amount and owner, every output with its own-change label, and the fee.
     * Throws [BtcRefusedException] when a rule refuses the request. It reads the scripts of [psbt] itself, as [BtcParsedScripts.of] does.
     */
    fun review(psbt: Psbt): BtcReview {
        return review(psbt, BtcParsedScripts.of(psbt))
    }

    /**
     * [review] of [psbt], with the scripts of [psbt] that [BtcParsedScripts.of] read before any key was opened. [sign] calls this form, so the
     * review reads no script of the request itself. Throws IllegalArgumentException when [scripts] are not the output scripts of [psbt].
     */
    fun review(psbt: Psbt, scripts: BtcParsedScripts): BtcReview = withKeys(draftOf(psbt, scripts))

    /**
     * Runs every refusal that [psbt] gives alone, the ones [review] runs before its first key read, and reads no key (#2961). Throws
     * [BtcRefusedException] when one refuses the request. A caller that has not opened the seed yet calls this first, so such a request is
     * refused with no seed open (#2977).
     */
    fun refuseWithoutKeys(psbt: Psbt, scripts: BtcParsedScripts) {
        draftOf(psbt, scripts)
    }

    /**
     * The review of [psbt] that reads no key, so every refusal the request gives alone runs here (#2961). Its [BtcReviewInput.ownerPath] is the
     * path an input claims, not yet checked against the key at that path; no output is marked as the own Change Output, and it has no fee
     * warnings. [withKeys] completes it.
     */
    private fun draftOf(psbt: Psbt, scripts: BtcParsedScripts): BtcReview {
        if (sourcePolicy == SigningSourcePolicy.COMPANION_ONLY && !BtcPsbt.hasCompanionMarker(psbt)) {
            refuse(BtcRefusal.SourceExcluded)
        }
        val tx = psbt.global.tx
        // Two inputs that spend one output would count its amount twice in the fee, so the request is refused.
        val spentOutPoints = HashSet<OutPoint>()
        tx.txIn.forEachIndexed { index, txIn ->
            if (!spentOutPoints.add(txIn.outPoint)) refuse(BtcRefusal.DuplicateInput(index))
        }
        val inputs = tx.txIn.mapIndexed { index, txIn ->
            val input = psbt.inputs[index]
            val spent = spentOutput(index, txIn.outPoint, input)
            if (scriptTypeOf(spent.script, input) != scriptType) refuse(BtcRefusal.ScriptTypeNotUsed(index))
            val owner = claimedPath(index, input)
            // An open non-witness input is signed with the legacy digest, which does not commit to the amount. A segwit output (P2WPKH,
            // nested P2WPKH or P2TR) is signed only from its witness UTXO, so it is refused here, before any signature is made.
            if (owner != null && input is Input.NonWitnessInput.PartiallySignedNonWitnessInput && isSegwit(spent.script, input)) {
                refuse(BtcRefusal.SegwitWithoutWitness(index))
            }
            if (owner != null && !sighashIsAll(input)) refuse(BtcRefusal.SighashNotAll(index))
            val parsedSpent = requireNotNull(scripts.spentOf(index, network.chain.chainHash)) { NOT_THIS_REQUEST }
            require(parsedSpent.script == ByteVector(spent.script)) { NOT_THIS_REQUEST }
            BtcReviewInput(
                index,
                txIn.outPoint,
                spent.amountSats,
                spent.verified,
                owner,
                txIn.sequence,
                riskMarked = BtcPsbt.isRiskMarked(input),
                spentScript = parsedSpent,
                sighash = input.sighashType,
            )
        }
        val outputs = tx.txOut.mapIndexed { index, txOut ->
            val output = scripts.outputOf(index, network.chain.chainHash)
            require(output.script == txOut.publicKeyScript) { NOT_THIS_REQUEST }
            BtcReviewOutput(
                index = index,
                output = output,
                amountSats = txOut.amount.sat,
                isOwnChange = false,
                changeIndex = null,
                claimsOwnKey = psbt.outputs.getOrNull(index)?.let { claimsFingerprint(it, masterFingerprint) } ?: false,
            )
        }
        val allVerified = inputs.all { it.amountVerified }
        val inputTotal = inputs.fold(0L) { total, input -> total.plusMoney(input.amountSats) }
        val outputTotal = outputs.fold(0L) { total, output -> total.plusMoney(output.amountSats) }
        if (allVerified && outputTotal > inputTotal) refuse(BtcRefusal.OutputsExceedInputs)
        return BtcReview(
            inputPolicy = inputPolicy,
            inputs = inputs,
            outputs = outputs,
            feeSats = if (allVerified) inputTotal - outputTotal else null,
            requiresConfirmation = inputPolicy == InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING && !allVerified,
            estimatedVsize = BtcFeeRate.estimatedVsize(tx, scriptType),
            lockTime = tx.lockTime,
            version = tx.version,
        )
    }

    /**
     * [draft] completed with the keys of this Account: the key at each claimed owner path must produce the script its input spends, the own
     * Change Output is marked, and the fee warnings are added. Only the checks that need a key run here.
     */
    private fun withKeys(draft: BtcReview): BtcReview {
        for (input in draft.inputs) {
            val path = input.ownerPath ?: continue
            val script = scriptPubKeyAt(path.path[BRANCH_LEVEL].toInt(), path.path[INDEX_LEVEL].toInt())
            if (ByteVector(script) != input.spentScript.script) refuse(BtcRefusal.InconsistentOwnership(input.index))
        }
        // The user's own Change Output is a change-path address of this Account within the known index range. Any other
        // path or index, including every receive address, is an outside Address.
        val changeIndexByScript = (0 until BtcAccountLayout.GAP_LIMIT).associate { index ->
            ByteVector(scriptPubKeyAt(BtcAccountLayout.CHANGE, index)).toHex() to index
        }
        val outputs = draft.outputs.map { output ->
            val changeIndex = changeIndexByScript[output.output.script.toHex()]
            output.copy(isOwnChange = changeIndex != null, changeIndex = changeIndex)
        }
        // The share is taken of what leaves the owner's hands: every output that is not the owner's own change.
        val paidSats = outputs.filterNot { it.isOwnChange }.sumOf { it.amountSats }
        return draft.copy(
            outputs = outputs,
            feeWarnings = draft.feeSats?.let { feeThresholds.warnings(it, paidSats, draft.estimatedVsize) }.orEmpty(),
        )
    }

    /** True when an ECDSA or taproot derivation of [output] names the master key [fingerprint]. */
    private fun claimsFingerprint(output: Output, fingerprint: Long): Boolean =
        output.derivationPaths.values.any { it.masterKeyFingerprint == fingerprint } ||
            output.taprootDerivationPaths.values.any { it.masterKeyFingerprint == fingerprint }

    /**
     * Reviews [psbt] and then signs every input this Account owns with [signingKeys]. Returns the review and the PSBT with the new signatures.
     * [scripts] are the scripts of [psbt] that [BtcParsedScripts.of] read before any key was opened, so signing reads no byte of the request.
     *
     * A policy that needs confirmation of unverified amounts refuses unless [unverifiedAmountsConfirmed] is true, which the caller
     * sets only after the owner has confirmed those amounts on screen.
     */
    fun sign(psbt: Psbt, scripts: BtcParsedScripts, signingKeys: KeyAccess, unverifiedAmountsConfirmed: Boolean = false): BtcSignedPsbt {
        // Every refusal that the request gives alone runs before the first key is read (#2961): the draft review, then the ones below.
        val draft = draftOf(psbt, scripts)
        if (draft.requiresConfirmation && !unverifiedAmountsConfirmed) refuse(BtcRefusal.ConfirmationRequired)
        // The draft's owners are the claimed ones. withKeys refuses a claim its key does not confirm, so they are the review's owners.
        val owned = draft.inputs.filter { it.ownerPath != null }
        if (owned.isEmpty()) refuse(BtcRefusal.NothingToSign)
        // Every digest hashes what the reviewed fields build, and only that (FS-656-P2). A PSBT whose transaction they do not rebuild exactly
        // would get signatures for another transaction, so it is refused before any signature is made. The keys add no signed field.
        val fields = BtcSigned(draft.signedFields())
        if (fields.transaction != psbt.global.tx) refuse(BtcRefusal.SigningFailed(0, "the reviewed fields do not rebuild the transaction"))
        val signings = owned.map { input ->
            if (psbt.inputs[input.index].isFinalized()) refuse(BtcRefusal.AlreadyFinalized(input.index))
            input to signingOf(psbt, input.index, checkNotNull(input.ownerPath), fields)
        }
        val review = withKeys(draft)
        var signed = psbt
        for ((input, signing) in signings) {
            signed = signInput(signed, input.index, checkNotNull(input.ownerPath), signing, signingKeys)
        }
        return BtcSignedPsbt(review, signed)
    }

    /**
     * Signs input [index] of [psbt] with the key at [owner], and returns the PSBT with that signature added. [signing] makes the signature of
     * the input, given the reviewed public key and the signing keys, as [signingOf] built it before any key was read.
     */
    private fun signInput(psbt: Psbt, index: Int, owner: KeyPath, signing: Signing, signingKeys: KeyAccess): Psbt {
        val path = toPath(owner.path)
        val reviewed = keys.publicKey(Curve.SECP256K1, path).bytes
        // The signature goes under the review's public key, so it must be made by that key: signing keys of another seed are refused.
        check(signingKeys.publicKey(Curve.SECP256K1, path).bytes.contentEquals(reviewed)) {
            "the signing keys do not hold the reviewed key"
        }
        val signed = signing(PublicKey(reviewed), signingKeys)
        return psbt.copy(inputs = psbt.inputs.mapIndexed { i, old -> if (i == index) signed else old })
    }

    /**
     * The signing of input [index] of [psbt] by the key at [owner]. The digest, and the field the signature goes into, follow the kind of input,
     * as Psbt.sign picks them: a non-witness input takes the legacy digest, a witness input is signed as P2WPKH or as a P2TR key path, and any
     * other input is refused. It reads no key, so every refusal of the input runs before the first key is read (#2961).
     */
    private fun signingOf(psbt: Psbt, index: Int, owner: KeyPath, fields: BtcSigned): Signing {
        val path = toPath(owner.path)
        return when (val input = psbt.inputs[index]) {
            is Input.NonWitnessInput.PartiallySignedNonWitnessInput -> nonWitnessSigning(index, input, path, fields)
            is Input.WitnessInput.PartiallySignedWitnessInput -> witnessSigning(index, input, path, fields)
            else -> refuse(BtcRefusal.SigningFailed(index, "the input is not one this signer signs"))
        }
    }

    /**
     * Signs a non-witness input with the legacy digest. The script code is the input's redeem script, which must be the script the output
     * pays, and otherwise the spent script itself, which [withKeys] checked is this account's own P2PKH script.
     */
    private fun nonWitnessSigning(
        index: Int,
        input: Input.NonWitnessInput.PartiallySignedNonWitnessInput,
        path: Path,
        fields: BtcSigned,
    ): Signing {
        val spent = fields.spent[index]
        val spentScript = spent.publicKeyScript.toByteArray()
        val redeem = input.redeemScript
        val scriptCode = if (redeem == null) {
            spentScript
        } else {
            if (!Script.write(Script.pay2sh(redeem)).contentEquals(spentScript)) {
                refuse(BtcRefusal.SigningFailed(index, "the redeem script does not match the output"))
            }
            Script.write(redeem)
        }
        val sighash = fields.sighashOf(index) ?: SigHash.SIGHASH_ALL
        val digest = fields.transaction.hashForSigning(index, scriptCode, sighash, spent.amount, SIGVERSION_BASE)
        return { publicKey, signingKeys -> input.copy(partialSigs = input.partialSigs + partialSig(path, publicKey, digest, sighash, signingKeys)) }
    }

    /** Signs a witness input as P2WPKH, nested or direct, or as a P2TR key path. Any other script is refused. */
    private fun witnessSigning(
        index: Int,
        input: Input.WitnessInput.PartiallySignedWitnessInput,
        path: Path,
        fields: BtcSigned,
    ): Signing {
        val script = fields.spent[index].publicKeyScript.toByteArray()
        val redeem = input.redeemScript?.let { Script.write(it) }
        return when {
            Script.isPay2wpkh(script) -> p2wpkhSigning(index, input, script, path, fields)
            Script.isPay2tr(script) -> taprootKeyPathSigning(index, input, path, fields)
            isNestedP2wpkh(script, input) -> p2wpkhSigning(index, input, checkNotNull(redeem), path, fields)
            else -> refuse(BtcRefusal.SigningFailed(index, "the output's script is not one this signer signs"))
        }
    }

    /**
     * Signs a P2WPKH input whose witness program is [program]. The script code is the P2PKH script of the key hash in the program (BIP143),
     * and the digest takes the input's amount.
     */
    private fun p2wpkhSigning(
        index: Int,
        input: Input.WitnessInput.PartiallySignedWitnessInput,
        program: ByteArray,
        path: Path,
        fields: BtcSigned,
    ): Signing {
        val scriptCode = Script.write(Script.pay2pkh(program.copyOfRange(2, 22)))
        val sighash = fields.sighashOf(index) ?: SigHash.SIGHASH_ALL
        val digest = fields.transaction.hashForSigning(index, scriptCode, sighash, fields.spent[index].amount, SIGVERSION_WITNESS_V0)
        return { publicKey, signingKeys -> input.copy(partialSigs = input.partialSigs + partialSig(path, publicKey, digest, sighash, signingKeys)) }
    }

    /**
     * Signs a P2TR key-path input: the BIP341 digest over the outputs of every input, tweaked with no script tree. The sighash is DEFAULT
     * unless the input names one, and a sighash other than DEFAULT is appended to the signature. An input without its internal key is
     * refused, as Psbt.sign refuses it.
     */
    private fun taprootKeyPathSigning(
        index: Int,
        input: Input.WitnessInput.PartiallySignedWitnessInput,
        path: Path,
        fields: BtcSigned,
    ): Signing {
        if (input.taprootInternalKey == null) refuse(BtcRefusal.SigningFailed(index, "the taproot input has no internal key"))
        val sighash = fields.sighashOf(index) ?: SigHash.SIGHASH_DEFAULT
        val digest = fields.transaction.hashForSigningTaprootKeyPath(index, fields.spent, sighash)
        return { _, signingKeys ->
            val signature = signingKeys.signSchnorrBip340(path, digest.toByteArray(), null)
            val appended = if (sighash == SigHash.SIGHASH_DEFAULT) signature else signature + sighash.toByte()
            input.copy(taprootKeySignature = ByteVector(appended))
        }
    }

    /** The partial signature of [digest] by the key at [path] of [signingKeys]: its public key, and the DER signature with [sighash] appended. */
    private fun partialSig(
        path: Path,
        publicKey: PublicKey,
        digest: ByteArray,
        sighash: Int,
        signingKeys: KeyAccess,
    ): Pair<PublicKey, ByteVector> {
        val signature = signingKeys.signEcdsaSecp256k1(path, digest)
        val compact = (signature.r + signature.s).byteVector64()
        return publicKey to ByteVector(Transaction.encodeWitnessEcdsaSig(compact, sighash))
    }

    private class Spent(val amountSats: Long, val verified: Boolean, val script: ByteArray)

    /**
     * The output an input spends. A previous transaction verifies the amount. A witness_utxo alone verifies nothing, and it is
     * accepted only under a weaker policy, for a segwit output.
     */
    private fun spentOutput(index: Int, outPoint: OutPoint, input: Input): Spent {
        val previous = input.nonWitnessUtxo
        val witness = input.witnessUtxo
        if (previous != null) {
            val spentIndex = outPoint.index
            if (previous.txid != outPoint.txid || spentIndex < 0 || spentIndex >= previous.txOut.size) {
                refuse(BtcRefusal.PreviousTransactionMismatch(index))
            }
            val output = previous.txOut[spentIndex.toInt()]
            if (witness != null && witness != output) refuse(BtcRefusal.PreviousTransactionMismatch(index))
            return Spent(output.amount.sat, verified = true, script = output.publicKeyScript.toByteArray())
        }
        val script = witness?.publicKeyScript?.toByteArray()
        if (witness == null || script == null || inputPolicy == InputVerificationPolicy.STRICT || !isSegwit(script, input)) {
            refuse(BtcRefusal.MissingPreviousTransaction(index))
        }
        return Spent(witness.amount.sat, verified = false, script = script)
    }

    /**
     * The path of the key that signs this input, or null when no derivation in the input names this wallet's master fingerprint. A derivation
     * that names the fingerprint must lie under this Account. It reads no key: [withKeys] then checks that the key at the path produces the
     * spent script.
     */
    private fun claimedPath(index: Int, input: Input): KeyPath? {
        val claims = (
            input.derivationPaths.values.map { it.masterKeyFingerprint to it.keyPath } +
                input.taprootDerivationPaths.values.map { it.masterKeyFingerprint to it.keyPath }
            )
            .filter { (fingerprint, _) -> fingerprint == masterFingerprint }
            .map { (_, path) -> path }
            .distinct()
        if (claims.isEmpty()) return null
        if (claims.size > 1) refuse(BtcRefusal.InconsistentOwnership(index))
        val path = claims.single()
        if (path.path.size != 5 || path.path.take(3) != accountPath.path) refuse(BtcRefusal.InputOutsideAccount(index))
        val branch = path.path[BRANCH_LEVEL]
        val child = path.path[INDEX_LEVEL]
        if (branch != 0L && branch != 1L) refuse(BtcRefusal.InputOutsideAccount(index))
        if (DeterministicWallet.isHardened(child)) refuse(BtcRefusal.InputOutsideAccount(index))
        return path
    }

    /** The KeyAccess path m/purpose'/coin'/account'/[branch]/[index] of an address of this Account. */
    private fun pathOf(branch: Int, index: Int): Path = toPath(accountPath.path + listOf(branch.toLong(), index.toLong()))

    /** The public key at [branch]/[index] of this Account, from the key access. */
    private fun publicKeyAt(branch: Int, index: Int): PublicKey = PublicKey(keys.publicKey(Curve.SECP256K1, pathOf(branch, index)).bytes)

    /** The scriptPubKey of the address at [branch]/[index] of this Account, built from the public key the key access gives. */
    private fun scriptPubKeyAt(branch: Int, index: Int): ByteArray = scriptPubKeyOf(scriptType, publicKeyAt(branch, index))

    /** ALL, or DEFAULT for taproot, which commits to every input and output the way ALL does. Other types leave room to change outputs. */
    private fun sighashIsAll(input: Input): Boolean {
        val sighash = input.sighashType ?: return true
        return sighash == SigHash.SIGHASH_ALL ||
            (scriptType == ScriptType.TAPROOT && sighash == SigHash.SIGHASH_DEFAULT)
    }

    private fun isSegwit(script: ByteArray, input: Input): Boolean =
        Script.isPay2wpkh(script) || Script.isPay2tr(script) || isNestedP2wpkh(script, input)

    private fun isNestedP2wpkh(script: ByteArray, input: Input): Boolean {
        val redeem = input.redeemScript ?: return false
        return Script.isPay2sh(script) &&
            Script.isPay2wpkh(redeem) &&
            Script.write(Script.pay2sh(redeem)).contentEquals(script)
    }

    private fun scriptTypeOf(script: ByteArray, input: Input): ScriptType? = when {
        Script.isPay2pkh(script) -> ScriptType.LEGACY
        Script.isPay2wpkh(script) -> ScriptType.NATIVE_SEGWIT
        Script.isPay2tr(script) -> ScriptType.TAPROOT
        isNestedP2wpkh(script, input) -> ScriptType.NESTED_SEGWIT
        else -> null
    }

    private fun refuse(reason: BtcRefusal): Nothing = throw BtcRefusedException(reason)

    /** This sum plus [amount]. Refused unless both stay within 0..[MAX_MONEY], so the sum cannot wrap. */
    private fun Long.plusMoney(amount: Long): Long {
        if (amount !in 0..MAX_MONEY || this + amount > MAX_MONEY) refuse(BtcRefusal.AmountOutOfRange)
        return this + amount
    }
}

/** The signature of one input, made once the keys are read: given the reviewed public key and the signing keys, the input with it added. */
private typealias Signing = (PublicKey, KeyAccess) -> Input

/**
 * The KeyAccess path of a BIP32 path given as its child numbers: a child whose bit 31 is set is hardened, and its index is the other bits.
 */
private fun toPath(children: List<Long>): Path = Path(
    children.map { child -> PathStep(index = (child and 0x7FFF_FFFFL).toInt(), hardened = DeterministicWallet.isHardened(child)) },
)

/** A signed request: the review the owner saw, and the PSBT with this Account's signatures added. */
data class BtcSignedPsbt(val review: BtcReview, val psbt: Psbt) {
    /** The signed PSBT as `ur:crypto-psbt`, the form the online side reads from a QR code. */
    val ur: String
        get() = BtcPsbt.encodeUr(psbt)
}

private fun Input.isFinalized(): Boolean =
    this is Input.FinalizedInputWithoutUtxo ||
        this is Input.WitnessInput.FinalizedWitnessInput ||
        this is Input.NonWitnessInput.FinalizedNonWitnessInput
