package app.lumio.data

import app.lensly.core.vault.VaultSessionClosed

/**
 * A key derived from the open vault session and kept for as long as the vault is open. [wipe] overwrites it with zeros when the vault locks, as
 * closing the session does to the Vault Key (#3660). Each use runs under the key's lock: a wipe waits for a use in progress, and a use after the
 * wipe throws [VaultSessionClosed], so nothing is ever sealed or named under a zeroed key.
 *
 * The key is [bytes] itself, not a copy, so the wipe zeroes the array that the session derived.
 */
class SessionKey(private val bytes: ByteArray) {
    private var wiped = false

    /** Runs [block] with the key. [block] must not keep the array. @throws VaultSessionClosed once the key is wiped. */
    @Synchronized
    fun <T> use(block: (ByteArray) -> T): T {
        if (wiped) throw VaultSessionClosed()
        return block(bytes)
    }

    /** Overwrites the key with zeros. Every later [use] throws. */
    @Synchronized
    fun wipe() {
        wiped = true
        bytes.fill(0)
    }
}
