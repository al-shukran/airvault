package app.airvault.chains.solana.signer

import app.airvault.chains.solana.SOLANA_DEVNET
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.model.AddressKind
import app.airvault.core.model.AddressResult
import app.airvault.core.model.Approval
import app.airvault.core.model.Curve
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.canonicalBytes
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.KeyScopeViolation
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerRef
import app.airvault.core.signer.ScopedKeyAccess
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.registry.UnknownCallPolicy
import app.airvault.core.model.checkLabels
import app.lensly.core.solana.SolanaMessageEncoder
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SolanaSignerTest {
    private val chain = solanaManifest.networks.first().chainId

    @Test
    fun theAddressCodecGivesTheBase58AddressOfAKey() {
        // The all-zero key is the System Program's address, which is 32 ones in base58.
        val address = "11111111111111111111111111111111"
        assertEquals(address, SolanaSigner().addresses.fromPublicKey(chain, ByteArray(32), AddressKind.DEFAULT))
        assertEquals(AddressResult.Valid(address, AddressKind.DEFAULT), SolanaSigner().addresses.parse(chain, address))
    }

    /** The approved transaction is signed with the key derived for its path: the sign data as it is, and the response echoes the request. */
    @Test
    fun aTransactionIsSignedWithTheKeyOfItsNamedAccountAndAnswersWithItsRequestId() {
        val keys = FakeKeys(derived = SIGNER)

        val response = SolanaSigner().sign(SolanaSigner().decode(request()), approval(request()), keys)

        assertEquals(SolSignResponse.UR_TYPE, response.urType)
        assertContentEquals(MESSAGE, keys.signed.single())
        val fields = assertIs<Cbor.Dict>(Cbor.decode(response.cbor)).entries
        assertContentEquals(REQUEST_ID, ((fields[0].second as Cbor.Tagged).value as Cbor.Bytes).value)
        assertContentEquals(FakeKeys.SIGNATURE, (fields[1].second as Cbor.Bytes).value)
    }

    /** The request names the account's address, and the key derived for the path is another one: nothing is signed. */
    @Test
    fun aKeyThatIsNotTheNamedAddressSignsNothing() {
        val named = request(address = SIGNER)
        val keys = FakeKeys(derived = OTHER_KEY)

        val refused = assertFailsWith<IllegalArgumentException> { SolanaSigner().sign(SolanaSigner().decode(named), approval(named), keys) }

        assertEquals(SolanaRequestCheck.DIFFERENT_ADDRESS, refused.message)
        assertTrue(keys.signed.isEmpty(), "A refused request signs nothing")
    }

    /** A transaction whose required signers do not include the derived key is refused at sign, as the review refuses it. */
    @Test
    fun aKeyThatDoesNotSignTheTransactionSignsNothing() {
        val keys = FakeKeys(derived = OTHER_KEY)

        val refused = assertFailsWith<IllegalArgumentException> { SolanaSigner().sign(SolanaSigner().decode(request()), approval(request()), keys) }

        assertEquals(SolanaRequestCheck.NOT_A_SIGNER, refused.message)
        assertTrue(keys.signed.isEmpty())
    }

    @Test
    fun anApprovalForAnotherClusterIsRefused() {
        val devnet = request(cluster = "devnet")
        val keys = FakeKeys(derived = SIGNER)

        val refused = assertFailsWith<IllegalArgumentException> { SolanaSigner().sign(SolanaSigner().decode(devnet), approval(request()), keys) }

        assertEquals("The approval is for another chain.", refused.message)
        assertEquals(SOLANA_DEVNET, devnet.header.chain)
        assertTrue(keys.signed.isEmpty())
    }

    @Test
    fun aRequestWithNoRequestIdIsRefused() {
        val unnamed = request(requestId = null)
        val keys = FakeKeys(derived = SIGNER)

        assertFailsWith<IllegalArgumentException> { SolanaSigner().sign(SolanaSigner().decode(unnamed), approval(unnamed), keys) }

        assertTrue(keys.signed.isEmpty())
    }

    /** A key access that scopes no key to the Solana path refuses the call, and the signer lets the core's KeyScopeViolation through. */
    @Test
    fun aPathOutsideTheKeyScopesThrowsKeyScopeViolationBeforeAnySignature() {
        val keys = FakeKeys(derived = SIGNER)
        val scoped = ScopedKeyAccess(scopes = emptyList(), delegate = keys)

        assertFailsWith<KeyScopeViolation> { SolanaSigner().sign(SolanaSigner().decode(request()), approval(request()), scoped) }

        assertTrue(keys.signed.isEmpty())
    }

    /**
     * A signed field the review reads differently from the bytes the request carries: the signature would cover a message the owner was not
     * shown, so the signer refuses it and signs nothing.
     */
    @Test
    fun aSignedFieldThatDiffersFromTheRequestBytesIsRefused() {
        val original = request(message = twoAccounts(ACCOUNT))
        val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(original.body)).request
        val changed = SolanaRequestCheck.SignData.Transaction(SolanaMessage.decode(twoAccounts(CHANGED_ACCOUNT)))
        val keys = FakeKeys(derived = SIGNER)

        val refused = assertFailsWith<IllegalArgumentException> {
            SolanaSigner().sign(SolanaDecoded.Ok(original, sol, changed, emptyList()), approval(original), keys)
        }

        assertEquals(READER_FALLBACK, refused.message)
        assertTrue(keys.signed.isEmpty(), "A refused request signs nothing")
    }

    /**
     * An Associated Token Account create that carries the Create tag 0 is signed as it was sent: the review keeps the tag, so the bytes it
     * rebuilds are the request's bytes (#2197).
     */
    @Test
    fun aCreateWithItsTypeByteIsSigned() {
        val create = request(message = ataCreate(byteArrayOf(0)))
        val keys = FakeKeys(derived = SIGNER)

        SolanaSigner().sign(SolanaSigner().decode(create), approval(create), keys)

        assertContentEquals(ataCreate(byteArrayOf(0)), keys.signed.single())
    }

    /**
     * Each rule of the check that refuses from the request alone refuses at decode, with the reason the check gives, so the signing path opens no
     * key for it (#2250). The transport decoder accepts every request of the table.
     */
    @Test
    fun decodeRefusesEveryRequestTheRequestOnlyRulesRefuse() {
        for ((name, reason, request) in requestOnlyRefusals()) {
            val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body), name).request
            assertEquals(reason, assertIs<SolanaRequestCheck.Result.Refused>(SolanaRequestCheck.check(sol, listOf(SIGNER)), name).reason, name)
            assertEquals(reason, assertIs<SolanaDecoded.Rejected>(SolanaSigner().decode(request), name).reason, name)
        }
    }

    /** A decoded value made without [SolanaSigner.decode] is refused by the same rules before the account's public key is read (#2250). */
    @Test
    fun signRunsTheRequestOnlyRulesBeforeItReadsAKey() {
        for ((name, reason, request) in requestOnlyRefusals()) {
            val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body), name).request
            val signData = SolanaRequestCheck.readSignData(sol)
            val unchecked = SolanaDecoded.Ok(request, sol, signData, SolanaRequestCheck.instructionsOf(signData))
            val keys = FakeKeys(derived = SIGNER)

            val refused = assertFailsWith<IllegalArgumentException>(name) { SolanaSigner().sign(unchecked, approval(request()), keys) }

            assertEquals(reason, refused.message, name)
            assertEquals(0, keys.publicKeyReads, name)
            assertTrue(keys.signed.isEmpty(), name)
        }
    }

    /**
     * A request that [SolanaSigner.sign] refuses from the request and its header alone, before any key, refuses at decode with the same reason, so
     * decode reports no success for it (#2250).
     */
    @Test
    fun decodeRefusesWhatSignRefusesFromTheRequestAndItsHeader() {
        val valid = request()
        val otherPath = listOf(SignerRef(FINGERPRINT.toInt(), listOf(PathStep(44, true), PathStep(501, true), PathStep(1, true))))
        val cases = listOf(
            Triple("a request with no requestId", NO_REQUEST_ID, request(requestId = null)),
            Triple("a header that names another path", SolanaRequestCheck.PATH_REFUSED, valid.copy(header = valid.header.copy(signers = otherPath))),
            Triple("a header that names no signer", SolanaRequestCheck.PATH_REFUSED, valid.copy(header = valid.header.copy(signers = emptyList()))),
            Triple(
                "a header that names two signers",
                SolanaRequestCheck.PATH_REFUSED,
                valid.copy(header = valid.header.copy(signers = valid.header.signers + valid.header.signers)),
            ),
        )
        for ((name, reason, request) in cases) {
            val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body), name).request
            val signData = SolanaRequestCheck.readSignData(sol)
            val unchecked = SolanaDecoded.Ok(request, sol, signData, SolanaRequestCheck.instructionsOf(signData))
            val keys = FakeKeys(derived = SIGNER)
            val refused = assertFailsWith<IllegalArgumentException>(name) { SolanaSigner().sign(unchecked, approval(valid), keys) }
            assertEquals(reason, refused.message, name)
            assertEquals(0, keys.publicKeyReads, name)

            assertEquals(reason, assertIs<SolanaDecoded.Rejected>(SolanaSigner().decode(request), name).reason, name)
        }
    }

    /** The valid requests of this class decode as Ok: the request-only rules refuse none of them. */
    @Test
    fun decodeAcceptsTheValidRequests() {
        for (valid in listOf(request(), request(address = SIGNER), request(cluster = "devnet"), request(message = twoAccounts(ACCOUNT)))) {
            assertIs<SolanaDecoded.Ok>(SolanaSigner().decode(valid))
        }
    }

    /**
     * The signer's own check applies the Unknown Contract Calls setting it is built with (#3546): a call to a program Lensly does not read is
     * refused before any signature under Refuse, and by a signer built with no setting, so an omitted setting does not sign it. Under Warn it is
     * signed as approved.
     */
    @Test
    fun theSignersOwnCheckAppliesTheUnknownCallSettingItIsBuiltWith() {
        val unknown = request(message = legacy(listOf(SIGNER, ByteArray(32) { 0x42 }), listOf(instruction(1, listOf(0), byteArrayOf(1)))))
        val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(unknown.body)).request
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(sol, listOf(SIGNER), unknownCalls = UnknownCallPolicy.WARN)).review.toReview()
        val approved = requireNotNull(Approval.of(review, review.checkLabels().toSet(), "wallet", 0, unknown.canonicalBytes()))

        for ((name, signer) in listOf("Refuse" to SolanaSigner(UnknownCallPolicy.REFUSE), "no setting" to SolanaSigner())) {
            val keys = FakeKeys(derived = SIGNER)
            val refused = assertFailsWith<IllegalArgumentException>(name) { signer.sign(signer.decode(unknown), approved, keys) }
            assertEquals(SolanaRequestCheck.UNKNOWN_PROGRAM_REFUSAL, refused.message, name)
            assertTrue(keys.signed.isEmpty(), name)
        }
        val keys = FakeKeys(derived = SIGNER)
        val warn = SolanaSigner(UnknownCallPolicy.WARN)
        warn.sign(warn.decode(unknown), approved, keys)
        assertEquals(1, keys.signed.size)
    }

    /**
     * One request for each rule of the check that refuses from the request alone, named, with the reason the check gives. Each is for account 0,
     * whose key is [SIGNER], so no rule that reads a key refuses it first.
     */
    private fun requestOnlyRefusals(): List<Triple<String, String, AppRequest>> {
        val budget = Base58.decode(COMPUTE_BUDGET)
        val limit = byteArrayOf(2) + le32(200_000)
        val transferData = le32(2) + le64(1_000)
        return listOf(
            Triple("an origin Lensly cannot show", SolanaRequestCheck.UNREADABLE_ORIGIN, unparsed(MESSAGE, origin = "sol\u0007flare")),
            Triple("a path that is not m/44'/501'/N'", SolanaRequestCheck.PATH_REFUSED, unparsed(MESSAGE, path = PATH + PathStep(0, true))),
            Triple("a transaction that cannot be read", READER_FALLBACK, unparsed(byteArrayOf(0x7f, 1, 2))),
            Triple("an account listed twice", SolanaRequestCheck.DUPLICATE_ACCOUNT, unparsed(twoAccounts(SIGNER))),
            Triple(
                "a compute limit set twice",
                SolanaRequestCheck.DUPLICATE_COMPUTE_BUDGET,
                unparsed(legacy(listOf(SIGNER, budget), listOf(instruction(1, emptyList(), limit), instruction(1, emptyList(), limit)))),
            ),
            Triple(
                "a compute budget instruction Lensly cannot read",
                SolanaRequestCheck.UNREAD_COMPUTE_BUDGET,
                unparsed(legacy(listOf(SIGNER, budget), listOf(instruction(1, emptyList(), limit + byteArrayOf(0))))),
            ),
            Triple(
                "a transfer to a lookup-table account",
                SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL,
                // A v0 message whose transfer pays account 2, the first writable slot of its one lookup table.
                unparsed(
                    byteArrayOf(0x80.toByte(), 1, 0, 1, 2) + SIGNER + ByteArray(32) + ByteArray(32) +
                        byteArrayOf(1) + instruction(1, listOf(0, 2), transferData) +
                        byteArrayOf(1) + ByteArray(32) { 0x66 } + byteArrayOf(1, 0, 0),
                ),
            ),
            Triple("a transaction sent as a message", SolanaRequestCheck.TRANSACTION_AS_MESSAGE, unparsed(MESSAGE, signType = 2L)),
            Triple("a message that is not off-chain", SolanaOffchainMessage.NOT_OFF_CHAIN, unparsed(byteArrayOf(1, 2, 3), signType = 2L)),
        )
    }

    /** The request for [message] with its header as the parser writes it, built without the parser, which refuses some of these requests itself. */
    private fun unparsed(
        message: ByteArray,
        path: List<PathStep> = PATH,
        origin: String = "solflare",
        signType: Long = 1L,
    ): AppRequest {
        val header = RequestHeader(
            app = solanaManifest.id,
            chain = chain,
            kind = if (signType == 1L) RequestKind.TRANSACTION else RequestKind.MESSAGE,
            signers = listOf(SignerRef(FINGERPRINT.toInt(), path)),
            requestId = REQUEST_ID,
        )
        return AppRequest(header, requestCbor(REQUEST_ID, null, null, message, path, origin, signType))
    }

    /**
     * The request as the parser reads it: a legacy transaction for account 0 of [PATH], which is [MESSAGE] unless [message] is given, with the
     * given [address] or [cluster] when set.
     */
    private fun request(
        requestId: ByteArray? = REQUEST_ID,
        address: ByteArray? = null,
        cluster: String? = null,
        message: ByteArray = MESSAGE,
    ): AppRequest {
        val parsed = SolanaRequestParser.parse(SolSignRequest.UR_TYPE, requestCbor(requestId, address, cluster, message), ParserLimits())
        return assertIs<ParseOutcome.Parsed>(parsed).request
    }

    /** The approval of the request for the transaction [MESSAGE], reviewed against the account key [SIGNER] as the wallet holds it. */
    private fun approval(request: AppRequest): Approval {
        val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body)).request
        val checked = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(sol, listOf(SIGNER)))
        return requireNotNull(Approval.of(checked.review.toReview(), emptySet(), "wallet", 0, request.canonicalBytes()))
    }

    /** Key access whose derived key for every path is [derived]. It records each message it signs, so a test sees whether a key was used. */
    private class FakeKeys(private val derived: ByteArray) : KeyAccess {
        val signed = mutableListOf<ByteArray>()

        /** How many times a public key was read. */
        var publicKeyReads = 0

        override fun publicKey(curve: Curve, path: Path): PublicKey {
            publicKeyReads++
            return PublicKey(curve, derived)
        }

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray {
            signed += message
            return SIGNATURE
        }

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Solana")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Solana")

        companion object {
            /** The signature the fake gives for any message: a fixed 64 bytes, so the response can be checked against it. */
            val SIGNATURE = ByteArray(64) { 0x5a }
        }
    }

    /** A sol-sign-request on account 0 of 44'/501'/0', for the legacy transaction [message] that [SIGNER] signs. */
    private fun requestCbor(
        requestId: ByteArray?,
        address: ByteArray?,
        cluster: String?,
        message: ByteArray,
        path: List<PathStep> = PATH,
        origin: String = "solflare",
        signType: Long = 1L,
    ): ByteArray {
        val components = path.flatMap { listOf(Cbor.Uint(it.index.toLong()), Cbor.Bool(it.hardened)) }
        val keypath = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components), Cbor.Uint(2L) to Cbor.Uint(FINGERPRINT))))
        val fields = mutableListOf<Pair<Cbor, Cbor>>(
            Cbor.Uint(2L) to Cbor.Bytes(message),
            Cbor.Uint(3L) to keypath,
            Cbor.Uint(5L) to Cbor.Text(origin),
            Cbor.Uint(6L) to Cbor.Uint(signType),
        )
        if (requestId != null) fields += Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(requestId))
        if (address != null) fields += Cbor.Uint(4L) to Cbor.Bytes(address)
        if (cluster != null) fields += Cbor.Uint(7L) to Cbor.Text(cluster)
        // The keys are written in ascending order, as every producer writes them, so the request is canonical.
        return Cbor.encode(Cbor.Dict(fields.sortedBy { (it.first as Cbor.Uint).value }))
    }

    private companion object {
        const val FINGERPRINT = 0x12121212L
        val REQUEST_ID = ByteArray(16) { 0x11 }
        val PATH = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true))

        /** The one signer of [MESSAGE], which is the account key the wallet holds for account 0. */
        val SIGNER = ByteArray(32) { 7 }

        /** A key other than the signer, which a wrong derivation would give. */
        val OTHER_KEY = ByteArray(32) { 0x55 }

        /** A legacy transaction with one signer, [SIGNER], no instructions and a zero blockhash: the smallest message the parser accepts. */
        val MESSAGE: ByteArray = byteArrayOf(1, 0, 0, 1) + SIGNER + ByteArray(32) + byteArrayOf(0)

        /** The key of the second account of [twoAccounts], and the key that a changed message gives that account instead. */
        val ACCOUNT = ByteArray(32) { 0x33 }
        val CHANGED_ACCOUNT = ByteArray(32) { 0x44 }

        /**
         * A legacy transaction whose one instruction is an Associated Token Account create paid by [SIGNER] for a classic Token account,
         * with the instruction data [data].
         */
        fun ataCreate(data: ByteArray): ByteArray = SolanaMessageEncoder.encode(
            SolanaMessage(
                version = SolanaMessage.Version.LEGACY,
                header = SolanaMessage.Header(1, 0, 4),
                accountKeys = listOf(
                    SIGNER,
                    ByteArray(32) { 0x21 },
                    ByteArray(32) { 0x22 },
                    ByteArray(32) { 0x23 },
                    ByteArray(32),
                    Base58.decode("TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"),
                    Base58.decode("ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"),
                ),
                recentBlockhash = ByteArray(32),
                instructions = listOf(SolanaMessage.CompiledInstruction(6, listOf(0, 1, 2, 3, 4, 5), data)),
                addressTableLookups = emptyList(),
            ),
        )

        /** A legacy transaction with one signer, [SIGNER], one read-only account, [second], and no instruction. */
        fun twoAccounts(second: ByteArray): ByteArray = byteArrayOf(1, 0, 1, 2) + SIGNER + second + ByteArray(32) + byteArrayOf(0)

        const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"

        /** A legacy transaction with one signer, the first of [keys], the others read-only, a zero blockhash and the compiled [instructions]. */
        fun legacy(keys: List<ByteArray>, instructions: List<ByteArray>): ByteArray =
            byteArrayOf(1, 0, (keys.size - 1).toByte(), keys.size.toByte()) + keys.reduce(ByteArray::plus) + ByteArray(32) +
                byteArrayOf(instructions.size.toByte()) + instructions.fold(ByteArray(0), ByteArray::plus)

        /** One compiled instruction: the program and the accounts by index, then the data. Every count here is below 128, so it is one byte. */
        fun instruction(program: Int, accounts: List<Int>, data: ByteArray): ByteArray =
            byteArrayOf(program.toByte(), accounts.size.toByte()) + accounts.map { it.toByte() }.toByteArray() + byteArrayOf(data.size.toByte()) + data

        fun le32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

        fun le64(value: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()
    }
}
