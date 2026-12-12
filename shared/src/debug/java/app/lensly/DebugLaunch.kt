package app.lensly

import android.content.Intent
import app.lensly.shared.BuildConfig

/**
 * Debug-only launch hooks. adb cannot send the two-finger hidden gesture, so
 * `adb shell am start -n app.lensly/.DebugEntry --ez debugHidden true` opens the hidden area directly, and the same extra works on
 * `app.lumio/.DebugEntry`.
 *
 * DebugEntry is an alias of MainActivity that only the debug manifests declare. It is exported only behind `android.permission.DUMP`, which the
 * shell holds and an installed app cannot, and the app may start its own alias. MainActivity itself is the launcher, so any installed app can
 * start it: a debug extra that arrives that way is ignored (#3648).
 *
 * This file lives in the debug source set only. The release and benchmark source sets have stubs, so release builds never contain the extras'
 * names.
 */
object DebugLaunch {
    /** The name of the debug entry, the alias of MainActivity in the debug manifests. */
    const val ENTRY = "DebugEntry"

    private const val EXTRA_HIDDEN = "debugHidden"

    /** True when [intent] came in through the debug entry, so the shell or the app itself sent it. */
    fun fromEntry(intent: Intent?): Boolean = intent?.component?.className?.substringAfterLast('.') == ENTRY

    /** True when [intent] asks for the hidden area through the debug entry. Always false unless this is a debug build. */
    fun opensHidden(intent: Intent): Boolean =
        BuildConfig.DEBUG && fromEntry(intent) && intent.getBooleanExtra(EXTRA_HIDDEN, false)

    /** Hands the Bitcoin fixture that [intent] carries to [DebugBtcFixture], when [intent] came in through the debug entry. */
    fun offerFixture(intent: Intent) {
        if (fromEntry(intent)) DebugBtcFixture.offer(intent)
    }
}
