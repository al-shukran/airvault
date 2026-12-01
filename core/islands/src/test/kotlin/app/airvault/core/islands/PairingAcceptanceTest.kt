package app.airvault.core.islands

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The factories of the acceptance tokens. Each one gives a token exactly when the island answers ACCEPT for its facts, and otherwise
 * the reason bits of the island's rule. The rules are proved in islands/src/transport.rs; these tests cover the mapping of the facts
 * and reasons.
 */
class PairingAcceptanceTest {
    /** The reason bits that the facts of a request leave unmet, in the order of [Islands.acceptRequest]. */
    private fun requestReasons(wallet: Boolean, account: Boolean, address: Boolean): Int =
        (if (wallet) 0 else Islands.DIFFERENT_WALLET) or
            (if (account) 0 else Islands.UNKNOWN_ACCOUNT) or
            (if (address) 0 else Islands.ADDRESS_MISMATCH)

    /** The reason bits that the facts of a response leave unmet, in the order of [Islands.acceptResponse]. */
    private fun responseReasons(answers: Boolean, verifies: Boolean, paired: Boolean): Int =
        (if (answers) 0 else Islands.OTHER_REQUEST) or
            (if (verifies) 0 else Islands.BAD_SIGNATURE) or
            (if (paired) 0 else Islands.NOT_PAIRED_ACCOUNT)

    @Test
    fun aRequestIsAcceptedOnlyWhenEveryFactHoldsAndOtherwiseGivesItsReasons() {
        for (facts in 0 until 8) {
            val wallet = facts and 1 != 0
            val account = facts and 2 != 0
            val address = facts and 4 != 0
            val verdict = RequestAcceptance.decide(walletMatches = wallet, accountKnown = account, addressMatches = address)
            if (wallet && account && address) {
                assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
            } else {
                assertEquals(requestReasons(wallet, account, address), assertIs<Verdict.Refused>(verdict).reasons)
            }
        }
    }

    /** A key request is accepted only for a stored account, and only when its name is that account's key, byte for byte. */
    @Test
    fun aKeyRequestIsAcceptedOnlyForAStoredAccountAndItsOwnKey() {
        val keys = listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        for (wallet in listOf(true, false)) {
            for (account in listOf(null, 0, 1, 2)) {
                for (named in listOf(null, keys[1].copyOf(), ByteArray(32) { 9 }, ByteArray(0))) {
                    val known = account != null && account in 0..1
                    val matches = named == null || account == null || !known || named.contentEquals(keys[account])
                    val verdict = RequestAcceptance.decideForKeys(wallet, account, keys, named)
                    val reasons = requestReasons(wallet, known, matches)
                    if (reasons == Islands.ACCEPT) {
                        assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
                    } else {
                        assertEquals(reasons, assertIs<Verdict.Refused>(verdict).reasons)
                    }
                }
            }
        }
    }

    /** An Ethereum request is accepted only for a known account, and only when its name is that account's own address, byte for byte. */
    @Test
    fun anAddressRequestIsAcceptedOnlyForAKnownAccountAndItsOwnAddress() {
        val derived = ByteArray(20) { 1 }
        for (wallet in listOf(true, false)) {
            for (account in listOf(null, -1, 0, 1, 2)) {
                for (address in listOf(null, derived.copyOf())) {
                    for (named in listOf(null, derived.copyOf(), ByteArray(20) { 9 }, ByteArray(19) { 1 })) {
                        val known = account != null && account in 0..1
                        val matches = named == null || !known || (named.size == 20 && address != null && named.contentEquals(address))
                        val verdict = RequestAcceptance.decideForAddress(wallet, account, 2, address, named)
                        val reasons = requestReasons(wallet, known, matches)
                        if (reasons == Islands.ACCEPT) {
                            assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
                        } else {
                            assertEquals(reasons, assertIs<Verdict.Refused>(verdict).reasons)
                        }
                    }
                }
            }
        }
    }

    /** A Bitcoin request is accepted only for one stored account that its claims name, and only when every wallet claim is one of its address paths. */
    @Test
    fun aPathRequestIsAcceptedOnlyForOneNamedAccountAndItsAddressPaths() {
        val walletFingerprint = 7
        val hardened = Int.MIN_VALUE
        // A claim is its fingerprint, its path's length and its first five child numbers, 0 past the end of the path.
        fun claim(fingerprint: Int, vararg path: Int): IntArray =
            intArrayOf(fingerprint, path.size) + IntArray(5) { path.getOrElse(it) { 0 } }
        fun expectPaths(reasons: Int, paths: IntArray, claims: IntArray) {
            val verdict = RequestAcceptance.decideForPaths(walletFingerprint, paths, claims)
            if (reasons == Islands.ACCEPT) {
                assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
            } else {
                assertEquals(reasons, assertIs<Verdict.Refused>(verdict).reasons)
            }
        }
        val accounts = intArrayOf(84 or hardened, hardened, hardened, 86 or hardened, hardened, hardened)
        val base = claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, 3) +
            claim(walletFingerprint, 84 or hardened, hardened, hardened, 1, 0) +
            claim(8, 86 or hardened, hardened, hardened, 9, 9)
        val allThreeReasons = Islands.DIFFERENT_WALLET or Islands.UNKNOWN_ACCOUNT or Islands.ADDRESS_MISMATCH

        expectPaths(Islands.ACCEPT, accounts, base)
        expectPaths(
            Islands.UNKNOWN_ACCOUNT,
            accounts,
            claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, 3) +
                claim(walletFingerprint, 86 or hardened, hardened, hardened, 0, 3),
        )
        expectPaths(Islands.UNKNOWN_ACCOUNT, accounts, claim(walletFingerprint, 49 or hardened, hardened, hardened, 0, 0))
        expectPaths(Islands.DIFFERENT_WALLET or Islands.UNKNOWN_ACCOUNT, accounts, claim(8, 84 or hardened, hardened, hardened, 0, 3))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened, 2, 0))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, hardened))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened, 0))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 49 or hardened, hardened, hardened, 0, 0))
        expectPaths(allThreeReasons, intArrayOf(84 or hardened, hardened), base)
        expectPaths(allThreeReasons, accounts, claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, 3).copyOf(6))
    }

    @Test
    fun aResponseIsAcceptedOnlyWhenEveryFactHoldsAndOtherwiseGivesItsReasons() {
        for (facts in 0 until 8) {
            val answers = facts and 1 != 0
            val verifies = facts and 2 != 0
            val paired = facts and 4 != 0
            val verdict = ResponseAcceptance.decide(
                answersThisRequest = answers,
                signatureVerifies = verifies,
                signerIsPairedAccount = paired,
            )
            if (answers && verifies && paired) {
                assertIs<Verdict.Accepted<ResponseAcceptance>>(verdict)
            } else {
                assertEquals(responseReasons(answers, verifies, paired), assertIs<Verdict.Refused>(verdict).reasons)
            }
        }
    }

    @Test
    fun aPairedSignatureKeepsItsValueAndTheAcceptanceOfItsResponse() {
        val accepted = assertIs<Verdict.Accepted<ResponseAcceptance>>(ResponseAcceptance.decide(true, true, true))
        val paired = PairedSignature.of(accepted.acceptance, byteArrayOf(1, 2, 3))
        assertSame(accepted.acceptance, paired.acceptance)
        assertContentEquals(byteArrayOf(1, 2, 3), paired.value)
    }

    /**
     * The constructors are private, so a token or a paired signature can be made only by the companion of its own class. This reads the
     * constructor modifiers and builds nothing by reflection; the compiler enforces the same rule for every other caller.
     */
    @Test
    fun theTokensHavePrivateConstructorsSoOnlyTheirFactoriesMakeThem() {
        for (type in listOf(RequestAcceptance::class.java, ResponseAcceptance::class.java, PairedSignature::class.java)) {
            // The compiler adds a synthetic constructor so that the companion can call the private one; source code cannot call it.
            val declared = type.declaredConstructors.filterNot { it.isSynthetic }
            assertTrue(declared.isNotEmpty(), type.name)
            assertTrue(declared.all { Modifier.isPrivate(it.modifiers) }, type.name)
        }
    }
}
