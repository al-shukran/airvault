package app.lumio.market.sign.approval

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.sign.EditableRequest
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.transaction.SiteTransaction
import java.math.BigInteger

/** One amount of an approval, ready to sign. */
class ApprovalChoice(
    val amount: BigInteger,
    val request: LenslyRequest,
    /** The warnings of Lumio's fee and nonce checks and of Lensly's review for these bytes, shown after the approval's own. */
    val otherWarnings: List<String>,
    /** The transaction of an approve call, which a send of the site signs and sends; null for a permit. */
    val transaction: SiteTransaction? = null,
    /** What the site gets for the verified signature. */
    val answer: (signature: ByteArray) -> SiteAnswer,
)

/**
 * The approval of one site request and the amount chosen for it, which is the site's own until the person changes it. [build] makes another amount
 * ready, and gives null for one that Lensly's checks refuse.
 */
class ApprovalDraft(val approval: Approval, first: ApprovalChoice, private val build: (BigInteger) -> ApprovalChoice?) {
    var choice: ApprovalChoice by mutableStateOf(first)
        private set

    /** The request of the hand-off: always the one for [choice]. */
    val request = EditableRequest(first.request)

    /** Takes [amount]. An amount that cannot be made ready leaves the one the sheet shows, which is the one that is signed. */
    fun choose(amount: BigInteger) {
        if (amount == choice.amount) return
        val next = build(amount) ?: return
        choice = next
        request.chosen = next.request
    }

    fun answer(signature: ByteArray): SiteAnswer = choice.answer(signature)
}
