package app.lumio.data.electrum

import java.security.MessageDigest
import java.security.cert.CertificateException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory

/** The socket factory that checks a server's certificate chain against the platform's authorities. Each connection gets one, so no session is shared. */
internal fun tlsSocketFactory(): SSLSocketFactory =
    SSLContext.getInstance("TLS").apply { init(null, null, null) }.socketFactory

/**
 * Refuses the server of [session] when [trust] pins a key and the leaf certificate has another one. It runs after the handshake, in which the
 * platform checked the chain and the host name, so a pin only narrows what the platform trusts.
 */
internal fun checkPinnedKey(trust: Trust, session: SSLSession) {
    if (trust !is Trust.Pinned) return
    val key = MessageDigest.getInstance("SHA-256").digest(session.peerCertificates.first().publicKey.encoded).toLowerHex()
    if (key != trust.spkiSha256) throw CertificateException("the server's key is not the pinned key")
}
