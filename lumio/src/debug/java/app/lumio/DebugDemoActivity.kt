package app.lumio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import app.lensly.DebugLaunch
import java.io.File

/**
 * Debug-only: the shell's entry to the demo seed and the demo data mode. It takes the extras that a launch of Lumio took before. The shell first
 * leaves a ticket in Lumio's private storage, then sends the same ticket with the launch, for example:
 *
 *     adb shell "run-as app.lumio sh -c 'mkdir -p files && echo <ticket> > files/debug-shell-ticket'"
 *     adb shell am start -n app.lumio/.DebugDemoActivity --es debugShellTicket <ticket> --es debugDemoSeed "'<24 words>'"
 *
 * It is exported behind `android.permission.DUMP`, and it takes only a launch that carries the ticket. DUMP alone is not enough: an app signed
 * with the platform key can hold it on an emulator (#1986). `run-as` is open to the shell and root only, so no other app can leave or read a
 * ticket. The caller's uid is not checked: Android reports -1 for `am start` (#4320). The launcher does not read these extras, so an intent from
 * another app never reaches the demo vault (#1822). This activity starts Lumio through its debug entry with the same extras, applies the demo data
 * mode and seeds the demo vault. Then it opens the hidden area on the seeded wallet, as a debug launch with `debugHidden` does, and finishes.
 *
 * This file lives in the debug source set only, so release builds never contain it.
 */
class DebugDemoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!spendShellTicket()) {
            // Any other launch finishes here, before the demo data mode or the seed sees the intent.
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

    /** True when this launch carries the ticket that the shell left in Lumio's private storage. The ticket then works no more. */
    private fun spendShellTicket(): Boolean {
        val file = File(filesDir, TICKET_FILE)
        val ticket = file.takeIf { it.isFile }?.readText()?.trim()
        return !ticket.isNullOrEmpty() && intent.getStringExtra(EXTRA_TICKET) == ticket && file.delete()
    }

    private companion object {
        /** The file, in Lumio's files directory, that the shell writes its ticket to with `run-as`. */
        const val TICKET_FILE = "debug-shell-ticket"
        const val EXTRA_TICKET = "debugShellTicket"

        /** The launch extra that opens the hidden area. DebugLaunch reads it in CoverActivity. */
        const val EXTRA_HIDDEN = "debugHidden"

        /** A launch of Lumio through its debug entry, the only launch whose debug extras Lumio reads (#3648). */
        fun entryIntent(context: Context): Intent =
            Intent().setClassName(context, "${MainActivity::class.java.name.substringBeforeLast('.')}.${DebugLaunch.ENTRY}")
    }
}
