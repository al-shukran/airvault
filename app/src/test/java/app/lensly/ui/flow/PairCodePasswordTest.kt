package app.lensly.ui.flow

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import app.lensly.app.AppNotInstalled
import app.lensly.app.NoAppsInstalled
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletRecords
import app.lensly.app.WalletStore
import app.lensly.app.installAll
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.AccountXpub
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val APP_PASSWORD = "sesame"
private const val PASSWORD_PROMPT = "Application Password"
private const val LUMIO_OPTION = "LUMIO (AIRVAULT COMPANION)"
private const val RABBY_OPTION = "RABBY (AIRGAP VAULT)"
private const val METAMASK_OPTION = "METAMASK (QR-BASED)"
private const val QR_CODE = "QR code"

/**
 * Every pairing code is built only once the App Password is right. A wrong password builds nothing, an unavailable vault leaves for
 * its notice, and the code locks again when the app leaves the foreground, as Show Secret does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class PairCodePasswordTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    /** The wallets whose AirVault code was built, one entry for each build. */
    private val built = mutableListOf<WalletMeta>()
    private val wallet = mnemonic()

    @Test
    fun noCodeIsBuiltBeforeTheAppPasswordIsRight() {
        showCode(check = { password -> if (String(password) == APP_PASSWORD) PasswordCheck.Accepted else PasswordCheck.Rejected })

        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
        assertTrue(built.isEmpty(), "the code is built only after the password")

        type("wrong")
        pressDone()
        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
        assertTrue(built.isEmpty(), "a wrong password builds no code")

        type(APP_PASSWORD)
        pressDone()
        assertEquals(listOf(wallet), built)
        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertDoesNotExist()
        compose.onNodeWithText("Done", ignoreCase = true).assertExists()
    }

    @Test
    fun anUnavailableVaultLeavesForTheNoticeWithNoCode() {
        var unavailable = 0
        showCode(check = { PasswordCheck.Unavailable }, onUnavailable = { unavailable++ })

        type(APP_PASSWORD)
        pressDone()

        assertEquals(1, unavailable)
        assertTrue(built.isEmpty())
    }

    @Test
    fun theCodeLocksAgainWhenTheAppLeavesTheForeground() {
        showCode(check = { PasswordCheck.Accepted })
        type(APP_PASSWORD)
        pressDone()
        assertEquals(1, built.size)

        stopApp()
        startApp()

        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
        assertEquals(1, built.size, "a locked code builds nothing new")
    }

    @Test
    fun aCheckThatEndsAfterTheAppLeftTheForegroundDoesNotUnlockTheCode() {
        val answer = CompletableDeferred<PasswordCheck>()
        showCode(check = { answer.await() })
        type(APP_PASSWORD)
        pressDone()

        stopApp()
        answer.complete(PasswordCheck.Accepted)
        compose.waitForIdle()
        startApp()

        assertTrue(built.isEmpty(), "a check that ends after the app stopped does not unlock the code")
        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
    }

    @Test
    fun theRabbyCodeIsNotComposedBeforeTheAppPasswordIsRight() = assertCodeIsBehindThePassword(RABBY_OPTION)

    @Test
    fun theMetaMaskCodeIsNotComposedBeforeTheAppPasswordIsRight() = assertCodeIsBehindThePassword(METAMASK_OPTION)

    @Test
    fun aWalletWithOnlyBitcoinPairsWithLumio() {
        val bitcoinOnly = mnemonic().copy(accountCount = 0, accountKeys = emptyList())
        showCode(paired = bitcoinOnly, check = { PasswordCheck.Accepted })
        type(APP_PASSWORD)
        pressDone()

        waitForQrCode()
        assertEquals(listOf(bitcoinOnly), built)
    }

    /**
     * Lumio refuses a pairing with no account, so without any installed App no AirVault code is built. The code step says so and opens the
     * wallet's Apps, and no Done is left to press.
     */
    @Test
    fun aLumioCodeWithNoInstalledAppShowsItsNoticeAndOpensTheApps() {
        val opened = mutableListOf<String>()
        showCode(
            LUMIO_OPTION,
            check = { PasswordCheck.Accepted },
            lumioParts = { throw NoAppsInstalled() },
            onOpenApps = { opened += it },
        )
        type(APP_PASSWORD)
        pressDone()

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("No App Is Installed", ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
        compose.onNodeWithText("Done", ignoreCase = true).assertDoesNotExist()

        compose.onNodeWithText("Open Apps").performClick()

        assertEquals(listOf(wallet.id), opened)
    }

    /**
     * Without its Ethereum App, a Rabby code is not built: the code step says so and opens the wallet's Apps, and no Done is left to press.
     */
    @Test
    fun aRabbyCodeWithoutTheEthereumAppShowsItsNoticeAndOpensTheApps() {
        val opened = mutableListOf<String>()
        showCode(
            RABBY_OPTION,
            check = { PasswordCheck.Accepted },
            ethereumParts = { throw AppNotInstalled(WalletApp.ETHEREUM) },
            onOpenApps = { opened += it },
        )
        type(APP_PASSWORD)
        pressDone()

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Ethereum Is Not Installed", ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
        compose.onNodeWithText("Done", ignoreCase = true).assertDoesNotExist()

        compose.onNodeWithText("Open Apps").performClick()

        assertEquals(listOf(wallet.id), opened)
    }

    /** The AirVault code derives the seed. A wallet whose stored secret cannot be read has no code: the wizard leaves for the notice (#2996). */
    @Test
    fun aLumioCodeOfAWalletWhoseSecretCannotBeReadLeavesForTheUnavailableNotice() = withUnreadableSecret { store, id ->
        var unavailable = 0
        showCode(check = { PasswordCheck.Accepted }, onUnavailable = { unavailable++ }, lumioParts = { store.pairingParts(id, brotli = null) })
        type(APP_PASSWORD)
        pressDone()

        compose.waitUntil(timeoutMillis = 5_000) { unavailable == 1 }
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
    }

    /** A Rabby code first completes the last page of accounts, which derives the seed. A secret that cannot be read leaves for the notice. */
    @Test
    fun aRabbyCodeOfAWalletWhoseSecretCannotBeReadLeavesForTheUnavailableNotice() = withUnreadableSecret { store, id ->
        var unavailable = 0
        showCode(
            RABBY_OPTION,
            check = { PasswordCheck.Accepted },
            onUnavailable = { unavailable++ },
            ethereumParts = { store.ethereumPairingParts(id, "MAIN") },
        )
        type(APP_PASSWORD)
        pressDone()

        compose.waitUntil(timeoutMillis = 5_000) { unavailable == 1 }
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
        assertEquals(1, store.meta(id)?.accountCount, "no account is added")
    }

    @Test
    fun theRabbyCodeLocksAgainWhenTheAppLeavesTheForeground() {
        showCode(RABBY_OPTION, check = { PasswordCheck.Accepted })
        type(APP_PASSWORD)
        pressDone()
        waitForQrCode()

        stopApp()
        startApp()

        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
    }

    /**
     * The code of [option] has no QR node until the App Password is right: none is composed for a wrong password, and the code appears
     * once the right one is typed.
     */
    private fun assertCodeIsBehindThePassword(option: String) {
        showCode(option, check = { password -> if (String(password) == APP_PASSWORD) PasswordCheck.Accepted else PasswordCheck.Rejected })
        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
        assertTrue(built.isEmpty(), "the code is built only after the password")

        type("wrong")
        pressDone()
        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertExists()
        compose.onNodeWithContentDescription(QR_CODE, substring = true).assertDoesNotExist()
        assertTrue(built.isEmpty(), "a wrong password builds no code")

        type(APP_PASSWORD)
        pressDone()
        waitForQrCode()
        assertEquals(listOf(wallet), built)
        compose.onNodeWithText(PASSWORD_PROMPT, substring = true).assertDoesNotExist()
    }

    /** The frames of a Rabby or MetaMask code are built off the main thread, so the test waits for their QR to appear. */
    private fun waitForQrCode() = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodesWithContentDescription(QR_CODE, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Opens PAIR WALLET for [paired] on the [option] code, and stops at the App Password step. */
    private fun showCode(
        option: String = LUMIO_OPTION,
        paired: WalletMeta = wallet,
        check: suspend (CharArray) -> PasswordCheck,
        onUnavailable: () -> Unit = {},
        lumioParts: suspend (WalletMeta) -> List<String> = { meta ->
            built += meta
            listOf("ur:x-airvault-pairing/1-1/aa")
        },
        ethereumParts: suspend (WalletMeta) -> List<String> = { meta ->
            built += meta
            listOf("ur:crypto-multi-accounts/1-1/aa")
        },
        onOpenApps: (String) -> Unit = {},
    ) {
        compose.setContent {
            LumenTheme {
                PairWizard(
                    wallets = listOf(paired),
                    profiles = emptyMap(),
                    preselected = paired,
                    onDone = {},
                    onLeave = {},
                    lumioParts = lumioParts,
                    ethereumParts = ethereumParts,
                    checkPassword = check,
                    onUnavailable = onUnavailable,
                    onOpenApps = onOpenApps,
                )
            }
        }
        compose.onNodeWithText(option).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show Code", ignoreCase = true).performClick()
        compose.waitForIdle()
    }

    /** Taps each character of [text] on the in-app keyboard. */
    private fun type(text: String) {
        text.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
    }

    private fun pressDone() {
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitForIdle()
    }

    /** Moves the activity to the background, as a stop does when the owner leaves the app. */
    private fun stopApp() = moveActivity(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)

    /** Brings the activity back to the foreground. The Compose test owner finds no hierarchy while the activity is stopped. */
    private fun startApp() = moveActivity(Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME)

    private fun moveActivity(vararg events: Lifecycle.Event) {
        compose.runOnIdle {
            val lifecycle = compose.activity.lifecycle as LifecycleRegistry
            events.forEach { lifecycle.handleLifecycleEvent(it) }
        }
        compose.waitForIdle()
    }

    /**
     * Runs [block] on a vault holding one wallet with every App installed, whose stored secret was then overwritten with one whose passphrase
     * holds a raw 00 byte, a form writeUTF never writes.
     */
    private fun withUnreadableSecret(block: (WalletStore, String) -> Unit) {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        try {
            val store = WalletStore(session)
            val words = List(23) { "abandon" } + "art"
            val id = store.create(name = "MAIN", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
            store.installAll(id)
            val head = WalletRecords.encodeSecret(words, null).dropLast(1) // the last byte is the "no passphrase" flag
            val passphrase = listOf(0x61.toByte(), 0x00.toByte())
            session.putRecord(id, WalletRecords.SECRET, (head + 1.toByte() + 0.toByte() + passphrase.size.toByte() + passphrase).toByteArray())
            block(store, id)
        } finally {
            session.close()
        }
    }

    private fun mnemonic() = WalletMeta(
        id = "w1",
        name = "Seed wallet",
        createdAtMs = 0L,
        deviceGenerated = true,
        accountCount = 1,
        masterFingerprintHex = "1a2b3c4d",
        accountKeys = listOf(AccountXpub(publicKey = ByteArray(33), chainCode = ByteArray(32), parentFingerprint = 0)),
        kind = WalletKind.MNEMONIC,
        autoNameBase = "Seed wallet",
    )
}
