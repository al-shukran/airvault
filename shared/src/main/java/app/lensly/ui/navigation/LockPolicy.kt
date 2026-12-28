package app.lensly.ui.navigation

/** Idle time in the hidden area after which Lensly's vault locks. It is the timeout of [LockPolicy.LENSLY]. */
const val INACTIVITY_LOCK_MS = 2 * 60 * 1000L

/**
 * When the cover locks without the owner asking. [LENSLY] is the policy Lensly has always had: every stop of the app locks the
 * vault, and two minutes without a touch in the hidden area lock it. Lumio builds its own from its settings.
 */
data class LockPolicy(
    /** Milliseconds without a touch after which the vault locks. The countdown starts when the hidden area opens and restarts with each touch. */
    val idleTimeoutMs: Long,
    /**
     * True: a stop of the app locks the vault. False: switching to another app keeps the vault open, and only the idle lock, a
     * return to the root screen, or the end of the process locks it. A stop that the app's own launch causes never locks, but when this is
     * true the App Password is asked again after it (see [LockRules.confirmAfterStop]).
     */
    val lockWhenBackgrounded: Boolean,
    /**
     * True: the return of a launch that the app makes itself, such as the document picker or the camera permission prompt, counts as a touch when
     * it comes before the idle lock is due. False: the return counts for nothing. The countdown runs while a launch is open either way.
     */
    val ownLaunchesKeepUnlocked: Boolean,
) {
    companion object {
        /** Lensly's policy, unchanged: a stop locks, two minutes without a touch lock, and the return of a launch is no touch. */
        val LENSLY = LockPolicy(
            idleTimeoutMs = INACTIVITY_LOCK_MS,
            lockWhenBackgrounded = true,
            ownLaunchesKeepUnlocked = false,
        )
    }
}

/**
 * The lock decisions of the cover, as pure functions of the policy and of the clock, so the rules can be tested on the JVM.
 * Times are milliseconds on one clock.
 */
object LockRules {
    /**
     * Milliseconds left before the idle lock is due at [now]. The countdown starts at the latest of the entry to the hidden area
     * ([enteredAt]), the last touch ([lastTouch]) and, when the policy keeps own launches open, the return of the last one
     * ([launchReturnedAt]). A return at or after the time the lock was due does not count, so it cannot restart the countdown. Zero or less
     * means the lock is due.
     */
    fun idleRemainingMs(policy: LockPolicy, enteredAt: Long, lastTouch: Long, launchReturnedAt: Long, now: Long): Long {
        val touched = maxOf(enteredAt, lastTouch)
        val returnCounts = policy.ownLaunchesKeepUnlocked && launchReturnedAt - touched < policy.idleTimeoutMs
        val lastActivity = if (returnCounts) maxOf(touched, launchReturnedAt) else touched
        return policy.idleTimeoutMs - (now - lastActivity)
    }

    /** True when a stop locks the vault. A stop that an own launch causes never locks, whatever the policy says: see [confirmAfterStop]. */
    fun lockOnStop(policy: LockPolicy, causedByOwnLaunch: Boolean): Boolean = policy.lockWhenBackgrounded && !causedByOwnLaunch

    /**
     * True when a stop keeps the vault open only because an own launch caused it. The App Password is then asked again before the hidden area
     * shows. A policy that does not lock on a stop asks nothing.
     */
    fun confirmAfterStop(policy: LockPolicy, causedByOwnLaunch: Boolean): Boolean = policy.lockWhenBackgrounded && causedByOwnLaunch
}
