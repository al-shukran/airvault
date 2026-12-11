package app.lumio.data.config

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.VaultSessionClosed
import app.lumio.withEmptyRecord
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The transaction settings: their defaults, what the vault keeps of them, and what it reads back when a value does not fit. */
class TransactionSettingsStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()

    private val key = ByteArray(32) { (it * 5 + 11).toByte() }

    // A session zeroes the key it is given when it closes, so each session gets its own copy. The vault starts with a record that holds no value.
    private fun open(): VaultSession = VaultSession(VaultLayout(tmp.root), keys, key.copyOf()).withEmptyRecord(key, TransactionSettingsStore.RECORD)

    @Test
    fun theDefaultsAreWhatTheOwnerSeesBeforeAnyChange() {
        val session = open()

        assertEquals(TransactionSettings(hideSpam = true, lastChanceSeconds = 60), TransactionSettingsStore.read(session))
        session.close()
    }

    @Test
    fun aSavedChangeIsReadBackAfterTheVaultReopens() {
        val session = open()
        TransactionSettingsStore.write(session, TransactionSettings(hideSpam = false, lastChanceSeconds = 120))
        session.close()

        val reopened = open()
        assertEquals(TransactionSettings(hideSpam = false, lastChanceSeconds = 120), TransactionSettingsStore.read(reopened))
        reopened.close()
    }

    @Test
    fun aPauseOutsideTheChoicesReadsAsTheDefaultPause() {
        val session = open()
        session.putVaultRecord(TransactionSettingsStore.RECORD, """{"hideSpam":false,"lastChanceSeconds":99}""".encodeToByteArray())

        assertEquals(TransactionSettings(hideSpam = false, lastChanceSeconds = 60), TransactionSettingsStore.read(session))
        session.close()
    }

    @Test
    fun theSettingsOfARecordThatCannotBeReadAreTheLongestPauseWithSpamHidden() {
        assertEquals(TransactionSettings(hideSpam = true, lastChanceSeconds = 300), TransactionSettings.UNREADABLE)
    }

    // #3566: a deleted record read as the defaults, so a pause saved as 0 (Send Now only) or above 60 s became a 60 s automatic send.
    @Test
    fun aDeletedRecordReadsAsTheLongestPauseWhateverWasSaved() {
        for (saved in TransactionSettings.LAST_CHANCE_CHOICES) {
            for (hideSpam in listOf(true, false)) {
                val session = open()
                TransactionSettingsStore.write(session, TransactionSettings(hideSpam = hideSpam, lastChanceSeconds = saved))
                assertTrue(session.vaultRecordFileForTesting(TransactionSettingsStore.RECORD).delete())

                assertEquals(TransactionSettings.UNREADABLE, TransactionSettingsStore.read(session), "saved $saved s, hideSpam $hideSpam")
                session.close()
            }
        }
    }

    @Test
    fun aRecordThatFailsAuthenticationReadsAsTheLongestPause() {
        val session = open()
        TransactionSettingsStore.write(session, TransactionSettings(hideSpam = false, lastChanceSeconds = 0))
        val file = session.vaultRecordFileForTesting(TransactionSettingsStore.RECORD)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })

        assertEquals(TransactionSettings.UNREADABLE, TransactionSettingsStore.read(session))
        session.close()
    }

    // A record that fails authentication can never be read again, so a write replaces it. Refusing it left the 300 s pause that the read shows
    // impossible to change, behind a save that always failed with the fallback "Try again" notice.
    @Test
    fun aWriteOverARecordThatFailsAuthenticationIsReadBack() {
        val session = open()
        TransactionSettingsStore.write(session, TransactionSettings(hideSpam = true, lastChanceSeconds = 30))
        val file = session.vaultRecordFileForTesting(TransactionSettingsStore.RECORD)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })

        TransactionSettingsStore.write(session, TransactionSettings(hideSpam = false, lastChanceSeconds = 0))

        assertEquals(TransactionSettings(hideSpam = false, lastChanceSeconds = 0), TransactionSettingsStore.read(session))
        session.close()
    }

    @Test
    fun aRecordThatDoesNotParseIsKeptAndTheWriteRefused() {
        val session = open()
        val damaged = """{"hideSpam":"maybe","lastChanceSeconds":5}"""
        session.putVaultRecord(TransactionSettingsStore.RECORD, damaged.encodeToByteArray())

        assertEquals(TransactionSettings.UNREADABLE, TransactionSettingsStore.read(session))
        val refusal = assertFailsWith<UnreadableRecordException> { TransactionSettingsStore.write(session, TransactionSettings(hideSpam = false)) }

        assertEquals("Your saved transaction settings could not be read, so nothing was changed.", refusal.message)
        assertEquals(damaged, session.getVaultRecord(TransactionSettingsStore.RECORD)!!.decodeToString())
        session.close()
    }

    @Test
    fun aWriteWithNoRecordSucceeds() {
        val session = open()

        TransactionSettingsStore.write(session, TransactionSettings(hideSpam = false))

        assertEquals(TransactionSettings(hideSpam = false), TransactionSettingsStore.read(session))
        session.close()
    }

    @Test
    fun aWriteAfterTheRecordWasDeletedIsReadBack() {
        val session = open()
        TransactionSettingsStore.write(session, TransactionSettings(lastChanceSeconds = 30))
        assertTrue(session.vaultRecordFileForTesting(TransactionSettingsStore.RECORD).delete())

        TransactionSettingsStore.write(session, TransactionSettings(hideSpam = false, lastChanceSeconds = 0))

        assertEquals(TransactionSettings(hideSpam = false, lastChanceSeconds = 0), TransactionSettingsStore.read(session))
        session.close()
    }

    @Test
    fun aClosedSessionStillThrows() {
        val session = open()
        session.close()

        assertFailsWith<VaultSessionClosed> { TransactionSettingsStore.read(session) }
    }
}
