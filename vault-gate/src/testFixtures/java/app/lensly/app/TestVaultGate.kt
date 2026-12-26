package app.lensly.app

import app.lensly.core.vault.Clock
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.LockPolicy

/** A clock that does not move: a test that does not test the idle deadline keeps its session open whatever the real time is. */
private object FrozenIdleClock : Clock {
    override fun wallMillis(): Long = 0L

    override fun elapsedMillis(): Long = 0L
}

/**
 * A [VaultGate] around [vault], for a test that builds its own vault (a temp layout, a memory Keystore, a fake clock). The idle deadline
 * uses [clock] when given; by default it does not move, so a test that is not about the idle deadline keeps its session open whatever
 * the real time is. [idlePolicy] defaults to Lensly's policy.
 */
fun testVaultGate(
    vault: Vault,
    purge: (suspend (VaultSession) -> Unit)? = null,
    idlePolicy: () -> LockPolicy = { LockPolicy.LENSLY },
    clock: Clock = FrozenIdleClock,
    // Last, so a trailing lambda is the attach.
    attach: (VaultSession) -> SessionAttachment? = { null },
): VaultGate = VaultGate(vault, purge = purge, idlePolicy = idlePolicy, clock = clock, attach = attach)
