package app.lumio.data.tx

import app.lensly.core.vault.VaultSession
import app.lumio.data.SessionKey
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The keys of the transaction store, all derived from the open vault's session. [macKey] names every row, term and comment by a keyed hash, so the
 * database holds no transaction id, account, address or word in the clear. [encKey] seals each row's payload and each comment. [exportKey] seals the
 * comment export. Each is a separate HKDF purpose, so one key never serves two jobs. [wipe] zeroes all three when the vault locks.
 */
class TxKeys(macKey: ByteArray, encKey: ByteArray, exportKey: ByteArray) {
    val macKey = SessionKey(macKey)
    val encKey = SessionKey(encKey)
    val exportKey = SessionKey(exportKey)

    /** The keyed name of [value] under [label]. The label keeps a name of one kind from ever equalling a name of another kind. */
    fun name(label: String, value: String): ByteArray {
        val mac = Mac.getInstance(HMAC).apply { macKey.use { init(SecretKeySpec(it, HMAC)) } }
        return mac.doFinal("$label\u0000$value".toByteArray(Charsets.UTF_8))
    }

    /** The keyed name of the account [account]. A 0x address is lowercased, so its case does not split one account into two names. */
    fun accountKey(account: String): ByteArray = name(ACCOUNT_LABEL, if (account.startsWith("0x")) account.lowercase() else account)

    /** Overwrites the three keys with zeros. Every later use throws [app.lensly.core.vault.VaultSessionClosed]. */
    fun wipe() {
        macKey.wipe()
        encKey.wipe()
        exportKey.wipe()
    }

    companion object {
        private const val HMAC = "HmacSHA256"
        private const val ACCOUNT_LABEL = "account"

        /** The keys of [session], which hold while the vault is open. */
        fun from(session: VaultSession): TxKeys = TxKeys(
            macKey = session.deriveKey("lumio-tx-v1/mac"),
            encKey = session.deriveKey("lumio-tx-v1/enc"),
            exportKey = session.deriveKey("lumio-tx-comments-export-v1"),
        )
    }
}
