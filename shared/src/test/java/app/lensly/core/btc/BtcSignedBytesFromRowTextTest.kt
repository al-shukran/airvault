package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.text
import app.lensly.app.bitcoinNetworkName
import app.lensly.core.btc.BtcSignedFixtures.chainOf
import app.lensly.core.btc.BtcSignedFixtures.fixtures
import app.lensly.core.btc.BtcSignedFixtures.mainnetVectors
import app.lensly.core.btc.BtcSignedFixtures.reviewOf
import app.lensly.core.btc.BtcSignedFixtures.seed
import app.lensly.core.btc.BtcSignedFixtures.signedRequest
import app.lensly.core.btc.BtcSignedFixtures.testnet4
import app.lensly.core.btc.BtcSignedFixtures.testnetP2wsh
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.PublicKey
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Psbt
import java.math.BigDecimal
import java.math.BigInteger
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * FS-656 property 2 for Bitcoin: each row that names a signed value shows that value. Every value is read back from the text the screen draws
 * for its row (the value's text, an address grouped as AddressGroups draws it, and the row's notes), by a parser written here from the display
 * rules. Each owned input's digest is rebuilt from the values read back and the named exclusions, and must equal the digest the signer hashes.
 *
 * The fixtures and the signing helper are [BtcSignedFixtures], which [BtcSignedBytesFromReviewTest] shares.
 *
 * Named exclusions: no row shows an input's previous output or an input's sighash type. Each is named from the request, and the
 * claim its exclusion makes is checked: the sighash is a standard one (SIGHASH_REASON). An input's spent script is shown as its address (or
 * its bytes) and is not read back here.
 *
 * Display rounding, with its rule. The Network Fee row (BTC) and the Fee row (sat) are exact, and so is every input and output amount. The Fee
 * Rate row is derived and not signed: it is in tenths of a sat per vbyte, rounded up as islands/src/fee.rs computes it, ceil(10 * fee / vsize).
 * The test recomputes it from the fee and the estimated size the rows show. The Locktime row shows a Unix-time locktime to the second,
 * so it is exact too. [aLockTimeWithSecondsIsReadBackExactly] is its regression test (#1863).
 */
class BtcSignedBytesFromRowTextTest {
    /** A row as the screen draws it: its field, its label, the text of its value, and its notes. */
    private class ShownRow(val field: String?, val label: String, val text: String, val notes: List<String>)

    private class ShownInput(val amount: Long, val sequence: Long, val owned: Boolean, val verified: Boolean)

    private class ShownOutput(val address: String, val script: ByteArray, val amount: Long, val changeIndex: Int?)

    /** How a network's addresses read: the bech32 prefix, and the base58 version bytes of its P2PKH and P2SH addresses. */
    private class Encoding(val hrp: String, val p2pkh: Int, val p2sh: Int)

    /** The request as the screen shows it, each value read back from the text of its row. */
    private class Shown(
        val scriptType: String,
        val inputs: List<ShownInput>,
        val outputs: List<ShownOutput>,
        val version: Long,
        val locktime: Long,
        val networkFee: Long?,
        val fee: Long?,
        val feeRateTenths: Long?,
        val total: Long?,
        val changeBack: Long?,
        val vsize: Long,
        val cancel: CancelRows?,
    )

    /** The texts of the Inputs and Outputs rows a cancel (#2807) shows in place of the Total and Change Back rows. */
    private class CancelRows(val inputs: String, val outputs: String)

    @Test
    fun everyFixtureIsRebuiltFromTheValuesItsRowsShow() {
        for (fixture in fixtures()) {
            val (parsed, btc, digests) = signedRequest(fixture)
            val rebuilt = rebuildOwnedDigests(reviewOf(btc, fixture), parsed, btc, fixture.account)
            assertEquals(digests.size, rebuilt.size, "${fixture.name}: one digest per owned input")
            digests.zip(rebuilt).forEachIndexed { i, (signed, shown) ->
                assertContentEquals(signed, shown, "${fixture.name}: the digest of owned input $i")
            }
        }
    }

    /** The rows that restate other rows agree with them: the fee in both units, the fee rate, the total, the change and its marks. */
    @Test
    fun theDerivedRowsAgreeWithTheValuesTheyCameFrom() {
        for (fixture in fixtures()) {
            val (_, btc, _) = signedRequest(fixture)
            checkDerived(reviewOf(btc, fixture).read(), fixture.account, fixture.name)
        }
    }

    /** One character of a shown address changed: its checksum no longer matches, so the address does not decode and the rebuild is refused. */
    @Test
    fun aChangedCharacterOfAShownAddressIsRefused() {
        val fixture = fixtures().first { it.name == "NATIVE_SEGWIT previousTransaction=true" }
        val (parsed, btc, _) = signedRequest(fixture)
        val reviewed = reviewOf(btc, fixture)
        val address = reviewed.rowOf("bitcoin.output.0.address").value as DisplayValue.Address
        val changed = reviewed.mapRows { row ->
            if (row.field == FieldPath("bitcoin.output.0.address")) row.copy(value = DisplayValue.Address(chainOf(fixture.account.network), alterLast(address.address))) else row
        }
        val refused = assertFailsWith<IllegalArgumentException> { rebuildOwnedDigests(changed, parsed, btc, fixture.account) }
        assertTrue(refused.message.orEmpty().contains("checksum"), refused.message)
    }

    /** One digit of a shown amount changed: the digest rebuilt from the row no longer equals the signed digest. */
    @Test
    fun aChangedDigitOfAShownAmountRebuildsOtherDigests() {
        val fixture = fixtures().first { it.name == "NATIVE_SEGWIT previousTransaction=true" }
        val (parsed, btc, digests) = signedRequest(fixture)
        val reviewed = reviewOf(btc, fixture)
        assertContentEquals(digests.single(), rebuildOwnedDigests(reviewed, parsed, btc, fixture.account).single())
        val amount = reviewed.rowOf("bitcoin.output.0.amount").value.text()
        val digit = amount.indexOf(' ') - 1
        val changedAmount = amount.replaceRange(digit, digit + 1, if (amount[digit] == '0') "1" else "0")
        val changed = reviewed.mapRows { row ->
            if (row.field == FieldPath("bitcoin.output.0.amount")) row.copy(value = DisplayValue.Text(changedAmount)) else row
        }
        val rebuilt = rebuildOwnedDigests(changed, parsed, btc, fixture.account).single()
        assertFalse(rebuilt.contentEquals(digests.single()), "a changed shown amount still rebuilds the signed digest")
    }

    /** The network name changed: the header names no network this test reads, so the rebuild is refused. */
    @Test
    fun aChangedNetworkNameIsRefused() {
        val fixture = fixtures().first { it.name == "NATIVE_SEGWIT previousTransaction=true" }
        val (parsed, btc, _) = signedRequest(fixture)
        val reviewed = reviewOf(btc, fixture)
        val changed = reviewed.copy(network = reviewed.network.copy(name = "Bitcoin Testnet3"))
        val refused = assertFailsWith<IllegalArgumentException> { rebuildOwnedDigests(changed, parsed, btc, fixture.account) }
        assertTrue(refused.message.orEmpty().contains("Bitcoin Testnet3"), refused.message)
    }

    /** The P2WSH output shows the address BIP-173 names, and the script read back from that row is the script the transaction pays. */
    @Test
    fun aP2wshOutputShowsItsBipAddressAndReadsBackItsScript() {
        val fixture = fixtures().first { it.name == "NATIVE_SEGWIT P2WSH output" }
        val (parsed, btc, _) = signedRequest(fixture)
        val reviewed = reviewOf(btc, fixture)
        assertEquals(AddressGroups.group(testnetP2wsh.address), reviewed.shownText("bitcoin.output.0.address"), "the P2WSH output row")
        assertContentEquals(parsed.global.tx.txOut[0].publicKeyScript.toByteArray(), reviewed.read().outputs[0].script)
    }

    /**
     * Each mainnet output shows the address its BIP vector names, grouped as AddressGroups draws it, and the script read back from that row is
     * the script the transaction pays. The vectors cover P2PKH, P2SH, P2WPKH, P2WSH and P2TR.
     */
    @Test
    fun eachMainnetOutputShowsItsBipAddressAndReadsBackItsScript() {
        val fixture = fixtures().first { it.account.network == BtcNetwork.MAINNET }
        val (parsed, btc, _) = signedRequest(fixture)
        val reviewed = reviewOf(btc, fixture)
        mainnetVectors.forEachIndexed { j, vector ->
            assertEquals(AddressGroups.group(vector.address), reviewed.shownText("bitcoin.output.$j.address"), "the mainnet output $j row")
        }
        val shown = reviewed.read()
        assertEquals(parsed.global.tx.txOut.size, shown.outputs.size, "the rows show another number of outputs")
        shown.outputs.forEachIndexed { j, output ->
            assertContentEquals(parsed.global.tx.txOut[j].publicKeyScript.toByteArray(), output.script, "the script read back from output $j")
        }
        mainnetVectors.forEachIndexed { j, vector ->
            assertContentEquals(vector.script, shown.outputs[j].script, "output $j does not pay the script of its BIP vector")
        }
    }

    /**
     * Regression test for #1863. The Locktime row used to show a Unix-time locktime to the minute, so the seconds of the
     * signed locktime were shown nowhere on the screen. The row now shows them, and this test reads the locktime back exactly.
     */
    @Test
    fun aLockTimeWithSecondsIsReadBackExactly() {
        val account = BtcAccount.fromSeed(seed, testnet4, ScriptType.NATIVE_SEGWIT)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(
            listOf(spend),
            BtcFixtures.paying(account, paid = 30_000L, change = 60_000L),
            lockTime = LOCK_TIME_WITH_SECONDS,
        )
        val fixture = SignedFixture("NATIVE_SEGWIT locktime $LOCK_TIME_WITH_SECONDS", psbt, account, InputVerificationPolicy.STRICT)
        val (parsed, btc, _) = signedRequest(fixture)
        assertEquals(
            parsed.global.tx.lockTime,
            reviewOf(btc, fixture).read().locktime,
            "the Locktime row does not show the signed locktime",
        )
    }

    /**
     * The digest of each input the screen says Lensly signs, rebuilt from the values the rows read back and the named exclusions. The key of an
     * owned input is the one at its path in [btc], the path the signer signs with, which the screen does not show.
     */
    private fun rebuildOwnedDigests(review: Review, psbt: Psbt, btc: BtcReview, account: BtcAccount): List<ByteArray> {
        val shown = review.read()
        val tx = psbt.global.tx
        val spent = BtcPsbt.spentOutputs(psbt).map { requireNotNull(it) }
        assertEquals(tx.txIn.size, shown.inputs.size, "the rows show another number of inputs")
        assertEquals(tx.txOut.size, shown.outputs.size, "the rows show another number of outputs")
        val owned = shown.inputs.indices.filter { shown.inputs[it].owned }
        assertEquals(btc.inputs.filter { it.ownerPath != null }.map { it.index }, owned, "the rows name other inputs as signed")
        fun keyOf(index: Int): PublicKey {
            val path = requireNotNull(btc.inputs[index].ownerPath).path
            return account.publicKey(path[path.size - 2].toInt(), path[path.size - 1].toInt())
        }
        val scripts = shown.inputs.indices.map { i ->
            if (i in owned) scriptPubKeyOf(account.scriptType, keyOf(i)) else spent[i].publicKeyScript.toByteArray()
        }
        for (i in owned) {
            assertContentEquals(spent[i].publicKeyScript.toByteArray(), scripts[i], "input $i does not spend the script of its own key")
        }
        val rebuiltTx = Transaction(
            version = shown.version,
            txIn = shown.inputs.indices.map { TxIn(tx.txIn[it].outPoint, ByteVector.empty, shown.inputs[it].sequence) },
            txOut = shown.outputs.map { TxOut(Satoshi(it.amount), ByteVector(it.script)) },
            lockTime = shown.locktime,
        )
        val prevouts = shown.inputs.indices.map { TxOut(Satoshi(shown.inputs[it].amount), ByteVector(scripts[it])) }
        return owned.map { i ->
            val sighash = standardSighash(psbt, i, account.scriptType)
            val amount = Satoshi(shown.inputs[i].amount)
            when (account.scriptType) {
                ScriptType.TAPROOT -> rebuiltTx.hashForSigningTaprootKeyPath(i, prevouts, sighash).toByteArray()
                ScriptType.LEGACY -> rebuiltTx.hashForSigning(i, scripts[i], sighash, amount, SIGVERSION_BASE)
                ScriptType.NATIVE_SEGWIT ->
                    rebuiltTx.hashForSigning(i, p2pkhOf(scripts[i].copyOfRange(2, 22)), sighash, amount, SIGVERSION_WITNESS_V0)
                ScriptType.NESTED_SEGWIT -> rebuiltTx.hashForSigning(
                    i,
                    p2pkhOf(Script.write(Script.pay2wpkh(keyOf(i))).copyOfRange(2, 22)),
                    sighash,
                    amount,
                    SIGVERSION_WITNESS_V0,
                )
            }
        }
    }

    /** The sighash type of input [index], which must be one the signer signs with: ALL, and DEFAULT or ALL for taproot (SIGHASH_REASON). */
    private fun standardSighash(psbt: Psbt, index: Int, type: ScriptType): Int {
        val standard = if (type == ScriptType.TAPROOT) listOf(SigHash.SIGHASH_DEFAULT, SigHash.SIGHASH_ALL) else listOf(SigHash.SIGHASH_ALL)
        val sighash = psbt.inputs[index].sighashType ?: standard.first()
        assertTrue(sighash in standard, "input $index is signed with sighash $sighash, which SIGHASH_REASON does not cover")
        return sighash
    }

    /** Every row of the review, in display order, as the screen draws it. */
    private fun Review.shownRows(): List<ShownRow> = (facts + sections.flatMap { it.rows }).map { row ->
        val value = row.value
        ShownRow(
            field = row.field?.value,
            label = row.label,
            text = if (value is DisplayValue.Address) AddressGroups.group(value.address) else value.text(),
            notes = row.notes,
        )
    }

    private fun Review.rowOf(field: String): ReviewRow = (facts + sections.flatMap { it.rows }).single { it.field?.value == field }

    /** The text the screen draws for the row of [field]. */
    private fun Review.shownText(field: String): String = shownRows().single { it.field == field }.text

    /** The request as the screen draws it: each value is read back from the text of its row, and the notes say whether Lensly signs it. */
    private fun Review.read(): Shown {
        val encoding = requireNotNull(ENCODINGS[network.name]) { "\"${network.name}\" is not a network this test reads" }
        val rows = shownRows()
        fun row(field: String): ShownRow = rows.single { it.field == field }
        fun optional(text: String, parse: (String) -> Long): Long? = if (text == UNKNOWN) null else parse(text)
        fun whole(text: String, parse: (String) -> Long): Long = if (text == NONE) 0L else parse(text)
        val version = versionOf(row("bitcoin.version").text)
        val inputs = (0 until rows.count { it.field?.matches(INPUT_AMOUNT) == true }).map { i ->
            val amount = row("bitcoin.input.$i.amount")
            ShownInput(
                amount = btcOf(amount.text),
                sequence = sequenceOf(row("bitcoin.input.$i.sequence").text, version),
                owned = OWNED_NOTE in amount.notes,
                verified = UNVERIFIED_NOTE !in amount.notes,
            )
        }
        val outputs = (0 until rows.count { it.field?.matches(OUTPUT_AMOUNT) == true }).map { j ->
            val address = requireNotNull(rows.singleOrNull { it.field == "bitcoin.output.$j.address" }) {
                "output $j shows a script, and this test reads no script row"
            }
            val text = addressOf(address.text)
            ShownOutput(
                address = text,
                script = scriptOf(text, encoding),
                amount = btcOf(row("bitcoin.output.$j.amount").text),
                changeIndex = address.notes.firstNotNullOfOrNull { CHANGE_NOTE.matchEntire(it)?.groupValues?.get(1)?.toInt() },
            )
        }
        // A cancel (#2807) shows the coins it spends and its one output in place of the Total and Change Back rows, and shows neither of those.
        val cancel = rows.singleOrNull { it.field == "bitcoin.output-count" }?.let { outputs ->
            assertTrue(rows.none { it.field == "bitcoin.total" || it.field == "bitcoin.change" }, "a cancel also shows a Total or Change Back row")
            CancelRows(row("bitcoin.input-count").text, outputs.text)
        }
        val feeRow = rows.single { it.field == "bitcoin.fee" && it.label == "Fee" }.text
        val networkFeeRow = rows.single { it.field == "bitcoin.fee" && it.label == "Network Fee" }.text
        return Shown(
            scriptType = row("bitcoin.script-type").text,
            inputs = inputs,
            outputs = outputs,
            version = version,
            locktime = whole(row("bitcoin.locktime").text) { lockTimeOf(it) },
            networkFee = optional(networkFeeRow) { btcOf(it) },
            fee = optional(feeRow) { satOf(it) },
            feeRateTenths = optional(row("bitcoin.fee-rate").text) { tenthsOf(it) },
            total = if (cancel == null) optional(row("bitcoin.total").text) { btcOf(it) } else null,
            changeBack = if (cancel == null) whole(row("bitcoin.change").text) { btcOf(it) } else null,
            vsize = vsizeOf(row("bitcoin.size").text),
            cancel = cancel,
        )
    }

    private fun checkDerived(shown: Shown, account: BtcAccount, name: String) {
        assertEquals(account.scriptType.name, shown.scriptType, "$name: the Script Type row")
        assertEquals(shown.networkFee, shown.fee, "$name: the Network Fee row and the Fee row show different fees")
        val paid = shown.outputs.filter { it.changeIndex == null }.sumOf { it.amount }
        val change = shown.outputs.filter { it.changeIndex != null }.sumOf { it.amount }
        val cancel = shown.cancel
        if (cancel == null) {
            assertEquals(change, shown.changeBack, "$name: the Change Back row")
        } else {
            assertEquals(1, shown.outputs.size, "$name: a cancel shows more than one output")
            assertTrue(shown.outputs.single().changeIndex != null, "$name: the one output of a cancel is not marked as this account's change")
            assertEquals("1 · this wallet", cancel.outputs, "$name: the Outputs row")
            assertEquals(shown.inputs.size.toString(), cancel.inputs, "$name: the Inputs row")
        }
        for (output in shown.outputs) {
            output.changeIndex?.let { index ->
                assertEquals(account.changeAddress(index), output.address, "$name: the output marked as change at index $index")
            }
        }
        val fee = shown.fee
        if (fee == null) {
            assertTrue(shown.inputs.any { !it.verified }, "$name: the fee is unknown, though every input amount is verified")
            assertEquals(null, shown.feeRateTenths, "$name: the Fee Rate row shows a rate without a fee")
            assertEquals(null, shown.total, "$name: the Total row shows a total without a fee")
        } else {
            assertTrue(shown.inputs.all { it.verified }, "$name: the fee is shown, though an input amount is unverified")
            val inputTotal = shown.inputs.sumOf { it.amount }
            val outputTotal = shown.outputs.sumOf { it.amount }
            assertEquals(inputTotal - outputTotal, fee, "$name: the fee is not the inputs minus the outputs")
            // A cancel shows no Total row: its total is the fee.
            if (cancel == null) assertEquals(paid + fee, shown.total, "$name: the Total row")
            val roundedUp = (10 * fee + shown.vsize - 1) / shown.vsize
            assertEquals(roundedUp, shown.feeRateTenths, "$name: the Fee Rate row is not the fee over the size, rounded up")
        }
    }

    /** The address a grouped text names: every group but the last has four characters, and the groups joined back give the address. */
    private fun addressOf(grouped: String): String {
        val groups = grouped.split(" ")
        require(groups.dropLast(1).all { it.length == 4 } && groups.last().length in 1..4) {
            "\"$grouped\" is not an address in groups of four"
        }
        return groups.joinToString("")
    }

    /** "0.00030000 BTC": an amount in BTC with all eight decimals, read exactly. */
    private fun btcOf(text: String): Long {
        require(BTC_TEXT.matches(text)) { "\"$text\" is not a BTC amount with eight decimals" }
        return BigDecimal(text.removeSuffix(" BTC")).movePointRight(BTC_DECIMALS).longValueExact()
    }

    /** "1234 sat": a whole number of satoshis. */
    private fun satOf(text: String): Long {
        require(SAT_TEXT.matches(text)) { "\"$text\" is not a whole number of satoshis" }
        return text.removeSuffix(" sat").toLong()
    }

    /** "12.3 sat/vB": a fee rate in tenths of a satoshi per vbyte. */
    private fun tenthsOf(text: String): Long {
        val match = requireNotNull(TENTHS_TEXT.matchEntire(text)) { "\"$text\" is not a fee rate in tenths" }
        return match.groupValues[1].toLong() * 10 + match.groupValues[2].toLong()
    }

    /** "141 vB": the estimated size. */
    private fun vsizeOf(text: String): Long {
        val match = requireNotNull(VSIZE_TEXT.matchEntire(text)) { "\"$text\" is not a size in vB" }
        return match.groupValues[1].toLong()
    }

    /** "2": the transaction version, in decimal. */
    private fun versionOf(text: String): Long {
        val match = requireNotNull(VERSION_TEXT.matchEntire(text)) { "\"$text\" is not a version" }
        return match.groupValues[1].toLong()
    }

    /**
     * "0xFFFFFFFD, replace-by-fee on", with ", relative lock ..." after it when the sequence holds one: the sequence, and its flag, which must
     * agree with the sequence (BIP125). The relative lock is named exactly when the sequence holds one in a transaction of [version] (BIP68).
     */
    private fun sequenceOf(text: String, version: Long): Long {
        val match = requireNotNull(SEQUENCE_TEXT.matchEntire(text)) { "\"$text\" is not a sequence" }
        val sequence = match.groupValues[1].toLong(16)
        require((sequence < RBF_LIMIT) == (match.groupValues[2] == "on")) { "\"$text\" names a replace-by-fee state its sequence does not have" }
        val locked = version >= 2 && (sequence and (1L shl 31)) == 0L && (sequence and 0xFFFFL) != 0L
        require(locked == match.groupValues[3].isNotEmpty()) { "\"$text\" names a relative lock its sequence does not hold" }
        return sequence
    }

    /** "Block 800000", or "14 Nov 2023 22:13:21 UTC" for a Unix time, read to the second the row shows. */
    private fun lockTimeOf(text: String): Long {
        BLOCK_TEXT.matchEntire(text)?.let { match ->
            val height = match.groupValues[1].toLong()
            require(height < LOCK_TIME_THRESHOLD) { "\"$text\" is a block height above the threshold" }
            return height
        }
        val match = requireNotNull(DATE_TEXT.matchEntire(text)) { "\"$text\" is not a locktime" }
        val (day, month, year, hour, minute, second) = match.destructured
        val time = LocalDateTime.of(year.toInt(), MONTHS.indexOf(month) + 1, day.toInt(), hour.toInt(), minute.toInt(), second.toInt())
        return time.toEpochSecond(ZoneOffset.UTC).also { epoch ->
            require(epoch >= LOCK_TIME_THRESHOLD) { "\"$text\" is a date below the threshold" }
        }
    }

    /** The scriptPubKey of an address of [encoding]'s network: bech32 or bech32m when it starts with its prefix, else base58 P2PKH or P2SH. */
    private fun scriptOf(address: String, encoding: Encoding): ByteArray =
        if (address.startsWith("${encoding.hrp}1")) segwitScript(address, encoding.hrp) else base58Script(address, encoding)

    /** The scriptPubKey of a bech32 (witness version 0) or bech32m (later versions) address, checked against its checksum (BIP173, BIP350). */
    private fun segwitScript(address: String, hrp: String): ByteArray {
        require(address == address.lowercase()) { "\"$address\" is not in lowercase" }
        val data = address.substring(hrp.length + 1).map { c ->
            BECH32_ALPHABET.indexOf(c).also { require(it >= 0) { "\"$address\" has \"$c\", which no bech32 address uses" } }
        }
        require(data.size > BECH32_CHECKSUM_LENGTH) { "\"$address\" is too short" }
        val version = data.first()
        require(version <= 16) { "\"$address\" has witness version $version" }
        val constant = if (version == 0) BECH32_CONST else BECH32M_CONST
        require(polymod(hrpExpand(hrp) + data) == constant) { "\"$address\" has a bad checksum" }
        val program = fiveBitToBytes(data.subList(1, data.size - BECH32_CHECKSUM_LENGTH))
        require(program.size == 20 || program.size == 32) { "\"$address\" has a witness program of ${program.size} bytes" }
        val opcode = if (version == 0) 0 else 0x50 + version
        return bytesOf(opcode, program.size) + program
    }

    /** The scriptPubKey of a base58 P2PKH or P2SH address of [encoding]'s network, checked against its 4-byte checksum (double SHA-256). */
    private fun base58Script(address: String, encoding: Encoding): ByteArray {
        var number = BigInteger.ZERO
        for (c in address) {
            val digit = BASE58_ALPHABET.indexOf(c)
            require(digit >= 0) { "\"$address\" has \"$c\", which no base58 address uses" }
            number = number.multiply(BigInteger.valueOf(BASE58_RADIX)).add(BigInteger.valueOf(digit.toLong()))
        }
        val leadingZeros = address.takeWhile { it == '1' }.length
        val digits = number.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        val decoded = ByteArray(leadingZeros) + digits
        require(decoded.size == BASE58_ADDRESS_BYTES) { "\"$address\" is not a base58 address" }
        val payload = decoded.copyOfRange(0, BASE58_ADDRESS_BYTES - BASE58_CHECKSUM_BYTES)
        val checksum = sha256(sha256(payload)).copyOf(BASE58_CHECKSUM_BYTES)
        require(checksum.contentEquals(decoded.copyOfRange(payload.size, decoded.size))) { "\"$address\" has a bad checksum" }
        val hash = payload.copyOfRange(1, payload.size)
        return when (payload[0].toInt() and 0xFF) {
            encoding.p2pkh -> bytesOf(0x76, 0xa9, 0x14) + hash + bytesOf(0x88, 0xac)
            encoding.p2sh -> bytesOf(0xa9, 0x14) + hash + bytesOf(0x87)
            else -> throw IllegalArgumentException("\"$address\" is not a P2PKH or P2SH address of its network")
        }
    }

    /** The five-bit groups of a bech32 data part, regrouped into bytes with no padding left over (BIP173). */
    private fun fiveBitToBytes(values: List<Int>): ByteArray {
        var accumulator = 0
        var bits = 0
        val out = ArrayList<Byte>()
        for (value in values) {
            accumulator = ((accumulator shl 5) or value) and 0xFFF
            bits += 5
            while (bits >= 8) {
                bits -= 8
                out.add(((accumulator shr bits) and 0xFF).toByte())
            }
        }
        require(bits < 5 && (accumulator and ((1 shl bits) - 1)) == 0) { "the padding of the address is not zero" }
        return out.toByteArray()
    }

    private fun polymod(values: List<Int>): Int {
        var checksum = 1
        for (value in values) {
            val top = checksum ushr 25
            checksum = ((checksum and 0x1FFFFFF) shl 5) xor value
            for (i in 0 until 5) {
                if (((top shr i) and 1) == 1) checksum = checksum xor BECH32_GENERATOR[i]
            }
        }
        return checksum
    }

    private fun hrpExpand(hrp: String): List<Int> = hrp.map { it.code shr 5 } + 0 + hrp.map { it.code and 31 }

    /** [address] with its last character changed to another character of its alphabet, so its checksum no longer matches. */
    private fun alterLast(address: String): String = address.dropLast(1) + (if (address.last() == 'p') 'q' else 'p')

    private fun p2pkhOf(hash: ByteArray): ByteArray = Script.write(Script.pay2pkh(hash))

    private fun bytesOf(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun Review.mapRows(change: (ReviewRow) -> ReviewRow): Review = copy(
        facts = facts.map(change),
        sections = sections.map { section -> section.copy(rows = section.rows.map(change)) },
    )

    private companion object {
        const val TESTNET4_NAME = "Bitcoin Testnet4"
        val MAINNET_NAME = bitcoinNetworkName(BtcNetwork.MAINNET)

        /** The address encodings the read-back knows, by the network name the review shows. */
        val ENCODINGS = mapOf(
            TESTNET4_NAME to Encoding(hrp = "tb", p2pkh = 0x6f, p2sh = 0xc4),
            MAINNET_NAME to Encoding(hrp = "bc", p2pkh = 0x00, p2sh = 0x05),
        )
        const val UNKNOWN = "Unknown"
        const val NONE = "None"
        const val OWNED_NOTE = "Owned by this wallet, so Lensly signs it"
        const val UNVERIFIED_NOTE = "Amount not verified against its previous transaction"
        const val BTC_DECIMALS = 8

        /** The sigversion of a legacy digest, and of a witness v0 digest (BIP143), as bitcoin-kmp's hashForSigning takes them. */
        const val SIGVERSION_BASE = 0
        const val SIGVERSION_WITNESS_V0 = 1

        /** A locktime below this is a block height, and from it up a Unix time (BIP65). */
        const val LOCK_TIME_THRESHOLD = 500_000_000L

        /** A Unix-time locktime with a whole second, which the Locktime row must show exactly. */
        const val LOCK_TIME_WITH_SECONDS = 1_700_000_001L

        /** The first sequence that does not signal replace-by-fee (BIP125). */
        const val RBF_LIMIT = 0xFFFFFFFEL

        const val BASE58_RADIX = 58L
        const val BASE58_ADDRESS_BYTES = 25
        const val BASE58_CHECKSUM_BYTES = 4
        const val BECH32_CHECKSUM_LENGTH = 6
        const val BECH32_CONST = 1
        const val BECH32M_CONST = 0x2bc830a3
        const val BECH32_ALPHABET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        const val BASE58_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        val BECH32_GENERATOR = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val BTC_TEXT = Regex("(0|[1-9][0-9]*)\\.[0-9]{8} BTC")
        val SAT_TEXT = Regex("(0|[1-9][0-9]*) sat")
        val TENTHS_TEXT = Regex("(0|[1-9][0-9]*)\\.([0-9]) sat/vB")
        val VSIZE_TEXT = Regex("(0|[1-9][0-9]*) vB")
        val SEQUENCE_TEXT = Regex("0x([0-9A-F]{8}), replace-by-fee (on|off)(, relative lock .+)?")
        val VERSION_TEXT = Regex("(0|[1-9][0-9]*)")
        val BLOCK_TEXT = Regex("Block (0|[1-9][0-9]*)")
        val DATE_TEXT = Regex("(\\d{1,2}) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) (\\d{4}) (\\d{2}):(\\d{2}):(\\d{2}) UTC")
        val CHANGE_NOTE = Regex("Your change, at change index (0|[1-9][0-9]*)")
        val INPUT_AMOUNT = Regex("bitcoin\\.input\\.\\d+\\.amount")
        val OUTPUT_AMOUNT = Regex("bitcoin\\.output\\.\\d+\\.amount")
    }
}
