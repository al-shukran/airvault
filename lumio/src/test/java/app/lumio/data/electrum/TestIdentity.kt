package app.lumio.data.electrum

import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Security
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory
import org.junit.rules.ExternalResource

/**
 * A throwaway self-signed TLS identity for a fake server: its certificate, the certificate's public key hashed for a [Trust.Pinned], and the
 * socket factory that serves it. The JDK's keytool makes the key, so the tests need no library beyond the JDK.
 */
internal class TestIdentity private constructor(keyStore: KeyStore) {
    private val certificate = keyStore.getCertificate(ALIAS)

    val spkiSha256: String = MessageDigest.getInstance("SHA-256")
        .digest(certificate.publicKey.encoded)
        .toLowerHex()

    val serverSocketFactory: SSLServerSocketFactory = run {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(keyStore, PASSWORD)
        val context = SSLContext.getInstance("TLS")
        context.init(keys.keyManagers, null, null)
        context.serverSocketFactory
    }

    /**
     * Makes this certificate the only authority that the system trusts, until the returned handle is closed. That takes the trust
     * store properties, and Conscrypt out of the security providers meanwhile: a Robolectric test leaves it first in the JVM, and its trust
     * manager does not read the properties.
     */
    fun trustAsAuthority(): AutoCloseable {
        val file = Files.createTempFile("electrum-trust", ".p12").toFile()
        val overrides = mapOf(
            "javax.net.ssl.trustStore" to file.path,
            "javax.net.ssl.trustStorePassword" to String(PASSWORD),
            "javax.net.ssl.trustStoreType" to "PKCS12",
        )
        val previous = overrides.keys.associateWith { System.getProperty(it) }
        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        store.setCertificateEntry(ALIAS, certificate)
        file.outputStream().use { store.store(it, PASSWORD) }
        overrides.forEach { (name, value) -> System.setProperty(name, value) }
        val conscrypt = Security.getProvider("Conscrypt")
        val position = Security.getProviders().indexOf(conscrypt) + 1
        if (conscrypt != null) Security.removeProvider(conscrypt.name)
        return AutoCloseable {
            if (conscrypt != null) Security.insertProviderAt(conscrypt, position)
            previous.forEach { (name, value) -> if (value == null) System.clearProperty(name) else System.setProperty(name, value) }
            file.delete()
        }
    }

    companion object {
        private const val ALIAS = "server"
        private val PASSWORD = "test-only".toCharArray()

        /** A new identity: an EC P-256 key and a certificate that names [host], made by the keytool of the running JDK. */
        fun generate(host: String = "localhost"): TestIdentity {
            val dir = Files.createTempDirectory("electrum-test")
            try {
                val store = dir.resolve("identity.p12").toFile()
                val keytool = File(System.getProperty("java.home"), "bin/keytool").path
                val process = ProcessBuilder(
                    keytool, "-genkeypair", "-alias", ALIAS, "-keyalg", "EC", "-groupname", "secp256r1",
                    "-sigalg", "SHA256withECDSA", "-dname", "CN=$host", "-ext", "SAN=dns:$host", "-validity", "3650",
                    "-storetype", "PKCS12", "-keystore", store.path,
                    "-storepass", String(PASSWORD), "-keypass", String(PASSWORD),
                ).redirectErrorStream(true).start()
                val log = process.inputStream.bufferedReader().readText()
                check(process.waitFor() == 0) { "keytool failed: $log" }
                val keyStore = KeyStore.getInstance("PKCS12")
                store.inputStream().use { keyStore.load(it, PASSWORD) }
                return TestIdentity(keyStore)
            } finally {
                dir.toFile().deleteRecursively()
            }
        }
    }
}

/** Makes [identity] the only authority that the system trusts while each test of a class runs, so a fake server that presents it is accepted. */
internal class TrustedIdentity(private val identity: TestIdentity) : ExternalResource() {
    private var trusted: AutoCloseable? = null

    override fun before() {
        trusted = identity.trustAsAuthority()
    }

    override fun after() {
        trusted?.close()
    }
}

/** The identities that the tests share. Each one takes a keytool run, so each is made once. */
internal object TestIdentities {
    val server: TestIdentity by lazy { TestIdentity.generate() }
    val other: TestIdentity by lazy { TestIdentity.generate() }
    val otherHost: TestIdentity by lazy { TestIdentity.generate("other-host.invalid") }
}
