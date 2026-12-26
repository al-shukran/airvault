package app.lumio.pair

import app.lensly.app.export.LabelledPairingGolden
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The pairing announcements a paired wallet keeps: whether its Lensly signs a cancel with every send (#2806 T1) and whether it may add keys
 * to its signature responses (pairing feature 2). A record that announces neither keeps version 6 byte for byte, and records of version 4, 6, 7
 * and 8 read the new flags as false.
 */
class PairRecordsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy {
        VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
    }

    private fun meta(signsCancel: Boolean, mayAddSignatureKeys: Boolean = false) = PairRecords.Meta(
        fingerprint = 0x12345678L,
        createdAtMs = 1L,
        name = "Demo",
        autoNameBase = "Demo",
        ethereumCount = 2,
        bitcoinNames = listOf(null),
        solanaNames = emptyList(),
        algorandNames = emptyList(),
        signsCancel = signsCancel,
        mayAddSignatureKeys = mayAddSignatureKeys,
    )

    @Test
    fun aRecordWithoutTheFeatureIsVersion6ByteForByteAndReadsAsFalse() {
        val bytes = PairRecords.encodeMeta(meta(signsCancel = false))
        assertArrayEquals(hex(META_6), bytes)
        assertFalse(PairRecords.decodeMeta(bytes).signsCancel)
        assertFalse(PairRecords.decodeMeta(bytes).mayAddSignatureKeys)
    }

    @Test
    fun aRecordWithTheFeatureIsVersion7OfTheSameSizeAndReadsAsTrue() {
        val bytes = PairRecords.encodeMeta(meta(signsCancel = true))
        assertArrayEquals(hex("07" + META_6.drop(2)), bytes)
        val read = PairRecords.decodeMeta(bytes)
        assertTrue(read.signsCancel)
        assertFalse(read.mayAddSignatureKeys)
        assertEquals("Demo", read.name)
        assertEquals(listOf<String?>(null), read.bitcoinNames)
    }

    @Test
    fun aRecordThatMayAddSignatureKeysIsVersion9AndBothFeaturesAreVersion10OfTheSameSize() {
        val keysOnly = PairRecords.encodeMeta(meta(signsCancel = false, mayAddSignatureKeys = true))
        assertArrayEquals(hex("09" + META_6.drop(2)), keysOnly)
        val readKeysOnly = PairRecords.decodeMeta(keysOnly)
        assertTrue(readKeysOnly.mayAddSignatureKeys)
        assertFalse(readKeysOnly.signsCancel)
        assertEquals("Demo", readKeysOnly.name)
        assertEquals(listOf<String?>(null), readKeysOnly.bitcoinNames)

        val both = PairRecords.encodeMeta(meta(signsCancel = true, mayAddSignatureKeys = true))
        assertArrayEquals(hex("0a" + META_6.drop(2)), both)
        val readBoth = PairRecords.decodeMeta(both)
        assertTrue(readBoth.signsCancel)
        assertTrue(readBoth.mayAddSignatureKeys)
        assertEquals("Demo", readBoth.name)

        // Records without the feature read it false, including the released layouts.
        assertFalse(PairRecords.decodeMeta(hex(META_1_1)).mayAddSignatureKeys)
        val noNames = PairRecords.encodeMeta(PairRecords.Meta(0x12345678L, 1L, "Demo", "Demo", 2, listOf(null), emptyList(), emptyList(), noNames = true))
        assertFalse(PairRecords.decodeMeta(noNames).mayAddSignatureKeys)
    }

    @Test
    fun aRecordWithoutNamesIsVersion8OfTheSameSizeAndHoldsNoName() {
        val bytes = PairRecords.encodeMeta(PairRecords.Meta(0x12345678L, 1L, "Demo", "Demo", 2, listOf(null), emptyList(), emptyList(), noNames = true))
        assertArrayEquals(hex("08" + META_6.drop(2)), bytes)
        val read = PairRecords.decodeMeta(bytes)
        assertTrue(read.noNames)
        assertFalse(read.written1_1)
        assertEquals(listOf<String?>(null), read.bitcoinNames)

        val named = PairRecords.Meta(0x12345678L, 1L, "Demo", "Demo", 2, listOf("Cold"), emptyList(), emptyList())
        assertTrue(runCatching { PairRecords.encodeMeta(PairRecords.Meta(0x12345678L, 1L, "Demo", "Demo", 2, listOf("Cold"), emptyList(), emptyList(), noNames = true)) }.isFailure)
        val refused = runCatching { PairRecords.decodeMeta(PairRecords.encodeMeta(named).also { it[0] = 8 }) }.exceptionOrNull()
        assertTrue("a record without names that holds a name is refused", refused is IllegalArgumentException)
        assertTrue(runCatching { PairRecords.encodeMeta(PairRecords.Meta(1L, 1L, "Demo", "Demo", 0, emptyList(), emptyList(), emptyList(), signsCancel = true, noNames = true)) }.isFailure)
        assertTrue(runCatching { PairRecords.encodeMeta(PairRecords.Meta(1L, 1L, "Demo", "Demo", 0, emptyList(), emptyList(), emptyList(), mayAddSignatureKeys = true, noNames = true)) }.isFailure)
        // A record that Lumio 1.1.0 wrote is read, never written back, even one with no Ethereum address.
        assertTrue(runCatching { PairRecords.encodeMeta(PairRecords.Meta(1L, 1L, "Demo", "Demo", 0, emptyList(), emptyList(), emptyList(), written1_1 = true)) }.isFailure)
    }

    @Test
    fun aRecordThatLumio1_1WroteReadsAsFalse() {
        val read = PairRecords.decodeMeta(hex(META_1_1))
        assertFalse(read.signsCancel)
        assertEquals(2, read.ethereumCount)
    }

    @Test
    fun aRecordOfAnotherVersionIsRefused() {
        for (version in listOf("05", "0b", "0c")) {
            val refused = runCatching { PairRecords.decodeMeta(hex(version + META_6.drop(2))) }.exceptionOrNull()
            assertTrue("version $version is refused", refused is IllegalArgumentException)
        }
    }

    @Test
    fun aPairingThatAnnouncesTheFeatureIsStoredAndAReleasedCodeClearsIt() {
        val released = PairImport.of(scanned(LabelledPairingGolden.LENSLY_1_3_0_FRAMES))
        assertFalse("a code from Lensly 1.3.0 announces no feature", released.signsCancel)
        assertFalse("a code from Lensly 1.3.0 announces no feature", released.mayAddSignatureKeys)

        PairedWallets.save(session, released.copy(signsCancel = true, mayAddSignatureKeys = true), nowMs = 1L)
        val stored = PairedWallets.list(session).single()
        assertTrue(stored.signsCancel)
        assertTrue(stored.mayAddSignatureKeys)

        // A pairing again from a Lensly that does not announce it replaces the flag, as it replaces every other field.
        PairedWallets.save(session, released, nowMs = 2L)
        val cleared = PairedWallets.list(session).single()
        assertFalse(cleared.signsCancel)
        assertFalse(cleared.mayAddSignatureKeys)
    }

    private fun scanned(frames: List<String>) = requireNotNull(UrScanner().also { scanner -> frames.forEach { scanner.receive(it) } }.result())

    private fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {
        /** The META record that the writer of origin/master 372dcf211 produced for [meta] without the feature: version 6. */
        const val META_6 = "06" + "12345678" + "0000000000000001" + "04" + "44656d6f" + "ff" + "02" + "0100" + "00" + "00"

        /** The META record of Lumio 1.1.0 (PairedWalletsV1_1RecordsTest). */
        const val META_1_1 = "04123456780000018bcfe568000444656d6f02307846323738634635394638326544636638373164363330463238456343383035366632354331" +
            "636462307839343134324234663636353331364433333034433361353935656338336143394338303436353938"
    }
}
