package app.lensly.ui.flow

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a destructive action ended. */
enum class ShredOutcome {
    /** The target was erased. The screen leaves. */
    ERASED,

    /** The target was erased, but its Keystore key could not be deleted. The next unlock deletes the key. The screen leaves, as for [ERASED]. */
    ERASED_KEY_PENDING,

    /** The vault was locked before the erase could run. Nothing was erased, and the gate takes over. */
    LOCKED,

    /** The erase could not finish, so nothing is claimed as erased. */
    UNAVAILABLE,

    /** The App Password check was the last wrong try the Failure Limits allow, so the whole vault erased itself. The app leaves, as after every erase. */
    VAULT_ERASED,
}

/** Where a destructive flow is: the App Password, then the warning with its confirmation, then the outcome. */
sealed interface ShredStep {
    /**
     * The App Password is asked. [busy] while the check runs. A wrong password returns here with nothing shown, and a cancelled device check
     * with [cancelled] set. A try made during a Failure Delay returns with [delayed] set, whatever password it was.
     */
    data class Password(
        val busy: Boolean,
        val refused: Boolean = false,
        val cancelled: Boolean = false,
        val delayed: Boolean = false,
    ) : ShredStep

    /** The password was right. Nothing is erased until the owner confirms. [busy] while the erase runs. */
    data class Confirm(val busy: Boolean) : ShredStep

    /** The erase has ended, and [outcome] says how. */
    data class Ended(val outcome: ShredOutcome) : ShredStep
}

/** What [ShredFlow] asks of the app. [WipeVaultPorts] and the app's VaultShredPorts.kt hold the implementations, and tests use fakes. */
interface ShredPorts {
    /** Checks the App Password through the gate's unlock, so the Failure Delay applies. The caller keeps [password]. */
    suspend fun checkPassword(password: CharArray): ShredCheck

    /** Erases the target once, and says how it ended. [accepted] is what [checkPassword] gave for the right password. */
    suspend fun erase(accepted: PasswordAccepted): ShredOutcome
}

/**
 * A destructive action behind the App Password: Delete Wallet and Wipe. The owner re-enters the App Password, reads a
 * warning, and confirms. Only the confirmation erases anything. A wrong password erases nothing and shows nothing, and one given during a
 * Failure Delay shows the remaining wait. It has no Android types, and [ShredPorts] does the vault work.
 */
class ShredFlow(private val ports: ShredPorts) {
    private val gate = Mutex()
    private val current = MutableStateFlow<ShredStep>(ShredStep.Password(busy = false))

    /** What the accepted check gave, for the erase. Set before the step becomes [ShredStep.Confirm]. */
    private var accepted: PasswordAccepted? = null

    /** Where the screen is now. */
    val state: StateFlow<ShredStep> = current.asStateFlow()

    /** The owner typed the App Password. A right one opens the warning. [password] is zeroed before this returns. */
    suspend fun submitPassword(password: CharArray) {
        try {
            gate.withLock {
                if (current.value !is ShredStep.Password) return
                current.value = ShredStep.Password(busy = true)
                current.value = when (val check = ports.checkPassword(password)) {
                    is PasswordAccepted -> {
                        accepted = check
                        ShredStep.Confirm(busy = false)
                    }
                    ShredCheck.Rejected -> ShredStep.Password(busy = false, refused = true)
                    ShredCheck.Delayed -> ShredStep.Password(busy = false, delayed = true)
                    ShredCheck.Cancelled -> ShredStep.Password(busy = false, cancelled = true)
                    ShredCheck.Erased -> ShredStep.Ended(ShredOutcome.VAULT_ERASED)
                    ShredCheck.Unavailable -> ShredStep.Ended(ShredOutcome.UNAVAILABLE)
                }
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /** The owner confirmed on the warning. The erase runs once, and a second call changes nothing. */
    suspend fun confirm() {
        gate.withLock {
            if (current.value !is ShredStep.Confirm) return
            val token = accepted ?: return
            current.value = ShredStep.Confirm(busy = true)
            current.value = ShredStep.Ended(ports.erase(token))
        }
    }
}
