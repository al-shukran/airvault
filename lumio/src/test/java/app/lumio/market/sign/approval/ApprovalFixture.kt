package app.lumio.market.sign.approval

import app.lumio.market.provider.SiteAnswer
import app.lumio.market.sign.LenslyRequest
import app.lumio.tokens.Token
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.approvalFactsOf
import java.math.BigInteger
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonNull

/** A USDC approval for the sheet tests and goldens. Its bytes are never shown to Lensly. */
internal object ApprovalFixture {
    private const val USDC = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
    private const val SPENDER = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    private const val HOST = "app.aave.com"
    const val ACCOUNT = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"

    fun draft(asked: BigInteger, permit: Boolean = false, editable: Boolean = true, otherWarnings: List<String> = emptyList()): ApprovalDraft {
        val approval = Approval(
            chainId = 1L,
            token = ApprovalToken.Named("USDC", 6),
            tokenContract = USDC,
            spender = SPENDER,
            asked = asked,
            maxAmount = asked.max(BigInteger.ONE.shiftLeft(256) - BigInteger.ONE).takeIf { editable },
            permit = permit,
            useBy = BigInteger.valueOf(1_797_260_520).takeIf { permit },
        )
        fun choiceOf(amount: BigInteger) = ApprovalChoice(
            amount, LenslyRequest.Ethereum(SPENDER, 0, 1L, 1L, ByteArray(1), "app.aave.com"), otherWarnings,
        ) { SiteAnswer.Signed(JsonNull) }
        return ApprovalDraft(approval, choiceOf(asked), ::choiceOf)
    }

    fun facts(approval: Approval, icon: AssetIconSpec = AssetIconSpec.Letter("U")) = approvalFactsOf(
        approval, HOST, "Demo 0", ACCOUNT, "Ethereum", listOf(Token(1L, USDC, "USDC", "USD Coin", 6)), icon, ZoneOffset.UTC,
    )
}
