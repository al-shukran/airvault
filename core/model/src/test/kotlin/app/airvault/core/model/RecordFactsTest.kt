package app.airvault.core.model

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class RecordFactsTest {
    private val chain = ChainId("algorand:wGHE2Pwdvd7S12BL5FaOP20EGYesN73k")
    private val receiverAddress = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567ABCDEFGHIJKLMNOPQRSTUVWXYZ23"

    private val review = Review(
        title = "Send Algorand",
        chain = chain,
        network = NetworkLabel(
            name = "Algorand Testnet",
            testnet = true,
            detail = "Genesis ID testnet-v1.0",
            row = ReviewRow("Cluster", DisplayValue.Text("testnet"), field = null),
        ),
        summary = listOf(SummaryPart.Text("Sends 1.5 ALGO.")),
        facts = listOf(ReviewRow("Fee", DisplayValue.Amount(BigInteger.valueOf(1000), 6, "ALGO"), FieldPath("algorand.fee"))),
        sections = listOf(
            ReviewSection(
                "Transaction",
                listOf(
                    ReviewRow("Receiver", DisplayValue.Address(chain, receiverAddress), FieldPath("algorand.receiver")),
                    ReviewRow("Amount", DisplayValue.Amount(BigInteger.valueOf(1_500_000), 6, "ALGO"), FieldPath("algorand.amount")),
                    ReviewRow("Lease", value = null, field = null),
                ),
            ),
        ),
        warnings = listOf(
            Warning(Danger.DANGER, "algorand.close-to", "This closes the account.", acknowledge = "I understand the close."),
        ),
        coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
    )

    @Test
    fun theFactsAndRowsKeepTheirOrderTheirTextAndNoHeadings() {
        val facts = review.recordFacts()

        assertEquals(listOf(RecordRow("Cluster", "testnet", isAddress = false), RecordRow("Fee", "0.001000 ALGO", isAddress = false)), facts.facts)
        assertEquals(
            listOf(RecordRow("Receiver", receiverAddress, isAddress = true), RecordRow("Amount", "1.500000 ALGO", isAddress = false)),
            facts.rows,
        )
    }

    /**
     * Each record row keeps the kind its review row showed: a text value that reads as an address stays text, and an address value stays an
     * address, in the characters the review showed. The history shows each row by this kind alone (#2307).
     */
    @Test
    fun aRowKeepsTheKindTheReviewGaveIt() {
        val evm = ChainId("eip155:1")
        val looksLikeAnAddress = "0x9f8f72aa9304c8b593d555f12ef6589cc3a579a2"
        val owner = "0x0BF93ea5a1FA4ce3dD22C7ffd314462d3869777F"
        val typed = typedReview(
            ReviewRow("note (string)", DisplayValue.Text(looksLikeAnAddress), FieldPath("eip712.note")),
            ReviewRow("owner (address)", DisplayValue.Address(evm, owner), FieldPath("eip712.owner")),
        )

        assertEquals(
            listOf(RecordRow("note (string)", looksLikeAnAddress, isAddress = false), RecordRow("owner (address)", owner, isAddress = true)),
            typed.recordFacts().rows,
        )
    }

    @Test
    fun everyAddressTheReviewShowsIsKeptInFull() {
        assertEquals(listOf(receiverAddress), review.recordFacts().addresses)
    }

    @Test
    fun theChainNetworkAndTitleAreTheReviewsOwn() {
        val facts = review.recordFacts()

        assertEquals(chain, facts.chain)
        assertEquals(review.network, facts.network)
        assertEquals("Send Algorand", facts.title)
    }

    @Test
    fun theWarningsShownAndTheChecksTickedAreKept() {
        val facts = review.recordFacts(acknowledged = listOf("I understand the close."))

        assertEquals(listOf(Danger.DANGER to "This closes the account."), facts.warnings)
        assertEquals(listOf("I understand the close."), facts.acknowledged)
    }

    /**
     * An empty array of a typed message shows a "(none)" row under its heading. The record keeps it as the heading's label with the text
     * "(none)", where the review showed it, and still leaves the headings out. The second fixture holds an empty array in a struct and one in an
     * array item, each under its own heading.
     */
    @Test
    fun anEmptyArrayOfATypedMessageIsKeptAsANoneRow() {
        val topLevel = typedReview(
            ReviewRow("owner (address)", DisplayValue.Text("0x0bf9"), FieldPath("eip712.owner")),
            ReviewRow("items (uint256[])", null, null),
            ReviewRow("(none)", null, FieldPath("eip712.items"), depth = 1, spokenLabel = "items, none"),
            ReviewRow("deadline (uint256)", DisplayValue.Text("1900000000"), FieldPath("eip712.deadline")),
        )
        assertEquals(
            listOf(
                RecordRow("owner (address)", "0x0bf9", isAddress = false),
                RecordRow("items (uint256[])", "(none)", isAddress = false),
                RecordRow("deadline (uint256)", "1900000000", isAddress = false),
            ),
            topLevel.recordFacts().rows,
        )

        val nested = typedReview(
            ReviewRow("detail (Detail)", null, null),
            ReviewRow("tags (string[])", null, null, depth = 1),
            ReviewRow("(none)", null, FieldPath("eip712.detail.tags"), depth = 2, spokenLabel = "tags, none"),
            ReviewRow("groups (Group[])", null, null),
            ReviewRow("[0] (Group)", null, null, depth = 1),
            ReviewRow("ids (uint256[])", null, null, depth = 2),
            ReviewRow("(none)", null, FieldPath("eip712.groups[0].ids"), depth = 3, spokenLabel = "ids, none"),
            ReviewRow("name (string)", DisplayValue.Text("\"a\""), FieldPath("eip712.groups[0].name"), depth = 2),
        )
        assertEquals(
            listOf(
                RecordRow("tags (string[])", "(none)", isAddress = false),
                RecordRow("ids (uint256[])", "(none)", isAddress = false),
                RecordRow("name (string)", "\"a\"", isAddress = false),
            ),
            nested.recordFacts().rows,
        )
    }

    /** A filled array shows its items and no "(none)" row, so its record adds none either. */
    @Test
    fun aFilledArrayAddsNoNoneRow() {
        val filled = typedReview(
            ReviewRow("items (uint256[])", null, null),
            ReviewRow("[0] (uint256)", DisplayValue.Text("7"), FieldPath("eip712.items[0]"), depth = 1),
        )

        assertEquals(listOf(RecordRow("[0] (uint256)", "7", isAddress = false)), filled.recordFacts().rows)
    }

    /** A review of a typed message whose Message section shows [rows]. */
    private fun typedReview(vararg rows: ReviewRow): Review = review.copy(sections = listOf(ReviewSection("Message", rows.toList())))

    @Test
    fun aReviewWithNoChecksTicksNothing() {
        assertEquals(emptyList(), review.copy(warnings = emptyList()).recordFacts().acknowledged)
    }
}
