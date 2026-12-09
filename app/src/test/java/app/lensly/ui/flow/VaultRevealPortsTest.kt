package app.lensly.ui.flow

import app.lensly.app.VaultGate
import app.lensly.app.WalletRecords
import app.lensly.app.WalletStore
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Mnemonic
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The app's secret read for Show Secret, on real storage. The words of a Mnemonic wallet come back in a [Mnemonic] that the
 * secret owns, and clearing the secret zeroes them.
 */
class VaultRevealPortsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"

    @Test
    fun aMnemonicWalletsWordsAreReadAsASecretThatWipesThem() = runBlocking {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 9).toByte() })
        val walletId = WalletStore(session).create(
            name = "Seed",
            deviceGenerated = false,
            words = words,
            passphrase = null,
            nowMs = 1L,
        )
        val vault = Vault(
            VaultLayout(File(tmp.root, "vault")),
            MemoryKeystore(),
            FakeClock(),
            KdfParams(memoryKiB = 8 * 1024, iterations = 1),
        )
        val gate = testVaultGate(vault).also { it.adopt(session, it.unlockEpoch()) }

        val secret = assertIs<SecretLoad.Loaded>(VaultRevealPorts(gate, walletId).loadSecret()).secret
        assertEquals(Mnemonic.WORD_COUNT, secret.pageCount(RevealPart.WORDS))
        assertEquals("art", secret.page(RevealPart.WORDS, Mnemonic.WORD_COUNT - 1))

        secret.wipe()
        assertEquals(0, secret.pageCount(RevealPart.WORDS))
    }

    /** A sealed secret file that does not open is a wallet that could not be read, not a vault that cannot open (#2996). */
    @Test
    fun aSecretFileThatDoesNotOpenIsAnUnreadableWallet(): Unit = runBlocking {
        val (gate, walletId) = walletInGate()
        val file = VaultLayout(tmp.root).walletRecordFile(walletId, WalletRecords.SECRET)
        val sealed = file.readBytes()
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
        file.writeBytes(sealed)

        assertIs<SecretLoad.Unreadable>(VaultRevealPorts(gate, walletId).loadSecret())
    }

    /** A raw 00 byte in the passphrase is a form writeUTF never writes, so the secret does not decode. */
    @Test
    fun aSecretThatDoesNotDecodeIsAnUnreadableWallet(): Unit = runBlocking {
        val (gate, walletId) = walletInGate()
        val head = WalletRecords.encodeSecret(words, null).dropLast(1) // the last byte is the "no passphrase" flag
        val passphrase = listOf(0x61.toByte(), 0x00.toByte())
        gate.openSession()!!.putRecord(walletId, WalletRecords.SECRET, (head + 1.toByte() + 0.toByte() + passphrase.size.toByte() + passphrase).toByteArray())

        assertIs<SecretLoad.Unreadable>(VaultRevealPorts(gate, walletId).loadSecret())
    }

    /** Twelve words decode, but they are not a Mnemonic. */
    @Test
    fun wordsThatAreNotAMnemonicAreAnUnreadableWallet(): Unit = runBlocking {
        val (gate, walletId) = walletInGate()
        gate.openSession()!!.putRecord(walletId, WalletRecords.SECRET, WalletRecords.encodeSecret(words.take(12), null))

        assertIs<SecretLoad.Unreadable>(VaultRevealPorts(gate, walletId).loadSecret())
    }

    /** A gate holding an open session with one Mnemonic wallet, and that wallet's id. */
    private fun walletInGate(): Pair<VaultGate, String> {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 9).toByte() })
        val walletId = WalletStore(session).create(name = "Seed", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        return testVaultGate(vault).also { it.adopt(session, it.unlockEpoch()) } to walletId
    }
}
