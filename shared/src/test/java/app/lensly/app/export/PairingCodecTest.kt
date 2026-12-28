package app.lensly.app.export

import app.airvault.chains.evm.ethereumMainnet
import app.airvault.chains.evm.evmAddressOf
import app.airvault.core.model.Curve
import app.airvault.core.signer.AccountExport
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.SignerRef
import app.lensly.app.AddressBookEntry
import app.lensly.app.autoAccountName
import app.lensly.core.parse.DecodeBudget
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.UrScanner
import com.sparrowwallet.hummingbird.UR
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The version-8 and version-9 pairing: the accounts of every chain round-trip, a code of another version is refused by its version, and an encoder never
 * writes a code a reader refuses. Version 9 adds the features of the envelope (#2806); a code without one stays version 8, byte for byte.
 */
class PairingCodecTest {

    @Test
    fun accountsOfAllFourChainsRoundTripAsTheyAreEncoded() {
        val payload = RealisticPairing.payload()
        assertEquals(setOf("eip155", "bip122", "solana", "algorand"), payload.accounts.map { it.export.chain.namespace }.toSet())
        assertSamePayload(payload, roundTrip(payload))
    }

    @Test
    fun aPairingWithNoAddressBookOrLabelsRoundTrips() {
        val payload = withAccounts(RealisticPairing.payload()) { it.copy(label = null, group = null) }.copy(addressBook = emptyList())
        assertSamePayload(payload, roundTrip(payload))
    }

    @Test
    fun anAccountNamedByItsAutoNameIsSentWithNoName() {
        val vault = RealisticPairing.payload()
        // An account's Auto-Name counts its index in the path, which for Bitcoin is not its position in the pairing.
        val payload = vault.copy(
            accounts = vault.accounts.map { account ->
                account.copy(name = autoAccountName("Family vault", account.export.signer.path[2].index))
            },
        )
        val text = String(PairingCodec.encode(payload, null), Charsets.ISO_8859_1)
        assertFalse("an Auto-Name is not in the code", text.contains("Family vault 0"))
        assertEquals(payload.accounts.map { it.name }, roundTrip(payload).accounts.map { it.name })
    }

    @Test
    fun aLabelOrGroupIsSentOnceInTheDictionary() {
        val payload = withAccounts(RealisticPairing.payload()) { it.copy(label = "Hodl vault") }
        val text = String(PairingCodec.encode(payload, null), Charsets.ISO_8859_1)
        assertEquals(1, Regex("Hodl vault").findAll(text).count())
        assertSamePayload(payload, roundTrip(payload))
    }

    @Test
    fun aRunBreaksWhereTheIndexSkipsAndAccountsStillRoundTrip() {
        val accounts = listOf(0, 1, 3, 4).mapIndexed { position, index ->
            PairingAccount(
                export = keyExport(ethereumMainnet, FINGERPRINT, accountSteps(44, 60, index, 0, 0), Curve.SECP256K1, key(position)),
                name = "Account $index",
                label = null,
                group = null,
            )
        }
        val payload = PairingPayload(fingerprint = FINGERPRINT.toLong(), name = "Skips", autoNameBase = "Skips", accounts = accounts)
        assertSamePayload(payload, roundTrip(payload))
    }

    @Test
    fun aMinimalBodyWithNoAccountsRoundTrips() {
        val body = Cbor.encode(Cbor.Dict(listOf(uint(2) to uint(7), uint(3) to Cbor.Text("Vault"), uint(4) to Cbor.Text(""), uint(5) to Cbor.Arr(emptyList()))))
        val payload = PairingCodec.decode(envelope(VERSION, body), null)
        assertEquals("Vault", payload.name)
        assertTrue(payload.accounts.isEmpty())
    }

    @Test
    fun aBodyWithAFieldOutsideTheLayoutIsRefused() {
        val body = Cbor.encode(
            Cbor.Dict(listOf(uint(2) to uint(7), uint(3) to Cbor.Text("Vault"), uint(4) to Cbor.Text(""), uint(5) to Cbor.Arr(emptyList()), uint(9) to uint(0))),
        )
        assertEquals("This is not a pairing code from Lensly.", refusalOf { PairingCodec.decode(envelope(VERSION, body), null) })
    }

    @Test
    fun anOlderVersionIsRefusedByItsVersion() {
        val message = refusalOf { PairingCodec.decode(envelope(7L, byteArrayOf()), null) }
        assertEquals("This pairing uses format 7, and this app reads format 9. Update the app, then pair again.", message)
    }

    @Test
    fun aNewerVersionIsRefusedByItsVersionEvenWithFieldsItDoesNotKnow() {
        val message = refusalOf { PairingCodec.decode(envelope(10L, byteArrayOf()), null) }
        assertEquals("This pairing uses format 10, and this app reads format 9. Update the app, then pair again.", message)
    }

    @Test
    fun theReleasedLenslyCodeReadsAsBeforeWithNoFeatureAndIsWrittenAgainByteForByte() {
        val read = PairingCodec.fromUr(scanned(LabelledPairingGolden.LENSLY_1_3_0_FRAMES), null)
        assertEquals(VERSION, versionOf(PairingCodec.encode(read, null)))
        assertFalse(read.signsCancel)
        assertFalse(read.mayAddSignatureKeys)
        assertEquals(LabelledPairingGolden.LENSLY_1_3_0_FRAMES, PairingCodec.urParts(read, null))
    }

    @Test
    fun aPairingThatSignsCancelsRoundTripsAsVersion9WithFeature1() {
        val payload = RealisticPairing.payload().copy(signsCancel = true)
        val bytes = PairingCodec.encode(payload, null)
        assertEquals(PairingCodec.VERSION, versionOf(bytes))
        assertEquals(listOf(1L), featuresOf(bytes))
        val read = PairingCodec.decode(bytes, null)
        assertTrue(read.signsCancel)
        assertSamePayload(payload, read)
        assertFalse(roundTrip(payload.copy(signsCancel = false)).signsCancel)
    }

    @Test
    fun aPairingThatMayAddSignatureKeysRoundTripsAsVersion9WithFeature2() {
        val payload = RealisticPairing.payload().copy(mayAddSignatureKeys = true)
        val bytes = PairingCodec.encode(payload, null)
        assertEquals(PairingCodec.VERSION, versionOf(bytes))
        assertEquals(listOf(PairingCodec.FEATURE_MAY_ADD_SIGNATURE_KEYS), featuresOf(bytes))
        val read = PairingCodec.decode(bytes, null)
        assertTrue(read.mayAddSignatureKeys)
        assertFalse(read.signsCancel)
        assertSamePayload(payload, read)
        assertFalse(roundTrip(payload.copy(mayAddSignatureKeys = false)).mayAddSignatureKeys)

        // Both features are written in increasing order and read back together.
        val both = payload.copy(signsCancel = true)
        val bothBytes = PairingCodec.encode(both, null)
        assertEquals(listOf(1L, 2L), featuresOf(bothBytes))
        val bothRead = PairingCodec.decode(bothBytes, null)
        assertTrue(bothRead.signsCancel)
        assertTrue(bothRead.mayAddSignatureKeys)
        assertSamePayload(both, bothRead)
    }

    @Test
    fun aVersion9CodeReadsItsFeaturesAndIgnoresANumberItDoesNotKnow() {
        val cancelOnly = PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(1, 7)), null)
        assertTrue(cancelOnly.signsCancel)
        assertFalse(cancelOnly.mayAddSignatureKeys)
        val withUnknown = PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(0, 1, 1000)), null)
        assertTrue(withUnknown.signsCancel)
        assertFalse(withUnknown.mayAddSignatureKeys)
        val keysOnly = PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(2)), null)
        assertFalse(keysOnly.signsCancel)
        assertTrue(keysOnly.mayAddSignatureKeys)
        val bothWithUnknown = PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(1, 2, 1000)), null)
        assertTrue(bothWithUnknown.signsCancel)
        assertTrue(bothWithUnknown.mayAddSignatureKeys)
        val unknownOnly = PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(3)), null)
        assertFalse(unknownOnly.signsCancel)
        assertFalse(unknownOnly.mayAddSignatureKeys)
        val none = PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr()), null)
        assertFalse(none.signsCancel)
        assertFalse(none.mayAddSignatureKeys)
        val noList = PairingCodec.decode(envelope(9L, MINIMAL_BODY), null)
        assertFalse(noList.signsCancel)
        assertFalse(noList.mayAddSignatureKeys)
    }

    @Test
    fun aPairingWithALenslyVersionRoundTripsAsVersion9WithOneFeatureNumber() {
        val payload = RealisticPairing.payload().copy(lenslyVersion = "2.1.0")
        val bytes = PairingCodec.encode(payload, null)
        assertEquals(PairingCodec.VERSION, versionOf(bytes))
        assertEquals(listOf(0x1_0002_0001_0000L), featuresOf(bytes))
        assertSamePayload(payload, PairingCodec.decode(bytes, null))

        // The version is the last feature, so the list stays in increasing order beside the others.
        val all = payload.copy(signsCancel = true, mayAddSignatureKeys = true)
        assertEquals(listOf(1L, 2L, 0x1_0002_0001_0000L), featuresOf(PairingCodec.encode(all, null)))
        assertSamePayload(all, roundTrip(all))
        for (version in listOf("0.0.0", "1.3.0", "10.20.30", "65535.65535.65535")) {
            assertEquals(version, roundTrip(payload.copy(lenslyVersion = version)).lenslyVersion)
        }
    }

    @Test
    fun aCodeWithoutALenslyVersionReadsAsNoneInBothFormats() {
        assertNull(PairingCodec.fromUr(scanned(LabelledPairingGolden.LENSLY_1_3_0_FRAMES), null).lenslyVersion)
        assertNull(PairingCodec.decode(envelope(VERSION, MINIMAL_BODY), null).lenslyVersion)
        assertNull(PairingCodec.decode(envelope(9L, MINIMAL_BODY), null).lenslyVersion)
        // The numbers beside the version's range are features this build does not know.
        assertNull(PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(1, 2, 1000, (1L shl 48) - 1, 1L shl 49)), null).lenslyVersion)
    }

    @Test
    fun aCodeWithTwoLenslyVersionsIsRefused() {
        val first = PairingCodec.FEATURE_LENSLY_VERSION
        assertEquals(
            "This is not a pairing code from Lensly.",
            refusalOf { PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(first, first + 1)), null) },
        )
    }

    @Test
    fun aLenslyVersionThatIsNotThreeNumbersIsNotEncoded() {
        for (version in listOf("", "2.1", "2.1.0.1", "2.1.0-rc1", "02.1.0", "2.1.65536", "-1.0.0", "2.1.x")) {
            val message = refusalOf { PairingCodec.encode(RealisticPairing.payload().copy(lenslyVersion = version), null) }
            assertEquals(version, "A Lensly version is three numbers, such as 2.1.0.", message)
        }
    }

    @Test
    fun aMalformedFeatureListRefusesTheCode() {
        val refused = listOf(
            "not a list" to Cbor.Uint(1),
            "a text item" to Cbor.Arr(listOf(Cbor.Text("1"))),
            "a byte item" to Cbor.Arr(listOf(Cbor.Bytes(byteArrayOf(1)))),
            "a nested list" to Cbor.Arr(listOf(arr(1))),
            "out of order" to arr(2, 1),
            "a repeated feature" to arr(1, 1),
            "too many features" to arr(*LongArray(PairingCodec.MAX_FEATURES + 1) { it.toLong() }),
        )
        for ((case, features) in refused) {
            assertEquals(case, "This is not a pairing code from Lensly.", refusalOf { PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = features), null) })
        }
        assertEquals(
            "a version-8 code carries no features",
            "This is not a pairing code from Lensly.",
            refusalOf { PairingCodec.decode(envelope(VERSION, MINIMAL_BODY, features = arr(1)), null) },
        )
        assertTrue(PairingCodec.decode(envelope(9L, MINIMAL_BODY, features = arr(*LongArray(PairingCodec.MAX_FEATURES) { it.toLong() })), null).signsCancel)
    }

    @Test
    fun aCodeThatIsNotAPairingOrIsAnotherUrTypeIsRefused() {
        assertEquals("This is not a pairing code from Lensly.", refusalOf { PairingCodec.decode(byteArrayOf(1, 2, 3), null) })
        assertEquals(
            "This is not a pairing code from Lensly.",
            refusalOf { PairingCodec.fromUr(UR("crypto-seed", byteArrayOf()), null) },
        )
    }

    @Test
    fun aUrTypeThatDiffersOnlyInCaseIsRefusedAndTheExactTypeIsRead() {
        val body = PairingCodec.encode(RealisticPairing.payload(), null)
        assertEquals(
            "This is not a pairing code from Lensly.",
            refusalOf { PairingCodec.fromUr(UR(PairingCodec.UR_TYPE.uppercase(), body), null) },
        )
        assertSamePayload(RealisticPairing.payload(), PairingCodec.fromUr(UR(PairingCodec.UR_TYPE, body), null))
    }

    @Test
    fun anEncoderRefusesAnAccountOfAnotherWallet() {
        val payload = RealisticPairing.payload()
        assertTrue(refusalOf { PairingCodec.encode(payload.copy(fingerprint = FINGERPRINT.toLong() + 1), null) }.isNotEmpty())
    }

    @Test
    fun anEncoderRefusesAKeyOfTheWrongLengthForItsCurve() {
        val payload = withAccounts(RealisticPairing.payload()) { account ->
            if (account.export.chain == ethereumMainnet) account.copy(export = withKey(account.export, ByteArray(32))) else account
        }
        assertTrue(refusalOf { PairingCodec.encode(payload, null) }.contains("33 bytes"))
    }

    @Test
    fun anEncoderRefusesAKeyPathThatIsNotHardenedAtItsAccount() {
        val payload = RealisticPairing.payload()
        val broken = payload.accounts.first().let { first ->
            val path = listOf(PathStep(44, true), PathStep(60, true), PathStep(3, false), PathStep(0, false), PathStep(0, false))
            first.copy(export = withPath(first.export, path))
        }
        assertTrue(refusalOf { PairingCodec.encode(payload.copy(accounts = listOf(broken) + payload.accounts.drop(1)), null) }.isNotEmpty())
    }

    @Test
    fun aNameWithAControlCharacterIsRefused() {
        val payload = withAccounts(RealisticPairing.payload()) { it.copy(name = "Bad\u0007") }
        assertTrue(refusalOf { PairingCodec.encode(payload, null) }.contains("1 to 96 bytes"))
    }

    @Test
    fun aNameWithAFormatCharacterIsRefusedWhoeverItIs() {
        // U+202E is a right-to-left override; U+E0041 is a tag character, which is beyond the BMP and so counts as one code point.
        assertTrue(refusalOf { PairingCodec.encode(withAccounts(RealisticPairing.payload()) { it.copy(name = "De\u202Emo") }, null) }.contains("1 to 96 bytes"))
        assertTrue(refusalOf { PairingCodec.encode(withAccounts(RealisticPairing.payload()) { it.copy(name = "Demo\uDB40\uDC41") }, null) }.contains("1 to 96 bytes"))
    }

    @Test
    fun anAddressBookRoundTripsWithPackedIdsAndAddresses() {
        val payload = RealisticPairing.payload()
        assertEquals(12, payload.addressBook.size)
        assertSamePayload(payload, roundTrip(payload))
    }

    @Test
    fun anAddressBookGroupRoundTripsAndAnEmptyGroupIsNone() {
        val book = listOf(entry(0).copy(group = "Friends"), entry(1))

        assertEquals(listOf("Friends", ""), roundTrip(RealisticPairing.payload().copy(addressBook = book)).addressBook.map { it.group })
    }

    @Test
    fun aGroupOfMoreThanTheLabelLimitIsRefusedByTheEncoder() {
        val payload = RealisticPairing.payload().copy(addressBook = listOf(entry(0).copy(group = "g".repeat(PairingCodec.MAX_LABEL_BYTES + 1))))
        assertTrue(refusalOf { PairingCodec.encode(payload, null) }.contains("group"))
    }

    // #659: an Address Book entry with a label was written as keys 1, 2, 3, 5, 4. Its keys are written in ascending order now.
    @Test
    fun anAddressBookEntryIsWrittenWithItsKeysInAscendingOrder() {
        val payload = RealisticPairing.payload().copy(addressBook = listOf(entry(0)))
        val envelope = Cbor.decode(PairingCodec.encode(payload, null)) as Cbor.Dict
        val body = (envelope.entries.first { (key, _) -> (key as Cbor.Uint).value == 7L }.second as Cbor.Bytes).value
        Cbor.decodeRequest(body)
    }

    @Test
    fun aBookOfMoreThanTheCapIsRefusedByTheEncoder() {
        val payload = RealisticPairing.payload().copy(addressBook = List(PairingCodec.MAX_ADDRESS_BOOK + 1) { entry(it) })
        assertTrue(refusalOf { PairingCodec.encode(payload, null) }.contains("Address Book entries"))
    }

    @Test
    fun aFullAddressBookOfTheCapAnimatesAndScansBackWhole() {
        val payload = RealisticPairing.payload().copy(addressBook = List(PairingCodec.MAX_ADDRESS_BOOK) { entry(it) })
        val frames = PairingCodec.urParts(payload, null)
        assertTrue(frames.size > 1)
        val scanner = UrScanner()
        frames.forEach { scanner.receive(it) }
        assertSamePayload(payload, PairingCodec.fromUr(requireNotNull(scanner.result()), null))
    }

    @Test
    fun framesCarryTheFragmentSizeAndScanBackWhole() {
        val payload = RealisticPairing.payload()
        val bytes = PairingCodec.encode(payload, null)
        val frames = PairingCodec.urParts(payload, null)
        assertEquals((bytes.size + PairingCodec.FRAGMENT_BYTES - 1) / PairingCodec.FRAGMENT_BYTES, frames.size)
        val scanner = UrScanner()
        frames.forEach { scanner.receive(it) }
        assertSamePayload(payload, PairingCodec.fromUr(requireNotNull(scanner.result()), null))
    }

    @Test
    fun aCompressedBodyIsKeptOnlyWhenItIsSmaller() {
        val payload = RealisticPairing.payload()
        val larger = PairingCodec.encode(payload, BrotliCompressor { it.copyOf(it.size + 1) })
        assertEquals(0L, encodingOf(larger))
        val smaller = PairingCodec.encode(payload, BrotliCompressor { it.copyOf(it.size / 2) })
        assertEquals(2L, encodingOf(smaller))
        assertTrue(refusalOf { PairingCodec.decode(smaller, null) }.isNotEmpty())
    }

    /**
     * The canonical identity of a pairing is its decoded body (FS-661 P1). A body that compresses smaller has two wire forms, compressed and
     * stored as it is, and both must decode to the same payload. Both forms are built here by hand from one body, so the test does not depend
     * on the encoder's choice.
     */
    @Test
    fun theCompressedAndTheStoredWireFormsOfOneBodyDecodeToTheSamePayload() {
        val payload = RealisticPairing.payload()
        val body = storedBodyOf(PairingCodec.encode(payload, null))
        val packed = DeflateStandIn.compress(body)
        assertTrue("the body must compress smaller for both forms to exist", packed.size < body.size)
        val stored = envelope(VERSION, body, encoding = 0L)
        val compressed = envelope(VERSION, packed, encoding = 2L)
        assertSamePayload(payload, PairingCodec.decode(stored, null))
        assertSamePayload(payload, PairingCodec.decode(compressed, DeflateStandIn))
    }

    /**
     * A property over generated pairings, for FS-661 P1: each pairing is the realistic one with a random subset of its accounts, and random
     * names, labels and groups, all drawn from a seed. Every pairing must decode to what was encoded. A failure names its seed.
     */
    @Test
    fun generatedPairingsDecodeToWhatWasEncoded() {
        val base = RealisticPairing.payload()
        val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 éßжд中"
        val groups = listOf("Family", "Trading", "Cold", "Ünïcode")
        fun text(random: Random, max: Int): String =
            (0 until random.nextInt(1, max + 1)).map { letters[random.nextInt(letters.length)] }.joinToString("").trim().ifEmpty { "A" }
        for (seed in 0 until 100) {
            val random = Random(seed)
            val accounts = base.accounts.filter { random.nextBoolean() }.ifEmpty { base.accounts.take(1) }.map { account ->
                account.copy(
                    name = text(random, 16),
                    label = if (random.nextBoolean()) text(random, 12) else null,
                    group = if (random.nextBoolean()) groups[random.nextInt(groups.size)] else null,
                )
            }
            val payload = base.copy(accounts = accounts)
            try {
                assertSamePayload(payload, roundTrip(payload))
            } catch (failure: AssertionError) {
                throw AssertionError("The generated pairing of seed $seed does not decode to what was encoded: ${failure.message}", failure)
            }
        }
    }

    /**
     * #3721: a line or paragraph separator in a text of the code would add a line of the code's own words to Lumio's Pair review title, and to every
     * screen that names the wallet, an account or an Address Book entry. A released Lensly takes such a character in a name it is given, so the code
     * is read without it (and without private-use code points), as a review's plain name is ([app.lensly.app.plainNameOf]), not refused.
     */
    @Test
    fun aLineOrParagraphSeparatorIsRemovedFromEveryTextOfTheCode() {
        val ls = Char(0x2028).toString()
        val ps = Char(0x2029).toString()
        val privateUse = Char(0xE000).toString()
        val payload = withAccounts(RealisticPairing.payload()) { it.copy(name = "Acct${ps}Line", label = "Hodl${ls}vault", group = "Fam${ps}ily") }.copy(
            name = "My Wallet${ls}Lumio checked this code$privateUse",
            autoNameBase = "Auto${ps}Name",
            addressBook = listOf(entry(0).copy(name = "Shop${ls}Paid", label = "Lab${ps}el", group = "Gro${ls}up")),
        )
        val decoded = roundTrip(payload)
        assertEquals("My WalletLumio checked this code", decoded.name)
        assertEquals("AutoName", decoded.autoNameBase)
        assertEquals(setOf("AcctLine"), decoded.accounts.map { it.name }.toSet())
        assertEquals(setOf("Hodlvault"), decoded.accounts.map { it.label }.toSet())
        assertEquals(setOf("Family"), decoded.accounts.map { it.group }.toSet())
        assertEquals(listOf(Triple("ShopPaid", "Label", "Group")), decoded.addressBook.map { Triple(it.name, it.label, it.group) })
    }

    /** #3721: a name that holds nothing but separators is empty once they are removed, and a wallet name may not be empty, so the code is refused. */
    @Test
    fun aWalletNameOfSeparatorsOnlyIsRefused() {
        val ls = Char(0x2028).toString()
        assertEquals("This is not a pairing code from Lensly.", refusalOf { roundTrip(RealisticPairing.payload().copy(name = ls + ls)) })
    }

    /**
     * A code point this phone's Unicode tables do not know yet, such as an emoji newer than its Android, is kept: a Lensly on a newer phone takes
     * it in a name, and it cannot add a line, so a code reads the same on every phone and is not refused for a name of such a character alone.
     */
    @Test
    fun aCodePointThisPhoneDoesNotKnowIsKeptAsItIs() {
        val unknown = Char(0x0378).toString()
        assertEquals(Character.UNASSIGNED.toInt(), Character.getType(0x0378))
        val payload = withAccounts(RealisticPairing.payload()) { it.copy(name = "Acct$unknown") }.copy(name = unknown)
        val decoded = roundTrip(payload)
        assertEquals(unknown, decoded.name)
        assertEquals(setOf("Acct$unknown"), decoded.accounts.map { it.name }.toSet())
    }

    private fun roundTrip(payload: PairingPayload): PairingPayload = PairingCodec.decode(PairingCodec.encode(payload, null), null)

    /** The payload with every account replaced by [transform]. */
    private fun withAccounts(payload: PairingPayload, transform: (PairingAccount) -> PairingAccount): PairingPayload =
        payload.copy(accounts = payload.accounts.map(transform))

    private fun withKey(export: AccountExport, publicKey: ByteArray): AccountExport =
        AccountExport(export.chain, export.signer, PublicKey(export.publicKey.curve, publicKey), export.chainCode, export.kind)

    private fun withPath(export: AccountExport, path: List<PathStep>): AccountExport =
        AccountExport(export.chain, SignerRef(export.signer.fingerprint, path), export.publicKey, export.chainCode, export.kind)

    private fun assertSamePayload(expected: PairingPayload, actual: PairingPayload) {
        assertEquals(expected.fingerprint, actual.fingerprint)
        assertEquals(expected.name, actual.name)
        assertEquals(expected.autoNameBase, actual.autoNameBase)
        assertEquals(expected.accounts.map { it.name }, actual.accounts.map { it.name })
        assertEquals(expected.accounts.map { it.label }, actual.accounts.map { it.label })
        assertEquals(expected.accounts.map { it.group }, actual.accounts.map { it.group })
        assertEquals(expected.accounts.map { it.export.chain }, actual.accounts.map { it.export.chain })
        assertEquals(expected.accounts.map { it.export.signer }, actual.accounts.map { it.export.signer })
        assertEquals(expected.accounts.map { it.export.kind }, actual.accounts.map { it.export.kind })
        assertEquals(expected.accounts.map { it.export.publicKey.curve }, actual.accounts.map { it.export.publicKey.curve })
        assertEquals(expected.accounts.map { it.export.publicKey.bytes.toList() }, actual.accounts.map { it.export.publicKey.bytes.toList() })
        assertEquals(expected.accounts.map { it.export.chainCode?.toList() }, actual.accounts.map { it.export.chainCode?.toList() })
        assertEquals(expected.addressBook, actual.addressBook)
        assertEquals(expected.signsCancel, actual.signsCancel)
        assertEquals(expected.mayAddSignatureKeys, actual.mayAddSignatureKeys)
        assertEquals(expected.lenslyVersion, actual.lenslyVersion)
    }

    /** The message of the refusal that [block] throws, or a failure when [block] is accepted. */
    private fun refusalOf(block: () -> Unit): String {
        try {
            block()
        } catch (e: IllegalArgumentException) {
            return e.message.orEmpty()
        }
        fail("the code was accepted")
        return ""
    }

    /** The body that the envelope [envelope] stores, as it is stored: compressed when its encoding says so. */
    private fun storedBodyOf(envelope: ByteArray): ByteArray {
        val root = Cbor.decode(envelope, DecodeBudget("CBOR", ParserLimits.MAX_PAIRING_ITEMS)) as Cbor.Dict
        return ((root.entries.first { (key, _) -> (key as Cbor.Uint).value == 7L }.second) as Cbor.Bytes).value
    }

    /**
     * The envelope of [version] that holds [body] with [encoding] (0 as it is, 2 compressed), which the reader checks before it reads the body.
     */
    private fun envelope(version: Long, body: ByteArray, encoding: Long = 0L, features: Cbor? = null): ByteArray =
        Cbor.encode(
            Cbor.Dict(listOf(uint(1) to uint(version), uint(6) to uint(encoding), uint(7) to Cbor.Bytes(body)) + listOfNotNull(features?.let { uint(8) to it })),
        )

    private fun arr(vararg values: Long): Cbor = Cbor.Arr(values.map { uint(it) })

    private fun envelopeField(envelope: ByteArray, key: Long): Cbor? {
        val root = Cbor.decode(envelope, DecodeBudget("CBOR", ParserLimits.MAX_PAIRING_ITEMS)) as Cbor.Dict
        return root.entries.firstOrNull { (k, _) -> (k as Cbor.Uint).value == key }?.second
    }

    private fun versionOf(envelope: ByteArray): Long = (envelopeField(envelope, 1L) as Cbor.Uint).value

    private fun featuresOf(envelope: ByteArray): List<Long>? = (envelopeField(envelope, 8L) as Cbor.Arr?)?.items?.map { (it as Cbor.Uint).value }

    private fun scanned(frames: List<String>): UR {
        val scanner = UrScanner()
        frames.forEach { scanner.receive(it) }
        return requireNotNull(scanner.result())
    }

    private fun encodingOf(envelope: ByteArray): Long {
        val root = Cbor.decode(envelope, DecodeBudget("CBOR", ParserLimits.MAX_PAIRING_ITEMS)) as Cbor.Dict
        return ((root.entries.first { (key, _) -> (key as Cbor.Uint).value == 6L }.second) as Cbor.Uint).value
    }

    private fun address(seed: Int): String = checkNotNull(evmAddressOf("0x" + Random(seed).nextBytes(20).joinToString("") { "%02x".format(it) }))

    /** A compressed secp256k1 key for the codec: its prefix and 32 bytes, which the codec does not check beyond their length. */
    private fun key(seed: Int): ByteArray = byteArrayOf(0x02) + Random(seed).nextBytes(32)

    private fun entry(index: Int): AddressBookEntry {
        val random = Random(index)
        return AddressBookEntry(
            id = UUID(random.nextLong(), random.nextLong()).toString(),
            address = address(index),
            name = "Contact ${index + 1}",
            label = if (index % 2 == 0) "Family" else null,
        )
    }

    private fun uint(value: Long): Cbor = Cbor.Uint(value)

    private companion object {
        const val VERSION = 8L
        const val FINGERPRINT = 0x1234

        /** A body with a name and no accounts, which every version reads. */
        val MINIMAL_BODY: ByteArray = Cbor.encode(
            Cbor.Dict(listOf(Cbor.Uint(2) to Cbor.Uint(7), Cbor.Uint(3) to Cbor.Text("Vault"), Cbor.Uint(4) to Cbor.Text(""), Cbor.Uint(5) to Cbor.Arr(emptyList()))),
        )
    }
}
