package app.lensly.ui.settings

import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import kotlin.test.assertEquals
import org.junit.Test

/** The Lumio Mark Only option says what the mark is worth: any app can add it, so the option filters and checks nothing. */
class BitcoinPolicyCopyTest {
    @Test
    fun theLumioMarkOnlyOptionSaysAnyAppCanAddTheMark() {
        assertEquals("Lumio Mark Only", signingSourceLabel(SigningSourcePolicy.COMPANION_ONLY))
        assertEquals(
            "Signs only Bitcoin requests that carry Lumio's mark. Any app can add this mark, so this is a filter, not a security check.",
            signingSourceDescription(SigningSourcePolicy.COMPANION_ONLY),
        )
    }

    @Test
    fun theAnyOnlineWalletOptionIsUnchanged() {
        assertEquals("Any Online Wallet", signingSourceLabel(SigningSourcePolicy.ANY))
        assertEquals("Any online wallet whose code the vault reads.", signingSourceDescription(SigningSourcePolicy.ANY))
    }
}
