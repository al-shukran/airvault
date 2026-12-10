package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.approvals.ApprovalAccount
import app.lumio.approvals.ApprovalsFixture
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.RevokeCopy
import app.lumio.approvals.RevokeMark
import app.lumio.approvals.RevokeReview
import app.lumio.approvals.RevokeState
import app.lumio.approvals.SpenderSource
import app.lumio.approvals.UncheckedReason
import app.lumio.approvals.key
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendKind
import app.lumio.send.SubmitState
import app.lumio.send.notSentWords
import app.lumio.tokens.Token
import app.lumio.ui.approvals.RevokeDroppedPage
import app.lumio.ui.approvals.RevokeFailedPage
import app.lumio.ui.approvals.RevokeReviewPage
import app.lumio.ui.approvals.RevokeRevertedPage
import app.lumio.ui.approvals.RevokeSentPage
import app.lumio.ui.approvals.RevokeZeroPage
import app.lumio.ui.approvals.TokenApprovalsScreen
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.home.tokenIcon
import java.io.File
import java.math.BigInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys

/**
 * The goldens of the revoke of a token approval (#2762 T6) with the approved frames' sample data, at 411 dp and 100 % and at 360 dp and 130 %, in the
 * dark theme and the light one: the review (t-revoke) and the states in which no revoke was built (rv-readfail, rv-estimate, rv-nofunds, rv-zero), the
 * sent page (t-revoke-sent, rs-done, rs-unread, rs-notzero), the outcome pages (rs-reverted, rs-dropped, rs-nottaken, rs-unknown), and the Token
 * Approvals list after revokes that did not end at 0 (list-failed) and with nothing to check (no-network, no-address). Recorded with
 * `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RevokeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** The frames' 360 dp phone, at 130 % font. */
    private val SMALL = DpSize(360.dp, 800.dp)

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val arbitrum = EvmChain(42_161L, "Arbitrum One", "ETH", 18, false, "https://arbiscan.io")
    private val usdt = Token(1L, "0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", "Tether USD", 6)
    private val usdc = Token(42_161L, "0xaf88d065e77c8cc2239327c5edb3a432268e5831", "USDC", "USD Coin", 6)
    private val unlimited = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE

    private fun copyOf(token: Token, chain: EvmChain, spender: String, name: String?, source: SpenderSource, account: ApprovalAccount) = RevokeCopy(
        symbol = token.symbol,
        tokenName = token.name,
        decimals = token.decimals,
        network = chain.name,
        chainId = chain.chainId,
        coin = chain.symbol,
        coinDecimals = chain.decimals,
        spender = name ?: "Unknown Spender",
        source = source,
        spenderAddress = Keys.toChecksumAddress(spender),
        account = account.name,
        index = account.index,
        walletName = account.walletName,
        owner = Keys.toChecksumAddress(account.address),
    )

    /** Frames t-revoke, t-revoke-sent, rs-unread, rs-reverted, rs-dropped, rs-unknown and rv-zero: USDT on Ethereum for an unknown spender. */
    private val unknown = copyOf(usdt, ethereum, ApprovalsFixture.STRANGER, null, SpenderSource.UNKNOWN, ApprovalsFixture.PULSAR)

    /** Frames rs-done, rs-notzero, rs-nottaken, rv-readfail, rv-estimate and rv-nofunds: USDC on Arbitrum One for the Uniswap Universal Router. */
    private val router = copyOf(usdc, arbitrum, ApprovalsFixture.ROUTER_ARBITRUM, "Uniswap Universal Router", SpenderSource.LIST, ApprovalsFixture.SAVINGS)

    private fun revoke(copy: RevokeCopy, chain: EvmChain, token: Token, balance: BigInteger = BigInteger.TEN.pow(18)) = PreparedSend(
        chain, 0, copy.owner, copy.spenderAddress, BigInteger.ZERO, 41, BigInteger.valueOf(69_000), BigInteger.valueOf(4_200_000_000L),
        BigInteger.valueOf(1_000_000_000L), balance, token, kind = SendKind.REVOKE,
    )

    @Composable
    private fun ReviewOf(copy: RevokeCopy, review: RevokeReview) =
        RevokeReviewPage(copy = copy, review = review, onShow = {}, onTryAgain = {}, onCancel = {}, backLabel = "Token Approvals", offline = null, onLock = {})

    @Composable
    private fun SentOf(copy: RevokeCopy, state: RevokeState) = RevokeSentPage(
        copy = copy, state = state, signedAtMs = GOLDEN_CLOCK_MS, sentAtMs = GOLDEN_CLOCK_MS, explorerLabel = "View on Explorer", onExplorer = {},
        onDone = {}, onRevokeAgain = {}, backLabel = "Token Approvals", onLock = {},
    )

    @Composable
    private fun Review() = ReviewOf(unknown, RevokeReview.Ready(revoke(unknown, ethereum, usdt), unlimited))

    @Composable
    private fun Sent() = SentOf(unknown, RevokeState.Pending)

    @Composable
    private fun Done() = SentOf(router, RevokeState.Revoked(GOLDEN_CLOCK_MS))

    @Composable
    private fun Unread() = SentOf(unknown, RevokeState.Unread)

    @Composable
    private fun StillOpen() = SentOf(router, RevokeState.StillOpen(unlimited))

    @Composable
    private fun Reverted() = RevokeRevertedPage(unknown, "View on Explorer", {}, {}, "Token Approvals", {})

    @Composable
    private fun Dropped() = RevokeDroppedPage(unknown, 41, "View on Explorer", {}, {}, "Token Approvals", {})

    @Composable
    private fun NotTaken() = RevokeFailedPage(
        SubmitState.Failed("The transaction could not be sent. Check the balance, then try again.", retryable = true, detail = "RpcFailure"),
        router, {}, {}, "Token Approvals", {},
    )

    @Composable
    private fun Unknown() = RevokeFailedPage(
        SubmitState.Failed(notSentWords("", unknown = true), retryable = true, detail = "RpcFailure", unknown = true),
        unknown, {}, {}, "Token Approvals", {},
    )

    @Composable
    private fun ReadFailed() = ReviewOf(router, RevokeReview.ReadFailed(unlimited))

    @Composable
    private fun NoEstimate() = ReviewOf(router, RevokeReview.NoEstimate(null, unlimited))

    @Composable
    private fun NoFunds() = ReviewOf(router, RevokeReview.NoFunds(revoke(router, arbitrum, usdc, balance = BigInteger.TEN.pow(13)), unlimited))

    @Composable
    private fun Zero() = RevokeZeroPage(unknown, {}, "Token Approvals", {})

    @Composable
    private fun Approvals(page: ApprovalsPage) = TokenApprovalsScreen(
        page = page,
        iconOf = { line -> tokenIcon(registry.tokens().firstOrNull { it.chainId == line.chainId && it.symbol == line.symbol }, null, line.symbol) },
        networkIconOf = { chainId -> chainIconOf(registry, chainId, ApprovalsFixture.NETWORKS.first { it.chainId == chainId }.name) },
        backLabel = "Settings",
        offline = null,
        onRevoke = {},
        onCheckAgain = {},
        onRetry = {},
        onBack = {},
        onLock = {},
    )

    /** Frame list-failed: four approvals of one account, three of them after a revoke that did not end at 0. */
    @Composable
    private fun ListFailed() {
        val savings = ApprovalsFixture.SAVINGS
        val rows = listOf(
            ApprovalsFixture.row(ApprovalsFixture.ETHEREUM, "USDT", savings, ApprovalsFixture.STRANGER),
            ApprovalsFixture.row(ApprovalsFixture.ARBITRUM, "USDC", savings, ApprovalsFixture.ROUTER_ARBITRUM),
            ApprovalsFixture.row(ApprovalsFixture.ARBITRUM, "PT-weETH-26DEC2025-SY-LP", savings, ApprovalsFixture.STRANGER, "12.5"),
            ApprovalsFixture.row(ApprovalsFixture.OPTIMISM, "DAI", savings, ApprovalsFixture.ONE_INCH, "3000"),
        )
        val marks = mapOf(
            rows[0].key() to RevokeMark.NOT_CHECKED,
            rows[1].key() to RevokeMark.FAILED,
            rows[2].key() to RevokeMark.FAILED,
            rows[3].key() to RevokeMark.STILL_OPEN,
        )
        Approvals(ApprovalsFixture.page(ApprovalsFixture.done(rows), marks = marks))
    }

    @Composable
    private fun NoNetwork() = Approvals(ApprovalsPage.Unchecked(UncheckedReason.NO_NETWORK))

    @Composable
    private fun NoAddress() = Approvals(ApprovalsPage.Unchecked(UncheckedReason.NO_ADDRESS))

    @Test
    fun revoke() = compose.lumioSnapshot("revoke") { Review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeLight() = compose.lumioSnapshot("revoke_light") { Review() }

    @Test
    fun revokeLargeFont() = compose.lumioSnapshot("revoke_font_1_3", frame = SMALL, fontScale = 1.3f) { Review() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeLargeFontLight() = compose.lumioSnapshot("revoke_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Review() }

    @Test
    fun revokeSent() = compose.lumioSnapshot("revoke_sent") { Sent() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeSentLight() = compose.lumioSnapshot("revoke_sent_light") { Sent() }

    @Test
    fun revokeSentLargeFont() = compose.lumioSnapshot("revoke_sent_font_1_3", frame = SMALL, fontScale = 1.3f) { Sent() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeSentLargeFontLight() = compose.lumioSnapshot("revoke_sent_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Sent() }

    @Test
    fun revokeDone() = compose.lumioSnapshot("revoke_done") { Done() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeDoneLight() = compose.lumioSnapshot("revoke_done_light") { Done() }

    @Test
    fun revokeDoneLargeFont() = compose.lumioSnapshot("revoke_done_font_1_3", frame = SMALL, fontScale = 1.3f) { Done() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeDoneLargeFontLight() = compose.lumioSnapshot("revoke_done_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Done() }

    @Test
    fun revokeUnread() = compose.lumioSnapshot("revoke_unread") { Unread() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeUnreadLight() = compose.lumioSnapshot("revoke_unread_light") { Unread() }

    @Test
    fun revokeUnreadLargeFont() = compose.lumioSnapshot("revoke_unread_font_1_3", frame = SMALL, fontScale = 1.3f) { Unread() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeUnreadLargeFontLight() = compose.lumioSnapshot("revoke_unread_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Unread() }

    @Test
    fun revokeStillOpen() = compose.lumioSnapshot("revoke_still_open") { StillOpen() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeStillOpenLight() = compose.lumioSnapshot("revoke_still_open_light") { StillOpen() }

    @Test
    fun revokeStillOpenLargeFont() = compose.lumioSnapshot("revoke_still_open_font_1_3", frame = SMALL, fontScale = 1.3f) { StillOpen() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeStillOpenLargeFontLight() = compose.lumioSnapshot("revoke_still_open_font_1_3_light", frame = SMALL, fontScale = 1.3f) { StillOpen() }

    @Test
    fun revokeReverted() = compose.lumioSnapshot("revoke_reverted") { Reverted() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeRevertedLight() = compose.lumioSnapshot("revoke_reverted_light") { Reverted() }

    @Test
    fun revokeRevertedLargeFont() = compose.lumioSnapshot("revoke_reverted_font_1_3", frame = SMALL, fontScale = 1.3f) { Reverted() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeRevertedLargeFontLight() = compose.lumioSnapshot("revoke_reverted_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Reverted() }

    @Test
    fun revokeDropped() = compose.lumioSnapshot("revoke_dropped") { Dropped() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeDroppedLight() = compose.lumioSnapshot("revoke_dropped_light") { Dropped() }

    @Test
    fun revokeDroppedLargeFont() = compose.lumioSnapshot("revoke_dropped_font_1_3", frame = SMALL, fontScale = 1.3f) { Dropped() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeDroppedLargeFontLight() = compose.lumioSnapshot("revoke_dropped_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Dropped() }

    @Test
    fun revokeNotTaken() = compose.lumioSnapshot("revoke_not_taken") { NotTaken() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeNotTakenLight() = compose.lumioSnapshot("revoke_not_taken_light") { NotTaken() }

    @Test
    fun revokeNotTakenLargeFont() = compose.lumioSnapshot("revoke_not_taken_font_1_3", frame = SMALL, fontScale = 1.3f) { NotTaken() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeNotTakenLargeFontLight() = compose.lumioSnapshot("revoke_not_taken_font_1_3_light", frame = SMALL, fontScale = 1.3f) { NotTaken() }

    @Test
    fun revokeUnknown() = compose.lumioSnapshot("revoke_unknown") { Unknown() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeUnknownLight() = compose.lumioSnapshot("revoke_unknown_light") { Unknown() }

    @Test
    fun revokeUnknownLargeFont() = compose.lumioSnapshot("revoke_unknown_font_1_3", frame = SMALL, fontScale = 1.3f) { Unknown() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeUnknownLargeFontLight() = compose.lumioSnapshot("revoke_unknown_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Unknown() }

    @Test
    fun revokeReadFailed() = compose.lumioSnapshot("revoke_read_failed") { ReadFailed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeReadFailedLight() = compose.lumioSnapshot("revoke_read_failed_light") { ReadFailed() }

    @Test
    fun revokeReadFailedLargeFont() = compose.lumioSnapshot("revoke_read_failed_font_1_3", frame = SMALL, fontScale = 1.3f) { ReadFailed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeReadFailedLargeFontLight() = compose.lumioSnapshot("revoke_read_failed_font_1_3_light", frame = SMALL, fontScale = 1.3f) { ReadFailed() }

    @Test
    fun revokeNoEstimate() = compose.lumioSnapshot("revoke_no_estimate") { NoEstimate() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeNoEstimateLight() = compose.lumioSnapshot("revoke_no_estimate_light") { NoEstimate() }

    @Test
    fun revokeNoEstimateLargeFont() = compose.lumioSnapshot("revoke_no_estimate_font_1_3", frame = SMALL, fontScale = 1.3f) { NoEstimate() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeNoEstimateLargeFontLight() = compose.lumioSnapshot("revoke_no_estimate_font_1_3_light", frame = SMALL, fontScale = 1.3f) { NoEstimate() }

    @Test
    fun revokeNoFunds() = compose.lumioSnapshot("revoke_no_funds") { NoFunds() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeNoFundsLight() = compose.lumioSnapshot("revoke_no_funds_light") { NoFunds() }

    @Test
    fun revokeNoFundsLargeFont() = compose.lumioSnapshot("revoke_no_funds_font_1_3", frame = SMALL, fontScale = 1.3f) { NoFunds() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeNoFundsLargeFontLight() = compose.lumioSnapshot("revoke_no_funds_font_1_3_light", frame = SMALL, fontScale = 1.3f) { NoFunds() }

    @Test
    fun revokeZero() = compose.lumioSnapshot("revoke_zero") { Zero() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeZeroLight() = compose.lumioSnapshot("revoke_zero_light") { Zero() }

    @Test
    fun revokeZeroLargeFont() = compose.lumioSnapshot("revoke_zero_font_1_3", frame = SMALL, fontScale = 1.3f) { Zero() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun revokeZeroLargeFontLight() = compose.lumioSnapshot("revoke_zero_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Zero() }

    @Test
    fun approvalsRevokeFailed() = compose.lumioSnapshot("token_approvals_revoke_failed") { ListFailed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun approvalsRevokeFailedLight() = compose.lumioSnapshot("token_approvals_revoke_failed_light") { ListFailed() }

    @Test
    fun approvalsRevokeFailedLargeFont() = compose.lumioSnapshot("token_approvals_revoke_failed_font_1_3", frame = SMALL, fontScale = 1.3f) { ListFailed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun approvalsRevokeFailedLargeFontLight() = compose.lumioSnapshot("token_approvals_revoke_failed_font_1_3_light", frame = SMALL, fontScale = 1.3f) { ListFailed() }

    @Test
    fun approvalsNoNetwork() = compose.lumioSnapshot("token_approvals_no_network") { NoNetwork() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun approvalsNoNetworkLight() = compose.lumioSnapshot("token_approvals_no_network_light") { NoNetwork() }

    @Test
    fun approvalsNoNetworkLargeFont() = compose.lumioSnapshot("token_approvals_no_network_font_1_3", frame = SMALL, fontScale = 1.3f) { NoNetwork() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun approvalsNoNetworkLargeFontLight() = compose.lumioSnapshot("token_approvals_no_network_font_1_3_light", frame = SMALL, fontScale = 1.3f) { NoNetwork() }

    @Test
    fun approvalsNoAddress() = compose.lumioSnapshot("token_approvals_no_address") { NoAddress() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun approvalsNoAddressLight() = compose.lumioSnapshot("token_approvals_no_address_light") { NoAddress() }

    @Test
    fun approvalsNoAddressLargeFont() = compose.lumioSnapshot("token_approvals_no_address_font_1_3", frame = SMALL, fontScale = 1.3f) { NoAddress() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun approvalsNoAddressLargeFontLight() = compose.lumioSnapshot("token_approvals_no_address_font_1_3_light", frame = SMALL, fontScale = 1.3f) { NoAddress() }

    private companion object {
        /** The shared registry, read the way the registry tests read it, so the tokens and networks show the logos the app ships. */
        val registry: Registry = RegistryLoader.load { path ->
            listOf("../shared/src/main/assets", "../shared/src/debug/assets").map { File(it, path) }.firstOrNull(File::isFile)?.readText()
        }
    }
}
