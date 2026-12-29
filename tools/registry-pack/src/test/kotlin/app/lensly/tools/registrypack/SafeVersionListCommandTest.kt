package app.lensly.tools.registrypack

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The `sign-list` command, with a key made for the test. That Lumio reads what it writes is tested in :lumio, `SafeVersionListSignerTest`. */
class SafeVersionListCommandTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val passphrase = "correct horse battery staple".toCharArray()
    private val good = """{"formatVersion":1,"sequence":1,"firstVersionSent":"2.0.3","fixes":[{"fixedIn":"2.0.3","severity":"high"}]}"""

    private fun tool(vararg args: String, pass: CharArray = passphrase): Int {
        val sink = PrintStream(ByteArrayOutputStream())
        return runTool(args.toList(), sink, sink) { pass }
    }

    private lateinit var publicKey: ByteArray
    private val keyId get() = Pack.keyIdOf(publicKey).toHex()
    private val out: File get() = folder.root.resolve("list.lsv")

    private fun signList(payload: String = good, id: String = keyId, pass: CharArray = passphrase): Int {
        val source = folder.root.resolve("list.json").apply { writeText(payload) }
        return tool("sign-list", "--in", source.path, "--key", folder.root.resolve("release.key").path, "--key-id", id, "--out", out.path, pass = pass)
    }

    @Before
    fun makeKey() {
        publicKey = generateKeys(folder.root.toPath(), passphrase)
    }

    @Test
    fun signsTheSourceBytesUnderTheKeysId() {
        assertEquals(0, signList())

        val bytes = out.readBytes()
        assertEquals("LSV1", bytes.copyOf(4).decodeToString())
        assertContentEquals(Pack.keyIdOf(publicKey), bytes.copyOfRange(8, 16))
        assertContentEquals(good.encodeToByteArray(), bytes.copyOfRange(16, bytes.size - 64))
    }

    @Test
    fun refusesAndWritesNothing() {
        assertEquals(1, signList(id = "0000000000000000"), "a key that is not the trusted one")
        assertEquals(1, signList(pass = "not the passphrase".toCharArray()), "wrong passphrase")
        assertEquals(1, signList(good.replace("\"sequence\":1", "\"sequence\":0")), "a list Lumio refuses")
        assertEquals(1, signList(good.replace("{\"formatVersion\"", "{\"expires\":\"2027-01-01\",\"formatVersion\"")), "a field nothing reads")
        assertFalse(out.exists())
    }

    @Test
    fun theKeyIdIsRequired() {
        assertEquals(2, tool("sign-list", "--in", "list.json", "--key", "release.key", "--out", out.path))
    }
}
