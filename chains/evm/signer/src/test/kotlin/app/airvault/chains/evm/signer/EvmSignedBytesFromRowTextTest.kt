package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.ChainId
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.text
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.web3j.utils.Numeric

/**
 * FS-656 property 2 for EVM transactions: each row that names a signed field shows the signed value. The value is read back from the text the
 * screen draws for that row, by a parser written here from the display rules, and the transaction is rebuilt from those values, the named
 * exclusions and nothing else. The rebuilt bytes must equal the signed bytes.
 *
 * Two fields have no row of their own. The chain is the one the header names, read through the registry. A call that sends no native currency
 * shows no amount, so its value is the zero its exclusion stands for. An address is drawn in full (grouped, as AddressText draws it). A summary
 * sentence shortens an unnamed counterparty, but the row that names it shows it in full.
 *
 * Display rounding: none. Every amount is exact, so a rounded amount would not parse ([unitsOf] takes the decimal exactly) and would need an
 * explicit exception here. The fixtures are those of [EvmSignedBytesFromReviewTest], which covers property 1.
 */
class EvmSignedBytesFromRowTextTest {
    private val builder = EvmReviewBuilder(REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) }, ProxyPolicy.DEFAULT, UnknownCallPolicy.WARN)

    @Test
    fun everyTransactionIsRebuiltFromTheValuesItsRowsShow() {
        for ((name, tx) in fixtures()) {
            assertContentEquals(signed(tx), rebuild(readRows(reviewOf(tx))), "$name: rebuilt from the displayed rows differs")
        }
    }

    /** One digit of a shown amount changed rebuilds other bytes, so the test reads the amount from its row. */
    @Test
    fun aChangedDigitOfAShownAmountRebuildsOtherBytes() {
        val tx = fixture("a legacy native transfer")
        val reviewed = reviewOf(tx)
        assertContentEquals(signed(tx), rebuild(readRows(reviewed)))
        val changed = reviewed.mapRows { row -> if (row.field == FieldPath("evm.value")) row.copy(value = DisplayValue.Text("0.02 ETH")) else row }
        assertFalse(rebuild(readRows(changed)).contentEquals(signed(tx)), "a changed amount rebuilds the signed bytes")
    }

    /** One character of a shown address changed rebuilds other bytes, so the test reads the argument from its row. */
    @Test
    fun aChangedCharacterOfAShownAddressRebuildsOtherBytes() {
        val tx = fixture("an ERC-20 transfer")
        val reviewed = reviewOf(tx)
        assertContentEquals(signed(tx), rebuild(readRows(reviewed)))
        val changed = reviewed.mapRows { row ->
            if (row.field == FieldPath("evm.data.to")) row.copy(value = DisplayValue.Address(ChainId("eip155:1"), ALTERED_SPENDER)) else row
        }
        assertFalse(rebuild(readRows(changed)).contentEquals(signed(tx)), "a changed address rebuilds the signed bytes")
    }

    /** One character of a shown chain name names no registry network, so the rebuild refuses rather than signing other bytes. */
    @Test
    fun aChangedCharacterOfTheShownChainNameIsRefused() {
        val tx = fixture("an EIP-1559 native transfer")
        val reviewed = reviewOf(tx)
        assertContentEquals(signed(tx), rebuild(readRows(reviewed)))
        val changed = reviewed.copy(network = reviewed.network.copy(name = "Ethereun"))
        val refused = assertFailsWith<IllegalStateException> { rebuild(readRows(changed)) }
        assertTrue(refused.message.orEmpty().contains("Ethereun"), refused.message)
    }

    private fun reviewOf(tx: UnsignedTx): Review = assertIs<EvmReviewResult.Ok>(builder.review(parsedOf(tx), SENDER)).review

    private fun signed(tx: UnsignedTx): ByteArray = parsedOf(tx).request.signData

    /** A row that names a field, with its label and the text the screen draws for its value. */
    private class ShownRow(val field: FieldPath, val label: String, val text: String)

    /**
     * The rows that name a field, each with the text the screen draws for it. A summary fact draws its text. A section row draws its text too,
     * except that an address is drawn grouped, as AddressText draws it.
     */
    private fun Review.shownRows(): List<ShownRow> = buildList {
        for (row in facts) row.field?.let { add(ShownRow(it, row.label, row.value.text())) }
        for (section in sections) for (row in section.rows) {
            val field = row.field ?: continue
            val value = row.value ?: continue
            val shown = if (value is DisplayValue.Address) AddressGroups.group(value.address) else value.text()
            add(ShownRow(field, row.label, shown))
        }
    }

    private fun Review.mapRows(change: (ReviewRow) -> ReviewRow): Review = copy(
        facts = facts.map(change),
        sections = sections.map { section -> section.copy(rows = section.rows.map(change)) },
    )

    /**
     * The signed values the review shows, each read from the text of its row, and the values its exclusions name. The chain comes from the
     * header's network name, which the exclusion of the chain ID names.
     */
    private fun readRows(review: Review): Map<FieldPath, Any> {
        val chainId = chainIdOf(review.network)
        val shown = review.shownRows()
        val to = addressOf(shown.single { it.field == TO }.text)
        val values = HashMap<FieldPath, Any>()
        for (row in shown) {
            if (row.field == ACCESS_LIST) continue
            check(values.put(row.field, readValue(row.field.value, row.text, chainId, to)) == null) { "${row.field} is shown twice" }
        }
        val entries = shown.filter { it.field == ACCESS_LIST }
        if (entries.isNotEmpty()) values[ACCESS_LIST] = accessListOf(entries)
        for (field in review.coverage.excluded.keys) {
            val named: Any = when (field.value) {
                "evm.chainId" -> BigInteger.valueOf(chainId)
                "evm.value" -> BigInteger.ZERO
                else -> error("the review excludes $field, and no test value is named for it")
            }
            check(values.put(field, named) == null) { "$field is shown and excluded" }
        }
        return values
    }

    /** The chain the header names: its network name read through the registry, and the chain line under it, which must name the same chain. */
    private fun chainIdOf(network: NetworkLabel): Long {
        val entry = checkNotNull(REGISTRY.networks().singleOrNull { it.name == network.name }) { "\"${network.name}\" is no registry network" }
        check(network.detail == "Chain ID ${entry.chainId}") { "the chain line \"${network.detail}\" does not name ${network.name}" }
        return entry.chainId
    }

    /** The value a row shows for [field], read from its [text] by the display rule of that field. */
    private fun readValue(field: String, text: String, chainId: Long, to: String): Any = when (field) {
        "evm.type" -> txTypeOf(text)
        "evm.nonce", "evm.gasLimit", "evm.data.tokenId" -> uintOf(text)
        "evm.to", "evm.data.to", "evm.data.from", "evm.data.spender", "evm.data.operator" -> addressOf(text)
        "evm.value" -> nativeOf(text, chainId)
        "evm.gasPrice", "evm.maxFeePerGas", "evm.maxPriorityFeePerGas" -> gweiOf(text)
        "evm.data.value", "evm.data.addedValue", "evm.data.subtractedValue" -> tokenAmountOf(text, tokenOf(chainId, to))
        "evm.data.function" -> text.also { check(it.endsWith(")")) { "\"$it\" is not a function signature" } }
        "evm.data.approved" -> booleanOf(text)
        "evm.data.calldata" -> bytesOf(text)
        "evm.data.selector" -> bytesOf(text).also { check(it.size == SELECTOR_BYTES) { "\"$text\" is not a selector" } }
        else -> error("no display rule reads the row of $field")
    }

    private fun txTypeOf(text: String): TxType = when (text) {
        "Legacy" -> TxType.LEGACY_EIP155
        "EIP-2930" -> TxType.EIP2930
        "EIP-1559" -> TxType.EIP1559
        else -> error("\"$text\" names no transaction type")
    }

    /** "0x" and 40 hex digits, written as groups of four separated by one space, as AddressGroups writes an address. */
    private fun addressOf(text: String): String {
        require(ADDRESS_TEXT.matches(text)) { "\"$text\" is not an address in groups of four" }
        return text.replace(" ", "")
    }

    /** A whole number: no sign, no separator and no leading zero. */
    private fun uintOf(text: String): BigInteger {
        require(UINT_TEXT.matches(text)) { "\"$text\" is not a whole number" }
        return BigInteger(text)
    }

    /** The base units of [decimal] at [places] places. The decimal must be exact at those places, so a rounded amount does not parse. */
    private fun unitsOf(decimal: String, places: Int): BigInteger {
        require(DECIMAL_TEXT.matches(decimal)) { "\"$decimal\" is not an amount" }
        return BigDecimal(decimal).movePointRight(places).toBigIntegerExact()
    }

    /** "0.01 ETH": an amount in the coin of the network, with that network's places. */
    private fun nativeOf(text: String, chainId: Long): BigInteger {
        val network = checkNotNull(REGISTRY.network(chainId)) { "chain $chainId is not in the registry" }
        val suffix = " ${network.nativeSymbol}"
        require(text.endsWith(suffix)) { "\"$text\" is not in ${network.nativeSymbol}" }
        return unitsOf(text.removeSuffix(suffix), network.nativeDecimals)
    }

    /** "2 gwei": a gas price, in units of 10^9 wei. */
    private fun gweiOf(text: String): BigInteger {
        require(text.endsWith(" gwei")) { "\"$text\" is not in gwei" }
        return unitsOf(text.removeSuffix(" gwei"), GWEI_PLACES)
    }

    private fun tokenOf(chainId: Long, contract: String): TokenEntry =
        checkNotNull(REGISTRY.token(chainId, contract)) { "$contract is not a token the registry knows" }

    /** "1500000 (1.5 USDC)": the base units, then the same amount in the token's places and symbol. The two must agree. */
    private fun tokenAmountOf(text: String, token: TokenEntry): BigInteger {
        val match = checkNotNull(TOKEN_AMOUNT_TEXT.matchEntire(text)) { "\"$text\" is not a token amount" }
        val (raw, decimal, symbol) = match.destructured
        require(symbol == token.symbol) { "\"$text\" is not in ${token.symbol}" }
        val units = BigInteger(raw)
        require(unitsOf(decimal, token.decimals) == units) { "\"$text\" shows two different amounts" }
        return units
    }

    private fun booleanOf(text: String): Boolean = when (text) {
        "true" -> true
        "false" -> false
        else -> error("\"$text\" is no boolean")
    }

    private fun bytesOf(text: String): ByteArray {
        require(BYTES_TEXT.matches(text)) { "\"$text\" is not hex bytes" }
        return Numeric.hexStringToByteArray(text)
    }

    private fun storageKeyOf(text: String): String {
        require(STORAGE_KEY_TEXT.matches(text)) { "\"$text\" is not a storage key" }
        return text
    }

    /** The access list the rows show: each Address row starts an entry, and each Storage Key row below it is one of that entry's keys. */
    private fun accessListOf(rows: List<ShownRow>): List<AccessListEntry> {
        val entries = ArrayList<Pair<String, MutableList<String>>>()
        for (row in rows) when (row.label) {
            "Address" -> entries += Pair(addressOf(row.text), mutableListOf<String>())
            "Storage Key" -> {
                val (_, keys) = checkNotNull(entries.lastOrNull()) { "a storage key is shown before any address" }
                keys += storageKeyOf(row.text)
            }
            else -> error("the access list shows a ${row.label} row, which is neither an address nor a storage key")
        }
        return entries.map { (address, keys) -> AccessListEntry(address, keys) }
    }

    private fun required(values: Map<FieldPath, Any>, path: String): Any =
        checkNotNull(values[FieldPath(path)]) { "signed field $path is not among the displayed rows" }

    /** The unsigned transaction the values describe, encoded by [UnsignedTx.encode]. A field no row shows fails here, with its path named. */
    private fun rebuild(values: Map<FieldPath, Any>): ByteArray {
        val tx = UnsignedTx(
            type = required(values, "evm.type") as TxType,
            chainId = required(values, "evm.chainId") as BigInteger,
            nonce = required(values, "evm.nonce") as BigInteger,
            to = required(values, "evm.to") as String,
            value = required(values, "evm.value") as BigInteger,
            data = dataOf(values),
            gasLimit = required(values, "evm.gasLimit") as BigInteger,
            gasPrice = values[FieldPath("evm.gasPrice")] as BigInteger?,
            maxPriorityFeePerGas = values[FieldPath("evm.maxPriorityFeePerGas")] as BigInteger?,
            maxFeePerGas = values[FieldPath("evm.maxFeePerGas")] as BigInteger?,
            accessList = (values[ACCESS_LIST] as List<AccessListEntry>?).orEmpty(),
        )
        return checkNotNull(tx.encode()) { "the displayed values do not encode a transaction" }
    }

    /**
     * The calldata the rows show: a decoded call encoded from its argument rows, or the calldata of a call the review cannot read. A native
     * transfer shows no calldata row, so its calldata is empty, and a signed calldata that is not empty rebuilds other bytes.
     */
    private fun dataOf(values: Map<FieldPath, Any>): String {
        val signature = values[FieldPath("evm.data.function")] as String?
        if (signature != null) {
            fun address(name: String): String = required(values, "evm.data.$name") as String
            fun amount(name: String): BigInteger = required(values, "evm.data.$name") as BigInteger
            val call = when (signature) {
                "transfer(address,uint256)" -> ContractCall.Transfer(address("to"), amount("value"))
                "approve(address,uint256)" -> ContractCall.Approve(address("spender"), amount("value"))
                "transferFrom(address,address,uint256)" -> ContractCall.TransferFrom(address("from"), address("to"), amount("value"))
                "increaseAllowance(address,uint256)" -> ContractCall.IncreaseAllowance(address("spender"), amount("addedValue"))
                "decreaseAllowance(address,uint256)" -> ContractCall.DecreaseAllowance(address("spender"), amount("subtractedValue"))
                "setApprovalForAll(address,bool)" -> ContractCall.SetApprovalForAll(address("operator"), required(values, "evm.data.approved") as Boolean)
                "safeTransferFrom(address,address,uint256)" -> ContractCall.SafeTransferFrom(address("from"), address("to"), amount("tokenId"))
                else -> error("no decoded call has the signature $signature")
            }
            return "0x" + checkNotNull(call.encode()).toHex()
        }
        val calldata = values[FieldPath("evm.data.calldata")] as ByteArray? ?: return "0x"
        // The selector row of a call the review cannot read must show the first four bytes of its calldata.
        (values[FieldPath("evm.data.selector")] as ByteArray?)?.let { selector ->
            check(selector.contentEquals(calldata.copyOf(SELECTOR_BYTES))) { "the selector row does not show the calldata's first four bytes" }
        }
        return "0x" + calldata.toHex()
    }

    private fun fixture(name: String): UnsignedTx = fixtures().single { it.first == name }.second

    private fun parsedOf(tx: UnsignedTx): ParsedRequest {
        val legacy = tx.type == TxType.LEGACY_EIP155
        val request = EthSignRequest(
            requestId = null,
            signData = checkNotNull(tx.encode()),
            dataType = if (legacy) DataType.TRANSACTION else DataType.TYPED_TRANSACTION,
            chainId = tx.chainId.toLong(),
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = null,
        )
        return EvmRequestParser.parsedOf(request)
    }

    private fun fixtures(): List<Pair<String, UnsignedTx>> = listOf(
        "a legacy native transfer" to transaction(to = SPENDER, value = TEN_MILLI_ETHER),
        "an EIP-1559 native transfer" to transaction(type = TxType.EIP1559, to = SPENDER, value = TEN_MILLI_ETHER),
        "an EIP-2930 transfer with an access list" to transaction(
            type = TxType.EIP2930,
            to = SPENDER,
            accessList = listOf(AccessListEntry(SPENDER, listOf(STORAGE_KEY))),
        ),
        "an EIP-1559 transfer with an access list" to transaction(
            type = TxType.EIP1559,
            to = SPENDER,
            accessList = listOf(AccessListEntry(SPENDER, listOf(STORAGE_KEY))),
        ),
        "an ERC-20 transfer" to transaction(to = USDC, data = ContractCall.Transfer(SPENDER, BigInteger.valueOf(1_500_000)).encode()!!),
        "an unlimited approval" to transaction(to = USDC, data = ContractCall.Approve(SPENDER, MAX_UINT256).encode()!!),
        "an ERC-20 transferFrom" to transaction(to = USDC, data = ContractCall.TransferFrom(SENDER, SPENDER, BigInteger.valueOf(1_500_000)).encode()!!),
        "an increaseAllowance" to transaction(to = USDC, data = ContractCall.IncreaseAllowance(SPENDER, BigInteger.valueOf(5)).encode()!!),
        "a decreaseAllowance" to transaction(to = USDC, data = ContractCall.DecreaseAllowance(SPENDER, BigInteger.valueOf(5)).encode()!!),
        "an operator grant on an NFT" to transaction(to = NFT, data = ContractCall.SetApprovalForAll(SPENDER, true).encode()!!),
        "an NFT transfer" to transaction(to = NFT, data = ContractCall.SafeTransferFrom(SENDER, SPENDER, BigInteger.valueOf(42)).encode()!!),
        "a call the review cannot read" to transaction(to = NFT, data = UNKNOWN_CALLDATA),
    )

    private fun transaction(
        type: TxType = TxType.LEGACY_EIP155,
        to: String,
        value: BigInteger = BigInteger.ZERO,
        data: ByteArray = ByteArray(0),
        accessList: List<AccessListEntry> = emptyList(),
    ): UnsignedTx {
        val fee1559 = type == TxType.EIP1559
        return UnsignedTx(
            type = type,
            chainId = BigInteger.ONE,
            nonce = BigInteger.valueOf(7),
            to = to,
            value = value,
            data = "0x" + data.toHex(),
            gasLimit = BigInteger.valueOf(60_000),
            gasPrice = if (fee1559) null else BigInteger.valueOf(2_000_000_000),
            maxPriorityFeePerGas = if (fee1559) BigInteger.valueOf(1_000_000_000) else null,
            maxFeePerGas = if (fee1559) BigInteger.valueOf(3_000_000_000) else null,
            accessList = accessList,
        )
    }

    private companion object {
        const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        const val SPENDER = "0x1111111111111111111111111111111111111111"
        const val ALTERED_SPENDER = "0x2111111111111111111111111111111111111111"
        const val NFT = "0x2222222222222222222222222222222222222222"
        const val SENDER = "0x3333333333333333333333333333333333333333"
        const val SELECTOR_BYTES = 4
        const val GWEI_PLACES = 9
        val STORAGE_KEY: String = "0x" + "ab".repeat(32)
        val TEN_MILLI_ETHER: BigInteger = BigInteger.TEN.pow(16)
        val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
        val UNKNOWN_CALLDATA: ByteArray = Numeric.hexStringToByteArray("0xdeadbeef" + "01".repeat(32))
        val PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
        val TO = FieldPath("evm.to")
        val ACCESS_LIST = FieldPath("evm.accessList")

        val ADDRESS_TEXT = Regex("0x(?:[0-9a-fA-F]{4} ){9}[0-9a-fA-F]{4}")
        val UINT_TEXT = Regex("0|[1-9][0-9]*")
        val DECIMAL_TEXT = Regex("(0|[1-9][0-9]*)(\\.[0-9]*[1-9])?")
        val TOKEN_AMOUNT_TEXT = Regex("(0|[1-9][0-9]*) \\((\\S+) (\\S+)\\)")
        val BYTES_TEXT = Regex("0x(?:[0-9a-f]{2})*")
        val STORAGE_KEY_TEXT = Regex("0x[0-9a-fA-F]{64}")

        val REGISTRY = Registry(
            networks = listOf(
                NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
            ),
            tokens = listOf(TokenEntry(1, USDC.lowercase(), "USDC", "USD Coin", 6)),
        )
    }
}
