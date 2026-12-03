package app.lensly.core.vault

import javax.crypto.Mac
import javax.crypto.SecretKey

/** HMAC-SHA256 of [payload] under [key]. The Failure Delay state and the registry seal are both MACed this way. Used by :vault. */
fun macOf(key: SecretKey, payload: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
    init(key)
    doFinal(payload)
}
