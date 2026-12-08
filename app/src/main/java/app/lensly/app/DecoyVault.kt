package app.lensly.app

import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Mnemonic
import java.security.SecureRandom

/**
 * The first wallet of a new Decoy Vault: a random 24-word seed, under a plausible name. The seed comes from the device's
 * random source alone and shares nothing with a real wallet, so the decoy holds no real key material.
 */
internal object DecoyVault {
    /** The decoy's first wallet name. It reads as an ordinary personal wallet. */
    const val WALLET_NAME = "Everyday"

    private const val ENTROPY_BYTES = 32

    /** Creates the decoy's first wallet in [session], which must be the new, empty decoy session. */
    fun populate(session: VaultSession) {
        val entropy = ByteArray(ENTROPY_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            Mnemonic.fromEntropy(entropy).use { words ->
                WalletStore(session).create(
                    name = WALLET_NAME,
                    deviceGenerated = true,
                    words = words,
                    passphrase = null,
                    nowMs = System.currentTimeMillis(),
                )
            }
        } finally {
            entropy.fill(0)
        }
    }

    /**
     * Saves [settings] into the decoy of [session], so the decoy carries the owner's settings and does not look freshly installed. Runs
     * after the vault reset the decoy's records (see [app.lensly.core.vault.Vault.setDuress]), which would clear a record saved before.
     * Only the non-secret settings are copied; no wallet or address book is.
     */
    fun fillRecords(session: VaultSession, settings: AppSettings) {
        SettingsStore(session).save(settings)
    }
}
