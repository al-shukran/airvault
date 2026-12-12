package app.lumio.data.tx

import app.lumio.data.ETH
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** The spam heuristic, one case per pattern, and the cases where it must stay silent. */
class TxSpamTest {
    private val account = "0x" + "ab".repeat(20)
    private val hash = "0x" + "1a".repeat(32)
    private val usdc = "0x" + "ee".repeat(20)
    private val listedToken = "0x" + "aa".repeat(20)
    private val friend = "0x1234" + "a".repeat(32) + "9f9f"
    private val lookalike = "0x1234" + "b".repeat(32) + "9f9f"
    private val stranger = "0x5678" + "c".repeat(32) + "0a0a"
    private val testnet = NetworkId(Networks.evm(11155111), testnet = true)
    private val spam = TxSpam(isKnownToken = { _, contract -> contract == listedToken }, isCustomToken = { _, _ -> false })

    private fun token(
        from: String = stranger,
        amount: BigInteger = BigInteger.valueOf(1_000_000),
        contract: String = usdc,
        name: String = "USD Coin",
        symbol: String = "USDC",
        decimals: Int = 6,
        direction: TxDirection = TxDirection.IN,
        network: NetworkId = ETH,
    ): LumioTx = LumioTx(
        id = "EVM:1:$hash:$contract",
        network = network,
        account = account,
        hash = hash,
        timestampMs = 0L,
        asset = TxAsset(contract, symbol, name, decimals),
        amount = amount,
        direction = direction,
        fee = null,
        counterparty = from,
        status = TxStatus.CONFIRMED,
        confirmations = 100L,
        inputData = null,
        memo = null,
    )

    @Test
    fun theAccountsOwnPendingOrNotSentAlgorandOptInIsNeverSpam() {
        // Lumio writes its own Algorand send pending, with no fee yet, and a Not Sent one has none (#3355 review).
        val optIn = token(amount = BigInteger.ZERO, contract = "31566704", direction = TxDirection.SELF, network = app.lumio.data.provider.algorand.ALGORAND_MAINNET)
            .copy(counterparty = null, status = TxStatus.PENDING, confirmations = 0L)
        assertTrue(spam.reasons(optIn, emptySet()).isEmpty())
        assertTrue(spam.reasons(optIn.copy(status = TxStatus.FAILED), emptySet()).isEmpty())
        // A confirmed Algorand row with no fee is not the account's own: it is still judged.
        assertFalse(spam.reasons(optIn.copy(status = TxStatus.CONFIRMED, direction = TxDirection.IN), emptySet()).isEmpty())
    }

    @Test
    fun aListedTokenIsNotFlaggedForItsValueOrItsName() {
        assertTrue(spam.reasons(token(amount = BigInteger.ZERO, contract = listedToken), emptySet()).isEmpty())
        assertTrue(spam.reasons(token(amount = BigInteger.ONE, decimals = 18, contract = listedToken, name = "Visit claim.io"), setOf(friend)).isEmpty())
    }

    /** #3655: address poisoning often sends a listed token such as USDC, so the lookalike test runs for a listed token too. */
    @Test
    fun aLookalikeSenderOfAListedTokenIsFlagged() {
        assertEquals(setOf(SpamReason.LOOKALIKE), spam.reasons(token(from = lookalike, amount = BigInteger.ZERO, contract = listedToken), setOf(friend)))
        assertEquals(setOf(SpamReason.LOOKALIKE), spam.reasons(token(from = lookalike, contract = listedToken), setOf(friend)))
        assertTrue(spam.reasons(token(from = friend, contract = listedToken), setOf(friend)).isEmpty())
        assertTrue(spam.reasons(token(from = lookalike, contract = listedToken, direction = TxDirection.OUT), setOf(friend)).isEmpty())
    }

    @Test
    fun aNativeCoinIsNotFlaggedForItsValue() {
        val native = token(amount = BigInteger.ZERO).copy(asset = TxAsset(null, "ETH", "Ether", 18))

        assertTrue(spam.reasons(native, setOf(friend)).isEmpty())
    }

    /** #3655, the same pattern without a token: a coin received from a lookalike of a past counterparty is flagged. */
    @Test
    fun aLookalikeSenderOfANativeCoinIsFlagged() {
        val native = token(from = lookalike, amount = BigInteger.ZERO).copy(asset = TxAsset(null, "ETH", "Ether", 18))

        assertEquals(setOf(SpamReason.LOOKALIKE), spam.reasons(native, setOf(friend)))
    }

    @Test
    fun aTestnetTransferIsNeverSpam() {
        assertTrue(spam.reasons(token(amount = BigInteger.ZERO, network = testnet), emptySet()).isEmpty())
        assertTrue(spam.reasons(token(from = lookalike, network = testnet), setOf(friend)).isEmpty())
    }

    @Test
    fun aTokenTheOwnerAddedIsNotFlaggedForItsValueButItsLookalikeSenderIs() {
        val owned = TxSpam(isKnownToken = { _, _ -> false }, isCustomToken = { _, contract -> contract == usdc })

        assertTrue(owned.reasons(token(amount = BigInteger.ZERO), emptySet()).isEmpty())
        assertEquals(setOf(SpamReason.LOOKALIKE), owned.reasons(token(from = lookalike), setOf(friend)))
    }

    @Test
    fun aZeroValueTransferOfAnUnlistedTokenIsFlagged() {
        assertEquals(setOf(SpamReason.ZERO_VALUE), spam.reasons(token(amount = BigInteger.ZERO), emptySet()))
    }

    @Test
    fun aDustTransferIsFlaggedAndOneMillionthOfAWholeTokenIsNot() {
        val dust = token(amount = BigInteger.ONE, decimals = 18)
        val oneMillionth = token(amount = BigInteger.TEN.pow(12), decimals = 18)

        assertEquals(setOf(SpamReason.DUST), spam.reasons(dust, emptySet()))
        assertTrue(spam.reasons(oneMillionth, emptySet()).isEmpty())
    }

    @Test
    fun aLookalikeSenderIsFlaggedWhenItSendsAToken() {
        assertEquals(setOf(SpamReason.LOOKALIKE), spam.reasons(token(from = lookalike), setOf(friend)))
    }

    @Test
    fun theKnownAddressItselfIsNotALookalike() {
        assertTrue(spam.reasons(token(from = friend), setOf(friend)).isEmpty())
    }

    @Test
    fun aLookalikeIsNotFlaggedForATransferTheAccountSends() {
        assertFalse(spam.reasons(token(from = lookalike, direction = TxDirection.OUT), setOf(friend)).contains(SpamReason.LOOKALIKE))
    }

    @Test
    fun aNameWithALinkOrAClaimOrAVisitIsFlagged() {
        assertEquals(setOf(SpamReason.NAME), spam.reasons(token(name = "Visit uniswap.org to claim", symbol = "FREE"), emptySet()))
        assertEquals(setOf(SpamReason.NAME), spam.reasons(token(name = "Gift", symbol = "claim-now.io"), emptySet()))
        assertTrue(spam.reasons(token(name = "USD Coin", symbol = "USDC"), emptySet()).isEmpty())
    }

    /** A sender that looks like the account itself is flagged, whatever the case of either address: an explorer writes lower case, a wallet checksum case. */
    @Test
    fun aSenderThatLooksLikeTheAccountItselfIsFlagged() {
        val mine = token(from = "0xabab" + "c".repeat(32) + "abab", contract = listedToken).copy(account = "0xABAB" + "ab".repeat(16) + "ABAB")

        assertEquals(setOf(SpamReason.LOOKALIKE), spam.reasons(mine, emptySet()))
        assertTrue(spam.reasons(token(from = friend.uppercase().replace("0X", "0x"), contract = listedToken), setOf(friend)).isEmpty())
    }

    /** #3655: the rows of one read are judged oldest first, so a lookalike that the same read lists after the address it copies is flagged. */
    @Test
    fun aLookalikeIsFlaggedWhenTheAddressItCopiesIsAnEarlierRowOfTheSameRead() {
        val real = token(from = friend, contract = listedToken).copy(id = "real", timestampMs = 1_000L, blockNumber = 10L)
        val poison = token(from = lookalike, contract = listedToken).copy(id = "poison", timestampMs = 2_000L, blockNumber = 11L)

        assertEquals(setOf("poison"), spam.spamIds(listOf(poison, real)))
        // In the same block neither row can be shown to come first, so both are flagged.
        assertEquals(setOf("poison", "real"), spam.spamIds(listOf(poison.copy(timestampMs = 1_000L, blockNumber = 10L), real)))
    }

    @Test
    fun anOrdinaryTransferOfAnUnlistedTokenIsNotSpam() {
        assertFalse(spam.isSpam(token(), setOf(friend)))
    }
    /**
     * #3711: an Algorand asset that the account has opted in to counts as added, so its value and its name are not judged; the lookalike test still runs.
     * The opt-in is read per network: the same asset ID opted in to on another network adds nothing.
     */
    @Test
    fun anOptedInAlgorandAssetIsNotJudgedForItsValueOrNameButItsLookalikeSenderIs() {
        val mainnet = app.lumio.data.provider.algorand.ALGORAND_MAINNET
        val asset = "31566704"
        val row = token(amount = BigInteger.ZERO, contract = asset, name = "Visit claim", network = mainnet)
        val optedIn = setOf(mainnet to asset)

        assertEquals(setOf(SpamReason.ZERO_VALUE, SpamReason.NAME), spam.reasons(row, emptySet()))
        assertTrue(spam.reasons(row, emptySet(), optedIn).isEmpty())
        assertEquals(setOf(SpamReason.LOOKALIKE), spam.reasons(row.copy(counterparty = lookalike), setOf(friend), optedIn))
        assertEquals(setOf(SpamReason.ZERO_VALUE, SpamReason.NAME), spam.reasons(row, emptySet(), setOf(app.lumio.data.provider.algorand.ALGORAND_TESTNET to asset)))
        assertEquals(setOf(row.id), spam.spamIds(listOf(row)))
        assertTrue(spam.spamIds(listOf(row), optedIn).isEmpty())
    }
}
