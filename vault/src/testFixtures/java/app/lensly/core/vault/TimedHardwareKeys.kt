package app.lensly.core.vault

import android.security.keystore.UserNotAuthenticatedException
import javax.crypto.SecretKey

/**
 * [inner], whose hardware key checks the device authentication at every operation, as the Android Keystore does for a key with an
 * authentication window: the key can be fetched at any time, and an operation after the window ends is refused. The software cipher reads
 * the encoded key once for each operation, so that read is the operation here.
 */
class TimedHardwareKeys(private val inner: VaultKeys) : VaultKeys by inner {
    /** How many more hardware key operations the last device authentication covers. Null means that its window does not end. */
    var operationsLeft: Int? = null

    /** The hardware key operations that ran. A refused one is not counted. */
    var operations = 0
        private set

    override fun hardwareKey(): SecretKey {
        val key = inner.hardwareKey()
        return object : SecretKey by key {
            override fun getEncoded(): ByteArray {
                if (operationsLeft == 0) throw UserNotAuthenticatedException()
                operationsLeft = operationsLeft?.minus(1)
                operations++
                return key.encoded
            }
        }
    }
}
