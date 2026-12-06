package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The highest used index of each Bitcoin account, the vault record that keeps it, and the window it sets. */
class BtcUsedIndexesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    @Test
    fun aWindowIsTheHighestUsedIndexAndTheGapAfterIt() {
        assertEquals(BtcAccount.GAP_LIMIT, BtcUsed.NONE.window, "an account with no use keeps the gap from index 0")
        assertEquals(20 + 1 + BtcAccount.GAP_LIMIT, BtcUsed(receive = 20).window)
        assertEquals(25 + 1 + BtcAccount.GAP_LIMIT, BtcUsed(receive = 3, change = 25).window, "either chain counts")
    }

    @Test
    fun aWindowStaysBoundedWhateverIndexIsStored() {
        assertEquals(BtcUsed.MAX_INDEX + 1 + BtcAccount.GAP_LIMIT, BtcUsed(receive = Int.MAX_VALUE).window, "a huge index must not overflow the window")
        assertEquals(BtcUsed.MAX_INDEX + 1 + BtcAccount.GAP_LIMIT, BtcUsed(change = Int.MAX_VALUE - 1).window)
    }

    @Test
    fun aStoredIndexPastTheMaximumReadsAsTheMaximum() {
        BtcUsedIndexes(session).raise("wallet-1_MAINNET", BtcUsed(receive = Int.MAX_VALUE, change = 3))

        assertEquals(BtcUsed(receive = BtcUsed.MAX_INDEX, change = 3), BtcUsedIndexes.read(session)["wallet-1_MAINNET"])
    }

    @Test
    fun aRecordThatFailsAuthenticationReadsAsNoIndexAndTheVaultStillOpens() {
        BtcUsedIndexes(session).raise("wallet-1_MAINNET", BtcUsed(receive = 20))
        // Every file of the record folder is damaged, so the one record of the vault fails its tag.
        VaultLayout(tmp.root).vaultRecords.listFiles().orEmpty().forEach { file ->
            file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        }

        assertEquals(emptyMap<String, BtcUsed>(), BtcUsedIndexes.read(session))
        // Building the instance is what opens the vault, and it must not throw.
        BtcUsedIndexes(session)
    }

    @Test
    fun aMissingRecordReadsAsNoIndexForAnyAccount() {
        assertEquals(emptyMap<String, BtcUsed>(), BtcUsedIndexes.read(session))
    }

    @Test
    fun aRecordThatDoesNotParseReadsAsNoIndexForAnyAccount() {
        session.putVaultRecord(BtcUsedIndexes.RECORD, "not a record".encodeToByteArray())

        assertEquals(emptyMap<String, BtcUsed>(), BtcUsedIndexes.read(session))
    }

    @Test
    fun aRaisedIndexIsStoredAndHeldWhenTheVaultOpensAgain() {
        BtcUsedIndexes(session).raise("wallet-1_MAINNET", BtcUsed(receive = 20, change = 3))

        assertEquals(mapOf("wallet-1_MAINNET" to BtcUsed(receive = 20, change = 3)), BtcUsedIndexes.read(session))

        // A reopened vault holds the stored index, so a scan that reads less keeps it.
        BtcUsedIndexes(session).raise("wallet-1_MAINNET", BtcUsed(receive = 5))

        assertEquals(BtcUsed(receive = 20, change = 3), BtcUsedIndexes.read(session)["wallet-1_MAINNET"])
    }

    @Test
    fun aRaiseNeverLowersAChainAndRaisesTheOther() {
        val used = BtcUsedIndexes(session)
        used.raise("wallet-1_MAINNET", BtcUsed(receive = 20))
        used.raise("wallet-1_MAINNET", BtcUsed(receive = 5, change = 9))

        assertEquals(BtcUsed(receive = 20, change = 9), BtcUsedIndexes.read(session)["wallet-1_MAINNET"])
    }

    @Test
    fun dropWalletRemovesOnlyTheAccountsOfThatWallet() {
        val used = BtcUsedIndexes(session)
        used.raise("wallet-1_MAINNET", BtcUsed(receive = 20))
        used.raise("wallet-2_MAINNET", BtcUsed(change = 4))

        BtcUsedIndexes.dropWallet(session, "wallet-1")

        assertEquals(mapOf("wallet-2_MAINNET" to BtcUsed(change = 4)), BtcUsedIndexes.read(session))
    }
}
