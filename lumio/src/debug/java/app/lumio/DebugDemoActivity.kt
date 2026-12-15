package app.lumio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import app.lensly.DebugLaunch

/**
 * Debug-only: the shell's entry to the demo seed and the demo data mode. It takes the extras that a launch of Lumio took before, for example:
 *
 *     adb shell am start -n app.lumio/.DebugDemoActivity --es debugDemoSeed "'<24 words>'"
 *
 * It is exported behind `android.permission.DUMP`, and it seeds only a launch from the shell's uid. DUMP alone is not enough: an app signed with
 * the platform key can hold it on an emulator (#1986). The launcher does not read these extras, so an intent from another app never reaches the
 * demo vault (#1822). This activity starts Lumio through its debug entry with the same
 * extras, applies the demo data mode and seeds the demo vault. Then it opens the hidden area on the seeded wallet, as a debug launch with
 * `debugHidden` does, and finishes.
 *
 * This file lives in the debug source set only, so release builds never contain it.
 */
class DebugDemoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Activity.getLaunchedFromUid is public from API 34 only. Below that it is a hidden method that can be blocked, so the caller cannot be
        // checked and the launch is refused.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || launchedFromUid != Process.SHELL_UID) {
            // Any other caller finishes here, before the demo data mode or the seed sees the intent.
            finish()
            return
        }
        DebugDemoData.offer(intent)
        // Lumio starts first. A fresh launch in a running process locks its vault, as a launch does, and the seed must open the vault after that.
        startActivity(DebugDemoData.tokenFor(entryIntent(this).putExtras(intent)))
        val mnemonic = DebugDemoSeed.mnemonicOf(intent)
        if (mnemonic != null) {
            val app = application as LumioApp
            app.runInAppScope {
                DebugDemoSeed.seed(app, mnemonic) {
                    // The running Lumio receives this launch in onNewIntent, as its singleTop launch mode asks, and opens the hidden area.
                    app.startActivity(
                        DebugDemoData.tokenFor(entryIntent(app).putExtra(EXTRA_HIDDEN, true)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
        finish()
    }

    private companion object {
        /** The launch extra that opens the hidden area. DebugLaunch reads it in CoverActivity. */
        const val EXTRA_HIDDEN = "debugHidden"

        /** A launch of Lumio through its debug entry, the only launch whose debug extras Lumio reads (#3648). */
        fun entryIntent(context: Context): Intent =
            Intent().setClassName(context, "${MainActivity::class.java.name.substringBeforeLast('.')}.${DebugLaunch.ENTRY}")
    }
}
