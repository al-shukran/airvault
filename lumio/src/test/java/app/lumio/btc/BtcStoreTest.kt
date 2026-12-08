package app.lumio.btc

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.FakeClock
import app.lumio.data.FakeKvDao
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.cache.CachePolicy
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The whole coin supply in sats, written out here so these tests do not lean on the constant they check. */
private const val SUPPLY = 2_100_000_000_000_000L

/**
 * A stored Bitcoin scan is used only when it passes the checks a fresh scan passes (issue #2277). One that fails them reads as no scan yet, and a stored
 * scan of the released format that passes them reads back unchanged.
 */
class BtcStoreTest {
    private val key = "wallet-1_TESTNET4_NATIVE_SEGWIT"

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    private val cache = Cache(FakeKvDao(), CacheKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 }), FakeClock(1_000L))

    private val store by lazy { BtcStore(cache, BtcUsedIndexes(session)) }

    /** A scan of [key] that passes every check: 150,000 sats confirmed, 10,000 pending out, in two unspent outputs. */
    private fun scan(
        confirmed: Long = 150_000L,
        unconfirmed: Long = -10_000L,
        values: List<Long> = listOf(120_000L, 20_000L),
    ) = BtcSnapshot(
        key = key,
        identity = "tb1qidentity",
        scannedAtMs = 1L,
        tipHeight = 850_000L,
        confirmedSats = confirmed,
        unconfirmedSats = unconfirmed,
        nextReceiveIndex = 3,
        utxos = values.mapIndexed { i, v -> BtcUtxo("%064x".format(i), i, v, 849_990L) },
        transactions = emptyList(),
        addresses = listOf("tb1qaddress0", "tb1qaddress2"),
        highestUsed = BtcUsed(receive = 2, change = 1),
    )

    /** Stores [snapshot] with the unchecked encoder, as an earlier Lumio release could have, and reads it back. */
    private suspend fun storedThenRead(snapshot: BtcSnapshot): BtcSnapshot? {
        store.save(snapshot)
        return store.snapshot(key)
    }

    @Test
    fun aStoredBalanceOutsideTheCoinSupplyReadsAsNoScan() = runBlocking {
        val outside = mapOf(
            "confirmed above the supply" to scan(confirmed = SUPPLY + 1, unconfirmed = 0L),
            "confirmed below zero" to scan(confirmed = -1L, unconfirmed = 1L),
            "unconfirmed above the supply" to scan(confirmed = 0L, unconfirmed = SUPPLY + 1),
            "unconfirmed below minus the supply" to scan(confirmed = SUPPLY, unconfirmed = -SUPPLY - 1),
            "combined below zero" to scan(confirmed = 100L, unconfirmed = -101L),
            "combined above the supply" to scan(confirmed = SUPPLY, unconfirmed = 1L),
            "confirmed at Long.MAX_VALUE" to scan(confirmed = Long.MAX_VALUE, unconfirmed = 0L),
            "unconfirmed at Long.MIN_VALUE" to scan(confirmed = 0L, unconfirmed = Long.MIN_VALUE),
        )
        for ((name, snapshot) in outside) {
            assertNull(storedThenRead(snapshot), "a stored scan with $name reads as no scan yet")
        }
        assertEquals(
            mapOf(key to BtcUsed(receive = 2, change = 1)),
            BtcUsedIndexes.read(session),
            "the used-address window is stored apart and stays",
        )
        assertEquals(scan(confirmed = SUPPLY, unconfirmed = -SUPPLY).copy(highestUsed = BtcUsed.NONE), storedThenRead(scan(confirmed = SUPPLY, unconfirmed = -SUPPLY)), "at the limits, the stored scan is read")
        assertEquals(scan(confirmed = 0L, unconfirmed = SUPPLY).copy(highestUsed = BtcUsed.NONE), storedThenRead(scan(confirmed = 0L, unconfirmed = SUPPLY)), "at the limits, the stored scan is read")
    }

    @Test
    fun aStoredCoinOutsideTheCoinSupplyReadsAsNoScan() = runBlocking {
        val outside = mapOf(
            "an unspent value above the supply" to scan(values = listOf(SUPPLY + 1)),
            "an unspent value below zero" to scan(values = listOf(-1L, 1L)),
            "an unspent total above the supply" to scan(values = listOf(SUPPLY, 1L)),
            "an unspent total that wraps past Long.MAX_VALUE" to scan(values = listOf(Long.MAX_VALUE, Long.MAX_VALUE, 2L)),
        )
        for ((name, snapshot) in outside) {
            assertNull(storedThenRead(snapshot), "a stored scan with $name reads as no scan yet")
        }
        val atSupply = scan(values = listOf(SUPPLY - 1, 1L))
        assertEquals(atSupply.copy(highestUsed = BtcUsed.NONE), storedThenRead(atSupply), "coins that sum to the supply itself are read")
    }

    @Test
    fun aStoredTransactionTotalOutsideTheCoinSupplyReadsAsNoScan() = runBlocking {
        fun withTotal(net: Long) = scan().copy(transactions = listOf(BtcTx("c".repeat(64), 1_000L, 849_990L, 1L), BtcTx("d".repeat(64), net, null, null)))
        val outside = mapOf(
            "a transaction total above the supply" to withTotal(SUPPLY + 1),
            "a transaction total below minus the supply" to withTotal(-SUPPLY - 1),
            "a transaction total at Long.MAX_VALUE" to withTotal(Long.MAX_VALUE),
            "a transaction total at Long.MIN_VALUE" to withTotal(Long.MIN_VALUE),
        )
        for ((name, snapshot) in outside) {
            assertNull(storedThenRead(snapshot), "a stored scan with $name reads as no scan yet")
        }
        for (net in listOf(SUPPLY, -SUPPLY)) {
            assertEquals(withTotal(net).copy(highestUsed = BtcUsed.NONE), storedThenRead(withTotal(net)), "a transaction total of $net is read")
        }
    }

    @Test
    fun aStoredScanOfAnAccountNoLongerPairedIsDroppedEvenWhenItsAmountsFailTheChecks() = runBlocking {
        store.save(scan(confirmed = SUPPLY + 1, unconfirmed = 0L))

        store.retain(setOf(key))
        assertNotNull(cache.get(CachePolicy.LastKnown, "btc-scan/$key"), "the scan of a paired account stays")

        store.retain(emptySet())
        assertNull(cache.get(CachePolicy.LastKnown, "btc-scan/$key"), "the scan of an account no longer paired is dropped, though its amounts fail the checks")
    }

    @Test
    fun aStoredScanOfTheReleasedFormatIsStillRead() = runBlocking {
        cache.put(CachePolicy.LastKnown, "btc-scan/$key", RELEASED.hexToBytes())

        val read = store.snapshot(key)

        val expected = BtcSnapshot(
            key = key,
            identity = "tb1qidentity",
            scannedAtMs = 1_733_000_000_000L,
            tipHeight = 850_000L,
            confirmedSats = 150_000L,
            unconfirmedSats = -20_000L,
            nextReceiveIndex = 3,
            utxos = listOf(BtcUtxo("a".repeat(64), 0, 120_000L, 849_990L), BtcUtxo("b".repeat(64), 1, 10_000L, null)),
            transactions = listOf(BtcTx("a".repeat(64), 120_000L, 849_990L, 1_732_990_000L), BtcTx("b".repeat(64), -20_000L, null, null)),
            addresses = listOf("tb1qaddress0", "tb1qaddress2"),
            complete = false,
        )
        assertEquals(expected, read, "a scan stored by the released format, with every value in range, reads back unchanged")
    }

    private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        /**
         * The value that the released scan store (format version 5, the format of Lumio 1.1.0 and of master before issue #2277) wrote for the
         * scan in [aStoredScanOfTheReleasedFormatIsStillRead]: captured from `BtcStore.save` before the checks were added.
         */
        const val RELEASED =
        "0500000001001f77616c6c65742d315f544553544e4554345f4e41544956455f534547574954000c746231716964656e74697479000001937ed97200" +
        "00000000000cf85000000000000249f0ffffffffffffb1e0000000030000000200406161616161616161616161616161616161616161616161616161" +
        "616161616161616161616161616161616161616161616161616161616161616161616161616100000000000000000001d4c00100000000000cf84600" +
        "406262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262" +
        "626262626200000001000000000000271000000000000000000000000002004061616161616161616161616161616161616161616161616161616161" +
        "616161616161616161616161616161616161616161616161616161616161616161616161000000000001d4c00100000000000cf8460100000000674b" +
        "543000406262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262626262" +
        "6262626262626262ffffffffffffb1e000000000000000000000000000000000000000000002000c746231716164647265737330000c746231716164" +
        "64726573733200"
    }
}
