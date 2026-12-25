package app.lensly.core.vault

import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * One password step asks for at most one device authentication, wherever in the step the last one ends: at an unlock, a password check, a
 * password change and a Duress Password set. [TimedHardwareKeys] ends it between two uses of the hardware key.
 */
@RunWith(RobolectricTestRunner::class)
class VaultOneDeviceCheckTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var rigs = 0

    /** The keys count each cipher operation once, which the other tests rest on. */
    @Test
    fun theTimedKeyCountsEachOperationOnce() {
        val memory = MemoryKeystore().also { it.createHardwareKey() }
        val keys = TimedHardwareKeys(memory)
        val sealed = Aead.sealWithKeystore(keys.hardwareKey(), AAD, ByteArray(33))
        assertEquals(1, keys.operations)
        Aead.openWithKeystore(keys.hardwareKey(), AAD, sealed)
        assertEquals(2, keys.operations)
        keys.operationsLeft = 0
        assertFailsWith<android.security.keystore.UserNotAuthenticatedException> { Aead.openWithKeystore(keys.hardwareKey(), AAD, sealed) }
        assertEquals(2, keys.operations)
    }

    @Test
    fun everyPasswordUsesTheHardwareKeyAsOften() {
        for (check in CHECKS) {
            for (password in PASSWORDS) {
                val rig = Rig()
                val before = rig.keys.operations
                rig.outcomeOf(check, password)
                assertEquals(STEP_USES, rig.keys.operations - before, "${check.name}, $password")
            }
        }
    }

    @Test
    fun anAuthenticationThatEndsInsideTheStepIsAskedForOnceForEveryPassword() {
        for (check in CHECKS) {
            for (left in 0..STEP_USES) {
                for (password in PASSWORDS) {
                    val label = "${check.name}, $password, $left uses left"
                    val rig = Rig()
                    rig.keys.operationsLeft = left

                    val outcome = rig.outcomeOf(check, password)

                    assertEquals(if (left < STEP_USES) 1 else 0, rig.asked, label)
                    assertEquals(if (check.opens(password)) OPENED else UnlockResult.Rejected, outcome, label)
                }
            }
        }
    }

    /** A step that outlives the authentication it just got ends as a declined one, with no second prompt. */
    @Test
    fun aNewAuthenticationThatEndsInsideTheStepIsNotAskedForAgain() {
        for (granted in 0 until STEP_USES) {
            for (password in PASSWORDS) {
                val label = "$password, $granted uses granted"
                val rig = Rig()
                rig.keys.operationsLeft = 0
                rig.granted = granted

                val outcome = rig.outcomeOf(CHECKS.first(), password)

                assertEquals(1, rig.asked, label)
                assertEquals(DECLINED, outcome, label)
                assertEquals(1, rig.vault.failureCountForTesting(), label)
            }
        }
    }

    @Test
    fun aPromptDeclinedInsideTheStepLeavesTheTryCountedForEveryPassword() {
        for (left in 0 until STEP_USES) {
            for (password in PASSWORDS) {
                val label = "$password, $left uses left"
                val rig = Rig()
                val before = rig.keyFile()
                rig.keys.operationsLeft = left
                rig.answer = false

                assertEquals(DECLINED, rig.outcomeOf(CHECKS.first(), password), label)

                assertEquals(1, rig.asked, label)
                assertEquals(1, rig.vault.failureCountForTesting(), label)
                assertContentEquals(before, rig.keyFile(), label)
            }
        }
    }

    @Test
    fun aPromptDeclinedInsideTheStepOfTheLastTryErasesForEveryPassword() {
        for (check in CHECKS) {
            for (left in 0 until STEP_USES) {
                for (password in PASSWORDS) {
                    val label = "${check.name}, $password, $left uses left"
                    val rig = Rig().also { it.useAllTriesButOne() }
                    rig.keys.operationsLeft = left
                    rig.answer = false

                    assertEquals(UnlockResult.Erased, rig.outcomeOf(check, password), label)

                    assertEquals(1, rig.asked, label)
                    assertFalse(rig.vault.exists(), label)
                }
            }
        }
    }

    @Test
    fun aPasswordChangeWhoseAuthenticationEndsBetweenTwoUsesAsksOnceAndChangesThePassword() {
        val rig = Rig()
        val session = rig.open(APP)
        rig.keys.operationsLeft = 1

        assertEquals(CreateResult.Created, runBlocking { rig.vault.rekey(session, NEW.toCharArray()) })

        assertEquals(1, rig.asked)
        session.close()
        rig.open(NEW).close()
        assertEquals(1, rig.open(DURESS).also { it.close() }.side, "the Duress Password still opens its decoy")
    }

    @Test
    fun aPromptDeclinedBetweenTwoUsesOfAPasswordChangeChangesNothing() {
        val rig = Rig()
        val session = rig.open(APP)
        val before = rig.keyFile()
        rig.keys.operationsLeft = 1
        rig.answer = false

        assertFailsWith<VaultAuthRequiredException> { runBlocking { rig.vault.rekey(session, NEW.toCharArray()) } }

        assertEquals(1, rig.asked)
        assertContentEquals(before, rig.keyFile())
        session.close()
    }

    @Test
    fun aDuressSetWhoseAuthenticationEndsBetweenTwoUsesAsksOnceAndSetsThePassword() {
        val rig = Rig()
        val session = rig.open(APP)
        rig.keys.operationsLeft = 1

        assertEquals(DuressResult.Enabled, runBlocking { rig.vault.setDuress(session, NEW.toCharArray()) { it.createWallet() } })

        assertEquals(1, rig.asked)
        session.close()
        assertEquals(1, rig.open(NEW).also { it.close() }.side)
    }

    @Test
    fun aPromptDeclinedBetweenTwoUsesOfADuressSetKeepsTheEarlierOne() {
        val rig = Rig()
        val session = rig.open(APP)
        val before = rig.keyFile()
        rig.keys.operationsLeft = 1
        rig.answer = false

        assertEquals(DuressResult.Declined, runBlocking { rig.vault.setDuress(session, NEW.toCharArray()) { it.createWallet() } })

        assertEquals(1, rig.asked)
        assertContentEquals(before, rig.keyFile())
        session.close()
    }

    /** An app notes in the hook that its data is unchecked. The prompt of the step has been answered by then, and nothing has been written. */
    @Test
    fun theHookBeforeAnOpenRunsOnceAndOnlyAfterThePromptOfTheStep() {
        for (left in 0 until STEP_USES) {
            for (password in listOf(DURESS, APP)) {
                for (answer in listOf(true, false)) {
                    val label = "$password, $left uses left, answer $answer"
                    val rig = Rig()
                    val before = rig.keyFile()
                    val askedAtTheHook = mutableListOf<Int>()
                    rig.beforeOpen = {
                        askedAtTheHook += rig.asked
                        assertContentEquals(before, rig.keyFile(), label)
                    }
                    rig.keys.operationsLeft = left
                    rig.answer = answer

                    assertEquals(if (answer) OPENED else DECLINED, rig.outcomeOf(CHECKS.first(), password), label)

                    assertEquals(if (answer) listOf(1) else emptyList(), askedAtTheHook, label)
                    assertEquals(1, rig.asked, label)
                }
            }
        }
    }

    /** The prompt holds the vault's lock, which the cleanup waits for. The open session answers meanwhile, and the cleanup ends after it. */
    @Test
    fun aPromptWhileACleanupRunsIsAskedForOnceAndHoldsUpNoReadOfTheOpenSession() {
        for (check in CHECKS) {
            for (answer in listOf(true, false)) {
                // An unlock that opens the vault takes the cleanup over for its own session, which this test closes at once.
                if (check.name == "unlock" && answer) continue
                val label = "${check.name}, answer $answer"
                val rig = Rig()
                val inAStep = CountDownLatch(1)
                val goOn = CountDownLatch(1)
                rig.onFolderKeyDelete = {
                    inAStep.countDown()
                    goOn.await()
                }
                val session = rig.open(DURESS)
                inAStep.await()
                rig.keys.operationsLeft = 1
                rig.answer = answer
                var read = -1
                rig.onAsk = { read = CompletableFuture.supplyAsync { session.listWallets().size }.get(HANG_MINUTES, TimeUnit.MINUTES) }

                val outcome = CompletableFuture.supplyAsync { rig.outcomeOf(check, DURESS) }
                // The check joins the queue for the vault's lock. One that joins later meets a later step, and nothing fails.
                Thread.sleep(QUEUE_MS)
                goOn.countDown()

                assertEquals(if (answer) OPENED else DECLINED, outcome.get(HANG_MINUTES, TimeUnit.MINUTES), label)
                assertEquals(1, rig.asked, label)
                assertEquals(1, read, label)
                runBlocking { rig.vault.awaitCleanup() }
                assertFalse(rig.promotionPending(), label)
                assertEquals(1, session.listWallets().size, label)
                session.close()
            }
        }
    }

    @Test
    fun aPromptDeclinedOnTheLastTryBetweenTwoStepsOfACleanupLeavesNothing() {
        for (password in listOf(DURESS, WRONG)) {
            val rig = Rig()
            rig.vault.skipCleanupForTesting = true
            val session = rig.open(DURESS)
            var steps = 0
            var outcome: Any? = null

            assertFails(password) {
                runBlocking {
                    rig.vault.finishPromotion(session) { step ->
                        if (++steps == 3) {
                            rig.useAllTriesButOne(DURESS)
                            rig.keys.operationsLeft = 1
                            rig.answer = false
                            outcome = rig.outcomeOf(CHECKS.first(), password)
                        }
                        session.cleanupStep(step)
                    }
                }
            }

            assertEquals(UnlockResult.Erased, outcome, password)
            assertEquals(1, rig.asked, password)
            assertFalse(rig.root.exists(), "a file was written after the erase")
            assertEquals(emptyList(), rig.memory.folderKeyIds(), "a key was made after the erase")
            session.close()
        }
    }

    /** The change finishes the promotion first, with no hardware key, so its one prompt comes after the cleanup. */
    @Test
    fun aPasswordChangeThatFinishesAPromotionAsksOnceAfterTheCleanup() {
        for (answer in listOf(true, false)) {
            val rig = Rig()
            rig.vault.skipCleanupForTesting = true
            val session = rig.open(DURESS)
            assertTrue(rig.promotionPending())
            val before = rig.keyFile()
            rig.keys.operationsLeft = 1
            rig.answer = answer
            rig.onAsk = { assertFalse(rig.promotionPending(), "the prompt came before the cleanup had ended") }

            val change = runCatching { runBlocking { rig.vault.rekey(session, NEW.toCharArray()) } }

            assertEquals(1, rig.asked)
            assertFalse(rig.promotionPending())
            if (answer) {
                assertEquals(CreateResult.Created, change.getOrThrow())
            } else {
                assertIs<VaultAuthRequiredException>(change.exceptionOrNull())
                assertContentEquals(before, rig.keyFile())
            }
            assertEquals(1, session.listWallets().size)
            session.close()
            rig.answer = true
            rig.open(if (answer) NEW else DURESS).close()
        }
    }

    /** A vault with a Duress Password whose prompt gives [answer], and an authentication that covers [granted] uses. */
    private inner class Rig {
        private val clock = FakeClock()
        private val layout = VaultLayout(File(tmp.root, "v${rigs++}"))
        val memory = MemoryKeystore()
        val root: File get() = layout.root

        /** Runs before each deletion of a wallet folder's key, which the release of an old folder starts with. */
        @Volatile
        var onFolderKeyDelete: () -> Unit = {}
        val keys = TimedHardwareKeys(object : VaultKeys by memory {
            override fun deleteFolderKey(keyId: String) {
                onFolderKeyDelete()
                memory.deleteFolderKey(keyId)
            }
        })
        var beforeOpen: () -> Unit = {}
        var onAsk: () -> Unit = {}
        var asked = 0
        var answer = true
        var granted: Int? = null
        val vault = Vault(layout, keys, clock, KDF, authorize = {
            asked++
            onAsk()
            if (answer) keys.operationsLeft = granted
            answer
        }, beforeOpen = {
            beforeOpen()
            0
        })

        init {
            assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
            val session = open(APP)
            assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(session, DURESS.toCharArray()) { it.createWallet() } })
            session.close()
        }

        fun open(password: String): VaultSession =
            assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(password.toCharArray()) }).session

        /** What [check] of [password] gives: [OPENED] with the session closed, the other results as they are, or [DECLINED]. */
        fun outcomeOf(check: Check, password: String): Any = try {
            when (val result = runBlocking { check.call(vault, password.toCharArray()) }) {
                is UnlockResult.Unlocked -> OPENED.also { result.session.close() }
                else -> result
            }
        } catch (e: VaultAuthRequiredException) {
            DECLINED
        }

        fun keyFile(): ByteArray = layout.vaultKey.readBytes()

        fun promotionPending(): Boolean = promotionMarkedIn(layout, memory)

        fun useAllTriesButOne(password: String = APP) {
            assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(password.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER) })
            repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
                assertEquals(UnlockResult.Rejected, runBlocking { vault.verify(WRONG.toCharArray()) })
                clock.advance(FailureDelay.MAX_CAP_MS + 1)
            }
            assertTrue(vault.exists())
        }
    }

    /** A password check, and the passwords that it opens. */
    private class Check(val name: String, private val opened: Set<String>, val call: suspend (Vault, CharArray) -> UnlockResult) {
        fun opens(password: String): Boolean = password in opened
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "TEST_ONLY_m4Kp!9Sd#Lf2Hj6Gt1Yx"
        const val NEW = "TEST_ONLY_Hj3!kP9wQz#Lm6Tn2Ysd"
        const val WRONG = "TEST_ONLY_Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val STEP_USES = 3
        const val HANG_MINUTES = 2L
        const val QUEUE_MS = 200L
        const val OPENED = "opened"
        const val DECLINED = "declined"
        val AAD = "test".toByteArray()
        val PASSWORDS = listOf(DURESS, APP, WRONG)
        val CHECKS = listOf(
            Check("unlock", setOf(APP, DURESS)) { vault, password -> vault.unlock(password) },
            Check("verify", setOf(APP)) { vault, password -> vault.verify(password) },
        )
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
