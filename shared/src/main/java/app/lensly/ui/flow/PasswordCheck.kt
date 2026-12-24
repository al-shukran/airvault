package app.lensly.ui.flow

/** The result of checking the App Password. */
enum class PasswordCheck {
    /** The password is right. The check opened a session only to prove it, and that session is already closed. */
    Accepted,

    /** The password is wrong. */
    Rejected,

    /**
     * A Failure Delay ran when the password was given, so it was not judged and no try was counted: a wrong, an App and a Duress Password all
     * give this. Never an acceptance: the screen shows the remaining wait and changes nothing (#4339).
     */
    Delayed,

    /**
     * The phone's own check, which every App Password check runs, was cancelled or failed, so the password was not judged. The vault is not
     * damaged and stays open, and the try stays counted. Never an acceptance: the screen asks again and changes nothing (#4324).
     */
    Cancelled,

    /** The vault could not be checked, for example because its stored state is damaged. */
    Unavailable,

    /**
     * The password was wrong and was the last try the Failure Limits allow, so the vault erased itself, and the open session went with it.
     * Never an acceptance: every screen that asks for the App Password leaves through its erase exit, as after every other erase.
     */
    Erased,
}
