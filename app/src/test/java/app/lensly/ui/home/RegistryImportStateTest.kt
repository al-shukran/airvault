package app.lensly.ui.home

import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.update.RegistryPackage
import app.lensly.core.registry.update.RegistryUpdateException
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

class RegistryImportStateTest {
    @Test
    fun anAlteredPackageFailsTheSignatureCheck() {
        assertEquals(
            "Signature check failed. The file was altered, or it was not signed with the release key.",
            refusalReason(RegistryUpdateException.BadSignature()),
        )
    }

    @Test
    fun aPackageFromAnUntrustedOrRevokedKeyNamesTheKey() {
        assertTrue(refusalReason(RegistryUpdateException.UnknownKey("8e550bd7fc1c9e21")).contains("8e550bd7fc1c9e21"))
        assertTrue(refusalReason(RegistryUpdateException.RevokedKey("8e550bd7fc1c9e21")).startsWith("Signed with a revoked key"))
    }

    @Test
    fun aLostKeystoreSaysOnlyTheRecoveryKeyInstalls() {
        assertTrue(refusalReason(RegistryUpdateException.KeystoreReset()).contains("recovery key"))
    }

    @Test
    fun anUnsupportedFormatNamesTheVersionThisAppReads() {
        assertEquals(
            "Registry format version 1 is not supported. This application reads format version 2.",
            refusalReason(RegistryUpdateException.UnsupportedFormat(version = 1, supported = 2)),
        )
    }

    @Test
    fun anOlderSequenceNamesBothSequences() {
        assertEquals(
            "Sequence 1 is not newer than the installed sequence 2. An older package cannot roll the catalog back.",
            refusalReason(RegistryUpdateException.NotNewer(installed = 2, offered = 1)),
        )
    }

    @Test
    fun aConflictShowsTheConflictMessage() {
        assertEquals(
            "Conflict: chain 1 is already in the baked catalog.",
            refusalReason(RegistryUpdateException.Conflict("chain 1 is already in the baked catalog")),
        )
    }

    @Test
    fun aPackageForANewerCatalogSchemaSaysThisPhoneCannotReadIt() {
        assertEquals(
            "This phone cannot read this package. It was made for a newer Lensly.",
            refusalReason(RegistryUpdateException.Incompatible(required = 3, supported = 2)),
        )
    }

    @Test
    fun aFileThatCannotBeReadGetsAGenericReason() {
        assertEquals("The package could not be read or stored.", refusalReason(IOException("gone")))
    }

    @Test
    fun anAcceptedPackageListsWhatItAdded() {
        val linea = NetworkEntry(59144L, "Linea", "ETH", 18, FeeModel.L2_ROLLUP, "Lineascan", false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null)
        val usdc = TokenEntry(59144L, "0x176211869ca2b568f2a7d4ee941e073a821ee1ff", "USDC", "USD Coin", 6)
        val pkg = RegistryPackage(sequence = 1, createdAt = "2026-11-10", networks = listOf(linea), tokens = listOf(usdc), signerKeyId = "0123456789abcdef")

        assertEquals(
            ImportState.Installed(sequence = 1, networks = listOf(linea), tokens = listOf(usdc)),
            importedState(pkg),
        )
    }
}
