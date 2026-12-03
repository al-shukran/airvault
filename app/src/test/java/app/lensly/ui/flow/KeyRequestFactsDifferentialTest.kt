package app.lensly.ui.flow

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.lensly.core.ur.PathStep
import kotlin.random.Random
import kotlin.test.assertEquals
import org.junit.Test

/**
 * The island's decision of the account and the address of a Solana or Algorand request, against the rule that the request checks applied before the
 * island decided them. For each seed a random key list, path, address and wallet fact are drawn, and the island's reasons must be the bits of the rule:
 * the account is known when its path names a stored key, and the address matches when the request names none, the account is unknown, or the name
 * is the account's key.
 */
class KeyRequestFactsDifferentialTest {
    @Test
    fun solanaFactsMatchTheRuleForEverySeed() {
        for (n in 0 until SEEDS) {
            val random = Random(n)
            val keys = keysOf(random)
            val account = SolanaRequestCheck.accountIndexOf(solanaPathOf(random))
            val k = account?.let { keys.getOrNull(it) }
            val address = solanaAddressOf(random, k)
            val wallet = random.nextBoolean()

            val known = k != null
            val matches = k == null || address == null || address.contentEquals(k)
            assertFacts(n, wallet, known, matches, RequestAcceptance.decideForKeys(wallet, account, keys, address))
        }
    }

    @Test
    fun algorandFactsMatchTheRuleForEverySeed() {
        for (n in 0 until SEEDS) {
            val random = Random(n)
            val keys = keysOf(random)
            val account = AlgorandRequestCheck.accountIndexOf(algorandPathOf(random))
            val k = account?.let { keys.getOrNull(it) }
            val address = algorandAddressOf(random, k)
            val wallet = random.nextBoolean()

            val known = k != null
            val matches = k == null || address.isEmpty() || address == AlgoAddress.encode(k)
            assertFacts(n, wallet, known, matches, RequestAcceptance.decideForKeys(wallet, account, keys, AlgorandRequestCheck.namedKey(address)))
        }
    }

    /** The island's reasons must be exactly the bits of the rule for these facts, and ACCEPT (0) exactly when every fact holds. */
    private fun assertFacts(n: Int, wallet: Boolean, known: Boolean, matches: Boolean, verdict: Verdict<RequestAcceptance>) {
        val expected = (if (wallet) Islands.ACCEPT else Islands.DIFFERENT_WALLET) or
            (if (known) Islands.ACCEPT else Islands.UNKNOWN_ACCOUNT) or
            (if (matches) Islands.ACCEPT else Islands.ADDRESS_MISMATCH)
        assertEquals(expected, (verdict as? Verdict.Refused)?.reasons ?: Islands.ACCEPT, "seed $n")
    }

    /** Zero to four stored keys of 32 bytes each, as a wallet stores its Solana or Algorand accounts. */
    private fun keysOf(random: Random): List<ByteArray> = List(random.nextInt(MAX_KEYS + 1)) { random.nextBytes(KEY_BYTES) }

    /** An account number that a path names: one of the numbers a wallet of up to four accounts holds, or one far beyond them. */
    private fun accountOf(random: Random): Int = ACCOUNTS[random.nextInt(ACCOUNTS.size)]

    /** A Solana path, m/44'/501'/N', or a path that is not of that form: the wrong coin, an unhardened account, or one step short. */
    private fun solanaPathOf(random: Random): List<PathStep> {
        val account = accountOf(random)
        return when (random.nextInt(8)) {
            0 -> listOf(PathStep(44, true), PathStep(283, true), PathStep(account, true))
            1 -> listOf(PathStep(44, true), PathStep(501, true), PathStep(account, false))
            2 -> listOf(PathStep(44, true), PathStep(501, true))
            else -> listOf(PathStep(44, true), PathStep(501, true), PathStep(account, true))
        }
    }

    /** An Algorand path, m/44'/283'/N'/0/0, or a path that is not of that form: the wrong coin, an unhardened account, or one step short. */
    private fun algorandPathOf(random: Random): List<PathStep> {
        val account = accountOf(random)
        return when (random.nextInt(8)) {
            0 -> listOf(PathStep(44, true), PathStep(501, true), PathStep(account, true), PathStep(0, false), PathStep(0, false))
            1 -> listOf(PathStep(44, true), PathStep(283, true), PathStep(account, false), PathStep(0, false), PathStep(0, false))
            2 -> listOf(PathStep(44, true), PathStep(283, true), PathStep(account, true), PathStep(0, false))
            else -> listOf(PathStep(44, true), PathStep(283, true), PathStep(account, true), PathStep(0, false), PathStep(0, false))
        }
    }

    /** The key a Solana request names: none, a copy of [k] (the key of its account) when there is one, or 32 random bytes. */
    private fun solanaAddressOf(random: Random, k: ByteArray?): ByteArray? = when (random.nextInt(3)) {
        0 -> null
        1 -> k?.copyOf() ?: random.nextBytes(KEY_BYTES)
        else -> random.nextBytes(KEY_BYTES)
    }

    /**
     * The address an Algorand request names, as its text: none, the address of [k] (or of a random key when [k] is unknown), another key's address, or
     * a text that does not decode to a key in one way or another.
     */
    private fun algorandAddressOf(random: Random, k: ByteArray?): String {
        val own = k?.let { AlgoAddress.encode(it) } ?: AlgoAddress.encode(random.nextBytes(KEY_BYTES))
        return when (random.nextInt(7)) {
            0 -> ""
            1 -> own
            2 -> AlgoAddress.encode(random.nextBytes(KEY_BYTES))
            3 -> own.lowercase()
            4 -> own.dropLast(1) + (if (own.last() == 'A') 'B' else 'A')
            5 -> base32Chars(random, ADDRESS_LENGTH - 1)
            else -> "é" + base32Chars(random, ADDRESS_LENGTH - 1)
        }
    }

    /** [count] characters of the base32 alphabet that Algorand addresses are written in, drawn at random. */
    private fun base32Chars(random: Random, count: Int): String = String(CharArray(count) { BASE32[random.nextInt(BASE32.length)] })

    private companion object {
        const val SEEDS = 20_000
        const val KEY_BYTES = 32
        const val MAX_KEYS = 4
        const val ADDRESS_LENGTH = 58
        const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val ACCOUNTS = intArrayOf(0, 1, 2, 3, 4, 5, Int.MAX_VALUE)
    }
}
