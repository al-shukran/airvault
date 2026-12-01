package app.lensly.app.sign

import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.EvmKey
import app.lensly.core.wallet.toHex
import kotlin.random.Random
import kotlin.test.assertEquals
import org.junit.Test
import org.web3j.crypto.Keys

/**
 * The island's decision of an EVM sign request equals the rule that [SignPipeline] applied before the island decided it: the key of the
 * path, its address and the named address, compared as text in either letter case. Each seed draws a wallet, a path, the addresses the
 * wallet derives and the address the request names, and every case is one the decoder can produce or one a text form of an address can take.
 */
class EvmRequestFactsDifferentialTest {

    @Test
    fun theIslandDecidesWhatTheMnemonicRuleDecidedForEverySeed() {
        repeat(SEEDS) { seed ->
            val random = Random(seed)
            val count = ACCOUNT_COUNTS[random.nextInt(ACCOUNT_COUNTS.size)]
            val path = pathFor(random)
            val walletMatches = random.nextBoolean()
            val texts = HashMap<Pair<Int, Int>, String>()
            val addressAt = { account: Int, index: Int -> texts.getOrPut(account to index) { addressText(random) } }
            // The rule before the island: the key the path names in the wallet, the address derived for it, and the comparison.
            val found = EvmKey.of(path, count)
            val foundAddress = found?.let { addressAt(it.account, it.index) }
            val named = namedFor(random, foundAddress)
            val matches = named == null || foundAddress == null || ("0x" + named.toHex()).equals(foundAddress, ignoreCase = true)
            val verdict = RequestAcceptance.decideForAddress(
                walletMatches = walletMatches,
                account = EvmKey.numberOf(path),
                accountCount = count,
                address = foundAddress?.let(::addressBytes),
                named = named,
            )
            assertEquals(bitsOf(walletMatches, found != null, matches), bitsOf(verdict), "seed $seed, path $path, count $count")
        }
    }

    @Test
    fun theIslandDecidesWhatTheSingleKeyRuleDecidedForEverySeed() {
        repeat(SEEDS) { seed ->
            val random = Random(seed)
            val address = addressText(random)
            val found = addressBytes(address)
            val named = when (random.nextInt(3)) {
                0 -> found ?: random.nextBytes(ADDRESS_BYTES)
                1 -> random.nextBytes(ADDRESS_BYTES)
                else -> found?.let(::flipLastByte) ?: random.nextBytes(ADDRESS_BYTES)
            }
            // The rule before the island: the requested address against the wallet's one address, as text in either letter case.
            val matches = ("0x" + named.toHex()).equals(address, ignoreCase = true)
            assertEquals(matches, found?.contentEquals(named) == true, "seed $seed, address $address")
            val verdict = RequestAcceptance.decideForAddress(
                walletMatches = true,
                account = 0,
                accountCount = 1,
                address = found,
                named = named,
            )
            assertEquals(bitsOf(walletMatches = true, known = true, matches = matches), bitsOf(verdict), "seed $seed, address $address")
        }
    }

    /** The reasons a request with these facts is refused for, which the island sets exactly: none when all three hold. */
    private fun bitsOf(walletMatches: Boolean, known: Boolean, matches: Boolean): Int =
        (if (walletMatches) Islands.ACCEPT else Islands.DIFFERENT_WALLET) or
            (if (known) Islands.ACCEPT else Islands.UNKNOWN_ACCOUNT) or
            (if (matches) Islands.ACCEPT else Islands.ADDRESS_MISMATCH)

    private fun bitsOf(verdict: Verdict<RequestAcceptance>): Int = when (verdict) {
        is Verdict.Accepted -> Islands.ACCEPT
        is Verdict.Refused -> verdict.reasons
    }

    /** The address the request names: none, the derived address, random bytes, or the derived address with its last byte changed. */
    private fun namedFor(random: Random, foundAddress: String?): ByteArray? {
        val found = foundAddress?.let(::addressBytes)
        return when (random.nextInt(4)) {
            0 -> null
            1 -> found ?: random.nextBytes(ADDRESS_BYTES)
            2 -> random.nextBytes(ADDRESS_BYTES)
            else -> found?.let(::flipLastByte) ?: random.nextBytes(ADDRESS_BYTES)
        }
    }

    private fun flipLastByte(address: ByteArray): ByteArray =
        address.copyOf().also { it[ADDRESS_BYTES - 1] = (it[ADDRESS_BYTES - 1].toInt() xor 1).toByte() }

    /**
     * An address text the wallet might derive or a request might carry: the checksummed text of random bytes in a form that the rule
     * accepts, or one that it does not (a wrong length, a non-hexadecimal character, or none).
     */
    private fun addressText(random: Random): String {
        val digits = Keys.toChecksumAddress(random.nextBytes(ADDRESS_BYTES).toHex()).substring(2)
        val at = random.nextInt(digits.length)
        return when (random.nextInt(11)) {
            0 -> "0x$digits"
            1 -> "0x" + digits.lowercase()
            2 -> "0X" + digits.uppercase()
            3 -> "0x" + digits.dropLast(1)
            4 -> "0x$digits" + "0"
            5 -> "0x" + digits.replaceRange(at, at + 1, "g")
            6 -> "0x" + digits.replaceRange(at, at + 1, "ſ")
            7 -> "0x" + digits.replaceRange(at, at + 1, "K")
            8 -> "0x" + digits.replaceRange(at, at + 1, "İ")
            9 -> "0x" + digits.replaceRange(at, at + 1, "Ａ")
            else -> ""
        }
    }

    /**
     * An Ethereum path a request might carry: an account key or a BIP44 address key of a number that the wallet may or may not hold, and
     * the paths that are neither.
     */
    private fun pathFor(random: Random): List<PathStep> {
        val number = PATH_NUMBERS[random.nextInt(PATH_NUMBERS.size)]
        return when (random.nextInt(8)) {
            0 -> ledgerLive(number)
            1 -> bip44(number)
            2 -> path(44 to true, 60 to true, number.coerceAtLeast(1) to true, 0 to false, 1 to false)
            3 -> path(44 to true, 61 to true, 0 to true, 0 to false, 0 to false)
            4 -> path(44 to true, 60 to true, 0 to false, 0 to false, 0 to false)
            5 -> path(44 to true, 60 to true, 0 to true, 0 to false)
            6 -> path(44 to true, 60 to true, 0 to true, 0 to false, 0 to false, 0 to false)
            else -> path(44 to true, 60 to true, 0 to true, 1 to false, 0 to false)
        }
    }

    /** The steps of a path, each a number and whether it is hardened. */
    private fun path(vararg steps: Pair<Int, Boolean>): List<PathStep> = steps.map { (index, hardened) -> PathStep(index, hardened) }

    /** m/44'/60'/[account]'/0/0, the account key of account [account]. */
    private fun ledgerLive(account: Int): List<PathStep> = path(44 to true, 60 to true, account to true, 0 to false, 0 to false)

    /** m/44'/60'/0'/0/[index], the BIP44 address key. */
    private fun bip44(index: Int): List<PathStep> = path(44 to true, 60 to true, 0 to true, 0 to false, index to false)

    private companion object {
        const val SEEDS = 20_000
        const val ADDRESS_BYTES = 20
        val ACCOUNT_COUNTS = listOf(0, 1, 2, 3, 5)
        val PATH_NUMBERS = listOf(0, 1, 2, 3, 4, 5, Int.MAX_VALUE)
    }
}
