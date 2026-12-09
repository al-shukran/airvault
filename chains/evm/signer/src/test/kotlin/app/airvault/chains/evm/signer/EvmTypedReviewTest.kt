package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.model.unaccounted
import app.lensly.core.registry.DenylistEntry
import app.lensly.core.registry.DenylistSeverity
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val OWNER = "0x0bf93ea5a1fa4ce3dd22c7ffd314462d3869777f"
private const val TYPED_SPENDER = "0x1111111111111111111111111111111111111111"
private const val TYPED_USDC = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
private const val TYPED_USDC_CHECKSUM = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
private const val TYPED_UNKNOWN_TOKEN = "0x2222222222222222222222222222222222222222"
private const val TYPED_MAX_UINT256 = "115792089237316195423570985008687907853269984665640564039457584007913129639935"
private const val TYPED_MAX_UINT160 = "1461501637330902918203684832716283019655932542975"
private const val PERMIT2 = "0x000000000022D473030F116dDEE9F6B43aC78BA3"
private const val TYPED_DAI = "0x6b175474e89094c44da98b954eedeac495271d0f"
private const val TYPED_DAI_CHECKSUM = "0x6B175474E89094C44Da98b954EedeAC495271d0F"
private const val UNREAD_PERMIT_CODE = "evm.unread-permit"
private const val UNREAD_PERMIT_TEXT = "Lensly cannot read this permit. It can let another address spend your tokens."
private const val UNREAD_PERMIT_TICK = "I understand Lensly cannot read this permit."
private const val PERMIT_WARNING = "A signed permit lets a spender move your tokens without a transaction. Scam sites use it to drain wallets."

/** The registry the typed review reads: Ethereum with USDC, and a denylist entry the tests choose. */
private val TYPED_REGISTRY = Registry(
    networks = listOf(NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)),
    tokens = listOf(TokenEntry(1, TYPED_USDC, "USDC", "USD Coin", 6), TokenEntry(1, TYPED_DAI, "DAI", "Dai Stablecoin", 18)),
)

private val TYPED_PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))

/** An ERC-2612 Permit for [OWNER] on [chainId] for [value] of [token], which is USDC unless the test names another contract. */
private fun permitJson(chainId: Long = 1, value: String = "1000000", token: String = TYPED_USDC, deadline: String = "1900000000"): String =
    """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
        """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
        """"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"Permit",""" +
        """"domain":{"name":"USD Coin","version":"2","chainId":$chainId,"verifyingContract":"$token"},""" +
        """"message":{"owner":"$OWNER","spender":"$TYPED_SPENDER","value":"$value","nonce":"0","deadline":"$deadline"}}"""

/** The approved Batch fixture: a domain named Sample Batch, a `uint256[]` named items holding [items], and two amounts and a deadline. */
private fun batchJson(items: String = "[]"): String =
    """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
        """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
        """"Batch":[{"name":"owner","type":"address"},{"name":"items","type":"uint256[]"},{"name":"amounts","type":"uint256[]"},""" +
        """{"name":"deadline","type":"uint256"}]},"primaryType":"Batch",""" +
        """"domain":{"name":"Sample Batch","version":"1","chainId":1,"verifyingContract":"0x1111111111111111111111111111111111111111"},""" +
        """"message":{"owner":"$OWNER","items":$items,"amounts":["25000000","1000000"],"deadline":"1900000000"}}"""

/** A Permit2 PermitSingle of USDC for [amount], with a memo member the Permit2 layout does not have. */
private fun permitSingleWithMemoJson(amount: String): String =
    """{"types":{"PermitSingle":[{"name":"details","type":"PermitDetails"},{"name":"spender","type":"address"},""" +
        """{"name":"sigDeadline","type":"uint256"},{"name":"memo","type":"string"}],""" +
        """"PermitDetails":[{"name":"token","type":"address"},{"name":"amount","type":"uint160"},""" +
        """{"name":"expiration","type":"uint48"},{"name":"nonce","type":"uint48"}]},""" +
        """"primaryType":"PermitSingle","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
        """"message":{"details":{"token":"$TYPED_USDC","amount":"$amount","expiration":"1900000000","nonce":"0"},""" +
        """"spender":"$TYPED_SPENDER","sigDeadline":"1900000000","memo":"hi"}}"""

/** A Permit2 signature transfer of USDC for [amount] that only [TYPED_SPENDER] can submit: the spender is part of what is signed. */
private fun permitTransferFromJson(amount: String = "1000000"): String =
    """{"types":{"PermitTransferFrom":[{"name":"permitted","type":"TokenPermissions"},{"name":"spender","type":"address"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}],""" +
        """"TokenPermissions":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}]},""" +
        """"primaryType":"PermitTransferFrom","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
        """"message":{"permitted":{"token":"$TYPED_USDC","amount":"$amount"},"spender":"$TYPED_SPENDER",""" +
        """"nonce":"0","deadline":"1900000000"}}"""

/** The batch form of [permitTransferFromJson] with two tokens. */
private fun permitBatchTransferFromJson(): String =
    """{"types":{"PermitBatchTransferFrom":[{"name":"permitted","type":"TokenPermissions[]"},{"name":"spender","type":"address"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}],""" +
        """"TokenPermissions":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}]},""" +
        """"primaryType":"PermitBatchTransferFrom","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
        """"message":{"permitted":[{"token":"$TYPED_USDC","amount":"5"},{"token":"$TYPED_USDC","amount":"6"}],""" +
        """"spender":"$TYPED_SPENDER","nonce":"0","deadline":"1900000000"}}"""

/** A DAI-style Permit for [OWNER] that sets [allowed] for [TYPED_SPENDER] until [expiry]. It has no amount: allowed = true grants every token. */
private fun daiPermitJson(allowed: Boolean = true, expiry: String = "1900000000"): String =
    """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
        """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
        """"Permit":[{"name":"holder","type":"address"},{"name":"spender","type":"address"},{"name":"nonce","type":"uint256"},""" +
        """{"name":"expiry","type":"uint256"},{"name":"allowed","type":"bool"}]},"primaryType":"Permit",""" +
        """"domain":{"name":"Dai Stablecoin","version":"1","chainId":1,"verifyingContract":"$TYPED_DAI"},""" +
        """"message":{"holder":"$OWNER","spender":"$TYPED_SPENDER","nonce":"0","expiry":"$expiry","allowed":$allowed}}"""

/** The witness struct of the Permit2 witness fixtures: an order the spender must fill. Its type and member names are free. */
private const val WITNESS_TYPE = """"Order":[{"name":"swapper","type":"address"},{"name":"minimumOut","type":"uint256"}]"""
private const val WITNESS_VALUE = """"witness":{"swapper":"$OWNER","minimumOut":"777"}"""

/** A Permit2 witness transfer (UniswapX) of USDC for [amount], with one [WITNESS_TYPE] witness. */
private fun permitWitnessTransferFromJson(amount: String): String =
    """{"types":{"PermitWitnessTransferFrom":[{"name":"permitted","type":"TokenPermissions"},{"name":"spender","type":"address"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"},{"name":"witness","type":"Order"}],""" +
        """"TokenPermissions":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}],$WITNESS_TYPE},""" +
        """"primaryType":"PermitWitnessTransferFrom","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
        """"message":{"permitted":{"token":"$TYPED_USDC","amount":"$amount"},"spender":"$TYPED_SPENDER",""" +
        """"nonce":"0","deadline":"1900000000",$WITNESS_VALUE}}"""

/** The batch form of [permitWitnessTransferFromJson]: two USDC amounts, [first] and [second]. */
private fun permitBatchWitnessTransferFromJson(first: String, second: String): String =
    """{"types":{"PermitBatchWitnessTransferFrom":[{"name":"permitted","type":"TokenPermissions[]"},{"name":"spender","type":"address"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"},{"name":"witness","type":"Order"}],""" +
        """"TokenPermissions":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}],$WITNESS_TYPE},""" +
        """"primaryType":"PermitBatchWitnessTransferFrom","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
        """"message":{"permitted":[{"token":"$TYPED_USDC","amount":"$first"},{"token":"$TYPED_USDC","amount":"$second"}],""" +
        """"spender":"$TYPED_SPENDER","nonce":"0","deadline":"1900000000",$WITNESS_VALUE}}"""

/** A Permit2 PermitBatch allowance of USDC for 5 and 6. */
private fun permitBatchJson(): String =
    """{"types":{"PermitBatch":[{"name":"details","type":"PermitDetails[]"},{"name":"spender","type":"address"},""" +
        """{"name":"sigDeadline","type":"uint256"}],""" +
        """"PermitDetails":[{"name":"token","type":"address"},{"name":"amount","type":"uint160"},""" +
        """{"name":"expiration","type":"uint48"},{"name":"nonce","type":"uint48"}]},""" +
        """"primaryType":"PermitBatch","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
        """"message":{"details":[{"token":"$TYPED_USDC","amount":"5","expiration":"1900000000","nonce":"0"},""" +
        """{"token":"$TYPED_USDC","amount":"6","expiration":"1900000000","nonce":"0"}],""" +
        """"spender":"$TYPED_SPENDER","sigDeadline":"1900000000"}}"""

/** A message of primary type [primaryType] that matches no permit layout Lensly reads: an owner, an operator and a flag. */
private fun unreadPermitJson(primaryType: String): String =
    """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"},""" +
        """{"name":"verifyingContract","type":"address"}],""" +
        """"$primaryType":[{"name":"owner","type":"address"},{"name":"operator","type":"address"},{"name":"approved","type":"bool"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"$primaryType",""" +
        """"domain":{"name":"Collection","chainId":1,"verifyingContract":"$TYPED_UNKNOWN_TOKEN"},""" +
        """"message":{"owner":"$OWNER","operator":"$TYPED_SPENDER","approved":true,"nonce":"0","deadline":"1900000000"}}"""

/** An ERC-2612 Permit of USDC for [value], with a memo member the Permit layout does not have. */
private fun permitWithMemoJson(value: String): String =
    """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
        """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
        """"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"},{"name":"memo","type":"string"}]},""" +
        """"primaryType":"Permit","domain":{"name":"USD Coin","version":"2","chainId":1,"verifyingContract":"$TYPED_USDC"},""" +
        """"message":{"owner":"$OWNER","spender":"$TYPED_SPENDER","value":"$value","nonce":"0","deadline":"1900000000","memo":"hi"}}"""

/** An ERC-2612 Permit of USDC for [OWNER] whose domain names no chain, so the signature is valid on every chain. */
private fun chainlessPermitJson(): String =
    """{"types":{"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
        """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"Permit",""" +
        """"domain":{"name":"USD Coin","version":"2","verifyingContract":"$TYPED_USDC"},""" +
        """"message":{"owner":"$OWNER","spender":"$TYPED_SPENDER","value":"1000000","nonce":"0","deadline":"1900000000"}}"""

/** A typed message that is not a permit: a Mail struct under a domain with no verifying contract. */
private fun mailJson(contents: String = "Hello"): String =
    """{"types":{"Mail":[{"name":"from","type":"address"},{"name":"contents","type":"string"},{"name":"amount","type":"uint256"}]},""" +
        """"primaryType":"Mail","domain":{"name":"Mailer","chainId":1},""" +
        """"message":{"from":"$OWNER","contents":"$contents","amount":"42"}}"""

private const val TYPED_RECIPIENT = "0x6666666666666666666666666666666666666666"

/**
 * An EIP-3009 authorization of type [primaryType] that moves [value] USDC from [from] to [TYPED_RECIPIENT] through its `to` member, of
 * [token] (USDC unless the test names another contract).
 */
private fun transferWithAuthorizationJson(
    primaryType: String = "TransferWithAuthorization",
    from: String = OWNER,
    value: String = "1000000",
    token: String = TYPED_USDC,
): String =
    """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
        """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
        """"$primaryType":[{"name":"from","type":"address"},{"name":"to","type":"address"},{"name":"value","type":"uint256"},""" +
        """{"name":"validAfter","type":"uint256"},{"name":"validBefore","type":"uint256"},{"name":"nonce","type":"bytes32"}]},""" +
        """"primaryType":"$primaryType",""" +
        """"domain":{"name":"USD Coin","version":"2","chainId":1,"verifyingContract":"$token"},""" +
        """"message":{"from":"$from","to":"$TYPED_RECIPIENT","value":"$value","validAfter":"1800000000","validBefore":"1900000000",""" +
        """"nonce":"0x${"11".repeat(32)}"}}"""

/** An EIP-3009 TransferWithAuthorization that lacks its `validBefore` member, so its layout is not read. */
private fun transferWithAuthorizationNoValidBeforeJson(): String =
    """{"types":{"TransferWithAuthorization":[{"name":"from","type":"address"},{"name":"to","type":"address"},""" +
        """{"name":"value","type":"uint256"},{"name":"validAfter","type":"uint256"},{"name":"nonce","type":"bytes32"}]},""" +
        """"primaryType":"TransferWithAuthorization","domain":{"name":"USD Coin","chainId":1,"verifyingContract":"$TYPED_USDC"},""" +
        """"message":{"from":"$OWNER","to":"$TYPED_RECIPIENT","value":"1000000","validAfter":"0","nonce":"0x${"11".repeat(32)}"}}"""

private const val TRANSFER_AUTHORIZATION_CODE = "evm.transfer-authorization"
private const val TRANSFER_AUTHORIZATION_TEXT =
    "This signature can move tokens with no transaction from you. Check who gets them and how many before you sign."
private const val TRANSFER_AUTHORIZATION_TICK = "I understand this signature can move tokens."

/** A message that holds [TYPED_RECIPIENT] as the `receiver` of a struct inside an array. */
private fun nestedRecipientJson(): String =
    """{"types":{"Orders":[{"name":"items","type":"Item[]"}],"Item":[{"name":"receiver","type":"address"},{"name":"amount","type":"uint256"}]},""" +
        """"primaryType":"Orders","domain":{"name":"Shop","chainId":1},""" +
        """"message":{"items":[{"receiver":"$OWNER","amount":"1"},{"receiver":"$TYPED_RECIPIENT","amount":"2"}]}}"""

/** A message whose bytes20 member holds the bytes of [TYPED_RECIPIENT]: it is not an address. */
private fun bytes20LookalikeJson(): String =
    """{"types":{"Note":[{"name":"tag","type":"bytes20"}]},"primaryType":"Note","domain":{"name":"Shop","chainId":1},""" +
        """"message":{"tag":"$TYPED_RECIPIENT"}}"""

private fun typedRequest(json: String, chainId: Long? = 1): ParsedRequest = EvmRequestParser.parsedOf(
    EthSignRequest(
        requestId = null,
        signData = json.toByteArray(Charsets.UTF_8),
        dataType = DataType.TYPED_DATA,
        chainId = chainId,
        derivationPath = TYPED_PATH,
        sourceFingerprint = null,
        address = null,
        origin = "dapp.example",
    ),
)

private fun typedReview(json: String, registry: Registry = TYPED_REGISTRY, chainId: Long = 1): Review {
    val result = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
        .review(typedRequest(json, chainId), sender = OWNER)
    val review = assertIs<EvmReviewResult.Ok>(result).review
    assertTrue(review.unaccounted().isEmpty(), "every decoded field is shown: ${review.unaccounted()}")
    return review
}

/** The note of a row whose signed text holds a character outside basic Latin. */
private const val BASIC_LATIN_NOTE = "Has letters or marks outside basic Latin. Other text can look the same."

/** The row of [label] in the section [heading]. */
private fun rowOf(review: Review, heading: String, label: String): ReviewRow =
    review.sections.single { it.heading == heading }.rows.single { it.label == label }

class EvmTypedReviewTest {
    /** #2937: an EIP-3009 authorization shows From, To, Amount, Valid After and Valid Before, and a DANGER that needs its tick. */
    @Test
    fun anEip3009AuthorizationShowsItsSummaryAndADangerThatNeedsItsTick() {
        for (primaryType in listOf("TransferWithAuthorization", "ReceiveWithAuthorization")) {
            val review = typedReview(transferWithAuthorizationJson(primaryType = primaryType))

            assertEquals(primaryType, review.title)
            assertEquals(
                listOf("From", "To", "Amount", "Valid After", "Valid Before"),
                review.sections.single { it.heading == "Summary" }.rows.map { it.label },
                primaryType,
            )
            assertEquals(OWNER, rowOf(review, "Summary", "From").value.text().lowercase())
            assertEquals(TYPED_RECIPIENT, rowOf(review, "Summary", "To").value.text())
            assertEquals("1 USDC", rowOf(review, "Summary", "Amount").value.text())
            assertEquals(FieldPath("eip712.value"), rowOf(review, "Summary", "Amount").field)
            assertEquals("15 Jan 2027, 08:00:00 UTC", rowOf(review, "Summary", "Valid After").value.text())
            assertEquals("17 Mar 2030, 17:46:40 UTC", rowOf(review, "Summary", "Valid Before").value.text())
            val warning = review.warnings.single()
            assertEquals(Danger.DANGER, warning.level)
            assertEquals(TRANSFER_AUTHORIZATION_CODE, warning.code)
            assertEquals(TRANSFER_AUTHORIZATION_TEXT, warning.message)
            assertEquals(TRANSFER_AUTHORIZATION_TICK, warning.acknowledge)
        }
    }

    /** The largest amount moves once: it is shown as an amount, never as an unlimited approval, and the one DANGER is the authorization's. */
    @Test
    fun anEip3009AuthorizationOfTheLargestAmountIsNotAnApproval() {
        val review = typedReview(transferWithAuthorizationJson(value = TYPED_MAX_UINT256))

        assertTrue(!rowOf(review, "Summary", "Amount").value.text().startsWith("Unlimited"))
        assertEquals(listOf(TRANSFER_AUTHORIZATION_CODE), review.warnings.map { it.code })
    }

    /** A token the registry does not hold shows the raw amount and raises the registry warning beside the DANGER. */
    @Test
    fun anEip3009AuthorizationOfAnUnknownTokenShowsTheRawAmount() {
        val review = typedReview(transferWithAuthorizationJson(token = TYPED_UNKNOWN_TOKEN))

        assertEquals("1000000 (decimals unknown)", rowOf(review, "Summary", "Amount").value.text())
        assertTrue(review.warnings.any { it.code == TRANSFER_AUTHORIZATION_CODE && it.level == Danger.DANGER })
        assertTrue(review.warnings.any { it.code == "evm.registry" }, "the registry warning names the unknown token: ${review.warnings}")
    }

    /** An authorization whose layout Lensly does not read still carries the DANGER; no summary is guessed. */
    @Test
    fun anEip3009AuthorizationWithNoKnownLayoutStillWarns() {
        val review = typedReview(transferWithAuthorizationNoValidBeforeJson())

        assertTrue(review.sections.none { it.heading == "Summary" })
        val warning = review.warnings.single()
        assertEquals(TRANSFER_AUTHORIZATION_CODE, warning.code)
        assertEquals(TRANSFER_AUTHORIZATION_TICK, warning.acknowledge)
    }

    /** The summary's From row names the message's sender. The account the request is signed for stays the first From row, in Request. */
    @Test
    fun anEip3009FromOfAnotherAccountNeverTakesThePlaceOfTheSigner() {
        val review = typedReview(transferWithAuthorizationJson(from = TYPED_SPENDER))

        assertEquals(TYPED_SPENDER, rowOf(review, "Summary", "From").value.text())
        assertEquals(OWNER, rowOf(review, "Request", "From").value.text().lowercase())
        assertEquals(OWNER, review.sections.flatMap { it.rows }.first { it.label == "From" }.value.text().lowercase())
    }

    @Test
    fun aPermitIsReviewedWithItsTokenSpenderAmountDeadlineAndDomain() {
        val review = typedReview(permitJson())

        assertEquals("Permit", review.title)
        assertEquals("Typed data (EIP-712)", rowOf(review, "Request", "Type").value.text())
        assertEquals("\"USD Coin\"", rowOf(review, "Domain", "Name").value.text())
        assertEquals("\"2\"", rowOf(review, "Domain", "Version").value.text())
        assertEquals("1 (Ethereum)", rowOf(review, "Domain", "Chain ID").value.text())
        assertEquals("USD Coin (USDC) $TYPED_USDC_CHECKSUM", rowOf(review, "Summary", "Token").value.text())
        assertEquals(TYPED_SPENDER, rowOf(review, "Summary", "Spender").value.text())
        assertEquals("1 USDC", rowOf(review, "Summary", "Amount").value.text())
        assertEquals("17 Mar 2030, 17:46:40 UTC", rowOf(review, "Summary", "Deadline").value.text())
        assertTrue(review.warnings.isEmpty())
    }

    @Test
    fun aPermit2SignatureTransferShowsItsRealSpenderNeverAnyone() {
        val single = typedReview(permitTransferFromJson())
        val batch = typedReview(permitBatchTransferFromJson())

        assertEquals(TYPED_SPENDER, rowOf(single, "Summary", "Spender").value.text())
        assertEquals(TYPED_SPENDER, rowOf(batch, "Summary", "Spender").value.text())
        for (review in listOf(single, batch)) {
            assertTrue(review.sections.flatMap { it.rows }.none { "Anyone" in it.value.text() }, "no row says anyone may submit")
        }
    }

    @Test
    fun aPartyEntryMatchesTheSpenderOfAnErc2612PermitAndOfAPermit2SignatureTransfer() {
        val registry = TYPED_REGISTRY.withDenylist(
            listOf(DenylistEntry(party = TYPED_SPENDER, severity = DenylistSeverity.BLOCK, reason = "Known drainer.")),
        )

        for (json in listOf(permitJson(), permitTransferFromJson(), permitSingleWithMemoJson("5"))) {
            val result = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
                .review(typedRequest(json), sender = OWNER)
            assertEquals("Known drainer.", assertIs<EvmReviewResult.Refused>(result).reason, json.take(40))
        }
        // Control: a different spender reviews as before.
        val other = registry.withDenylist(
            listOf(DenylistEntry(party = "0x3333333333333333333333333333333333333333", severity = DenylistSeverity.BLOCK, reason = "No.")),
        )
        assertTrue(typedReview(permitJson(), other).warnings.isEmpty())
    }

    @Test
    fun aPartyEntryMatchesAnyAddressValueOfTheMessageAtAnyDepth() {
        val registry = TYPED_REGISTRY.withDenylist(
            listOf(DenylistEntry(party = TYPED_RECIPIENT, severity = DenylistSeverity.BLOCK, reason = "Known drainer.")),
        )

        for (json in listOf(transferWithAuthorizationJson(), nestedRecipientJson())) {
            val result = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
                .review(typedRequest(json), sender = OWNER)
            assertEquals("Known drainer.", assertIs<EvmReviewResult.Refused>(result).reason, json.take(60))
        }
        // A bytes20 member that holds the same bytes is not an address.
        assertTrue(typedReview(bytes20LookalikeJson(), registry).warnings.isEmpty())
    }

    @Test
    fun anUnlimitedPermitWarnsAgainstAnUnlimitedApprovalAsItDoesToday() {
        val review = typedReview(permitJson(value = TYPED_MAX_UINT256))

        assertTrue(rowOf(review, "Summary", "Amount").value.text().startsWith("Unlimited"))
        val warning = review.warnings.single()
        assertEquals("Unlimited approval: this contract can spend all your USDC", warning.message)
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(FieldPath("eip712.value"), warning.field)
        assertEquals("I understand this approval is unlimited.", warning.acknowledge)
    }

    @Test
    fun aPermitWithAnExtraMemberStillWarnsAgainstAnUnlimitedApproval() {
        val review = typedReview(permitWithMemoJson(value = TYPED_MAX_UINT256))

        assertTrue(rowOf(review, "Summary", "Amount").value.text().startsWith("Unlimited"))
        val warning = review.warnings.single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("Unlimited approval: this contract can spend all your USDC", warning.message)
    }

    @Test
    fun aPermit2WithAnExtraMemberStillWarnsAgainstAnUnlimitedApproval() {
        val review = typedReview(permitSingleWithMemoJson(amount = TYPED_MAX_UINT160))

        assertTrue(rowOf(review, "Summary", "Amount").value.text().startsWith("Unlimited"))
        val warning = review.warnings.single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("Unlimited approval: this contract can spend all your USDC", warning.message)
    }

    @Test
    fun aPermitOnTheWarnDenylistShowsItsReasonAndNeedsItsCheck() {
        val registry = TYPED_REGISTRY.withDenylist(
            listOf(DenylistEntry(primaryType = "Permit", severity = DenylistSeverity.WARN, reason = PERMIT_WARNING)),
        )

        val review = typedReview(permitJson(), registry)

        val denylist = review.warnings.single()
        assertEquals(PERMIT_WARNING, denylist.message)
        assertEquals(Danger.DANGER, denylist.level)
        assertEquals("I understand this request matches a known-dangerous request.", denylist.acknowledge)
    }

    @Test
    fun aTypedMessageThatIsNotAPermitIsShownFieldByFieldWithNoSummaryOrWarning() {
        val review = typedReview(mailJson())

        assertEquals("Mail", review.title)
        assertEquals("\"Mailer\"", rowOf(review, "Domain", "Name").value.text())
        assertEquals("1 (Ethereum)", rowOf(review, "Domain", "Chain ID").value.text())
        assertEquals(OWNER, rowOf(review, "Message", "from (address)").value.text().lowercase())
        assertEquals("\"Hello\"", rowOf(review, "Message", "contents (string)").value.text())
        assertEquals("42", rowOf(review, "Message", "amount (uint256)").value.text())
        assertTrue(review.sections.none { it.heading == "Summary" }, "no summary is guessed for a message that is not a permit")
        assertTrue(review.warnings.isEmpty())
    }

    /**
     * The review shows the primary type in its title and summary as it is. That is only true because every type name is an identifier
     * (letters, digits, underscore, one colon): a name with an invisible or reordering character never reaches the review, it is refused.
     */
    @Test
    fun aPrimaryTypeThatCouldBeHiddenOrReorderedIsRefusedNotShown() {
        val names = listOf(
            "Permit\u202Eevil", // right-to-left override
            "Permit\u200Bx", // zero-width space
            "Permit" + "\u0301".repeat(100), // stacked combining marks
        )
        for (name in names) {
            val result = EvmReviewBuilder(TYPED_REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) })
                .review(typedRequest(permitJson().replace("\"Permit\"", "\"$name\"")), sender = OWNER)

            assertEquals("This typed data does not match the types it declares.", assertIs<EvmReviewResult.Refused>(result).reason, name)
        }
    }

    @Test
    fun aPrintablePrimaryTypeIsTheTitleAndNamedInTheSummary() {
        val review = typedReview(mailJson())

        assertEquals("Mail", review.title)
        assertEquals("Signs typed data of type Mail.", review.summary.filterIsInstance<SummaryPart.Text>().single().text)
    }

    /** U+E0001 is a language tag. It draws nothing, so the string reads "Hello" while the signed bytes hold more: the string shows its bytes. */
    @Test
    fun aTypedStringWithAnInvisibleTagCharacterShowsItsBytes() {
        val row = rowOf(typedReview(mailJson(contents = "Hello" + String(Character.toChars(0xE0001)))), "Message", "contents (string)")

        assertEquals("0x48656c6c6ff3a08081", row.value.text())
        assertEquals(listOf("Not printable"), row.notes)
    }

    /**
     * A no-break space, a Hangul filler and a variation selector draw nothing or only blank space, so "Hello" with one reads like "Hello"
     * or "Hello world" while the signed bytes differ: the string shows its UTF-8 bytes with the note, never the same row as without it.
     */
    @Test
    fun aStringWithACharacterThatDrawsNothingIsShownAsHex() {
        val without = rowOf(typedReview(mailJson(contents = "Helloworld")), "Message", "contents (string)")
        assertEquals("\"Helloworld\"", without.value.text())
        assertEquals(emptyList(), without.notes)
        for (codePoint in listOf(0x00A0, 0x3164, 0xFE0F)) {
            val text = "Hello" + String(Character.toChars(codePoint)) + "world"
            val row = rowOf(typedReview(mailJson(contents = text)), "Message", "contents (string)")
            val hex = "0x" + text.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

            assertEquals(hex, row.value.text(), "U+" + codePoint.toString(16))
            assertEquals(listOf("Not printable"), row.notes, "U+" + codePoint.toString(16))
            assertTrue(row.value.text() != without.value.text())
        }
    }

    /** (b) A printable string that reads like the hex form of a non-printable one shows in quotes and no note, so the two never match. */
    @Test
    fun aPrintableStringShownInQuotesDiffersFromANonPrintableOneShownAsHex() {
        val printable = rowOf(typedReview(mailJson(contents = "0x01 (not printable)")), "Message", "contents (string)")
        val nonPrintable = rowOf(typedReview(mailJson(contents = "\\u0001")), "Message", "contents (string)")

        assertEquals("\"0x01 (not printable)\"", printable.value.text())
        assertEquals(emptyList(), printable.notes)
        assertEquals("0x01", nonPrintable.value.text())
        assertEquals(listOf("Not printable"), nonPrintable.notes)
    }

    /** (a) An empty array shows a "(none)" row under its heading, on the array's field path, and the row is read as "items, none". */
    @Test
    fun anEmptyArrayShowsANoneRowOnItsFieldPath() {
        val rows = typedReview(batchJson(items = "[]")).sections.single { it.heading == "Message" }.rows

        val heading = rows.single { it.label == "items (uint256[])" }
        val none = rows[rows.indexOf(heading) + 1]
        assertEquals("(none)", none.label)
        assertEquals(null, none.value)
        assertEquals(heading.depth + 1, none.depth)
        assertEquals(FieldPath("eip712.items"), none.field)
        assertEquals("items, none", none.spokenLabel)
    }

    /** A filled array shows no "(none)" row, and its items are shown as before. */
    @Test
    fun aFilledArrayShowsNoNoneRow() {
        val rows = typedReview(batchJson(items = """["7"]""")).sections.single { it.heading == "Message" }.rows

        assertTrue(rows.none { it.label == "(none)" })
        assertEquals("7", rows[rows.indexOf(rows.single { it.label == "items (uint256[])" }) + 1].value.text())
    }

    /** (c) A deadline is shown to the second, and the second before a whole minute is shown too. */
    @Test
    fun aDeadlineIsShownToTheSecond() {
        assertEquals("17 Mar 2030, 17:46:39 UTC", rowOf(typedReview(permitJson(deadline = "1899999999")), "Summary", "Deadline").value.text())
        assertEquals("17 Mar 2030, 17:46:40 UTC", rowOf(typedReview(permitJson()), "Summary", "Deadline").value.text())
    }

    /** #2083: the last second the formatter writes is a date, and the next one, which made it throw, is shown as its number. */
    @Test
    fun aDeadlineAfterTheLastWritableSecondIsShownAsItsNumber() {
        assertEquals(
            "31 Dec +999999999, 23:59:59 UTC",
            rowOf(typedReview(permitJson(deadline = "31556889832780799")), "Summary", "Deadline").value.text(),
        )
        assertEquals(
            "31556889832780800 (not a date)",
            rowOf(typedReview(permitJson(deadline = "31556889832780800")), "Summary", "Deadline").value.text(),
        )
    }

    @Test
    fun aPermitOnAContractTheRegistryLacksShowsTheRawAmountAndWarns() {
        val review = typedReview(permitJson(token = TYPED_UNKNOWN_TOKEN))

        assertEquals("Unknown token $TYPED_UNKNOWN_TOKEN", rowOf(review, "Summary", "Token").value.text())
        assertEquals("1000000 (decimals unknown)", rowOf(review, "Summary", "Amount").value.text())
        val warning = review.warnings.single()
        assertEquals(Danger.CAUTION, warning.level)
        assertEquals("This contract is not in Lensly's token registry, so Lensly cannot check its name or decimals.", warning.message)
        assertEquals("I have checked the chain ID and the contract.", warning.acknowledge)
    }

    @Test
    fun aPermitOnTheBlockDenylistIsRefusedWithItsReason() {
        val registry = TYPED_REGISTRY.withDenylist(
            listOf(DenylistEntry(primaryType = "Permit", severity = DenylistSeverity.BLOCK, reason = "Blocked permit.")),
        )

        val result = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
            .review(typedRequest(permitJson()), sender = OWNER)

        assertEquals("Blocked permit.", assertIs<EvmReviewResult.Refused>(result).reason)
    }

    @Test
    fun chainlessTypedDataIsCheckedAgainstTheDenylistEntryOfAnotherChain() {
        val registry = TYPED_REGISTRY.withDenylist(
            listOf(DenylistEntry(chainId = 137, primaryType = "Permit", severity = DenylistSeverity.WARN, reason = PERMIT_WARNING)),
        )

        val result = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
            .review(typedRequest(chainlessPermitJson(), chainId = null), sender = OWNER)

        val denylist = assertIs<EvmReviewResult.Ok>(result).review.warnings.single { it.message == PERMIT_WARNING }
        assertEquals(Danger.DANGER, denylist.level)
    }

    @Test
    fun chainlessTypedDataUnderAnotherRequestChainIsCheckedAgainstTheDenylistEntryOfEveryChain() {
        val registry = TYPED_REGISTRY.withDenylist(
            listOf(DenylistEntry(chainId = 137, primaryType = "Permit", severity = DenylistSeverity.WARN, reason = PERMIT_WARNING)),
        )

        val result = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
            .review(typedRequest(chainlessPermitJson(), chainId = 1), sender = OWNER)

        val denylist = assertIs<EvmReviewResult.Ok>(result).review.warnings.single { it.message == PERMIT_WARNING }
        assertEquals(Danger.DANGER, denylist.level)
    }

    @Test
    fun aChainlessDomainUnderAnotherRequestChainShowsAnyChainAndIsReadOnTheRequestChain() {
        val review = typedReview(chainlessPermitJson(), chainId = 1)

        assertEquals(NetworkLabel("Any Chain", testnet = false, detail = null), review.network)
        assertEquals(ChainId("eip155:1"), review.chain)
        assertTrue(review.warnings.any { it.code == "evm.typed.chain" && it.level == Danger.CAUTION })
    }

    @Test
    fun aTypedDomainOnAnotherChainThanTheRequestIsSignableAndItsChainIsNamed() {
        val result = EvmReviewBuilder(TYPED_REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) })
            .review(typedRequest(permitJson(chainId = 1), chainId = 10143), sender = OWNER)

        val review = assertIs<EvmReviewResult.Ok>(result).review
        assertTrue((review.facts + review.sections.flatMap { it.rows }).any { it.label.startsWith("Signature for Chain 1 (") })
    }

    @Test
    fun aTypedDomainOnAnotherChainThanTheRequestIsReadOnItsOwnChain() {
        // The request names Arbitrum One, but the domain names Ethereum. The network, the addresses and the token come from Ethereum.
        val registry = Registry(
            networks = listOf(
                NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
                NetworkEntry(42161, "Arbitrum One", "ETH", 18, FeeModel.L1, "Arbiscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
            ),
            tokens = listOf(
                TokenEntry(1, TYPED_USDC, "USDC", "USD Coin", 6),
                TokenEntry(42161, TYPED_USDC, "USDC.e", "Bridged USDC", 6),
            ),
        )

        val review = assertIs<EvmReviewResult.Ok>(
            EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) })
                .review(typedRequest(permitJson(chainId = 1), chainId = 42161), sender = OWNER),
        ).review

        assertEquals("Ethereum", review.network.name)
        assertEquals(ChainId("eip155:1"), review.chain)
        assertEquals(ChainId("eip155:1"), (rowOf(review, "Summary", "Spender").value as DisplayValue.Address).chain)
        assertEquals("USD Coin (USDC) $TYPED_USDC_CHECKSUM", rowOf(review, "Summary", "Token").value.text())
        assertEquals("1 USDC", rowOf(review, "Summary", "Amount").value.text())
    }

    @Test
    fun aChainlessPermitDoesNotResolveItsTokenOnMainnetAndShowsTheRawAmount() {
        // The domain names no chain, so the signature is valid on every chain. USDC is not looked up on chain 1, where the request is read.
        val result = EvmReviewBuilder(TYPED_REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) })
            .review(typedRequest(chainlessPermitJson(), chainId = null), sender = OWNER)

        val review = assertIs<EvmReviewResult.Ok>(result).review
        assertEquals("Unknown token $TYPED_USDC_CHECKSUM", rowOf(review, "Summary", "Token").value.text())
        assertEquals("1000000 (decimals unknown)", rowOf(review, "Summary", "Amount").value.text())
        assertTrue(review.warnings.any { it.message.startsWith("This contract is not in Lensly's token registry") })
    }

    @Test
    fun aQuoteInsideATypedStringIsEscapedSoTheValueEndsAtItsClosingQuote() {
        val review = typedReview(mailJson(contents = "Approve 1 USDC\\\" and send 100 USDC"))

        assertEquals("\"Approve 1 USDC\\\" and send 100 USDC\"", rowOf(review, "Message", "contents (string)").value.text())
    }

    @Test
    fun aStringAndTheSameStringWithATrailingQuoteShowDifferently() {
        val plain = rowOf(typedReview(mailJson(contents = "x")), "Message", "contents (string)").value.text()
        val withQuote = rowOf(typedReview(mailJson(contents = "x\\\"")), "Message", "contents (string)").value.text()

        assertEquals("\"x\"", plain)
        assertEquals("\"x\\\"\"", withQuote)
        assertTrue(plain != withQuote)
    }

    @Test
    fun aLatinOnlyStringHasNoNote() {
        val row = rowOf(typedReview(mailJson(contents = "Hello, world 1.0")), "Message", "contents (string)")

        assertEquals("\"Hello, world 1.0\"", row.value.text())
        assertEquals(emptyList(), row.notes)
    }

    @Test
    fun aStringWithACombiningMarkHasTheNote() {
        val row = rowOf(typedReview(mailJson(contents = "Cafe\u0301")), "Message", "contents (string)")

        assertEquals("\"Cafe\u0301\"", row.value.text())
        assertEquals(listOf(BASIC_LATIN_NOTE), row.notes)
    }

    /** "Pay" with the Cyrillic a, U+0430, reads like the Latin word but is other signed text. */
    @Test
    fun aStringWithACyrillicLetterHasTheNote() {
        val row = rowOf(typedReview(mailJson(contents = "P\u0430y")), "Message", "contents (string)")

        assertEquals("\"P\u0430y\"", row.value.text())
        assertEquals(listOf(BASIC_LATIN_NOTE), row.notes)
    }

    @Test
    fun aDomainNameOutsideBasicLatinHasTheNote() {
        val latin = rowOf(typedReview(mailJson()), "Domain", "Name")
        val row = rowOf(typedReview(mailJson().replace("\"Mailer\"", "\"M\u0430iler\"")), "Domain", "Name")

        assertEquals(emptyList(), latin.notes)
        assertEquals("\"M\u0430iler\"", row.value.text())
        assertEquals(listOf(BASIC_LATIN_NOTE), row.notes)
    }

    /** A string shown as hex shows no letters that could look like others, so it carries only the not-printable note. */
    @Test
    fun aNotPrintableStringHasOnlyTheNotPrintableNote() {
        val row = rowOf(typedReview(mailJson(contents = "caf\u00e9" + String(Character.toChars(0xE0001)))), "Message", "contents (string)")

        assertEquals("0x636166c3a9f3a08081", row.value.text())
        assertEquals(listOf("Not printable"), row.notes)
    }

    @Test
    fun aSaltStringThatIsNotPrintableCarriesTheNote() {
        val json = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"},""" +
            """{"name":"salt","type":"string"}],"Mail":[{"name":"from","type":"address"},{"name":"contents","type":"string"},""" +
            """{"name":"amount","type":"uint256"}]},"primaryType":"Mail",""" +
            """"domain":{"name":"Mailer","chainId":1,"salt":"\u0001"},""" +
            """"message":{"from":"$OWNER","contents":"Hello","amount":"42"}}"""
        val row = rowOf(typedReview(json), "Domain", "Salt")

        assertEquals("0x01", row.value.text())
        assertEquals(listOf("Not printable"), row.notes)
    }

    /** #1948: a DAI-style permit has no amount. allowed = true grants every token, so it carries the unlimited warning on that field. */
    @Test
    fun aDaiPermitThatAllowsWarnsAgainstAnUnlimitedApproval() {
        val review = typedReview(daiPermitJson(allowed = true))

        val summary = review.sections.single { it.heading == "Summary" }.rows
        assertEquals(listOf("Token", "Spender", "Allowed", "Expiry"), summary.map { it.label })
        assertEquals("Dai Stablecoin (DAI) $TYPED_DAI_CHECKSUM", rowOf(review, "Summary", "Token").value.text())
        assertEquals(TYPED_SPENDER, rowOf(review, "Summary", "Spender").value.text())
        assertEquals("Yes, unlimited", rowOf(review, "Summary", "Allowed").value.text())
        assertEquals(FieldPath("eip712.allowed"), rowOf(review, "Summary", "Allowed").field)
        assertEquals("17 Mar 2030, 17:46:40 UTC", rowOf(review, "Summary", "Expiry").value.text())
        val warning = review.warnings.single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("evm.unlimited-approval", warning.code)
        assertEquals("Unlimited approval: this contract can spend all your DAI", warning.message)
        assertEquals(FieldPath("eip712.allowed"), warning.field)
        assertEquals("I understand this approval is unlimited.", warning.acknowledge)
        assertTrue(review.warnings.none { it.code == UNREAD_PERMIT_CODE })
    }

    @Test
    fun aDaiPermitThatDoesNotAllowHasNoWarning() {
        val review = typedReview(daiPermitJson(allowed = false))

        assertEquals(listOf("Token", "Spender", "Allowed", "Expiry"), review.sections.single { it.heading == "Summary" }.rows.map { it.label })
        assertEquals("No", rowOf(review, "Summary", "Allowed").value.text())
        assertTrue(review.warnings.isEmpty(), "no warning: ${review.warnings}")
    }

    /** The DAI contract reads expiry 0 as no expiry; a 1970 date would read as already expired. */
    @Test
    fun aDaiPermitWithExpiryZeroSaysNoExpiry() {
        assertEquals("No expiry", rowOf(typedReview(daiPermitJson(expiry = "0")), "Summary", "Expiry").value.text())
    }

    @Test
    fun aPermit2WitnessTransferWithTheMaximumAmountWarnsAndShowsItsWitness() {
        val review = typedReview(permitWitnessTransferFromJson(amount = TYPED_MAX_UINT256))

        assertEquals("USD Coin (USDC) $TYPED_USDC_CHECKSUM", rowOf(review, "Summary", "Token").value.text())
        assertEquals(TYPED_SPENDER, rowOf(review, "Summary", "Spender").value.text())
        assertTrue(rowOf(review, "Summary", "Amount").value.text().startsWith("Unlimited"))
        assertEquals("17 Mar 2030, 17:46:40 UTC", rowOf(review, "Summary", "Deadline").value.text())
        val warning = review.warnings.single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("evm.unlimited-approval", warning.code)
        assertEquals("Unlimited approval: this contract can spend all your USDC", warning.message)
        assertEquals(FieldPath("eip712.permitted.amount"), warning.field)
        assertEquals("I understand this approval is unlimited.", warning.acknowledge)
        assertWitnessRows(review)
    }

    @Test
    fun aPermit2WitnessTransferWithAnOrdinaryAmountHasNoWarning() {
        val review = typedReview(permitWitnessTransferFromJson(amount = "1000"))

        assertEquals("USD Coin (USDC) $TYPED_USDC_CHECKSUM", rowOf(review, "Summary", "Token").value.text())
        assertEquals("0.001 USDC", rowOf(review, "Summary", "Amount").value.text())
        assertTrue(review.warnings.isEmpty(), "no warning: ${review.warnings}")
        assertWitnessRows(review)
    }

    @Test
    fun aPermit2BatchWitnessTransferWithAMaximumAmountWarns() {
        val review = typedReview(permitBatchWitnessTransferFromJson(first = "5", second = TYPED_MAX_UINT256))

        assertEquals(TYPED_SPENDER, rowOf(review, "Summary", "Spender").value.text())
        assertEquals("0.000005 USDC", rowOf(review, "Summary", "Amount 1").value.text())
        assertTrue(rowOf(review, "Summary", "Amount 2").value.text().startsWith("Unlimited"))
        val warning = review.warnings.single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("evm.unlimited-approval", warning.code)
        assertEquals(FieldPath("eip712.permitted[1].amount"), warning.field)
        assertEquals("I understand this approval is unlimited.", warning.acknowledge)
        assertWitnessRows(review)
    }

    /** Each member of the witness is a row of the message tree, on its own field path. */
    private fun assertWitnessRows(review: Review) {
        val rows = review.sections.single { it.heading == "Message" }.rows
        assertTrue(rows.any { it.label == "witness (Order)" })
        assertEquals(OWNER, rowOf(review, "Message", "swapper (address)").value.text().lowercase())
        assertEquals(FieldPath("eip712.witness.swapper"), rowOf(review, "Message", "swapper (address)").field)
        assertEquals("777", rowOf(review, "Message", "minimumOut (uint256)").value.text())
        assertEquals(FieldPath("eip712.witness.minimumOut"), rowOf(review, "Message", "minimumOut (uint256)").field)
    }

    @Test
    fun aPermitLenslyCannotReadIsADangerThatNeedsItsTick() {
        val review = typedReview(unreadPermitJson("PermitForAll"))

        assertTrue(review.sections.none { it.heading == "Summary" }, "no summary is guessed for a permit Lensly cannot read")
        assertEquals(TYPED_SPENDER, rowOf(review, "Message", "operator (address)").value.text().lowercase())
        assertEquals("true", rowOf(review, "Message", "approved (bool)").value.text())
        val warning = review.warnings.single { it.code == UNREAD_PERMIT_CODE }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(UNREAD_PERMIT_TEXT, warning.message)
        assertEquals(UNREAD_PERMIT_TICK, warning.acknowledge)
        val checks = review.checkLabels().toSet()
        assertTrue(UNREAD_PERMIT_TICK in checks)
        assertNull(Approval.of(review, checks - UNREAD_PERMIT_TICK, "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, checks, "wallet", 0, ByteArray(0)))
    }

    @Test
    fun anyPrimaryTypeNamedPermitInAnyCaseWithNoKnownLayoutWarns() {
        // "Permit" here declares neither the ERC-2612 members nor the DAI ones.
        for (name in listOf("batchPERMIT", "Permit", "permit", "SignedPermitAction")) {
            val review = typedReview(unreadPermitJson(name))

            val warning = review.warnings.single { it.code == UNREAD_PERMIT_CODE }
            assertEquals(Danger.DANGER, warning.level, name)
            assertEquals(UNREAD_PERMIT_TEXT, warning.message, name)
            assertEquals(UNREAD_PERMIT_TICK, warning.acknowledge, name)
        }
    }

    @Test
    fun aKnownPermitLayoutNeverCarriesTheCannotReadWarning() {
        val known = listOf(
            permitJson(),
            permitSingleWithMemoJson("5"),
            permitBatchJson(),
            permitTransferFromJson(),
            permitBatchTransferFromJson(),
        )
        for (json in known) {
            val review = typedReview(json)

            assertTrue(review.sections.any { it.heading == "Summary" }, json.take(60))
            assertTrue(review.warnings.none { it.code == UNREAD_PERMIT_CODE }, json.take(60))
            assertTrue(review.warnings.isEmpty(), "a limited amount has no warning: ${json.take(60)}")
        }
    }
}
