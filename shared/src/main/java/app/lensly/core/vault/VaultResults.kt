package app.lensly.core.vault

// The outcomes of the vault calls that :app reaches through VaultGate. They live in :shared, because :app cannot name a :vault type
// (FS-655 property 3). Each is only a value: holding one grants no call on the vault.

/** Outcome of `Vault.setFailureLimits`, which `VaultGate.saveFailureLimits` returns. */
sealed interface FailureCapResult {
    /** The password was this vault's own, and the change is saved. */
    data object Saved : FailureCapResult

    /** The password was not this vault's own (a Duress Password is not), or a delay is running. Nothing was saved. */
    data object Rejected : FailureCapResult

    /** The password was wrong, and that try was the last one the owner allows, so the vault was erased. */
    data object Erased : FailureCapResult
}

/**
 * Outcome of `Vault.setDuress`, which `VaultGate.setDuress` returns. Only [Enabled] changes the real vault, and [Erased] says it was erased
 * because the undo of a half-made decoy failed. Others leave it as it was.
 */
sealed interface DuressResult {
    /** The Duress Password is set. It opens a Decoy Vault that holds at least one wallet. */
    data object Enabled : DuressResult

    /** The Duress Password failed [PasswordPolicy]. */
    data class PolicyRejected(val reason: PolicyReason) : DuressResult

    /** The Duress Password is the App Password of the session that sets it. */
    data object SameAsAppPassword : DuressResult

    /** The populate step left the Decoy Vault without a wallet, so the Duress Password was not enabled. */
    data object DecoyEmpty : DuressResult

    /** The owner declined the device authentication that sealing the decoy's slot needs. The vault is as it was, with any earlier decoy. */
    data object Declined : DuressResult

    /**
     * The new vault key file could not be written and read back, or the decoy could not be made. The vault is as it was, unless the undo
     * of the decoy failed: then the next unlock undoes it, or, for a decoy with half-made records, the next gate erases the vault.
     */
    data object Failed : DuressResult

    /**
     * The decoy's slot was written, the setup could not finish, and the slot could not be removed again, so the whole vault was erased
     * and the erase is recorded. Its wallets are gone.
     */
    data object Erased : DuressResult
}
