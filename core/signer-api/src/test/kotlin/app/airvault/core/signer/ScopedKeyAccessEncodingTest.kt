package app.airvault.core.signer

import app.airvault.core.model.Curve
import app.airvault.core.model.KeyScope
import app.airvault.core.model.PathTemplate
import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The edges of the encoding of scopes and paths that the island reads (ScopedKeyAccess.kt, islands/src/scope.rs). */
class ScopedKeyAccessEncodingTest {
    private val wildcardScope = listOf(KeyScope(Curve.ED25519_BIP32, listOf(PathTemplate("m/44'/283'/*'")), purpose = "test"))

    @Test
    fun aNegativeIndexHasNoBip32FormAndIsRefusedEvenUnderAWildcard() {
        assertFalse(wildcardScope.allows(Curve.ED25519_BIP32, Path(listOf(hardened(44), hardened(283), PathStep(-1, true)))))
    }

    @Test
    fun aPrefixDeeperThanAKeyPathLeavesTheOtherPrefixesToDecide() {
        val deep = PathTemplate("m/" + List(17) { "0'" }.joinToString(separator = "/"))
        val scopes = listOf(KeyScope(Curve.SECP256K1, listOf(deep, PathTemplate("m/44'")), purpose = "test"))
        assertTrue(scopes.allows(Curve.SECP256K1, Path(listOf(hardened(44)))))
        assertFalse(scopes.allows(Curve.SECP256K1, Path(listOf(hardened(45)))))
    }

    @Test
    fun aSixteenStepPathIsDecidedAndASeventeenStepPathIsRefused() {
        val scopes = listOf(KeyScope(Curve.SECP256K1, listOf(PathTemplate("m/44'")), purpose = "test"))
        val sixteen = List(16) { hardened(if (it == 0) 44 else 0) }
        assertTrue(scopes.allows(Curve.SECP256K1, Path(sixteen)))
        assertFalse(scopes.allows(Curve.SECP256K1, Path(sixteen + hardened(0))))
    }

    @Test
    fun anEmptyPathIsRefusedEvenUnderTheRootPrefix() {
        val root = listOf(KeyScope(Curve.SECP256K1, listOf(PathTemplate("m")), purpose = "test"))
        assertFalse(root.allows(Curve.SECP256K1, Path(emptyList())))
    }

    @Test
    fun eachCurveHasItsOwnCodeSoAScopeOnOneCurveNeverAllowsAnother() {
        for (declared in Curve.entries) {
            val scopes = listOf(KeyScope(declared, listOf(PathTemplate("m/44'")), purpose = "test"))
            for (asked in Curve.entries) {
                assertTrue(scopes.allows(asked, Path(listOf(hardened(44)))) == (asked == declared), "declared=$declared asked=$asked")
            }
        }
    }

    @Test
    fun aWildcardLevelMatchesAnyIndexOfItsHardeningAndNotTheOther() {
        val scopes = wildcardScope
        assertTrue(scopes.allows(Curve.ED25519_BIP32, Path(listOf(hardened(44), hardened(283), hardened(Int.MAX_VALUE)))))
        assertFalse(scopes.allows(Curve.ED25519_BIP32, Path(listOf(hardened(44), hardened(283), PathStep(7, false)))))
    }

    private fun hardened(index: Int): PathStep = PathStep(index, hardened = true)
}
