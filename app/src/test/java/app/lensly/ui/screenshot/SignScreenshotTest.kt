package app.lensly.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.AlgorandCancelShape
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgorandRequestReview
import app.airvault.chains.algorand.signer.toReview as algorandReview
import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcOutputScript
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.BtcReviewInput
import app.airvault.chains.bitcoin.signer.BtcReviewOutput
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.evm.signer.CancelShape
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaCancelShape
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.flow.SolanaRequestFixtures
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestReview
import app.airvault.chains.solana.signer.SolanaTokenList
import app.airvault.chains.solana.signer.SolanaWarning
import app.airvault.chains.solana.signer.solanaWarningText
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SectionStyle
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.AddressNotes
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.EVM_FAMILY
import app.lensly.app.InternalAccount
import app.lensly.app.SOLANA_FAMILY
import app.lensly.app.SigningAccount
import app.lensly.app.WalletApp
import app.lensly.app.addressKeyOf
import app.lensly.app.sign.AppPrepared
import app.lensly.app.sign.AppReviewEntry
import app.lensly.app.sign.SolanaSplFixtures
import app.lensly.app.sign.WalletView
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.parse.ScanReply
import app.lensly.core.parse.inProcessSandboxParser
import app.lensly.core.registry.AbiRows
import app.lensly.core.registry.CallSteps
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyBinding
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.WhitelistEntry
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.ur.DEFAULT_MAX_FRAGMENT
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.framesOf
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.SignFlow
import app.lensly.ui.flow.SignFlowPorts
import app.lensly.ui.flow.SignStep
import app.lensly.ui.sign.SAMPLE_SIGNER
import app.lensly.ui.sign.SignRefusedScreen
import app.lensly.ui.sign.bitcoinReviewOf
import app.lensly.ui.sign.ReviewScreen
import app.lensly.ui.sign.keepAddressesWhole
import app.lensly.ui.sign.undecodedCallRows
import app.lensly.ui.theme.LumenTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.Chain
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.TxHash
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Review and refusal states of the sign flow. The reviews use [snapshotSettled], because whether APPROVE is on depends on
 * measured sizes that take a few frames to settle. The native and outside-registry reviews open at the top, so APPROVE is off there.
 */
private const val SWAP_CONTRACT = "0x5555555555555555555555555555555555555555"
private const val IMPLEMENTATION = "0x7777777777777777777777777777777777777777"
private const val SWAP_SIGNATURE = "swapExactTokensForTokens(uint256,uint256,address)"
private const val SWAP_RECIPIENT = "0xf278cf59f82edcf871d630f28ecc8056f25c1cdb"
private const val SWAP_MEANING = "Swap an exact amount of one token for another, along the route in the call."

/** The arguments of [SWAP_SIGNATURE], as the whitelist entry declares them. */
private val SWAP_PARAMS = listOf(
    WhitelistParam("amountIn", "uint256", tokenRef = true),
    WhitelistParam("amountOutMin", "uint256"),
    WhitelistParam("to", "address"),
)

/** A real calldata for the swap: the selector, then one full word per argument. */
private val SWAP_CALLDATA = Numeric.hexStringToByteArray(
    "0x6e17e9f6" +
        Numeric.toHexStringNoPrefixZeroPadded(BigInteger.ONE, 64) +
        Numeric.toHexStringNoPrefixZeroPadded(BigInteger.TEN, 64) +
        Numeric.toHexStringNoPrefixZeroPadded(BigInteger(SWAP_RECIPIENT.removePrefix("0x"), 16), 64),
)

/** What the decoder reads from [SWAP_CALLDATA], so the review lists the values the bytes hold and not typed-in ones. */
private val SWAP_DECODED = (AbiDecoder.decode(SWAP_CALLDATA, SWAP_PARAMS) as CallDecode.Ok).params

/** The Arguments rows of [SWAP_DECODED], as the sign flow shows them. */
private val SWAP_ROWS = SWAP_DECODED.flatMap { AbiRows.of(it) }.map { (label, value) -> ReviewRow(label, DisplayValue.Text(value), null) }

/** A call Lensly cannot decode that the whitelist approves, on the sample network. [proxy] is set for a proxy under Warn and confirm. */
private const val HYPE_SYSTEM = "0x2222222222222222222222222222222222222222"
private val HYPEREVM_CHAIN = ChainId("eip155:999")
private val ARBITRUM_CHAIN = ChainId("eip155:42161")

/** A HyperEVM native transfer of HYPE to HyperCore: its top label names the move, and its rows show the system address as the recipient. */
private val hyperCoreMoveSample = Review(
    title = "Move to HyperCore",
    chain = HYPEREVM_CHAIN,
    network = NetworkLabel(name = "HyperEVM", testnet = false, detail = "Chain ID 999"),
    summary = listOf(SummaryPart.Send("1", "HYPE", SAMPLE_FROM, HYPE_SYSTEM)),
    facts = listOf(ReviewRow("Nonce", DisplayValue.Number(BigInteger.valueOf(7)), null)),
    sections = listOf(
        ReviewSection(
            "Transaction",
            listOf(
                ReviewRow("From", DisplayValue.Address(HYPEREVM_CHAIN, SAMPLE_FROM), null),
                ReviewRow("To", DisplayValue.Address(HYPEREVM_CHAIN, HYPE_SYSTEM), null),
                ReviewRow("Value", DisplayValue.Text("1 HYPE"), null),
            ),
        ),
    ),
    warnings = emptyList(),
    coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
)

/** A SpotSend of HYPE from HyperCore to HyperEVM, signed on the Hyperliquid domain: its top label names the move, and every field is shown. */
private val hyperEvmMoveSample = Review(
    title = "Move to HyperEVM",
    chain = ARBITRUM_CHAIN,
    network = NetworkLabel(name = "Arbitrum One", testnet = false, detail = "Chain ID 42161"),
    summary = listOf(SummaryPart.Text("Signs typed data of type HyperliquidTransaction:SpotSend.")),
    facts = emptyList(),
    sections = listOf(
        ReviewSection(
            "Request",
            listOf(
                ReviewRow(
                    "Off-Chain Signature for Hyperliquid",
                    DisplayValue.Text("The domain matches Hyperliquid's published message format. Lensly cannot tell what the requester does with the signature."),
                    null,
                ),
            ),
        ),
        ReviewSection(
            "Message",
            listOf(
                ReviewRow("destination (string)", DisplayValue.Text(HYPE_SYSTEM), null),
                ReviewRow("token (string)", DisplayValue.Text("HYPE:0x0d01dc56dcaaca66ad901c959b4011ec"), null),
                ReviewRow("amount (string)", DisplayValue.Text("1"), null),
            ),
        ),
    ),
    warnings = listOf(
        Warning(
            Danger.CAUTION,
            "evm.offchain",
            "This signature is for Hyperliquid. It can authorize actions in your Hyperliquid account. Check the message before you sign.",
            acknowledge = "I understand this signature goes to Hyperliquid, and Lensly cannot tell what it does.",
        ),
    ),
    coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
)

private fun whitelistedSample(proxy: ProxyBinding? = null): Review = sampleNativeReview.copy(
    title = "swapExactTokensForTokens",
    summary = listOf(
        SummaryPart.Text("Calls swapExactTokensForTokens on "),
        SummaryPart.Counterparty(SWAP_CONTRACT),
        SummaryPart.Text(", which the signed list approves."),
    ),
    sections = listOf(
        transactionSection(to = "Contract", target = SWAP_CONTRACT, function = SWAP_SIGNATURE),
        ReviewSection(
            "Arguments",
            buildList {
                add(ReviewRow("Approved Meaning", DisplayValue.Text(SWAP_MEANING), null))
                addAll(SWAP_ROWS)
                if (proxy != null) add(ReviewRow("Implementation", DisplayValue.Address(MONAD_CHAIN, IMPLEMENTATION), null))
            },
        ),
    ),
    warnings = buildList {
        add(approvedCallWarning(SWAP_MEANING))
        if (proxy != null) add(upgradeWarning())
    },
)

/** A multicall with its calls listed level by level: an approval, and a whitelisted swap one level down under its warning. */
private fun nestedSample(): Review = sampleNativeReview.copy(
    title = "multicall",
    summary = listOf(SummaryPart.Text("Runs 3 calls in one transaction.")),
    sections = listOf(
        transactionSection(
            to = "Contract",
            target = SWAP_CONTRACT,
            function = "multicall(uint256,bytes[])",
            extra = listOf(ReviewRow("deadline (uint256)", DisplayValue.Number(BigInteger.valueOf(1_700_000_000L)), null)),
        ),
        ReviewSection(
            "Calls",
            buildList {
                add(ReviewRow("Call 1", DisplayValue.Text("approve"), null))
                add(ReviewRow("spender", DisplayValue.Text(SWAP_RECIPIENT), null, depth = 1))
                add(ReviewRow("value", DisplayValue.Text("10"), null, depth = 1))
                add(ReviewRow("Call 2", DisplayValue.Text("aggregate3"), null))
                add(ReviewRow("allowFailure (bool)", DisplayValue.Text("false"), null, depth = 1))
                add(ReviewRow("Call 1", DisplayValue.Text("swapExactTokensForTokens"), null, depth = 1))
                add(ReviewRow("Contract", DisplayValue.Address(MONAD_CHAIN, SWAP_CONTRACT), null, depth = 2))
                add(ReviewRow("Approved Meaning", DisplayValue.Text(SWAP_MEANING), null, depth = 2))
                addAll(SWAP_ROWS.map { it.copy(depth = 2) })
            },
        ),
    ),
    warnings = listOf(approvedCallWarning(SWAP_MEANING)),
)

/**
 * Transaction 0x3bb82bad on Universal Router V1.2: a Permit2 permit of USDC for the router, a V3 swap of 10,000 USDC to WETH, and an unwrap.
 * It is the calldata of the batch the steps describe.
 */
private const val UR_BATCH_CALLDATA =
    "0x3593564c00000000000000000000000000000000000000000000000000000000000000600000000000000000000000" +
    "0000000000000000000000000000000000000000a0000000000000000000000000000000000000000000000000000000" +
    "006ae3e6c300000000000000000000000000000000000000000000000000000000000000030a000c0000000000000000" +
    "000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
    "000000000300000000000000000000000000000000000000000000000000000000000000600000000000000000000000" +
    "0000000000000000000000000000000000000001e0000000000000000000000000000000000000000000000000000000" +
    "000000030000000000000000000000000000000000000000000000000000000000000001600000000000000000000000" +
    "00a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48000000000000000000000000ffffffffffffffffffffffffffffff" +
    "ffffffffff000000000000000000000000000000000000000000000000000000006b0b717d0000000000000000000000" +
    "0000000000000000000000000000000000000000110000000000000000000000003fc91a3afd70395cd496c647d5a6cc" +
    "9d4b2b7fad000000000000000000000000000000000000000000000000000000006ae3eb850000000000000000000000" +
    "0000000000000000000000000000000000000000e0000000000000000000000000000000000000000000000000000000" +
    "00000000414d967f4f85ef036df9e1fa459570ebe4bfb4fddc56a75891071c9f667d9210d7620c9dfc9a421233eabf90" +
    "00e697a1fe3b6f701f103eb1cb37a72baa98390eaa1b0000000000000000000000000000000000000000000000000000" +
    "000000000000000000000000000000000000000000000000000000000000000000000001000000000000000000000000" +
    "000000000000000000000000000000000000000002000000000000000000000000000000000000000000000000000000" +
    "02540be4000000000000000000000000000000000000000000000000003e534782f2f795fd0000000000000000000000" +
    "0000000000000000000000000000000000000000a0000000000000000000000000000000000000000000000000000000" +
    "0000000001000000000000000000000000000000000000000000000000000000000000002ba0b86991c6218b36c1d19d" +
    "4a2e9eb0ce3606eb480001f4c02aaa39b223fe8d0a0e5c4f27ead9083c756cc200000000000000000000000000000000" +
    "000000000000000000000000000000000000000000000000000000000000000000000000400000000000000000000000" +
    "0000000000000000000000000000000000000000010000000000000000000000000000000000000000000000003e5347" +
    "82f2f795fd"

private const val UR_V1_2 = "0x3fC91A3afd70395Cd496C647d5a6CC9D4B2b7FAD"

/** The Universal Router V2 deployment, whose approved V4 swap review the rows screenshots show. */
private const val UR_V2 = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"

/** The account that sent the batch, which its steps name as "you". */
private const val UR_SIGNER = "0x0bf93ea5a1fa4ce3dd22c7ffd314462d3869777f"

/** What the batch does, as the whitelist entry states it. */
private const val UR_MEANING = "Uniswap Universal Router: run a batch of swap and transfer commands in one call."

/** The Ethereum network and the tokens the batch's steps name, as the registry holds them. */
private val UR_NETWORK = NetworkEntry(
    chainId = 1L,
    name = "Ethereum",
    nativeSymbol = "ETH",
    nativeDecimals = 18,
    feeModel = FeeModel.L1,
    explorerName = "Etherscan",
    testnet = false,
    icon = "chain_ethereum",
    featured = false, kind = NetworkKind.LAYER_1, parentChainId = null,
)
private val UR_REGISTRY = Registry(
    networks = listOf(UR_NETWORK),
    tokens = listOf(
        TokenEntry(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6, icon = "token_usdc"),
        TokenEntry(1L, "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2", "WETH", "Wrapped Ether", 18),
    ),
)

/** The arguments of `execute(bytes,bytes[],uint256)`, decoded from [UR_BATCH_CALLDATA] as the sandbox decodes them. */
private val UR_DECODED = (
    AbiDecoder.decode(
        Numeric.hexStringToByteArray(UR_BATCH_CALLDATA),
        listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256")),
    ) as CallDecode.Ok
    ).params

/** The steps of the batch, read by the same code the sign flow runs. */
private val UR_STEPS = CallSteps.describe(
    UR_REGISTRY,
    1L,
    UR_V1_2,
    "0x3593564c",
    "execute(bytes,bytes[],uint256)",
    UR_SIGNER,
    BigInteger.ZERO,
    UR_DECODED,
)

/** A Universal Router batch the owner signs: its steps, the approval warning they raise, and the arguments behind Details. */
private fun urBatchSample(): Review {
    val chain = ChainId("eip155:1")
    return Review(
        title = "execute",
        chain = chain,
        network = NetworkLabel(name = "Ethereum", testnet = false, detail = "Chain ID 1"),
        summary = listOf(
            SummaryPart.Text("Calls execute on "),
            SummaryPart.Counterparty(UR_V1_2),
            SummaryPart.Text(", which the signed list approves."),
        ),
        facts = sampleNativeReview.facts,
        sections = listOf(
            transactionSection(to = "Contract", target = UR_V1_2, function = "execute(bytes,bytes[],uint256)", chain = chain, signer = UR_SIGNER),
            ReviewSection(
                "Arguments",
                listOf(ReviewRow("Approved Meaning", DisplayValue.Text(UR_MEANING), null)) +
                    UR_DECODED.flatMap { AbiRows.of(it) }.map { (label, value) -> ReviewRow(label, DisplayValue.Text(value), null) },
            ),
            ReviewSection("Steps", UR_STEPS?.lines.orEmpty().map { ReviewRow(it, null, null) }, SectionStyle.Steps),
        ),
        warnings = buildList {
            add(approvedCallWarning(UR_MEANING))
            UR_STEPS?.warnings?.forEach { add(Warning(Danger.CAUTION, "evm.steps", it)) }
        },
        coverage = sampleNativeReview.coverage,
    )
}

/** An account other than [UR_SIGNER], which the samples below pay, so their review has a Recipient row and their steps a grouped address. */
private const val OTHER_ACCOUNT = "0x1593d3987a6c4d8b0e2f5a9c7b3e1d4f3ea25343"

/**
 * [UR_BATCH_CALLDATA] with its last step, the unwrap, paying [OTHER_ACCOUNT] and not the sender. The recipient is the first of the two
 * words that end the input, and the minimum amount is the second.
 */
private val UR_BATCH_PAYING_OTHER =
    UR_BATCH_CALLDATA.dropLast(128) + OTHER_ACCOUNT.removePrefix("0x").padStart(64, '0') + UR_BATCH_CALLDATA.takeLast(64)

private const val AAVE_POOL = "0x87870Bca3F3fD6335C3F4ce8392D69350B4fA4E2"
private const val USDC = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"

/** `supply(address,uint256,address,uint16)` of 2,500 USDC to Aave V3 on behalf of [OTHER_ACCOUNT]. */
private val AAVE_SUPPLY_CALLDATA = "0x617ba037" +
    USDC.removePrefix("0x").padStart(64, '0') +
    BigInteger.valueOf(2_500_000_000L).toString(16).padStart(64, '0') +
    OTHER_ACCOUNT.removePrefix("0x").padStart(64, '0') +
    "0".repeat(64)

/** 0.001 ETH, which [UR_WRAP_TO_ROUTER_CALLDATA] wraps and its transaction sends. */
private val WRAPPED_WEI = BigInteger.TEN.pow(15)

/** `execute(bytes,bytes[],uint256)` with the one command WRAP_ETH (0x0b) of [WRAPPED_WEI] to the router itself (the recipient flag 0x…02). */
private val UR_WRAP_TO_ROUTER_CALLDATA = "0x3593564c" +
    listOf(0x60L, 0xa0L, 1_900_000_000L, 1L).joinToString("") { it.toString(16).padStart(64, '0') } +
    "0b".padEnd(64, '0') +
    listOf(1L, 0x20L, 0x40L, 2L).joinToString("") { it.toString(16).padStart(64, '0') } +
    WRAPPED_WEI.toString(16).padStart(64, '0')

/** The entries of the signed approved-contracts list for the calls above, as that list states them. */
private val APPROVED_ENTRIES = listOf(
    WhitelistEntry(
        chainId = 1L,
        contract = UR_V1_2.lowercase(),
        selector = "0x3593564c",
        signature = "execute(bytes,bytes[],uint256)",
        meaning = "Uniswap Universal Router: run a batch of swap and transfer commands in one call. " +
            "The commands and inputs are shown as raw bytes, not decoded.",
        params = listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256")),
        upgradeable = false,
    ),
    WhitelistEntry(
        chainId = 1L,
        contract = UR_V2.lowercase(),
        selector = "0x3593564c",
        signature = "execute(bytes,bytes[],uint256)",
        meaning = "Uniswap Universal Router: run a batch of swap and transfer commands in one call. " +
            "The commands and inputs are shown as raw bytes, not decoded.",
        params = listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256")),
        upgradeable = false,
    ),
    WhitelistEntry(
        chainId = 1L,
        contract = AAVE_POOL.lowercase(),
        selector = "0x617ba037",
        signature = "supply(address,uint256,address,uint16)",
        meaning = "Aave V3: deposit an asset into the pool to earn interest. It can be used as collateral.",
        proxy = ProxyBinding(implementationAddress = "0x4295fe69b3e978eb511e4558b4407ad871612fcb"),
        params = listOf(
            WhitelistParam("asset", "address"),
            WhitelistParam("amount", "uint256"),
            WhitelistParam("onBehalfOf", "address"),
            WhitelistParam("referralCode", "uint16"),
        ),
        upgradeable = true,
    ),
)

/**
 * The review the app builds for the call [calldata] to [to] on Ethereum, from a legacy transaction of [value] wei signed by [from]: the real
 * [EvmReviewBuilder] with the approved entries above (Aave is an upgradeable proxy, so the owner has chosen to warn and confirm), so its rows, fee, warnings and Recipient row are the ones the sign flow shows.
 */
internal fun realReviewOf(to: String, calldata: String, from: String = UR_SIGNER, value: BigInteger = BigInteger.ZERO): Review {
    val tx = UnsignedTx(
        type = TxType.LEGACY_EIP155,
        chainId = BigInteger.ONE,
        nonce = BigInteger.valueOf(7),
        to = to,
        value = value,
        data = calldata,
        gasLimit = BigInteger.valueOf(250_000),
        gasPrice = BigInteger.valueOf(30_000_000_000L),
        maxPriorityFeePerGas = null,
        maxFeePerGas = null,
    )
    val request = EthSignRequest(
        requestId = null,
        signData = checkNotNull(tx.encode()),
        dataType = DataType.TRANSACTION,
        chainId = 1L,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)),
        sourceFingerprint = null,
        address = null,
        origin = null,
    )
    val builder = EvmReviewBuilder(
        UR_REGISTRY.withWhitelist(APPROVED_ENTRIES),
        { data, params -> AbiDecoder.decode(data, params) },
        ProxyPolicy.WARN_AND_CONFIRM,
    )
    val result = builder.review(EvmRequestParser.parsedOf(request), from)
    return (result as? EvmReviewResult.Ok ?: error("the sample is refused: ${(result as? EvmReviewResult.Refused)?.reason}")).review
}

/** The Universal Router batch that pays [OTHER_ACCOUNT], as the app reviews it. */
internal fun urBatchPayingOtherSample(): Review = realReviewOf(UR_V1_2, UR_BATCH_PAYING_OTHER)

/** The Universal Router batch that pays the signer, as the app reviews it. */
internal fun urBatchRealSample(): Review = realReviewOf(UR_V1_2, UR_BATCH_CALLDATA)

/** The Aave V3 supply on behalf of [OTHER_ACCOUNT], as the app reviews it. */
internal fun aaveSupplySample(): Review = realReviewOf(AAVE_POOL, AAVE_SUPPLY_CALLDATA)

/** A Universal Router V2 call that wraps ETH into the router and takes nothing out, as the app reviews it: the listed-contract DANGER and its check. */
internal fun urWrapLeftInRouterSample(): Review =
    realReviewOf(Keys.toChecksumAddress(UR_V2), UR_WRAP_TO_ROUTER_CALLDATA, value = WRAPPED_WEI)

/** The last step line of [review], as the screen shows it, which a screenshot scrolls to so every step sits in view above it. */
private fun lastStep(review: Review): String =
    keepAddressesWhole(review.sections.single { it.style == SectionStyle.Steps }.rows.last().label)

/** A native transfer whose one warning has a check to tick, and few facts, so the review fits on screen with its hold off. */
private val shortWarningSample = sampleNativeReview.copy(
    facts = listOf(ReviewRow("Max Fee", DisplayValue.Text("52.5 gwei"), null)),
    warnings = listOf(
        Warning(
            Danger.CAUTION,
            "evm.registry",
            "This network is not in Lensly's registry, so Lensly cannot check its coin or decimals.",
            acknowledge = "I have checked the chain ID and the contract.",
        ),
    ),
)

/** The Monad Testnet chain of the native sample, which the whitelisted and nested samples share. */
private val MONAD_CHAIN = sampleNativeReview.chain

/**
 * The Transaction section of a sample call: the signer, the [to] row, the function, the type and the nonce. [extra] rows sit before the type.
 */
private fun transactionSection(
    to: String,
    target: String,
    function: String,
    chain: ChainId = MONAD_CHAIN,
    signer: String = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F",
    extra: List<ReviewRow> = emptyList(),
): ReviewSection = ReviewSection(
    "Transaction",
    buildList {
        add(ReviewRow("From", DisplayValue.Address(chain, signer), null))
        add(ReviewRow(to, DisplayValue.Address(chain, target), null))
        add(ReviewRow("Function", DisplayValue.Text(function), null))
        addAll(extra)
        add(ReviewRow("Transaction Type", DisplayValue.Text("EIP-1559"), null))
        add(ReviewRow("Nonce", DisplayValue.Number(BigInteger.valueOf(42)), null))
    },
)

/** The warning on a call the whitelist approves, with the check the owner ticks for it. */
private fun approvedCallWarning(meaning: String): Warning = Warning(
    Danger.CAUTION,
    "evm.whitelisted-call",
    "Lensly cannot read this call. The signed list approves it: $meaning",
    acknowledge = "I have read what this call is approved to do.",
)

/** The warning on a whitelisted proxy under Warn and confirm, with the check the owner ticks for it. */
private fun upgradeWarning(): Warning = Warning(
    Danger.DANGER,
    "evm.proxy",
    "This contract is an upgradeable proxy. Lensly cannot confirm offline that its code is still the version the signed list approves.",
    acknowledge = "I accept that this proxy's code cannot be checked offline.",
)

/**
 * [snapshotSettled] for a review that scrolls first: the same 720 x 1600 px window at 280 dpi, then a few frames so
 * measured sizes settle, then the review scrolls to the node whose text is [label]. The review is a plain vertical
 * scroll, which Compose's performScrollToNode does not support, so this scrolls the node itself into view.
 */
private fun ComposeContentTestRule.snapshotScrolled(name: String, label: String, content: @Composable () -> Unit) {
    mainClock.autoAdvance = false
    setContent {
        CompositionLocalProvider(LocalDensity provides Density(REVIEW_DENSITY)) {
            LumenTheme {
                Box(
                    modifier = Modifier
                        .testTag(REVIEW_TAG)
                        .requiredSize(
                            width = (720f / REVIEW_DENSITY).dp,
                            height = (1600f / REVIEW_DENSITY).dp,
                        )
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    content()
                }
            }
        }
    }
    repeat(REVIEW_FRAMES) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }
    // performScrollTo applies the scroll through the frame clock, so the clock must advance while it runs.
    mainClock.autoAdvance = true
    onNodeWithText(label).performScrollTo()
    waitForIdle()
    mainClock.autoAdvance = false
    repeat(REVIEW_FRAMES) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }
    waitForIdle()
    onNodeWithTag(REVIEW_TAG).captureRoboImage(filePath = "$SCREENSHOT_DIR/$name.png")
}

private const val REVIEW_TAG = "lensly-scrolled-review"
private const val REVIEW_DENSITY = 1.75f

/** Frames to run before a settled capture, the same count [snapshotSettled] runs. */
private const val REVIEW_FRAMES = 6

/** The token list that names USDC as the bundled list does, so the Solana reviews name the token as the app shows it. */
private val SOLANA_USDC_TOKENS = SolanaTokenList.parse(
    """{"tokens": [{"mint": "${SolanaSplFixtures.USDC}", "symbol": "USDC", "name": "USD Coin", "decimals": 6}]}""",
)

/** The Solana review of the SPL vector [name] for account 0, whose fee payer is that account, checked against [tokens]. */
private fun solanaReviewOf(name: String, tokens: SolanaTokenList): SolanaRequestReview {
    val request = SolSignRequest(
        requestId = null,
        signData = SolanaSplFixtures[name],
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = null,
        address = null,
        origin = null,
        signType = SolSignType.TRANSACTION,
    )
    val checked = SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaSplFixtures.PAYER)), tokens)
    return (checked as SolanaRequestCheck.Result.Ok).review
}

/** The account that signs the approved cancel frame lensly-eth (#2807): PulsarNova in wallet Air 1. */
private val CANCEL_SIGNER = SigningAccount(
    name = "PulsarNova",
    walletName = "Air 1",
    address = Keys.toChecksumAddress("0x102030405060708090112131415161718191122d"),
)

/**
 * The cancel of nonce 41 that the approved frame lensly-eth draws (#2807): an EIP-1559 transaction of 0 ETH and no calldata from
 * [CANCEL_SIGNER] to itself, with the frame's fee, as the real [EvmReviewBuilder] reviews it.
 */
private fun cancelEthSample(): Review {
    val tx = UnsignedTx(
        type = TxType.EIP1559,
        chainId = BigInteger.ONE,
        nonce = BigInteger.valueOf(41),
        to = CANCEL_SIGNER.address,
        value = BigInteger.ZERO,
        data = "0x",
        gasLimit = BigInteger.valueOf(21_000),
        gasPrice = null,
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        maxFeePerGas = BigInteger.valueOf(14_000_000_000L),
    )
    val request = EthSignRequest(
        requestId = null,
        signData = checkNotNull(tx.encode()),
        dataType = DataType.TYPED_TRANSACTION,
        chainId = 1L,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)),
        sourceFingerprint = null,
        address = null,
        origin = null,
    )
    val builder = EvmReviewBuilder(UR_REGISTRY, { data, params -> AbiDecoder.decode(data, params) })
    val result = builder.review(EvmRequestParser.parsedOf(request), CANCEL_SIGNER.address)
    return (result as? EvmReviewResult.Ok ?: error("the sample is refused: ${(result as? EvmReviewResult.Refused)?.reason}")).review
}

/**
 * The send that the approved frame presign-lensly draws (#2806): 4.85 ETH at nonce 41 from [CANCEL_SIGNER], as the real [EvmReviewBuilder] reviews
 * it, with its cancel at 14 gwei shown as the sign pipeline shows it.
 */
private fun presignSample(): Review {
    val send = UnsignedTx(
        type = TxType.EIP1559,
        chainId = BigInteger.ONE,
        nonce = BigInteger.valueOf(41),
        to = Keys.toChecksumAddress("0x9f8f72aa9304c8b593d555f12ef6589cc3a579a2"),
        value = BigInteger("4850000000000000000"),
        data = "0x",
        gasLimit = BigInteger.valueOf(21_000),
        gasPrice = null,
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
    )
    val cancel = send.copy(
        to = CANCEL_SIGNER.address,
        value = BigInteger.ZERO,
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        maxFeePerGas = BigInteger.valueOf(14_000_000_000L),
    )
    val request = EthSignRequest(
        requestId = null,
        signData = checkNotNull(send.encode()),
        dataType = DataType.TYPED_TRANSACTION,
        chainId = 1L,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)),
        sourceFingerprint = null,
        address = null,
        origin = null,
    )
    val builder = EvmReviewBuilder(UR_REGISTRY, { data, params -> AbiDecoder.decode(data, params) })
    val result = builder.review(EvmRequestParser.parsedOf(request), CANCEL_SIGNER.address)
    val review = (result as? EvmReviewResult.Ok ?: error("the sample is refused: ${(result as? EvmReviewResult.Refused)?.reason}")).review
    return CancelShape.shownIn(review, cancel, CANCEL_SIGNER.name, UR_NETWORK)
}

/** The cancel review as the approved frame lensly-eth draws it: PulsarNova, an account of this device, signs it. */
@Composable
private fun CancelReviewScreen(review: Review, signsBoth: Boolean = false) {
    ReviewScreen(
        review = review,
        signer = CANCEL_SIGNER,
        // The app names every account of this device, so the From and To rows of a cancel name the signing account.
        addressNotes = mapOf(
            addressKeyOf(CANCEL_SIGNER.address) to AddressNotes(InternalAccount(displayName = null, autoName = "PulsarNova", label = null), entry = null),
        ),
        addressChain = EVM_FAMILY,
        onApprove = {},
        onReject = {},
        networks = EVM_NETWORKS,
        signsBoth = signsBoth,
    )
}

/**
 * The account that signs the approved cancel frame lensly-btc (#2807): Savings in wallet Air 1, a Native Segwit account on mainnet. Its
 * addresses are the first receive and change addresses of the BIP84 test vector, since the frame's are drawn, not derived.
 */
private val CANCEL_BTC_SIGNER = SigningAccount(name = "Savings", walletName = "Air 1", address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
private const val CANCEL_BTC_CHANGE = "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el"

/**
 * The cancel that the approved frame lensly-btc draws (#2807): two coins of the account, 0.5 and 0.25 BTC, back to its own change in one output,
 * less a fee of 3916 sats at 22 sat/vB. The signer marks that output as the account's change once it has derived its script.
 */
private fun cancelBtcSample(): Review =
    bitcoinReviewOf(cancelBtcReview(), BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, CANCEL_BTC_SIGNER.address)

/** The script of a mainnet [address], with the address it pays. */
private fun btcPaid(address: String) =
    BtcOutputScript.of(ByteVector(Script.write(Bitcoin.addressToPublicKeyScript(Chain.Mainnet.chainHash, address).right!!)), Chain.Mainnet.chainHash)

/** Coin [index] of [CANCEL_BTC_SIGNER], worth [sats], at its receive address [index]. */
private fun btcCoin(index: Int, sats: Long) = BtcReviewInput(
    index = index,
    outPoint = OutPoint(TxHash(ByteVector32(ByteArray(32) { (index + 1).toByte() })), 0L),
    amountSats = sats,
    amountVerified = true,
    ownerPath = KeyPath("m/84'/0'/0'/0/$index"),
    sequence = 0xFFFFFFFDL,
    spentScript = btcPaid(CANCEL_BTC_SIGNER.address),
)

/** The signer's review of the cancel of the frames lensly-btc (#2807) and presign-btc (#2806). */
private fun cancelBtcReview() = BtcReview(
    inputPolicy = InputVerificationPolicy.STRICT,
    inputs = listOf(btcCoin(0, 50_000_000L), btcCoin(1, 25_000_000L)),
    outputs = listOf(BtcReviewOutput(0, btcPaid(CANCEL_BTC_CHANGE), 74_996_084L, isOwnChange = true, changeIndex = 0)),
    feeSats = 3_916L,
    requiresConfirmation = false,
    estimatedVsize = 178L,
    lockTime = 0L,
)

/** The recipient of the send that the approved frame presign-btc draws. The frame's address is drawn, so a valid mainnet address stands in. */
private const val PRESIGN_BTC_RECIPIENT = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"

/**
 * The send that the approved frame presign-btc draws (#2806): 0.73 BTC from the same two coins as [cancelBtcReview], with 0.01999373 BTC back to
 * the account's change, at 627 sats and 3 sat/vB, and its cancel shown as the sign ports show it.
 */
private fun presignBtcSample(): Review {
    val send = BtcReview(
        inputPolicy = InputVerificationPolicy.STRICT,
        inputs = listOf(btcCoin(0, 50_000_000L), btcCoin(1, 25_000_000L)),
        outputs = listOf(
            BtcReviewOutput(0, btcPaid(PRESIGN_BTC_RECIPIENT), 73_000_000L, isOwnChange = false, changeIndex = null),
            BtcReviewOutput(1, btcPaid(CANCEL_BTC_CHANGE), 1_999_373L, isOwnChange = true, changeIndex = 0),
        ),
        feeSats = 627L,
        requiresConfirmation = false,
        estimatedVsize = 209L,
        lockTime = 0L,
    )
    val review = bitcoinReviewOf(send, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, CANCEL_BTC_SIGNER.address)
    return BtcCancelShape.shownIn(review, cancelBtcReview(), CANCEL_BTC_SIGNER.name)
}

/** The Bitcoin cancel review as the approved frame lensly-btc draws it: the app names the account's receive and change addresses Savings. */
@Composable
private fun CancelBtcReviewScreen(review: Review = cancelBtcSample(), signsBoth: Boolean = false) {
    val savings = AddressNotes(InternalAccount(displayName = null, autoName = "Savings", label = null), entry = null)
    ReviewScreen(
        review = review,
        signer = CANCEL_BTC_SIGNER,
        addressNotes = mapOf(addressKeyOf(CANCEL_BTC_SIGNER.address) to savings, addressKeyOf(CANCEL_BTC_CHANGE) to savings),
        addressChain = BITCOIN_FAMILY,
        onApprove = {},
        onReject = {},
        signsBoth = signsBoth,
    )
}

/** The account that signs the cancel frame lensly-algo (#2798): Algo 0 in wallet Air 1, at the address of the Algorand SDK vectors' sender. */
private val CANCEL_ALGO_SIGNER = SigningAccount(name = "Algo 0", walletName = "Air 1", address = AlgoAddress.encode(hexOf("7491ae7345271b581e36e46aba59dd0179b9bd1467c72e3c660fc8c2bd2c6538")))

/**
 * The cancel that the approved frame lensly-algo draws (#2798), as the real [AlgorandRequestCheck] reviews it: 0 ALGO from the account to itself
 * on mainnet, at a fee of 0.01 ALGO, in the frame's rounds, with a lease whose base64 starts as the frame's (K7f2 Qm9x).
 */
private fun cancelAlgoSample(): Review = algoReviewOf(cancelAlgoTxn()).algorandReview()

/** The cancel of the frames lensly-algo and presign-algo: 0 ALGO from [CANCEL_ALGO_SIGNER] to itself, at 0.01 ALGO, in the frames' lease and rounds. */
private fun cancelAlgoTxn(): Payment {
    val signer = AlgoAddress.decode(CANCEL_ALGO_SIGNER.address)
    val network = AlgorandNetwork.MAINNET
    return Payment(
        sender = signer,
        fee = 10_000UL,
        firstValid = 47_811_340UL,
        lastValid = 47_812_340UL,
        genesisId = network.genesisId,
        genesisHash = network.genesisHash,
        note = ByteArray(0),
        lease = hexOf("2bb7f6426f71") + ByteArray(26) { 0x11 },
        group = null,
        rekeyTo = null,
        receiver = signer,
        amount = 0UL,
        closeTo = null,
    )
}

/** [txn] as the real [AlgorandRequestCheck] reviews it for account 0, [CANCEL_ALGO_SIGNER]. */
private fun algoReviewOf(txn: Payment): AlgorandRequestReview {
    val checked = AlgorandRequestCheck.checkSigner(AlgoTxnEncoder.encodePayment(txn), 0, AlgoAddress.decode(CANCEL_ALGO_SIGNER.address))
    return assertIs<AlgorandRequestCheck.Result.Ok>(checked).review
}

/** The receiver of the send the approved frame presign-algo draws: the Algorand SDK vectors' receiver (the frame's address is drawn, not derived). */
private const val PRESIGN_ALGO_RECIPIENT = "c11dff7e9149041e8555aa0fccb8226f48731d74ec4507c43213e1b705f5615d"

/**
 * The send that the approved frame presign-algo draws (#2806): 18,000 ALGO from [CANCEL_ALGO_SIGNER] at the minimum fee, in the lease and rounds of
 * its cancel ([cancelAlgoTxn]), as the real [AlgorandRequestCheck] reviews both, shown as the sign ports show them.
 */
private fun presignAlgoSample(): Review {
    val cancelTxn = cancelAlgoTxn()
    val send = algoReviewOf(cancelTxn.copy(receiver = hexOf(PRESIGN_ALGO_RECIPIENT), amount = 18_000_000_000UL, fee = 1_000UL))
    val cancel = checkNotNull(AlgorandCancelShape.of(send, algoReviewOf(cancelTxn)))
    return AlgorandCancelShape.shownIn(send.algorandReview(), cancel, CANCEL_ALGO_SIGNER.name)
}

private fun hexOf(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** The Algorand cancel review as the approved frame lensly-algo draws it: the app names the account Algo 0. */
@Composable
private fun CancelAlgoReviewScreen(review: Review = cancelAlgoSample(), signsBoth: Boolean = false) {
    ReviewScreen(
        review = review,
        signer = CANCEL_ALGO_SIGNER,
        addressNotes = mapOf(
            addressKeyOf(CANCEL_ALGO_SIGNER.address) to AddressNotes(InternalAccount(displayName = null, autoName = "Algo 0", label = null), entry = null),
        ),
        addressChain = ALGORAND_FAMILY,
        onApprove = {},
        onReject = {},
        signsBoth = signsBoth,
    )
}

/** The account that signs the approved cancel frame lensly-sol (#2807): Sol 0 in wallet Air 1, at the frame's address. */
private val CANCEL_SOL_SIGNER = SigningAccount(name = "Sol 0", walletName = "Air 1", address = "9wQdKwHVP9aWLTHvWMMSBKtMaHtmWZw1L2TosqBAVb8a")

/**
 * The cancel that the approved frame lensly-sol draws (#2807), as the real [SolanaRequestCheck] reviews it: the advance of the account's own
 * nonce account, Lumio's compute price, then 0 SOL from the account to itself.
 */
private fun cancelSolSample(): Review {
    val signer = Base58.decode(CANCEL_SOL_SIGNER.address)
    val keys = listOf(signer, SolanaNonce.accountOf(signer)) +
        listOf("11111111111111111111111111111111", "SysvarRecentB1ockHashes11111111111111111111", SolanaPriorityFee.PROGRAM).map(Base58::decode)
    val le = { size: Int -> ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN) }
    // Each instruction: its program's key index, its account indices, then its data. The System Program is key 2, the sysvar key 3.
    val instructions = listOf(
        Triple(2, listOf(1, 3, 0), le(4).putInt(4).array()),
        Triple(4, emptyList(), SolanaPriorityFee.instructionData()),
        Triple(2, listOf(0, 0), le(12).putInt(2).putLong(0L).array()),
    )
    val message = ByteArrayOutputStream().apply {
        write(byteArrayOf(1, 0, 3))
        write(keys.size)
        keys.forEach { write(it) }
        write(ByteArray(32) { 7 })
        write(instructions.size)
        instructions.forEach { (program, accounts, data) ->
            write(program)
            write(accounts.size)
            write(accounts.map { it.toByte() }.toByteArray())
            write(data.size)
            write(data)
        }
    }.toByteArray()
    val request = SolSignRequest(
        requestId = null,
        signData = message,
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = null,
        address = null,
        origin = null,
        signType = SolSignType.TRANSACTION,
    )
    return assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(signer))).review.toReview()
}

/** The recipient of the send that the approved frame presign-sol draws. */
private const val PRESIGN_SOL_RECIPIENT = "4Nd1aNSTVAdHGB5BWaTNzFS8oQ8zBiBNggZY6CEGDB4T"

/**
 * The send that the approved frame presign-sol draws (#2806): 2,400 SOL from [CANCEL_SOL_SIGNER] at its durable nonce, with Lumio's compute price,
 * and its cancel at 100000 lamports of priority fee, as the real [SolanaRequestCheck] reviews both, shown as the sign ports show them.
 */
private fun presignSolSample(): Review {
    val signer = Base58.decode(CANCEL_SOL_SIGNER.address)
    val nonceValue = ByteArray(32) { 7 }
    fun reviewOf(message: ByteArray): SolanaRequestReview {
        val request = SolSignRequest(
            requestId = null,
            signData = message,
            derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
            sourceFingerprint = null,
            address = null,
            origin = null,
            signType = SolSignType.TRANSACTION,
        )
        return assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(signer))).review
    }
    val send = reviewOf(SolanaRequestFixtures.nonceSend(signer, Base58.decode(PRESIGN_SOL_RECIPIENT), 2_400_000_000_000L, nonceValue))
    val cancel = checkNotNull(SolanaCancelShape.of(send, reviewOf(SolanaRequestFixtures.nonceCancel(signer, nonceValue))))
    return SolanaCancelShape.shownIn(send.toReview(), cancel, CANCEL_SOL_SIGNER.name)
}

/** The Solana cancel review as the approved frame lensly-sol draws it: the app names the account Sol 0. */
@Composable
private fun CancelSolReviewScreen(review: Review = cancelSolSample(), signsBoth: Boolean = false) {
    ReviewScreen(
        review = review,
        signer = CANCEL_SOL_SIGNER,
        addressNotes = mapOf(
            addressKeyOf(CANCEL_SOL_SIGNER.address) to AddressNotes(InternalAccount(displayName = null, autoName = "Sol 0", label = null), entry = null),
        ),
        addressChain = SOLANA_FAMILY,
        onApprove = {},
        onReject = {},
        signsBoth = signsBoth,
    )
}

/** The account that signs the typed-data frames, whose address the From row shows. */
private const val TYPED_SIGNER = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb"

/** The account the approved typed-data frames name: account Preview 0 in wallet Preview. */
private val TYPED_EVM_SIGNER = SigningAccount(name = "Preview 0", walletName = "Preview", address = TYPED_SIGNER)

private const val TYPED_DOMAIN_TYPES = """{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
    """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}"""

/** The approved EIP-712 Batch (#1855): a domain named Sample Batch, an empty `items` array, two amounts and a deadline. */
private val BATCH_JSON = """{"types":{"EIP712Domain":[$TYPED_DOMAIN_TYPES],""" +
    """"Batch":[{"name":"owner","type":"address"},{"name":"items","type":"uint256[]"},{"name":"amounts","type":"uint256[]"},""" +
    """{"name":"deadline","type":"uint256"}]},"primaryType":"Batch",""" +
    """"domain":{"name":"Sample Batch","version":"1","chainId":1,"verifyingContract":"0x1111111111111111111111111111111111111111"},""" +
    """"message":{"owner":"$TYPED_SIGNER","items":[],"amounts":["25000000","1000000"],"deadline":"1900000000"}}"""

/** A USDC ERC-2612 Permit with a deadline of 1900000000 (17 Mar 2030, 17:46:40 UTC), the Deadline row of the approved strip (#1997 O1). */
private val PERMIT_JSON = """{"types":{"EIP712Domain":[$TYPED_DOMAIN_TYPES],""" +
    """"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
    """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"Permit",""" +
    """"domain":{"name":"USD Coin","version":"2","chainId":1,"verifyingContract":"$USDC"},""" +
    """"message":{"owner":"$TYPED_SIGNER","spender":"0x1111111111111111111111111111111111111111","value":"1000000","nonce":"0",""" +
    """"deadline":"1900000000"}}"""

/** A Hyperliquid withdrawal whose destination is the address of the approved strip, unchanged (#1997 O2). */
private val HYPERLIQUID_DESTINATION_JSON = """{"types":{"HyperliquidTransaction:Withdraw":[{"name":"hyperliquidChain","type":"string"},""" +
    """{"name":"destination","type":"string"},{"name":"amount","type":"string"},{"name":"time","type":"uint64"}],""" +
    """"EIP712Domain":[$TYPED_DOMAIN_TYPES]},"primaryType":"HyperliquidTransaction:Withdraw",""" +
    """"domain":{"name":"HyperliquidSignTransaction","version":"1","chainId":421614,"verifyingContract":"0x0000000000000000000000000000000000000000"},""" +
    """"message":{"type":"withdraw3","destination":"0xabcdef0123456789abcdef0123456789abcdef01","amount":"1","time":1687816341423,""" +
    """"signatureChainId":"0x66eee","hyperliquidChain":"Mainnet"}}"""

/** A message with a memo that is printable text and a tag that holds one non-printable character (#2055 O3). */
private val NON_PRINTABLE_JSON = """{"types":{"Note":[{"name":"memo","type":"string"},{"name":"tag","type":"string"}]},""" +
    """"primaryType":"Note","domain":{"name":"Shop","chainId":1},""" +
    """"message":{"memo":"0x01 (not printable)","tag":"\u0001"}}"""

/** The review the app builds for the typed data [json] signed by [TYPED_SIGNER] on [chainId]: the real [EvmReviewBuilder]. */
private fun typedReviewOf(json: String, chainId: Long = 1L): Review {
    val request = EthSignRequest(
        requestId = null,
        signData = json.toByteArray(Charsets.UTF_8),
        dataType = DataType.TYPED_DATA,
        chainId = chainId,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)),
        sourceFingerprint = null,
        address = null,
        origin = null,
    )
    val builder = EvmReviewBuilder(UR_REGISTRY, { data, params -> AbiDecoder.decode(data, params) }, ProxyPolicy.WARN_AND_CONFIRM)
    val result = builder.review(EvmRequestParser.parsedOf(request), TYPED_SIGNER, derivationPath = "m/44'/60'/0'/0/0")
    return (result as? EvmReviewResult.Ok ?: error("the sample is refused: ${(result as? EvmReviewResult.Refused)?.reason}")).review
}

/** The EVM review of a typed-data message as the approved frames draw it: the account Preview 0 signs it, and no Address Book entry names it. */
@Composable
private fun TypedReviewScreen(review: Review) {
    ReviewScreen(
        review = review,
        signer = TYPED_EVM_SIGNER,
        addressNotes = emptyMap(),
        addressChain = EVM_FAMILY,
        onApprove = {},
        onReject = {},
        networks = EVM_NETWORKS,
    )
}

/** [review] reduced to the rows labelled [labels] in section [heading], as the approved row strips show only those rows. */
private fun rowsOf(review: Review, heading: String, vararg labels: String): Review {
    val section = review.sections.single { it.heading == heading }
    return review.copy(
        summary = emptyList(),
        facts = emptyList(),
        warnings = emptyList(),
        sections = listOf(section.copy(rows = section.rows.filter { it.label in labels })),
    )
}

/** Runs [action] with the frame clock advancing, since a scroll gesture applies through it, then stops the clock again. */
private fun ComposeContentTestRule.withClock(action: ComposeContentTestRule.() -> Unit) {
    mainClock.autoAdvance = true
    action()
    waitForIdle()
    mainClock.autoAdvance = false
}

/** Scrolls the review to its end, where the approved End frame shows the last row and an enabled Hold to Sign. */
private fun ComposeContentTestRule.scrollToEnd() {
    repeat(ALIGN_STEPS) {
        onNodeWithTag(REVIEW_TAG).performTouchInput { swipeUp(startY = height * 0.5f, endY = height * 0.05f, durationMillis = 300) }
        waitForIdle()
    }
}

private const val ALIGN_STEPS = 6

/**
 * Scrolls the review so the row or heading labelled [label] sits at the top edge of the scroll area, as the approved Domain frames show it.
 * [performScrollTo] alone bottom-aligns the row, so this scrolls by the measured gap in one exact [SemanticsActions.ScrollBy], which leaves no
 * fling to overshoot. It fails if the row still sits more than 4 dp from the top edge.
 */
private fun ComposeContentTestRule.scrollToTop(label: String) {
    onNodeWithText(label).performScrollTo()
    waitForIdle()
    val scroll = onNode(hasScrollAction())
    fun gap(): Float = onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top - scroll.fetchSemanticsNode().boundsInRoot.top
    scroll.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, gap()) }
    waitForIdle()
    val residual = gap()
    check(residual in -4f * REVIEW_DENSITY..4f * REVIEW_DENSITY) {
        "$label sits ${residual / REVIEW_DENSITY} dp from the top edge of the scroll area"
    }
}

/**
 * Scrolls the review to the list's end, where the real list clamps, and asserts that the list is there and [label] is fully visible.
 * The approved normal Domain frames scroll past the end of the list, so their heading cannot reach the top edge (see the PR's differences).
 */
private fun ComposeContentTestRule.scrollToEndShowing(label: String) {
    onNodeWithText(label).performScrollTo()
    waitForIdle()
    val scroll = onNode(hasScrollAction())
    val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
    scroll.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, range.maxValue() - range.value()) }
    waitForIdle()
    val atEnd = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
    check(atEnd.maxValue() - atEnd.value() <= 0.5f) { "the list stops at ${atEnd.value()} of ${atEnd.maxValue()}, not at its end" }
    val viewport = scroll.fetchSemanticsNode().boundsInRoot
    val heading = onNodeWithText(label).fetchSemanticsNode().boundsInRoot
    check(heading.top >= viewport.top && heading.bottom <= viewport.bottom) { "$label is not fully visible in the scroll area" }
}

/** The size of a review frame at the phone's width, 720 x 1600 px, as [snapshotScrolled] draws it. */
internal val REVIEW_FRAME = DpSize((720f / REVIEW_DENSITY).dp, (1600f / REVIEW_DENSITY).dp)

/**
 * A review frame like [snapshotScrolled]'s, but of [frame] at [fontScale], with the vault lock in its top bar, as the approved frames of
 * 2026-12-11 show it. [scroll] runs once the entrance has settled, and the frame is captured after it.
 */
internal fun ComposeContentTestRule.snapshotFramed(
    name: String,
    frame: DpSize,
    fontScale: Float,
    scroll: ComposeContentTestRule.() -> Unit,
    content: @Composable () -> Unit,
) {
    mainClock.autoAdvance = false
    setContent {
        CompositionLocalProvider(LocalDensity provides Density(REVIEW_DENSITY, fontScale)) {
            LumenTheme {
                Box(
                    modifier = Modifier
                        .testTag(REVIEW_TAG)
                        .requiredSize(width = frame.width, height = frame.height)
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    CompositionLocalProvider(LocalVaultLock provides {}) { content() }
                }
            }
        }
    }
    repeat(REVIEW_FRAMES) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }
    scroll()
    repeat(REVIEW_FRAMES) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }
    waitForIdle()
    onNodeWithTag(REVIEW_TAG).captureRoboImage(filePath = "$SCREENSHOT_DIR/$name.png")
}

/** A typed-data review frame at the stress size: 360 dp wide at font scale 1.3, with [scroll] run before the capture. */
private fun ComposeContentTestRule.snapshotStressWith(name: String, scroll: ComposeContentTestRule.() -> Unit, content: @Composable () -> Unit) =
    snapshotFramed(name, DpSize(360.dp, 800.dp), 1.3f, scroll, content)

/**
 * A typed-data review frame at the stress size: 360 dp wide at font scale 1.3, scrolled so the row labelled [label] is in view. A null
 * [label] keeps the top of the review.
 */
private fun ComposeContentTestRule.snapshotStress(name: String, label: String?, content: @Composable () -> Unit) =
    snapshotStressWith(name, { if (label != null) withClock { onNodeWithText(label).performScrollTo() } }, content)

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun reviewNativeTransfer() = compose.snapshotSettled("tx_review_native") {
        EvmReviewScreen(review = sampleNativeReview)
    }

    @Test
    fun reviewMoveToHyperCore() = compose.snapshotSettled("tx_review_move_to_hypercore") {
        EvmReviewScreen(review = hyperCoreMoveSample)
    }

    @Test
    fun reviewMoveToHyperEvm() = compose.snapshotSettled("tx_review_move_to_hyperevm") {
        EvmReviewScreen(review = hyperEvmMoveSample)
    }

    @Test
    fun reviewSolanaSplTransferChecked() = compose.snapshotScrolled("solana_spl_transfer_checked", label = "Priority Fee") {
        CompositionLocalProvider(LocalVaultLock provides {}) {
            ReviewScreen(review = solanaReviewOf("spl-usdc-first-transfer", SOLANA_USDC_TOKENS).toReview(), signer = SAMPLE_SIGNER, addressNotes = emptyMap(), addressChain = SOLANA_FAMILY, onApprove = {}, onReject = {})
        }
    }

    @Test
    fun reviewSolanaUnknownProgram() = compose.snapshotScrolled(
        "solana_spl_unknown_program",
        label = solanaWarningText(SolanaWarning.UNKNOWN_PROGRAM),
    ) {
        CompositionLocalProvider(LocalVaultLock provides {}) {
            ReviewScreen(review = solanaReviewOf("spl-unknown-program-usdc", SOLANA_USDC_TOKENS).toReview(), signer = SAMPLE_SIGNER, addressNotes = emptyMap(), addressChain = SOLANA_FAMILY, onApprove = {}, onReject = {})
        }
    }

    @Test
    fun reviewSolanaPlainTransfer() = compose.snapshotScrolled(
        "solana_plain_transfer",
        label = solanaWarningText(SolanaWarning.DECIMALS_UNKNOWN),
    ) {
        CompositionLocalProvider(LocalVaultLock provides {}) {
            ReviewScreen(review = solanaReviewOf("spl-transfer-plain", SOLANA_USDC_TOKENS).toReview(), signer = SAMPLE_SIGNER, addressNotes = emptyMap(), addressChain = SOLANA_FAMILY, onApprove = {}, onReject = {})
        }
    }

    @Test
    fun reviewWhitelistedCall() = compose.snapshotSettled("tx_review_whitelisted") {
        EvmReviewScreen(review = whitelistedSample())
    }

    @Test
    fun reviewWhitelistedProxyUnderWarnAndConfirm() = compose.snapshotSettled("tx_review_whitelisted_proxy") {
        EvmReviewScreen(review = whitelistedSample(ProxyBinding(implementationAddress = IMPLEMENTATION)))
    }

    @Test
    fun reviewWhitelistedParams() = compose.snapshotScrolled("tx_review_whitelisted_params", "to (address)") {
        // The arguments are scrolled to their last row, which leaves every argument in view above it.
        EvmReviewScreen(review = whitelistedSample())
    }

    @Test
    fun refusedProxyUnderBindToImplementation() = compose.snapshot("sign_refused_proxy") {
        SignRefusedScreen(
            reason = "This contract is an upgradeable proxy. Lensly cannot confirm offline that its code is still the approved " +
                "version, so your Proxy Policy refuses it.",
            onDone = {},
            networks = EVM_NETWORKS,
            rows = undecodedCallRows(
                target = SWAP_CONTRACT,
                networkName = "Monad Testnet",
                chainId = 10143L,
                value = "0 MON",
                selector = "7acb7757",
                words = listOf("0".repeat(63) + "a"),
                proxy = ProxyBinding(implementationAddress = IMPLEMENTATION),
            ),
        )
    }

    @Test
    fun reviewUniversalRouterBatchShowsItsSteps() = compose.snapshotScrolled(
        "tx_review_ur_steps",
        // Scrolling to the last step brings all three steps into view above it, and the arguments sit above them in the review.
        "Unwrap all WETH the router holds → ETH for you (at least 4.491011881166149117 WETH)",
    ) {
        EvmReviewScreen(review = urBatchSample())
    }

    @Test
    fun reviewUniversalRouterBatchPayingAnotherAccount() = compose.snapshotScrolled(
        "tx_review_ur_steps_other",
        lastStep(urBatchPayingOtherSample()),
    ) {
        EvmReviewScreen(review = urBatchPayingOtherSample())
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun reviewUniversalRouterBatchPayingAnotherAccountNight() = compose.snapshotScrolled(
        "tx_review_ur_steps_other_night",
        lastStep(urBatchPayingOtherSample()),
    ) {
        EvmReviewScreen(review = urBatchPayingOtherSample())
    }

    @Test
    fun reviewAaveSupplyForAnotherAccount() = compose.snapshotScrolled("tx_review_aave_supply", lastStep(aaveSupplySample())) {
        EvmReviewScreen(review = aaveSupplySample())
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun reviewAaveSupplyForAnotherAccountNight() = compose.snapshotScrolled("tx_review_aave_supply_night", lastStep(aaveSupplySample())) {
        EvmReviewScreen(review = aaveSupplySample())
    }

    @Test
    fun reviewRouterCallThatCanLeaveEthInTheRouter() = compose.snapshotSettled("tx_review_router_leftover") {
        EvmReviewScreen(review = urWrapLeftInRouterSample())
    }

    @Test
    fun reviewNestedCalls() = compose.snapshotScrolled("tx_review_nested", "Approved Meaning") {
        // The review is scrolled to the whitelisted call inside the batch, so the calls above it sit in view, indented by level.
        EvmReviewScreen(review = nestedSample())
    }

    @Test
    fun reviewOutsideRegistry() = compose.snapshotSettled("tx_review_outside_registry") {
        EvmReviewScreen(review = sampleUnknownChainReview)
    }

    @Test
    fun reviewPersonalMessage() = compose.snapshotSettled("tx_review_message") {
        EvmReviewScreen(review = sampleMessageReview)
    }

    @Test
    fun reviewWithACheckOwedIsBlockedUntilItIsTicked() = compose.snapshotSettled("tx_review_blocked") {
        // The review fits on screen, yet Hold to sign is off until the check under its warning is ticked.
        EvmReviewScreen(review = shortWarningSample)
    }

    @Test
    fun refused() = compose.snapshot("sign_refused") {
        SignRefusedScreen(
            reason = "Chain ID mismatch. The request targets chain 1, but this vault is set to chain 10143.",
            onDone = {},
        )
    }

    /** A request of a type no installed app reads, as a newer Lumio sends one. The sign flow shows its plain sentence. */
    @Test
    fun refusedUnknownRequest() = compose.snapshotUnknownRequestRefusal("sign_refused_unknown_request")

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun refusedUnknownRequestNight() = compose.snapshotUnknownRequestRefusal("sign_refused_unknown_request_night")

    // Closing pass of #3520: each review at 200% text on a 360 dp phone, and at the phone size at night, with the vault lock in the top bar as the approved frames show it.
    @Test
    fun closingNativeLarge() = compose.snapshotFramed("tx_review_native_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = sampleNativeReview) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingNativeNight() = compose.snapshotFramed("tx_review_native_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = sampleNativeReview) }

    @Test
    fun closingOutsideLarge() = compose.snapshotFramed("tx_review_outside_registry_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = sampleUnknownChainReview) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingOutsideNight() = compose.snapshotFramed("tx_review_outside_registry_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = sampleUnknownChainReview) }

    @Test
    fun closingMessageLarge() = compose.snapshotFramed("tx_review_message_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = sampleMessageReview) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingMessageNight() = compose.snapshotFramed("tx_review_message_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = sampleMessageReview) }

    @Test
    fun closingBlockedLarge() = compose.snapshotFramed("tx_review_blocked_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = shortWarningSample) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingBlockedNight() = compose.snapshotFramed("tx_review_blocked_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = shortWarningSample) }

    @Test
    fun closingLeftoverLarge() = compose.snapshotFramed("tx_review_router_leftover_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = urWrapLeftInRouterSample()) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingLeftoverNight() = compose.snapshotFramed("tx_review_router_leftover_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = urWrapLeftInRouterSample()) }

    @Test
    fun closingListedLarge() = compose.snapshotFramed("tx_review_whitelisted_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = whitelistedSample()) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingListedNight() = compose.snapshotFramed("tx_review_whitelisted_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = whitelistedSample()) }

    @Test
    fun closingAaveLarge() = compose.snapshotFramed("tx_review_aave_supply_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = aaveSupplySample()) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingAaveNight() = compose.snapshotFramed("tx_review_aave_supply_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = aaveSupplySample()) }

    @Test
    fun closingHypercoreLarge() = compose.snapshotFramed("tx_review_move_to_hypercore_large", DpSize(360.dp, 800.dp), 2f, {}) { EvmReviewScreen(review = hyperCoreMoveSample) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingHypercoreNight() = compose.snapshotFramed("tx_review_move_to_hypercore_framed_night", REVIEW_FRAME, 1f, {}) { EvmReviewScreen(review = hyperCoreMoveSample) }

    @Test
    fun closingCancelLarge() = compose.snapshotFramed("lensly_cancel_eth_large", DpSize(360.dp, 800.dp), 2f, {}) { CancelReviewScreen(review = cancelEthSample()) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun closingCancelNight() = compose.snapshotFramed("lensly_cancel_eth_framed_night", REVIEW_FRAME, 1f, {}) { CancelReviewScreen(review = cancelEthSample()) }

    @Test
    fun closingSolanaUnknownProgramLarge() = compose.snapshotFramed("solana_spl_unknown_program_large", DpSize(360.dp, 800.dp), 2f, {}) {
        ReviewScreen(review = solanaReviewOf("spl-unknown-program-usdc", SOLANA_USDC_TOKENS).toReview(), signer = SAMPLE_SIGNER, addressNotes = emptyMap(), addressChain = SOLANA_FAMILY, onApprove = {}, onReject = {})
    }

    @Test
    fun closingRefusedUnknownRequestLarge() = compose.snapshotFramed("sign_refused_unknown_request_large", DpSize(360.dp, 800.dp), 2f, {}) {
        SignRefusedScreen(reason = unknownRequestRefusal(), onDone = {})
    }

    // The approved cancel frame lensly-eth (#2807): the real review of a cancel of nonce 41, at the phone size and at 360 dp, font 1.3.
    @Test
    fun lenslyCancelEth() = compose.snapshotFramed("lensly_cancel_eth", REVIEW_FRAME, 1f, {}) { CancelReviewScreen(review = cancelEthSample()) }

    // The approved frame presign-lensly (#2806): a send with the cancel Lensly signs with it, scrolled to the cancel's section, at the phone size and
    // at 360 dp, font 1.3.
    @Test
    fun presignLensly() = compose.snapshotFramed("presign_lensly", REVIEW_FRAME, 1f, {}) {
        CancelReviewScreen(review = presignSample(), signsBoth = true)
    }

    @Test
    fun presignLenslyEnd() = compose.snapshotFramed("presign_lensly_end", REVIEW_FRAME, 1f, { withClock { scrollToEndShowing(CancelShape.HEADING) } }) {
        CancelReviewScreen(review = presignSample(), signsBoth = true)
    }

    @Test
    fun presignLenslyStress() = compose.snapshotStressWith("presign_lensly_stress", { withClock { scrollToEnd() } }) {
        CancelReviewScreen(review = presignSample(), signsBoth = true)
    }

    // The approved frame presign-btc (#2806): a Bitcoin send with the cancel Lensly signs with it, scrolled to the cancel's section, at the phone size
    // and at 360 dp, font 1.3.
    @Test
    fun presignBtc() = compose.snapshotFramed("presign_btc", REVIEW_FRAME, 1f, {}) {
        CancelBtcReviewScreen(review = presignBtcSample(), signsBoth = true)
    }

    @Test
    fun presignBtcEnd() = compose.snapshotFramed("presign_btc_end", REVIEW_FRAME, 1f, { withClock { scrollToEndShowing(BtcCancelShape.HEADING) } }) {
        CancelBtcReviewScreen(review = presignBtcSample(), signsBoth = true)
    }

    @Test
    fun presignBtcStress() = compose.snapshotStressWith("presign_btc_stress", { withClock { scrollToEnd() } }) {
        CancelBtcReviewScreen(review = presignBtcSample(), signsBoth = true)
    }

    // The approved frame presign-sol (#2806): a Solana send with the cancel Lensly signs with it, scrolled to the cancel's section, at the phone size
    // and at 360 dp, font 1.3.
    @Test
    fun presignSol() = compose.snapshotFramed("presign_sol", REVIEW_FRAME, 1f, {}) {
        CancelSolReviewScreen(review = presignSolSample(), signsBoth = true)
    }

    @Test
    fun presignSolEnd() = compose.snapshotFramed("presign_sol_end", REVIEW_FRAME, 1f, { withClock { scrollToEndShowing(SolanaCancelShape.HEADING) } }) {
        CancelSolReviewScreen(review = presignSolSample(), signsBoth = true)
    }

    @Test
    fun presignSolStress() = compose.snapshotStressWith("presign_sol_stress", { withClock { scrollToEnd() } }) {
        CancelSolReviewScreen(review = presignSolSample(), signsBoth = true)
    }

    // The approved frame presign-algo (#2806): an Algorand send with the cancel Lensly signs with it, scrolled to the cancel's section, at the phone
    // size and at 360 dp, font 1.3.
    @Test
    fun presignAlgo() = compose.snapshotFramed("presign_algo", REVIEW_FRAME, 1f, {}) {
        CancelAlgoReviewScreen(review = presignAlgoSample(), signsBoth = true)
    }

    @Test
    fun presignAlgoEnd() = compose.snapshotFramed("presign_algo_end", REVIEW_FRAME, 1f, { withClock { scrollToEndShowing(AlgorandCancelShape.HEADING) } }) {
        CancelAlgoReviewScreen(review = presignAlgoSample(), signsBoth = true)
    }

    @Test
    fun presignAlgoStress() = compose.snapshotStressWith("presign_algo_stress", { withClock { scrollToEnd() } }) {
        CancelAlgoReviewScreen(review = presignAlgoSample(), signsBoth = true)
    }

    @Test
    fun lenslyCancelEthStress() = compose.snapshotStress("lensly_cancel_eth_stress", null) { CancelReviewScreen(review = cancelEthSample()) }

    // The approved cancel frames lensly-btc and lensly-sol (#2807), at the phone size and at 360 dp, font 1.3.
    @Test
    fun lenslyCancelBtc() = compose.snapshotFramed("lensly_cancel_btc", REVIEW_FRAME, 1f, {}) { CancelBtcReviewScreen() }

    @Test
    fun lenslyCancelBtcStress() = compose.snapshotStress("lensly_cancel_btc_stress", null) { CancelBtcReviewScreen() }

    @Test
    fun lenslyCancelSol() = compose.snapshotFramed("lensly_cancel_sol", REVIEW_FRAME, 1f, {}) { CancelSolReviewScreen() }

    @Test
    fun lenslyCancelSolStress() = compose.snapshotStress("lensly_cancel_sol_stress", null) { CancelSolReviewScreen() }

    // The approved cancel frame lensly-algo (#2798), at the phone size and at 360 dp, font 1.3.
    @Test
    fun lenslyCancelAlgo() = compose.snapshotFramed("lensly_cancel_algo", REVIEW_FRAME, 1f, {}) { CancelAlgoReviewScreen() }

    @Test
    fun lenslyCancelAlgoStress() = compose.snapshotStress("lensly_cancel_algo_stress", null) { CancelAlgoReviewScreen() }

    // The approved EIP-712 Batch with an empty array (#1855), and the Permit deadline, Address and non-printable rows of the approved
    // row strips (#1997 O1, O2 and #2055 O3). Each frame is the real review of its fixture, at the phone size and at 360 dp, font 1.3.
    @Test
    fun eip712EmptyArrayTop() = compose.snapshotSettled("eip712_empty_array_top") { TypedReviewScreen(review = typedReviewOf(BATCH_JSON)) }

    @Test
    fun eip712EmptyArrayDomain() = compose.snapshotFramed("eip712_empty_array_domain", REVIEW_FRAME, 1f, { withClock { scrollToEndShowing("Domain") } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    fun eip712EmptyArrayEnd() = compose.snapshotFramed("eip712_empty_array_end", REVIEW_FRAME, 1f, { withClock { scrollToEnd() } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun eip712EmptyArrayTopNight() = compose.snapshotSettled("eip712_empty_array_top_night") { TypedReviewScreen(review = typedReviewOf(BATCH_JSON)) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun eip712EmptyArrayDomainNight() = compose.snapshotFramed("eip712_empty_array_domain_night", REVIEW_FRAME, 1f, { withClock { scrollToEndShowing("Domain") } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun eip712EmptyArrayEndNight() = compose.snapshotFramed("eip712_empty_array_end_night", REVIEW_FRAME, 1f, { withClock { scrollToEnd() } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    fun eip712EmptyArrayTopStress() = compose.snapshotStress("eip712_empty_array_top_stress", null) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    fun eip712EmptyArrayDomainStress() = compose.snapshotStressWith("eip712_empty_array_domain_stress", { withClock { scrollToTop("Domain") } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    fun eip712EmptyArrayEndStress() = compose.snapshotStressWith("eip712_empty_array_end_stress", { withClock { scrollToEnd() } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun eip712EmptyArrayTopStressNight() = compose.snapshotStress("eip712_empty_array_top_stress_night", null) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun eip712EmptyArrayDomainStressNight() = compose.snapshotStressWith("eip712_empty_array_domain_stress_night", { withClock { scrollToTop("Domain") } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun eip712EmptyArrayEndStressNight() = compose.snapshotStressWith("eip712_empty_array_end_stress_night", { withClock { scrollToEnd() } }) {
        TypedReviewScreen(review = typedReviewOf(BATCH_JSON))
    }

    /** O1: the Deadline row of a Permit shows its date to the second. */
    @Test
    fun strip01DeadlineDay() = compose.snapshotScrolled("strip_o1_deadline", "Deadline") { TypedReviewScreen(review = rowsOf(typedReviewOf(PERMIT_JSON), "Summary", "Deadline")) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun strip01DeadlineNight() = compose.snapshotScrolled("strip_o1_deadline_night", "Deadline") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(PERMIT_JSON), "Summary", "Deadline"))
    }

    @Test
    fun strip01DeadlineStress() = compose.snapshotStress("strip_o1_deadline_stress", "Deadline") { TypedReviewScreen(review = rowsOf(typedReviewOf(PERMIT_JSON), "Summary", "Deadline")) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun strip01DeadlineStressNight() = compose.snapshotStress("strip_o1_deadline_stress_night", "Deadline") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(PERMIT_JSON), "Summary", "Deadline"))
    }

    /** O2: a string member that is an address is an address row in its signed characters. */
    @Test
    fun strip02DestinationDay() = compose.snapshotScrolled("strip_o2_destination", "destination (string)") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(HYPERLIQUID_DESTINATION_JSON, chainId = 421614L), "Message", "destination (string)"))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun strip02DestinationNight() = compose.snapshotScrolled("strip_o2_destination_night", "destination (string)") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(HYPERLIQUID_DESTINATION_JSON, chainId = 421614L), "Message", "destination (string)"))
    }

    @Test
    fun strip02DestinationStress() = compose.snapshotStress("strip_o2_destination_stress", "destination (string)") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(HYPERLIQUID_DESTINATION_JSON, chainId = 421614L), "Message", "destination (string)"))
    }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun strip02DestinationStressNight() = compose.snapshotStress("strip_o2_destination_stress_night", "destination (string)") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(HYPERLIQUID_DESTINATION_JSON, chainId = 421614L), "Message", "destination (string)"))
    }

    /** O3: a printable string shows in quotes, and a non-printable one shows its hex with a "Not printable" note. */
    @Test
    fun strip03TextDay() = compose.snapshotScrolled("strip_o3_text", "tag (string)") { TypedReviewScreen(review = rowsOf(typedReviewOf(NON_PRINTABLE_JSON), "Message", "memo (string)", "tag (string)")) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun strip03TextNight() = compose.snapshotScrolled("strip_o3_text_night", "tag (string)") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(NON_PRINTABLE_JSON), "Message", "memo (string)", "tag (string)"))
    }

    @Test
    fun strip03TextStress() = compose.snapshotStress("strip_o3_text_stress", "tag (string)") { TypedReviewScreen(review = rowsOf(typedReviewOf(NON_PRINTABLE_JSON), "Message", "memo (string)", "tag (string)")) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun strip03TextStressNight() = compose.snapshotStress("strip_o3_text_stress_night", "tag (string)") {
        TypedReviewScreen(review = rowsOf(typedReviewOf(NON_PRINTABLE_JSON), "Message", "memo (string)", "tag (string)"))
    }
}

/** A UR type that no app of this build reads, as a request from a newer Lumio carries. */
private const val FUTURE_UR_TYPE = "future-sign-request"

/** The reason the sign flow refuses a scanned request of [FUTURE_UR_TYPE]: the flow reads the scan as it reads a scanned code. */
private fun unknownRequestRefusal(): String = runBlocking {
    val flow = SignFlow(ScanOnlyPorts, walletId = null)
    flow.onScanned(framesOf(UR(FUTURE_UR_TYPE, byteArrayOf(0xA0.toByte())), DEFAULT_MAX_FRAGMENT).first())
    assertIs<SignStep.Refused>(flow.state.value).reason
}

/** Renders the refusal screen of [unknownRequestRefusal], with the reason the flow gave. */
private fun ComposeContentTestRule.snapshotUnknownRequestRefusal(name: String) {
    val reason = unknownRequestRefusal()
    snapshot(name) { SignRefusedScreen(reason = reason, onDone = {}) }
}

/** The sign flow's ports for a request refused on its scan. The Parser Sandbox reads the scan, and a refused scan reaches no other call. */
private object ScanOnlyPorts : SignFlowPorts {
    override suspend fun wallets(): List<WalletView> = error("A refused scan reads no wallet")
    override suspend fun scan(parts: List<String>): ScanReply = inProcessSandboxParser.scan(parts)
    override suspend fun checkPassword(password: CharArray): PasswordCheck = error("A refused scan checks no password")
    override suspend fun isInstalled(walletId: String, app: WalletApp): Boolean = true
    override suspend fun canInstall(walletId: String, app: WalletApp): Boolean = true

    override suspend fun appPrepare(walletId: String, request: AppRequest): AppPrepared = error("A refused scan is not reviewed")
    override suspend fun appSign(ready: AppPrepared.Ready, approval: Approval): List<String> = error("A refused scan signs nothing")
    override suspend fun recordApp(entry: AppReviewEntry): Unit = error("A refused scan records nothing")
}
