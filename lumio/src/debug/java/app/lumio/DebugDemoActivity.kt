package app.lumio

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Debug-only: the shell's entry to the demo seed and the demo data mode. It takes the extras that a launch of Lumio took before, for example:
 *
 *     adb shell am start -n app.lumio/.DebugDemoActivity --es debugDemoSeed "'<24 words>'"
 *
 * It is exported only behind `android.permission.DUMP`, which adb's shell holds and no app can hold, so no other app can start it. The launcher
 * does not read these extras, so an intent from another app never reaches the demo vault (#1822). This activity starts Lumio with the same
 * extras, applies the demo data mode and seeds the demo vault. Then it opens the hidden area on the seeded wallet, as a debug launch with
 * `debugHidden` does, and finishes.
 *
 * This file lives in the debug source set only, so release builds never contain it.
 */
class DebugDemoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugDemoData.offer(intent)
        // Lumio starts first. A fresh launch in a running process locks its vault, as a launch does, and the seed must open the vault after that.
        startActivity(DebugDemoData.tokenFor(Intent(this, MainActivity::class.java).putExtras(intent)))
        val mnemonic = DebugDemoSeed.mnemonicOf(intent)
        if (mnemonic != null) {
            val app = application as LumioApp
            app.runInAppScope {
                DebugDemoSeed.seed(app, mnemonic) {
                    // The running Lumio receives this launch in onNewIntent, as its singleTop launch mode asks, and opens the hidden area.
                    app.startActivity(
                        DebugDemoData.tokenFor(Intent(app, MainActivity::class.java).putExtra(EXTRA_HIDDEN, true)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
        finish()
    }

    private companion object {
        /** The launch extra that opens the hidden area. DebugLaunch reads it in CoverActivity. */
        const val EXTRA_HIDDEN = "debugHidden"
    }
}
