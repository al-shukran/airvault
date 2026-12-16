package app.lensly.app

import app.airvault.chains.bitcoin.signer.BtcFeeThresholds
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.SIGNING_SOURCE_SETTING
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.camera.PhotoStore
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val vaultKey = ByteArray(32) { (it * 5 + 3).toByte() }
    private val words = List(23) { "abandon" } + "art"

    // A session zeroes the key array it is given when it closes, so each session gets its own copy.
    /**
     * What a record that cannot be read reads as: unknown calls refused and Bitcoin signing kept to Lumio's mark (#3542), every proxy refused,
     * the lowest fee limits and the smallest Bulk Cap (#3544); the hide delay and the Bitcoin input check at their defaults.
     */
    private val UNREADABLE_SETTINGS = AppSettings(
        bulkCap = BulkCap.TWENTY,
        proxyPolicy = ProxyPolicy.REFUSE_ALL_PROXIES,
        bitcoinFeeThresholds = BtcFeeThresholds(highFeeRateSatPerVb = 1, feeSharePercent = 1),
        unknownCallPolicy = UnknownCallPolicy.REFUSE,
    ).withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY)

    /** Flips the last byte of the sealed settings record, so it fails authentication and cannot be read. */
    private fun damageSettingsRecord(session: VaultSession) {
        val file = session.vaultRecordFileForTesting("settings")
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        file.writeBytes(bytes)
    }

    private fun open(): VaultSession = openVaultSession(VaultLayout(tmp.root), vaultKey, keys)

    /** The settings record the store writes now, with the fields given and the others at their defaults. */
    private fun currentRecord(
        accounts: Int = BulkCap.DEFAULT.accounts,
        policyCode: Int = ProxyPolicy.DEFAULT.code,
        shortestMs: Int = HideDelay.DEFAULT.minMs.toInt(),
        longestMs: Int = HideDelay.DEFAULT.maxMs.toInt(),
        rate: Int = BtcFeeThresholds.DEFAULT.highFeeRateSatPerVb,
        share: Int = BtcFeeThresholds.DEFAULT.feeSharePercent,
        inputCode: Int = InputVerificationPolicy.STRICT.wire,
        sourceCode: Int = SigningSourcePolicy.ANY.wire,
        unknownCallCode: Int = UnknownCallPolicy.DEFAULT.code,
    ): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeByte(7) // The version the store writes; the companion's constant is private.
            out.writeInt(accounts)
            out.writeByte(policyCode)
            out.writeInt(shortestMs)
            out.writeInt(longestMs)
            out.writeByte(inputCode)
            // The app settings: one count, then the Bitcoin signing source under the key the Bitcoin app declares.
            out.writeByte(1)
            out.writeUTF(SIGNING_SOURCE_SETTING)
            out.writeInt(sourceCode)
            out.writeInt(rate)
            out.writeInt(share)
            out.writeByte(unknownCallCode)
        }
        return buffer.toByteArray()
    }

    /** The settings record as the store writes it, with a chosen version and account count. */
    private fun record(version: Int, accounts: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeByte(version)
            out.writeInt(accounts)
        }
        return buffer.toByteArray()
    }

    @Test
    fun aVaultWithNoSavedSettingsReadsTheDefaultBulkCap() {
        val session = open()

        assertEquals(BulkCap.DEFAULT, SettingsStore(session).load().bulkCap)
        session.close()
    }

    @Test
    fun aVaultWithNoSavedSettingsWarnsOnUnknownCalls() {
        val session = open()

        assertEquals(UnknownCallPolicy.WARN, SettingsStore(session).load().unknownCallPolicy)
        session.close()
    }

    @Test
    fun aSavedRefuseIsReadBackAfterTheVaultReopens() {
        val first = open()
        SettingsStore(first).save(AppSettings(bulkCap = BulkCap.TWENTY, unknownCallPolicy = UnknownCallPolicy.REFUSE))
        first.close()

        val reopened = open()
        val loaded = SettingsStore(reopened).load()
        assertEquals(UnknownCallPolicy.REFUSE, loaded.unknownCallPolicy)
        assertEquals(BulkCap.TWENTY, loaded.bulkCap)
        reopened.close()
    }

    @Test
    fun aSavedBulkCapIsReadBackAfterTheVaultReopens() {
        val first = open()
        SettingsStore(first).save(AppSettings(bulkCap = BulkCap.TWENTY))
        first.close()

        val reopened = open()
        assertEquals(BulkCap.TWENTY, SettingsStore(reopened).load().bulkCap)
        reopened.close()
    }

    @Test
    fun theLastSavedBulkCapWins() {
        val session = open()
        val store = SettingsStore(session)
        store.save(AppSettings(BulkCap.TWENTY))
        store.save(AppSettings(BulkCap.HUNDRED))

        assertEquals(BulkCap.HUNDRED, store.load().bulkCap)
        session.close()
    }

    @Test
    fun everyOfferedBulkCapRoundTrips() {
        for (cap in BulkCap.entries) {
            val session = open()
            SettingsStore(session).save(AppSettings(cap))
            assertEquals(cap, SettingsStore(session).load().bulkCap)
            session.close()
        }
    }

    @Test
    fun anUnofferedCapCountReadsAsTheSmallestCapAndKeepsTheRest() {
        // A count the app does not offer, such as 500, cannot be read and reads as the smallest cap offered, never as a larger one (#3544).
        for (accounts in listOf(0, 19, 500, 1_000)) {
            withVault { session ->
                session.putVaultRecord("settings", currentRecord(accounts = accounts, policyCode = ProxyPolicy.WARN_AND_CONFIRM.code))

                val loaded = SettingsStore(session).load()
                assertEquals(BulkCap.TWENTY, loaded.bulkCap, "count $accounts")
                assertEquals(ProxyPolicy.WARN_AND_CONFIRM, loaded.proxyPolicy)
            }
        }
    }

    @Test
    fun aVaultWithNoSavedSettingsReadsEveryDefault() {
        // A record that holds no value is not a damaged one: every setting reads as its default, the less strict ones included.
        assertEquals(AppSettings(), withVault { SettingsStore(it).load() })
    }

    @Test
    fun aDeletedSettingsRecordReadsAsTheStrictestSettings() {
        // A vault starts with a settings record, so a missing file was deleted: it must not read as never saved and relax a saved value.
        withVault { session ->
            SettingsStore(session).save(AppSettings(unknownCallPolicy = UnknownCallPolicy.REFUSE).withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY))
            assertTrue(session.vaultRecordFileForTesting("settings").delete())

            assertEquals(UNREADABLE_SETTINGS, SettingsStore(session).load())
        }
    }

    @Test
    fun aNewVaultReadsTheDefaultsAndItsDeletedSettingsRecordReadsAsTheStrictest() {
        // The vault itself, not a test folder: it starts with a settings record that holds no value.
        val password = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val vault = Vault(VaultLayout(tmp.newFolder("vault")), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(password.toCharArray()))
            val session = (vault.unlock(password.toCharArray()) as UnlockResult.Unlocked).session
            try {
                assertEquals(AppSettings(), SettingsStore(session).load())
                assertTrue(session.vaultRecordFileForTesting("settings").delete())

                assertEquals(UNREADABLE_SETTINGS, SettingsStore(session).load())
            } finally {
                session.close()
            }
        }
    }

    @Test
    fun aSettingsRecordDeletedBeforeADuressPromotionReadsAsTheStrictest() {
        // The claim of the promotion gives the deleted record a file; it must not read as never saved and relax the copied settings (#3561).
        val layout = VaultLayout(tmp.newFolder("vault"), tmp.newFolder("photos"))
        val vault = Vault(layout, keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val saved = AppSettings(unknownCallPolicy = UnknownCallPolicy.REFUSE).withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create("q7Vn!2Lx#Rb9Tm4Wc8Zp".toCharArray()))
            val real = (vault.unlock("q7Vn!2Lx#Rb9Tm4Wc8Zp".toCharArray()) as UnlockResult.Unlocked).session
            lateinit var settingsFile: java.io.File
            val result = vault.setDuress(real, "Hj3\$kP9wQz!Lm6Tn2Ysd".toCharArray(), DecoyVault::populate) { decoy ->
                DecoyVault.fillRecords(decoy, saved)
                settingsFile = decoy.vaultRecordFileForTesting("settings")
            }
            assertEquals(DuressResult.Enabled, result)
            // The setup leaves a run on another thread that rewrites every record file, which would put back a file deleted meanwhile.
            PhotoStore.whileNoSaveRuns {}
            vault.awaitPhotoCopies()
            real.close()
            assertTrue(settingsFile.delete())

            val promoted = (vault.unlock("Hj3\$kP9wQz!Lm6Tn2Ysd".toCharArray()) as UnlockResult.Unlocked).session
            try {
                assertTrue(settingsFile.isFile, "the claim gives the settings record a file")
                assertEquals(UNREADABLE_SETTINGS, SettingsStore(promoted).load())
            } finally {
                promoted.close()
                vault.awaitCleanup()
            }
        }
    }

    @Test
    fun aKillBeforeTheDecoyGetsItsSettingsLeavesARecordThatReadsAsTheStrictest() {
        // A setup whose fillRecords writes nothing leaves the decoy's records as a kill after their reset and before fillRecords does: the
        // promoted vault must not read the defaults in place of the copied settings it never got (#3565).
        val layout = VaultLayout(tmp.newFolder("vault"), tmp.newFolder("photos"))
        val vault = Vault(layout, keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        runBlocking {
            assertEquals(CreateResult.Created, vault.create("q7Vn!2Lx#Rb9Tm4Wc8Zp".toCharArray()))
            val real = (vault.unlock("q7Vn!2Lx#Rb9Tm4Wc8Zp".toCharArray()) as UnlockResult.Unlocked).session
            assertEquals(DuressResult.Enabled, vault.setDuress(real, "Hj3\$kP9wQz!Lm6Tn2Ysd".toCharArray(), DecoyVault::populate) { })
            real.close()

            val promoted = (vault.unlock("Hj3\$kP9wQz!Lm6Tn2Ysd".toCharArray()) as UnlockResult.Unlocked).session
            try {
                assertEquals(UNREADABLE_SETTINGS, SettingsStore(promoted).load())
            } finally {
                promoted.close()
                vault.awaitCleanup()
            }
        }
    }

    @Test
    fun aVaultWithNoSavedSettingsReadsTheDefaultHideDelay() {
        val session = open()
        assertEquals(HideDelay.DEFAULT, SettingsStore(session).load().hideDelay)
        session.close()
    }

    @Test
    fun aSavedHideDelayIsReadBackAfterTheVaultReopens() {
        val first = open()
        SettingsStore(first).save(AppSettings(hideDelay = HideDelay(250, 4_000)))
        first.close()

        val reopened = open()
        assertEquals(HideDelay(250, 4_000), SettingsStore(reopened).load().hideDelay)
        reopened.close()
    }

    @Test
    fun everyHideDelayAtItsEdgesRoundTrips() {
        for (range in listOf(HideDelay(0, 0), HideDelay(0, 5_000), HideDelay(4_999, 5_000), HideDelay(100, 1_000))) {
            val session = open()
            SettingsStore(session).save(AppSettings(hideDelay = range))
            assertEquals(range, SettingsStore(session).load().hideDelay)
            session.close()
        }
    }

    @Test
    fun savingTheHideDelayKeepsTheBulkCapAndProxyPolicy() {
        val session = open()
        SettingsStore(session).save(AppSettings(bulkCap = BulkCap.TWENTY, proxyPolicy = ProxyPolicy.WARN_AND_CONFIRM))
        SettingsStore(session).let { store -> store.load().copy(hideDelay = HideDelay(0, 500)).also(store::save) }

        val loaded = SettingsStore(session).load()
        assertEquals(BulkCap.TWENTY, loaded.bulkCap)
        assertEquals(ProxyPolicy.WARN_AND_CONFIRM, loaded.proxyPolicy)
        assertEquals(HideDelay(0, 500), loaded.hideDelay)
        session.close()
    }

    @Test
    fun aHideDelayOutsideTheAcceptedRangeReadsAsTheDefaultAndKeepsTheRest() {
        for ((shortest, longest) in listOf(900 to 200, -1 to 500, 100 to 5_001)) {
            val session = open()
            session.putVaultRecord(
                "settings",
                currentRecord(accounts = BulkCap.TWENTY.accounts, policyCode = ProxyPolicy.WARN_AND_CONFIRM.code, shortestMs = shortest, longestMs = longest),
            )

            val loaded = SettingsStore(session).load()
            assertEquals(BulkCap.TWENTY, loaded.bulkCap)
            assertEquals(ProxyPolicy.WARN_AND_CONFIRM, loaded.proxyPolicy)
            assertEquals(HideDelay.DEFAULT, loaded.hideDelay, "range $shortest to $longest")
            session.close()
        }
    }

    @Test
    fun aRecordOfAnotherVersionReadsAsTheStrictestSettings() {
        val session = open()
        session.putVaultRecord("settings", record(version = 8, accounts = 1_000))

        assertEquals(UNREADABLE_SETTINGS, SettingsStore(session).load())
        session.close()
    }

    @Test
    fun aSavedProxyPolicyIsReadBackAfterTheVaultReopens() {
        val first = open()
        SettingsStore(first).save(AppSettings(BulkCap.TWENTY, ProxyPolicy.WARN_AND_CONFIRM))
        first.close()

        val reopened = open()
        assertEquals(ProxyPolicy.WARN_AND_CONFIRM, SettingsStore(reopened).load().proxyPolicy)
        assertEquals(BulkCap.TWENTY, SettingsStore(reopened).load().bulkCap)
        reopened.close()
    }

    @Test
    fun everyProxyPolicyRoundTrips() {
        val session = open()
        for (policy in ProxyPolicy.entries) {
            SettingsStore(session).save(AppSettings(proxyPolicy = policy))
            assertEquals(policy, SettingsStore(session).load().proxyPolicy)
        }
        session.close()
    }

    @Test
    fun anUnknownProxyPolicyCodeReadsAsRefuseAllProxiesAndKeepsTheRest() {
        // A code this build does not know cannot be read: it reads as the strictest policy, never as the default (#3544).
        for (code in listOf(0, 4, 9, 255)) {
            withVault { session ->
                session.putVaultRecord("settings", currentRecord(accounts = BulkCap.HUNDRED.accounts, policyCode = code))

                val loaded = SettingsStore(session).load()
                assertEquals(ProxyPolicy.REFUSE_ALL_PROXIES, loaded.proxyPolicy, "code $code")
                assertEquals(BulkCap.HUNDRED, loaded.bulkCap)
            }
        }
    }

    @Test
    fun aTruncatedSettingsRecordReadsAsTheStrictestSettings() {
        val session = open()
        // The current version, then one byte of the account count.
        session.putVaultRecord("settings", byteArrayOf(7, 0))

        assertEquals(UNREADABLE_SETTINGS, SettingsStore(session).load())
        session.close()
    }

    @Test
    fun aDamagedSettingsRecordReadsAsTheSmallestBulkCap() {
        // The record is sealed, so the flipped byte fails authentication. A saved 20 never reads as a larger cap (#3544).
        for (saved in BulkCap.entries) {
            withVault { session ->
                SettingsStore(session).save(AppSettings(bulkCap = saved))
                damageSettingsRecord(session)

                assertEquals(BulkCap.TWENTY, SettingsStore(session).load().bulkCap, "saved $saved")
            }
        }
    }

    @Test
    fun aDamagedSettingsRecordRefusesEveryProxy() {
        // A saved Refuse All Proxies that cannot be read back must not turn into Bind to Implementation (#3544).
        for (saved in ProxyPolicy.entries) {
            withVault { session ->
                SettingsStore(session).save(AppSettings(proxyPolicy = saved))
                damageSettingsRecord(session)

                assertEquals(ProxyPolicy.REFUSE_ALL_PROXIES, SettingsStore(session).load().proxyPolicy, "saved $saved")
            }
        }
    }

    @Test
    fun aDamagedSettingsRecordReadsTheLowestFeeLimits() {
        // Saved limits below the defaults that cannot be read back must not rise to 200 sat/vB and 10 per cent (#3544).
        for (saved in listOf(BtcFeeThresholds(1, 1), BtcFeeThresholds(5, 5), BtcFeeThresholds.DEFAULT, BtcFeeThresholds(10_000, 100))) {
            withVault { session ->
                SettingsStore(session).save(AppSettings(bitcoinFeeThresholds = saved))
                damageSettingsRecord(session)

                assertEquals(BtcFeeThresholds(1, 1), SettingsStore(session).load().bitcoinFeeThresholds, "saved $saved")
            }
        }
    }

    @Test
    fun aDamagedSettingsRecordReadsAsTheStrictestSettings() {
        // A saved Refuse that cannot be read back must not turn into Warn (#3542): every setting reads as its strictest value (#3544).
        for (saved in UnknownCallPolicy.entries) {
            withVault { session ->
                SettingsStore(session).save(AppSettings(bulkCap = BulkCap.TWENTY, unknownCallPolicy = saved))
                val file = session.vaultRecordFileForTesting("settings")
                val bytes = file.readBytes()
                bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
                file.writeBytes(bytes)

                assertEquals(UNREADABLE_SETTINGS, SettingsStore(session).load(), "saved $saved")
            }
        }
    }

    @Test
    fun aDamagedSettingsRecordSignsOnlyBitcoinRequestsWithLumiosMark() {
        // A saved Companion only that cannot be read back must not turn into Any (#3542).
        for (saved in SigningSourcePolicy.entries) {
            withVault { session ->
                SettingsStore(session).save(AppSettings().withBitcoinSigningSource(saved))
                val file = session.vaultRecordFileForTesting("settings")
                val bytes = file.readBytes()
                bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
                file.writeBytes(bytes)

                assertEquals(SigningSourcePolicy.COMPANION_ONLY, SettingsStore(session).load().bitcoinSigningSource(), "saved $saved")
            }
        }
    }

    @Test
    fun anUnknownSigningSourceCodeReadsAsCompanionOnlyAndKeepsTheRest() {
        withVault { session ->
            session.putVaultRecord("settings", currentRecord(accounts = BulkCap.TWENTY.accounts, shortestMs = 250, longestMs = 4_000, sourceCode = 9))

            val loaded = SettingsStore(session).load()
            assertEquals(SigningSourcePolicy.COMPANION_ONLY, loaded.bitcoinSigningSource())
            assertEquals(BulkCap.TWENTY, loaded.bulkCap)
            assertEquals(UnknownCallPolicy.DEFAULT, loaded.unknownCallPolicy)
        }
    }

    @Test
    fun aVaultWithNoSavedSettingsSignsFromAnySource() {
        assertEquals(SigningSourcePolicy.ANY, withVault { SettingsStore(it).load().bitcoinSigningSource() })
    }

    @Test
    fun everyUnknownCallPolicyRoundTrips() {
        // A record that reads keeps the owner's choice, Warn included.
        withVault { session ->
            for (policy in UnknownCallPolicy.entries) {
                SettingsStore(session).save(AppSettings(unknownCallPolicy = policy))
                assertEquals(policy, SettingsStore(session).load().unknownCallPolicy)
            }
        }
    }

    @Test
    fun anUnknownUnknownCallCodeReadsAsRefuseAndKeepsTheRest() {
        withVault { session ->
            session.putVaultRecord("settings", currentRecord(accounts = BulkCap.TWENTY.accounts, shortestMs = 250, longestMs = 4_000, unknownCallCode = 9))

            val loaded = SettingsStore(session).load()
            assertEquals(UnknownCallPolicy.REFUSE, loaded.unknownCallPolicy)
            assertEquals(BulkCap.TWENTY, loaded.bulkCap)
            assertEquals(HideDelay(250, 4_000), loaded.hideDelay)
        }
    }

    @Test
    fun aClosedSessionStillThrowsWhenSettingsAreLoaded() {
        // The fallback to the default covers damaged records only. A closed session is a bug and still throws.
        val session = open()
        session.close()

        assertFailsWith<IllegalStateException> { SettingsStore(session).load() }
    }

    @Test
    fun theBulkRunEnforcesTheSavedCap() {
        // The bulk run reads the cap from the saved setting, as the bulk screen does, and not from a constant.
        val session = open()
        val wallets = WalletStore(session)
        val id = wallets.create(name = "Test", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        wallets.installAll(id)

        SettingsStore(session).save(AppSettings(BulkCap.TWENTY))
        val twenty = SettingsStore(session).load().bulkCap.accounts
        assertFailsWith<IllegalArgumentException> { wallets.addAccounts(id, 21, twenty) }
        assertEquals(1, wallets.meta(id)?.accountCount)

        SettingsStore(session).save(AppSettings(BulkCap.HUNDRED))
        val hundred = SettingsStore(session).load().bulkCap.accounts
        assertEquals(100, assertNotNull(wallets.addAccounts(id, 99, hundred)).accountCount)
        session.close()
    }

    @Test
    fun aSavedBitcoinPolicyIsReadBackAfterTheVaultReopens() {
        val first = open()
        SettingsStore(first).save(
            AppSettings(bitcoinInputPolicy = InputVerificationPolicy.LEGACY_STRICT_SEGWIT_RELAXED)
                .withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY),
        )
        first.close()

        val reopened = open()
        val loaded = SettingsStore(reopened).load()
        assertEquals(InputVerificationPolicy.LEGACY_STRICT_SEGWIT_RELAXED, loaded.bitcoinInputPolicy)
        assertEquals(SigningSourcePolicy.COMPANION_ONLY, loaded.bitcoinSigningSource())
        reopened.close()
    }

    @Test
    fun everyBitcoinPolicyRoundTrips() {
        val session = open()
        for (input in InputVerificationPolicy.entries) {
            for (source in SigningSourcePolicy.entries) {
                SettingsStore(session).save(AppSettings(bitcoinInputPolicy = input).withBitcoinSigningSource(source))
                val loaded = SettingsStore(session).load()
                assertEquals(input, loaded.bitcoinInputPolicy)
                assertEquals(source, loaded.bitcoinSigningSource())
            }
        }
        session.close()
    }

    @Test
    fun anUnknownBitcoinPolicyCodeReadsAsItsCoreDefaultAndTheRestIsKept() {
        val session = open()
        session.putVaultRecord(
            "settings",
            currentRecord(accounts = 5, policyCode = 0, shortestMs = 250, longestMs = 4_000, inputCode = 9, sourceCode = SigningSourcePolicy.COMPANION_ONLY.wire),
        )

        val loaded = SettingsStore(session).load()
        assertEquals(InputVerificationPolicy.STRICT, loaded.bitcoinInputPolicy)
        assertEquals(SigningSourcePolicy.COMPANION_ONLY, loaded.bitcoinSigningSource())
        assertEquals(HideDelay(250, 4_000), loaded.hideDelay)
        session.close()
    }

    /** Runs [block] on a fresh session of the vault, and closes the session afterwards. */
    private fun <T> withVault(block: (VaultSession) -> T): T {
        val session = open()
        try {
            return block(session)
        } finally {
            session.close()
        }
    }

    @Test
    fun aVaultWithNoSavedSettingsReadsTheDefaultFeeLimits() {
        assertEquals(BtcFeeThresholds.DEFAULT, withVault { SettingsStore(it).load().bitcoinFeeThresholds })
    }

    @Test
    fun savedFeeLimitsAreReadBackAfterTheVaultReopens() {
        val limits = BtcFeeThresholds(highFeeRateSatPerVb = 350, feeSharePercent = 25)
        withVault { session -> SettingsStore(session).save(AppSettings(bitcoinFeeThresholds = limits)) }

        assertEquals(limits, withVault { SettingsStore(it).load().bitcoinFeeThresholds })
    }

    @Test
    fun everyFeeLimitAtItsEdgesRoundTrips() {
        for (limits in listOf(BtcFeeThresholds(1, 1), BtcFeeThresholds(10_000, 100))) {
            withVault { session -> SettingsStore(session).save(AppSettings(bitcoinFeeThresholds = limits)) }
            assertEquals(limits, withVault { SettingsStore(it).load().bitcoinFeeThresholds }, "limits $limits")
        }
    }

    @Test
    fun savingTheFeeLimitsKeepsTheOtherSettings() {
        val saved = AppSettings(
            bulkCap = BulkCap.TWENTY,
            proxyPolicy = ProxyPolicy.WARN_AND_CONFIRM,
            bitcoinInputPolicy = InputVerificationPolicy.LEGACY_STRICT_SEGWIT_RELAXED,
        ).withBitcoinSigningSource(SigningSourcePolicy.COMPANION_ONLY)
        withVault { session -> SettingsStore(session).save(saved) }
        withVault { session ->
            SettingsStore(session).let { store ->
                store.save(store.load().copy(bitcoinFeeThresholds = BtcFeeThresholds(5, 5)))
            }
        }

        val loaded = withVault { SettingsStore(it).load() }
        assertEquals(saved.copy(bitcoinFeeThresholds = BtcFeeThresholds(5, 5)), loaded)
    }

    @Test
    fun feeLimitsOutsideTheirRangesReadAsTheLowestLimitsAndKeepTheRest() {
        // Limits that cannot be read read as the lowest a limit may be set to, never as the higher defaults (#3544).
        for ((rate, share) in listOf(0 to 10, 10_001 to 10, 200 to 0, 200 to 101)) {
            withVault { session ->
                session.putVaultRecord("settings", currentRecord(rate = rate, share = share))
                val loaded = SettingsStore(session).load()
                assertEquals(BtcFeeThresholds(1, 1), loaded.bitcoinFeeThresholds, "limits $rate and $share")
                assertEquals(InputVerificationPolicy.STRICT, loaded.bitcoinInputPolicy)
            }
        }
    }
}
