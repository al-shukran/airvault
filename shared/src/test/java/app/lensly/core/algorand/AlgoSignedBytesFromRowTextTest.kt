package app.lensly.core.algorand

import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.Asa
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AsaCatalog
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.text
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * FS-656 property 2 for Algorand: each row that names a signed field shows the signed value. The value is read back from the text the screen
 * draws for that row, by a parser written here from the display rules, and the transaction is rebuilt from those values, the named exclusions
 * and nothing else. The rebuilt canonical msgpack, under the "TX" tag the signer adds, must equal the signed bytes.
 *
 * The fixtures are those of [AlgoSignedBytesFromReviewTest], which covers property 1, and a small catalog names the mainnet USDC, so one asset
 * amount is read at its asset's decimals. Every amount is exact on screen (an ALGO amount has six places, an asset amount its asset's places),
 * so a rounded amount would not parse and would need an explicit exception here.
 *
 * Fields with no row: the type is named by the rows (an asset transfer shows an Asset ID row, a payment does not), the genesis ID and the
 * genesis hash come from the network the header names, and an opt-in's receiver is its sender, as the review's exclusion says.
 */
class AlgoSignedBytesFromRowTextTest {
    private val sender = ByteArray(32) { 7 }
    private val receiver = ByteArray(32) { 9 }
    private val network = AlgorandNetwork.TESTNET

    @Test
    fun everyReviewedFixtureIsRebuiltFromItsDisplayedRows() {
        val fixtures = AlgoTxnVectors.valid().map { it.name to it.raw } + constructed()
        val rebuilt = HashSet<String>()
        for ((name, raw) in fixtures) {
            val result = AlgorandRequestCheck.checkSigner(raw, 0, AlgoTxnDecoder.decode(raw).sender, assets = ASSETS)
            if (result is AlgorandRequestCheck.Result.Refused) {
                assertEquals(REFUSED[name], result.reason, "$name is refused by the review for another reason")
                continue
            }
            val rows = readRows(reviewOf(raw))
            assertContentEquals(toBeSigned(raw), toBeSigned(rebuild(rows)), "$name: rebuilt from the displayed rows differs")
            rebuilt += name
        }
        assertEquals(fixtures.map { it.first }.toSet() - REFUSED.keys, rebuilt)
    }

    /** One character of a shown receiver changed breaks its checksum, so the parser refuses the row and nothing is rebuilt. */
    @Test
    fun aChangedCharacterOfAShownReceiverIsRefusedByItsChecksum() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        assertContentEquals(toBeSigned(raw), toBeSigned(rebuild(readRows(reviewed))))
        val changed = reviewed.mapRows { row -> if (row.label == "Receiver") row.copy(value = alteredCharacter(row.value)) else row }
        val refused = assertFailsWith<IllegalArgumentException> { rebuild(readRows(changed)) }
        assertTrue(refused.message.orEmpty().contains("checksum"), refused.message)
    }

    /** One digit of a shown amount changed reads as another amount, so the rebuilt bytes differ from the signed ones. */
    @Test
    fun aChangedDigitOfAShownAmountRebuildsOtherBytes() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        val changed = reviewed.mapRows { row ->
            if (row.label == "Amount") row.copy(value = DisplayValue.Text(nextDigitOfLast(row.value.text()))) else row
        }
        assertFalse(toBeSigned(rebuild(readRows(changed))).contentEquals(toBeSigned(raw)), "a changed amount rebuilds the signed bytes")
    }

    /** One character of the shown network name names no Algorand network, so the rebuild refuses rather than signing other bytes. */
    @Test
    fun aChangedCharacterOfTheShownNetworkNameIsRefused() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        assertContentEquals(toBeSigned(raw), toBeSigned(rebuild(readRows(reviewed))))
        val changed = reviewed.copy(network = reviewed.network.copy(name = "Algorand Testnel"))
        val refused = assertFailsWith<IllegalStateException> { rebuild(readRows(changed)) }
        assertTrue(refused.message.orEmpty().contains("Algorand Testnel"), refused.message)
    }

    private fun fixture(name: String): ByteArray = AlgoTxnVectors.valid().single { it.name == name }.raw

    private fun reviewOf(raw: ByteArray): Review {
        val result = AlgorandRequestCheck.checkSigner(raw, 0, AlgoTxnDecoder.decode(raw).sender, assets = ASSETS)
        return (result as AlgorandRequestCheck.Result.Ok).review.toReview()
    }

    /** One row as the screen draws it: its label and the text of its value, with an address grouped as the screen groups it. */
    private class ShownRow(val label: String, val text: String)

    private fun Review.shownRows(): List<ShownRow> = (facts + sections.flatMap { it.rows }).mapNotNull { row ->
        val value = row.value ?: return@mapNotNull null
        ShownRow(row.label, if (value is DisplayValue.Address) AddressGroups.group(value.address) else value.text())
    }

    private fun Review.mapRows(change: (ReviewRow) -> ReviewRow): Review = copy(
        facts = facts.map(change),
        sections = sections.map { section -> section.copy(rows = section.rows.map(change)) },
    )

    /**
     * The signed values the review shows, each read from the text of its row by the display rule of that row, and the values its exclusions
     * name. The network comes from the header: its name is read through the registry, and its chain line must name the same genesis ID.
     */
    private fun readRows(review: Review): Map<FieldPath, Any> {
        val headerNetwork = networkNamedBy(review.network)
        val shown = review.shownRows()
        val assetId = shown.singleOrNull { it.label == "Asset ID" }?.let { uintOf(it.text) }
        val asset = assetId?.let { ASSETS.lookup(headerNetwork, it.toString().toULong()) }
        val values = HashMap<FieldPath, Any>()
        fun put(path: String, value: Any) = check(values.put(FieldPath("algorand.$path"), value) == null) { "algorand.$path is shown twice" }
        for (row in shown) when (row.label) {
            "Sender" -> put("sender", addressOf(row.text))
            "Receiver" -> put("receiver", addressOf(row.text))
            "Asset" -> checkAssetName(row.text, checkNotNull(assetId), asset)
            "Asset ID" -> put("assetId", checkNotNull(assetId))
            "Amount" -> put("amount", amountOf(row.text, assetId, asset))
            "Fee" -> put("fee", unitsOf(row.text, "ALGO", ALGO_DECIMALS))
            "Valid from Round" -> put("firstValid", uintOf(row.text))
            "Valid until Round" -> put("lastValid", uintOf(row.text))
            "Lease" -> put("lease", bytesOf(row.text))
            "Group ID" -> put("group", bytesOf(row.text))
            "Note" -> put("note", noteOf(row.text))
            "Close Remainder To", "Close Holding To" -> put("closeTo", addressOf(row.text))
            else -> error("no display rule reads the row \"${row.label}\"")
        }
        for (field in review.coverage.excluded.keys) {
            val named: Any = when (field.value) {
                "algorand.type" -> if (assetId == null) "pay" else "axfer"
                "algorand.genesisId" -> headerNetwork.genesisId
                "algorand.genesisHash" -> headerNetwork.genesisHash
                "algorand.receiver" -> {
                    check(review.title == "Opt In to Asset") { "the review excludes the receiver of a transfer that is not an opt-in" }
                    checkNotNull(values[FieldPath("algorand.sender")]) // an opt-in sends to the sender's own address
                }
                else -> error("the review excludes $field, and no value is named for it")
            }
            check(values.put(field, named) == null) { "$field is shown and excluded" }
        }
        return values
    }

    /** The network the header names, read through the registry, and its chain line, which must name the same genesis ID. */
    private fun networkNamedBy(label: NetworkLabel): AlgorandNetwork {
        val found = checkNotNull(AlgorandNetwork.entries.singleOrNull { it.displayName == label.name }) {
            "\"${label.name}\" is no Algorand network"
        }
        check(label.detail == "Genesis ID ${found.genesisId}") { "the chain line \"${label.detail}\" does not name ${found.genesisId}" }
        return found
    }

    /** The Asset row names the asset by its unit with its name in brackets, or as an unknown asset by its ID. */
    private fun checkAssetName(text: String, assetId: BigInteger, asset: Asa?) {
        if (asset == null) {
            check(text == "Unknown asset #$assetId") { "\"$text\" names an asset the catalog does not name" }
        } else {
            check(text.substringBefore(" (") == asset.unitName) { "\"$text\" is not ${asset.unitName}" }
        }
    }

    /** An ALGO amount, or a known asset's amount in its unit at its decimals, or an unknown asset's amount in base units. */
    private fun amountOf(text: String, assetId: BigInteger?, asset: Asa?): BigInteger = when {
        assetId == null -> unitsOf(text, "ALGO", ALGO_DECIMALS)
        asset == null -> {
            require(text.endsWith(" base units")) { "\"$text\" is not in base units" }
            uintOf(text.removeSuffix(" base units"))
        }
        else -> unitsOf(text, asset.unitName, asset.decimals)
    }

    /** The rebuilt canonical msgpack of the transaction the values describe, with the "TX" tag added by the caller when it is signed. */
    private fun rebuild(values: Map<FieldPath, Any>): ByteArray {
        fun value(name: String): Any? = values[FieldPath("algorand.$name")]
        fun required(name: String): Any = checkNotNull(value(name)) { "signed field algorand.$name is not among the displayed rows" }
        val type = required("type") as String
        val transfer: Map<String, Any?> = if (type == "pay") {
            mapOf("rcv" to required("receiver"), "amt" to value("amount"), "close" to value("closeTo"))
        } else {
            mapOf(
                "xaid" to required("assetId"),
                "aamt" to value("amount"),
                "arcv" to required("receiver"),
                "aclose" to value("closeTo"),
                "asnd" to value("assetSender"),
            )
        }
        return canonicalMsgpack(
            mapOf(
                "type" to type,
                "snd" to required("sender"),
                "fee" to value("fee"),
                "fv" to value("firstValid"),
                "lv" to value("lastValid"),
                "gen" to required("genesisId"),
                "gh" to required("genesisHash"),
                "note" to value("note"),
                "lx" to value("lease"),
                "grp" to value("group"),
            ) + transfer,
        )
    }

    /** Canonical msgpack of a map: string keys in byte order, each value in its shortest form, and a zero or empty value left out. */
    private fun canonicalMsgpack(fields: Map<String, Any?>): ByteArray {
        val kept = fields.filterValues { it != null && !isZeroOrEmpty(it) }.mapValues { it.value!! }.toSortedMap()
        check(kept.size <= FIXMAP_MAX) { "a transaction map holds at most $FIXMAP_MAX fields" }
        val out = ByteArrayOutputStream()
        out.write(0x80 or kept.size)
        for ((key, value) in kept) {
            packString(out, key)
            when (value) {
                is String -> packString(out, value)
                is ByteArray -> packBinary(out, value)
                is BigInteger -> packUnsigned(out, value)
                else -> error("no msgpack rule for ${value::class.simpleName}")
            }
        }
        return out.toByteArray()
    }

    private fun isZeroOrEmpty(value: Any?): Boolean = when (value) {
        is String -> value.isEmpty()
        is ByteArray -> value.isEmpty()
        is BigInteger -> value.signum() == 0
        else -> error("no value rule for ${value?.let { it::class.simpleName }}")
    }

    private fun packString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        when {
            bytes.size < FIXSTR_MAX -> out.write(0xa0 or bytes.size)
            bytes.size < BYTE_MAX -> {
                out.write(0xd9)
                out.write(bytes.size)
            }
            else -> error("a string of ${bytes.size} bytes is longer than this test writes")
        }
        out.write(bytes)
    }

    private fun packBinary(out: ByteArrayOutputStream, bytes: ByteArray) {
        check(bytes.size < BYTE_MAX) { "a binary of ${bytes.size} bytes is longer than this test writes" }
        out.write(0xc4)
        out.write(bytes.size)
        out.write(bytes)
    }

    private fun packUnsigned(out: ByteArrayOutputStream, value: BigInteger) {
        require(value.signum() >= 0 && value.bitLength() <= 63) { "$value is not a msgpack unsigned integer this test writes" }
        val v = value.toLong()
        val big = ByteBuffer.allocate(8).putLong(v).array()
        when {
            v < FIXINT_MAX -> out.write(v.toInt())
            v < 1L shl 8 -> {
                out.write(0xcc)
                out.write(big, 7, 1)
            }
            v < 1L shl 16 -> {
                out.write(0xcd)
                out.write(big, 6, 2)
            }
            v < 1L shl 32 -> {
                out.write(0xce)
                out.write(big, 4, 4)
            }
            else -> {
                out.write(0xcf)
                out.write(big, 0, 8)
            }
        }
    }

    private fun toBeSigned(msgpack: ByteArray): ByteArray = TX_TAG + msgpack

    /** An address of the screen's text, which is 58 base32 characters in groups of four, its key and its checksum read back. */
    private fun addressOf(text: String): ByteArray {
        require(ADDRESS_TEXT.matches(text)) { "\"$text\" is not an address in groups of four" }
        val raw = base32Decode(text.replace(" ", ""))
        val key = raw.copyOf(KEY_BYTES)
        require(raw.copyOfRange(KEY_BYTES, raw.size).contentEquals(checksumOf(key))) { "\"$text\" has a checksum that does not match its key" }
        return key
    }

    private fun checksumOf(key: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512/256").digest(key).copyOfRange(28, 32)

    /** RFC 4648 base32 without padding. The two bits left over after the last byte must be zero. */
    private fun base32Decode(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (c in text) {
            buffer = (buffer shl 5) or BASE32.indexOf(c)
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.write(buffer shr bits)
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        require(buffer == 0) { "\"$text\" has non-zero padding bits" }
        return out.toByteArray()
    }

    /** "1.500000 ALGO": an amount in [unit] with exactly [decimals] places, as the screen writes it. A rounded amount does not parse. */
    private fun unitsOf(text: String, unit: String, decimals: Int): BigInteger {
        require(text.endsWith(" $unit")) { "\"$text\" is not in $unit" }
        val number = text.removeSuffix(" $unit")
        val shape = if (decimals == 0) Regex("(0|[1-9][0-9]*)") else Regex("(0|[1-9][0-9]*)\\.[0-9]{$decimals}")
        require(shape.matches(number)) { "\"$text\" is not an amount with $decimals decimal places" }
        return BigDecimal(number).movePointRight(decimals).toBigIntegerExact()
    }

    private fun uintOf(text: String): BigInteger {
        require(UINT_TEXT.matches(text)) { "\"$text\" is not a whole number" }
        return BigInteger(text)
    }

    private fun bytesOf(text: String): ByteArray {
        require(BYTES_TEXT.matches(text)) { "\"$text\" is not hex bytes" }
        return ByteArray((text.length - 2) / 2) { text.substring(2 + 2 * it, 4 + 2 * it).toInt(16).toByte() }
    }

    /** A note reads as text when it is text, and as hex bytes when its shown text is hex, which is how the screen writes bytes. */
    private fun noteOf(text: String): ByteArray = if (BYTES_TEXT.matches(text)) bytesOf(text) else text.toByteArray(Charsets.UTF_8)

    /** The receiver's address with one character changed, as a checksum-breaking typo would be. */
    private fun alteredCharacter(value: DisplayValue?): DisplayValue.Address {
        val address = value as DisplayValue.Address
        val at = 10
        val other = if (address.address[at] == 'A') 'B' else 'A'
        return DisplayValue.Address(address.chain, address.address.substring(0, at) + other + address.address.substring(at + 1))
    }

    /** The shown amount with its last digit changed to the next digit, so the text still reads as an amount. */
    private fun nextDigitOfLast(text: String): String {
        val at = text.indexOfLast { it.isDigit() }
        return text.substring(0, at) + ((text[at] - '0' + 1) % 10) + text.substring(at + 1)
    }

    /**
     * The transactions the review tests build that no reviewed vector carries: a payment with a lease and a group, and an opt-in with both. The
     * production encoder writes them, so their bytes are what the signer would sign.
     */
    private fun constructed(): List<Pair<String, ByteArray>> = listOf(
        "a payment with a lease, a group, a note and a close-to" to AlgoTxnEncoder.encodePayment(
            Payment(
                sender = sender,
                fee = 1_000UL,
                firstValid = 100UL,
                lastValid = 200UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = byteArrayOf(0x68, 0x69),
                lease = ByteArray(32) { 1 },
                group = ByteArray(32) { 2 },
                rekeyTo = null,
                receiver = receiver,
                amount = 1_500_000UL,
                closeTo = ByteArray(32) { 5 },
            ),
        ),
        "an opt-in with a lease and a group" to AlgoTxnEncoder.encodeAssetTransfer(
            AssetTransfer(
                sender = sender,
                fee = 1_000UL,
                firstValid = 100UL,
                lastValid = 200UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = ByteArray(0),
                lease = ByteArray(32) { 1 },
                group = ByteArray(32) { 2 },
                rekeyTo = null,
                assetId = 31_566_704UL,
                amount = 0UL,
                receiver = sender,
                closeTo = null,
                assetSender = null,
            ),
        ),
    )

    private companion object {
        const val ALGO_DECIMALS = 6
        const val KEY_BYTES = 32
        const val FIXMAP_MAX = 15
        const val FIXSTR_MAX = 32
        const val FIXINT_MAX = 128L
        const val BYTE_MAX = 256
        const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val ADDRESS_TEXT = Regex("(?:[A-Z2-7]{4} ){14}[A-Z2-7]{2}")
        val UINT_TEXT = Regex("0|[1-9][0-9]*")
        val BYTES_TEXT = Regex("0x(?:[0-9a-f]{2})+")
        val TX_TAG = "TX".toByteArray(Charsets.US_ASCII)

        /** The mainnet USDC, the one asset the fixtures name with a known unit and decimals. Every other asset is unknown to this test. */
        val ASSETS: AsaCatalog = AsaCatalog.parse(
            """{"networks":{"${java.util.Base64.getEncoder().encodeToString(AlgorandNetwork.MAINNET.genesisHash)}":""" +
                """{"assets":[{"id":31566704,"unit":"USDC","name":"USD Coin","decimals":6}]}}}""",
        )

        val REFUSED = mapOf(
            "pay_rekey" to AlgorandRequestCheck.REKEY_REFUSED,
            "axfer_rekey" to AlgorandRequestCheck.REKEY_REFUSED,
            "axfer_full_16_keys" to AlgorandRequestCheck.REKEY_REFUSED,
            "axfer_clawback" to AlgorandRequestCheck.CLAWBACK_REFUSED,
        )
    }
}
