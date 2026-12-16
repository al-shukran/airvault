package app.airvault.chains.evm.signer

import app.airvault.core.model.AddressGroups
import app.airvault.core.model.ChainId
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.Warning
import app.airvault.core.model.stopsSigning
import app.airvault.core.model.text
import app.lensly.core.parse.ParserLimits
import app.lensly.core.registry.DenylistEntry
import app.lensly.core.registry.DenylistSeverity
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.Registry
import app.lensly.core.registry.sameTypeName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.web3j.crypto.Keys

/*
 * Real off-chain payloads of Hyperliquid and AsterDex, parsed and reviewed. Sources, per payload:
 * Hyperliquid: hyperliquid-python-sdk, hyperliquid/utils/signing.py (l1_payload, user_signed_payload, sign_user_signed_action) and
 * hyperliquid/exchange.py (usd_transfer, withdraw_from_bridge, approve_agent). Connection ID of the L1 fixtures: the dummy action of
 * tests/signing_test.py, computed from its msgpack encoding, and the production hash asserted in test_phantom_agent_creation_matches_production.
 * AsterDex: github.com/asterdex/api-docs, V3 futures doc, "Register and Approve Agent" and "Supported Signing Algorithms" (chainId=1666).
 * Lighter: github.com/elliottech/lighter-go, types/txtypes/utils.go (TemplateChangePubKey) and change_pub_key.go (GetL1SignatureBody).
 */

private const val SENDER = "0x14791697260E4c9A71f18484C9f997B308e59325"
private const val ZERO = "0x0000000000000000000000000000000000000000"
private const val AGENT = "0x5e9ee1089755c3435139848e47e6635505d5a13a"
private const val AGENT_CHECKSUM = "0x5E9EE1089755C3435139848e47e6635505D5a13A"
private const val DUMMY_CONNECTION_ID = "0xf528daee6a0bd11407b483cfcd9a48c56884180b70ee86f124053e5fc1bf4d57"
private const val PRODUCTION_CONNECTION_ID = "0x0fcbeda5ae3c4950a548021552a4fea2226858c4453571bf3f24ba017eac2908"
private const val ARBITRUM = 42161L
private const val BNB = 56L
private const val HYPERLIQUID_L1_LABEL = "Off-Chain Signature for Hyperliquid"
private const val ASTER_LABEL = "Off-Chain Signature for AsterDex"
private const val HL_NOTE = "The domain matches Hyperliquid's published message format. " +
    "Lensly cannot tell what the requester does with the signature."
private const val ASTER_NOTE = "The domain matches AsterDex's published message format. " +
    "Lensly cannot tell what the requester does with the signature."
private const val HASHED_LABEL = "Action Details Are Hashed by Hyperliquid and Cannot Be Shown"
private const val HASHED_NOTE = "This message carries a hash of the action. Lensly cannot read the action, so it cannot show what it does. " +
    "It can be an order, a transfer into a vault, a transfer between sub-accounts, or another action."
private const val MULTI_SIG_TEXT = "This hands control of this account to the listed signers. Your own key can no longer act alone. " +
    "Check the signers and the threshold before you sign."
private const val HL_CAUTION = "This signature is for Hyperliquid. It can authorize actions in your Hyperliquid account. " +
    "Check the message before you sign."
private const val ASTER_CAUTION = "This signature is for AsterDex. It can authorize actions in your AsterDex account. " +
    "Check the message before you sign."
private const val HL_ACK = "I understand this signature goes to Hyperliquid, and Lensly cannot tell what it does."
private const val ANY_CHAIN_NOTE = "The domain names no chain ID, so this signature is valid on any chain."
private const val APPROVE_TEXT = "This approves another key to act for this account. Check the agent address and name before you sign."
private const val BUILDER_FEE_TEXT = "This lets the builder take a fee of up to the maximum fee rate on every order you place. " +
    "Check the builder address and the maximum fee rate before you sign."
private const val TOKEN_DELEGATE_TEXT = "This stakes HYPE with a validator, or takes it back from one. Staked HYPE is locked for a while. " +
    "Check the validator, the amount and whether it undelegates before you sign."
private const val SUB_ACCOUNT_TEXT = "This sends from a sub-account, not from the account that signs. Check the sub-account address before you sign."
private const val SEND_TO_EVM_TEXT = "This sends funds from this account to a recipient on another chain, and passes the data to the receiving contract. " +
    "The recipient may not be you. Check the recipient, the chain and the data before you sign."
private const val WITHDRAW_TEXT = "This withdraws funds from this account. Check the destination and amount before you sign."

private const val ASTER_APPROVE_MESSAGE = "user=$SENDER&nonce=1748310859508867&agentName=example&agentAddress=$AGENT" +
    "&expired=1800000000000&signatureChainId=56&canSpotTrade=true&canPerpTrade=true&canWithdraw=false&ipWhitelist="
private const val ASTER_MASTER_MESSAGE = "childAddress=$AGENT&name=example&nonce=1748310859508867&user=$SENDER" +
    "&childSignature=0xa7a7467a09f42c44e5b05a6514d3a061edf058902fee3eee71b96309c98abd4157e489047f4f7ee69b582554576c551387d1229604345811d2721a1f116a8ac01c"

/** The Lighter API key message for public key bytes 01..28 (40 bytes), nonce 5, account 3 and API key index 2, as its template fills it. */
private val LIGHTER_MESSAGE: String = "Register Lighter Account\n\npubkey: 0x" + (1..40).joinToString("") { "%02x".format(it) } +
    "\nnonce: 0x0000000000000005\naccount index: 0x0000000000000003\napi key index: 0x0000000000000002\n" +
    "Only sign this message for a trusted client!"

private const val DOMAIN_TYPES = """{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
    """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}"""

/** The L1 phantom agent: the typed message of a Hyperliquid L1 action, on the Exchange domain of chain 1337. */
private fun l1Agent(source: String, connectionId: String, extra: String = "") =
    """{"types":{"Agent":[{"name":"source","type":"string"},{"name":"connectionId","type":"bytes32"}],"EIP712Domain":[$DOMAIN_TYPES]},""" +
        """"primaryType":"Agent","domain":{"chainId":1337,"name":"Exchange","verifyingContract":"$ZERO","version":"1"},""" +
        """"message":{"source":"$source","connectionId":"$connectionId"$extra}}"""

/** A user-signed Hyperliquid action on the HyperliquidSignTransaction domain of [chainId] (421614 as its SDK builds it), as its SDK builds it. */
private fun userSigned(primaryType: String, fields: String, message: String, version: String = "1", chainId: Long = 421614) =
    """{"types":{"$primaryType":[$fields],"EIP712Domain":[$DOMAIN_TYPES]},"primaryType":"$primaryType",""" +
        """"domain":{"name":"HyperliquidSignTransaction","version":"$version","chainId":$chainId,"verifyingContract":"$ZERO"},""" +
        """"message":{$message}}"""

private const val TRANSFER_FIELDS = """{"name":"hyperliquidChain","type":"string"},{"name":"destination","type":"string"},""" +
    """{"name":"amount","type":"string"},{"name":"time","type":"uint64"}"""

/** The usdSend action as exchange.py posts it: its type and signatureChainId are members the typed fields do not declare. */
private val USD_SEND = userSigned(
    "HyperliquidTransaction:UsdSend",
    TRANSFER_FIELDS,
    """"type":"usdSend","destination":"$AGENT","amount":"1","time":1687816341423,"signatureChainId":"0x66eee","hyperliquidChain":"Testnet"""",
)

/** An AsterDex typed message: one string member, msg, on the AsterSignTransaction domain of [chainId]. */
private fun asterMessage(chainId: Int, msg: String) =
    """{"types":{"EIP712Domain":[$DOMAIN_TYPES],"Message":[{"name":"msg","type":"string"}]},"primaryType":"Message",""" +
        """"domain":{"name":"AsterSignTransaction","version":"1","chainId":$chainId,"verifyingContract":"$ZERO"},""" +
        """"message":{"msg":"$msg"}}"""

private const val HYPE_SYSTEM = "0x2222222222222222222222222222222222222222"
private const val TOKEN_SYSTEM = "0x20000000000000000000000000000000000000c8"
private const val HYPE_NEAR_MISS = "0x2222222222222222222222222222222222222223"
private const val TOKEN_NEAR_MISS = "0x21000000000000000000000000000000000000c8"

private const val SPOT_SEND_FIELDS = """{"name":"hyperliquidChain","type":"string"},{"name":"destination","type":"string"},""" +
    """{"name":"token","type":"string"},{"name":"amount","type":"string"},{"name":"time","type":"uint64"}"""

private const val SEND_ASSET_FIELDS = """{"name":"hyperliquidChain","type":"string"},{"name":"destination","type":"string"},""" +
    """{"name":"sourceDex","type":"string"},{"name":"destinationDex","type":"string"},{"name":"token","type":"string"},""" +
    """{"name":"amount","type":"string"},{"name":"fromSubAccount","type":"string"},{"name":"nonce","type":"uint64"}"""

/** A SpotSend of HYPE to [destination] on the HyperliquidSignTransaction domain, as the SDK builds it. */
private fun spotSend(destination: String) = userSigned(
    "HyperliquidTransaction:SpotSend",
    SPOT_SEND_FIELDS,
    """"type":"spotSend","destination":"$destination","token":"HYPE:0x0d01dc56dcaaca66ad901c959b4011ec","amount":"1",""" +
        """"time":1687816341423,"signatureChainId":"0x66eee","hyperliquidChain":"Mainnet"""",
)

/** A SendAsset of HYPE to [destination] on the HyperliquidSignTransaction domain, as the SDK builds it. */
private fun sendAsset(destination: String) = userSigned(
    "HyperliquidTransaction:SendAsset",
    SEND_ASSET_FIELDS,
    """"type":"sendAsset","destination":"$destination","sourceDex":"spot","destinationDex":"","token":"HYPE:0x0d01dc56dcaaca66ad901c959b4011ec",""" +
        """"amount":"1","fromSubAccount":"","nonce":1687816341423,"signatureChainId":"0x66eee","hyperliquidChain":"Mainnet"""",
)

/** A note on a domain that declares only a name, so it names no chain. */
private const val CHAINLESS_NOTE = """{"types":{"Note":[{"name":"text","type":"string"}],"EIP712Domain":[{"name":"name","type":"string"}]},""" +
    """"primaryType":"Note","domain":{"name":"Lensly"},"message":{"text":"hi"}}"""

private const val USDC_MAINNET = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"

/** An EIP-2612 Permit of USD Coin on the domain of chain 1, which a request for Arbitrum asks to sign. The token is not in the test registry. */
private val PERMIT_ON_MAINNET = """{"types":{"EIP712Domain":[$DOMAIN_TYPES],"Permit":[{"name":"owner","type":"address"},""" +
    """{"name":"spender","type":"address"},{"name":"value","type":"uint256"},{"name":"nonce","type":"uint256"},""" +
    """{"name":"deadline","type":"uint256"}]},"primaryType":"Permit","domain":{"name":"USD Coin","version":"2","chainId":1,""" +
    """"verifyingContract":"$USDC_MAINNET"},"message":{"owner":"$SENDER","spender":"$AGENT","value":"1000000","nonce":"0",""" +
    """"deadline":"1800000000"}}"""

/** Long text of a nested message, long enough that a short display would cut it. */
private val MEMO = (1..60).joinToString(" ") { "memo$it" }
private val NOTE = (1..40).joinToString(" ") { "note$it" }
private val TERMS = (1..30).joinToString(" ") { "terms$it" }
private val REFERENCE = "0x" + "ab".repeat(32)

/** A message with a string, a list of two structs and a struct, one level deeper than its type names. */
private val NESTED_BATCH = """{"types":{"Batch":[{"name":"memo","type":"string"},{"name":"legs","type":"Leg[]"},""" +
    """{"name":"terms","type":"Terms"}],"Leg":[{"name":"asset","type":"address"},{"name":"note","type":"string"}],""" +
    """"Terms":[{"name":"reference","type":"bytes32"},{"name":"text","type":"string"}],"EIP712Domain":[$DOMAIN_TYPES]},""" +
    """"primaryType":"Batch","domain":{"name":"Lensly Batch","version":"1","chainId":$ARBITRUM,"verifyingContract":"$ZERO"},""" +
    """"message":{"memo":"$MEMO","legs":[{"asset":"$SENDER","note":"$NOTE"},{"asset":"$AGENT","note":"short"}],""" +
    """"terms":{"reference":"$REFERENCE","text":"$TERMS"}}}"""

/** The note of a row whose signed text holds a character outside basic Latin. */
private const val BASIC_LATIN_NOTE = "Has letters or marks outside basic Latin. Other text can look the same."

private val REGISTRY = Registry(
    networks = listOf(
        NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
        NetworkEntry(BNB, "BNB Smart Chain", "BNB", 18, FeeModel.L1, "BscScan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
        NetworkEntry(ARBITRUM, "Arbitrum One", "ETH", 18, FeeModel.L1, "Arbiscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
    ),
    tokens = emptyList(),
)

private val REVIEWS = EvmReviewBuilder(REGISTRY, { _, _ -> error("a typed message or a personal message decodes no call") })

private fun reviewOf(
    signData: ByteArray,
    chainId: Long?,
    dataType: DataType = DataType.TYPED_DATA,
    builder: EvmReviewBuilder = REVIEWS,
): EvmReviewResult =
    builder.review(
        EvmRequestParser.parsedOf(
            EthSignRequest(
                requestId = ByteArray(16) { (it + 1).toByte() },
                signData = signData,
                dataType = dataType,
                chainId = chainId,
                derivationPath = emptyList(),
                sourceFingerprint = null,
                address = null,
                origin = null,
            ),
        ),
        SENDER,
    )

private fun reviewOfJson(json: String, chainId: Long?): EvmReviewResult = reviewOf(json.toByteArray(Charsets.UTF_8), chainId)

private fun reviewed(json: String, chainId: Long?): Review = assertIs<EvmReviewResult.Ok>(reviewOfJson(json, chainId)).review

private fun refusedReason(json: String, chainId: Long?): String = assertIs<EvmReviewResult.Refused>(reviewOfJson(json, chainId)).reason

private fun rowsOf(review: Review): List<ReviewRow> = review.facts + review.sections.flatMap { it.rows }

/** The CAUTION warnings of [review] that a tick acknowledges. */
private fun cautionsOf(review: Review): List<Warning> = review.warnings.filter { it.level == Danger.CAUTION && it.acknowledge != null }

/** The DANGER warnings of [review] that a tick acknowledges. */
private fun dangersOf(review: Review): List<Warning> = review.warnings.filter { it.level == Danger.DANGER && it.acknowledge != null }

/**
 * The CAUTION that a request on a chain outside Lensly's registry gets. The Hyperliquid chains are outside it, so the reviews of a request
 * on one of them show it beside the CAUTIONs of the signature.
 */
private const val UNKNOWN_NETWORK_CAUTION = "This network is not in Lensly's registry, so Lensly cannot check its coin or decimals."

/** The texts of the CAUTIONs that a tick acknowledges, without the registry's CAUTION for a chain outside the registry. */
private fun cautionTexts(review: Review): List<String> = cautionsOf(review).map { it.message }.filterNot { it == UNKNOWN_NETWORK_CAUTION }

/** The CAUTION of a signature valid on [chain], under a request that names [requested] (a chain ID, or no chain ID). */
private fun chainCaution(chain: String, name: String, requested: String): String =
    "The signature is valid on chain ID $chain ($name), and the request names $requested. Check that chain before you sign."

/**
 * Asserts that a row shows [expected] whole, in quotes when it is a string, and that no row abbreviates a value with an ellipsis.
 */
private fun assertShownWhole(review: Review, expected: String) {
    val texts = rowsOf(review).map { it.value.text() }
    assertTrue(expected in texts || "\"$expected\"" in texts, "no row shows the full text")
    assertFalse(texts.any { "…" in it || "..." in it }, "a row is abbreviated with an ellipsis")
}

private fun assertNoStoppingWarning(review: Review) {
    assertTrue(review.warnings.none { it.stopsSigning }, "the review has a warning that stops signing: ${review.warnings}")
}

/** The note row named [label], which must show [text]. */
private fun noteOf(review: Review, label: String, text: String): ReviewRow {
    val row = assertNotNull(rowsOf(review).singleOrNull { it.label == label }, "no note row named $label")
    assertEquals(text, row.value.text(), "the note row $label shows other text")
    return row
}

class OffChainSignatureReviewTest {

    @Test
    fun hyperliquidL1ActionReviewsOnItsOwnDomainWithTheWholeConnectionId() {
        val review = reviewed(l1Agent("a", DUMMY_CONNECTION_ID), ARBITRUM)

        assertEquals("Agent", review.title)
        noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
        noteOf(review, HASHED_LABEL, HASHED_NOTE)
        assertShownWhole(review, DUMMY_CONNECTION_ID)
        assertTrue(rowsOf(review).any { it.value.text() == "1337 (Unknown Network)" })
        // The chain and the product each get a CAUTION with its tick. Neither stops the signature.
        assertEquals(
            listOf(chainCaution("1337", "Unknown Network", "chain ID $ARBITRUM"), HL_CAUTION),
            cautionTexts(review),
        )
        assertNoStoppingWarning(review)
    }

    @Test
    fun theHyperliquidNetworkIsNamedFromSourceAndFromHyperliquidChain() {
        val mainnet = reviewed(l1Agent("a", DUMMY_CONNECTION_ID), ARBITRUM)
        val mainnetRow = assertNotNull(rowsOf(mainnet).singleOrNull { it.label == "Network" })
        assertEquals("Hyperliquid Mainnet", mainnetRow.value.text())
        assertTrue(mainnetRow.notes.isNotEmpty(), "the mainnet row says it holds real funds")
        assertEquals("Hyperliquid Testnet", rowsOf(reviewed(l1Agent("b", DUMMY_CONNECTION_ID), ARBITRUM)).single { it.label == "Network" }.value.text())
        // A user-signed action names its network in hyperliquidChain.
        assertEquals("Hyperliquid Testnet", rowsOf(reviewed(USD_SEND, ARBITRUM)).single { it.label == "Network" }.value.text())
        assertEquals("Hyperliquid Mainnet", rowsOf(reviewed(spotSend(AGENT), ARBITRUM)).single { it.label == "Network" }.value.text())
        // A source the SDK does not write names no network.
        assertTrue(rowsOf(reviewed(l1Agent("c", DUMMY_CONNECTION_ID), ARBITRUM)).none { it.label == "Network" })
    }

    @Test
    fun aSendMultiSigMessageShowsTheHashedActionNoteAndAUsdSendDoesNot() {
        val multiSig = userSigned(
            "HyperliquidTransaction:SendMultiSig",
            """{"name":"hyperliquidChain","type":"string"},{"name":"multiSigActionHash","type":"bytes32"},{"name":"nonce","type":"uint64"}""",
            """"hyperliquidChain":"Mainnet","multiSigActionHash":"$DUMMY_CONNECTION_ID","nonce":1687816341423,""" +
                """"type":"sendMultiSig","signatureChainId":"0x66eee"""",
        )
        val review = reviewed(multiSig, ARBITRUM)

        noteOf(review, HASHED_LABEL, HASHED_NOTE)
        assertShownWhole(review, DUMMY_CONNECTION_ID)
        assertTrue(rowsOf(reviewed(USD_SEND, ARBITRUM)).none { it.label == HASHED_LABEL })
    }

    @Test
    fun hyperliquidConvertToMultiSigUserIsADangerWithATick() {
        val convert = userSigned(
            "HyperliquidTransaction:ConvertToMultiSigUser",
            """{"name":"hyperliquidChain","type":"string"},{"name":"signers","type":"string"},{"name":"nonce","type":"uint64"}""",
            """"hyperliquidChain":"Mainnet","signers":"{\"authorizedUsers\":[\"$AGENT\"],\"threshold\":1}","nonce":1687816341423,""" +
                """"type":"convertToMultiSigUser","signatureChainId":"0x66eee"""",
        )
        val review = reviewed(convert, ARBITRUM)

        assertEquals(listOf(MULTI_SIG_TEXT), dangersOf(review).map { it.message })
        assertEquals(listOf("I understand this hands control of this account to other keys."), dangersOf(review).map { it.acknowledge })
        assertNoStoppingWarning(review)
    }

    @Test
    fun hyperliquidApproveBuilderFeeIsADangerWithATickAndShowsTheBuilderAsAnAddress() {
        val approve = userSigned(
            "HyperliquidTransaction:ApproveBuilderFee",
            """{"name":"hyperliquidChain","type":"string"},{"name":"maxFeeRate","type":"string"},{"name":"builder","type":"string"},""" +
                """{"name":"nonce","type":"uint64"}""",
            """"hyperliquidChain":"Mainnet","maxFeeRate":"0.1%","builder":"$AGENT","nonce":1687816341423,""" +
                """"type":"approveBuilderFee","signatureChainId":"0x66eee"""",
        )
        val review = reviewed(approve, ARBITRUM)

        assertEquals(listOf(BUILDER_FEE_TEXT), dangersOf(review).map { it.message })
        assertEquals(listOf("I understand this lets another party take a fee on my orders."), dangersOf(review).map { it.acknowledge })
        assertNoStoppingWarning(review)
        val message = review.sections.single { it.heading == "Message" }.rows.associateBy { it.label }
        assertEquals("\"0.1%\"", message.getValue("maxFeeRate (string)").value.text())
        assertEquals(DisplayValue.Address(ChainId("eip155:421614"), AGENT), message.getValue("builder (string)").value)
    }

    @Test
    fun hyperliquidTokenDelegateIsADangerWithATickAndShowsTheValidatorAmountAndDirection() {
        val delegate = userSigned(
            "HyperliquidTransaction:TokenDelegate",
            """{"name":"hyperliquidChain","type":"string"},{"name":"validator","type":"address"},{"name":"wei","type":"uint64"},""" +
                """{"name":"isUndelegate","type":"bool"},{"name":"nonce","type":"uint64"}""",
            """"hyperliquidChain":"Mainnet","validator":"$AGENT","wei":100000000,"isUndelegate":true,"nonce":1687816341423,""" +
                """"type":"tokenDelegate","signatureChainId":"0x66eee"""",
        )
        val review = reviewed(delegate, ARBITRUM)

        assertEquals(listOf(TOKEN_DELEGATE_TEXT), dangersOf(review).map { it.message })
        assertEquals(listOf("I understand this moves HYPE to or from a validator."), dangersOf(review).map { it.acknowledge })
        assertNoStoppingWarning(review)
        val message = review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() }
        assertEquals(AGENT_CHECKSUM, message["validator (address)"])
        assertEquals("100000000", message["wei (uint64)"])
        assertEquals("true", message["isUndelegate (bool)"])
    }

    @Test
    fun aSendAssetFromASubAccountShowsItAsAnAddressRowWithACautionAndAPlainSendAssetDoesNot() {
        val plain = reviewed(sendAsset(AGENT), ARBITRUM)
        val plainRow = plain.sections.single { it.heading == "Message" }.rows.single { it.label == "fromSubAccount (string)" }
        assertEquals("(empty)", plainRow.value.text())
        assertTrue(cautionsOf(plain).none { it.message == SUB_ACCOUNT_TEXT })

        val review = reviewed(sendAsset(AGENT).replace(""""fromSubAccount":""""", """"fromSubAccount":"$AGENT""""), ARBITRUM)
        val row = review.sections.single { it.heading == "Message" }.rows.single { it.label == "fromSubAccount (string)" }
        assertEquals(DisplayValue.Address(ChainId("eip155:421614"), AGENT), row.value)
        assertEquals(listOf(SUB_ACCOUNT_TEXT), cautionsOf(review).map { it.message }.filter { it == SUB_ACCOUNT_TEXT })
        assertTrue(cautionsOf(review).any { it.acknowledge == "I understand this sends from a sub-account." })
        assertNoStoppingWarning(review)
    }

    @Test
    fun aHyperliquidDestinationThatIsAnAddressIsShownInItsSignedCase() {
        val withdraw = userSigned(
            "HyperliquidTransaction:Withdraw",
            TRANSFER_FIELDS,
            """"type":"withdraw3","destination":"$AGENT","amount":"1","time":1687816341423,"signatureChainId":"0x66eee",""" +
                """"hyperliquidChain":"Mainnet"""",
        )
        val row = reviewed(withdraw, ARBITRUM).sections.single { it.heading == "Message" }.rows.single { it.label == "destination (string)" }

        assertEquals(DisplayValue.Address(ChainId("eip155:421614"), AGENT), row.value)
        // Other string members stay quoted text, and a destination that is not an address stays quoted text.
        val notAddress = withdraw.replace(AGENT, "not an address")
        val other = reviewed(notAddress, ARBITRUM).sections.single { it.heading == "Message" }.rows.associateBy { it.label }
        assertEquals(DisplayValue.Text("\"not an address\""), other.getValue("destination (string)").value)
        assertEquals(DisplayValue.Text("\"1\""), other.getValue("amount (string)").value)
    }

    /** (d) Two address-like strings that differ only in case show different text, and each shows its signed characters in groups of four. */
    @Test
    fun addressLikeStringsDifferingOnlyInCaseShowDifferentlyInTheirSignedCase() {
        val lower = AGENT
        val upper = "0x" + AGENT.removePrefix("0x").uppercase()
        val rows = listOf(lower, upper).map { signed ->
            val json = userSigned(
                "HyperliquidTransaction:Withdraw",
                TRANSFER_FIELDS,
                """"type":"withdraw3","destination":"$signed","amount":"1","time":1687816341423,"signatureChainId":"0x66eee",""" +
                    """"hyperliquidChain":"Mainnet"""",
            )
            reviewed(json, ARBITRUM).sections.single { it.heading == "Message" }.rows.single { it.label == "destination (string)" }
        }

        assertNotEquals(rows[0].value.text(), rows[1].value.text())
        assertEquals(AddressGroups.group(lower), AddressGroups.group(rows[0].value.text()))
        assertEquals(AddressGroups.group(upper), AddressGroups.group(rows[1].value.text()))
    }

    /** (e) A 0x string that is not 0x and 40 hex digits stays a quoted text row, whatever member it is. */
    @Test
    fun aZeroXStringThatIsNotAnAddressStaysAQuotedTextRow() {
        val shortHex = "0x" + "ab".repeat(19)
        val json = userSigned(
            "HyperliquidTransaction:Withdraw",
            TRANSFER_FIELDS,
            """"type":"withdraw3","destination":"$shortHex","amount":"1","time":1687816341423,"signatureChainId":"0x66eee",""" +
                """"hyperliquidChain":"Mainnet"""",
        )
        val row = reviewed(json, ARBITRUM).sections.single { it.heading == "Message" }.rows.single { it.label == "destination (string)" }

        assertEquals(DisplayValue.Text("\"$shortHex\""), row.value)
        assertEquals(emptyList(), row.notes)
    }

    @Test
    fun hyperliquidL1ActionOfTheProductionOrderShowsItsWholeConnectionIdOnTestnetToo() {
        assertShownWhole(reviewed(l1Agent("a", PRODUCTION_CONNECTION_ID), ARBITRUM), PRODUCTION_CONNECTION_ID)
        assertShownWhole(reviewed(l1Agent("b", DUMMY_CONNECTION_ID), ARBITRUM), DUMMY_CONNECTION_ID)
    }

    @Test
    fun hyperliquidUserSignedUsdSendReviewsEveryFieldAndShowsItsUnsignedMembersAsNotSigned() {
        val review = reviewed(USD_SEND, ARBITRUM)

        assertEquals("HyperliquidTransaction:UsdSend", review.title)
        noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
        val message = review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() }
        assertEquals(AGENT, message["destination (string)"])
        assertEquals("\"1\"", message["amount (string)"])
        assertEquals("1687816341423", message["time (uint64)"])
        assertEquals(
            listOf("Unsigned: type" to "usdSend", "Unsigned: signatureChainId" to "0x66eee"),
            review.sections.single { it.heading == "Not Signed" }.rows.map { it.label to it.value.text() },
        )
        assertEquals(
            listOf(chainCaution("421614", "Unknown Network", "chain ID $ARBITRUM"), HL_CAUTION),
            cautionTexts(review),
        )
        assertTrue(dangersOf(review).isEmpty(), "a usdSend is not a DANGER")
        assertNoStoppingWarning(review)
    }

    @Test
    fun hyperliquidWithdrawAndApproveAgentReviewWithTheirUnsignedMembersShownAndADangerTick() {
        val withdraw = userSigned(
            "HyperliquidTransaction:Withdraw",
            TRANSFER_FIELDS,
            """"type":"withdraw3","destination":"$AGENT","amount":"1","time":1687816341423,"signatureChainId":"0x66eee",""" +
                """"hyperliquidChain":"Testnet"""",
        )
        val withdrawReview = reviewed(withdraw, ARBITRUM)
        assertNoStoppingWarning(withdrawReview)
        assertEquals(listOf(WITHDRAW_TEXT), dangersOf(withdrawReview).map { it.message })
        assertEquals(listOf("I understand this withdraws funds from this account."), dangersOf(withdrawReview).map { it.acknowledge })

        val approve = userSigned(
            "HyperliquidTransaction:ApproveAgent",
            """{"name":"hyperliquidChain","type":"string"},{"name":"agentAddress","type":"address"},""" +
                """{"name":"agentName","type":"string"},{"name":"nonce","type":"uint64"}""",
            """"type":"approveAgent","agentAddress":"$AGENT","agentName":"example","nonce":1700000000000,""" +
                """"signatureChainId":"0x66eee","hyperliquidChain":"Mainnet"""",
        )
        val review = reviewed(approve, ARBITRUM)

        assertEquals("HyperliquidTransaction:ApproveAgent", review.title)
        // An address field is shown in its checksum case, and each field's label names its type.
        val message = review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() }
        assertEquals(AGENT_CHECKSUM, message["agentAddress (address)"])
        assertEquals("\"example\"", message["agentName (string)"])
        assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message })
        assertEquals(listOf("I understand this lets another key act for this account."), dangersOf(review).map { it.acknowledge })
        assertNoStoppingWarning(review)
    }

    @Test
    fun asterDexApprovalOnBnbShowsTheWholeMessageText() {
        val review = reviewed(asterMessage(56, ASTER_APPROVE_MESSAGE), BNB)

        assertEquals("Message", review.title)
        noteOf(review, ASTER_LABEL, ASTER_NOTE)
        assertShownWhole(review, ASTER_APPROVE_MESSAGE)
        // The request names the domain's chain, so the only CAUTION is the product's.
        assertEquals(listOf(ASTER_CAUTION), cautionTexts(review))
        assertNoStoppingWarning(review)
    }

    @Test
    fun anAsterDexAgentApprovalIsADangerWithATick() {
        val review = reviewed(asterMessage(56, ASTER_APPROVE_MESSAGE), BNB)

        assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message })
    }

    @Test
    fun anAsterDexMessageWhoseMsgIsNotTextIsAnAgentApprovalAndADanger() {
        // The msg is bytes, so the agent cannot be read from it. A msg that is not text counts as the approval, so it fails closed.
        val json = """{"types":{"EIP712Domain":[$DOMAIN_TYPES],"Message":[{"name":"msg","type":"bytes"}]},"primaryType":"Message",""" +
            """"domain":{"name":"AsterSignTransaction","version":"1","chainId":56,"verifyingContract":"$ZERO"},""" +
            """"message":{"msg":"0x${"ab".repeat(16)}"}}"""

        val review = reviewed(json, BNB)

        assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message })
    }

    @Test
    fun anAsterDexMessageWithoutAMsgIsAnAgentApprovalAndADanger() {
        // A labelled Message type that declares no msg has no agent to read, so the message counts as the approval, failing closed.
        val json = """{"types":{"EIP712Domain":[$DOMAIN_TYPES],"Message":[{"name":"note","type":"string"}]},"primaryType":"Message",""" +
            """"domain":{"name":"AsterSignTransaction","version":"1","chainId":56,"verifyingContract":"$ZERO"},""" +
            """"message":{"note":"hi"}}"""

        val review = reviewed(json, BNB)

        assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message })
    }

    @Test
    fun anAsterDexMasterAccountMsgOnChain56IsNotAnAgentApprovalAndShowsItsWholeText() {
        // The documented master-account msg, exactly, is not an approval.
        val review = reviewed(asterMessage(56, ASTER_MASTER_MESSAGE), BNB)

        assertShownWhole(review, ASTER_MASTER_MESSAGE)
        assertTrue(dangersOf(review).isEmpty(), "the documented master message is a DANGER")
        assertNoStoppingWarning(review)
    }

    @Test
    fun anAsterDexMsgThatIsNotTheDocumentedFormIsADangerAndShownWhole() {
        val spaced = ASTER_APPROVE_MESSAGE.replace("agentAddress", " agentAddress")
        val escaped = ASTER_APPROVE_MESSAGE.replace("agentAddress", "agent%41ddress")
        val reordered = "name=example&childAddress=$AGENT&nonce=1&user=$SENDER&childSignature=0xab"
        val trailing = "$ASTER_MASTER_MESSAGE "
        val escapedMaster = ASTER_MASTER_MESSAGE.replace("childAddress", "child%41ddress")
        for (msg in listOf("hello", spaced, escaped, reordered, trailing, escapedMaster, "$ASTER_MASTER_MESSAGE&agentAddress=$AGENT")) {
            val review = reviewed(asterMessage(56, msg), BNB)

            assertShownWhole(review, msg)
            assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message }, "no DANGER for: $msg")
        }
    }

    @Test
    fun asterDexMasterAccountSignatureOnItsOwnDomainShowsTheWholeMessageText() {
        val review = reviewed(asterMessage(1666, ASTER_MASTER_MESSAGE), BNB)

        assertShownWhole(review, ASTER_MASTER_MESSAGE)
        noteOf(review, ASTER_LABEL, ASTER_NOTE)
        assertTrue(rowsOf(review).any { it.value.text() == "1666 (Unknown Network)" })
        assertEquals(listOf(chainCaution("1666", "Unknown Network", "chain ID $BNB"), ASTER_CAUTION), cautionTexts(review))
        assertTrue(dangersOf(review).isEmpty(), "a sub-account signature is not an agent approval")
        assertNoStoppingWarning(review)
    }

    @Test
    fun lighterApiKeyMessageIsAPersonalMessageThatShowsEveryLineOfItsText() {
        val review = assertIs<EvmReviewResult.Ok>(reviewOf(LIGHTER_MESSAGE.toByteArray(Charsets.UTF_8), null, DataType.PERSONAL_MESSAGE)).review

        assertEquals("Sign Message", review.title)
        assertShownWhole(review, LIGHTER_MESSAGE)
        assertTrue(rowsOf(review).any { it.value is DisplayValue.Message && it.value.text() == LIGHTER_MESSAGE })
    }

    @Test
    fun aDomainOnAnotherChainIsSignableAndItsRowNamesThatChain() {
        // A Hyperliquid domain on chain 1337 under a request for Arbitrum, with another verifying contract so no label applies.
        val otherContract = l1Agent("a", DUMMY_CONNECTION_ID).replace(ZERO, "0x1111111111111111111111111111111111111111")
        val unlabelled = reviewed(otherContract, ARBITRUM)
        assertTrue(rowsOf(unlabelled).any { it.label == "Signature for Chain 1337 (Unknown Network)" })
        assertTrue(rowsOf(unlabelled).none { it.label == HYPERLIQUID_L1_LABEL })
        assertEquals(listOf(chainCaution("1337", "Unknown Network", "chain ID $ARBITRUM")), cautionTexts(unlabelled))
        assertNoStoppingWarning(unlabelled)
    }

    @Test
    fun aPermitOnAnotherChainThanTheRequestIsSignableAndShowsItsChainRowAndTheWholeMessage() {
        val review = reviewed(PERMIT_ON_MAINNET, ARBITRUM)

        assertEquals("Permit", review.title)
        val chainRow = assertNotNull(rowsOf(review).singleOrNull { it.label == "Signature for Chain 1 (Ethereum)" })
        assertEquals("The domain names chain ID 1, and the request names chain ID $ARBITRUM.", chainRow.value.text())
        assertEquals(
            mapOf(
                "owner (address)" to SENDER,
                "spender (address)" to AGENT_CHECKSUM,
                "value (uint256)" to "1000000",
                "nonce (uint256)" to "0",
                "deadline (uint256)" to "1800000000",
            ),
            review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() },
        )
        // The chain CAUTION. The token is not in the test registry, so its own CAUTION is shown as well.
        assertTrue(cautionsOf(review).any { it.message == chainCaution("1", "Ethereum", "chain ID $ARBITRUM") })
        assertNoStoppingWarning(review)
    }

    @Test
    fun typedDataWithNoRequestChainIsReadOnTheChainItsDomainNames() {
        // Rabby names no chain in a typed-data request, so the domain's chain is the chain the review reads.
        val review = reviewed(l1Agent("a", DUMMY_CONNECTION_ID), null)

        noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
        assertTrue(rowsOf(review).any { it.label == "Signature for Chain 1337 (Unknown Network)" })
        assertShownWhole(review, DUMMY_CONNECTION_ID)
        // The request names no chain, so the chain the domain names is absent from it: that is a CAUTION too.
        assertEquals(
            listOf(chainCaution("1337", "Unknown Network", "no chain ID"), HL_CAUTION),
            cautionTexts(review),
        )
        assertNoStoppingWarning(review)
    }

    @Test
    fun aLabelOnTheRequestsOwnChainIsOnlyCautionWithATick() {
        val review = reviewed(l1Agent("a", DUMMY_CONNECTION_ID), 1337L)

        noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
        assertEquals(listOf(HL_CAUTION), cautionTexts(review))
        assertEquals(listOf(HL_ACK), cautionsOf(review).filter { it.message == HL_CAUTION }.map { it.acknowledge })
        assertNoStoppingWarning(review)
    }

    @Test
    fun aPrimaryTypeOutsideTheProductsListIsNotLabelled() {
        // The same domain as the L1 action, with the primary type renamed. The product signs only Agent on this domain.
        val review = reviewed(l1Agent("a", DUMMY_CONNECTION_ID).replace("Agent", "Other"), 1337L)

        assertTrue(rowsOf(review).none { it.label == HYPERLIQUID_L1_LABEL || it.label == HASHED_LABEL })
        assertEquals(listOf(unknownTypeCaution("Hyperliquid")), otherTypeCautions(review).map { it.message })
        assertNoStoppingWarning(review)
    }

    /** #4045: a primary type outside the product's list warns on the Hyperliquid L1 domain (1337) and the AsterDex master domain (1666). */
    @Test
    fun anUnknownTypeOnTheHyperliquidL1AndAsterDexMasterDomainsIsACautionWithATick() {
        for (type in listOf("Other", "UserAssetMigrate", "Ns:Other")) {
            val hyperliquid = asterOther(type, 1337).replace("AsterSignTransaction", "Exchange")
            val aster = asterOther(type, 1666)
            for ((json, label) in listOf(hyperliquid to "Hyperliquid", aster to "AsterDex")) {
                val review = reviewed(json, 1L)

                val cautions = otherTypeCautions(review)
                assertEquals(listOf(unknownTypeCaution(label)), cautions.map { it.message }, "$label $type")
                assertNotNull(cautions.single().acknowledge)
                assertNoStoppingWarning(review)
            }
        }
    }

    private fun otherTypeCautions(review: Review) = cautionsOf(review).filter { it.code == "evm.typed.other-type" }

    private fun unknownTypeCaution(label: String) =
        "Lensly does not know this kind of $label message, so it cannot tell what it does. Check who asked for the signature before you sign."

    @Test
    fun hyperCoreSpotSendToHypeSystemAddressIsLabelledMoveToHyperEvm() {
        val review = reviewed(spotSend(HYPE_SYSTEM), ARBITRUM)

        assertEquals("Move to HyperEVM", review.title)
        noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
        // The label adds to the review: every field of the message is still shown, and the signature still carries its CAUTION.
        val message = review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() }
        assertEquals(HYPE_SYSTEM, message["destination (string)"])
        assertEquals("\"HYPE:0x0d01dc56dcaaca66ad901c959b4011ec\"", message["token (string)"])
        assertEquals("\"1\"", message["amount (string)"])
        assertTrue(HL_CAUTION in cautionTexts(review))
        assertNoStoppingWarning(review)
    }

    @Test
    fun hyperCoreSendAssetToATokenSystemAddressIsLabelledMoveToHyperEvm() {
        val review = reviewed(sendAsset(TOKEN_SYSTEM), ARBITRUM)

        assertEquals("Move to HyperEVM", review.title)
        val message = review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() }
        assertEquals(TOKEN_SYSTEM, message["destination (string)"])
        assertEquals("\"spot\"", message["sourceDex (string)"])
        assertTrue(HL_CAUTION in cautionTexts(review))
        assertNoStoppingWarning(review)
    }

    @Test
    fun aNearMissAddressOrAnotherHyperliquidActionIsNotLabelledAsAMoveToHyperEvm() {
        assertEquals("HyperliquidTransaction:SendAsset", reviewed(sendAsset(HYPE_NEAR_MISS), ARBITRUM).title)
        assertEquals("HyperliquidTransaction:SpotSend", reviewed(spotSend(TOKEN_NEAR_MISS), ARBITRUM).title)
        // A usdSend to a system address is not a move from HyperCore to HyperEVM.
        assertEquals("HyperliquidTransaction:UsdSend", reviewed(USD_SEND.replace(AGENT, HYPE_SYSTEM), ARBITRUM).title)
    }

    @Test
    fun aDomainThatNamesNoChainIsSignableUnderAnyRequestAndSaysSo() {
        for (chain in listOf(ARBITRUM, null)) {
            val review = reviewed(CHAINLESS_NOTE, chain)
            assertTrue(rowsOf(review).any { it.label == "Signature for Any Chain" })
            assertEquals(listOf(ANY_CHAIN_NOTE), cautionTexts(review))
            assertNoStoppingWarning(review)
        }
    }

    @Test
    fun aWithdrawPrimaryTypeIsDangerWithATickEvenOnAnUnlabelledDomain() {
        val json = """{"types":{"Withdraw":[{"name":"amount","type":"uint256"}],"EIP712Domain":[$DOMAIN_TYPES]},"primaryType":"Withdraw",""" +
            """"domain":{"name":"Lensly","version":"1","chainId":$ARBITRUM,"verifyingContract":"$ZERO"},"message":{"amount":"1"}}"""

        val review = reviewed(json, ARBITRUM)

        assertEquals(listOf(WITHDRAW_TEXT), dangersOf(review).map { it.message })
        assertNoStoppingWarning(review)
    }

    @Test
    fun aDeclaredSaltIsShownButTheLabelNeedsExactlyTheFourSdkMembers() {
        val salt = "0x" + "11".repeat(32)
        val json = """{"types":{"Agent":[{"name":"source","type":"string"},{"name":"connectionId","type":"bytes32"}],""" +
            """"EIP712Domain":[$DOMAIN_TYPES,{"name":"salt","type":"bytes32"}]},"primaryType":"Agent",""" +
            """"domain":{"chainId":1337,"name":"Exchange","verifyingContract":"$ZERO","version":"1","salt":"$salt"},""" +
            """"message":{"source":"a","connectionId":"$DUMMY_CONNECTION_ID"}}"""

        val review = reviewed(json, 1337L)

        assertTrue(rowsOf(review).any { it.label == "Salt" && it.value.text() == salt }, "the declared salt is shown")
        assertTrue(rowsOf(review).none { it.label == HYPERLIQUID_L1_LABEL || it.label == HASHED_LABEL }, "a domain with a salt has no label")
        assertTrue(cautionTexts(review).isEmpty())
    }

    @Test
    fun aDomainWithAnotherVersionIsNotLabelled() {
        val review = reviewed(l1Agent("a", DUMMY_CONNECTION_ID).replace("\"version\":\"1\"", "\"version\":\"2\""), 1337L)

        assertTrue(rowsOf(review).none { it.label == HYPERLIQUID_L1_LABEL || it.label == HASHED_LABEL })
        assertTrue(cautionTexts(review).isEmpty())
    }

    @Test
    fun aSaltTheDomainTypeDoesNotDeclareIsRefused() {
        val json = l1Agent("a", DUMMY_CONNECTION_ID)
            .replace("\"domain\":{\"chainId\":1337,", "\"domain\":{\"chainId\":1337,\"salt\":\"0x${"11".repeat(32)}\",")

        assertEquals("This typed data does not match the types it declares.", refusedReason(json, 1337L))
    }

    @Test
    fun hyperliquidUserSignedActionsAreLabelledOnArbitrumOneAndArbitrumSepoliaButOnNoOtherChain() {
        for (chainId in listOf(42161L, 421614L)) {
            val usdSend = USD_SEND.replace("\"chainId\":421614", "\"chainId\":$chainId")
            val review = reviewed(usdSend, ARBITRUM)
            assertEquals("Hyperliquid Testnet", rowsOf(review).single { it.label == "Network" }.value.text(), "chain $chainId")
            assertTrue(HL_CAUTION in cautionTexts(review), "chain $chainId has the Hyperliquid caution")
            noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
            val destination = review.sections.single { it.heading == "Message" }.rows.single { it.label == "destination (string)" }
            assertEquals(DisplayValue.Address(ChainId("eip155:$chainId"), AGENT), destination.value, "chain $chainId")

            val mainnet = reviewed(spotSend(AGENT).replace("\"chainId\":421614", "\"chainId\":$chainId"), ARBITRUM)
            assertEquals("Hyperliquid Mainnet", rowsOf(mainnet).single { it.label == "Network" }.value.text(), "chain $chainId")

            val systemSend = reviewed(spotSend(HYPE_SYSTEM).replace("\"chainId\":421614", "\"chainId\":$chainId"), ARBITRUM)
            assertEquals("Move to HyperEVM", systemSend.title, "chain $chainId")

            val multiSig = userSigned(
                "HyperliquidTransaction:SendMultiSig",
                """{"name":"hyperliquidChain","type":"string"},{"name":"multiSigActionHash","type":"bytes32"},{"name":"nonce","type":"uint64"}""",
                """"hyperliquidChain":"Mainnet","multiSigActionHash":"$DUMMY_CONNECTION_ID","nonce":1687816341423,""" +
                    """"type":"sendMultiSig","signatureChainId":"0x${chainId.toString(16)}"""",
                chainId = chainId,
            )
            noteOf(reviewed(multiSig, ARBITRUM), HASHED_LABEL, HASHED_NOTE)
        }
        // The L1 domain stays on chain 1337.
        noteOf(reviewed(l1Agent("a", DUMMY_CONNECTION_ID), ARBITRUM), HYPERLIQUID_L1_LABEL, HL_NOTE)
        // A domain that claims Hyperliquid on any other chain is not the trusted domain: it is refused, not labelled.
        for (chainId in listOf(1L, 1337L, 421615L)) {
            val other = USD_SEND.replace("\"chainId\":421614", "\"chainId\":$chainId")
            assertEquals("This typed data does not match the types it declares.", refusedReason(other, ARBITRUM), "chain $chainId")
        }
    }

    @Test
    fun aTypeNameWithAColonIsRefusedOnADomainThatHasNoLabel() {
        // The usdSend action on a domain no label names. Only a labelled off-chain domain may name its types with a colon.
        val unlabelled = USD_SEND.replace("HyperliquidSignTransaction", "Other Signer")

        assertEquals("This typed data does not match the types it declares.", refusedReason(unlabelled, ARBITRUM))
    }

    /** A domain chain ID Lensly cannot read is refused with the chain-ID message, which says what is wrong with it. */
    @Test
    fun aDomainChainIdLenslyCannotReadShowsTheChainIdMessage() {
        val unreadable = USD_SEND.replace("\"chainId\":421614", "\"chainId\":0")

        assertEquals("The domain chain ID is outside the range Lensly reads", refusedReason(unreadable, ARBITRUM))
    }

    @Test
    fun aNestedMessageShowsEveryFieldWholeAndInItsOrder() {
        val review = reviewed(NESTED_BATCH, ARBITRUM)

        val rows = review.sections.single { it.heading == "Message" }.rows
        val leaves = rows.mapNotNull { row -> row.value?.let { row.label to it.text() } }
        assertEquals(
            listOf(
                "memo (string)" to "\"$MEMO\"",
                "asset (address)" to SENDER,
                "note (string)" to "\"$NOTE\"",
                "asset (address)" to AGENT_CHECKSUM,
                "note (string)" to "\"short\"",
                "reference (bytes32)" to REFERENCE,
                "text (string)" to "\"$TERMS\"",
            ),
            leaves,
        )
        assertShownWhole(review, NOTE)
        assertTrue(cautionTexts(review).isEmpty(), "the domain names the request's chain, so there is nothing to caution")
        assertNoStoppingWarning(review)
    }

    @Test
    fun anUndeclaredScalarMemberIsShownAsNotSignedOnAnyDomainButANestedOneIsStillRefused() {
        // The L1 domain names no member beyond its type. A scalar the message adds is shown under Not Signed, as on any domain.
        val extraOnL1 = l1Agent("a", DUMMY_CONNECTION_ID, extra = ""","type":"dummy"""")
        val notSignedOnL1 = reviewed(extraOnL1, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows
        assertEquals(listOf("Unsigned: type" to "dummy"), notSignedOnL1.map { it.label to it.value.text() })
        // The same on a domain the registry does not label.
        val unlabelled = asterMessage(1, ASTER_APPROVE_MESSAGE).replace("AsterSignTransaction", "USD Coin")
            .replace("\"message\":{\"msg\"", "\"message\":{\"memo\":\"hi\",\"msg\"")
        val notSignedOnPermit = reviewed(unlabelled, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows
        assertEquals(listOf("Unsigned: memo" to "hi"), notSignedOnPermit.map { it.label to it.value.text() })
        // A nested object the message adds is still refused.
        val nested = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":{\"a\":\"b\"}")
        assertEquals("This typed data does not match the types it declares.", refusedReason(nested, ARBITRUM))
    }

    @Test
    fun aNotSignedValueOrNameWithABidiOverrideIsShownInHexNotAsText() {
        // U+202E, the right-to-left override, reorders the text on screen. Its UTF-8 bytes are e2 80 ae.
        val json = USD_SEND.replace(
            "\"hyperliquidChain\":\"Testnet\"",
            "\"hyperliquidChain\":\"Testnet\",\"memo\":\"‮evil\",\"‮key\":\"x\"",
        )

        val notSigned = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.map { it.label to it.value.text() }

        assertEquals(
            listOf(
                "Unsigned: type" to "usdSend",
                "Unsigned: signatureChainId" to "0x66eee",
                "Unsigned: memo" to "0xe280ae6576696c (not printable)",
                "Unsigned: 0xe280ae6b6579 (not printable)" to "x",
            ),
            notSigned,
        )
    }

    @Test
    fun aTextWithACharacterThatDrawsNothingIsShownAsHex() {
        for (codePoint in listOf(0x00A0, 0x3164, 0xFE0F)) {
            val character = String(Character.toChars(codePoint))
            val hex = "0x" + character.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
            val name = "U+" + codePoint.toString(16)
            // An unsigned (Not Signed) member: its value shows as hex with the note, as other non-printable text does.
            val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":\"hi$character\"")
            val notSigned = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.associate { it.label to it.value.text() }
            assertEquals("0x6869" + hex.removePrefix("0x") + " (not printable)", notSigned["Unsigned: memo"], name)

            // A personal message: its bytes, not its text.
            val message = "Sign in$character".toByteArray(Charsets.UTF_8)
            val review = assertIs<EvmReviewResult.Ok>(reviewOf(message, null, DataType.PERSONAL_MESSAGE)).review
            val row = review.sections.flatMap { it.rows }.single { it.field == FieldPath("evm.message") && it.label.startsWith("Message (") }
            assertEquals("Message (Hex)", row.label, name)
            assertTrue(assertIs<DisplayValue.Bytes>(row.value, name).bytes.contentEquals(message), name)
        }
    }

    @Test
    fun aMessageOutsideBasicLatinHasTheNote() {
        fun messageRow(text: String): ReviewRow {
            val review = assertIs<EvmReviewResult.Ok>(reviewOf(text.toByteArray(Charsets.UTF_8), null, DataType.PERSONAL_MESSAGE)).review
            return review.sections.flatMap { it.rows }.single { it.field == FieldPath("evm.message") && it.label.startsWith("Message (") }
        }
        val cyrillic = messageRow("Sign in to Ex\u0430mple") // the Cyrillic a, U+0430
        val latin = messageRow("Sign in to Example")

        assertEquals("Message (Text)", cyrillic.label)
        assertEquals("Sign in to Ex\u0430mple", cyrillic.value.text())
        assertEquals(listOf(BASIC_LATIN_NOTE), cyrillic.notes)
        assertEquals("Message (Text)", latin.label)
        assertEquals(emptyList(), latin.notes)
    }

    /** A Not Signed value shown as text with a character outside basic Latin carries the basic Latin note after the Not Signed note (#2396). */
    @Test
    fun aNotSignedValueOutsideBasicLatinHasTheBasicLatinNote() {
        // "0x01 (not printable)" with the Cyrillic small a (U+0430) in place of the Latin a: it reads like a one-byte value shown as hex.
        val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":\"0x01 (not print\u0430ble)\"")

        val memo = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.single { it.label == "Unsigned: memo" }

        assertEquals("0x01 (not print\u0430ble)", memo.value.text())
        assertEquals(2, memo.notes.size)
        assertEquals(BASIC_LATIN_NOTE, memo.notes.last())
    }

    /** A Not Signed member whose name has a character outside basic Latin carries the note too: the name is shown in the row's label. */
    @Test
    fun aNotSignedNameOutsideBasicLatinHasTheBasicLatinNote() {
        val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"m\u0435mo\":\"hi\"")

        val row = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.single { it.label == "Unsigned: m\u0435mo" }

        assertTrue(BASIC_LATIN_NOTE in row.notes)
    }

    /** A Not Signed name or value with a line or paragraph separator is shown as text with an escape and carries the note, as a signed row would. */
    @Test
    fun aNotSignedSeparatorShownAsAnEscapeHasTheBasicLatinNote() {
        val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":\"a\\u2028b\",\"n\\u2029\":\"hi\"")

        val rows = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows
        val memo = rows.single { it.label == "Unsigned: memo" }
        val name = rows.single { it.label == "Unsigned: n\\u2029" }

        assertEquals("a\\u2028b", memo.value.text())
        assertEquals(BASIC_LATIN_NOTE, memo.notes.last())
        assertEquals(BASIC_LATIN_NOTE, name.notes.last())
    }

    /** Basic Latin only, or a name or value shown as hex (not printable, or shown as bytes): the Not Signed row has no basic Latin note. */
    @Test
    fun aNotSignedRowInBasicLatinOrHexHasNoBasicLatinNote() {
        val json = USD_SEND.replace(
            "\"hyperliquidChain\":\"Testnet\"",
            "\"hyperliquidChain\":\"Testnet\",\"memo\":\"0x01 (not printable) \",\"hidden\":\"\u202eevil\",\"\u202ekey\":\"x\"," +
                "\"caf\u00e9 (shown as bytes)\":\"caf\u00e9 (not printable)\"",
        )

        val rows = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows

        assertEquals(6, rows.size)
        rows.forEach { assertFalse(BASIC_LATIN_NOTE in it.notes, it.label) }
        assertTrue(rows.single { it.label == "Unsigned: hidden" }.value.text().endsWith(" (not printable)"))
        assertTrue(rows.any { it.label.startsWith("Unsigned: 0x") && it.label.endsWith(" (not printable)") })
        val bytes = rows.single { it.label.endsWith(" (shown as bytes)") }
        assertTrue(bytes.value.text().endsWith(" (shown as bytes)"))
    }

    @Test
    fun aNotSignedLineBreakCannotStartARow() {
        // A line break in an unsigned value is shown as an escape, so it cannot start a row.
        val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":\"1\\n\\tToken: fake\"")

        val notSigned = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.map { it.label to it.value.text() }

        assertEquals(
            listOf(
                "Unsigned: type" to "usdSend",
                "Unsigned: signatureChainId" to "0x66eee",
                "Unsigned: memo" to "1\\n\\tToken: fake",
            ),
            notSigned,
        )
    }

    @Test
    fun twoUnsignedTextsThatSharedACutFormShowDifferently() {
        // A is printable text that reads like the hex of B. B is 255 "a" and a right-to-left override, so it is shown in hex. Their first
        // 512 shown bytes are the same: the review shows each whole, so the two rows differ.
        val printable = "0x" + "61".repeat(255) + "z".repeat(22)
        val notPrintable = "a".repeat(255) + "\u202E"
        val json = USD_SEND.replace(
            "\"hyperliquidChain\":\"Testnet\"",
            "\"hyperliquidChain\":\"Testnet\",\"memoA\":\"$printable\",\"memoB\":\"$notPrintable\"",
        )

        val rows = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.associate { it.label to it.value.text() }

        assertNotEquals(rows["Unsigned: memoA"], rows["Unsigned: memoB"])
        assertEquals(printable, rows["Unsigned: memoA"])
        assertEquals("0x" + "61".repeat(255) + "e280ae (not printable)", rows["Unsigned: memoB"])
    }

    @Test
    fun aLongUnsignedTextIsShownWhole() {
        val text = "Token: " + "v".repeat(593)
        assertEquals(600, text.toByteArray(Charsets.UTF_8).size)
        val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":\"$text\"")

        val row = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.single { it.label == "Unsigned: memo" }

        assertEquals(text, row.value.text())
        assertFalse("more bytes" in row.value.text())
    }

    @Test
    fun aLongUnsignedNameIsShownWhole() {
        val name = "n".repeat(200)
        val json = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"$name\":\"x\"")

        val notSigned = reviewed(json, ARBITRUM).sections.single { it.heading == "Not Signed" }.rows.map { it.label to it.value.text() }

        assertEquals("Unsigned: $name" to "x", notSigned.last())
    }

    @Test
    fun theLongestUnsignedTextBuildsAReviewWithTheMessageFirst() {
        // A request carries at most ParserLimits.MAX_SIGN_DATA_BYTES of sign data. Nearly all of this one is one unsigned text.
        val bare = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Testnet\",\"memo\":\"\"")
        val text = "m".repeat(ParserLimits.MAX_SIGN_DATA_BYTES - bare.toByteArray(Charsets.UTF_8).size)
        val json = bare.replace("\"memo\":\"\"", "\"memo\":\"$text\"")
        assertEquals(ParserLimits.MAX_SIGN_DATA_BYTES, json.toByteArray(Charsets.UTF_8).size)

        val review = reviewed(json, ARBITRUM)

        val headings = review.sections.map { it.heading }
        assertTrue(headings.indexOf("Message") in 0 until headings.indexOf("Not Signed"), "the Message section does not come first: $headings")
        val row = review.sections.single { it.heading == "Not Signed" }.rows.single { it.label == "Unsigned: memo" }
        assertEquals(text, row.value.text())
    }

    /** A typed message of [primaryType] with one string member on the AsterSignTransaction domain of chain 56. */
    private fun asterOther(primaryType: String, chainId: Int = 56) =
        """{"types":{"EIP712Domain":[$DOMAIN_TYPES],"$primaryType":[{"name":"agent","type":"address"}]},"primaryType":"$primaryType",""" +
            """"domain":{"name":"AsterSignTransaction","version":"1","chainId":$chainId,"verifyingContract":"$ZERO"},""" +
            """"message":{"agent":"$AGENT"}}"""

    @Test
    fun anAsterDexTypeThatGrantsControlOrAssetsOnChain56IsADangerWithATick() {
        for (type in listOf("ApproveAgent", "UpdateAgent", "ApproveBuilder", "UpdateBuilder", "UserAssetMigrate")) {
            val review = reviewed(asterOther(type), BNB)

            val dangers = dangersOf(review)
            assertEquals(1, dangers.size, "$type needs exactly one DANGER: ${review.warnings}")
            assertNotNull(dangers.single().acknowledge)
            assertNoStoppingWarning(review)
        }
    }

    @Test
    fun anUpdateAgentOrApproveAgentOnAnyDomainIsTheAgentApprovalDangerWithItsTick() {
        for (type in listOf("ApproveAgent", "UpdateAgent")) {
            val json = asterOther(type).replace("AsterSignTransaction", "SomethingElse")
            val review = reviewed(json, BNB)

            assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message }, type)
            assertEquals(listOf("I understand this lets another key act for this account."), dangersOf(review).map { it.acknowledge }, type)
        }
    }

    @Test
    fun aNamespacedUpdateAgentOrApproveAgentOnALabelledDomainIsTheAgentApprovalDangerWithItsTick() {
        for (type in listOf("Ns:UpdateAgent", "Ns:ApproveAgent")) {
            val aster = asterOther(type)
            val hyperliquid = asterOther(type, 42161).replace("AsterSignTransaction", "HyperliquidSignTransaction")
            for ((json, chain) in listOf(aster to BNB, hyperliquid to ARBITRUM)) {
                val review = reviewed(json, chain)

                assertEquals(listOf(APPROVE_TEXT), dangersOf(review).map { it.message }, type)
                assertEquals(listOf("I understand this lets another key act for this account."), dangersOf(review).map { it.acknowledge }, type)
                assertTrue(cautionsOf(review).none { it.code == "evm.typed.other-type" }, "$type got an other-type CAUTION")
            }
        }
    }

    /** An EIP-3009 authorization of [primaryType] on the domain [name] at [chainId]. */
    private fun authorizationOn(primaryType: String, name: String, chainId: Int) =
        """{"types":{"EIP712Domain":[$DOMAIN_TYPES],"$primaryType":[{"name":"from","type":"address"},{"name":"to","type":"address"},""" +
            """{"name":"value","type":"uint256"},{"name":"validAfter","type":"uint256"},{"name":"validBefore","type":"uint256"},""" +
            """{"name":"nonce","type":"bytes32"}]},"primaryType":"$primaryType",""" +
            """"domain":{"name":"$name","version":"1","chainId":$chainId,"verifyingContract":"$ZERO"},""" +
            """"message":{"from":"$AGENT","to":"$AGENT","value":"1","validAfter":"0","validBefore":"1900000000",""" +
            """"nonce":"0x${"11".repeat(32)}"}}"""

    /** #4035: a namespace prefix does not hide an EIP-3009 authorization from its DANGER, whichever labelled domain it is on. */
    @Test
    fun aNamespacedEip3009AuthorizationOnALabelledDomainIsTheTransferAuthorizationDangerWithItsTick() {
        for (type in listOf("TransferWithAuthorization", "ReceiveWithAuthorization", "Foo:TransferWithAuthorization", "Foo:ReceiveWithAuthorization")) {
            val cases = listOf(
                Triple("AsterSignTransaction", 56, BNB),
                Triple("AsterSignTransaction", 1666, BNB),
                Triple("HyperliquidSignTransaction", 42161, ARBITRUM),
            )
            for ((name, domainChain, chain) in cases) {
                val review = reviewed(authorizationOn(type, name, domainChain), chain)

                val dangers = dangersOf(review).filter { it.code == "evm.transfer-authorization" }
                assertEquals(1, dangers.size, "$type on $name $domainChain: ${review.warnings}")
                assertEquals("I understand this signature can move tokens.", dangers.single().acknowledge, "$type on $name $domainChain")
            }
        }
    }

    /** #4035: the namespace prefix changes no warning of an EIP-3009 authorization: the other-type CAUTION is as for the bare name, true for both. The token-registry CAUTION is left out: only the exact names have a layout read. */
    @Test
    fun aNamespacedEip3009AuthorizationHasTheSameWarningsAsTheBareName() {
        for (type in listOf("TransferWithAuthorization", "ReceiveWithAuthorization")) {
            for ((name, domainChain, chain) in listOf(Triple("AsterSignTransaction", 56, BNB), Triple("AsterSignTransaction", 1666, BNB), Triple("HyperliquidSignTransaction", 42161, ARBITRUM))) {
                val bare = reviewed(authorizationOn(type, name, domainChain), chain).warnings.filter { it.code != "evm.registry" }.map { it.code to it.level }.sortedBy { it.first }
                val namespaced = reviewed(authorizationOn("Foo:$type", name, domainChain), chain).warnings.filter { it.code != "evm.registry" }.map { it.code to it.level }.sortedBy { it.first }
                assertEquals(bare, namespaced, "$type on $name $domainChain")
            }
        }
    }

    @Test
    fun aNamespacedAsterDexBuilderOrMigrationTypeOnChain56IsADangerWithATickAndNoOtherTypeCaution() {
        for (type in listOf("Ns:ApproveBuilder", "Ns:UpdateBuilder", "Ns:UserAssetMigrate")) {
            val review = reviewed(asterOther(type), BNB)

            val dangers = dangersOf(review)
            assertEquals(1, dangers.size, "$type needs exactly one DANGER: ${review.warnings}")
            assertNotNull(dangers.single().acknowledge)
            assertEquals(dangersOf(reviewed(asterOther(type.substringAfter(':')), BNB)).map { it.message }, dangers.map { it.message }, type)
            assertTrue(cautionsOf(review).none { it.code == "evm.typed.other-type" }, "$type got an other-type CAUTION")
            assertNoStoppingWarning(review)
        }
        // A namespaced name that is not a grant stays an unknown type, and on chain 1666 (no grant types) every such name is one (#4045).
        assertTrue(cautionsOf(reviewed(asterOther("Ns:DelBuilder"), BNB)).any { it.code == "evm.typed.other-type" })
        assertTrue(cautionsOf(reviewed(asterOther("Ns:UserAssetMigrate", 1666), BNB)).any { it.code == "evm.typed.other-type" })
    }

    /** #4034 class: the warnings with their codes, levels and ticks, to compare a namespaced message with its bare twin. */
    private fun warningsOf(review: Review) = review.warnings.map { listOf(it.level, it.code, it.message, it.acknowledge) }

    @Test
    fun aNamespacedAsterDexAgentApprovalMessageIsTheAgentApprovalDangerOnChain56() {
        for (msg in listOf(ASTER_APPROVE_MESSAGE, ASTER_MASTER_MESSAGE)) {
            val bare = reviewed(asterMessage(56, msg), BNB)
            val namespaced = reviewed(asterMessage(56, msg).replace("\"Message\"", "\"Ns:Message\""), BNB)

            assertEquals(warningsOf(bare), warningsOf(namespaced), msg)
            assertTrue(cautionsOf(namespaced).none { it.code == "evm.typed.other-type" }, "an other-type CAUTION for $msg")
        }
        val approval = reviewed(asterMessage(56, ASTER_APPROVE_MESSAGE).replace("\"Message\"", "\"Ns:Message\""), BNB)
        assertEquals(listOf(APPROVE_TEXT), dangersOf(approval).map { it.message })
        assertEquals(listOf("I understand this lets another key act for this account."), dangersOf(approval).map { it.acknowledge })
    }

    @Test
    fun aNamespacePrefixOnALabelledDomainTypeReviewsAsTheBareTypeDoes() {
        val cases = listOf(
            Triple(l1Agent("a", "0x" + "11".repeat(32)), "\"Agent\"" to "\"Ns:Agent\"", ARBITRUM),
            Triple(asterMessage(1666, ASTER_APPROVE_MESSAGE), "\"Message\"" to "\"Ns:Message\"", BNB),
            Triple(spotSend(HYPE_SYSTEM), "HyperliquidTransaction:SpotSend" to "Ns:SpotSend", ARBITRUM),
            Triple(userSigned("HyperliquidTransaction:SendMultiSig", """{"name":"hyperliquidChain","type":"string"}""", """"hyperliquidChain":"Mainnet""""), "HyperliquidTransaction:SendMultiSig" to "Ns:SendMultiSig", ARBITRUM),
        )
        for ((json, rename, chain) in cases) {
            val bare = reviewed(json, chain)
            val namespaced = reviewed(json.replace(rename.first, rename.second), chain)

            assertEquals(warningsOf(bare), warningsOf(namespaced), rename.second)
            assertEquals(bare.facts.map { it.label }, namespaced.facts.map { it.label }, rename.second)
            assertEquals(bare.title.replace(rename.first.trim('"'), rename.second.trim('"')), namespaced.title, rename.second)
        }
    }

    @Test
    fun aNamespacedPrimaryTypeMatchesAPrimaryTypeDenylistEntryOfItsBareName() {
        val block = REGISTRY.withDenylist(listOf(DenylistEntry(primaryType = "Message", severity = DenylistSeverity.BLOCK, reason = "Blocked message.")))
        val warn = REGISTRY.withDenylist(listOf(DenylistEntry(primaryType = "Message", severity = DenylistSeverity.WARN, reason = "Warned message.")))
        val json = asterMessage(56, ASTER_APPROVE_MESSAGE)
        val namespaced = json.replace("\"Message\"", "\"Ns:Message\"")
        fun review(json: String, registry: Registry) = reviewOf(
            json.toByteArray(Charsets.UTF_8), 56, builder = EvmReviewBuilder(registry, { _, _ -> error("no call") }),
        )

        assertEquals("Blocked message.", assertIs<EvmReviewResult.Refused>(review(json, block)).reason)
        assertEquals("Blocked message.", assertIs<EvmReviewResult.Refused>(review(namespaced, block)).reason)
        val warned = assertIs<EvmReviewResult.Ok>(review(namespaced, warn)).review
        assertTrue(warned.warnings.any { it.message == "Warned message." })
    }

    @Test
    fun aPrimaryTypeEntryNamesTheTypeNotItsNeighbours() {
        assertTrue(sameTypeName("Message", "Message"))
        assertTrue(sameTypeName("Message", "Ns:Message"))
        assertTrue(sameTypeName("HyperliquidTransaction:ApproveAgent", "Ns:ApproveAgent"))
        // A name with no prefix is compared as it is, so the behaviour of every bare name is unchanged.
        assertFalse(sameTypeName("HyperliquidTransaction:ApproveAgent", "ApproveAgent"))
        assertFalse(sameTypeName("Message", "Ns:Messages"))
        assertFalse(sameTypeName("Message", "Messages"))
    }

    @Test
    fun anotherAsterDexTypeOnChain56AndOnChain1666IsACaution() {
        for (type in listOf("DelAgent", "DelBuilder", "Surprise")) {
            val review = reviewed(asterOther(type), BNB)

            assertTrue(dangersOf(review).isEmpty(), type)
            assertTrue(cautionsOf(review).any { it.code == "evm.typed.other-type" }, "no CAUTION for $type")
        }
        assertTrue(cautionsOf(reviewed(asterOther("UserAssetMigrate", 1666), BNB)).any { it.code == "evm.typed.other-type" })
    }

    @Test
    fun aPlainAsterDexMessageGetsNoOtherTypeWarning() {
        val review = reviewed(asterMessage(56, ASTER_MASTER_MESSAGE), BNB)

        assertTrue(review.warnings.none { it.code == "evm.typed.other-type" })
    }

    // Lighter: github.com/elliottech/lighter-go, types/txtypes/utils.go templates, GetL1SignatureBody of each transaction.
    private fun hex10(n: Long) = "0x" + "%016x".format(n)

    private val lighterTransfer = "Transfer\n\nnonce: ${hex10(7)}\nfrom: ${hex10(3)} (route ${hex10(0)})\napi key: ${hex10(2)}\n" +
        "to: ${hex10(4242)} (route ${hex10(1)})\nasset: ${hex10(3)}\namount: ${hex10(1_500_000)}\nfee: ${hex10(0)}\nchainId: ${hex10(304)}\n" +
        "memo: ${"00".repeat(32)}\nOnly sign this message for a trusted client!"

    private val lighterIntegrator = "Approve Integrator\n\nnonce: ${hex10(7)}\naccount index: ${hex10(3)}\napi key index: ${hex10(2)}\n" +
        "integrator account index: ${hex10(99)}\nmax perps taker fee: ${hex10(500)}\nmax perps maker fee: ${hex10(100)}\n" +
        "max spot taker fee: ${hex10(500)}\nmax spot maker fee: ${hex10(100)}\napproval expiry: ${hex10(1800000000000)}\n" +
        "chainId: ${hex10(304)}\nOnly sign this message for a trusted client!"

    private fun lighterReviewOf(text: String): Review =
        assertIs<EvmReviewResult.Ok>(reviewOf(text.toByteArray(Charsets.UTF_8), null, DataType.PERSONAL_MESSAGE)).review

    private fun lighterRows(review: Review): Map<String, String> =
        review.sections.single { it.heading == "Lighter" }.rows.associate { it.label to it.value.text() }

    @Test
    fun aLighterRegisterMessageIsLabelledAndADanger() {
        val review = lighterReviewOf(LIGHTER_MESSAGE)

        val rows = lighterRows(review)
        assertEquals("3", rows["Account index"])
        assertEquals("2", rows["API key index"])
        assertEquals("5", rows["Nonce"])
        assertEquals(1, dangersOf(review).size)
        assertShownWhole(review, LIGHTER_MESSAGE)
        assertNoStoppingWarning(review)
    }

    private val compressedKey = "02" + (1..32).joinToString("") { "%02x".format(it) }

    /** TemplateChangeECDSAPubKey of utils.go: a 33-byte compressed key, an expiry and a chain ID, and no closing sentence. */
    private fun lighterEcdsaRegister(key: String) = "Register Lighter Account\n\npubkey: 0x$key\nnonce: ${hex10(5)}\naccount index: ${hex10(3)}\n" +
        "api key index: ${hex10(2)}\nexpired at: ${hex10(1800000000000)}\nchainId: ${hex10(304)}"

    @Test
    fun aLighterEcdsaRegisterMessageIsLabelledAndADanger() {
        val message = lighterEcdsaRegister(compressedKey)
        val review = lighterReviewOf(message)

        val rows = lighterRows(review)
        assertEquals("Register an API key for a Lighter account", rows["Action"])
        assertEquals("0x$compressedKey", rows["Public key"])
        assertEquals("5", rows["Nonce"])
        assertEquals("3", rows["Account index"])
        assertEquals("2", rows["API key index"])
        assertEquals("1800000000000", rows["Expired at"])
        assertEquals("304", rows["Chain ID"])
        assertEquals(dangersOf(lighterReviewOf(LIGHTER_MESSAGE)), dangersOf(review))
        assertShownWhole(review, message)
        assertNoStoppingWarning(review)

        val oddParity = lighterEcdsaRegister("03" + compressedKey.drop(2))
        assertEquals(rows + ("Public key" to "0x03${compressedKey.drop(2)}"), lighterRows(lighterReviewOf(oddParity)))
        assertEquals(dangersOf(review), dangersOf(lighterReviewOf(oddParity)))
    }

    @Test
    fun aLighterZeroKeyRegistrationIsWordedAsARemovalAndNotAsAGrant() {
        val schnorr = LIGHTER_MESSAGE.replace(Regex("pubkey: 0x[0-9a-f]+"), "pubkey: 0x" + "0".repeat(80))
        for (message in listOf(schnorr, lighterEcdsaRegister("02" + "0".repeat(64)))) {
            val review = lighterReviewOf(message)

            assertEquals("Remove an API key from a Lighter account", lighterRows(review)["Action"], message)
            assertTrue(dangersOf(review).isEmpty(), message)
            val caution = cautionsOf(review).single()
            assertEquals("evm.personal-message.lighter", caution.code, message)
            assertEquals(
                "This sets the API key at this index of your Lighter account to the zero key, which removes any key there. " +
                    "Sign only if you want that key removed.",
                caution.message,
            )
            assertEquals("I understand this removes an API key from my Lighter account.", caution.acknowledge, message)
            assertShownWhole(review, message)
        }
    }

    @Test
    fun aLighterEcdsaRegisterMessageThatDoesNotFitItsTemplateIsWarned() {
        val message = lighterEcdsaRegister(compressedKey)
        val variants = listOf(
            lighterEcdsaRegister("04" + compressedKey.drop(2)),
            lighterEcdsaRegister(compressedKey.dropLast(2)),
            "$message\nOnly sign this message for a trusted client!",
            message.substringBefore("\nchainId"),
        )
        for (text in variants) {
            val review = lighterReviewOf(text)

            assertTrue(cautionsOf(review).any { it.message.contains("does not match the format") }, "no warning for: $text")
            assertTrue(rowsOf(review).none { it.label == "Action" }, "a malformed message is labelled: $text")
        }
    }

    @Test
    fun aLighterApproveIntegratorMessageIsLabelledAndADanger() {
        val review = lighterReviewOf(lighterIntegrator)

        assertEquals("99", lighterRows(review)["Integrator account index"])
        assertEquals(1, dangersOf(review).size)
        assertShownWhole(review, lighterIntegrator)
    }

    @Test
    fun aLighterTransferShowsTheDestinationAccountAndTheAmount() {
        val review = lighterReviewOf(lighterTransfer)

        val rows = lighterRows(review)
        assertEquals("4242", rows["To account index"])
        assertEquals("1500000 (smallest units of the asset)", rows["Amount"])
        assertTrue(dangersOf(review).isEmpty())
        assertTrue(cautionsOf(review).any { it.message.contains("account 4242") })
        assertShownWhole(review, lighterTransfer)
    }

    @Test
    fun aLighterSubAccountAndAirdropMessageAreLabelledWithoutADanger() {
        val sub = "Create Lighter Sub Account\n\nmaster account index: ${hex10(3)}\nOnly sign this message for a trusted client!"
        val airdrop = "Airdrop Allocation\n\nallocations: 1:100\nchainId: ${hex10(304)}\nOnly sign this message for a trusted client!"
        for (text in listOf(sub, airdrop)) {
            val review = lighterReviewOf(text)

            assertEquals(1, review.sections.count { it.heading == "Lighter" })
            assertTrue(dangersOf(review).isEmpty())
            assertShownWhole(review, text)
        }
    }

    @Test
    fun aMessageThatOpensAsALighterMessageButDoesNotFitItsTemplateIsWarnedAndShownWhole() {
        val variants = listOf(
            LIGHTER_MESSAGE.replace("\nnonce: ", "\n nonce: "),
            LIGHTER_MESSAGE.replace("Only sign", "Always sign"),
            LIGHTER_MESSAGE + "\nExtra",
            LIGHTER_MESSAGE.replace("account index: 0x0000000000000003", "account index: 3"),
            LIGHTER_MESSAGE.replace("Register Lighter Account", "register lighter account"),
            lighterTransfer.replace("to: ${hex10(4242)}", "to: 4242"),
            lighterTransfer.replace("memo: ${"00".repeat(32)}", "memo: hello"),
            lighterIntegrator.replace("\nchainId: ${hex10(304)}", ""),
        )
        for (text in variants) {
            val review = lighterReviewOf(text)

            assertTrue(cautionsOf(review).any { it.code == "evm.personal-message.lighter" }, "no warning for: $text")
            assertTrue(rowsOf(review).none { it.label == "Action" }, "a malformed message is labelled: $text")
            assertShownWhole(review, text)
        }
    }

    @Test
    fun aPersonalMessageThatIsNotLighterGetsNoLighterReview() {
        for (text in listOf("Sign in to Example", "Transfer 5 ETH to Alice", "Please register")) {
            assertTrue(lighterReviewOf(text).sections.none { it.heading == "Lighter" }, text)
        }
    }

    // Registry denylist parties and the Hyperliquid types beside the list (issues 1655 and 1656). Types: github.com/nktkas/hyperliquid,
    // src/api/exchange/_methods/{sendToEvmWithData,cDeposit,cWithdraw}.ts.
    private val denied = AGENT
    private val notDenied = "0x3333333333333333333333333333333333333333"

    /** The refusal reason of [json] under a registry that BLOCKs the party [party], or null when the message is reviewed. */
    private fun refusalUnderPartyBlock(json: String, party: String, chainId: Long = ARBITRUM): String? {
        val registry = REGISTRY.withDenylist(listOf(DenylistEntry(party = party, severity = DenylistSeverity.BLOCK, reason = "Known drainer.")))
        val result = reviewOf(json.toByteArray(Charsets.UTF_8), chainId, builder = EvmReviewBuilder(registry, { _, _ -> error("no call") }))
        return (result as? EvmReviewResult.Refused)?.reason
    }

    /** A user-signed Hyperliquid action on the 42161 domain whose only member besides the chain is the string member [member]. */
    private fun hlStringMember(type: String, member: String, value: String) = userSigned(
        "HyperliquidTransaction:$type",
        """{"name":"hyperliquidChain","type":"string"},{"name":"$member","type":"string"}""",
        """"hyperliquidChain":"Mainnet","$member":"$value"""",
        chainId = ARBITRUM,
    )

    @Test
    fun aPartyEntryMatchesEveryAddressStringOfAKnownHyperliquidAction() {
        val cases = listOf(
            "Withdraw" to "destination", "UsdSend" to "destination", "SpotSend" to "destination", "SendAsset" to "destination",
            "SendToEvmWithData" to "destinationRecipient", "ApproveBuilderFee" to "builder", "SendAsset" to "fromSubAccount",
        )
        for ((type, member) in cases) {
            assertEquals("Known drainer.", refusalUnderPartyBlock(hlStringMember(type, member, denied), denied), "$type $member")
            // The match ignores letter case, and another address is reviewed.
            assertEquals("Known drainer.", refusalUnderPartyBlock(hlStringMember(type, member, AGENT_CHECKSUM), denied), "$type $member")
            assertEquals(null, refusalUnderPartyBlock(hlStringMember(type, member, notDenied), denied), "$type $member")
        }
        // A member that is not an address string, and a member that no known action lists, name no party.
        assertEquals(null, refusalUnderPartyBlock(hlStringMember("Withdraw", "destination", "not an address"), denied))
        assertEquals(null, refusalUnderPartyBlock(hlStringMember("Withdraw", "memo", denied), denied))
    }

    @Test
    fun aPartyEntryMatchesAnAddressStringOfAnUnlistedHyperliquidTypeToo() {
        for (member in listOf("destination", "destinationRecipient", "builder", "fromSubAccount")) {
            assertEquals("Known drainer.", refusalUnderPartyBlock(hlStringMember("SomethingNew", member, denied), denied), member)
            assertEquals(null, refusalUnderPartyBlock(hlStringMember("SomethingNew", member, notDenied), denied), member)
        }
    }

    @Test
    fun aPartyEntryMatchesTheVerifyingContractOfAnyTypedDomain() {
        fun note(contract: String) = """{"types":{"Note":[{"name":"text","type":"string"}],"EIP712Domain":[$DOMAIN_TYPES]},"primaryType":"Note",""" +
            """"domain":{"name":"Token","version":"1","chainId":$ARBITRUM,"verifyingContract":"$contract"},"message":{"text":"hi"}}"""

        assertEquals("Known drainer.", refusalUnderPartyBlock(note(denied), denied))
        assertEquals(null, refusalUnderPartyBlock(note(notDenied), denied))
    }

    private val sendToEvmFields = """{"name":"hyperliquidChain","type":"string"},{"name":"token","type":"string"},{"name":"amount","type":"string"},""" +
        """{"name":"sourceDex","type":"string"},{"name":"destinationRecipient","type":"string"},{"name":"addressEncoding","type":"string"},""" +
        """{"name":"destinationChainId","type":"uint32"},{"name":"gasLimit","type":"uint64"},{"name":"data","type":"bytes"},{"name":"nonce","type":"uint64"}"""

    private fun sendToEvmWithData(recipient: String) = userSigned(
        "HyperliquidTransaction:SendToEvmWithData",
        sendToEvmFields,
        """"hyperliquidChain":"Mainnet","token":"USDC","amount":"100000","sourceDex":"spot","destinationRecipient":"$recipient",""" +
            """"addressEncoding":"hex","destinationChainId":1,"gasLimit":200000,"data":"0xdeadbeef","nonce":1687816341423,""" +
            """"type":"sendToEvmWithData","signatureChainId":"0xa4b1"""",
        chainId = ARBITRUM,
    )

    @Test
    fun aSendToEvmWithDataShowsItsRecipientAsAnAddressAndWarnsThatItSendsFunds() {
        val review = reviewed(sendToEvmWithData(AGENT), ARBITRUM)

        noteOf(review, HYPERLIQUID_L1_LABEL, HL_NOTE)
        val rows = review.sections.single { it.heading == "Message" }.rows.associateBy { it.label }
        assertEquals(DisplayValue.Address(ChainId("eip155:$ARBITRUM"), AGENT), rows.getValue("destinationRecipient (string)").value)
        assertEquals("0xdeadbeef", rows.getValue("data (bytes)").value.text())
        assertEquals("1", rows.getValue("destinationChainId (uint32)").value.text())
        assertEquals("200000", rows.getValue("gasLimit (uint64)").value.text())
        assertEquals(listOf(SEND_TO_EVM_TEXT), dangersOf(review).map { it.message })
        assertTrue(cautionsOf(review).none { it.code == "evm.typed.other-type" })
        assertNoStoppingWarning(review)
    }

    @Test
    fun cDepositAndCWithdrawAreKnownTypesShownInFull() {
        for (type in listOf("CDeposit", "CWithdraw")) {
            val json = userSigned(
                "HyperliquidTransaction:$type",
                """{"name":"hyperliquidChain","type":"string"},{"name":"wei","type":"uint64"},{"name":"nonce","type":"uint64"}""",
                """"hyperliquidChain":"Mainnet","wei":100000000,"nonce":1687816341423""",
                chainId = ARBITRUM,
            )
            val review = reviewed(json, ARBITRUM)

            val rows = review.sections.single { it.heading == "Message" }.rows.associate { it.label to it.value.text() }
            assertEquals("100000000", rows["wei (uint64)"], type)
            assertEquals("\"Mainnet\"", rows["hyperliquidChain (string)"], type)
            assertTrue(HL_CAUTION in cautionTexts(review), type)
            assertTrue(cautionsOf(review).none { it.code == "evm.typed.other-type" }, type)
        }
    }

    @Test
    fun aHyperliquidTypeOutsideTheListIsACautionOnBothUserSignedDomainsAndAListedTypeIsNot() {
        for (chain in listOf(ARBITRUM, 421614L)) {
            val unknown = userSigned(
                "HyperliquidTransaction:SomethingNew", """{"name":"hyperliquidChain","type":"string"}""", """"hyperliquidChain":"Mainnet"""",
                chainId = chain,
            )
            val review = reviewed(unknown, ARBITRUM)

            val caution = cautionsOf(review).single { it.code == "evm.typed.other-type" }
            assertEquals(
                "Lensly does not know this kind of Hyperliquid message, so it cannot tell what it does. Check who asked for the signature before you sign.",
                caution.message,
            )
            assertNoStoppingWarning(review)
        }
        assertTrue(cautionsOf(reviewed(USD_SEND, ARBITRUM)).none { it.code == "evm.typed.other-type" })
    }

    /** A usdSend on Hyperliquid Mainnet, signed on the domain of Arbitrum One (42161). */
    private val usdSendOnArbitrumOne = USD_SEND.replace("\"chainId\":421614", "\"chainId\":$ARBITRUM")
        .replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"Mainnet\"")

    /**
     * A Hyperliquid header names the network that the message names, with or without a chain ID line, so the chain ID exclusion says that
     * (#2247): on the L1 agent of chain 1337, on a user-signed action of 421614, and on one of 42161, where the header shows the chain ID too.
     */
    @Test
    fun aHyperliquidReviewGivesTheHyperliquidChainIdReason() {
        val l1 = reviewed(l1Agent("a", DUMMY_CONNECTION_ID), 1337L)
        val sepolia = reviewed(USD_SEND, 421614L)
        val arbitrumOne = reviewed(usdSendOnArbitrumOne, ARBITRUM)

        assertEquals("Hyperliquid Mainnet" to null, l1.network.name to l1.network.detail)
        assertEquals("Hyperliquid Testnet" to null, sepolia.network.name to sepolia.network.detail)
        assertEquals("Hyperliquid Mainnet" to "Chain ID $ARBITRUM", arbitrumOne.network.name to arbitrumOne.network.detail)
        for (review in listOf(l1, sepolia, arbitrumOne)) {
            assertEquals(HeaderChainIdReasons.HYPERLIQUID, review.coverage.excluded[FieldPath("evm.chainId")], review.network.name)
        }
    }

    /** Each request of this class, with whether it is typed data: Hyperliquid, AsterDex, other typed data, and Lighter messages. */
    private fun headerFormFixtures(): List<Triple<String, Review, Boolean>> {
        fun typed(name: String, json: String, chainId: Long?) = Triple(name, reviewed(json, chainId), true)
        fun message(name: String, text: String, chainId: Long?) = Triple(
            name,
            assertIs<EvmReviewResult.Ok>(reviewOf(text.toByteArray(Charsets.UTF_8), chainId, DataType.PERSONAL_MESSAGE)).review,
            false,
        )
        return listOf(
            typed("a Hyperliquid L1 agent on mainnet", l1Agent("a", DUMMY_CONNECTION_ID), 1337L),
            typed("a Hyperliquid L1 agent on testnet", l1Agent("b", DUMMY_CONNECTION_ID), 1337L),
            typed("a Hyperliquid L1 agent with a source the SDK does not write", l1Agent("c", DUMMY_CONNECTION_ID), 1337L),
            typed("a Hyperliquid L1 agent under a request that names no chain", l1Agent("a", DUMMY_CONNECTION_ID), null),
            typed("a usdSend on chain 421614", USD_SEND, 421614L),
            typed("a usdSend under a request for Arbitrum One", USD_SEND, ARBITRUM),
            typed("a usdSend on chain 42161", usdSendOnArbitrumOne, ARBITRUM),
            typed("a spotSend", spotSend(AGENT), ARBITRUM),
            typed("a sendAsset", sendAsset(AGENT), ARBITRUM),
            typed("an L1 agent domain with another verifying contract", l1Agent("a", DUMMY_CONNECTION_ID).replace(ZERO, AGENT), ARBITRUM),
            typed("an AsterDex agent approval on BNB Smart Chain", asterMessage(56, ASTER_APPROVE_MESSAGE), BNB),
            typed("an AsterDex master account message", asterMessage(56, ASTER_MASTER_MESSAGE), BNB),
            typed("a permit on another chain than the request", PERMIT_ON_MAINNET, ARBITRUM),
            typed("a nested batch", NESTED_BATCH, ARBITRUM),
            typed("a domain that names no chain", CHAINLESS_NOTE, ARBITRUM),
            typed("a domain that names no chain under a request that names none", CHAINLESS_NOTE, null),
            message("the Lighter API key message under a request that names no chain", LIGHTER_MESSAGE, null),
            message("the Lighter API key message on Ethereum", LIGHTER_MESSAGE, 1L),
        )
    }

    /** Every request of this class gets the chain ID reason of the header form it shows (#2247), and the fixtures hold all four reasons. */
    @Test
    fun everyFixtureGetsTheChainIdReasonOfItsHeaderForm() {
        val reasons = HashSet<String>()
        for ((name, review, typedData) in headerFormFixtures()) {
            val expected = HeaderChainIdReasons.of(review, typedData)
            reasons += expected
            assertEquals(expected, review.coverage.excluded[FieldPath("evm.chainId")], "$name: the chain ID reason is not the one of its header")
        }
        val all = with(HeaderChainIdReasons) { setOf(CHAINLESS_DOMAIN, NO_CHAIN_READ, HYPERLIQUID, CHAIN_ID) }
        assertEquals(all, reasons, "the fixtures do not hold every header form")
    }

    // The badge comes from the action's own network, not from the registry entry of the chain that only carries the signature (issue 1665).
    private fun testnetEntry(chainId: Long) =
        NetworkEntry(chainId, "Some Testnet", "ETH", 18, FeeModel.L1, "Scan", testnet = true, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)

    private fun headerOf(json: String, chainId: Long?): app.airvault.core.model.NetworkLabel {
        val registry = Registry(networks = REGISTRY.networks() + listOf(421614L, 1337L).map(::testnetEntry), tokens = emptyList())
        val result = reviewOf(json.toByteArray(Charsets.UTF_8), chainId, builder = EvmReviewBuilder(registry, { _, _ -> error("no call") }))
        return assertIs<EvmReviewResult.Ok>(result).review.network
    }

    @Test
    fun theTestnetBadgeOfAHyperliquidActionFollowsItsOwnNetworkNotTheRegistryEntryOfTheSignatureChain() {
        fun usdSend(network: String) = USD_SEND.replace("\"hyperliquidChain\":\"Testnet\"", "\"hyperliquidChain\":\"$network\"")

        assertFalse(headerOf(usdSend("Mainnet"), ARBITRUM).testnet)
        assertTrue(headerOf(usdSend("Testnet"), ARBITRUM).testnet)
        // The name agrees with the badge: the registry name of the signature chain ("Some Testnet") is not shown.
        assertEquals("Hyperliquid Mainnet", headerOf(usdSend("Mainnet"), ARBITRUM).name)
        assertEquals("Hyperliquid Testnet", headerOf(usdSend("Testnet"), ARBITRUM).name)
        assertEquals("Hyperliquid Mainnet", headerOf(l1Agent("a", DUMMY_CONNECTION_ID), 1337L).name)
        assertEquals("Hyperliquid Testnet", headerOf(l1Agent("b", DUMMY_CONNECTION_ID), 1337L).name)
        // A network value the SDK does not write keeps the registry name and badge.
        assertEquals("Some Testnet", headerOf(l1Agent("c", DUMMY_CONNECTION_ID), 1337L).name)
        assertTrue(headerOf(l1Agent("c", DUMMY_CONNECTION_ID), 1337L).testnet)
        // The signature chain 42161 and the L1 agent on 1337 follow the same rule, whatever the registry says of those chains.
        assertFalse(headerOf(l1Agent("a", DUMMY_CONNECTION_ID), 1337L).testnet)
        assertTrue(headerOf(l1Agent("b", DUMMY_CONNECTION_ID), 1337L).testnet)
        // Another product still takes the badge from the registry.
        assertTrue(headerOf(asterMessage(421614, ASTER_MASTER_MESSAGE), 421614L).testnet)
    }
}
