package app.lumio.approvals

import app.lumio.approvals.ApprovalsFixture.ACCOUNTS
import app.lumio.approvals.ApprovalsFixture.ARBITRUM
import app.lumio.approvals.ApprovalsFixture.BASE
import app.lumio.approvals.ApprovalsFixture.ETHEREUM
import app.lumio.approvals.ApprovalsFixture.FAILED
import app.lumio.approvals.ApprovalsFixture.LIST
import app.lumio.approvals.ApprovalsFixture.NETWORKS
import app.lumio.approvals.ApprovalsFixture.ONE
import app.lumio.approvals.ApprovalsFixture.OPTIMISM
import app.lumio.approvals.ApprovalsFixture.PULSAR
import app.lumio.approvals.ApprovalsFixture.REVOKING
import app.lumio.approvals.ApprovalsFixture.SCANNING
import app.lumio.approvals.ApprovalsFixture.done
import app.lumio.approvals.ApprovalsFixture.page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages of the Token Approvals screen (#2762 T5), with the approved frames' sample data and words. */
class ApprovalsPageTest {
    @Test
    fun noOpenApprovalsShowsOnlyWhenEveryNetworkWasReadInFull() {
        // Every mix of states over three networks with no row found: only "all done" may read as no open approvals.
        val states = listOf(ApprovalCheck.Waiting, ApprovalCheck.Checking(), ApprovalCheck.Done(emptyList()), ApprovalCheck.Incomplete)
        val three = NETWORKS.take(3)
        for (a in states) for (b in states) for (c in states) {
            val checks = mapOf(three[0].chainId to a, three[1].chainId to b, three[2].chainId to c)
            val shown = ApprovalsPages.pageOf(three, ACCOUNTS, checks, ApprovalsFixture::tokenOf, { _, _ -> null }, checkedAt = "12:41")
            val allDone = listOf(a, b, c).all { it is ApprovalCheck.Done }
            assertEquals("$a $b $c", allDone, shown is ApprovalsPage.Clear)
        }
    }

    @Test
    fun aNetworkWithNoStateYetIsWaiting() {
        val shown = ApprovalsPages.pageOf(NETWORKS, ACCOUNTS, done(emptyList(), NETWORKS.dropLast(1)), ApprovalsFixture::tokenOf, { _, _ -> null })
        assertTrue(shown is ApprovalsPage.Checking)
        assertEquals(ApprovalCheck.Waiting, (shown as ApprovalsPage.Checking).networks.last().check)
    }

    @Test
    fun anIncompleteNetworkWithNoRowShowsItsNoteAndNoClearPage() {
        val shown = page(done(emptyList()) + (ARBITRUM.chainId to ApprovalCheck.Incomplete)) as ApprovalsPage.Listed
        assertEquals(listOf("Arbitrum One Was Not Checked"), shown.notes.map { it.title })
        assertEquals("0", shown.count)
        assertTrue(shown.wallets.isEmpty())
    }

    @Test
    fun checkingPageAsFrameTScanning() {
        val shown = page(SCANNING) as ApprovalsPage.Checking
        assertEquals("Checking 5 Networks", shown.title)
        assertEquals("2 of 5", shown.progress)
        assertEquals(2, shown.finished)
        assertEquals("172 tokens · 6 addresses in 3 wallets", shown.summary)
        assertEquals(listOf("59 tokens", "31 tokens", "27 tokens", "32 tokens", "23 tokens"), shown.networks.map { it.description })
        assertEquals(listOf("9 open", "3 open", "Checking", "Waiting", "Waiting"), shown.networks.map { it.status })
        assertEquals("Found So Far · 12", shown.foundEyebrow)
        assertEquals(12, shown.found.sumOf { it.lines.size })
    }

    @Test
    fun rowsAnIndexerFoundShowUnderFoundSoFarWhileTheirNetworkIsRead() {
        // #2762 D1: Arbitrum One is still read, and an allowance read showed one of the pairs its indexer proposed open.
        val open = LIST.first { it.chainId == ARBITRUM.chainId }
        val shown = page(SCANNING + (ARBITRUM.chainId to ApprovalCheck.Checking(listOf(open)))) as ApprovalsPage.Checking
        assertEquals("Found So Far · 13", shown.foundEyebrow)
        assertTrue(shown.found.flatMap { it.lines }.any { it.key == open.key() })
        assertEquals(listOf("9 open", "3 open", "Checking", "Waiting", "Waiting"), shown.networks.map { it.status })
        assertEquals("2 of 5", shown.progress)
    }

    @Test
    fun anIncompleteNetworkWhileOthersAreReadSaysNotChecked() {
        val shown = page(SCANNING + (ETHEREUM.chainId to ApprovalCheck.Incomplete)) as ApprovalsPage.Checking
        assertEquals("Not checked", shown.networks.first().status)
        assertEquals("2 of 5", shown.progress)
    }

    @Test
    fun listPageAsFrameTList() {
        val shown = page(done(LIST), REVOKING) as ApprovalsPage.Listed
        assertTrue(shown.notes.isEmpty())
        assertEquals("Open Approvals", shown.eyebrow)
        assertEquals("23", shown.count)
        assertEquals("14 unlimited · 3 wallets · 5 networks", shown.summary)
        assertEquals("12:41", shown.checkedAt)
        assertEquals(listOf("Air 1 · 14 Open", "Family Savings and Travel Wallet · 5 Open", "Air 2 · 4 Open"), shown.wallets.map { it.eyebrow })
        assertEquals(
            listOf(
                "ERC-20 and Permit2 approvals of the 172 tokens Lumio knows on Ethereum, Base, Arbitrum One, Optimism and Polygon PoS, and of the tokens you added, for every address of your 3 wallets. Lumio reads each one from the network's RPC.",
                "Networks turned off in Networks are not checked. Lumio does not list a Permit2 allowance that has expired: Permit2 lets no one spend it.",
            ),
            shown.footnote,
        )
        val pulsar = shown.wallets.first().accounts.first()
        assertEquals(PULSAR, pulsar.account)
        // Unlimited first, then the rest, each by network (Ethereum, Base, Arbitrum One), then by symbol.
        assertEquals(listOf("USDC", "USDT", "cbETH", "WETH", "LINK", "AAVE", "CRV", "UNI"), pulsar.lines.map { it.symbol })
        assertEquals(listOf("Unlimited", "Unlimited", "Unlimited", "Unlimited", "Unlimited", "40 AAVE", "18,400.5 CRV", "1,250 UNI"), pulsar.lines.map { it.value })
        assertEquals("Ethereum · Unknown Spender", pulsar.lines[1].description)
        assertEquals("Base · Aave v3 Pool", pulsar.lines[2].description)
        assertEquals(listOf(false, true), pulsar.lines.take(2).map { it.revoking })
    }

    /** #3341: an allowance held inside Permit2 is its own row, named "via Permit2", beside the token's own approval of the same spender. */
    @Test
    fun aPermit2AllowanceIsItsOwnRowViaPermit2() {
        val own = LIST.first()
        val held = own.copy(permit2 = true)
        val shown = page(done(listOf(own, held))) as ApprovalsPage.Listed
        val lines = shown.wallets.single().accounts.single().lines
        assertEquals(listOf("Ethereum · Unknown Spender", "Ethereum · Unknown Spender via Permit2"), lines.map { it.description })
        assertEquals(listOf(own.key(), held.key()), lines.map { it.key })
        assertTrue(lines[1].key.permit2)
    }

    @Test
    fun everyRowFoundIsShown() {
        val shown = page(done(LIST)) as ApprovalsPage.Listed
        assertEquals(LIST.map { it.key() }.toSet(), shown.wallets.flatMap { w -> w.accounts.flatMap { a -> a.lines.map { it.key } } }.toSet())
    }

    @Test
    fun aRowOfAnOwnerNoAccountHoldsIsStillShown() {
        val stray = LIST.first().copy(owner = "0x" + "ab".repeat(20))
        val shown = page(done(listOf(stray))) as ApprovalsPage.Listed
        assertEquals("1", shown.count)
        assertEquals("1 Open", shown.wallets.single().eyebrow)
        assertEquals(null, shown.wallets.single().accounts.single().account.index)
    }

    @Test
    fun onePageAsFrameTOne() {
        val shown = page(ONE) as ApprovalsPage.Listed
        assertEquals("Open Approval", shown.eyebrow)
        assertEquals("1", shown.count)
        assertEquals("Unlimited · Air 1 · Base", shown.summary)
        assertEquals(listOf("Air 1 · 1 Open"), shown.wallets.map { it.eyebrow })
    }

    @Test
    fun oneApprovalWithANetworkNotFullyCheckedKeepsTheCoverageSummary() {
        // The one-approval summary ("Unlimited · Air 1 · Ethereum") names no coverage: with Arbitrum One not fully checked it would read as if
        // every network had been read. The plural form keeps "4 of 5 networks" (decision 6 of #3182).
        val shown = page(done(listOf(LIST.first())) + (ARBITRUM.chainId to ApprovalCheck.Incomplete)) as ApprovalsPage.Listed
        assertEquals("Open Approval", shown.eyebrow)
        assertEquals("1", shown.count)
        assertEquals("1 unlimited · 3 wallets · 4 of 5 networks", shown.summary)
        assertEquals(listOf("Arbitrum One Was Not Checked"), shown.notes.map { it.title })
    }

    @Test
    fun clearPageAsFrameTNone() {
        val shown = page(done(emptyList())) as ApprovalsPage.Clear
        assertEquals("None of your 3 wallets has an open approval for the 172 tokens Lumio knows on your 5 networks.", shown.body)
        assertEquals("12:41", shown.checkedAt)
        assertEquals(2, shown.footnote.size)
    }

    @Test
    fun aClearPageCountsOneTokenInTheSingularAndNamesTheAddedTokensInItsFootnote() {
        // Lane b of the #3182 review: "the 1 tokens Lumio knows" (decision 5: "1 token"). A network with only added tokens counts 0 known
        // tokens (decision 9), and the footnote names "the tokens you added" apart.
        fun clear(known: Int) = ApprovalsPages.pageOf(
            listOf(ApprovalNetwork(999L, "Custom", 2, known)),
            listOf(PULSAR),
            mapOf(999L to ApprovalCheck.Done(emptyList())),
            ApprovalsFixture::tokenOf,
            { _, _ -> null },
            checkedAt = "12:41",
        ) as ApprovalsPage.Clear
        assertEquals("None of your 1 wallet has an open approval for the 1 token Lumio knows on your 1 network.", clear(1).body)
        assertEquals("None of your 1 wallet has an open approval for the 0 tokens Lumio knows on your 1 network.", clear(0).body)
        assertTrue(clear(0).footnote.first().startsWith("ERC-20 and Permit2 approvals of the 0 tokens Lumio knows on Custom, and of the tokens you added, "))
    }

    @Test
    fun failedPageAsFrameTFailed() {
        val shown = page(FAILED) as ApprovalsPage.Listed
        assertEquals(1, shown.notes.size)
        val note = shown.notes.single()
        assertEquals(ARBITRUM.chainId, note.chainId)
        assertEquals("Arbitrum One Was Not Checked", note.title)
        assertEquals("Lumio could not check all of Arbitrum One, so approvals there are not shown. The other 4 networks are listed below.", note.body)
        assertEquals("Try Arbitrum One Again", note.action)
        assertEquals("17", shown.count)
        assertEquals("10 unlimited · 3 wallets · 4 of 5 networks", shown.summary)
        assertEquals(listOf("Air 1 · 10 Open", "Family Savings and Travel Wallet · 5 Open", "Air 2 · 2 Open"), shown.wallets.map { it.eyebrow })
        assertEquals(
            listOf(
                "ERC-20 and Permit2 approvals of the 145 tokens Lumio knows on Ethereum, Base, Optimism and Polygon PoS, and of the tokens you added, for every address of your 3 wallets. Lumio reads each one from the network's RPC.",
                "Arbitrum One: not checked at 12:41.",
                "Networks turned off in Networks are not checked. Lumio does not list a Permit2 allowance that has expired: Permit2 lets no one spend it.",
            ),
            shown.footnote,
        )
        assertFalse(shown.wallets.any { w -> w.accounts.any { a -> a.lines.any { it.chainId == ARBITRUM.chainId } } })
    }

    @Test
    fun twoFailedNetworksEachHaveANoteNamingTheOthers() {
        val shown = page(FAILED + (OPTIMISM.chainId to ApprovalCheck.Incomplete)) as ApprovalsPage.Listed
        assertEquals(listOf("Arbitrum One Was Not Checked", "Optimism Was Not Checked"), shown.notes.map { it.title })
        assertTrue(shown.notes.all { it.body.endsWith(" The other 3 networks are listed below.") })
        assertEquals("3 of 5 networks", shown.summary.substringAfterLast(" · "))
    }

    @Test
    fun everyNetworkNotFullyCheckedNamesNoTokenCountAndNoNetworkList() {
        // Nothing was read in full: the "ERC-20 and Permit2 approvals of the N tokens Lumio knows on ..." line would read "the 0 tokens Lumio knows on , ...".
        val shown = page(NETWORKS.associate { it.chainId to ApprovalCheck.Incomplete }) as ApprovalsPage.Listed
        assertEquals(NETWORKS.map { "${it.name}: not checked at 12:41." } + NOT_LISTED, shown.footnote)
        assertEquals(NETWORKS.map { "${it.name} Was Not Checked" }, shown.notes.map { it.title })
        assertEquals("0", shown.count)
    }

    @Test
    fun aNetworkNotFullyCheckedSaysOnlyThatLumioCouldNotCheckIt() {
        // Incomplete also covers an RPC that answered and Lumio refused the answer (#3185): no sentence may say the RPC did not answer.
        val failed = FAILED + (OPTIMISM.chainId to ApprovalCheck.Incomplete)
        for (checkedAt in listOf("12:41", null)) {
            val shown = ApprovalsPages.pageOf(NETWORKS, ACCOUNTS, failed, ApprovalsFixture::tokenOf, { _, _ -> null }, checkedAt = checkedAt) as ApprovalsPage.Listed
            val words = shown.notes.map { it.body } + shown.footnote
            assertFalse(words.joinToString("\n"), words.any { "RPC did not answer" in it || "could not reach" in it })
            assertEquals(
                listOf("Lumio could not check all of Arbitrum One, so approvals there are not shown.", "Lumio could not check all of Optimism, so approvals there are not shown."),
                shown.notes.map { it.body.substringBefore(" The other") },
            )
            val at = checkedAt?.let { " at $it" } ?: ""
            assertEquals(listOf("Arbitrum One: not checked$at.", "Optimism: not checked$at."), shown.footnote.filter { ": not checked" in it })
        }
    }

    @Test
    fun aCheckOfSomeNetworksAgainKeepsTheTimeOfTheCheckBeforeIt() {
        // "Try Arbitrum One Again" at 12:50 re-reads only Arbitrum One: the other rows, and any other network's failure, are from 12:41.
        assertEquals("12:41", checkedAtAfter(before = "12:41", everyNetwork = false, now = "12:50"))
        assertEquals("12:50", checkedAtAfter(before = "12:41", everyNetwork = true, now = "12:50"))
        assertEquals("12:50", checkedAtAfter(before = null, everyNetwork = false, now = "12:50"))
    }

    /** Frames no-network and no-address (Decision 2026-12-10): nothing was checked, the note says why, and its action opens Networks or Wallets. */
    @Test
    fun nothingToCheckSaysWhyAndHowToFixIt() {
        val noNetwork = ApprovalsPages.pageOf(emptyList(), ACCOUNTS, emptyMap(), ApprovalsFixture::tokenOf, { _, _ -> null })
        assertEquals(ApprovalsPage.Unchecked(UncheckedReason.NO_NETWORK), noNetwork)
        assertEquals(
            "No network with token approvals is on, so Lumio checked nothing. Turn on Ethereum, Base or another one in Networks.",
            UncheckedReason.NO_NETWORK.body,
        )
        assertEquals("Open Networks", UncheckedReason.NO_NETWORK.action)
        val noAddress = ApprovalsPages.pageOf(listOf(BASE), emptyList(), emptyMap(), ApprovalsFixture::tokenOf, { _, _ -> null })
        assertEquals(ApprovalsPage.Unchecked(UncheckedReason.NO_ADDRESS), noAddress)
        assertEquals(
            "None of your wallets has an Ethereum address, so Lumio checked nothing. Add an Ethereum account in Lensly, then pair again.",
            UncheckedReason.NO_ADDRESS.body,
        )
        assertEquals("Open Wallets", UncheckedReason.NO_ADDRESS.action)
    }

    /** Frame list-failed: a row whose revoke did not end at 0 keeps its value, with what happened under it. */
    @Test
    fun aRowWhoseRevokeDidNotEndAtZeroSaysWhatHappened() {
        val rows = ApprovalsFixture.LIST.take(3).map { it.key() }
        val marks = mapOf(rows[0] to RevokeMark.FAILED, rows[1] to RevokeMark.NOT_CHECKED, rows[2] to RevokeMark.STILL_OPEN)
        val page = ApprovalsFixture.page(ApprovalsFixture.done(ApprovalsFixture.LIST), marks = marks) as ApprovalsPage.Listed
        val lines = page.wallets.flatMap { it.accounts }.flatMap { it.lines }.associateBy { it.key }
        assertEquals(listOf("Revoke failed", "Not checked", "Still open"), rows.map { lines.getValue(it).revoke?.words })
        assertTrue(rows.none { lines.getValue(it).revoking })
    }
}
