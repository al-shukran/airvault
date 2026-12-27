package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.checkLabels
import app.airvault.core.model.checked
import app.airvault.core.model.stopsSigning
import app.airvault.core.model.text
import app.airvault.core.model.unaccounted
import app.airvault.core.model.uncoveredCount
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.registry.DenylistCondition
import app.lensly.core.registry.DenylistEntry
import app.lensly.core.registry.DenylistSeverity
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyBinding
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.UniversalRouterSteps
import app.lensly.core.registry.Registry
import app.lensly.core.registry.StepVectors
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.registry.WhitelistEntry
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

private const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
private const val USDC_LOWER = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
private const val SPENDER = "0x1111111111111111111111111111111111111111"
private const val NFT = "0x2222222222222222222222222222222222222222"
private const val MULTICALL3 = "0xcA11bde05977b3631167028862bE2a173976CA11"
private const val PERMIT2_ADDRESS = "0x000000000022D473030F116dDEE9F6B43aC78BA3"
private const val FAKE_BATCH = "0x00000000000000000000000000000000DeaDBeef"
private const val SENDER = "0x3333333333333333333333333333333333333333"
private const val APPROVE_SELECTOR = "0x095ea7b3"
private const val UNLIMITED_WARNING = "Unlimited approval: this contract can spend all your USDC"
private const val SET_APPROVAL_WARNING = "Grants control of ALL your NFTs in this collection"
private const val UNKNOWN_WARNING =
    "Unknown contract call. Lensly does not read this call, so it cannot say what it does. Check the contract and the calldata before you sign."
private const val ACK_UNLIMITED = "I understand this approval is unlimited."
private const val ACK_ALL_NFTS = "I understand this grants control of all NFTs in this collection."
private const val ACK_FOREIGN_FROM = "I understand these tokens move out of another account."
private const val FOREIGN = "0x5555555555555555555555555555555555555555"
private const val ACK_UNKNOWN = "I understand Lensly cannot say what this call does."
private const val ACK_DENYLIST = "I understand this request matches a known-dangerous request."
private const val ACK_WHITELIST = "I have read what this call is approved to do."
private const val ACK_UPGRADE = "I accept that this proxy's code cannot be checked offline."
private const val IMPLEMENTATION = "0x4444444444444444444444444444444444444444"

/** The banner of a cancel of nonce 7 on Ethereum, word for word from the approved frame lensly-eth (#2807). */
private const val CANCEL_ETH_NONCE_7 = "Cancel of nonce 7. This sends 0 ETH to this same account. It can stop a pending transaction that uses " +
    "nonce 7, but only if this one confirms first."

private val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
private val PATH = listOf(
    PathStep(44, true),
    PathStep(60, true),
    PathStep(0, true),
    PathStep(0, false),
    PathStep(0, false),
)

private const val HYPE_SYSTEM = "0x2222222222222222222222222222222222222222"
private const val TOKEN_SYSTEM = "0x20000000000000000000000000000000000000c8"
private const val HYPE_NEAR_MISS = "0x2222222222222222222222222222222222222223"
private const val TOKEN_NEAR_MISS = "0x21000000000000000000000000000000000000c8"
private const val HYPEREVM_TOKEN = "0x1111111111111111111111111111111111111111"
/** USDT0 on HyperEVM, linked to HyperCore token 268 (0x10c), so its own system address is 0x2000...010c. */
private const val HYPEREVM_USDT0 = "0xb8ce59fc3717ada4c02eadf9682a9e934f625ebb"
/** A transaction names its contract in checksum form. */
private val HYPEREVM_USDT0_TX = org.web3j.crypto.Keys.toChecksumAddress(HYPEREVM_USDT0)
private const val USDT0_SYSTEM = "0x200000000000000000000000000000000000010c"
private const val HYPEREVM_UNLINKED = "0x3333333333333333333333333333333333333333"

/** HyperEVM mainnet (999) and testnet (998), as the registry names them. HYPEREVM_TOKEN is the one registered token. */
private val HYPEREVM_REGISTRY = Registry(
    networks = listOf(
        NetworkEntry(999, "HyperEVM", "HYPE", 18, FeeModel.L1, null, testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
        NetworkEntry(998, "HyperEVM Testnet", "HYPE", 18, FeeModel.L1, null, testnet = true, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
    ),
    tokens = listOf(
        TokenEntry(999, HYPEREVM_TOKEN, "HYT", "HyperEVM Test Token", 18),
        TokenEntry(999, HYPEREVM_USDT0, "USDT0", "USDT0", 6),
    ),
)

/** Monad testnet (10143), as the debug catalog names it, and Ethereum with USDC. */
private val REGISTRY = Registry(
    networks = listOf(
        NetworkEntry(10143, "Monad Testnet", "MON", 18, FeeModel.L1, "MonadVision", testnet = true, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
        NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
    ),
    tokens = listOf(TokenEntry(1, USDC_LOWER, "USDC", "USD Coin", 6), TokenEntry(1, WETH_ADDRESS, "WETH", "Wrapped Ether", 18)),
)

private fun builder(
    registry: Registry = REGISTRY,
    unknownCalls: UnknownCallPolicy = UnknownCallPolicy.REFUSE,
    proxyPolicy: ProxyPolicy = ProxyPolicy.DEFAULT,
) = EvmReviewBuilder(registry, { calldata, params -> AbiDecoder.decode(calldata, params) }, proxyPolicy, unknownCalls)

/** The parsed request of a legacy transaction to [to] with [data], as a wallet sends it. */
private fun txParsed(
    to: String,
    data: ByteArray,
    value: BigInteger = BigInteger.ZERO,
    chainId: Long = 1,
    txChainId: BigInteger = BigInteger.valueOf(chainId),
): ParsedRequest {
    val tx = UnsignedTx(
        type = TxType.LEGACY_EIP155,
        chainId = txChainId,
        nonce = BigInteger.valueOf(7),
        to = to,
        value = value,
        data = "0x" + data.toHex(),
        gasLimit = BigInteger.valueOf(60_000),
        gasPrice = BigInteger.valueOf(2_000_000_000),
        maxPriorityFeePerGas = null,
        maxFeePerGas = null,
    )
    val request = EthSignRequest(
        requestId = null,
        signData = tx.encode()!!,
        dataType = DataType.TRANSACTION,
        chainId = chainId,
        derivationPath = PATH,
        sourceFingerprint = null,
        address = null,
        origin = "dapp.example",
    )
    return EvmRequestParser.parsedOf(request)
}

/** The review of [parsed], which must show every field it decodes: the coverage check holds for every review this file builds. */
private fun reviewOf(parsed: ParsedRequest, builder: EvmReviewBuilder = builder()): Review {
    val review = assertIs<EvmReviewResult.Ok>(builder.review(parsed, SENDER)).review
    assertTrue(review.unaccounted().isEmpty(), "every decoded field is shown: ${review.unaccounted()}")
    return review
}

private fun refusalOf(parsed: ParsedRequest, builder: EvmReviewBuilder = builder()): EvmReviewResult.Refused =
    assertIs<EvmReviewResult.Refused>(builder.review(parsed, SENDER))

class EvmReviewTest {
    // The refusal names the rule only: neither chain ID, both read from the scanned request, reaches the text (#2021).
    @Test
    fun aChainMismatchRefusalNamesNoChainId() {
        val refused = refusalOf(txParsed(SPENDER, ByteArray(0), chainId = 1, txChainId = MAX_UINT256))

        assertEquals("The transaction and the request are for different chains.", refused.reason)
        assertFalse(refused.reason.any { it.isDigit() }, refused.reason)
    }

    @Test
    fun aNativeTransferOnMonadTestnetIsLabelledWithItsRegistryNetwork() {
        val review = reviewOf(txParsed(SPENDER, ByteArray(0), value = BigInteger("10000000000000000"), chainId = 10143))

        assertEquals(ChainId("eip155:10143"), review.chain)
        assertEquals(NetworkLabel("Monad Testnet", testnet = true, detail = "Chain ID 10143"), review.network)
        assertEquals("Send 0.01 MON from $SENDER to $SPENDER?", review.summary.text())
        assertTrue(review.warnings.isEmpty())
    }

    /** A transaction names its chain, so its header names the network and its chain ID exclusion says so (#2247). */
    @Test
    fun aTransactionKeepsTheHeaderChainIdReason() {
        val review = reviewOf(txParsed(SPENDER, ByteArray(0), value = BigInteger("10000000000000000")))

        assertNotEquals("Any Chain", review.network.name)
        assertEquals("the header names the network by its chain ID", review.coverage.excluded[FieldPath("evm.chainId")])
    }

    @Test
    fun anUnlimitedApprovalIsDangerAndNamesItsCheck() {
        val review = reviewOf(txParsed(USDC, ContractCall.Approve(SPENDER, MAX_UINT256).encode()!!))

        val warning = review.warnings.single { it.code == "evm.unlimited-approval" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(UNLIMITED_WARNING, warning.message)
        assertEquals(FieldPath("evm.data.value"), warning.field)
        assertEquals(ACK_UNLIMITED, warning.acknowledge)
    }

    @Test
    fun aLimitedApprovalIsNotWarnedAgainst() {
        val review = reviewOf(txParsed(USDC, ContractCall.Approve(SPENDER, BigInteger("1000000")).encode()!!))

        // Only an approval of 0 reads as a removal (#4083).
        assertEquals("Approves $SPENDER to spend 1 USDC.", review.summary.text())
        assertTrue(review.warnings.isEmpty())
    }

    /**
     * #2762 T3: the revoke Lumio builds, pinned byte for byte in Lumio's EvmRevokeTest (REVOKE_PAYLOAD): an EIP-1559 transaction to USDC of value 0
     * with approve(SPENDER, 0). Lensly reads it as a removal of the approval (#4083) and warns of nothing.
     */
    @Test
    fun lumiosRevokeReadsAsARemovalWithNoWarning() {
        val payload = "0x02f86d0107843b9aca0084b2d05e0083010d8894a0b86991c6218b36c1d19d4a2e9eb0ce3606eb4880b844" +
            "095ea7b3000000000000000000000000111111111111111111111111111111111111111100000000000000000000000000000000000000000000000000000000" +
            "00000000c0"
        val request = EthSignRequest(
            requestId = null,
            signData = Numeric.hexStringToByteArray(payload),
            dataType = DataType.TYPED_TRANSACTION,
            chainId = 1,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "Lumio",
        )

        val review = reviewOf(EvmRequestParser.parsedOf(request))

        assertEquals("Removes the approval of $SPENDER to spend USDC.", review.summary.text())
        assertTrue(review.warnings.isEmpty(), "warnings: ${review.warnings.map { it.message }}")
    }

    /** On a contract outside the token list, approve(spender, 0) can approve an NFT's token 0, so it is not worded as a removal (#4083). */
    @Test
    fun anApprovalOfZeroOnAnUnlistedContractIsNotReadAsARemoval() {
        val review = reviewOf(txParsed(NFT, ContractCall.Approve(SPENDER, BigInteger.ZERO).encode()!!))

        assertEquals("Approves $SPENDER for a token amount or an NFT token ID: 0.", review.summary.text())
        val warning = review.warnings.single { it.code == "evm.approval-token-or-nft" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("I understand this approval can let the spender take an NFT or tokens.", warning.acknowledge)
    }

    /** #4170: an NFT's token id can be a hash, as large as an unlimited allowance, so both warnings stand. */
    @Test
    fun anUnlimitedSizedNumberOnAnUnlistedContractStillWarnsThatItMayBeATokenId() {
        val review = reviewOf(txParsed(NFT, ContractCall.Approve(SPENDER, ContractCall.MAX_UINT256).encode()!!))

        assertEquals("approve (token or NFT)", review.title)
        assertEquals(
            listOf("evm.unlimited-approval", "evm.approval-token-or-nft"),
            review.warnings.map { it.code }.filter { it.startsWith("evm.unlimited") || it.startsWith("evm.approval-") },
        )
    }

    /** #4170: the number in an approve on an unlisted contract can be an NFT's token id, so it is warned and not stated as a spend. */
    @Test
    fun anApproveOnAnUnlistedContractWarnsThatTheNumberMayBeAnNftTokenId() {
        val review = reviewOf(txParsed(NFT, ContractCall.Approve(SPENDER, BigInteger.valueOf(1234)).encode()!!))

        assertEquals("approve (token or NFT)", review.title)
        assertEquals("Approves $SPENDER for a token amount or an NFT token ID: 1234.", review.summary.text())
        val arguments = review.sections.single { it.heading == "Arguments" }.rows
        assertEquals(listOf("spender", "amount or tokenId", ORIGIN_ROW), arguments.map { it.label })
        assertEquals("1234", arguments[1].value.text())
        val warning = review.warnings.single { it.code == "evm.approval-token-or-nft" }
        assertEquals(Danger.DANGER, warning.level)
        assertTrue("NFT token ID" in warning.message)
        assertEquals("I understand this approval can let the spender take an NFT or tokens.", warning.acknowledge)
    }

    @Test
    fun aSetApprovalForAllGrantIsDangerAndNamesItsCheck() {
        val review = reviewOf(txParsed(NFT, ContractCall.SetApprovalForAll(SPENDER, true).encode()!!))

        val grant = review.warnings.single { it.code == "evm.approval-for-all" }
        assertEquals(Danger.DANGER, grant.level)
        assertEquals(SET_APPROVAL_WARNING, grant.message)
        assertEquals(ACK_ALL_NFTS, grant.acknowledge)
        // The NFT contract is outside the token registry, so its check is named too.
        assertTrue(review.warnings.any { it.code == "evm.registry" && it.acknowledge != null })
    }

    private val DRAINER = "0x6666666666666666666666666666666666666666"

    private fun drainerRegistry(chainId: Long? = null) = REGISTRY.withDenylist(
        listOf(DenylistEntry(chainId = chainId, party = DRAINER, severity = DenylistSeverity.BLOCK, reason = "Known drainer.")),
    )

    @Test
    fun aPartyEntryRefusesACallThatNamesTheDrainerAsSpenderOperatorOrRecipient() {
        val reviewer = builder(drainerRegistry())
        val calls = listOf(
            USDC to ContractCall.Approve(DRAINER, BigInteger.valueOf(1000)),
            NFT to ContractCall.SetApprovalForAll(DRAINER, true),
            USDC to ContractCall.Transfer(DRAINER, BigInteger.ONE),
            NFT to ContractCall.SafeTransferFrom(SENDER, DRAINER, BigInteger.ONE),
        )

        for ((target, call) in calls) {
            assertEquals("Known drainer.", refusalOf(txParsed(target, call.encode()!!), reviewer).reason, call.name)
        }
    }

    private fun word(address: String): ByteArray = ByteArray(12) + Numeric.hexStringToByteArray(address)

    private fun selector(hex: String): ByteArray = Numeric.hexStringToByteArray(hex)

    @Test
    fun aPartyEntryRefusesCalldataThatDoesNotDecodeExactlyButNamesTheDrainerInAWord() {
        // Under the default policy these calls are refused as unreadable anyway. Under WARN they reach the denylist, which must still refuse.
        val reviewer = builder(drainerRegistry(), unknownCalls = UnknownCallPolicy.WARN)
        val one = ByteArray(31) + byteArrayOf(1)
        val dirtyUpperBytes = ByteArray(32) { 0xff.toByte() }.also { Numeric.hexStringToByteArray(DRAINER).copyInto(it, 12) }
        val calls = mapOf(
            "approve with a trailing byte" to selector("0x095ea7b3") + word(DRAINER) + one + byteArrayOf(1),
            "approve with dirty upper bytes" to selector("0x095ea7b3") + dirtyUpperBytes + one,
            "four-argument safeTransferFrom" to
                selector("0xb88d4fde") + word(SENDER) + word(DRAINER) + one + word(SPENDER) + ByteArray(32) + ByteArray(32),
            "ERC-1155 safeTransferFrom" to
                selector("0xf242432a") + word(SENDER) + word(DRAINER) + one + one + word(SPENDER) + ByteArray(32),
            "ERC-2612 permit" to
                selector("0xd505accf") + word(SENDER) + word(DRAINER) + one + one + ByteArray(32) + ByteArray(32) + ByteArray(32),
        )

        for ((name, data) in calls) {
            assertEquals("Known drainer.", refusalOf(txParsed(USDC, data), reviewer).reason, name)
        }
    }

    @Test
    fun aPartyEntryMatchesWholeWordsOnly() {
        // The drainer's 20 bytes sit across two words, and its last bytes trail the calldata as a partial word.
        val straddling = selector("0x095ea7b3") + ByteArray(32) + Numeric.hexStringToByteArray(DRAINER).copyOfRange(0, 10) +
            ByteArray(32 - 10)
        val partialWord = selector("0x095ea7b3") + ByteArray(32) + Numeric.hexStringToByteArray(DRAINER)

        for (data in listOf(straddling, partialWord)) {
            val result = builder(drainerRegistry(), unknownCalls = UnknownCallPolicy.WARN).review(txParsed(USDC, data), SENDER)
            assertTrue(result !is EvmReviewResult.Refused || result.reason != "Known drainer.")
        }
    }

    @Test
    fun aPartyEntryLeavesACallToAnotherAddressAndAContractOnlyEntryAsTheyWere() {
        val approveOther = ContractCall.Approve(SPENDER, BigInteger.valueOf(1000)).encode()!!

        assertIs<EvmReviewResult.Ok>(builder(drainerRegistry()).review(txParsed(USDC, approveOther), SENDER))
        // A contract entry still matches only the contract the call goes to, never a counterparty.
        val contractOnly = REGISTRY.withDenylist(
            listOf(DenylistEntry(chainId = 1, contract = DRAINER, severity = DenylistSeverity.BLOCK, reason = "Known drainer.")),
        )
        val approveDrainer = ContractCall.Approve(DRAINER, BigInteger.valueOf(1000)).encode()!!
        assertIs<EvmReviewResult.Ok>(builder(contractOnly).review(txParsed(USDC, approveDrainer), SENDER))
    }

    @Test
    fun aPartyEntryOfAnotherChainDoesNotMatch() {
        val approveDrainer = ContractCall.Approve(DRAINER, BigInteger.valueOf(1000)).encode()!!

        assertIs<EvmReviewResult.Ok>(builder(drainerRegistry(chainId = 10)).review(txParsed(USDC, approveDrainer), SENDER))
    }

    @Test
    fun aBlockDenylistMatchRefusesTheRequestWithItsReason() {
        val blocked = REGISTRY.withDenylist(
            listOf(DenylistEntry(chainId = 1, contract = NFT, severity = DenylistSeverity.BLOCK, reason = "Blocked collection.")),
        )

        val refused = refusalOf(txParsed(NFT, ContractCall.SetApprovalForAll(SPENDER, true).encode()!!), builder(blocked))

        assertEquals("Blocked collection.", refused.reason)
    }

    /** A BLOCK match on a call Lensly cannot decode, under the Warn policy, keeps the call's rows: the refusal shows its raw data. */
    @Test
    fun aBlockDenylistMatchOnAnUndecodedCallKeepsItsRows() {
        val blocked = REGISTRY.withDenylist(
            listOf(DenylistEntry(chainId = 1, contract = NFT, severity = DenylistSeverity.BLOCK, reason = "Blocked collection.")),
        )
        val calldata = Numeric.hexStringToByteArray("0xdeadbeef") + ByteArray(32) { 1 }

        val refused = refusalOf(txParsed(NFT, calldata), builder(blocked, unknownCalls = UnknownCallPolicy.WARN))

        assertEquals("Blocked collection.", refused.reason)
        assertEquals(listOf("Selector", "Calldata", "Calldata Hash (Keccak-256)"), refused.rows.map { it.label })
        assertEquals("0xdeadbeef", refused.rows.single { it.label == "Selector" }.value.text())
    }

    @Test
    fun aWarnDenylistMatchIsDangerAndNeedsItsCheck() {
        val warned = REGISTRY.withDenylist(
            listOf(
                DenylistEntry(
                    chainId = 1,
                    contract = USDC_LOWER,
                    selector = APPROVE_SELECTOR,
                    condition = DenylistCondition.UNLIMITED,
                    severity = DenylistSeverity.WARN,
                    reason = "A known drainer approval.",
                ),
            ),
        )

        val review = reviewOf(txParsed(USDC, ContractCall.Approve(SPENDER, MAX_UINT256).encode()!!), builder(warned))

        val denylist = review.warnings.single { it.code == "evm.denylist" }
        assertEquals(Danger.DANGER, denylist.level)
        assertEquals("A known drainer approval.", denylist.message)
        assertEquals(ACK_DENYLIST, denylist.acknowledge)
    }

    @Test
    fun aDecodedFieldNoRowShowsBlocksTheReview() {
        val unshown = Review(
            title = "Native Transfer",
            chain = ChainId("eip155:1"),
            network = NetworkLabel("Ethereum", testnet = false, detail = "Chain ID 1"),
            summary = emptyList(),
            facts = emptyList(),
            sections = emptyList(),
            warnings = emptyList(),
            coverage = Coverage(decoded = setOf(FieldPath("evm.value")), excluded = emptyMap()),
        )

        val checked = unshown.checked()

        assertEquals(Danger.BLOCK, checked.warnings.single().level)
        assertEquals("coverage", checked.warnings.single().code)
    }

    @Test
    fun aMulticallListsItsCallsAndWarnsOfTheUnlimitedApprovalInsideIt() {
        val approve = ContractCall.Approve(SPENDER, MAX_UINT256).encode()!!
        val call = InnerCall(
            target = USDC,
            allowFailure = false,
            value = null,
            calldata = approve,
            call = ContractCall.decode(approve),
            nested = null,
        )
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch))

        assertEquals("aggregate3", review.title)
        assertNotNull(review.sections.singleOrNull { it.heading == "Calls" })
        val unlimited = review.warnings.single { it.code == "evm.unlimited-approval" }
        assertEquals(FieldPath("evm.data.call[0].value"), unlimited.field)
        assertEquals(UNLIMITED_WARNING, unlimited.message)
    }

    @Test
    fun anUnknownCallIsRefusedWithItsRawDataUnderTheRefusePolicy() {
        val calldata = Numeric.hexStringToByteArray("0xdeadbeef") + ByteArray(32) { 1 }

        val refused = refusalOf(txParsed(NFT, calldata))

        assertEquals("Unknown Contract Call", refused.reason)
        assertEquals("0xdeadbeef", refused.rows.single { it.label == "Selector" }.value.text())
        assertNull(refused.rows.find { it.label == "Approved Implementation" })
        // The calldata after the selector is one word row, indented under the Calldata heading.
        assertEquals(1, refused.rows.count { it.depth == 1 })
    }

    @Test
    fun anUnknownCallIsDangerUnderTheWarnPolicyAndNamesItsCheck() {
        val calldata = Numeric.hexStringToByteArray("0xdeadbeef") + ByteArray(32) { 1 }

        val review = reviewOf(txParsed(NFT, calldata), builder(unknownCalls = UnknownCallPolicy.WARN))

        val unknown = review.warnings.single { it.code == "evm.unknown-call" }
        assertEquals(Danger.DANGER, unknown.level)
        assertEquals(UNKNOWN_WARNING, unknown.message)
        assertEquals(ACK_UNKNOWN, unknown.acknowledge)
        assertEquals(
            listOf("Selector", "Calldata", "Calldata Hash (Keccak-256)", ORIGIN_ROW),
            review.sections.single { it.heading == "Arguments" }.rows.map { it.label },
        )
    }

    /** The Calldata Hash of an undecoded call is the keccak256 of its whole calldata, shown in full, for comparison with Lumio. */
    @Test
    fun anUnknownCallShowsTheHashOfItsCalldata() {
        val calldata = Numeric.hexStringToByteArray("0xdeadbeef") + ByteArray(32) { 1 }

        val review = reviewOf(txParsed(NFT, calldata), builder(unknownCalls = UnknownCallPolicy.WARN))

        val hash = review.sections.single { it.heading == "Arguments" }.rows.single { it.label == "Calldata Hash (Keccak-256)" }
        assertEquals("0x" + Hash.sha3(calldata).toHex(), hash.value.text())
    }

    /** A claimed origin with a letter outside basic Latin (a Cyrillic a in "apple.com") can look like another origin, so its row says so (#2942). */
    @Test
    fun aClaimedOriginOutsideBasicLatinHasTheBasicLatinNote() {
        val origin = { o: String ->
            reviewOf(personalParsed("hi".toByteArray(), origin = o)).sections.flatMap { it.rows }.single { it.label == "Claimed by Request (Not Verified)" }
        }

        assertEquals(listOf("Has letters or marks outside basic Latin. Other text can look the same."), origin("\u0430pple.com").notes)
        assertEquals(listOf("Has letters or marks outside basic Latin. Other text can look the same."), origin("apple\u0301.com").notes)
        assertEquals(emptyList(), origin("apple.com").notes)
    }

    /** The origin is the request's word, so the builder ends each kind of review with its row, below every recipient and amount. */
    @Test
    fun anUnverifiedOriginIsLabelledAsAClaimAndEndsEveryKindOfReview() {
        val approve = ContractCall.Approve(SPENDER, BigInteger.ONE).encode()!!
        val inner = InnerCall(USDC, allowFailure = false, value = null, calldata = approve, call = ContractCall.decode(approve), nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(inner))!!
        val typed = """{"types":{"Tx":[{"name":"to","type":"address"}],"EIP712Domain":[{"name":"chainId","type":"uint256"}]},""" +
            """"primaryType":"Tx","domain":{"chainId":1},"message":{"to":"$SENDER"}}"""
        val typedRequest = EthSignRequest(null, typed.toByteArray(), DataType.TYPED_DATA, 1, PATH, null, null, "dapp.example")

        val reviews = listOf(
            reviewOf(txParsed(SPENDER, ByteArray(0))),
            reviewOf(personalParsed("hi".toByteArray())),
            reviewOf(EvmRequestParser.parsedOf(typedRequest)),
            reviewOf(txParsed(MULTICALL3, batch)),
            reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry())))),
        )

        for (review in reviews) {
            val rows = review.sections.flatMap { it.rows }
            assertEquals(ORIGIN_ROW, rows.last().label, review.title)
            assertEquals("dapp.example", rows.last().value.text())
            assertEquals(1, rows.count { it.label == ORIGIN_ROW })
            assertTrue(rows.none { it.label == "Origin" })
        }
    }

    @Test
    fun aWhitelistedCallShowsItsApprovedMeaningAndItsDecodedArguments() {
        val review = reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry()))))

        assertEquals("foo", review.title)
        val arguments = review.sections.single { it.heading == "Arguments" }.rows
        assertEquals("Moves the amount to the recipient.", arguments.single { it.label == "Approved Meaning" }.value.text())
        assertEquals("42", arguments.single { it.label == "amount (uint256)" }.value.text())
        val approved = review.warnings.single { it.code == "evm.whitelisted-call" }
        assertEquals(Danger.CAUTION, approved.level)
        assertEquals(ACK_WHITELIST, approved.acknowledge)
    }

    /**
     * The decode of a call the signed whitelist decides runs past its time budget: the review shows the time sentence, not the fallback, which
     * would call a valid call invalid (#2021). With the clock still, the decoder reads the same call.
     */
    @Test
    fun aCallWhoseDecodeRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val registry = REGISTRY.withWhitelist(listOf(fooEntry()))
        val slow = EvmReviewBuilder(registry, { calldata, params -> withMovingClock { AbiDecoder.decode(calldata, params) } })

        assertEquals(DECODE_TIME_UP, refusalOf(txParsed(NFT, fooCalldata()), slow).reason)
        val still = EvmReviewBuilder(registry, { calldata, params -> withStillClock { AbiDecoder.decode(calldata, params) } })
        assertEquals("foo", reviewOf(txParsed(NFT, fooCalldata()), still).title)
    }

    @Test
    fun anAddressArgumentOfAnApprovedCallIsAnAddressRow() {
        val review = reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry()))))

        val rows = review.sections.single { it.heading == "Arguments" }.rows
        assertEquals(DisplayValue.Address(review.chain, SPENDER), rows.single { it.label == "to (address)" }.value)
        assertIs<DisplayValue.Text>(rows.single { it.label == "amount (uint256)" }.value)
    }

    @Test
    fun anApprovedCallShowsItsSelectorAndEveryWordAfterItWithTheAmountInTheHeader() {
        val calldata = fooCalldata()

        val registry = REGISTRY.withWhitelist(listOf(fooEntry()))
        val review = reviewOf(txParsed(NFT, calldata, value = BigInteger("1000000000000000")), builder(registry))

        // The header already shows the amount the call sends, so the arguments do not repeat it.
        assertEquals("0.001 ETH", review.sections.first().rows.single { it.label == "Amount" }.value.text())
        val arguments = review.sections.single { it.heading == "Arguments" }.rows
        assertTrue(arguments.none { it.label == "Value" })
        assertEquals("0x" + calldata.copyOfRange(0, 4).toHex(), arguments.single { it.label == "Selector" }.value.text())
        assertEquals("0x" + calldata.copyOfRange(4, 36).toHex(), arguments.single { it.label == "Word 1" }.value.text())
        assertEquals("0x" + calldata.copyOfRange(36, 68).toHex(), arguments.single { it.label == "Word 2" }.value.text())
    }

    @Test
    fun anApprovedCallInsideAMulticallShowsItsOwnValueOnceInItsFlags() {
        val call = InnerCall(
            target = NFT,
            allowFailure = false,
            value = BigInteger("1000000000000000"),
            calldata = fooCalldata(),
            call = null,
            nested = null,
        )
        val batch = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(call))!!

        val review = reviewOf(
            txParsed(MULTICALL3, batch, value = BigInteger("1000000000000000")),
            builder(REGISTRY.withWhitelist(listOf(fooEntry()))),
        )

        // The call's value is what the batch sends, so the header amount equals it (the contract rejects a batch whose call values differ from the amount). The call's value shows once, in the batch's flags, and no row repeats it.
        assertEquals("0.001 ETH", review.sections.first().rows.single { it.label == "Amount" }.value.text())
        val rows = review.sections.single { it.heading == "Calls" }.rows
        assertEquals("0.001 ETH", rows.single { it.label == "value (uint256)" }.value.text())
        assertTrue(rows.none { it.label == "Value" })
    }

    @Test
    fun anAggregate3ValueBatchShowsEachStepWithItsOwnValue() {
        val batch = lidoBatch(MulticallShape.AGGREGATE3_VALUE, ONE_ETH, TWO_ETH)

        val review = reviewOf(txParsed(MULTICALL3, batch, value = THREE_ETH), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        assertEquals("3 ETH", review.sections.first().rows.single { it.label == "Amount" }.value.text())
        val lines = review.sections.single { it.heading == "Calls" }.rows.filter { it.label.startsWith("Stake ") }.map { it.label }
        assertEquals(listOf("Stake 1 ETH with Lido for stETH", "Stake 2 ETH with Lido for stETH"), lines)
    }

    @Test
    fun anAggregate3ValueBatchWhoseValuesDoNotAddUpToTheAmountIsRefused() {
        val batch = lidoBatch(MulticallShape.AGGREGATE3_VALUE, ONE_ETH, TWO_ETH)

        val refused = refusalOf(txParsed(MULTICALL3, batch, value = ONE_ETH), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        assertEquals(VALUE_MISMATCH, refused.reason)
    }

    @Test
    fun anAggregate3ValueBatchWhoseValuesWrapPast256BitsIsRefused() {
        // The values add up to 2^256 + 1, which wraps to 1 in 256 bits, the amount sent. Only an exact sum refuses the batch.
        val maxUint256 = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
        val batch = lidoBatch(MulticallShape.AGGREGATE3_VALUE, maxUint256, BigInteger.TWO)

        val refused = refusalOf(txParsed(MULTICALL3, batch, value = BigInteger.ONE), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        assertEquals(VALUE_MISMATCH, refused.reason)
    }

    @Test
    fun aNestedAggregate3ValueBatchWhoseValuesDoNotAddUpToItsValueIsRefused() {
        // The outer batch sends 1 ETH to Multicall3, which runs a nested batch of 1 ETH and 2 ETH: the nested values do not add up to 1 ETH.
        val stake = Numeric.hexStringToByteArray(lidoEntry().selector) + word(BigInteger.ZERO)
        val nestedCalls = listOf(ONE_ETH, TWO_ETH).map {
            InnerCall(target = LIDO, allowFailure = false, value = it, calldata = stake, call = null, nested = null)
        }
        val nestedBytes = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = nestedCalls)!!
        val outer = InnerCall(
            target = MULTICALL3,
            allowFailure = false,
            value = ONE_ETH,
            calldata = nestedBytes,
            call = null,
            nested = Multicall(deadline = null, calls = nestedCalls),
        )
        val batch = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(outer))!!

        val refused = refusalOf(txParsed(MULTICALL3, batch, value = ONE_ETH), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        assertEquals(VALUE_MISMATCH, refused.reason)
    }

    @Test
    fun anAggregate3BatchThatSendsAmountsShowsNoValueAndStrandsIt() {
        val batch = lidoBatch(MulticallShape.AGGREGATE3, null, null)

        val review = reviewOf(txParsed(MULTICALL3, batch, value = ONE_ETH), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        // Multicall3 calls each target with zero value, so no step stakes 1 ETH, and the review says the amount stays in Multicall3.
        val lines = review.sections.single { it.heading == "Calls" }.rows.filter { it.label.startsWith("Stake ") }.map { it.label }
        assertEquals(listOf("Stake 0 ETH with Lido for stETH", "Stake 0 ETH with Lido for stETH"), lines)
        assertEquals(Danger.DANGER, review.warnings.single { it.code == "evm.stranded-value" }.level)
    }

    /**
     * Multicall3 adds the call values of `aggregate3Value` unchecked, so anyone can take an amount left in it (#3649). The DANGER and its tick
     * say the amount can be taken by anyone, in the words of the failing-call caution, and never that it is lost or cannot be got back.
     */
    @Test
    fun theStrandedValueDangerAndItsTickSayAnyoneCanTakeTheAmount() {
        val review = reviewOf(txParsed(MULTICALL3, lidoBatch(MulticallShape.AGGREGATE3, null, null), value = ONE_ETH), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        val danger = review.warnings.single { it.code == "evm.stranded-value" }
        assertEquals(
            "This batch sends native currency, but its calls receive none of it. The amount stays in the Multicall3 contract and can be taken by anyone.",
            danger.message,
        )
        assertEquals("I understand this amount stays in the contract and can be taken by anyone.", danger.acknowledge)
        for (text in listOf(danger.message, danger.acknowledge.orEmpty())) {
            listOf("lost", "cannot get it back").forEach { assertTrue(it !in text, text) }
        }
    }

    @Test
    fun anAggregate3ValueCallThatMayFailAndCarriesValueHasACautionThatItsValueStaysInMulticall3() {
        val review = reviewOf(txParsed(MULTICALL3, aggregate3ValueTransfer(allowFailure = true, value = BigInteger.ONE), value = BigInteger.ONE))

        val caution = review.warnings.single { it.code == "evm.failing-call-value" }
        assertEquals(Danger.CAUTION, caution.level)
        assertEquals("If this step fails, its value stays in the Multicall3 contract and can be taken by anyone.", caution.message)
    }

    /** The batch's native value and the `value` argument of its transfer are two signed amounts, so each has a row and a path of its own. */
    @Test
    fun aBatchCallsNativeValueAndItsOwnValueArgumentOnSeparatePaths() {
        val review = reviewOf(txParsed(MULTICALL3, aggregate3ValueTransfer(value = ONE_ETH), value = ONE_ETH))

        val fields = review.facts.mapNotNull { it.field } + review.sections.flatMap { section -> section.rows.mapNotNull { it.field } }
        assertEquals(fields.size, fields.toSet().size, "two rows share a review path: $fields")
        assertEquals(1, fields.count { it == FieldPath("evm.data.call[0].callValue") })
        assertEquals(1, fields.count { it == FieldPath("evm.data.call[0].value") })
    }

    /** The approved batch contract [FAKE_BATCH], which is not Multicall3, running [shape] (the entry's selector is the shape's). */
    private fun fakeBatchEntry(shape: MulticallShape) = WhitelistEntry(
        chainId = 1,
        contract = FAKE_BATCH.lowercase(),
        selector = "0x${shape.selector}",
        signature = shape.signature,
        meaning = "Runs the calls in order.",
        params = listOf(WhitelistParam("calls", shape.signature.substringAfter("(").removeSuffix(")"))),
        upgradeable = false,
    )

    @Test
    fun aBatchContractThatIsNotMulticall3IsNamedByItsAddressInTheStrandedAndFailingValueWarnings() {
        val short = "0x0000 0000 … DeaD Beef"
        val stranded = reviewOf(
            txParsed(FAKE_BATCH, lidoBatch(MulticallShape.AGGREGATE3, null, null), value = ONE_ETH),
            builder(REGISTRY.withWhitelist(listOf(lidoEntry(), fakeBatchEntry(MulticallShape.AGGREGATE3)))),
        )
        assertEquals(
            "This batch sends native currency, but its calls receive none of it. The amount stays in the contract at $short and Lensly cannot say who " +
                "can take it.",
            stranded.warnings.single { it.code == "evm.stranded-value" }.message,
        )
        assertEquals(
            "I understand this amount stays in the contract and Lensly cannot say who can take it.",
            stranded.warnings.single { it.code == "evm.stranded-value" }.acknowledge,
        )

        val failing = reviewOf(
            txParsed(FAKE_BATCH, aggregate3ValueTransfer(allowFailure = true, value = BigInteger.ONE), value = BigInteger.ONE),
            builder(REGISTRY.withWhitelist(listOf(fakeBatchEntry(MulticallShape.AGGREGATE3_VALUE)))),
        )
        assertEquals(
            "If this step fails, its value stays in the contract at $short and Lensly cannot say who can take it.",
            failing.warnings.single { it.code == "evm.failing-call-value" }.message,
        )
        (stranded.warnings + failing.warnings).forEach { assertTrue("Multicall3" !in it.message, it.message) }
        // Lensly has no record of this contract's code, so neither text says who can take the amount (#3684).
        (stranded.warnings + failing.warnings).flatMap { listOfNotNull(it.message, it.acknowledge) }.forEach {
            assertTrue("anyone" !in it, it)
        }
    }

    @Test
    fun anAggregate3ValueCallThatCannotFailOrCarriesNoValueHasNoFailingValueCaution() {
        val cannotFail = reviewOf(txParsed(MULTICALL3, aggregate3ValueTransfer(allowFailure = false, value = BigInteger.ONE), value = BigInteger.ONE))
        val noValue = reviewOf(txParsed(MULTICALL3, aggregate3ValueTransfer(allowFailure = true, value = BigInteger.ZERO)))

        assertTrue(cannotFail.warnings.none { it.code == "evm.failing-call-value" })
        assertTrue(noValue.warnings.none { it.code == "evm.failing-call-value" })
    }

    @Test
    fun anAggregate3BatchThatSendsNothingHasNoStrandedValueWarning() {
        val batch = lidoBatch(MulticallShape.AGGREGATE3, null, null)

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(REGISTRY.withWhitelist(listOf(lidoEntry()))))

        assertTrue(review.warnings.none { it.code == "evm.stranded-value" })
    }

    @Test
    fun anApprovedCallThatSendsNoNativeValueShowsNoValueRow() {
        val review = reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry()))))

        assertTrue(review.sections.single { it.heading == "Arguments" }.rows.none { it.label == "Value" })
    }

    @Test
    fun anApprovedCallInsideAMulticallShowsItsSelectorAndWords() {
        val inner = fooCalldata()
        val call = InnerCall(target = NFT, allowFailure = false, value = null, calldata = inner, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(REGISTRY.withWhitelist(listOf(fooEntry()))))

        val rows = review.sections.single { it.heading == "Calls" }.rows
        assertEquals("0x" + inner.copyOfRange(0, 4).toHex(), rows.single { it.label == "Selector" }.value.text())
        assertEquals("0x" + inner.copyOfRange(4, 36).toHex(), rows.single { it.label == "Word 1" }.value.text())
    }

    @Test
    fun anApprovedCallShowsEveryByteOfItsBytesArgument() {
        val payload = ByteArray(40) { (it + 1).toByte() }
        val calldata = bytesCall(bytesEntry().selector, payload)

        val review = reviewOf(txParsed(NFT, calldata), builder(REGISTRY.withWhitelist(listOf(bytesEntry()))))

        val arguments = review.sections.single { it.heading == "Arguments" }.rows
        assertEquals("0x" + calldata.toHex(), arguments.single { it.label == "Calldata" }.value.text())
        // The bytes argument keeps its preview beside the full calldata.
        assertEquals("40 bytes: 0x" + payload.toHex().take(64) + "…", arguments.single { it.label == "data (bytes)" }.value.text())
    }

    /** A string argument of an approved call is signed text: outside basic Latin, its row carries the note (#2396). */
    @Test
    fun aStringArgumentOutsideBasicLatinHasTheNote() {
        val signature = "setName(string)"
        val entry = bytesEntry().copy(selector = WhitelistEntry.selectorOf(signature), signature = signature, params = listOf(WhitelistParam("name", "string")))
        fun nameRow(text: String) = reviewOf(txParsed(NFT, bytesCall(entry.selector, text.toByteArray(Charsets.UTF_8))), builder(REGISTRY.withWhitelist(listOf(entry))))
            .sections.single { it.heading == "Arguments" }.rows.single { it.label == "name (string)" }

        val cyrillic = nameRow("Pay \u0410lice") // the Cyrillic A, U+0410
        val latin = nameRow("Pay Alice")

        assertEquals("\"Pay \u0410lice\"", cyrillic.value.text())
        assertEquals(listOf("Has letters or marks outside basic Latin. Other text can look the same."), cyrillic.notes)
        assertEquals(emptyList(), latin.notes)
    }

    @Test
    fun anApprovedCallInsideAMulticallShowsEveryByteOfItsBytesArgument() {
        val inner = bytesCall(bytesEntry().selector, ByteArray(40) { (it + 1).toByte() })
        val call = InnerCall(target = NFT, allowFailure = false, value = null, calldata = inner, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(REGISTRY.withWhitelist(listOf(bytesEntry()))))

        val rows = review.sections.single { it.heading == "Calls" }.rows
        assertEquals("0x" + inner.toHex(), rows.single { it.label == "Calldata" }.value.text())
    }

    @Test
    fun aPersonalMessageShowsItsTextWithACautionAndNoFee() {
        val request = EthSignRequest(
            requestId = null,
            signData = "hello".toByteArray(),
            dataType = DataType.PERSONAL_MESSAGE,
            chainId = 10143,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        )

        val review = reviewOf(EvmRequestParser.parsedOf(request))

        assertEquals("Sign Message", review.title)
        val message = review.sections.single { it.heading == "Message" }.rows
        assertEquals("hello", message.single { it.label == "Message (Text)" }.value.text())
        assertEquals("5 characters, 5 bytes", message.single { it.label == "Size" }.value.text())
        assertTrue(review.facts.isEmpty())
        // The request names a chain, so the review also says the signature is valid on every chain.
        assertEquals(listOf("evm.personal-message", "evm.personal-message.chain"), review.warnings.map { it.code })
        assertEquals(listOf(Danger.CAUTION, Danger.CAUTION), review.warnings.map { it.level })
    }

    /** The text "0x00" and the bytes 0x00 both read "0x00": the row label is the only thing that tells them apart. */
    @Test
    fun aPersonalMessageTextThatLooksLikeHexIsLabelledDifferentlyFromItsBytes() {
        assertEquals(listOf("Message (Text)" to "0x00"), messageRows("0x00".toByteArray()))
        assertEquals(listOf("Message (Hex)" to "0x00"), messageRows(byteArrayOf(0)))
    }

    private fun messageRows(signData: ByteArray): List<Pair<String, String>> =
        reviewOf(personalParsed(signData)).sections.single { it.heading == "Message" }.rows
            .filter { it.label.startsWith("Message (") }
            .map { it.label to it.value.text() }

    @Test
    fun aPersonalMessageThatNamesNoChainShowsNoNetworkAndSaysItIsNotBoundToOne() {
        val request = EthSignRequest(
            requestId = null,
            signData = "hello".toByteArray(),
            dataType = DataType.PERSONAL_MESSAGE,
            chainId = null,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        )

        val review = reviewOf(EvmRequestParser.parsedOf(request))

        assertEquals("Sign Message", review.title)
        assertEquals(ChainId("eip155:1"), review.chain)
        assertEquals(NetworkLabel("Any Chain", testnet = false, detail = null), review.network)
        assertEquals("hello", review.sections.single { it.heading == "Message" }.rows.single { it.label == "Message (Text)" }.value.text())
        val chainWarning = review.warnings.single { it.code == "evm.personal-message.chain" }
        assertEquals(Danger.CAUTION, chainWarning.level)
        assertEquals(
            "This message names no chain, so its signature is not bound to a network. It is valid on every EVM chain.",
            chainWarning.message,
        )
    }

    @Test
    fun typedDataWhoseDomainAndRequestNameNoChainShowsAnyChainNotEthereum() {
        val json = """{"types":{"Note":[{"name":"text","type":"string"}],"EIP712Domain":[{"name":"name","type":"string"}]},""" +
            """"primaryType":"Note","domain":{"name":"Lensly"},"message":{"text":"hi"}}"""
        val request = EthSignRequest(
            requestId = null,
            signData = json.toByteArray(Charsets.UTF_8),
            dataType = DataType.TYPED_DATA,
            chainId = null,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        )

        val review = reviewOf(EvmRequestParser.parsedOf(request))

        assertEquals(NetworkLabel("Any Chain", testnet = false, detail = null), review.network)
        assertTrue(review.sections.single { it.heading == "Request" }.rows.any { it.label == "Signature for Any Chain" })
    }

    // #2807 T1: a cancel has one exact shape, a transaction of value 0 and no calldata to the account that signs it. Anything else keeps
    // today's review, with no cancel banner.
    @Test
    fun aTransactionOfNothingToTheSigningAccountIsReviewedAsACancel() {
        val review = reviewOf(txParsed(SENDER, ByteArray(0)))

        assertEquals("Cancel Transaction", review.title)
        val cancel = review.warnings.single { it.code == "evm.cancel" }
        assertEquals(Danger.CAUTION, cancel.level)
        assertNull(cancel.acknowledge)
        assertEquals(CANCEL_ETH_NONCE_7, cancel.message)
        assertEquals("0 ETH", review.sections.single { it.heading == "Transaction" }.rows.single { it.label == "Amount" }.value.text())
        // The To row shows the signing account's address, by which Lumio's cancel code page names the account (#3277).
        val to = assertIs<DisplayValue.Address>(review.sections.single { it.heading == "Transaction" }.rows.single { it.label == "To" }.value)
        assertEquals(SENDER, to.address)
    }

    /** The facts of a cancel open with its nonce, as the approved frame lensly-eth draws it; any other transaction's facts are its fees. */
    @Test
    fun theFactsOfACancelOpenWithItsNonce() {
        val cancel = reviewOf(txParsed(SENDER, ByteArray(0)))
        assertEquals("Nonce" to "7", cancel.facts.first().let { it.label to it.value.text() })
        assertEquals(1, cancel.facts.count { it.label == "Nonce" })
        val send = reviewOf(txParsed(SENDER, ByteArray(0), BigInteger.ONE))
        assertTrue(send.facts.none { it.label == "Nonce" })
    }

    @Test
    fun aCancelMatchesTheSigningAccountInAnyLetterCaseAndNamesTheNetworksCoin() {
        val signer = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val parsed = txParsed(signer, ByteArray(0), chainId = 10143)

        val review = assertIs<EvmReviewResult.Ok>(builder().review(parsed, signer.lowercase())).review

        assertEquals("Cancel Transaction", review.title)
        assertEquals(
            "Cancel of nonce 7. This sends 0 MON to this same account. It can stop a pending transaction that uses nonce 7, but only if " +
                "this one confirms first.",
            review.warnings.single { it.code == "evm.cancel" }.message,
        )
    }

    @Test
    fun aSendOfOneWeiToTheSigningAccountIsNotACancel() {
        val review = reviewOf(txParsed(SENDER, ByteArray(0), BigInteger.ONE))

        assertEquals("Native Transfer", review.title)
        assertTrue(review.warnings.none { it.code == "evm.cancel" })
    }

    @Test
    fun aTransactionWithOneDataByteToTheSigningAccountIsNotACancel() {
        val review = reviewOf(txParsed(SENDER, byteArrayOf(0)), builder(unknownCalls = UnknownCallPolicy.WARN))

        assertNotEquals("Cancel Transaction", review.title)
        assertTrue(review.warnings.none { it.code == "evm.cancel" }, review.warnings.joinToString { it.message })
    }

    @Test
    fun aSendOfNothingToAnotherAddressIsNotACancel() {
        val review = reviewOf(txParsed(SPENDER, ByteArray(0)))

        assertEquals("Native Transfer", review.title)
        assertTrue(review.warnings.none { it.code == "evm.cancel" })
    }

    @Test
    fun typedDataThatDescribesACancelIsNotACancel() {
        val json = """{"types":{"Tx":[{"name":"to","type":"address"},{"name":"value","type":"uint256"},{"name":"nonce","type":"uint256"}],""" +
            """"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"}]},""" +
            """"primaryType":"Tx","domain":{"name":"Lensly","chainId":1},"message":{"to":"$SENDER","value":"0","nonce":"7"}}"""
        val request = EthSignRequest(
            requestId = null,
            signData = json.toByteArray(Charsets.UTF_8),
            dataType = DataType.TYPED_DATA,
            chainId = 1,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        )

        val review = reviewOf(EvmRequestParser.parsedOf(request))

        assertEquals("Tx", review.title)
        assertTrue(review.warnings.none { it.code == "evm.cancel" })
    }

    @Test
    fun aTransactionThatNamesNoChainIsStillRefused() {
        val request = EthSignRequest(
            requestId = null,
            signData = "hello".toByteArray(),
            dataType = DataType.TRANSACTION,
            chainId = null,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        )

        // Its data does not decode, so the reader's reason is shown, as with the chain field (#2933).
        assertEquals("trailing bytes after RLP item", refusalOf(EvmRequestParser.parsedOf(request)).reason)
    }

    @Test
    fun aNativeTransferOfHypeToTheHypeSystemAddressOnHyperEvmIsLabelledMoveToHyperCore() {
        for (chainId in listOf(999L, 998L)) {
            val review = reviewOf(txParsed(HYPE_SYSTEM, ByteArray(0), BigInteger.TEN.pow(18), chainId), builder(HYPEREVM_REGISTRY))

            assertEquals("Move to HyperCore", review.title)
        }
    }

    @Test
    fun anErc20TransferToItsOwnTokenSystemAddressOnHyperEvmIsLabelledMoveToHyperCore() {
        val call = ContractCall.Transfer(USDT0_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_USDT0_TX, call, chainId = 999), builder(HYPEREVM_REGISTRY))

        assertEquals("Move to HyperCore", review.title)
        assertTrue(review.warnings.none { it.code == "evm.hypercore-system-destination" })
        // The label adds to the review: the call's function and its recipient are still shown.
        assertTrue(review.sections.flatMap { it.rows }.any { it.label == "to" }, "the recipient row is still shown")
    }

    @Test
    fun anErc20TransferToAnotherTokensSystemAddressKeepsItsFunctionTitleAndIsADanger() {
        // USDT0 (index 268) sent to the system address of token 200 (0xc8): HyperCore may not credit it.
        val call = ContractCall.Transfer(TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_USDT0_TX, call, chainId = 999), builder(HYPEREVM_REGISTRY))

        assertEquals("transfer", review.title)
        assertEquals(listOf(Danger.DANGER), review.warnings.filter { it.code == "evm.hypercore-system-destination" }.map { it.level })
        // The HYPE system address belongs to no ERC20 token either.
        val toHype = ContractCall.Transfer(HYPE_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val hypeReview = reviewOf(txParsed(HYPEREVM_USDT0_TX, toHype, chainId = 999), builder(HYPEREVM_REGISTRY))
        assertEquals("transfer", hypeReview.title)
        assertTrue(hypeReview.warnings.any { it.code == "evm.hypercore-system-destination" })
    }

    @Test
    fun anErc20TransferOfATokenWithNoKnownHyperCoreIndexToASystemAddressKeepsItsFunctionTitleAndIsADanger() {
        val call = ContractCall.Transfer(TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_TOKEN, call, chainId = 999), builder(HYPEREVM_REGISTRY))

        assertEquals("transfer", review.title)
        assertTrue(review.warnings.any { it.code == "evm.hypercore-system-destination" && it.level == Danger.DANGER })
    }

    @Test
    fun anErc20TransferOfAnUnlistedTokenToASystemAddressSaysLenslyCannotConfirmItBelongsToTheToken() {
        val call = ContractCall.Transfer(TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_TOKEN, call, chainId = 999), builder(HYPEREVM_REGISTRY))

        val warning = review.warnings.single { it.code == "evm.hypercore-system-destination" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(
            "This sends tokens to a HyperCore system address. Lensly cannot confirm this system address belongs to this token. " +
                "Funds sent to the wrong system address may be lost. Check the address before you sign.",
            warning.message,
        )
    }

    @Test
    fun anErc20TransferOfAListedTokenToAnotherTokensSystemAddressStillSaysItDoesNotBelongToIt() {
        val foreign = ContractCall.Transfer(TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_USDT0_TX, foreign, chainId = 999), builder(HYPEREVM_REGISTRY))

        val warning = review.warnings.single { it.code == "evm.hypercore-system-destination" }
        assertTrue(warning.message.contains("does not belong to this token"))
    }

    @Test
    fun anErc20TransferByAnUnlinkedContractToATokenSystemAddressKeepsItsFunctionTitle() {
        val call = ContractCall.Transfer(TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_UNLINKED, call, chainId = 999), builder(HYPEREVM_REGISTRY))

        assertEquals("transfer", review.title)
    }

    @Test
    fun anErc20TransferFromToAnotherTokensSystemAddressIsADangerAndToItsOwnIsAMove() {
        val foreign = ContractCall.TransferFrom(SENDER, TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val review = reviewOf(txParsed(HYPEREVM_USDT0_TX, foreign, chainId = 999), builder(HYPEREVM_REGISTRY))
        assertEquals("transferFrom", review.title)
        assertEquals(listOf(Danger.DANGER), review.warnings.filter { it.code == "evm.hypercore-system-destination" }.map { it.level })

        val own = ContractCall.TransferFrom(SENDER, USDT0_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        val move = reviewOf(txParsed(HYPEREVM_USDT0_TX, own, chainId = 999), builder(HYPEREVM_REGISTRY))
        assertEquals("Move to HyperCore", move.title)
        assertTrue(move.warnings.none { it.code == "evm.hypercore-system-destination" })
    }

    @Test
    fun aTransferToAnotherTokensSystemAddressInsideAMulticallIsADangerAndToItsOwnIsNot() {
        fun batchOf(recipient: String): ParsedRequest {
            val transfer = ContractCall.Transfer(recipient, BigInteger.valueOf(1_000_000)).encode()!!
            val call = InnerCall(
                target = HYPEREVM_USDT0_TX,
                allowFailure = false,
                value = null,
                calldata = transfer,
                call = ContractCall.decode(transfer),
                nested = null,
            )
            return txParsed(MULTICALL3, encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!, chainId = 999)
        }

        val foreign = reviewOf(batchOf(TOKEN_SYSTEM), builder(HYPEREVM_REGISTRY))
        val danger = foreign.warnings.single { it.code == "evm.hypercore-system-destination" }
        assertEquals(Danger.DANGER, danger.level)
        assertEquals(FieldPath("evm.data.call[0].function"), danger.field)

        val own = reviewOf(batchOf(USDT0_SYSTEM), builder(HYPEREVM_REGISTRY))
        assertTrue(own.warnings.none { it.code == "evm.hypercore-system-destination" })
    }

    @Test
    fun aNativeSendToATokenSystemAddressOnHyperEvmIsADangerButToTheHypeOneIsNot() {
        val review = reviewOf(txParsed(org.web3j.crypto.Keys.toChecksumAddress(TOKEN_SYSTEM), ByteArray(0), BigInteger.TEN.pow(18), chainId = 999), builder(HYPEREVM_REGISTRY))
        assertEquals("Native Transfer", review.title)
        assertEquals(listOf(Danger.DANGER), review.warnings.filter { it.code == "evm.hypercore-system-destination" }.map { it.level })

        val toHype = reviewOf(txParsed(HYPE_SYSTEM, ByteArray(0), BigInteger.TEN.pow(18), chainId = 999), builder(HYPEREVM_REGISTRY))
        assertTrue(toHype.warnings.none { it.code == "evm.hypercore-system-destination" })
        val elsewhere = reviewOf(txParsed(org.web3j.crypto.Keys.toChecksumAddress(TOKEN_SYSTEM), ByteArray(0), BigInteger.TEN.pow(18), chainId = 1))
        assertTrue(elsewhere.warnings.none { it.code == "evm.hypercore-system-destination" })
    }

    @Test
    fun aNativeSendWithCallDataToATokenSystemAddressOnHyperEvmGetsTheSystemAddressDanger() {
        // An unknown call is refused under the Block policy, so the warning is read under the Warn policy.
        val warned = builder(HYPEREVM_REGISTRY, unknownCalls = UnknownCallPolicy.WARN)
        val data = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val to = org.web3j.crypto.Keys.toChecksumAddress(TOKEN_SYSTEM)
        val review = reviewOf(txParsed(to, data, BigInteger.TEN.pow(18), chainId = 999), warned)
        assertEquals(listOf(Danger.DANGER), review.warnings.filter { it.code == "evm.hypercore-system-destination" }.map { it.level })

        // HYPE's own address, a zero value and another chain are not warned.
        val toHype = reviewOf(txParsed(HYPE_SYSTEM, data, BigInteger.TEN.pow(18), chainId = 999), warned)
        assertTrue(toHype.warnings.none { it.code == "evm.hypercore-system-destination" })
        val noValue = reviewOf(txParsed(to, data, chainId = 999), warned)
        assertTrue(noValue.warnings.none { it.code == "evm.hypercore-system-destination" })
        val elsewhere = reviewOf(txParsed(to, data, BigInteger.TEN.pow(18), chainId = 1), builder(unknownCalls = UnknownCallPolicy.WARN))
        assertTrue(elsewhere.warnings.none { it.code == "evm.hypercore-system-destination" })
    }

    @Test
    fun aSystemAddressTransferOutsideHyperEvmOrAtANearMissAddressIsNotLabelled() {
        assertEquals("Native Transfer", reviewOf(txParsed(HYPE_SYSTEM, ByteArray(0), BigInteger.TEN.pow(18), chainId = 1)).title)
        val tokenCall = ContractCall.Transfer(TOKEN_SYSTEM, BigInteger.valueOf(1_000_000)).encode()!!
        assertEquals("transfer", reviewOf(txParsed(USDC, tokenCall, chainId = 1)).title)
        assertEquals(
            "Native Transfer",
            reviewOf(txParsed(HYPE_NEAR_MISS, ByteArray(0), BigInteger.TEN.pow(18), chainId = 999), builder(HYPEREVM_REGISTRY)).title,
        )
        val nearMissCall = ContractCall.Transfer(TOKEN_NEAR_MISS, BigInteger.valueOf(1_000_000)).encode()!!
        assertEquals("transfer", reviewOf(txParsed(HYPEREVM_TOKEN, nearMissCall, chainId = 999), builder(HYPEREVM_REGISTRY)).title)
    }

    @Test
    fun aTransferOfAKnownTokenIsASendOfItsAmountToItsChecksummedRecipient() {
        // The calldata carries the recipient in lower case. The title names it checksummed, as the rest of the review shows it.
        val recipient = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val review = reviewOf(txParsed(USDC, ContractCall.Transfer(recipient.lowercase(), BigInteger.valueOf(1_500_000)).encode()!!))

        assertEquals("transfer", review.title)
        assertEquals("Send 1.5 USDC from $SENDER to $recipient?", review.summary.text())
    }

    @Test
    fun aTransferFromAKnownTokenShowsItsDecimalsAndBothParties() {
        val review = reviewOf(txParsed(USDC, ContractCall.TransferFrom(SENDER, SPENDER, BigInteger.valueOf(1_500_000)).encode()!!))

        assertEquals("transferFrom", review.title)
        assertEquals("Moves 1.5 USDC from $SENDER to $SPENDER.", review.summary.text())
        assertEquals(
            listOf("from" to SENDER, "to" to SPENDER, "value" to "1500000 (1.5 USDC)", ORIGIN_ROW to "dapp.example"),
            review.sections.single { it.heading == "Arguments" }.rows.map { it.label to it.value.text() },
        )
        assertTrue(review.warnings.isEmpty())
    }

    @Test
    fun aTransferFromAnUnregisteredContractIsReadAsATokenOrNftAndNamesItsCheck() {
        val review = reviewOf(txParsed(NFT, ContractCall.TransferFrom(SENDER, SPENDER, BigInteger.valueOf(7)).encode()!!))

        // The third argument may be an amount or a token id, so it is shown as a number and not as an amount.
        assertEquals("transferFrom (token or NFT)", review.title)
        assertEquals("Moves a token or NFT from $SENDER to $SPENDER.", review.summary.text())
        assertEquals(
            listOf("from" to SENDER, "to" to SPENDER, "amount or tokenId" to "7", ORIGIN_ROW to "dapp.example"),
            review.sections.single { it.heading == "Arguments" }.rows.map { it.label to it.value.text() },
        )
        assertNotNull(review.warnings.single { it.code == "evm.registry" }.acknowledge)
    }

    @Test
    fun aTransferFromOfTheSignersOwnAccountHasNoForeignFromWarning() {
        val review =
            reviewOf(txParsed(USDC, ContractCall.TransferFrom(SENDER.lowercase(), SPENDER, BigInteger.valueOf(1_500_000)).encode()!!))

        assertTrue(review.warnings.none { it.code == "evm.foreign-from" })
    }

    @Test
    fun aTransferFromOfAnotherAccountIsDangerAndShowsThatAddress() {
        val review = reviewOf(txParsed(USDC, ContractCall.TransferFrom(FOREIGN, SPENDER, BigInteger.valueOf(1_500_000)).encode()!!))

        val warning = review.warnings.single { it.code == "evm.foreign-from" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(
            "Moves tokens out of $FOREIGN, which is not your account. Sign only if that account approved this transfer.",
            warning.message,
        )
        assertEquals(FieldPath("evm.data.from"), warning.field)
        assertEquals(ACK_FOREIGN_FROM, warning.acknowledge)
    }

    @Test
    fun aTransferFromOfAnotherAccountOnAnUnregisteredContractIsStillDanger() {
        val review = reviewOf(txParsed(NFT, ContractCall.TransferFrom(FOREIGN, SPENDER, BigInteger.valueOf(7)).encode()!!))

        assertEquals(Danger.DANGER, review.warnings.single { it.code == "evm.foreign-from" }.level)
        assertNotNull(review.warnings.single { it.code == "evm.registry" }.acknowledge)
    }

    @Test
    fun aSafeTransferFromOfAnotherAccountIsDangerAndNamesItsCheck() {
        val review = reviewOf(txParsed(NFT, ContractCall.SafeTransferFrom(FOREIGN, SPENDER, BigInteger.valueOf(7)).encode()!!))

        val warning = review.warnings.single { it.code == "evm.foreign-from" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(FieldPath("evm.data.from"), warning.field)
        assertEquals(ACK_FOREIGN_FROM, warning.acknowledge)
    }

    @Test
    fun theUnlimitedThresholdIsTwoToTheOneSixtyMinusOneForApprovalsAndAllowanceIncreases() {
        val threshold = BigInteger.ONE.shiftLeft(160).subtract(BigInteger.ONE)
        fun unlimitedWarned(call: ContractCall): Boolean =
            reviewOf(txParsed(USDC, call.encode()!!)).warnings.any { it.code == "evm.unlimited-approval" }

        assertTrue(unlimitedWarned(ContractCall.Approve(SPENDER, threshold)))
        assertFalse(unlimitedWarned(ContractCall.Approve(SPENDER, threshold.subtract(BigInteger.ONE))))
        assertTrue(unlimitedWarned(ContractCall.IncreaseAllowance(SPENDER, threshold)))
        assertFalse(unlimitedWarned(ContractCall.IncreaseAllowance(SPENDER, threshold.subtract(BigInteger.ONE))))
    }

    @Test
    fun aNestedBatchIsListedOneLevelDownAndItsUnlimitedApprovalIsWarned() {
        val outer = nestedMulticall3Batch(MULTICALL3)

        val review = reviewOf(txParsed(MULTICALL3, outer))

        assertEquals(SPENDER, review.sections.single { it.heading == "Calls" }.rows.single { it.label == "spender" }.value.text())
        assertEquals(UNLIMITED_WARNING, review.warnings.single { it.code == "evm.unlimited-approval" }.message)
    }

    @Test
    fun aNestedBatchOnAContractNotKnownToRunItIsRefusedAsAnUnknownCall() {
        val refused = refusalOf(txParsed(MULTICALL3, nestedMulticall3Batch(FAKE_BATCH)))

        assertEquals("Unknown Contract Call", refused.reason)
    }

    @Test
    fun aBatchOnAContractNotKnownToRunItIsRefusedAsAnUnknownCall() {
        val refused = refusalOf(txParsed(FAKE_BATCH, aggregate3ValueTransfer(), value = ONE_ETH))

        assertEquals("Unknown Contract Call", refused.reason)
    }

    @Test
    fun aBatchOnAContractNotKnownToRunItIsDangerUnderTheWarnPolicy() {
        val review = reviewOf(txParsed(FAKE_BATCH, aggregate3ValueTransfer(), value = ONE_ETH), builder(unknownCalls = UnknownCallPolicy.WARN))

        val unknown = review.warnings.single { it.code == "evm.unknown-call" }
        assertEquals(Danger.DANGER, unknown.level)
        assertEquals(ACK_UNKNOWN, unknown.acknowledge)
        assertTrue(review.sections.none { it.heading == "Calls" })
    }

    @Test
    fun aMulticall3BatchOnTheRealMulticall3ContractStillReviewsWithoutWarnings() {
        val review = reviewOf(txParsed(MULTICALL3, aggregate3ValueTransfer(), value = ONE_ETH))

        assertEquals("aggregate3Value", review.title)
        assertNotNull(review.sections.singleOrNull { it.heading == "Calls" })
        assertTrue(review.warnings.none { it.level == Danger.DANGER })
    }

    @Test
    fun aUniswapMulticallReadsOnlyOnAContractTheWhitelistApprovesItOn() {
        val approve = ContractCall.Approve(SPENDER, BigInteger.TEN).encode()!!
        val call = InnerCall(target = null, allowFailure = null, value = null, calldata = approve, call = ContractCall.decode(approve), nested = null)
        val batch = encodeMulticall(MulticallShape.BYTES_ARRAY, deadline = null, calls = listOf(call))!!
        val entry = WhitelistEntry(
            chainId = 1,
            contract = FAKE_BATCH.lowercase(),
            selector = "0x${MulticallShape.BYTES_ARRAY.selector}",
            signature = MulticallShape.BYTES_ARRAY.signature,
            meaning = "Runs the calls in order.",
            params = listOf(WhitelistParam("data", "bytes[]")),
            upgradeable = false,
        )

        assertEquals("Unknown Contract Call", refusalOf(txParsed(FAKE_BATCH, batch)).reason)
        assertEquals("multicall", reviewOf(txParsed(FAKE_BATCH, batch), builder(REGISTRY.withWhitelist(listOf(entry)))).title)
    }

    /**
     * A `multicall(bytes[])` on the Aave WETH gateway with two `depositETH` calls, sending [value]. The whitelist approves the gateway for
     * both functions, but nothing says it forwards the value of a batch to its calls.
     */
    private fun payableBatchOnUnknownContract(value: BigInteger): EvmReviewResult {
        val deposit = Numeric.hexStringToByteArray("0x474cf53d") + word(BigInteger.ZERO) + word(BigInteger(SENDER.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val calls = List(2) { InnerCall(target = null, allowFailure = null, value = null, calldata = deposit, call = null, nested = null) }
        val batch = encodeMulticall(MulticallShape.BYTES_ARRAY, deadline = null, calls = calls)!!
        val depositEntry = aavePoolBatchEntry().copy(
            contract = AAVE_GATEWAY,
            selector = "0x474cf53d",
            signature = "depositETH(address,address,uint16)",
            meaning = "Supplies the ETH the call sends.",
            params = listOf(WhitelistParam("pool", "address"), WhitelistParam("onBehalfOf", "address"), WhitelistParam("referralCode", "uint16")),
        )
        val registry = REGISTRY.withWhitelist(listOf(aavePoolBatchEntry().copy(contract = AAVE_GATEWAY), depositEntry))
        return builder(registry).review(txParsed(Keys.toChecksumAddress(AAVE_GATEWAY), batch, value = value), SENDER)
    }

    @Test
    fun aPayableMulticallOnAContractNotKnownToForwardValueIsRefusedNotShownWithTheFullValueOnEachCall() {
        val refused = assertIs<EvmReviewResult.Refused>(payableBatchOnUnknownContract(ONE_ETH))

        assertEquals(
            "Lensly cannot tell how this batch splits the amount it sends among its calls, so it cannot show what each call receives.",
            refused.reason,
        )
    }

    @Test
    fun aMulticallOnAContractNotKnownToForwardValueThatSendsNoneStillReviews() {
        val review = assertIs<EvmReviewResult.Ok>(payableBatchOnUnknownContract(BigInteger.ZERO)).review

        val lines = review.sections.single { it.heading == "Calls" }.rows.filter { it.label.startsWith("Supply ") }.map { it.label }
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.startsWith("Supply 0 ETH") }, lines.toString())
    }

    @Test
    fun aWhitelistedMulticallThatIsNotKnownToDelegateNamesTheBatchContractAsTheCallerOfItsSteps() {
        // The Aave pool is approved for multicall(bytes[]) here, but nothing says it delegates, so its calls are ordinary calls:
        // the pool sees itself as the sender of the borrow and pays itself, not the signer.
        val batch = aaveBorrowBatch()
        val registry = REGISTRY.withWhitelist(listOf(aavePoolBatchEntry(), aaveBorrowEntry()))

        val review = reviewOf(txParsed(Keys.toChecksumAddress(AAVE_POOL), batch), builder(registry))

        assertEquals(listOf(AAVE_BORROW_PAYEE_WARNING), review.warnings.filter { it.code == "evm.steps" }.map { it.message })
        assertTrue(review.sections.flatMap { it.rows }.none { it.label.endsWith("sent to you") }, "no step may claim the signer is paid")
    }

    @Test
    fun aWhitelistedMulticallThatIsNotKnownToDelegateInsideMulticall3NamesTheBatchContractNotMulticall3() {
        val inner = aaveBorrowBatch()
        val call = InnerCall(AAVE_POOL, allowFailure = false, value = null, calldata = inner, call = null, nested = null)
        val outer = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!
        val registry = REGISTRY.withWhitelist(listOf(aavePoolBatchEntry(), aaveBorrowEntry()))

        val review = reviewOf(txParsed(MULTICALL3, outer), builder(registry))

        assertEquals(listOf(AAVE_BORROW_PAYEE_WARNING), review.warnings.filter { it.code == "evm.steps" }.map { it.message })
        assertListedContractWarning("a listed batch with a call inside a Multicall3 batch", review)
    }

    @Test
    fun aWhitelistedDeadlineMulticallThatIsNotKnownToDelegateNamesTheBatchContractAsTheCallerOfItsSteps() {
        val borrow = Numeric.hexStringToByteArray(
            "0xa415bcad",
        ) + word(BigInteger(USDC.removePrefix("0x"), 16)) + word(BigInteger.valueOf(1_000_000)) + word(BigInteger.TWO) + word(BigInteger.ZERO) +
            word(BigInteger(SENDER.removePrefix("0x"), 16))
        val call = InnerCall(target = null, allowFailure = null, value = null, calldata = borrow, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.DEADLINE_BYTES_ARRAY, deadline = BigInteger.valueOf(1_900_000_000), calls = listOf(call))!!
        val deadlineEntry = aavePoolBatchEntry().copy(
            selector = "0x${MulticallShape.DEADLINE_BYTES_ARRAY.selector}",
            signature = MulticallShape.DEADLINE_BYTES_ARRAY.signature,
            params = listOf(WhitelistParam("deadline", "uint256"), WhitelistParam("data", "bytes[]")),
        )
        val registry = REGISTRY.withWhitelist(listOf(deadlineEntry, aaveBorrowEntry()))

        val review = reviewOf(txParsed(Keys.toChecksumAddress(AAVE_POOL), batch), builder(registry))

        assertEquals(listOf(AAVE_BORROW_PAYEE_WARNING), review.warnings.filter { it.code == "evm.steps" }.map { it.message })
    }

    @Test
    fun theUniswapRouterMulticallStillDelegatesSoItsStepsKeepTheSignerAsTheCaller() {
        val unwrap = Numeric.hexStringToByteArray("0x49616997") + word(BigInteger.ZERO)
        val call = InnerCall(target = null, allowFailure = null, value = null, calldata = unwrap, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.BYTES_ARRAY, deadline = null, calls = listOf(call))!!
        val entries = listOf(
            WhitelistEntry(
                chainId = 1,
                contract = UNISWAP_ROUTER02,
                selector = "0x${MulticallShape.BYTES_ARRAY.selector}",
                signature = MulticallShape.BYTES_ARRAY.signature,
                meaning = "Runs the calls in order.",
                params = listOf(WhitelistParam("data", "bytes[]")),
                upgradeable = false,
            ),
            WhitelistEntry(
                chainId = 1,
                contract = UNISWAP_ROUTER02,
                selector = "0x49616997",
                signature = "unwrapWETH9(uint256)",
                meaning = "Unwraps the router's WETH.",
                params = listOf(WhitelistParam("amountMinimum", "uint256")),
                upgradeable = false,
            ),
        )

        val review = reviewOf(txParsed(Keys.toChecksumAddress(UNISWAP_ROUTER02), batch), builder(REGISTRY.withWhitelist(entries)))

        assertEquals(listOf("Unwrap all WETH the router holds → ETH for you, the sender"), review.sections.flatMap { it.rows }.map { it.label }.filter { it.startsWith("Unwrap") })
        assertTrue(review.warnings.none { it.code == "evm.steps" }, "${review.warnings}")
        assertListedContractWarning("a SwapRouter02 multicall with a call", review)
    }

    @Test
    fun anUpgradeableWhitelistedBatchContractIsRefusedOrWarnedLikeAnyWhitelistedProxy() {
        val approve = ContractCall.Approve(SPENDER, BigInteger.TEN).encode()!!
        val call = InnerCall(target = null, allowFailure = null, value = null, calldata = approve, call = ContractCall.decode(approve), nested = null)
        val batch = encodeMulticall(MulticallShape.BYTES_ARRAY, deadline = null, calls = listOf(call))!!
        val entry = WhitelistEntry(
            chainId = 1,
            contract = FAKE_BATCH.lowercase(),
            selector = "0x${MulticallShape.BYTES_ARRAY.selector}",
            signature = MulticallShape.BYTES_ARRAY.signature,
            meaning = "Runs the calls in order.",
            params = listOf(WhitelistParam("data", "bytes[]")),
            upgradeable = true,
            proxy = ProxyBinding(implementationAddress = IMPLEMENTATION),
        )
        val registry = REGISTRY.withWhitelist(listOf(entry))

        refusalOf(txParsed(FAKE_BATCH, batch), builder(registry, proxyPolicy = ProxyPolicy.BIND_TO_IMPLEMENTATION))
        refusalOf(txParsed(FAKE_BATCH, batch), builder(registry, proxyPolicy = ProxyPolicy.REFUSE_ALL_PROXIES))
        val review = reviewOf(txParsed(FAKE_BATCH, batch), builder(registry, proxyPolicy = ProxyPolicy.WARN_AND_CONFIRM))

        assertEquals("multicall", review.title)
        assertListedContractWarning("an upgradeable batch contract", review)
        val warning = review.warnings.single { it.code == "evm.proxy" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(ACK_UPGRADE, warning.acknowledge)
        assertEquals(IMPLEMENTATION, review.sections.first().rows.single { it.label == "Implementation" }.value.text())
        assertNotNull(review.sections.singleOrNull { it.heading == "Calls" })
    }

    @Test
    fun aSwapRouter02SwapInsideAMulticall3BatchWithTheSenderFlagIsDangerAndTheSignerDirectCallIsNot() {
        // Multicall3 calls the router, so the router's message sender is Multicall3: the flag 0x...01 pays the swap output to Multicall3.
        val single = "(address,address,uint24,address,uint256,uint256,uint160)"
        val entry = router02Entry("exactInputSingle($single)", "params" to single)
        fun swap(recipient: BigInteger) = Numeric.hexStringToByteArray(entry.selector) + listOf(
            BigInteger(WETH_ADDRESS.removePrefix("0x"), 16), BigInteger(USDC_LOWER.removePrefix("0x"), 16), BigInteger.valueOf(500),
            recipient, ONE_ETH, BigInteger.ONE, BigInteger.ZERO,
        ).map { word(it) }.reduce(ByteArray::plus)
        val registry = REGISTRY.withWhitelist(listOf(entry))
        val call = InnerCall(UNISWAP_ROUTER02, allowFailure = false, value = ONE_ETH, calldata = swap(BigInteger.ONE), call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(call))!!

        val viaBatch = reviewOf(txParsed(MULTICALL3, batch, value = ONE_ETH), builder(registry))
        val direct = reviewOf(
            txParsed(Keys.toChecksumAddress(UNISWAP_ROUTER02), swap(BigInteger(SENDER.removePrefix("0x"), 16)), value = ONE_ETH),
            builder(registry),
        )

        assertTrue(viaBatch.warnings.any { it.code == "evm.steps" && it.level == Danger.DANGER }, "${viaBatch.warnings}")
        assertTrue(direct.warnings.none { it.code == "evm.steps" && it.level == Danger.DANGER }, "${direct.warnings}")
    }

    @Test
    fun aRouterSwapInsideAMulticall3BatchNamesMulticall3AsTheRecipientAndIsDanger() {
        // Multicall3 calls the router, so the router's message sender is Multicall3: the flag 0x...01 pays the swap output to Multicall3.
        // The same call straight to the router pays the signer.
        val commands = byteArrayOf(0x0b, 0x00)
        val inputs = listOf(urWrapInput(UR_ADDRESS_THIS), urSwapInput(UR_MSG_SENDER))
        val router = urEntry()
        val registry = REGISTRY.withWhitelist(listOf(router))
        val call = InnerCall(UR_V2_TX, allowFailure = false, value = ONE_ETH, calldata = urExecute(commands, inputs), call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(call))!!

        val viaBatch = reviewOf(txParsed(MULTICALL3, batch, value = ONE_ETH), builder(registry))
        val direct = reviewOf(txParsed(UR_V2_TX, urExecute(commands, inputs), value = ONE_ETH), builder(registry))

        val danger = viaBatch.warnings.single { it.code == "evm.steps" && it.level == Danger.DANGER }
        assertEquals(Danger.DANGER, danger.level)
        assertEquals("This pays the swap output to 0xcA11 bde0 … 3976 CA11, not you", danger.message)
        assertEquals(ACK_STEP_PAYEE, danger.acknowledge)
        assertEquals(MULTICALL3, viaBatch.sections.flatMap { it.rows }.single { it.label == "Recipient" }.value.text())
        val steps = viaBatch.sections.flatMap { it.rows }.map { it.label }.filter { it.startsWith("Swap up to") }
        assertEquals(listOf("Swap up to 1 WETH for ≥ 3,000 USDC via Uniswap v3: WETH → USDC (0.05%), sent to Multicall3"), steps)
        // Straight to the router the same call pays the signer: only the listed-contract warning, no recipient row.
        assertEquals(listOf("evm.listed-contract"), direct.warnings.map { it.code })
        assertTrue(direct.sections.flatMap { it.rows }.none { it.label == "Recipient" })
    }

    @Test
    fun anAaveRecipientOtherThanTheSignerInAMulticall3BatchIsDangerWithTheRecipientRow() {
        val signature = "withdraw(address,uint256,address)"
        val entry = WhitelistEntry(
            chainId = 1,
            contract = AAVE_POOL,
            selector = WhitelistEntry.selectorOf(signature),
            signature = signature,
            meaning = "Withdraws a supplied asset.",
            params = listOf(WhitelistParam("asset", "address"), WhitelistParam("amount", "uint256"), WhitelistParam("to", "address")),
            upgradeable = false,
        )
        val registry = REGISTRY.withWhitelist(listOf(entry))
        val calldata = Numeric.hexStringToByteArray(entry.selector) + word(BigInteger(USDC.removePrefix("0x"), 16)) +
            word(BigInteger.valueOf(1_000_000)) + word(BigInteger(FOREIGN.removePrefix("0x"), 16))
        val call = InnerCall(AAVE_POOL, allowFailure = false, value = null, calldata = calldata, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(registry))

        val danger = review.warnings.single { it.code == "evm.steps" }
        assertEquals(Danger.DANGER, danger.level)
        assertEquals(ACK_STEP_PAYEE, danger.acknowledge)
        assertEquals(FOREIGN, review.sections.flatMap { it.rows }.single { it.label == "Recipient" }.value.text())
    }

    @Test
    fun anUnreadRouterCommandGetsItsOwnTickAndTheDeadlineCautionDoesNot() {
        // 0x0c unwraps the router's WETH to the signer, and 0x07 is a command Lensly does not read, with 32 bytes of 0x01 as its input.
        val unwrap = word(BigInteger(SENDER.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val calldata = urExecute(byteArrayOf(0x0c, 0x07), listOf(unwrap, ByteArray(32) { 1 }))

        val review = reviewOf(txParsed(UR_V1_2_TX, calldata), builder(registry))

        val unread = review.warnings.single { it.code == "evm.steps" && it.message.startsWith("Lensly cannot read command 0x07") }
        assertEquals(Danger.CAUTION, unread.level)
        assertEquals("I understand Lensly cannot read command 0x07 in this router call.", unread.acknowledge)
        assertTrue(review.warnings.filter { it.code == "evm.steps" && it != unread }.all { it.acknowledge == null }, "${review.warnings}")
    }

    @Test
    fun aKnownRouterCommandWhoseInputDoesNotDecodeNeedsItsOwnTick() {
        // 0x00 is V3_SWAP_EXACT_IN with its input cut short, so Lensly shows it raw. It needs the same tick as a command it cannot name.
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val calldata = urExecute(byteArrayOf(0x00), listOf(urSwapInput(SENDER).copyOf(100)))

        val review = reviewOf(txParsed(UR_V1_2_TX, calldata), builder(registry))

        val unread = review.warnings.single { it.code == "evm.steps" && it.message.startsWith("Lensly cannot read command 0x00") }
        assertEquals(Danger.CAUTION, unread.level)
        assertEquals("I understand Lensly cannot read command 0x00 in this router call.", unread.acknowledge)
        assertNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT), "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT, assertNotNull(unread.acknowledge)), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun aKnownRouterCommandTheRouterRevertsOnNeedsItsOwnTick() {
        // 0x00 is V3_SWAP_EXACT_IN of an amount of 0, which the router reverts on. Lensly shows it raw, and it needs the same tick.
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val zeroAmount = urSwapInput(SENDER).also { it.fill(0, 32, 64) }
        val calldata = urExecute(byteArrayOf(0x00), listOf(zeroAmount))

        val review = reviewOf(txParsed(UR_V1_2_TX, calldata), builder(registry))

        val unread = review.warnings.single { it.code == "evm.steps" && it.message.startsWith("Lensly cannot read command 0x00") }
        assertEquals("I understand Lensly cannot read command 0x00 in this router call.", unread.acknowledge)
        assertNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT), "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT, assertNotNull(unread.acknowledge)), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun aRouterBatchOfReadCommandsHasNoStepTick() {
        val unwrap = word(BigInteger(SENDER.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val calldata = urExecute(byteArrayOf(0x0c), listOf(unwrap))

        val review = reviewOf(txParsed(UR_V1_2_TX, calldata), builder(registry))

        assertTrue(review.warnings.none { it.message.startsWith("Lensly cannot read command") }, "${review.warnings}")
        assertTrue(review.warnings.filter { it.code == "evm.steps" }.all { it.acknowledge == null }, "${review.warnings}")
    }

    @Test
    fun everyRouterPartLenslyCannotReadNeedsATick() {
        // #2203: one row per path that makes a Universal Router part Lensly cannot read. Each row names the ticks its warnings must carry.
        val registry = REGISTRY.withWhitelist(UR_ROUTERS.map { urEntry().copy(contract = it) })
        val rows = unreadRouterPaths()
        val failures = rows.mapNotNull { row ->
            val result = builder(registry).review(txParsed(row.to, row.calldata), SENDER)
            val review = (result as? EvmReviewResult.Ok)?.review ?: return@mapNotNull "${row.name}: $result"
            val missing = row.ticks.filter { it !in review.checkLabels() }
            val gap = unreadTickGap(review)
            when {
                missing.isNotEmpty() -> "${row.name}: no tick $missing; warnings ${review.warnings.map { it.message to it.acknowledge }}"
                gap != null -> "${row.name}: $gap"
                else -> null
            }
        }
        assertTrue(rows.size >= 60, "${rows.size} rows")
        assertEquals(emptyList(), failures, "${failures.size} of ${rows.size} paths fail")
    }

    @Test
    fun aRandomRouterCallWithAPartLenslyCannotReadNeverLacksATick() {
        // #2203: 2,000 router calls from a fixed seed, a quarter of them inside a Multicall3 batch, each command a byte and an input that is
        // read, cut short, changed in one byte or random. Every call whose review holds a part Lensly cannot read needs that part's tick.
        val registry = REGISTRY.withWhitelist(UR_ROUTERS.map { urEntry().copy(contract = it) })
        val random = kotlin.random.Random(2203)
        var reviewed = 0
        var unread = 0
        val failures = (0 until 2_000).mapNotNull { index ->
            val (to, calldata) = randomRouterRequest(random)
            val review = (builder(registry).review(txParsed(to, calldata), SENDER) as? EvmReviewResult.Ok)?.review ?: return@mapNotNull null
            reviewed++
            if (unreadMarkers(review).isNotEmpty()) unread++
            unreadTickGap(review)?.let { "call $index to $to, 0x${calldata.toHex()}: $it" }
        }
        assertEquals(emptyList(), failures.take(5), "${failures.size} of $reviewed reviewed calls fail")
        // The generator reaches both kinds of review, so the property is not met by reviews that hold no part Lensly cannot read.
        assertTrue(reviewed >= 1_500 && unread >= 500 && reviewed - unread >= 200, "$reviewed reviewed, $unread with an unread part")
    }

    @Test
    fun aRouterBatchThatPaysAnotherAccountAndHasAnUnreadCommandNeedsBothTicks() {
        // 0x0c unwraps the router's WETH to another account, and 0x07 is a command Lensly does not read. Inside a batch both warnings are DANGER.
        val unwrap = word(BigInteger(FOREIGN.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val routerCall = urExecute(byteArrayOf(0x0c, 0x07), listOf(unwrap, ByteArray(32) { 1 }))
        val call = InnerCall(UR_V1_2_TX, allowFailure = false, value = null, calldata = routerCall, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(registry))

        val steps = review.warnings.filter { it.code == "evm.steps" }
        val unread = steps.single { it.message.startsWith("Lensly cannot read command 0x07") }
        assertEquals(Danger.DANGER, unread.level)
        assertEquals("I understand Lensly cannot read command 0x07 in this router call.", unread.acknowledge)
        val payee = steps.single { it.message.startsWith("This sends the unwrapped") }
        assertEquals(Danger.DANGER, payee.level)
        assertEquals(ACK_STEP_PAYEE, payee.acknowledge)
        // Two separate checks, so the owner ticks both before the review can be signed.
        assertNotEquals(payee.acknowledge, unread.acknowledge)
    }

    @Test
    fun aSwapRouterCallLenslyCannotReadNeedsItsOwnTick() {
        // A nested multicall with no arguments stops the batch reader, so the whitelist entry decides the SwapRouter02 multicall and its
        // steps read each call: 0x12345678, which Lensly does not know, then the nested multicall, which it does not read (#2425).
        val entry = WhitelistEntry(
            chainId = 1,
            contract = UNISWAP_ROUTER02,
            selector = "0x${MulticallShape.BYTES_ARRAY.selector}",
            signature = MulticallShape.BYTES_ARRAY.signature,
            meaning = "Runs the calls in order.",
            params = listOf(WhitelistParam("data", "bytes[]")),
            upgradeable = false,
        )
        val calls = listOf("12345678", MulticallShape.BYTES_ARRAY.selector)
        val calldata = Numeric.hexStringToByteArray(entry.selector) +
            AbiDecoder.encode(listOf(DecodedParam(entry.params[0], AbiValue.Items(calls.map { AbiValue.Dynamic(it) }))))!!

        val review = reviewOf(txParsed(Keys.toChecksumAddress(UNISWAP_ROUTER02), calldata), builder(REGISTRY.withWhitelist(listOf(entry))))

        // Two calls Lensly cannot read: each has its own warning, and they share the one check that counts them (#2659).
        val checks = review.checkLabels().toSet()
        val tick = unreadPartsTick(2)
        for (command in listOf("0x12345678", "0xac9650d8")) {
            val unread = review.warnings.single { it.code == "evm.steps" && it.message == "Lensly cannot read router call $command. Its raw input is under Details." }
            assertEquals(Danger.CAUTION, unread.level)
            assertEquals(tick, unread.acknowledge)
        }
        // Every other check is ticked, and the review still cannot be signed.
        assertNull(Approval.of(review, checks - tick, "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, checks, "wallet", 0, ByteArray(0)))
    }


    @Test
    fun twoUnreadableActionsOfOneNameShareOneTickThatCountsTwo() {
        // #2659: two Compound V3 bulker actions Lensly does not read, both ACTION_CLAIM_REWARD, with different data.
        val calldata = bulkerInvoke(listOf("ACTION_CLAIM_REWARD", "ACTION_CLAIM_REWARD"), listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 }))

        val review = reviewOf(txParsed(Keys.toChecksumAddress(COMPOUND_BULKER), calldata), builder(REGISTRY.withWhitelist(listOf(bulkerEntry()))))

        // Each action keeps its own line with its raw input, and its own warning.
        val lines = review.sections.flatMap { it.rows }.map { it.label }.filter { it.startsWith("Unknown bulker action ACTION_CLAIM_REWARD: raw input ") }
        assertEquals(2, lines.size, "${review.sections}")
        assertNotEquals(lines[0], lines[1])
        val unread = review.warnings.filter { it.code == "evm.steps" && it.acknowledge != null }
        assertEquals(List(2) { "Lensly cannot read bulker action ACTION_CLAIM_REWARD in this call. Its raw input is under Details." }, unread.map { it.message })
        // Both carry the one check that states the count, and the review names it once.
        val tick = unreadPartsTick(2)
        assertEquals(List(2) { tick }, unread.map { it.acknowledge })
        val checks = review.checkLabels()
        assertEquals(listOf(ACK_LISTED_CONTRACT, tick), checks)
        assertNull(Approval.of(review, checks.toSet() - tick, "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, checks.toSet(), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun twoUnreadableActionsOfDifferentNamesShareOneTickThatCountsTwo() {
        val calldata = bulkerInvoke(listOf("ACTION_CLAIM_REWARD", "ACTION_TRANSFER_ASSET"), listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 }))

        val review = reviewOf(txParsed(Keys.toChecksumAddress(COMPOUND_BULKER), calldata), builder(REGISTRY.withWhitelist(listOf(bulkerEntry()))))

        val unread = review.warnings.filter { it.code == "evm.steps" && it.acknowledge != null }
        assertEquals(
            listOf("ACTION_CLAIM_REWARD", "ACTION_TRANSFER_ASSET").map { "Lensly cannot read bulker action $it in this call. Its raw input is under Details." },
            unread.map { it.message },
        )
        val tick = unreadPartsTick(2)
        assertEquals(List(2) { tick }, unread.map { it.acknowledge })
        // One box, not two.
        assertEquals(listOf(ACK_LISTED_CONTRACT, tick), review.checkLabels())
        assertNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun threeUnreadRouterCommandsCountThree() {
        // Three commands Lensly does not read in one router call, two of them 0x07.
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val calldata = urExecute(byteArrayOf(0x07, 0x0f, 0x07), listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 }))

        val review = reviewOf(txParsed(UR_V1_2_TX, calldata), builder(registry))

        val unread = review.warnings.filter { it.code == "evm.steps" && it.message.startsWith("Lensly cannot read command") }
        assertEquals(listOf(0x07, 0x0f, 0x07).map { UniversalRouterSteps.unreadCommandWarning("command 0x%02x in this router call".format(it)) }, unread.map { it.message })
        val tick = unreadPartsTick(3)
        assertEquals(List(3) { tick }, unread.map { it.acknowledge })
        assertEquals(1, review.checkLabels().count { it == tick })
        assertNull(Approval.of(review, review.checkLabels().toSet() - tick, "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, review.checkLabels().toSet(), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun unreadPartsAreCountedOverTheWholeTransaction() {
        // A Multicall3 batch of three calls, each with one part Lensly cannot read: two router calls with a command Lensly does not read
        // (0x07, then 0x0f) and a bulker call with an action it does not read (ACTION_CLAIM_REWARD). A SwapRouter02 call cannot sit in such
        // a batch with a part Lensly cannot read: the batch reader reads its multicall as a nested batch. aSwapRouterCallLenslyCannotReadNeedsItsOwnTick
        // counts the SwapRouter02 calls of one transaction.
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2), bulkerEntry()))
        val calls = listOf(
            UR_V1_2_TX to urExecute(byteArrayOf(0x07), listOf(ByteArray(32) { 1 })),
            UR_V1_2_TX to urExecute(byteArrayOf(0x0f), listOf(ByteArray(32) { 2 })),
            Keys.toChecksumAddress(COMPOUND_BULKER) to bulkerInvoke(listOf("ACTION_CLAIM_REWARD"), listOf(ByteArray(32) { 1 })),
        ).map { (to, calldata) -> InnerCall(to, allowFailure = false, value = null, calldata = calldata, call = null, nested = null) }
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = calls)!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(registry))

        val unread = review.warnings.filter { it.code == "evm.steps" && it.acknowledge?.startsWith("I understand Lensly cannot read") == true }
        assertEquals(
            listOf("command 0x07 in this router call", "command 0x0f in this router call", "bulker action ACTION_CLAIM_REWARD in this call")
                .map { UniversalRouterSteps.unreadCommandWarning(it) },
            unread.map { it.message },
        )
        val tick = unreadPartsTick(3)
        assertEquals(List(3) { tick }, unread.map { it.acknowledge })
        val checks = review.checkLabels().toSet()
        assertEquals(1, review.checkLabels().count { it == tick })
        assertNull(Approval.of(review, checks - tick, "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, checks, "wallet", 0, ByteArray(0)))
    }

    @Test
    fun twoUnreadPartsInAPayingBatchKeepThePayeeTick() {
        // 0x0c unwraps the router's WETH to another account, and 0x07 and 0x0f are commands Lensly does not read. Inside a batch all three
        // warnings are DANGER.
        val unwrap = word(BigInteger(FOREIGN.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))
        val routerCall = urExecute(byteArrayOf(0x0c, 0x07, 0x0f), listOf(unwrap, ByteArray(32) { 1 }, ByteArray(32) { 2 }))
        val call = InnerCall(UR_V1_2_TX, allowFailure = false, value = null, calldata = routerCall, call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(registry))

        val steps = review.warnings.filter { it.code == "evm.steps" }
        val unread = steps.filter { it.message.startsWith("Lensly cannot read command") }
        assertEquals(listOf(Danger.DANGER, Danger.DANGER), unread.map { it.level })
        assertEquals(List(2) { unreadPartsTick(2) }, unread.map { it.acknowledge })
        val payee = steps.single { it.message.startsWith("This sends the unwrapped") }
        assertEquals(Danger.DANGER, payee.level)
        assertEquals(ACK_STEP_PAYEE, payee.acknowledge)
        // Two separate checks, so the owner ticks both before the review can be signed.
        val checks = review.checkLabels().toSet()
        assertTrue(ACK_STEP_PAYEE in checks && unreadPartsTick(2) in checks, "$checks")
        assertNull(Approval.of(review, checks - ACK_STEP_PAYEE, "wallet", 0, ByteArray(0)))
        assertNull(Approval.of(review, checks - unreadPartsTick(2), "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, checks, "wallet", 0, ByteArray(0)))
    }

    @Test
    fun otherTicksAreNotCountedAsUnreadParts() {
        // A Multicall3 batch of one router command Lensly does not read (0x07), a router call it cannot read as a whole (two commands, one
        // input) and an upgradeable contract under Warn and confirm. Only the command is a part Lensly cannot read, so it keeps its own tick.
        val proxy = fooEntry().copy(upgradeable = true, proxy = ProxyBinding(implementationAddress = IMPLEMENTATION))
        val registry = REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2), proxy))
        val unwrap = word(BigInteger(SENDER.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val calls = listOf(
            InnerCall(UR_V1_2_TX, allowFailure = false, value = null, calldata = urExecute(byteArrayOf(0x07), listOf(ByteArray(32) { 1 })), call = null, nested = null),
            InnerCall(UR_V1_2_TX, allowFailure = false, value = null, calldata = urExecute(byteArrayOf(0x0c, 0x0c), listOf(unwrap)), call = null, nested = null),
            InnerCall(NFT, allowFailure = false, value = null, calldata = fooCalldata(), call = null, nested = null),
        )
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = calls)!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(registry, proxyPolicy = ProxyPolicy.WARN_AND_CONFIRM))

        val checks = review.checkLabels()
        assertTrue(ACK_WHITELIST in checks && ACK_UPGRADE in checks && ACK_LISTED_CONTRACT in checks, "$checks")
        assertTrue(commandTick(0x07) in checks, "$checks")
        assertTrue(checks.none { it.endsWith("parts of this transaction.") }, "$checks")
    }

    @Test
    fun aBulkerActionLenslyCannotReadNeedsItsOwnTick() {
        // The Compound V3 bulker's invoke with one action Lensly does not read, ACTION_CLAIM_REWARD, with 32 bytes of 0x01 as its data (#2079).
        val signature = "invoke(bytes32[],bytes[])"
        val entry = WhitelistEntry(
            chainId = 1,
            contract = COMPOUND_BULKER,
            selector = WhitelistEntry.selectorOf(signature),
            signature = signature,
            meaning = "Runs the bulker actions in order.",
            params = listOf(WhitelistParam("actions", "bytes32[]"), WhitelistParam("data", "bytes[]")),
            upgradeable = false,
        )
        val name = "ACTION_CLAIM_REWARD".toByteArray(Charsets.US_ASCII).copyOf(32).toHex()
        val calldata = Numeric.hexStringToByteArray(entry.selector) + AbiDecoder.encode(
            listOf(
                DecodedParam(entry.params[0], AbiValue.Items(listOf(AbiValue.Word(name)))),
                DecodedParam(entry.params[1], AbiValue.Items(listOf(AbiValue.Dynamic(ByteArray(32) { 1 }.toHex())))),
            ),
        )!!

        val review = reviewOf(txParsed(Keys.toChecksumAddress(COMPOUND_BULKER), calldata), builder(REGISTRY.withWhitelist(listOf(entry))))

        val tick = "I understand Lensly cannot read bulker action ACTION_CLAIM_REWARD in this call."
        val unread = review.warnings.single { it.code == "evm.steps" && it.acknowledge == tick }
        assertEquals(Danger.CAUTION, unread.level)
        assertEquals("Lensly cannot read bulker action ACTION_CLAIM_REWARD in this call. Its raw input is under Details.", unread.message)
        assertEquals(tick, unread.acknowledge)
        assertNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT), "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, setOf(ACK_LISTED_CONTRACT, assertNotNull(unread.acknowledge)), "wallet", 0, ByteArray(0)))
    }

    /** [review] shows the listed-contract warning once, with its exact text, and cannot be signed while its check alone is not ticked. */
    private fun assertListedContractWarning(name: String, review: Review) {
        val warning = review.warnings.filter { it.code == "evm.listed-contract" }.also { assertEquals(1, it.size, "$name: ${review.warnings}") }.single()
        assertEquals(Danger.DANGER, warning.level, name)
        assertEquals(
            "Lensly cannot check this contract. This calls a router or DeFi contract. " +
                "Lensly cannot check what it does with your ETH or tokens. They can be lost.",
            warning.message,
            name,
        )
        assertEquals(ACK_LISTED_CONTRACT, warning.acknowledge, name)
        val checks = review.checkLabels().toSet()
        assertNull(Approval.of(review, checks - ACK_LISTED_CONTRACT, "wallet", 0, ByteArray(0)), name)
        assertNotNull(Approval.of(review, checks, "wallet", 0, ByteArray(0)), name)
    }

    private fun router02Entry(signature: String, vararg params: Pair<String, String>) = WhitelistEntry(
        chainId = 1,
        contract = UNISWAP_ROUTER02,
        selector = WhitelistEntry.selectorOf(signature),
        signature = signature,
        meaning = "A router call.",
        params = params.map { (name, type) -> WhitelistParam(name, type) },
        upgradeable = false,
    )

    @Test
    fun aSwapRouterMulticallOfNoCallsThatSendsEthShowsTheListedContractWarning() {
        // multicall(bytes[]) of an empty list with 0.001 ETH, and the same with a deadline: the review had no warning at all (#2604).
        val plain = router02Entry("multicall(bytes[])", "data" to "bytes[]")
        val deadline = router02Entry("multicall(uint256,bytes[])", "deadline" to "uint256", "data" to "bytes[]")
        val reviews = builder(REGISTRY.withWhitelist(listOf(plain, deadline)))
        val milliEth = BigInteger.TEN.pow(15)
        val empty = Numeric.hexStringToByteArray("0xac9650d8") + word(BigInteger.valueOf(32)) + word(BigInteger.ZERO)
        val emptyDeadline = encodeMulticall(MulticallShape.DEADLINE_BYTES_ARRAY, deadline = BigInteger.valueOf(1_900_000_000), calls = emptyList())!!

        for ((name, calldata) in listOf("plain" to empty, "deadline" to emptyDeadline)) {
            assertListedContractWarning(name, reviewOf(txParsed(Keys.toChecksumAddress(UNISWAP_ROUTER02), calldata, value = milliEth), reviews))
        }
        // The same empty batch as a call of a Multicall3 batch.
        val call = InnerCall(
            Keys.toChecksumAddress(UNISWAP_ROUTER02), allowFailure = false, value = milliEth, calldata = empty, call = null, nested = multicallOf(empty),
        )
        val outer = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(call))!!
        assertListedContractWarning("nested", reviewOf(txParsed(MULTICALL3, outer, value = milliEth), reviews))
    }

    @Test
    fun aRouterCallLenslyCannotReadShowsTheListedContractWarning() {
        // A direct SwapRouter02 swap with a price limit, which Lensly does not read, and a Universal Router call with a command it does not
        // know before a sweep of ETH: neither had a DANGER (#2590).
        val single = "(address,address,uint24,address,uint256,uint256,uint160)"
        val entry = router02Entry("exactInputSingle($single)", "params" to single)
        val swap = Numeric.hexStringToByteArray(entry.selector) + listOf(
            BigInteger(WETH_ADDRESS.removePrefix("0x"), 16), BigInteger(USDC_LOWER.removePrefix("0x"), 16), BigInteger.valueOf(500),
            BigInteger(SENDER.removePrefix("0x"), 16), ONE_ETH, BigInteger.ONE, BigInteger.TEN,
        ).map { word(it) }.reduce(ByteArray::plus)
        val sweepEth = word(BigInteger.ZERO) + word(BigInteger(SENDER.removePrefix("0x"), 16)) + word(BigInteger.ZERO)
        val unknownThenSweep = urExecute(byteArrayOf(0x21, 0x04), listOf(ByteArray(32) { 1 }, sweepEth))
        val reviews = builder(REGISTRY.withWhitelist(listOf(entry, urEntry())))

        assertListedContractWarning("price limit", reviewOf(txParsed(Keys.toChecksumAddress(UNISWAP_ROUTER02), swap, value = ONE_ETH), reviews))
        assertListedContractWarning("unknown command", reviewOf(txParsed(UR_V2_TX, unknownThenSweep, value = ONE_ETH), reviews))
    }

    @Test
    fun everyOtherWayToReachAListedContractShowsTheOneWarningOnce() {
        val swap = urExecute(byteArrayOf(0x00), listOf(urSwapInput(SENDER)))
        val call = InnerCall(UR_V2_TX, allowFailure = false, value = null, calldata = swap, call = null, nested = null)
        val twoSwaps = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call, call))!!
        val nested = InnerCall(MULTICALL3, allowFailure = false, value = null, calldata = twoSwaps, call = null, nested = multicallOf(twoSwaps))
        val nestedSwaps = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(nested))!!
        val router = builder(REGISTRY.withWhitelist(listOf(urEntry())))
        val aave = builder(REGISTRY.withWhitelist(listOf(aavePoolBatchEntry(), aaveBorrowEntry())))

        assertListedContractWarning("a swap Lensly reads whole", reviewOf(txParsed(UR_V2_TX, swap), router))
        assertListedContractWarning("two swaps in a Multicall3 batch", reviewOf(txParsed(MULTICALL3, twoSwaps), router))
        assertListedContractWarning("two swaps in a Multicall3 batch of a Multicall3 batch", reviewOf(txParsed(MULTICALL3, nestedSwaps), router))
        assertListedContractWarning("a batch on a lending pool", reviewOf(txParsed(Keys.toChecksumAddress(AAVE_POOL), aaveBorrowBatch()), aave))
        assertListedContractWarning("a call no describer reads", reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry())))))
        assertListedContractWarning("a plain transfer of ETH", reviewOf(txParsed(UR_V2_TX, ByteArray(0), value = ONE_ETH), router))
    }

    @Test
    fun aTransactionThatReachesNoListedContractHasNoListedContractWarning() {
        val registry = REGISTRY.withWhitelist(listOf(urEntry(), urEntry().copy(contract = USDC_LOWER)))
        val reviews = builder(registry, unknownCalls = UnknownCallPolicy.WARN)
        val transfer = ContractCall.Transfer(SPENDER, BigInteger.ONE).encode()!!
        val call = InnerCall(USDC, allowFailure = false, value = null, calldata = transfer, call = ContractCall.decode(transfer), nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!
        val swap = urExecute(byteArrayOf(0x00), listOf(urSwapInput(SENDER)))

        val cases = mapOf(
            "a plain transfer to an account" to txParsed(SPENDER, ByteArray(0), value = ONE_ETH),
            "a token call Lensly decodes, on a token that is also listed" to txParsed(USDC, transfer),
            "the same in a Multicall3 batch" to txParsed(MULTICALL3, batch),
            "a router call to a contract that is not listed" to txParsed(UR_V1_2_TX, swap),
            "a function the list does not approve" to txParsed(UR_V2_TX, Numeric.hexStringToByteArray("0xdeadbeef")),
        )
        cases.forEach { (name, parsed) ->
            assertTrue(reviewOf(parsed, reviews).warnings.none { it.code == "evm.listed-contract" }, name)
        }
        // The last two are unknown calls, which keep their own DANGER and tick.
        listOf(txParsed(UR_V1_2_TX, swap), txParsed(UR_V2_TX, Numeric.hexStringToByteArray("0xdeadbeef"))).forEach {
            assertEquals(ACK_UNKNOWN_CALL, reviewOf(it, reviews).warnings.single { warning -> warning.code == "evm.unknown-call" }.acknowledge)
        }
    }

    @Test
    fun aPlainTransferToAListedContractInsideABatchKeepsTheUnknownCallDangerAlone() {
        val registry = REGISTRY.withWhitelist(listOf(urEntry()))
        val warn = builder(registry, unknownCalls = UnknownCallPolicy.WARN)
        val refuse = builder(registry, unknownCalls = UnknownCallPolicy.REFUSE)
        fun call(target: String, calldata: ByteArray, value: BigInteger = ONE_ETH) =
            InnerCall(target, allowFailure = false, value = value, calldata = calldata, call = null, nested = multicallOf(calldata))
        fun batch(vararg calls: InnerCall) = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = calls.toList())!!
        val transfer = call(UR_V2_TX, ByteArray(0))
        val swap = call(UR_V2_TX, urExecute(byteArrayOf(0x00), listOf(urSwapInput(SENDER))), value = BigInteger.ZERO)

        // The list approves no selector here, so the call is an unknown call, with one DANGER and one tick.
        val alone = mapOf(
            "no calldata" to batch(transfer),
            "no calldata, in a nested batch" to batch(call(MULTICALL3, batch(transfer))),
            "one byte of calldata" to batch(call(UR_V2_TX, byteArrayOf(0x01))),
        )
        for ((name, calldata) in alone) {
            val review = reviewOf(txParsed(MULTICALL3, calldata, value = ONE_ETH), warn)
            assertEquals(listOf("evm.unknown-call"), review.warnings.map { it.code }, name)
            assertEquals(Danger.DANGER, review.warnings.single().level, name)
            assertEquals(ACK_UNKNOWN_CALL, review.warnings.single().acknowledge, name)
        }
        refusalOf(txParsed(MULTICALL3, batch(transfer), value = ONE_ETH), refuse)

        // A call the list approves in the same batch still earns its own DANGER.
        val both = reviewOf(txParsed(MULTICALL3, batch(transfer, swap), value = ONE_ETH), warn)
        assertListedContractWarning("a transfer and a swap", both)
        assertEquals(1, both.warnings.count { it.code == "evm.unknown-call" })

        // The same transfer as the transaction itself shows the listed-contract DANGER, under both policies.
        for (reviews in listOf(warn, refuse)) {
            val direct = reviewOf(txParsed(UR_V2_TX, ByteArray(0), value = ONE_ETH), reviews)
            assertListedContractWarning("the transaction itself", direct)
            assertTrue(direct.warnings.none { it.code == "evm.unknown-call" })
        }
    }

    @Test
    fun aRouterSwapToALookalikeOfTheSignerWarnsAndShowsTheRecipientAsAnAddressRow() {
        // SENDER is 0x3333...3333. The lookalike has the same first and last four hex characters, so its short form reads as the signer.
        val lookalike = "0x3333" + "0".repeat(32) + "3333"
        val registry = REGISTRY.withWhitelist(listOf(urEntry()))
        val commands = byteArrayOf(0x02, 0x00)
        val permit = word(BigInteger(USDC_LOWER.removePrefix("0x"), 16)) + word(BigInteger(lookalike.removePrefix("0x"), 16)) + word(BigInteger.valueOf(10_000_000_000))
        val inputs = listOf(permit, urSwapInput(lookalike, payerIsUser = true))

        val review = reviewOf(txParsed(UR_V2_TX, urExecute(commands, inputs)), builder(registry))

        // The router deadline caution is shown too, so the payee warnings are the steps that are not that row.
        val warnings = review.warnings.filter { it.code == "evm.steps" && " not shown. " !in it.message }
        assertEquals(2, warnings.size)
        assertTrue(warnings.all { it.level == Danger.CAUTION && it.message.endsWith("0x3333 0000 … 0000 3333, not you") }, "$warnings")
        val recipients = review.sections.flatMap { it.rows }.filter { it.label == "Recipient" }
        assertEquals(listOf(Keys.toChecksumAddress(lookalike)), recipients.map { it.value.text() })
        assertIs<DisplayValue.Address>(recipients.single().value)
    }

    @Test
    fun aRouterSwapToTheSignerAddsNoPayeeWarningAndNoRecipientRow() {
        val registry = REGISTRY.withWhitelist(listOf(urEntry()))
        listOf(UR_MSG_SENDER, SENDER).forEach { recipient ->
            val review = reviewOf(txParsed(UR_V2_TX, urExecute(byteArrayOf(0x00), listOf(urSwapInput(recipient)))), builder(registry))

            assertEquals(listOf("evm.listed-contract"), review.warnings.map { it.code }, recipient)
            assertEquals(
                listOf(
                    "Router deadline not shown. The router checks it before it runs the commands.",
                    "Recipient not shown. It is the signing account.",
                    "Payer not shown. It is the router, which pays from the tokens it holds.",
                ),
                unshownRowsOf(review),
                recipient,
            )
            assertTrue(review.sections.flatMap { it.rows }.none { it.label == "Recipient" }, recipient)
        }
    }

    @Test
    fun aTransferFromOfTheSignerInsideAMulticall3BatchWarnsBecauseMulticall3SpendsTheApproval() {
        val transfer = ContractCall.TransferFrom(SENDER, FOREIGN, BigInteger.ONE).encode()!!
        val call = InnerCall(USDC, allowFailure = false, value = null, calldata = transfer, call = ContractCall.decode(transfer), nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!
        val direct = reviewOf(txParsed(USDC, transfer))

        val review = reviewOf(txParsed(MULTICALL3, batch))

        assertEquals(Danger.DANGER, review.warnings.single { it.code == "evm.foreign-from" }.level)
        assertTrue(direct.warnings.none { it.code == "evm.foreign-from" })
    }

    @Test
    fun aMulticall3CallShowsItsAllowFailureFlag() {
        val approveBytes = ContractCall.Approve(SPENDER, BigInteger.TEN).encode()!!
        val call = InnerCall(
            target = USDC,
            allowFailure = true,
            value = null,
            calldata = approveBytes,
            call = ContractCall.decode(approveBytes),
            nested = null,
        )
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val rows = reviewOf(txParsed(MULTICALL3, batch)).sections.single { it.heading == "Calls" }.rows

        assertEquals("true", rows.single { it.label == "allowFailure (bool)" }.value.text())
        assertEquals(SPENDER, rows.single { it.label == "spender" }.value.text())
    }

    @Test
    fun aWhitelistedProxyUnderWarnAndConfirmIsReviewedUnderARedWarningAndItsCheck() {
        val proxy = fooEntry().copy(upgradeable = true, proxy = ProxyBinding(implementationAddress = IMPLEMENTATION))
        val registry = REGISTRY.withWhitelist(listOf(proxy))

        val review = reviewOf(txParsed(NFT, fooCalldata()), builder(registry, proxyPolicy = ProxyPolicy.WARN_AND_CONFIRM))

        assertListedContractWarning("an upgradeable contract", review)
        val warning = review.warnings.single { it.code == "evm.proxy" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(ACK_UPGRADE, warning.acknowledge)
        assertEquals(IMPLEMENTATION, review.sections.single { it.heading == "Arguments" }.rows.single { it.label == "Implementation" }.value.text())
        // The default policy refuses the same proxy, so the second confirmation is the only way to sign it.
        refusalOf(txParsed(NFT, fooCalldata()), builder(registry, proxyPolicy = ProxyPolicy.BIND_TO_IMPLEMENTATION))
    }

    @Test
    fun aWhitelistedProxyInsideAMulticallIsWarnedUnderWarnAndConfirmAndRefusedUnderTheDefault() {
        val proxy = fooEntry().copy(upgradeable = true, proxy = ProxyBinding(implementationAddress = IMPLEMENTATION))
        val registry = REGISTRY.withWhitelist(listOf(proxy))
        val call = InnerCall(target = NFT, allowFailure = false, value = null, calldata = fooCalldata(), call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch), builder(registry, proxyPolicy = ProxyPolicy.WARN_AND_CONFIRM))

        assertListedContractWarning("an upgradeable contract in a batch", review)
        val warning = review.warnings.single { it.code == "evm.proxy" }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals(FieldPath("evm.data.call[0].function"), warning.field)
        assertEquals(ACK_UPGRADE, warning.acknowledge)
        assertEquals(IMPLEMENTATION, review.sections.single { it.heading == "Calls" }.rows.single { it.label == "Implementation" }.value.text())
        refusalOf(txParsed(MULTICALL3, batch), builder(registry, proxyPolicy = ProxyPolicy.BIND_TO_IMPLEMENTATION))
    }

    @Test
    fun aPersonalMessageThatIsNotReadableTextShowsItsBytes() {
        val rows = reviewOf(personalParsed(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00))).sections.single { it.heading == "Message" }.rows

        assertEquals("0xfffe00", rows.single { it.label == "Message (Hex)" }.value.text())
        assertEquals("3 bytes", rows.single { it.label == "Size" }.value.text())
    }

    @Test
    fun aPersonalMessageThatIsA32ByteHashIsDangerAndNamesItsCheck() {
        val hash = Hash.sha3("any safe transaction".toByteArray())

        val review = reviewOf(personalParsed(hash))

        val danger = review.warnings.single { it.code == "evm.personal-message.hash" }
        assertEquals(Danger.DANGER, danger.level)
        assertEquals("I understand this signature may approve a transaction Lensly cannot show.", danger.acknowledge)
    }

    @Test
    fun aPersonalMessageOf32PrintableBytesIsDangerAndShowsItsBytesNextToTheText() {
        // A hash ground until every byte prints as a character reads as text, so the size alone decides.
        val text = "a".repeat(32)

        val review = reviewOf(personalParsed(text.toByteArray()))

        assertEquals(Danger.DANGER, review.warnings.single { it.code == "evm.personal-message.hash" }.level)
        val rows = review.sections.single { it.heading == "Message" }.rows
        assertEquals(text, rows.single { it.label == "Message (Text)" }.value.text())
        assertEquals("0x" + "61".repeat(32),rows.single { it.label == "Message Bytes" }.value.text())
    }

    @Test
    fun aPersonalMessageOfAnotherLengthShowsNoBytesRowWhenItReadsAsText() {
        val rows = reviewOf(personalParsed("a".repeat(31).toByteArray())).sections.single { it.heading == "Message" }.rows

        assertTrue(rows.none { it.label == "Message Bytes" })
    }

    @Test
    fun aReadablePersonalMessageOfAnotherLengthIsNotADanger() {
        val text31 = "a".repeat(31)

        for (text in listOf(text31, "hi", "a".repeat(100))) {
            val review = reviewOf(personalParsed(text.toByteArray()))
            assertTrue(review.warnings.none { it.level == Danger.DANGER }, text)
        }
    }

    @Test
    fun aBinaryPersonalMessageOfAnotherLengthIsNotADanger() {
        for (size in listOf(31, 33)) {
            val review = reviewOf(personalParsed(ByteArray(size) { 0xff.toByte() }))
            assertTrue(review.warnings.none { it.level == Danger.DANGER }, "$size bytes")
        }
    }

    @Test
    fun aPersonalMessageCountsCharactersAndBytesApart() {
        val rows = reviewOf(personalParsed("café".toByteArray(Charsets.UTF_8))).sections.single { it.heading == "Message" }.rows

        assertEquals("café", rows.single { it.label == "Message (Text)" }.value.text())
        assertEquals("4 characters, 5 bytes", rows.single { it.label == "Size" }.value.text())
    }

    @Test
    fun aLongPersonalMessageIsShownInFullWithItsLength() {
        val text = "x".repeat(300)

        val rows = reviewOf(personalParsed(text.toByteArray())).sections.single { it.heading == "Message" }.rows

        assertEquals(text, rows.single { it.label == "Message (Text)" }.value.text())
        assertEquals("300 characters, 300 bytes", rows.single { it.label == "Size" }.value.text())
    }

    /** U+E0041 is a tag character. It draws nothing, so the text reads "Sign in" while the signed bytes hold more: the bytes show. */
    @Test
    fun aPersonalMessageWithAnInvisibleTagCharacterShowsItsBytes() {
        val signed = "Sign in".toByteArray(Charsets.UTF_8) + String(Character.toChars(0xE0041)).toByteArray(Charsets.UTF_8)

        val rows = reviewOf(personalParsed(signed)).sections.single { it.heading == "Message" }.rows

        assertEquals("0x5369676e20696ef3a08181", rows.single { it.label == "Message (Hex)" }.value.text())
        assertEquals("11 bytes", rows.single { it.label == "Size" }.value.text())
    }

    /** U+F0000 is private use. It draws nothing a reader can check, so a request whose origin holds it is refused. */
    @Test
    fun aRequestWhoseOriginHasAPrivateUseCharacterIsRefused() {
        val origin = "dapp" + String(Character.toChars(0xF0000))

        val refusal = refusalOf(personalParsed("hi".toByteArray(), origin = origin))

        assertEquals("The request names an origin with a character Lensly cannot show.", refusal.reason)
    }

    /** A line break or a tab in the origin could draw rows that look like further header rows, so a request that holds one is refused. */
    @Test
    fun aRequestWhoseOriginHasALineBreakOrATabIsRefused() {
        for (origin in listOf("dapp.example\n\nType\nSign-in message", "dapp\tx", "dapp\u0085x", "dapp\u2028x", "dapp\u2029x")) {
            val refusal = refusalOf(personalParsed("hi".toByteArray(), origin = origin))

            assertEquals("The request names an origin with a character Lensly cannot show.", refusal.reason)
        }
        assertEquals("dapp.example", reviewOf(personalParsed("hi".toByteArray(), origin = "dapp.example")).sections.flatMap { it.rows }
            .first { it.label == "Claimed by Request (Not Verified)" }.value.text())
    }

    @Test
    fun aPersonalMessageThatNamesAChainSaysItIsValidOnEveryChain() {
        val review = reviewOf(personalParsed("hi".toByteArray(), chainId = 137L))

        assertEquals(
            listOf("This signature is valid on every EVM chain, not only the chain the request names."),
            review.warnings.filter { it.code == "evm.personal-message.chain" }.map { it.message },
        )
        assertEquals(Danger.CAUTION, review.warnings.single { it.code == "evm.personal-message.chain" }.level)
    }

    @Test
    fun aBip44AddressKeyIsACautionAndAnAccountKeyIsNot() {
        assertEquals(listOf(BIP44_CAUTION), bip44CautionsOf("m/44'/60'/0'/0/1"))
        assertEquals(listOf(BIP44_CAUTION), bip44CautionsOf("m/44'/60'/0'/0/12"))
        assertEquals(emptyList(), bip44CautionsOf("m/44'/60'/0'/0/0"))
        assertEquals(emptyList(), bip44CautionsOf("m/44'/60'/2'/0/0"))
        assertEquals(emptyList(), bip44CautionsOf(null))
    }

    @Test
    fun aRefusedProxyShowsItsApprovedCodeHashWithItsPrefix() {
        val codeHash = "0x" + "ab".repeat(32)
        val proxy = fooEntry().copy(upgradeable = true, proxy = ProxyBinding(implementationAddress = IMPLEMENTATION, implementationCodeHash = codeHash))

        val refused = refusalOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(proxy)), proxyPolicy = ProxyPolicy.BIND_TO_IMPLEMENTATION))

        assertEquals("0x" + List(8) { "abababab" }.joinToString(" "), refused.rows.single { it.label == "Approved Code Hash" }.value.text())
        // The rows of a refused call, in the order its screen shows them: the call's own rows, then the proxy's binding, then the calldata.
        assertEquals(
            listOf("Contract", "Network", "Value", "Selector", "Approved Implementation", "Approved Code Hash", "Calldata"),
            refused.rows.take(7).map { it.label },
        )
    }

    @Test
    fun aPermitInARouterCallShowsOneLineForEachValueTheStepsLeaveUnshownInSignedOrder() {
        val router = urEntry().copy(contract = UR_V1_2)
        val review = reviewOf(txParsed(UR_V1_2_TX, Numeric.hexStringToByteArray(StepVectors.UR_MULTI_STEP)), builder(REGISTRY.withWhitelist(listOf(router))))

        assertEquals(
            listOf(
                "Permit nonce not shown. Permit2 checks it against its stored nonce.",
                "Permit signature deadline not shown. Permit2 checks it when the permit is used.",
                "Permit signature not shown. Permit2 checks it against the permit.",
                "Router deadline not shown. The router checks it before it runs the commands.",
            ),
            unshownRowsOf(review),
        )
        assertTrue(review.warnings.none { " not shown. " in it.message }, "${review.warnings}")
    }

    @Test
    fun twoPermitsInARouterCallShowTheirUnshownValuesPerPermit() {
        // #2306: two PERMIT2_PERMIT (0x0a), then a PERMIT2_PERMIT and a PERMIT2_PERMIT_BATCH (0x03) of one detail, each with an empty signature.
        fun detail(nonce: Long) = word(USDC_LOWER) + word(BigInteger.TEN.pow(6)) + word(BigInteger.valueOf(1_800_000_000L)) + word(BigInteger.valueOf(nonce))
        fun single(nonce: Long) = detail(nonce) + word(UR_V2) + word(BigInteger.ZERO) + word(BigInteger.valueOf(7L * 32)) + word(BigInteger.ZERO)
        val batch = word(BigInteger.valueOf(2L * 32)) + word(BigInteger.valueOf(10L * 32)) + word(BigInteger.valueOf(3L * 32)) + word(UR_V2) +
            word(BigInteger.ZERO) + word(BigInteger.ONE) + detail(1) + word(BigInteger.ZERO)
        val expected = listOf("First", "Second").flatMap { n ->
            listOf(
                "$n permit nonce not shown. Permit2 checks it against its stored nonce.",
                "$n permit signature deadline not shown. Permit2 checks it when the permit is used.",
                "$n permit signature not shown. Permit2 checks it against the permit.",
            )
        } + "Router deadline not shown. The router checks it before it runs the commands."

        listOf(byteArrayOf(0x0a, 0x0a) to listOf(single(0), single(1)), byteArrayOf(0x0a, 0x03) to listOf(single(0), batch)).forEach { (commands, inputs) ->
            val review = reviewOf(txParsed(UR_V2_TX, urExecute(commands, inputs)), builder(REGISTRY.withWhitelist(listOf(urEntry()))))

            assertEquals(expected, unshownRowsOf(review), commands.toHex())
        }
    }

    @Test
    fun aV4SwapInARouterCallShowsEightLinesInSignedOrder() {
        // Five values with their reason, then the swap's pool with no hook, its empty hook data (#2305) and the take-all minimum of 0, each
        // as the line of its Default.
        val review = reviewOf(txParsed(UR_V2_TX, Numeric.hexStringToByteArray(StepVectors.UR_V2_V4)), builder(REGISTRY.withWhitelist(listOf(urEntry()))))

        assertEquals(
            listOf(
                "Permit nonce not shown. Permit2 checks it against its stored nonce.",
                "Permit signature deadline not shown. Permit2 checks it when the permit is used.",
                "Permit signature not shown. Permit2 checks it against the permit.",
                "Pool tick spacing not shown. The review shows the pool's tokens, fee and any hook, but two pools that share these can have " +
                    "different tick spacings.",
                "Router deadline not shown. The router checks it before it runs the commands.",
                "Hook not shown. The pool has no hook.",
                "Hook data not shown. It is empty, and the pool has no hook.",
                "Minimum not shown. It is 0, no minimum.",
            ),
            unshownRowsOf(review),
        )
    }

    @Test
    fun aCallWithDescribedStepsHasNoCannotReadCautionAndOnlyTheListedContractTick() {
        val review = reviewOf(txParsed(UR_V2_TX, Numeric.hexStringToByteArray(StepVectors.UR_V2_V4)), builder(REGISTRY.withWhitelist(listOf(urEntry()))))

        assertTrue(review.warnings.none { it.message.startsWith("Lensly cannot read this call") })
        assertEquals(listOf(ACK_LISTED_CONTRACT), review.checkLabels())
        assertTrue(review.warnings.none { it.stopsSigning })
    }

    @Test
    fun aCallWithoutDescribedStepsKeepsItsCannotReadCautionAndItsTick() {
        val review = reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry()))))

        val approved = review.warnings.single { it.code == "evm.whitelisted-call" }
        assertEquals(Danger.CAUTION, approved.level)
        assertTrue(approved.message.startsWith("Lensly cannot read this call. The signed list approves it: "))
        assertEquals(ACK_WHITELIST, approved.acknowledge)
    }

    @Test
    fun aCallWithoutDescribedStepsHasNoUnshownRow() {
        val review = reviewOf(txParsed(NFT, fooCalldata()), builder(REGISTRY.withWhitelist(listOf(fooEntry()))))

        assertEquals(emptyList(), unshownRowsOf(review))
    }

    @Test
    fun aCallWhoseStepsAreWarningsOnlyKeepsItsCannotReadCautionAndItsTick() {
        // One command with two inputs: the router reverts, so the steps are a warning with no line.
        val calldata = urExecute(byteArrayOf(0x00), listOf(urSwapInput(SENDER), urSwapInput(SENDER)))

        val review = reviewOf(txParsed(UR_V2_TX, calldata), builder(REGISTRY.withWhitelist(listOf(urEntry()))))

        assertTrue(review.warnings.any { it.message == "Lensly cannot read this call. Its raw arguments are shown under Details." })
        val approved = review.warnings.single { it.code == "evm.whitelisted-call" }
        assertEquals(Danger.CAUTION, approved.level)
        assertTrue(approved.message.startsWith("Lensly cannot read this call. The signed list approves it: "))
        assertEquals(ACK_WHITELIST, approved.acknowledge)
    }

    @Test
    fun aValueTheStepsDoNotShowIsALineUnderDetailsAndNotAWarning() {
        val permit = reviewOf(
            txParsed(UR_V1_2_TX, Numeric.hexStringToByteArray(StepVectors.UR_MULTI_STEP)),
            builder(REGISTRY.withWhitelist(listOf(urEntry().copy(contract = UR_V1_2)))),
        )
        val v4 = reviewOf(txParsed(UR_V2_TX, Numeric.hexStringToByteArray(StepVectors.UR_V2_V4)), builder(REGISTRY.withWhitelist(listOf(urEntry()))))
        val permitLines = listOf(
            "Permit nonce not shown. Permit2 checks it against its stored nonce.",
            "Permit signature deadline not shown. Permit2 checks it when the permit is used.",
            "Permit signature not shown. Permit2 checks it against the permit.",
            "Router deadline not shown. The router checks it before it runs the commands.",
        )
        val v4Lines = permitLines.take(3) + listOf(
            "Pool tick spacing not shown. The review shows the pool's tokens, fee and any hook, but two pools that share these can have " +
                "different tick spacings.",
            "Router deadline not shown. The router checks it before it runs the commands.",
            "Hook not shown. The pool has no hook.",
            "Hook data not shown. It is empty, and the pool has no hook.",
            "Minimum not shown. It is 0, no minimum.",
        )
        // The labels of the Arguments section before the lines moved there (master at #2627), so no argument row is lost or moved.
        val permitArguments = listOf(
            "Approved Meaning", "commands (bytes)", "inputs (bytes[])", "inputs[0] (bytes)", "inputs[1] (bytes)", "inputs[2] (bytes)",
            "deadline (uint256)", "Selector", "Calldata",
        ) + (1..33).map { "Word $it" }
        val v4Arguments = listOf(
            "Approved Meaning", "commands (bytes)", "inputs (bytes[])", "inputs[0] (bytes)", "inputs[1] (bytes)", "deadline (uint256)", "Selector",
            "Calldata",
        ) + (1..47).map { "Word $it" }

        listOf(Triple(permit, permitLines, permitArguments), Triple(v4, v4Lines, v4Arguments)).forEach { (review, lines, arguments) ->
            val rows = review.sections.single { it.heading == "Arguments" }.rows
            assertEquals(lines, rows.filter { it.label == STEPS_NOTE }.map { it.value.text() })
            assertTrue(rows.filter { it.label == STEPS_NOTE }.all { it.field == null })
            assertTrue(review.warnings.none { " not shown. " in it.message }, "${review.warnings}")
            assertEquals(0, review.uncoveredCount())
            assertEquals(arguments, rows.map { it.label }.filter { it != STEPS_NOTE })
        }
    }

    @Test
    fun aCallLenslyCannotReadHasNoStepsNote() {
        // The SwapRouter02 swap with a price limit of #2590, which Lensly does not read: its raw arguments are under Details.
        val single = "(address,address,uint24,address,uint256,uint256,uint160)"
        val entry = router02Entry("exactInputSingle($single)", "params" to single)
        val swap = Numeric.hexStringToByteArray(entry.selector) + listOf(
            BigInteger(WETH_ADDRESS.removePrefix("0x"), 16), BigInteger(USDC_LOWER.removePrefix("0x"), 16), BigInteger.valueOf(500),
            BigInteger(SENDER.removePrefix("0x"), 16), ONE_ETH, BigInteger.ONE, BigInteger.TEN,
        ).map { word(it) }.reduce(ByteArray::plus)

        val review = reviewOf(txParsed(Keys.toChecksumAddress(UNISWAP_ROUTER02), swap, value = ONE_ETH), builder(REGISTRY.withWhitelist(listOf(entry))))

        assertEquals(emptyList(), unshownRowsOf(review))
        val cannotRead = review.warnings.single { it.code == "evm.steps" }
        assertEquals(Danger.CAUTION, cannotRead.level)
        assertEquals("Lensly cannot read this call. Its raw arguments are shown under Details.", cannotRead.message)
        val approved = review.warnings.single { it.code == "evm.whitelisted-call" }
        assertEquals(Danger.CAUTION, approved.level)
        assertEquals(ACK_WHITELIST, approved.acknowledge)
        assertEquals(listOf(ACK_LISTED_CONTRACT, ACK_WHITELIST), review.checkLabels())
    }

    @Test
    fun aZeroMinimumIsALineUnderDetails() {
        // Wrap 1 ETH in the router, then unwrap it to the signer with a minimum of 0; then the same with a sweep of ETH of minimum 0 after it.
        val toSigner = word(BigInteger(SENDER.removePrefix("0x"), 16))
        val unwrap = toSigner + word(BigInteger.ZERO)
        val sweepEth = word(BigInteger.ZERO) + toSigner + word(BigInteger.ZERO)
        val reviews = builder(REGISTRY.withWhitelist(listOf(urEntry())))
        val one = urExecute(byteArrayOf(0x0b, 0x0c), listOf(urWrapInput(UR_ADDRESS_THIS), unwrap))
        val two = urExecute(byteArrayOf(0x0b, 0x0c, 0x04), listOf(urWrapInput(UR_ADDRESS_THIS), unwrap, sweepEth))

        listOf(one, two).forEach { calldata ->
            val review = reviewOf(txParsed(UR_V2_TX, calldata, value = ONE_ETH), reviews)
            assertEquals(1, unshownRowsOf(review).count { it == "Minimum not shown. It is 0, no minimum." }, "${unshownRowsOf(review)}")
            assertTrue(review.warnings.none { " not shown. " in it.message }, "${review.warnings}")
        }
    }

    @Test
    fun aRouterCallInAMulticall3BatchHasItsLinesUnderThatCall() {
        val commands = byteArrayOf(0x0b, 0x00)
        val inputs = listOf(urWrapInput(UR_ADDRESS_THIS), urSwapInput(UR_MSG_SENDER))
        val call = InnerCall(UR_V2_TX, allowFailure = false, value = ONE_ETH, calldata = urExecute(commands, inputs), call = null, nested = null)
        val batch = encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(call))!!

        val review = reviewOf(txParsed(MULTICALL3, batch, value = ONE_ETH), builder(REGISTRY.withWhitelist(listOf(urEntry()))))

        val rows = review.sections.single { it.heading == "Calls" }.rows
        val callRow = rows.single { it.label == "Call 1" }
        val notes = rows.filter { it.label == STEPS_NOTE }
        assertEquals(
            listOf(
                "Router deadline not shown. The router checks it before it runs the commands.",
                "Payer not shown. It is the router, which pays from the tokens it holds.",
            ),
            notes.map { it.value.text() },
        )
        assertTrue(notes.all { it.depth == callRow.depth + 1 && it.field == null })
        assertTrue(rows.indexOf(callRow) < rows.indexOf(notes.first()))
        assertTrue(review.warnings.none { " not shown. " in it.message }, "${review.warnings}")
    }

    /** The CAUTIONs a personal message of [path] gets, as their texts: none when [path] is null. */
    private fun bip44CautionsOf(path: String?): List<String> =
        assertIs<EvmReviewResult.Ok>(builder().review(personalParsed("hi".toByteArray()), SENDER, path)).review.warnings
            .filter { it.code == "evm.bip44-address" }.map { it.message }

    /** The exact calldata Lumio's Token Approvals builds to revoke USDC for [SPENDER] inside Permit2 (#3341, `Permit2.revoke`). */
    private val permit2Revoke: ByteArray = Numeric.hexStringToByteArray(
        "0x87517c45" + "000000000000000000000000a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" +
            "0000000000000000000000001111111111111111111111111111111111111111" + "00".repeat(64),
    )

    /**
     * #3407: Lensly reads the Permit2 revoke Lumio builds. It shows the token, the spender, the amount 0 and the expiration 0, with no unknown-call
     * warning and no other DANGER, under the Warn policy and under the default Refuse policy.
     */
    @Test
    fun thePermit2RevokeLumioBuildsShowsTheTokenTheSpenderAndZeroWithNoWarning() {
        for (policy in UnknownCallPolicy.entries) {
            val review = reviewOf(txParsed(PERMIT2_ADDRESS, permit2Revoke), builder(unknownCalls = policy))

            assertEquals("approve (Permit2)", review.title, policy.name)
            val transaction = review.sections.single { it.heading == "Transaction" }.rows
            assertEquals(PERMIT2_ADDRESS, transaction.single { it.label == "Contract" }.value.text())
            assertEquals("approve(address,address,uint160,uint48)", transaction.single { it.label == "Function" }.value.text())
            val arguments = review.sections.single { it.heading == "Arguments" }.rows
            assertEquals(listOf("token", "spender", "amount", "expiration", ORIGIN_ROW), arguments.map { it.label })
            assertEquals(listOf(USDC, SPENDER, "0 (0 USDC)", "0", "dapp.example"), arguments.map { it.value.text() })
            assertEquals(emptyList(), review.warnings.filter { it.level != Danger.CAUTION }.map { it.code }, policy.name)
            assertTrue(review.warnings.none { it.code == "evm.unknown-call" }, policy.name)
            assertNull(review.sections.flatMap { it.rows }.find { it.label == "Calldata Hash (Keccak-256)" })
        }
    }

    /** #3407: a revoke of a token Lensly does not list shows the amount 0 in base units, and still no warning. */
    @Test
    fun aPermit2RevokeOfAnUnlistedTokenShowsZeroInBaseUnits() {
        val data = permit2Revoke.copyOf().also { it[4 + 31] = 0x22 }
        val review = reviewOf(txParsed(PERMIT2_ADDRESS, data))

        val amount = review.sections.single { it.heading == "Arguments" }.rows.single { it.label == "amount" }
        assertEquals("0 base units (unknown token, decimals unknown)", amount.value.text())
        assertTrue(review.warnings.none { it.level == Danger.DANGER })
    }

    /**
     * #3407: every near miss of the revoke keeps today's review: an unknown call with its DANGER under the Warn policy, and a refusal under
     * Refuse. A non-zero amount or expiration, another contract, a dirty top byte of an address word, a byte or word too many or too few, and
     * native value all miss; so does the exact revoke inside a Multicall3 batch, where Permit2 sees the batch as its caller.
     */
    @Test
    fun everyNearMissOfThePermit2RevokeKeepsTheUnknownCallWarning() {
        fun changed(at: Int, byte: Int) = permit2Revoke.copyOf().also { it[at] = byte.toByte() }
        val inBatch = encodeMulticall(
            MulticallShape.AGGREGATE3,
            deadline = null,
            calls = listOf(InnerCall(PERMIT2_ADDRESS, false, null, permit2Revoke, null, null)),
        )!!
        val cases = listOf(
            "an amount of 1" to txParsed(PERMIT2_ADDRESS, changed(4 + 3 * 32 - 1, 1)),
            "an amount in the top byte of its word" to txParsed(PERMIT2_ADDRESS, changed(4 + 2 * 32, 1)),
            "an expiration of 1" to txParsed(PERMIT2_ADDRESS, changed(4 + 4 * 32 - 1, 1)),
            "another contract" to txParsed(NFT, permit2Revoke),
            "a dirty top byte of the token word" to txParsed(PERMIT2_ADDRESS, changed(4, 1)),
            "a dirty top byte of the spender word" to txParsed(PERMIT2_ADDRESS, changed(4 + 32, 1)),
            "another selector" to txParsed(PERMIT2_ADDRESS, changed(0, 0x88)),
            "a trailing byte" to txParsed(PERMIT2_ADDRESS, permit2Revoke + byteArrayOf(0)),
            "a trailing word" to txParsed(PERMIT2_ADDRESS, permit2Revoke + ByteArray(32)),
            "a missing word" to txParsed(PERMIT2_ADDRESS, permit2Revoke.copyOf(permit2Revoke.size - 32)),
            "native value" to txParsed(PERMIT2_ADDRESS, permit2Revoke, value = BigInteger.ONE),
        )
        for ((name, parsed) in cases) {
            val review = reviewOf(parsed, builder(unknownCalls = UnknownCallPolicy.WARN))
            val unknown = review.warnings.single { it.code == "evm.unknown-call" }
            assertEquals(UNKNOWN_WARNING, unknown.message, name)
            assertEquals("Unknown Contract Call", refusalOf(parsed).reason, name)
        }
        val batched = reviewOf(txParsed(MULTICALL3, inBatch), builder(unknownCalls = UnknownCallPolicy.WARN))
        assertEquals(FieldPath("evm.data.call[0].selector"), batched.warnings.single { it.code == "evm.unknown-call" }.field)
        assertEquals("Unknown Contract Call", refusalOf(txParsed(MULTICALL3, inBatch)).reason)
    }
}

private const val ORIGIN_ROW = "Claimed by Request (Not Verified)"

private const val BIP44_CAUTION = "This key is a BIP44 address key, not one of this wallet's accounts. Check its address and path before you sign."

/** The parsed request of a personal message of [signData] on Monad testnet, as a wallet sends it, or on [chainId] when it names one. */
private fun personalParsed(signData: ByteArray, origin: String = "dapp.example", chainId: Long? = 10143L): ParsedRequest = EvmRequestParser.parsedOf(
    EthSignRequest(
        requestId = null,
        signData = signData,
        dataType = DataType.PERSONAL_MESSAGE,
        chainId = chainId,
        derivationPath = PATH,
        sourceFingerprint = null,
        address = null,
        origin = origin,
    ),
)

private const val AAVE_POOL = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
private const val AAVE_GATEWAY = "0xd01607c3c5ecaba394d8be377a08590149325722"
private const val UR_V2 = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"
/** A transaction names its contract in checksum form. */
private val UR_V2_TX = Keys.toChecksumAddress(UR_V2)
private const val UR_V1_2 = "0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad"
private val UR_V1_2_TX = Keys.toChecksumAddress(UR_V1_2)

/** The lines under a review's details that say a value is left unshown, in the order the review lists them. */
private fun unshownRowsOf(review: Review): List<String> = review.sections.flatMap { it.rows }.filter { it.label == STEPS_NOTE }.map { it.value.text() }
private const val STEPS_NOTE = "Steps Note"
private const val UR_MSG_SENDER = "0x0000000000000000000000000000000000000001"
private const val UR_ADDRESS_THIS = "0x0000000000000000000000000000000000000002"
private const val WETH_ADDRESS = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"
private const val DAI_ADDRESS = "0x6b175474e89094c44da98b954eedeac495271d0f"
private const val ACK_STEP_PAYEE = "I understand this call pays an account other than mine."
private const val ACK_LISTED_CONTRACT = "I understand Lensly cannot check this contract."

/** The approved Universal Router V2 `execute(bytes,bytes[],uint256)` on Ethereum. */
private fun urEntry(): WhitelistEntry {
    val signature = "execute(bytes,bytes[],uint256)"
    return WhitelistEntry(
        chainId = 1,
        contract = UR_V2,
        selector = WhitelistEntry.selectorOf(signature),
        signature = signature,
        meaning = "Runs the router commands in order.",
        params = listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256")),
        upgradeable = false,
    )
}

/** The calldata of `execute(commands, inputs, 1)`. */
private fun urExecute(commands: ByteArray, inputs: List<ByteArray>): ByteArray {
    val params = urEntry().params
    val decoded = listOf(
        DecodedParam(params[0], AbiValue.Dynamic(commands.toHex())),
        DecodedParam(params[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
        DecodedParam(params[2], AbiValue.Word("00".repeat(31) + "01")),
    )
    return Numeric.hexStringToByteArray(urEntry().selector) + AbiDecoder.encode(decoded)!!
}

/** WRAP_ETH of 1 ETH to [recipient]. */
private fun urWrapInput(recipient: String): ByteArray = word(BigInteger(recipient.removePrefix("0x"), 16)) + word(ONE_ETH)

/**
 * V3_SWAP_EXACT_IN of 1 WETH for at least 3,000 USDC through the 0.05% pool, or through each pool of [route] (its tokens in trade order),
 * with the output sent to [recipient].
 */
private fun urSwapInput(
    recipient: String,
    payerIsUser: Boolean = false,
    route: List<String> = listOf(WETH_ADDRESS, USDC_LOWER),
): ByteArray {
    val path = route.map { Numeric.hexStringToByteArray(it) }.reduce { a, b -> a + byteArrayOf(0, 1, 0xf4.toByte()) + b }
    val padded = path + ByteArray((32 - path.size % 32) % 32)
    return word(BigInteger(recipient.removePrefix("0x"), 16)) + word(ONE_ETH) + word(BigInteger.valueOf(3_000_000_000)) +
        word(BigInteger.valueOf(5 * 32)) + word(if (payerIsUser) BigInteger.ONE else BigInteger.ZERO) +
        word(BigInteger.valueOf(path.size.toLong())) + padded
}

/** A whitelisted `foo(address,uint256)` on [NFT]: a recipient and an amount, which the signed list approves. */
private fun fooEntry(): WhitelistEntry {
    val signature = "foo(address,uint256)"
    return WhitelistEntry(
        chainId = 1,
        contract = NFT,
        selector = WhitelistEntry.selectorOf(signature),
        signature = signature,
        meaning = "Moves the amount to the recipient.",
        params = listOf(WhitelistParam("to", "address"), WhitelistParam("amount", "uint256")),
        upgradeable = false,
    )
}

/** The calldata of `foo(SPENDER, 42)`: the selector, then one word per argument. */
private fun fooCalldata(): ByteArray =
    Numeric.hexStringToByteArray(fooEntry().selector) + word(BigInteger(SPENDER.removePrefix("0x"), 16)) + word(BigInteger.valueOf(42))

/** A whitelisted `setData(bytes)` on [NFT]: one bytes argument, which the signed list approves. */
private fun bytesEntry(): WhitelistEntry {
    val signature = "setData(bytes)"
    return WhitelistEntry(
        chainId = 1,
        contract = NFT,
        selector = WhitelistEntry.selectorOf(signature),
        signature = signature,
        meaning = "Stores the data on the contract.",
        params = listOf(WhitelistParam("data", "bytes")),
        upgradeable = false,
    )
}

/** The calldata of a call with one bytes argument: the selector, the offset, the length, then the payload padded to whole words. */
private fun bytesCall(selector: String, payload: ByteArray): ByteArray {
    val padding = ByteArray((32 - payload.size % 32) % 32)
    return Numeric.hexStringToByteArray(selector) + word(BigInteger.valueOf(32)) + word(BigInteger.valueOf(payload.size.toLong())) +
        payload + padding
}

/** A 32-byte ABI word holding [value]. */
private fun word(value: BigInteger): ByteArray {
    val bytes = value.toByteArray().takeLast(32).toByteArray()
    return ByteArray(32 - bytes.size) + bytes
}

private const val LIDO = "0xae7ab96520de3a18e5e111b5eaab095312d7fe84"
private val ONE_ETH = BigInteger("1000000000000000000")
private val TWO_ETH = BigInteger("2000000000000000000")
private val THREE_ETH = BigInteger("3000000000000000000")

/** The approved Lido `submit(address)`, whose step line names the amount the call sends. */
private fun lidoEntry(): WhitelistEntry {
    val signature = "submit(address)"
    return WhitelistEntry(
        chainId = 1,
        contract = LIDO,
        selector = WhitelistEntry.selectorOf(signature),
        signature = signature,
        meaning = "Stakes the ETH the call sends.",
        params = listOf(WhitelistParam("referral", "address")),
        upgradeable = false,
    )
}

/** A Multicall3 batch of two Lido `submit` calls. [first] and [second] are their values, or null for a shape that has none. */
private fun lidoBatch(shape: MulticallShape, first: BigInteger?, second: BigInteger?): ByteArray {
    val calldata = Numeric.hexStringToByteArray(lidoEntry().selector) + word(BigInteger.ZERO)
    val calls = listOf(first, second).map {
        InnerCall(target = LIDO, allowFailure = false, value = it, calldata = calldata, call = null, nested = null)
    }
    return encodeMulticall(shape, deadline = null, calls = calls)!!
}

/** The refusal of a batch whose call values do not sum exactly to the amount it sends (`FundedBatch`, FS-660 property 3). */
private const val VALUE_MISMATCH =
    "The values of the calls do not add up to the amount the batch sends, so the contract would reject it and Lensly cannot show it."

/** `aggregate3Value` with one call: a transfer of nothing on USDC, which the registry knows, that sends [value] along (1 ETH by default). */
private fun aggregate3ValueTransfer(allowFailure: Boolean = false, value: BigInteger = ONE_ETH): ByteArray {
    val transfer = ContractCall.Transfer("0x1111111111111111111111111111111111111111", BigInteger.ZERO).encode()!!
    val call = InnerCall(USDC, allowFailure = allowFailure, value = value, calldata = transfer, call = ContractCall.decode(transfer), nested = null)
    return encodeMulticall(MulticallShape.AGGREGATE3_VALUE, deadline = null, calls = listOf(call))!!
}

/** An `aggregate3` call to Multicall3 whose one call is an `aggregate3` of [nestedOn], holding an unlimited USDC approval. */
private fun nestedMulticall3Batch(nestedOn: String): ByteArray {
    val approveBytes = ContractCall.Approve(SPENDER, MAX_UINT256).encode()!!
    val approve = InnerCall(USDC, allowFailure = false, value = null, calldata = approveBytes, call = ContractCall.decode(approveBytes), nested = null)
    val nestedBytes = encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(approve))!!
    val outer = InnerCall(
        target = nestedOn,
        allowFailure = false,
        value = null,
        calldata = nestedBytes,
        call = null,
        nested = Multicall(deadline = null, calls = listOf(approve)),
    )
    return encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = listOf(outer))!!
}

private const val UNISWAP_ROUTER02 = "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45"

/** The Compound V3 bulker on Ethereum mainnet, whose `invoke` runs its actions in order. */
private const val COMPOUND_BULKER = "0xa397a8c2086c554b531c02e29f3291c9704b00c7"
private const val AAVE_BORROW_PAYEE_WARNING = "This sends the borrowed funds to 0x8787 0Bca … 0B4f A4E2, not you"

/** The Aave pool approved to run `multicall(bytes[])`, with nothing that says it delegates. */
private fun aavePoolBatchEntry() = WhitelistEntry(
    chainId = 1,
    contract = AAVE_POOL,
    selector = "0x${MulticallShape.BYTES_ARRAY.selector}",
    signature = MulticallShape.BYTES_ARRAY.signature,
    meaning = "Runs the calls in order.",
    params = listOf(WhitelistParam("data", "bytes[]")),
    upgradeable = false,
)

private fun aaveBorrowEntry() = WhitelistEntry(
    chainId = 1,
    contract = AAVE_POOL,
    selector = "0xa415bcad",
    signature = "borrow(address,uint256,uint256,uint16,address)",
    meaning = "Borrows an asset.",
    params = listOf(
        WhitelistParam("asset", "address"),
        WhitelistParam("amount", "uint256"),
        WhitelistParam("interestRateMode", "uint256"),
        WhitelistParam("referralCode", "uint16"),
        WhitelistParam("onBehalfOf", "address"),
    ),
    upgradeable = false,
)

/** `multicall(bytes[])` with one call: an Aave borrow of 1 USDC at the variable rate on behalf of the signer. */
private fun aaveBorrowBatch(): ByteArray {
    val borrow = Numeric.hexStringToByteArray("0xa415bcad") + word(BigInteger(USDC.removePrefix("0x"), 16)) + word(BigInteger.valueOf(1_000_000)) +
        word(BigInteger.TWO) + word(BigInteger.ZERO) + word(BigInteger(SENDER.removePrefix("0x"), 16))
    val call = InnerCall(target = null, allowFailure = null, value = null, calldata = borrow, call = null, nested = null)
    return encodeMulticall(MulticallShape.BYTES_ARRAY, deadline = null, calls = listOf(call))!!
}

private const val UR_2_1_1 = "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"
private const val UR_2_1_2 = "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"
private val UR_2_1 = listOf(UR_2_1_1, UR_2_1_2)

/** Every Universal Router deployment Lensly reads: V1.2, V2, 2.1.1 and 2.1.2. */
private val UR_ROUTERS = listOf(UR_V1_2, UR_V2) + UR_2_1

/** One path to a Universal Router part Lensly cannot read (#2203): the request's target and calldata, and the ticks its review must name. */
private class UnreadPath(val name: String, val to: String, val calldata: ByteArray, val ticks: List<String>)

/** The tick of a router command Lensly cannot read, by its command type. */
private fun commandTick(type: Int): String = "I understand Lensly cannot read command 0x%02x in this router call.".format(type)

/** The one tick of a transaction with [n] parts Lensly cannot read, [n] being 2 or more (#2659). */
private fun unreadPartsTick(n: Int): String = "I understand Lensly cannot read $n parts of this transaction."

/** The Compound V3 bulker's `invoke(bytes32[],bytes[])` on mainnet, as the signed list approves it. */
private fun bulkerEntry(): WhitelistEntry {
    val signature = "invoke(bytes32[],bytes[])"
    return WhitelistEntry(
        chainId = 1,
        contract = COMPOUND_BULKER,
        selector = WhitelistEntry.selectorOf(signature),
        signature = signature,
        meaning = "Runs the bulker actions in order.",
        params = listOf(WhitelistParam("actions", "bytes32[]"), WhitelistParam("data", "bytes[]")),
        upgradeable = false,
    )
}

/** The calldata of the bulker's `invoke` with the actions [names] (ASCII, zero-padded to 32 bytes) and their [data]. */
private fun bulkerInvoke(names: List<String>, data: List<ByteArray>): ByteArray {
    val entry = bulkerEntry()
    val words = names.map { AbiValue.Word(it.toByteArray(Charsets.US_ASCII).copyOf(32).toHex()) }
    return Numeric.hexStringToByteArray(entry.selector) + AbiDecoder.encode(
        listOf(DecodedParam(entry.params[0], AbiValue.Items(words)), DecodedParam(entry.params[1], AbiValue.Items(data.map { AbiValue.Dynamic(it.toHex()) }))),
    )!!
}

/** The command types [router] reads: V1.2 has no 0x07 and runs marketplace commands at 0x10, V2 has no 0x07, and 2.1.x reads both. */
private fun knownTypes(router: String): List<Int> = when (router) {
    UR_V1_2 -> (0x00..0x06) + (0x08..0x0e)
    UR_V2 -> (0x00..0x06) + (0x08..0x0e) + 0x10
    else -> (0x00..0x0e) + 0x10
}

private fun addressWord(address: String): ByteArray = word(BigInteger(address.removePrefix("0x"), 16))

private fun numberWord(value: Long): ByteArray = word(BigInteger.valueOf(value))

/** The ABI encoding of [data] as a bytes value: its length, then its bytes padded to whole words. */
private fun abiBytes(data: ByteArray): ByteArray = numberWord(data.size.toLong()) + data + ByteArray((32 - data.size % 32) % 32)

/**
 * A v3 swap (0x00, 0x01) of WETH for USDC through the 0.05% pool, or a v2 swap (0x08, 0x09) along [v2Path], paid by the router and sent to
 * the signer, in the layout of [router]: 2.1.x reads a sixth argument, the minimum price of each hop, which is [prices].
 */
private fun routerSwap(
    router: String,
    amount: BigInteger = ONE_ETH,
    limit: BigInteger = BigInteger.valueOf(3_000_000_000),
    prices: List<BigInteger> = emptyList(),
    v2Path: List<String>? = null,
): ByteArray {
    val path = v2Path?.let { tokens -> tokens.fold(numberWord(tokens.size.toLong())) { out, token -> out + addressWord(token) } }
        ?: abiBytes(Numeric.hexStringToByteArray(WETH_ADDRESS) + byteArrayOf(0, 1, 0xf4.toByte()) + Numeric.hexStringToByteArray(USDC_LOWER))
    val hopPrices = router in UR_2_1
    val heads = if (hopPrices) 6L else 5L
    val head = addressWord(SENDER) + word(amount) + word(limit) + numberWord(heads * 32) + numberWord(0)
    if (!hopPrices) return head + path
    val priceList = prices.fold(numberWord(prices.size.toLong())) { out, price -> out + word(price) }
    return head + numberWord(heads * 32 + path.size) + path + priceList
}

/** The input of command 0x10: the ABI encoding of (bytes actions, bytes[] params). */
private fun routerV4Input(actions: ByteArray, params: List<ByteArray>): ByteArray {
    val actionBytes = abiBytes(actions)
    var offset = params.size * 32L
    var heads = ByteArray(0)
    var tails = ByteArray(0)
    params.map(::abiBytes).forEach {
        heads += numberWord(offset)
        tails += it
        offset += it.size
    }
    return numberWord(64) + numberWord(64L + actionBytes.size) + actionBytes + numberWord(params.size.toLong()) + heads + tails
}

/**
 * The argument of a v4 single-pool swap (action 0x06 to 0x08) of 1 USDC through the pool of [currency0], [currency1] and [fee], with no
 * hook: (poolKey, zeroForOne, amount, limit, hookData), and on [router] 2.1.x minHopPriceX36 [price] before the hook data.
 */
private fun v4SinglePool(router: String, currency0: String = USDC_LOWER, currency1: String = WETH_ADDRESS, fee: Long = 500, price: Long = 0): ByteArray {
    val key = addressWord(currency0) + addressWord(currency1) + numberWord(fee) + numberWord(60) + numberWord(0)
    val swap = key + numberWord(1) + numberWord(1_000_000) + numberWord(0)
    return if (router in UR_2_1) {
        numberWord(32) + swap + numberWord(price) + numberWord(10L * 32) + numberWord(0)
    } else {
        numberWord(32) + swap + numberWord(9L * 32) + numberWord(0)
    }
}

/** The argument of a v4 swap along a path (action 0x07, 0x09) from USDC through [hops] pools, on V2's v4-periphery (no hop prices). */
private fun v4PathOnV2(hops: Int): ByteArray {
    val hop = addressWord(WETH_ADDRESS) + numberWord(500) + numberWord(60) + numberWord(0) + numberWord(5L * 32) + numberWord(0)
    var offset = hops * 32L
    var heads = ByteArray(0)
    repeat(hops) {
        heads += numberWord(offset)
        offset += hop.size
    }
    val path = (0 until hops).fold(numberWord(hops.toLong()) + heads) { out, _ -> out + hop }
    return numberWord(32) + addressWord(USDC_LOWER) + numberWord(4L * 32) + numberWord(1_000_000) + numberWord(0) + path
}

/** A v4 take or take-portion argument: (currency, recipient, amount or bips). */
private fun v4Take(amount: Long): ByteArray = addressWord(USDC_LOWER) + addressWord(UR_MSG_SENDER) + numberWord(amount)

/** A token, recipient and amount input, as Permit2 transfer, sweep, transfer and pay-portion commands read it. */
private fun tokenRecipientAmount(token: String, amount: BigInteger, recipient: String = SENDER): ByteArray =
    addressWord(token) + addressWord(recipient) + word(amount)

/** The paths of #2203's private list, one row each, built over every router deployment Lensly reads. */
private fun unreadRouterPaths(): List<UnreadPath> = buildList {
    fun direct(name: String, router: String, commands: List<Int>, inputs: List<ByteArray>, ticks: List<String>) =
        add(UnreadPath("$name on $router", Keys.toChecksumAddress(router), urExecute(commands.map { it.toByte() }.toByteArray(), inputs), ticks))
    val unwrap = addressWord(SENDER) + numberWord(0)
    val cannotDecode = byteArrayOf(1)
    UR_ROUTERS.forEach { router ->
        val unknown = when (router) {
            UR_V1_2 -> listOf(0x07, 0x0f, 0x10, 0x11, 0x3f)
            UR_V2 -> listOf(0x07, 0x0f, 0x11, 0x3f)
            else -> listOf(0x0f, 0x11, 0x3f, 0x7f)
        }
        val mask = if (router in UR_2_1) 0x7f else 0x3f
        unknown.forEach { direct("unknown command 0x%02x".format(it), router, listOf(it), listOf(ByteArray(32) { 1 }), listOf(commandTick(it))) }
        // The allow-revert flag, and on V1.2 and V2 a flag bit the router does not read, around a command Lensly cannot read.
        direct("an unknown command with flags", router, listOf(0x80 or unknown.first()), listOf(ByteArray(32) { 1 }), listOf(commandTick(unknown.first())))
        if (mask == 0x3f) direct("an unknown command with bit 0x40", router, listOf(0x40 or 0x0f), listOf(ByteArray(32)), listOf(commandTick(0x0f)))
        knownTypes(router).forEach { type ->
            direct("command 0x%02x whose input does not decode".format(type), router, listOf(type), listOf(cannotDecode), listOf(commandTick(type)))
            direct("command 0x%02x with the allow-revert flag whose input does not decode".format(type), router, listOf(0x80 or type), listOf(cannotDecode), listOf(commandTick(type)))
        }
        // Commands the router always reverts on, which Lensly shows raw.
        direct("a v3 swap of 0", router, listOf(0x00), listOf(routerSwap(router, amount = BigInteger.ZERO)), listOf(commandTick(0x00)))
        direct("a v3 swap whose minimum no pool pays", router, listOf(0x00), listOf(routerSwap(router, limit = BigInteger.ONE.shiftLeft(255))), listOf(commandTick(0x00)))
        direct("a v3 exact output of maximum input 0", router, listOf(0x01), listOf(routerSwap(router, limit = BigInteger.ZERO)), listOf(commandTick(0x01)))
        direct("a v2 swap along one token", router, listOf(0x08), listOf(routerSwap(router, v2Path = listOf(WETH_ADDRESS))), listOf(commandTick(0x08)))
        direct("a pay portion above the whole", router, listOf(0x06), listOf(tokenRecipientAmount(USDC_LOWER, BigInteger.valueOf(10_001))), listOf(commandTick(0x06)))
        direct("a transfer of ETH of 2^255 wei", router, listOf(0x05), listOf(tokenRecipientAmount("0x0000000000000000000000000000000000000000", BigInteger.ONE.shiftLeft(255))), listOf(commandTick(0x05)))
        // A readable command before one Lensly cannot read keeps that part's own tick; two it cannot read share the tick that counts them (#2659).
        direct("a read command, then an unread one", router, listOf(0x0c, unknown.first()), listOf(unwrap, ByteArray(32)), listOf(commandTick(unknown.first())))
        direct("two unread commands", router, listOf(unknown[0], 0x00), listOf(ByteArray(32), cannotDecode), listOf(unreadPartsTick(2)))
        // A whole call Lensly cannot read keeps its whole-call tick: a count of commands that is not the count of inputs, and a call that
        // may leave more tokens in the router than Lensly tracks.
        direct("a count mismatch", router, listOf(0x0c, 0x0c), listOf(unwrap), listOf(ACK_WHITELIST))
        val tokens = (1..9).map { "0x" + "%040x".format(0x1000 + it) }
        direct("nine tokens kept in the router", router, List(9) { 0x02 }, tokens.map { tokenRecipientAmount(it, BigInteger.ONE, UR_ADDRESS_THIS) }, listOf(ACK_WHITELIST))
    }
    direct("a pay portion of 0 bips", UR_V1_2, listOf(0x06), listOf(tokenRecipientAmount(USDC_LOWER, BigInteger.ZERO)), listOf(commandTick(0x06)))
    UR_2_1.forEach { router ->
        direct("a full-precision portion above the whole", router, listOf(0x07), listOf(tokenRecipientAmount(USDC_LOWER, BigInteger.TEN.pow(18) + BigInteger.ONE)), listOf(commandTick(0x07)))
        direct("a v3 swap with hop prices", router, listOf(0x00), listOf(routerSwap(router, prices = listOf(BigInteger.ONE))), listOf(commandTick(0x00)))
        direct("a v2 swap with hop prices", router, listOf(0x08), listOf(routerSwap(router, prices = listOf(BigInteger.ONE), v2Path = listOf(WETH_ADDRESS, USDC_LOWER))), listOf(commandTick(0x08)))
        direct("a v4 swap with a hop price", router, listOf(0x10), listOf(routerV4Input(byteArrayOf(0x06), listOf(v4SinglePool(router, price = 1)))), listOf(commandTick(0x10)))
        direct("a v4 swap in V2's layout", router, listOf(0x10), listOf(routerV4Input(byteArrayOf(0x06), listOf(v4SinglePool(UR_V2)))), listOf(commandTick(0x10)))
    }
    // Actions nested in a v4 swap (0x10) that Lensly cannot read make the command one it cannot read.
    (listOf(UR_V2) + UR_2_1).forEach { router ->
        val v4 = { name: String, actions: ByteArray, params: List<ByteArray> -> direct(name, router, listOf(0x10), listOf(routerV4Input(actions, params)), listOf(commandTick(0x10))) }
        v4("an unknown v4 action", byteArrayOf(0x00), listOf(ByteArray(32) { 1 }))
        v4("a v4 action whose params do not decode", byteArrayOf(0x0e), listOf(cannotDecode))
        v4("v4 actions and params of different counts", byteArrayOf(0x0e, 0x0e), listOf(v4Take(1)))
        v4("17 v4 actions", ByteArray(17) { 0x0e }, List(17) { v4Take(1) })
        v4("a v4 take portion above the whole", byteArrayOf(0x10), listOf(v4Take(10_001)))
        v4("a v4 pool whose currencies are out of order", byteArrayOf(0x06), listOf(v4SinglePool(router, currency0 = WETH_ADDRESS, currency1 = USDC_LOWER)))
        v4("a v4 pool of a dynamic fee", byteArrayOf(0x06), listOf(v4SinglePool(router, fee = 0x800000)))
        v4("a read v4 action, then an unknown one", byteArrayOf(0x06, 0x00), listOf(v4SinglePool(router), ByteArray(32)))
    }
    direct("a v4 swap along no pool", UR_V2, listOf(0x10), listOf(routerV4Input(byteArrayOf(0x07), listOf(v4PathOnV2(0)))), listOf(commandTick(0x10)))
    direct("a v4 swap along five pools", UR_V2, listOf(0x10), listOf(routerV4Input(byteArrayOf(0x07), listOf(v4PathOnV2(5)))), listOf(commandTick(0x10)))
    // A router call inside a Multicall3 batch.
    fun nested(name: String, calls: List<Pair<String, ByteArray>>, ticks: List<String>) {
        val inner = calls.map { (router, calldata) ->
            InnerCall(Keys.toChecksumAddress(router), allowFailure = false, value = null, calldata = calldata, call = null, nested = null)
        }
        add(UnreadPath("$name in a Multicall3 batch", MULTICALL3, encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = inner)!!, ticks))
    }
    nested("an unknown command", listOf(UR_V2 to urExecute(byteArrayOf(0x07), listOf(ByteArray(32)))), listOf(commandTick(0x07)))
    nested("a known command whose input does not decode", listOf(UR_V1_2 to urExecute(byteArrayOf(0x0c), listOf(cannotDecode))), listOf(commandTick(0x0c)))
    nested("a v4 swap with a hop price", listOf(UR_2_1_1 to urExecute(byteArrayOf(0x10), listOf(routerV4Input(byteArrayOf(0x06), listOf(v4SinglePool(UR_2_1_1, price = 1)))))), listOf(commandTick(0x10)))
    nested("a count mismatch", listOf(UR_V2 to urExecute(byteArrayOf(0x0c, 0x0c), listOf(unwrap))), listOf(ACK_WHITELIST))
    nested(
        "two router calls, each with a command Lensly cannot read",
        listOf(UR_V2 to urExecute(byteArrayOf(0x07), listOf(ByteArray(32))), UR_2_1_2 to urExecute(byteArrayOf(0x0f), listOf(ByteArray(32)))),
        listOf(unreadPartsTick(2)),
    )
}

/** "command 0x.." in a row or warning, which names the router command it is about. */
private val COMMAND_NAMED = Regex("[Cc]ommand (0x[0-9a-f]{2})")

/** The rows and warnings of [review] that say Lensly cannot read a part of a call: a raw input, a "cannot read" or a "does not show yet". */
private fun unreadMarkers(review: Review): List<String> =
    review.sections.flatMap { it.rows }.map { it.label }.filter { ": raw input " in it || it.startsWith("Lensly cannot read") } +
        review.warnings.map { it.message }.filter { "cannot read" in it || "does not show yet" in it }

/**
 * Why [review] could be signed without the tick of a part it cannot read, or null when it cannot (#2203). A part named by its command needs
 * that command's tick, or, when the review holds two or more parts Lensly cannot read, the tick that counts them (#2659); any other part
 * needs the whole call's tick. Every tick approves the review, no tick does not, and neither does every tick but
 * one of a "cannot read" warning.
 */
private fun unreadTickGap(review: Review): String? {
    val markers = unreadMarkers(review)
    if (markers.isEmpty()) return null
    val checks = review.checkLabels().toSet()
    val parts = review.warnings.count { it.code == "evm.steps" && it.acknowledge?.startsWith("I understand Lensly cannot read ") == true }
    markers.forEach { marker ->
        val tickOf = { type: Int -> if (parts >= 2) unreadPartsTick(parts) else commandTick(type) }
        val tick = COMMAND_NAMED.find(marker)?.let { tickOf(it.groupValues[1].removePrefix("0x").toInt(16)) } ?: ACK_WHITELIST
        if (tick !in checks) return "\"$marker\" has no tick \"$tick\"; checks $checks"
    }
    if (Approval.of(review, checks, "wallet", 0, ByteArray(0)) == null) return "every tick does not approve it: ${review.warnings}"
    if (Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)) != null) return "no tick approves it"
    val unreadTicks = review.warnings.filter { it.message.startsWith("Lensly cannot read") }.mapNotNull { it.acknowledge }.toSet()
    if (unreadTicks.isEmpty()) return "no \"Lensly cannot read\" warning has a tick: ${review.warnings}"
    unreadTicks.forEach { if (Approval.of(review, checks - it, "wallet", 0, ByteArray(0)) != null) return "approved without \"$it\"" }
    return null
}

/** A random input for a command of [type] on [router]: a read template, the template cut short or with one byte changed, or random bytes. */
private fun randomCommandInput(random: kotlin.random.Random, router: String, type: Int): ByteArray {
    val template: ByteArray? = when (type) {
        0x00, 0x01 -> routerSwap(router, prices = if (random.nextInt(4) == 0) listOf(BigInteger.ONE) else emptyList())
        0x02, 0x05 -> tokenRecipientAmount(USDC_LOWER, BigInteger.ONE)
        0x04 -> tokenRecipientAmount(USDC_LOWER, BigInteger.ZERO)
        0x06 -> tokenRecipientAmount(USDC_LOWER, BigInteger.valueOf(random.nextLong(12_000)))
        0x07 -> tokenRecipientAmount(USDC_LOWER, BigInteger.valueOf(random.nextLong(2_000_000_000_000_000_000)))
        0x08, 0x09 -> routerSwap(router, v2Path = listOf(WETH_ADDRESS, USDC_LOWER))
        0x0b -> urWrapInput(if (random.nextBoolean()) SENDER else UR_ADDRESS_THIS)
        0x0c -> addressWord(SENDER) + numberWord(0)
        0x0e -> addressWord(SENDER) + addressWord(USDC_LOWER) + numberWord(1)
        0x10 -> {
            val pool = listOf<() -> Pair<Byte, ByteArray>>(
                { 0x06.toByte() to v4SinglePool(router, price = if (random.nextInt(4) == 0) 1 else 0) },
                { 0x0c.toByte() to addressWord(USDC_LOWER) + numberWord(1_000_000) },
                { 0x0f.toByte() to addressWord(WETH_ADDRESS) + numberWord(0) },
                { 0x10.toByte() to v4Take(random.nextLong(12_000)) },
                { random.nextInt(256).toByte() to random.nextBytes(32 * random.nextInt(4)) },
            )
            val actions = List(1 + random.nextInt(3)) { pool.random(random)() }
            routerV4Input(actions.map { it.first }.toByteArray(), actions.map { it.second })
        }
        else -> null
    }
    return when (val kind = random.nextInt(10)) {
        in 0..5 -> template ?: random.nextBytes(random.nextInt(161))
        6 -> template?.let { it.copyOf(random.nextInt(it.size)) } ?: random.nextBytes(random.nextInt(161))
        7, 8 -> template?.copyOf()?.also { if (it.isNotEmpty()) it[random.nextInt(it.size)] = random.nextInt(256).toByte() } ?: random.nextBytes(kind * 8)
        else -> random.nextBytes(random.nextInt(161))
    }
}

/** A random router execute call to a random router: one to four commands, each a byte the router reads or any byte, with its input. */
private fun randomRouterCall(random: kotlin.random.Random): Pair<String, ByteArray> {
    val router = UR_ROUTERS.random(random)
    val mask = if (router in UR_2_1) 0x7f else 0x3f
    val commands = List(1 + random.nextInt(4)) {
        if (random.nextInt(4) != 0) knownTypes(router).random(random) or (if (random.nextInt(8) == 0) 0x80 else 0) else random.nextInt(256)
    }
    val inputs = commands.map { randomCommandInput(random, router, it and mask) }.toMutableList()
    // A count of inputs that is not the count of commands, now and then.
    if (random.nextInt(20) == 0) inputs.removeAt(0)
    return router to urExecute(commands.map { it.toByte() }.toByteArray(), inputs)
}

/** A random request: a router call, or, one time in four, one or two router calls inside a Multicall3 batch. */
private fun randomRouterRequest(random: kotlin.random.Random): Pair<String, ByteArray> {
    if (random.nextInt(4) != 0) return randomRouterCall(random).let { (router, calldata) -> Keys.toChecksumAddress(router) to calldata }
    val calls = List(1 + random.nextInt(2)) { randomRouterCall(random) }.map { (router, calldata) ->
        InnerCall(Keys.toChecksumAddress(router), allowFailure = false, value = null, calldata = calldata, call = null, nested = null)
    }
    return MULTICALL3 to encodeMulticall(MulticallShape.AGGREGATE3, deadline = null, calls = calls)!!
}
