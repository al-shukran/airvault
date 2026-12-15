package app.lumio.ui.explore

import app.lumio.data.provider.ProviderCatalog
import app.lumio.ui.settings.providerCoverage
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

class LearnArticlesTest {
    @Test
    fun theReadTimeIsCountedFromTheWordsAndIsNeverBelowOneMinute() {
        assertEquals("1 min read", LearnArticle("a", "A", listOf("one two three")).readTime)
        assertEquals(3, LearnArticle("a", "A", listOf(List(401) { "w" }.joinToString(" "))).minutes)
    }

    @Test
    fun everyArticleHasCopyAndAUniqueId() {
        assertEquals(LearnArticles.ALL.size, LearnArticles.ALL.map { it.id }.toSet().size)
        LearnArticles.ALL.forEach { assertTrue(it.paragraphs.isNotEmpty()); assertNotNull(LearnArticles.find(it.id)) }
    }

    @Test
    fun theAirGapArticleSaysWalletKeysAndTheTradingKey() {
        val text = LearnArticles.find("air-gap")!!.paragraphs.joinToString(" ")
        assertTrue(text.contains("AirVault keeps your wallet keys on a phone that never goes online."))
        assertTrue(text.contains("Lumio never holds your wallet keys, so it cannot sign a payment without Lensly."))
        assertTrue(
            text.contains(
                "A listed trading site that you allow may keep a limited trading key in Lumio's browser. " +
                    "That key can trade for your account without Lensly, and those trades can lose your funds.",
            ),
        )
        assertFalse(text.contains("never holds a private key"))
        assertFalse(text.contains("your private keys"))
    }

    @Test
    fun theTradingKeySentenceShowsOnlyWhereTheMarketplaceIsReachable() {
        fun airGap(market: Boolean) = LearnArticles.articles(market).first { it.id == "air-gap" }.paragraphs.joinToString(" ")
        assertTrue(airGap(market = true).contains("trading key"))
        val off = airGap(market = false)
        assertFalse(off.contains("trading"))
        assertTrue(off.contains("Lumio never holds your wallet keys, so it cannot sign a payment without Lensly. Lensly asks Android for no network access"))
    }

    @Test
    fun everyDataAndPriceProviderStatesWhatItSupplies() {
        (ProviderCatalog.dataProviders() + ProviderCatalog.priceProviders()).forEach { assertNotNull(it.id, providerCoverage(it.id)) }
    }
}
