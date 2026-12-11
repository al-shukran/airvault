package app.lumio.evm

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.pair.PairedWallets
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The nonces of the EVM sends that Lumio broadcast, and the vault record that keeps them (#1894). */
class EvmSentNoncesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    private val account = "0x" + "Ab".repeat(20)
    private val other = "0x" + "cd".repeat(20)

    @Test
    fun aMissingRecordReadsAsEmpty() {
        assertEquals(emptyList(), EvmSentNonces.read(session))
        assertEquals(false, EvmSentNonces.holds(session, 1L, account, 0L))
    }

    @Test
    fun aRecordThatDoesNotParseReadsAsEmpty() {
        session.putVaultRecord(EvmSentNonces.RECORD, "not a record".encodeToByteArray())

        assertEquals(emptyList(), EvmSentNonces.read(session))
        // It cannot show that a nonce is clean (#3576).
        assertEquals(null, EvmSentNonces.holds(session, 1L, account, 0L))
    }

    @Test
    fun aRecordThatFailsAuthenticationReadsAsEmptyAndTheVaultStillOpens() {
        EvmSentNonces.add(session, "wallet-1", 1L, account, 7L)
        // Every file of the record folder is damaged, so the one record of the vault fails its tag.
        VaultLayout(tmp.root).vaultRecords.listFiles().orEmpty().forEach { file ->
            file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        }

        assertEquals(emptyList(), EvmSentNonces.read(session))
        // It cannot show that a nonce is clean (#3576).
        assertEquals(null, EvmSentNonces.holds(session, 1L, account, 7L))
        // #3582: a new send leaves the damaged record as it is, so the nonce it held (7) still cannot be shown clean.
        EvmSentNonces.add(session, "wallet-1", 1L, account, 8L)
        assertEquals(null, EvmSentNonces.holds(session, 1L, account, 7L))
    }

    @Test
    fun anAddedNonceIsHeldForItsAccountInAnyCase() {
        EvmSentNonces.add(session, "wallet-1", 1L, account, 7L)
        EvmSentNonces.add(session, "wallet-1", 1L, account, 7L)

        assertEquals(listOf(EvmSentNonce("wallet-1", 1L, account.lowercase(), 7L)), EvmSentNonces.read(session), "a repeated send is kept once")
        assertEquals(true, EvmSentNonces.holds(session, 1L, account.uppercase().replace("0X", "0x"), 7L))
        assertEquals(false, EvmSentNonces.holds(session, 1L, account, 8L))
    }

    @Test
    fun atMost64NoncesAreKeptForAnAccountOnAChainTheOldestDroppedFirst() {
        for (nonce in 0L until 66L) EvmSentNonces.add(session, "wallet-1", 1L, account, nonce)
        EvmSentNonces.add(session, "wallet-1", 1L, other, 0L)
        EvmSentNonces.add(session, "wallet-1", 10L, account, 0L)

        val held = EvmSentNonces.read(session)
        assertEquals((2L until 66L).toList(), held.filter { it.chainId == 1L && it.account == account.lowercase() }.map { it.nonce })
        assertEquals(true, EvmSentNonces.holds(session, 1L, other, 0L), "another account keeps its own nonces")
        assertEquals(true, EvmSentNonces.holds(session, 10L, account, 0L), "another chain keeps its own nonces")
    }

    @Test
    fun dropConfirmedDropsOnlyTheNoncesBelowTheConfirmedCountOfThatAccountAndChain() {
        listOf(6L, 7L, 8L).forEach { EvmSentNonces.add(session, "wallet-1", 1L, account, it) }
        EvmSentNonces.add(session, "wallet-1", 1L, other, 6L)
        EvmSentNonces.add(session, "wallet-1", 10L, account, 6L)

        EvmSentNonces.dropConfirmed(session, 1L, account, 8L)

        assertEquals(
            listOf(EvmSentNonce("wallet-1", 1L, account.lowercase(), 8L), EvmSentNonce("wallet-1", 1L, other, 6L), EvmSentNonce("wallet-1", 10L, account.lowercase(), 6L)),
            EvmSentNonces.read(session),
        )
    }

    @Test
    fun dropWalletRemovesItsRecords() {
        val deleted = "11111111-2222-4333-8444-555555555555"
        EvmSentNonces.add(session, deleted, 1L, account, 7L)
        EvmSentNonces.add(session, "wallet-2", 1L, other, 3L)

        // Deleting the pairing is what drops its nonces.
        PairedWallets.delete(session, deleted)

        assertEquals(listOf(EvmSentNonce("wallet-2", 1L, other, 3L)), EvmSentNonces.read(session))
    }
}
