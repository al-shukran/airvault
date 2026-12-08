package app.airvault.chains.bitcoin.signer

/** The owner's rule for Bitcoin input amounts. It applies to every online side alike. */
enum class InputVerificationPolicy(
    /** The code the vault stores this policy as. A stored code never changes. */
    val wire: Int,
) {
    /** Every input carries its previous transaction (non_witness_utxo), and every input amount is verified from it. */
    STRICT(0),

    /**
     * Segwit inputs may carry only a witness_utxo. Their amounts are unverified, the review says so, and the owner must
     * confirm them before signing. Legacy inputs still need their previous transaction.
     */
    SEGWIT_WITNESS_UTXO_WITH_WARNING(1),

    /**
     * Legacy inputs need their previous transaction. Segwit inputs may carry only a witness_utxo, with no extra
     * confirmation. Their amounts are still shown as unverified.
     */
    LEGACY_STRICT_SEGWIT_RELAXED(2);

    companion object {
        /** The policy stored as [wire], or null for a code this version does not know. */
        fun ofWire(wire: Int): InputVerificationPolicy? = entries.firstOrNull { it.wire == wire }
    }
}

/** The key of the Bitcoin signing source in the owner's settings. The Bitcoin app declares its own setting, so Lensly stores it per app. */
const val SIGNING_SOURCE_SETTING = "bitcoin.signing-source"

/**
 * The owner's rule for which Bitcoin requests may be signed. [COMPANION_ONLY] is a filter on a public mark, not a check of the source:
 * any app can add the mark.
 */
enum class SigningSourcePolicy(
    /** The code the vault stores this policy as. A stored code never changes. */
    val wire: Int,
) {
    /** Any online side that reads and writes a code format the vault decodes. */
    ANY(0),

    /**
     * Only a PSBT that carries Lumio's mark ([BtcPsbt.withCompanionMarker]) may be signed. A filter on a public mark, not a check of the
     * source: any app can add the mark.
     */
    COMPANION_ONLY(1);

    companion object {
        /** The policy stored as [wire], or null for a code this version does not know. */
        fun ofWire(wire: Int): SigningSourcePolicy? = entries.firstOrNull { it.wire == wire }
    }
}
