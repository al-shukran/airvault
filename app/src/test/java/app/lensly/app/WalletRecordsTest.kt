package app.lensly.app

import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.WalletFolder
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.AccountXpub
import fr.acinq.bitcoin.ByteVector
import java.io.UTFDataFormatException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/** The public key of the test key 0x4c08...2318 and the address it controls. */
private val SAMPLE_PUBLIC_KEY = AccountAddresses.publicKeyOfPrivateKey(
    Numeric.hexStringToByteArray("4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318"),
)
private const val SAMPLE_ADDRESS = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"

class WalletRecordsTest {
    private val id = "11111111-2222-3333-4444-555555555555"
    private val words = List(23) { "abandon" } + "art"
    private val xpub = AccountXpub(
        publicKey = ByteArray(33) { (it + 1).toByte() },
        chainCode = ByteArray(32) { (it + 101).toByte() },
        parentFingerprint = 0x3442193e,
    )

    /** A valid secp256k1 key: it is below the curve order, and it is not zero. */
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun metaRoundTripKeepsEveryField() {
        val meta = WalletMeta(
            id = id,
            name = "Savings",
            createdAtMs = 1_800_000_000_123L,
            deviceGenerated = true,
            accountCount = 3,
            masterFingerprintHex = "3442193e",
            accountKeys = List(3) { xpub },
        )

        val decoded = WalletRecords.decodeMeta(meta.id, WalletRecords.encodeMeta(meta))

        assertEquals(meta.name, decoded.name)
        assertEquals(meta.createdAtMs, decoded.createdAtMs)
        assertEquals(meta.deviceGenerated, decoded.deviceGenerated)
        assertEquals(meta.accountCount, decoded.accountCount)
        assertEquals(meta.masterFingerprintHex, decoded.masterFingerprintHex)
        assertEquals(WalletKind.MNEMONIC, decoded.kind)
        assertEquals(3, decoded.accountKeys.size)
        val decodedXpub = decoded.accountKeys.first()
        assertContentEquals(xpub.publicKey, decodedXpub.publicKey)
        assertContentEquals(xpub.chainCode, decodedXpub.chainCode)
        assertEquals(xpub.parentFingerprint, decodedXpub.parentFingerprint)
    }

    @Test
    fun singleKeyMetaRoundTripHasNoAccountKeyOrFingerprint() {
        val meta = WalletMeta(
            id = id,
            name = "Imported",
            createdAtMs = 7L,
            deviceGenerated = false,
            accountCount = 1,
            masterFingerprintHex = null,
            accountKeys = emptyList(),
            kind = WalletKind.SINGLE_KEY,
            singleKeyPublicKey = SAMPLE_PUBLIC_KEY,
        )

        val decoded = WalletRecords.decodeMeta(id, WalletRecords.encodeMeta(meta))

        assertEquals(WalletKind.SINGLE_KEY, decoded.kind)
        assertEquals("Imported", decoded.name)
        assertEquals(1, decoded.accountCount)
        assertNull(decoded.masterFingerprintHex)
        assertTrue(decoded.accountKeys.isEmpty())
        assertContentEquals(SAMPLE_PUBLIC_KEY, decoded.singleKeyPublicKey)
        assertEquals(SAMPLE_ADDRESS, decoded.singleKeyAddress)
    }

    /** A Single Key META record stores the 33-byte public key last; one that is not a compressed key on the curve is refused (#3142). */
    @Test
    fun aStoredSingleKeyThatIsNotACompressedPublicKeyIsRefused() {
        val bytes = WalletRecords.encodeMeta(singleKeyMeta("Imported"))
        val keyAt = bytes.size - 33
        assertContentEquals(SAMPLE_PUBLIC_KEY, bytes.copyOfRange(keyAt, bytes.size))
        val notKeys = listOf(
            byteArrayOf(0x04) + SAMPLE_PUBLIC_KEY.copyOfRange(1, 33),
            byteArrayOf(0x00) + SAMPLE_PUBLIC_KEY.copyOfRange(1, 33),
            // x = 2^256 - 1, past the field size.
            byteArrayOf(0x02) + ByteArray(32) { 0xFF.toByte() },
            // x = 5: x^3 + 7 = 132 is not a square modulo p, so no point has it.
            byteArrayOf(0x02) + ByteArray(31) + byteArrayOf(5),
        )
        for (notKey in notKeys) {
            val damaged = bytes.copyOf()
            notKey.copyInto(damaged, keyAt)
            assertFailsWith<IllegalArgumentException>(Numeric.toHexString(notKey)) { WalletRecords.decodeMeta(id, damaged) }
        }
    }

    /** The largest Single Key META record, with a 32-character name of 3-byte characters, takes 163 bytes of its 8,192-byte record. */
    @Test
    fun theLargestSingleKeyMetaFitsItsRecord() {
        val name = "\u4E2D".repeat(DISPLAY_NAME_MAX_LENGTH)
        val bytes = WalletRecords.encodeMeta(singleKeyMeta(name))

        // Version, kind, name (2 + 96), time, device flag, count, two flags, the App record byte, the profile records (a flag and 13 bytes),
        // public key.
        assertEquals(1 + 1 + 2 + 96 + 8 + 1 + 4 + 1 + 1 + 1 + 1 + 13 + 33, bytes.size)
        assertTrue(bytes.size <= WalletFolder.META_CAPACITY)
        assertEquals(name, WalletRecords.decodeMeta(id, bytes).name)
    }

    private fun singleKeyMeta(name: String) = WalletMeta(
        id = id,
        name = name,
        createdAtMs = 7L,
        deviceGenerated = false,
        accountCount = 1,
        masterFingerprintHex = null,
        accountKeys = emptyList(),
        kind = WalletKind.SINGLE_KEY,
        singleKeyPublicKey = SAMPLE_PUBLIC_KEY,
    )

    @Test
    fun aSingleKeyMetaWithOtherThanOneAccountIsRefused() {
        val bytes = WalletRecords.encodeMeta(
            WalletMeta(
                id = id,
                name = "Imported",
                createdAtMs = 7L,
                deviceGenerated = false,
                accountCount = 1,
                masterFingerprintHex = null,
                accountKeys = emptyList(),
                kind = WalletKind.SINGLE_KEY,
                singleKeyPublicKey = SAMPLE_PUBLIC_KEY,
            ),
        )
        // The account count is the int after the name, the creation time and the device flag: its last byte is at offset 24.
        for (count in listOf(0, 2)) {
            bytes[24] = count.toByte()
            assertFailsWith<IllegalArgumentException> { WalletRecords.decodeMeta(id, bytes) }
        }
    }

    @Test
    fun aStoredWalletNameThatIsNotADisplayNameIsRefused() {
        val meta = WalletMeta(
            id = id,
            name = "Savings",
            createdAtMs = 7L,
            deviceGenerated = false,
            accountCount = 1,
            masterFingerprintHex = "3442193e",
            accountKeys = listOf(xpub),
        )
        // The name starts at offset 4, after the version, the kind and its UTF length, so its 'v' is at offset 6. A raw 00 byte reads as
        // U+0000 (writeUTF writes it as C0 80, but readUTF reads both), and 07 reads as U+0007: both are control characters.
        for (byte in listOf(0x00, 0x07)) {
            val bytes = WalletRecords.encodeMeta(meta)
            bytes[6] = byte.toByte()
            assertFailsWith<IllegalArgumentException>("%02X".format(byte)) { WalletRecords.decodeMeta(id, bytes) }
        }
        // A hidden format character and a question mark are refused as the wallet name record refuses them.
        for (name in listOf("Sav\u202Eings", "Savings?", "")) {
            val bytes = WalletRecords.encodeMeta(meta.copy(name = name))
            assertFailsWith<IllegalArgumentException>(name) { WalletRecords.decodeMeta(id, bytes) }
        }
    }

    @Test
    fun aStoredMasterFingerprintThatIsNotEightLowerCaseHexDigitsIsRefused() {
        val meta = WalletMeta(
            id = id,
            name = "Savings",
            createdAtMs = 7L,
            deviceGenerated = false,
            accountCount = 1,
            masterFingerprintHex = "3442193e",
            accountKeys = listOf(xpub),
        )
        // The fingerprint's UTF length is at offset 41, after the name ("Savings" ends at 11), the time, the device flag, the count, the two
        // flags, the App byte and the profile records (14 bytes), so its second digit is at offset 44. A raw 00 byte reads as U+0000, and 07
        // as U+0007.
        for (byte in listOf(0x00, 0x07)) {
            val bytes = WalletRecords.encodeMeta(meta)
            assertEquals('4'.code, bytes[44].toInt())
            bytes[44] = byte.toByte()
            assertFailsWith<IllegalArgumentException>("%02X".format(byte)) { WalletRecords.decodeMeta(id, bytes) }
        }
        for (fingerprint in listOf("3442193E", "3442193", "3442193e0", "")) {
            val bytes = WalletRecords.encodeMeta(meta.copy(masterFingerprintHex = fingerprint))
            assertFailsWith<IllegalArgumentException>(fingerprint) { WalletRecords.decodeMeta(id, bytes) }
        }
    }

    @Test
    fun anUnknownWalletKindIsRejected() {
        val bytes = WalletRecords.encodeMeta(
            WalletMeta(
                id = id,
                name = "Imported",
                createdAtMs = 7L,
                deviceGenerated = false,
                accountCount = 1,
                masterFingerprintHex = null,
                accountKeys = emptyList(),
                kind = WalletKind.SINGLE_KEY,
                singleKeyPublicKey = SAMPLE_PUBLIC_KEY,
            ),
        )
        bytes[1] = 7
        assertFailsWith<IllegalArgumentException> { WalletRecords.decodeMeta(id, bytes) }
    }

    @Test
    fun secretRoundTripWithAndWithoutPassphrase() {
        val plain = assertIs<WalletSecret.Mnemonic>(WalletRecords.decodeSecret(WalletRecords.encodeSecret(words, null)))
        assertEquals(words, plain.words.map { String(it) })
        assertNull(plain.passphrase)

        val withPassphrase = assertIs<WalletSecret.Mnemonic>(
            WalletRecords.decodeSecret(WalletRecords.encodeSecret(words, "TREZOR")),
        )
        assertEquals("TREZOR", withPassphrase.passphrase?.let { String(it) })
    }

    @Test
    fun secretDecodesEveryCharacterWriteUtfWrote() {
        // Two-byte and three-byte UTF-8, a NUL (two bytes in writeUTF's modified UTF-8), and a surrogate pair.
        val passphrase = "Ωé\u0000😀 ㎍"
        val encoded = WalletRecords.encodeSecret(words, passphrase)
        val decoded = assertIs<WalletSecret.Mnemonic>(WalletRecords.decodeSecret(encoded))
        assertEquals(passphrase, decoded.passphrase?.let { String(it) })
    }

    @Test
    fun aSecretWithABadContinuationByteIsRefused() {
        // é (C3 A9) and ㎍ (E3 8E 8D), each with one continuation byte swapped for a byte that is not 10xxxxxx.
        listOf(
            intArrayOf(0xc3, 0x29),
            intArrayOf(0xc3, 0xe9),
            intArrayOf(0xe3, 0x0e, 0x8d),
            intArrayOf(0xe3, 0x8e, 0x4d),
            intArrayOf(0xe3, 0x8e, 0xcd),
        ).forEach { bytes -> assertMalformedPassphraseIsRefused(bytes) }
    }

    @Test
    fun aSecretWithAnOverlongTwoByteFormIsRefused() {
        // U+0041 and U+007F as two bytes. writeUTF writes them as one.
        listOf(intArrayOf(0xc1, 0x81), intArrayOf(0xc1, 0xbf), intArrayOf(0xc0, 0x81)).forEach { bytes ->
            assertMalformedPassphraseIsRefused(bytes)
        }
    }

    @Test
    fun aSecretWithAnOverlongThreeByteFormIsRefused() {
        // U+0000, U+0041 and U+07FF as three bytes. writeUTF writes them as two, or as one.
        listOf(intArrayOf(0xe0, 0x80, 0x80), intArrayOf(0xe0, 0x81, 0x81), intArrayOf(0xe0, 0x9f, 0xbf)).forEach { bytes ->
            assertMalformedPassphraseIsRefused(bytes)
        }
    }

    @Test
    fun aSecretWithARawZeroByteIsRefused() {
        // U+0000 as one 00 byte, alone and between letters. writeUTF writes it as C0 80.
        listOf(intArrayOf(0x00), intArrayOf(0x61, 0x00, 0x62)).forEach { bytes -> assertMalformedPassphraseIsRefused(bytes) }
    }

    /** Builds a mnemonic record by hand whose passphrase holds [utf] (after "ok"), and checks that decoding it is refused. */
    private fun assertMalformedPassphraseIsRefused(utf: IntArray) {
        val head = WalletRecords.encodeSecret(words, null).dropLast(1) // the last byte is the "no passphrase" flag
        val payload = listOf('o'.code, 'k'.code) + utf.toList()
        val record = (head + 1.toByte() + payload.size.shr(8).toByte() + payload.size.toByte() + payload.map { it.toByte() }).toByteArray()
        assertFailsWith<UTFDataFormatException>(utf.joinToString(" ") { "%02X".format(it) }) { WalletRecords.decodeSecret(record) }
    }

    @Test
    fun singleKeySecretRoundTrips() {
        val secret = assertIs<WalletSecret.SingleKey>(
            WalletRecords.decodeSecret(WalletRecords.encodeSingleKeySecret(key)),
        )

        assertContentEquals(key, secret.privateKey)
    }

    @Test
    fun aSingleKeySecretOutsideTheCurveIsRefused() {
        val zero = WalletRecords.encodeSingleKeySecret(ByteArray(32))
        assertFailsWith<IllegalArgumentException> { WalletRecords.decodeSecret(zero) }
    }

    @Test
    fun unknownRecordVersionIsRejected() {
        val bytes = WalletRecords.encodeSecret(List(24) { "abandon" }, null)
        bytes[0] = 9
        assertFailsWith<IllegalArgumentException> { WalletRecords.decodeSecret(bytes) }
    }

    @Test
    fun secretWithoutWordsIsRefused() {
        assertFailsWith<IllegalArgumentException> { WalletRecords.encodeSecret(emptyList(), null) }
    }

    /**
     * FS-661 P1 counts on this layout (islands/src/pairing.rs, `every_name_lensly_can_send_fits`): the proof takes the Bitcoin record as 9 bytes,
     * then at least 9 for each account, and for a named one at least 4 more and its name in modified UTF-8. The record takes 9 bytes, then 72 for
     * each account (its network, Script Type and index, its 65-byte account key and its profile byte, #3103), and for a named one 4 more and its
     * name. That is how Lumio knows its wallet record keeps every name Lensly sends, so a layout that takes fewer bytes must be checked against
     * that proof first.
     */
    @Test
    fun aBitcoinRecordTakesTheBytesThatLumiosNameRoomProofCounts() {
        val name = "名".repeat(DISPLAY_NAME_MAX_LENGTH)
        val accounts = (0 until 3).map { index ->
            val profile = AccountProfile(name = name.takeIf { index == 1 })
            BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, index, ByteVector(ByteArray(65)), "bc1q" + "q".repeat(38), profile)
        }
        val expected = 9 + accounts.size * 72 + 4 + name.toByteArray(Charsets.UTF_8).size

        assertEquals(expected, WalletRecords.encodeBitcoinRecord(BitcoinRecord(accounts)).size)
    }

    /**
     * The largest Mnemonic META record, with a 32-character name of 3-byte characters, 100 accounts, all three App records and every profile
     * record, takes 7,844 bytes of its 8,192-byte record.
     */
    @Test
    fun theLargestMnemonicMetaFitsItsRecord() {
        val name = "\u4E2D".repeat(DISPLAY_NAME_MAX_LENGTH)
        val meta = WalletMeta(
            id = id,
            name = name,
            createdAtMs = 1L,
            deviceGenerated = false,
            accountCount = 100,
            masterFingerprintHex = "3442193e",
            accountKeys = List(100) { xpub },
            appRecords = setOf(WalletApp.BITCOIN, WalletApp.SOLANA, WalletApp.ALGORAND),
            accountProfileRecords = (0 until 100).toSet(),
            walletProfileRecord = true,
        )
        val bytes = WalletRecords.encodeMeta(meta)

        // Version, kind, name (2 + 96), time, device flag, count, two flags, the App record byte, the profile records (a flag and 13 bytes),
        // fingerprint (2 + 8), key count, and per account a public key and a chain code (each a length and its bytes) and a parent fingerprint.
        assertEquals(1 + 1 + 2 + 96 + 8 + 1 + 4 + 1 + 1 + 1 + 1 + 13 + 2 + 8 + 4 + 100 * (4 + 33 + 4 + 32 + 4), bytes.size)
        assertEquals(7_844, bytes.size)
        assertTrue(bytes.size <= WalletFolder.META_CAPACITY)
        val decoded = WalletRecords.decodeMeta(id, bytes)
        assertEquals(meta.appRecords, decoded.appRecords)
        assertEquals(meta.accountProfileRecords, decoded.accountProfileRecords)
        assertTrue(decoded.walletProfileRecord)
    }

    /** The META record names the Apps whose own record the wallet holds, one bit each after the complete flag, and refuses a bit it does not know (#3044). */
    @Test
    fun metaKeepsTheAppsWhoseOwnRecordTheWalletHolds() {
        val base = WalletMeta(
            id = id,
            name = "Savings",
            createdAtMs = 1L,
            deviceGenerated = false,
            accountCount = 0,
            masterFingerprintHex = "3442193e",
            accountKeys = emptyList(),
        )
        val apps = listOf(WalletApp.BITCOIN, WalletApp.SOLANA, WalletApp.ALGORAND)
        for (mask in 0 until 8) {
            val named = apps.filterIndexed { bit, _ -> mask and (1 shl bit) != 0 }.toSet()
            assertEquals(named, WalletRecords.decodeMeta(id, WalletRecords.encodeMeta(base.copy(appRecords = named))).appRecords, "$mask")
        }
        // Ethereum keeps its accounts in the META record and has no record of its own to name.
        assertFailsWith<IllegalArgumentException> { WalletRecords.encodeMeta(base.copy(appRecords = setOf(WalletApp.ETHEREUM))) }

        // Version, kind, name (a length and 7 bytes), created-at, device-generated, account count, backed up, complete: then the App byte.
        val at = 1 + 1 + 2 + 7 + 8 + 1 + 4 + 1 + 1
        val bytes = WalletRecords.encodeMeta(base.copy(appRecords = setOf(WalletApp.SOLANA)))
        assertEquals(8, bytes[0].toInt())
        assertEquals(2, bytes[at].toInt())
        for (unknown in listOf(8, 16, 64, 128, 255)) {
            assertFailsWith<IllegalArgumentException>("$unknown") { WalletRecords.decodeMeta(id, bytes.copyOf().also { it[at] = unknown.toByte() }) }
        }

        // A Single Key wallet holds no App record, and a META record that names one is refused.
        assertFailsWith<IllegalArgumentException> { WalletRecords.encodeMeta(singleKeyMeta("Imported").copy(appRecords = setOf(WalletApp.BITCOIN))) }
        val single = WalletRecords.encodeMeta(singleKeyMeta("Imported"))
        val singleAt = 1 + 1 + 2 + 8 + 8 + 1 + 4 + 1 + 1
        assertEquals(0, single[singleAt].toInt())
        assertFailsWith<IllegalArgumentException> { WalletRecords.decodeMeta(id, single.copyOf().also { it[singleAt] = 1 }) }
    }

    /**
     * The META record names the profile records the wallet holds after the App byte: a flag for the wallet's, then one bit for each account's,
     * account N in bit N % 8 of byte N / 8 of 13 bytes. An account a wallet cannot keep is refused, written or read (#3187).
     */
    @Test
    fun metaKeepsTheProfileRecordsTheWalletHolds() {
        val base = WalletMeta(
            id = id,
            name = "Savings",
            createdAtMs = 1L,
            deviceGenerated = false,
            accountCount = 0,
            masterFingerprintHex = "3442193e",
            accountKeys = emptyList(),
        )
        for (named in listOf(emptySet(), setOf(0), setOf(7, 8), setOf(0, 42, 99), (0 until 100).toSet())) {
            for (wallet in listOf(false, true)) {
                val decoded = WalletRecords.decodeMeta(id, WalletRecords.encodeMeta(base.copy(accountProfileRecords = named, walletProfileRecord = wallet)))
                assertEquals(named, decoded.accountProfileRecords, "$named")
                assertEquals(wallet, decoded.walletProfileRecord, "$named")
            }
        }
        assertFailsWith<IllegalArgumentException> { WalletRecords.encodeMeta(base.copy(accountProfileRecords = setOf(100))) }
        assertFailsWith<IllegalArgumentException> { WalletRecords.encodeMeta(base.copy(accountProfileRecords = setOf(-1))) }

        // Version, kind, name (a length and 7 bytes), created-at, device-generated, account count, backed up, complete, the App byte: then
        // the wallet's flag and the 13 bytes of the accounts'.
        val at = 1 + 1 + 2 + 7 + 8 + 1 + 4 + 1 + 1 + 1
        val bytes = WalletRecords.encodeMeta(base.copy(accountProfileRecords = setOf(0, 9, 99), walletProfileRecord = true))
        assertEquals(1, bytes[at].toInt())
        assertEquals(1, bytes[at + 1].toInt())
        assertEquals(2, bytes[at + 2].toInt())
        assertEquals(8, bytes[at + 13].toInt())
        // Bits 100 to 103 of the last byte name no account a wallet can keep.
        for (unknown in listOf(16, 32, 64, 128)) {
            assertFailsWith<IllegalArgumentException>("$unknown") { WalletRecords.decodeMeta(id, bytes.copyOf().also { it[at + 13] = unknown.toByte() }) }
        }

        // A Single Key wallet names its account's and its own profile records in the same place.
        val single = singleKeyMeta("Imported").copy(accountProfileRecords = setOf(0), walletProfileRecord = true)
        val singleAt = 1 + 1 + 2 + 8 + 8 + 1 + 4 + 1 + 1 + 1
        val singleBytes = WalletRecords.encodeMeta(single)
        assertEquals(1, singleBytes[singleAt].toInt())
        assertEquals(1, singleBytes[singleAt + 1].toInt())
        val decodedSingle = WalletRecords.decodeMeta(id, singleBytes)
        assertEquals(setOf(0), decodedSingle.accountProfileRecords)
        assertTrue(decodedSingle.walletProfileRecord)
    }
}
