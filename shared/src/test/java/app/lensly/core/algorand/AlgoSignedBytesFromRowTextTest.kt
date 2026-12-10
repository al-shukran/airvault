package app.lensly.core.algorand

import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.signer.Asa
import app.airvault.chains.algorand.signer.AlgoSignedField
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AsaCatalog
import app.airvault.chains.algorand.signer.signedFields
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
import java.util.Base64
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
 * Every signed field is in the rebuilt map. A row or an exclusion gives it, or the encoding leaves it out (no lease, group or close-to, an
 * empty note, a zero amount, no genesis ID), and a signed field that is neither shown nor left out fails with its path named. The keys of the
 * map are the paths of the signed fields, and nothing else.
 *
 * The fixtures are those of [AlgoSignedBytesFromReviewTest] (the py-algorand-sdk vectors and [AlgoReviewCorpus]), which covers property 1, and
 * a small catalog names the mainnet USDC, so one asset amount is read at its asset's decimals. Every amount is exact on screen (an ALGO amount
 * has six places, an asset amount its asset's places), so a rounded amount would not parse and would need an explicit exception here.
 *
 * Fields with no row: the type is named by the rows (an asset transfer shows an Asset ID row, a payment does not), the genesis ID and the
 * genesis hash come from the network the header names, and an opt-in's receiver is its sender, as the review's exclusion says. A transaction
 * without a genesis ID has no exclusion for it, so none is rebuilt. A Receiver row that shows the zero address is the receiver the encoding
 * leaves out, as it leaves out every zero value.
 *
 * The facts under the sentence (a cancel's fee, valid rounds and lease start, #2798) repeat values the rows show. Each is read by its own display
 * rule and must agree with the value read from its row, so a fact never shows another value than the one signed.
 */
class AlgoSignedBytesFromRowTextTest {

    @Test
    fun everyReviewedFixtureIsRebuiltFromItsDisplayedRows() {
        val fixtures = AlgoTxnVectors.valid().map { it.name to it.raw } + AlgoReviewCorpus.constructed()
        val rebuilt = HashSet<String>()
        for ((name, raw) in fixtures) {
            val result = checkOf(raw)
            if (result is AlgorandRequestCheck.Result.Refused) {
                assertEquals(AlgoReviewCorpus.refused[name], result.reason, "$name is refused by the review for another reason")
                continue
            }
            val reviewed = reviewOf(raw)
            val cancel = name.startsWith("a cancel")
            assertEquals(cancel, reviewed.review.warnings.any { it.code == "algorand.cancel" }, "$name: only a cancel shows the cancel caution")
            assertEquals(if (cancel) listOf("Fee", "Valid Rounds", "Lease") else emptyList(), reviewed.review.facts.map { it.label }, "$name: facts")
            val values = readRows(reviewed)
            assertEquals(reviewed.signed.map { it.path() }.toSet(), values.keys, "$name: the rebuilt fields are not the signed fields")
            assertContentEquals(toBeSigned(raw), toBeSigned(rebuild(values)), "$name: rebuilt from the displayed rows differs")
            rebuilt += name
        }
        assertEquals(fixtures.map { it.first }.toSet() - AlgoReviewCorpus.refused.keys, rebuilt)
    }

    /** One character of a shown receiver changed breaks its checksum, so the parser refuses the row and nothing is rebuilt. */
    @Test
    fun aChangedCharacterOfAShownReceiverIsRefusedByItsChecksum() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        assertContentEquals(toBeSigned(raw), toBeSigned(rebuild(readRows(reviewed))))
        val changed = reviewed.copy(
            review = reviewed.review.mapRows { row ->
                if (row.label == "Receiver") row.copy(value = alteredCharacter(row.value)) else row
            },
        )
        val refused = assertFailsWith<IllegalArgumentException> { rebuild(readRows(changed)) }
        assertTrue(refused.message.orEmpty().contains("checksum"), refused.message)
    }

    /** One digit of a shown amount changed reads as another amount, so the rebuilt bytes differ from the signed ones. */
    @Test
    fun aChangedDigitOfAShownAmountRebuildsOtherBytes() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        val changed = reviewed.copy(
            review = reviewed.review.mapRows { row ->
                if (row.label == "Amount") row.copy(value = DisplayValue.Text(nextDigitOfLast(row.value.text()))) else row
            },
        )
        assertFalse(toBeSigned(rebuild(readRows(changed))).contentEquals(toBeSigned(raw)), "a changed amount rebuilds the signed bytes")
    }

    /** One character of the shown network name names no Algorand network, so the rebuild refuses rather than signing other bytes. */
    @Test
    fun aChangedCharacterOfTheShownNetworkNameIsRefused() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        assertContentEquals(toBeSigned(raw), toBeSigned(rebuild(readRows(reviewed))))
        val changed = reviewed.copy(review = reviewed.review.copy(network = reviewed.review.network.copy(name = "Algorand Testnel")))
        val refused = assertFailsWith<IllegalStateException> { rebuild(readRows(changed)) }
        assertTrue(refused.message.orEmpty().contains("Algorand Testnel"), refused.message)
    }

    /** A signed field that no row shows and no exclusion names is refused by its path, not rebuilt from a default. */
    @Test
    fun aSignedFieldWithNoRowIsRefusedByItsPath() {
        val raw = fixture("pay_basic")
        val reviewed = reviewOf(raw)
        val unshown = reviewed.copy(review = reviewed.review.withoutRows("Receiver"))
        val refused = assertFailsWith<IllegalStateException> { rebuild(readRows(unshown)) }
        assertTrue(refused.message.orEmpty().contains("algorand.receiver"), refused.message)
    }

    private fun fixture(name: String): ByteArray = AlgoTxnVectors.valid().single { it.name == name }.raw

    private fun checkOf(raw: ByteArray): AlgorandRequestCheck.Result =
        AlgorandRequestCheck.checkSigner(raw, 0, AlgoTxnDecoder.decode(raw).sender, assets = ASSETS)

    /** A review as the screen draws it, with the signed fields the signer signs from the same request. */
    private data class Reviewed(val review: Review, val signed: List<AlgoSignedField>)

    private fun reviewOf(raw: ByteArray): Reviewed {
        val result = checkOf(raw) as AlgorandRequestCheck.Result.Ok
        return Reviewed(result.review.toReview(), result.review.signedFields())
    }

    /** One row as the screen draws it: its label and the text of its value, with an address grouped as the screen groups it. */
    private class ShownRow(val label: String, val text: String)

    private fun Review.shownRows(): List<ShownRow> = sections.flatMap { it.rows }.shown()

    private fun List<ReviewRow>.shown(): List<ShownRow> = mapNotNull { row ->
        val value = row.value ?: return@mapNotNull null
        ShownRow(row.label, if (value is DisplayValue.Address) AddressGroups.group(value.address) else value.text())
    }

    /**
     * Each fact read by its display rule, checked against the value read from its row: the fee as the Fee row prints it, the valid rounds with
     * their thousands grouped by commas, and the first 8 characters of the lease's base64 in groups of 4, then an ellipsis.
     */
    private fun checkFacts(facts: List<ShownRow>, values: Map<FieldPath, Any?>) {
        fun value(path: String): Any? = values[FieldPath("algorand.$path")]
        for (fact in facts) when (fact.label) {
            "Fee" -> check(unitsOf(fact.text, "ALGO", ALGO_DECIMALS) == value("fee")) { "the Fee fact \"${fact.text}\" differs from the Fee row" }
            "Valid Rounds" -> {
                val rounds = fact.text.split(" – ").map {
                    require(Regex("[0-9]{1,3}(,[0-9]{3})*").matches(it)) { "\"$it\" is not a round grouped by commas" }
                    uintOf(it.replace(",", ""))
                }
                check(rounds == listOf(value("firstValid"), value("lastValid"))) { "the Valid Rounds fact \"${fact.text}\" differs from the round rows" }
            }
            "Lease" -> {
                val lease = Base64.getEncoder().encodeToString(value("lease") as ByteArray)
                check(fact.text == lease.take(8).chunked(4).joinToString(" ") + " …") { "the Lease fact \"${fact.text}\" is not the start of the Lease row" }
            }
            else -> error("no display rule reads the fact \"${fact.label}\"")
        }
    }

    private fun Review.mapRows(change: (ReviewRow) -> ReviewRow): Review = copy(
        facts = facts.map(change),
        sections = sections.map { section -> section.copy(rows = section.rows.map(change)) },
    )

    private fun Review.withoutRows(label: String): Review = copy(
        facts = facts.filter { it.label != label },
        sections = sections.map { section -> section.copy(rows = section.rows.filter { it.label != label }) },
    )

    /**
     * The signed values the review shows, each read from the text of its row by the display rule of that row, and the values its exclusions
     * name. Then every signed field must be among them, or be one the encoding leaves out. The network comes from the header: its name is read
     * through the registry, and its chain line must name the same genesis ID.
     */
    private fun readRows(reviewed: Reviewed): Map<FieldPath, Any?> {
        val review = reviewed.review
        val headerNetwork = networkNamedBy(review.network)
        val shown = review.shownRows()
        val assetId = shown.singleOrNull { it.label == "Asset ID" }?.let { uintOf(it.text) }
        val asset = assetId?.let { ASSETS.lookup(headerNetwork, it.toString().toULong()) }
        val values = HashMap<FieldPath, Any?>()
        fun put(path: String, value: Any?) = check(values.put(FieldPath("algorand.$path"), value) == null) { "algorand.$path is shown twice" }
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
            "Note (Text)" -> put("note", row.text.toByteArray(Charsets.UTF_8))
            "Note (Hex)" -> put("note", bytesOf(row.text))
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
        for (signed in reviewed.signed) {
            val path = signed.path()
            if (path !in values) {
                check(signed.leftOutByEncoding()) { "signed field $path is not among the displayed rows" }
                values[path] = null
            }
        }
        checkFacts(review.facts.shown(), values)
        return values
    }

    /** The path the rows and the exclusions of a signed value name. */
    private fun AlgoSignedField.path(): FieldPath = FieldPath(
        "algorand." + when (this) {
            is AlgoSignedField.Type -> "type"
            is AlgoSignedField.Sender -> "sender"
            is AlgoSignedField.Fee -> "fee"
            is AlgoSignedField.FirstValid -> "firstValid"
            is AlgoSignedField.LastValid -> "lastValid"
            is AlgoSignedField.GenesisId -> "genesisId"
            is AlgoSignedField.GenesisHash -> "genesisHash"
            is AlgoSignedField.Lease -> "lease"
            is AlgoSignedField.Group -> "group"
            is AlgoSignedField.Note -> "note"
            is AlgoSignedField.Receiver -> "receiver"
            is AlgoSignedField.Amount -> "amount"
            is AlgoSignedField.AssetId -> "assetId"
            is AlgoSignedField.CloseTo -> "closeTo"
        },
    )

    /**
     * Whether the encoding leaves the value out, so that no row needs to show it: no lease, group or close-to, an empty note, a zero amount, and
     * no genesis ID.
     * Every other signed value has a row or an exclusion, so it is never left out.
     */
    private fun AlgoSignedField.leftOutByEncoding(): Boolean = when (this) {
        is AlgoSignedField.Lease -> lease == null
        is AlgoSignedField.Group -> group == null
        is AlgoSignedField.Note -> note.isEmpty()
        is AlgoSignedField.CloseTo -> address == null
        is AlgoSignedField.Amount -> units == 0UL
        is AlgoSignedField.GenesisId -> id.isEmpty()
        else -> false
    }

    /** The chain the header names: its network name read through the registry, and its chain line, which must name the same genesis ID. */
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

    /**
     * The rebuilt canonical msgpack of the transaction the values describe, with the "TX" tag added by the caller when it is signed. A key the map
     * lacks fails here with its path named. A key that holds null is a value the encoding leaves out.
     */
    private fun rebuild(values: Map<FieldPath, Any?>): ByteArray {
        fun value(name: String): Any? {
            val path = FieldPath("algorand.$name")
            check(path in values) { "signed field $path is not among the displayed rows" }
            return values[path]
        }
        fun required(name: String): Any = checkNotNull(value(name)) { "signed field algorand.$name is shown empty" }
        val type = required("type") as String
        val transfer: Map<String, Any?> = if (type == "pay") {
            mapOf("rcv" to unlessZeroAddress(required("receiver")), "amt" to value("amount"), "close" to value("closeTo"))
        } else {
            mapOf(
                "xaid" to required("assetId"),
                "aamt" to value("amount"),
                "arcv" to unlessZeroAddress(required("receiver")),
                "aclose" to value("closeTo"),
            )
        }
        return canonicalMsgpack(
            mapOf(
                "type" to type,
                "snd" to required("sender"),
                "fee" to value("fee"),
                "fv" to value("firstValid"),
                "lv" to value("lastValid"),
                "gen" to value("genesisId"),
                "gh" to required("genesisHash"),
                "note" to value("note"),
                "lx" to value("lease"),
                "grp" to value("group"),
            ) + transfer,
        )
    }

    /** [address], or null for the zero address, which the canonical encoding leaves out as it leaves out every zero value. */
    private fun unlessZeroAddress(address: Any): Any? =
        address.takeUnless { it is ByteArray && it.size == KEY_BYTES && it.all { b -> b == 0.toByte() } }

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
    }
}
