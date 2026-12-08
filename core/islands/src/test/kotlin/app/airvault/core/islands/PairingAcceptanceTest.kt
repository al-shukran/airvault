package app.airvault.core.islands

import java.io.DataInputStream
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import kotlin.reflect.KVisibility
import kotlin.reflect.jvm.javaConstructor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The factories of the acceptance tokens. Each one gives a token exactly when the island answers ACCEPT for its facts, and otherwise
 * the reason bits of the island's rule. The rules are proved in islands/src/transport.rs; these tests cover the mapping of the facts
 * and reasons.
 */
class PairingAcceptanceTest {
    /** The reason bits that the facts of a request leave unmet, as the request rules give them. */
    private fun requestReasons(wallet: Boolean, account: Boolean, address: Boolean): Int =
        (if (wallet) 0 else Islands.DIFFERENT_WALLET) or
            (if (account) 0 else Islands.UNKNOWN_ACCOUNT) or
            (if (address) 0 else Islands.ADDRESS_MISMATCH)

    /** The reason bits that the facts of a response leave unmet, in the order of [Islands.acceptResponse]. */
    private fun responseReasons(answers: Boolean, verifies: Boolean, paired: Boolean): Int =
        (if (answers) 0 else Islands.OTHER_REQUEST) or
            (if (verifies) 0 else Islands.BAD_SIGNATURE) or
            (if (paired) 0 else Islands.NOT_PAIRED_ACCOUNT)

    /** A key request is accepted only for a stored account, and only when its name is that account's key, byte for byte. */
    @Test
    fun aKeyRequestIsAcceptedOnlyForAStoredAccountAndItsOwnKey() {
        val keys = listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        for (wallet in listOf(true, false)) {
            for (account in listOf(null, 0, 1, 2)) {
                for (named in listOf(null, keys[1].copyOf(), ByteArray(32) { 9 }, ByteArray(0))) {
                    val known = account != null && account in 0..1
                    val matches = named == null || account == null || !known || named.contentEquals(keys[account])
                    val verdict = RequestAcceptance.decideForKeys(wallet, account, keys, named)
                    val reasons = requestReasons(wallet, known, matches)
                    if (reasons == Islands.ACCEPT) {
                        assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
                    } else {
                        assertEquals(reasons, assertIs<Verdict.Refused>(verdict).reasons)
                    }
                }
            }
        }
    }

    /** An Ethereum request is accepted only for a known account, and only when its name is that account's own address, byte for byte. */
    @Test
    fun anAddressRequestIsAcceptedOnlyForAKnownAccountAndItsOwnAddress() {
        val derived = ByteArray(20) { 1 }
        for (wallet in listOf(true, false)) {
            for (account in listOf(null, -1, 0, 1, 2)) {
                for (address in listOf(null, derived.copyOf())) {
                    for (named in listOf(null, derived.copyOf(), ByteArray(20) { 9 }, ByteArray(19) { 1 })) {
                        val known = account != null && account in 0..1
                        val matches = named == null || !known || (named.size == 20 && address != null && named.contentEquals(address))
                        val verdict = RequestAcceptance.decideForAddress(wallet, account, 2, address, named)
                        val reasons = requestReasons(wallet, known, matches)
                        if (reasons == Islands.ACCEPT) {
                            assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
                        } else {
                            assertEquals(reasons, assertIs<Verdict.Refused>(verdict).reasons)
                        }
                    }
                }
            }
        }
    }

    /** A Bitcoin request is accepted only for one stored account that its claims name, and only when every wallet claim is one of its address paths. */
    @Test
    fun aPathRequestIsAcceptedOnlyForOneNamedAccountAndItsAddressPaths() {
        val walletFingerprint = 7
        val hardened = Int.MIN_VALUE
        // A claim is its fingerprint, its path's length and its first five child numbers, 0 past the end of the path.
        fun claim(fingerprint: Int, vararg path: Int): IntArray =
            intArrayOf(fingerprint, path.size) + IntArray(5) { path.getOrElse(it) { 0 } }
        fun expectPaths(reasons: Int, paths: IntArray, claims: IntArray) {
            val verdict = RequestAcceptance.decideForPaths(walletFingerprint, paths, claims)
            if (reasons == Islands.ACCEPT) {
                assertIs<Verdict.Accepted<RequestAcceptance>>(verdict)
            } else {
                assertEquals(reasons, assertIs<Verdict.Refused>(verdict).reasons)
            }
        }
        val accounts = intArrayOf(84 or hardened, hardened, hardened, 86 or hardened, hardened, hardened)
        val base = claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, 3) +
            claim(walletFingerprint, 84 or hardened, hardened, hardened, 1, 0) +
            claim(8, 86 or hardened, hardened, hardened, 9, 9)
        val allThreeReasons = Islands.DIFFERENT_WALLET or Islands.UNKNOWN_ACCOUNT or Islands.ADDRESS_MISMATCH

        expectPaths(Islands.ACCEPT, accounts, base)
        expectPaths(
            Islands.UNKNOWN_ACCOUNT,
            accounts,
            claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, 3) +
                claim(walletFingerprint, 86 or hardened, hardened, hardened, 0, 3),
        )
        expectPaths(Islands.UNKNOWN_ACCOUNT, accounts, claim(walletFingerprint, 49 or hardened, hardened, hardened, 0, 0))
        expectPaths(Islands.DIFFERENT_WALLET or Islands.UNKNOWN_ACCOUNT, accounts, claim(8, 84 or hardened, hardened, hardened, 0, 3))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened, 2, 0))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, hardened))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened, 0))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 84 or hardened, hardened, hardened))
        expectPaths(Islands.ADDRESS_MISMATCH, accounts, base + claim(walletFingerprint, 49 or hardened, hardened, hardened, 0, 0))
        expectPaths(allThreeReasons, intArrayOf(84 or hardened, hardened), base)
        expectPaths(allThreeReasons, accounts, claim(walletFingerprint, 84 or hardened, hardened, hardened, 0, 3).copyOf(6))
    }

    /** A response whose facts all hold gives a paired signature of the value its supplier returns, and the supplier runs once. */
    @Test
    fun aPairedSignatureIsMadeOnlyTogetherWithItsDecision() {
        val bytes = byteArrayOf(1, 2, 3)
        var runs = 0
        val verdict = PairedSignature.decide(answersThisRequest = true, signatureVerifies = true, signerIsPairedAccount = true) {
            runs++
            bytes
        }
        assertSame(bytes, assertIs<Verdict.Accepted<PairedSignature<ByteArray>>>(verdict).acceptance.value)
        assertEquals(1, runs)
    }

    /** A response with any fact that does not hold is refused with the island's reasons, and its value is never built. */
    @Test
    fun aRefusedResponseNeverBuildsItsValue() {
        for (facts in 0 until 7) {
            val answers = facts and 1 != 0
            val verifies = facts and 2 != 0
            val paired = facts and 4 != 0
            val verdict = PairedSignature.decide(answers, verifies, paired) { fail("the value of a refused response was built") }
            assertEquals(responseReasons(answers, verifies, paired), assertIs<Verdict.Refused>(verdict).reasons)
        }
    }

    /**
     * No function of [PairedSignature] or its companion takes an acceptance, a verdict or a paired signature made earlier, so no code can
     * pair a value with an acceptance that the island gave for other bytes. The only way to a [PairedSignature] is a decision on its facts.
     */
    @Test
    fun noFactoryPairsAValueWithAnAcceptanceMadeEarlier() {
        val carriers = classesOfThisFile().filter { it.simpleName.endsWith("Acceptance") } +
            listOf(Verdict::class.java, Verdict.Accepted::class.java, PairedSignature::class.java)
        assertTrue(RequestAcceptance::class.java in carriers)
        for (type in listOf(PairedSignature::class.java, PairedSignature.Companion::class.java)) {
            for (method in type.declaredMethods.filterNot { Modifier.isPrivate(it.modifiers) }) {
                val taken = method.parameterTypes.filter { parameter -> carriers.any { it.isAssignableFrom(parameter) } }
                assertTrue(taken.isEmpty(), "${type.name}.${method.name} takes $taken")
            }
        }
    }

    /**
     * Every declared constructor of every class in PairingAcceptance.kt is closed, the ones the compiler adds included. A token's constructor
     * is private, or is the accessor the compiler adds so that the companion can call the private one: synthetic, with the marker as its last
     * parameter, which source code cannot call. A [Verdict] wrapper's constructor is internal: it wraps a token and creates none. A second
     * assertion reads the classes of the file from the test classpath, so a class added to the file fails here until it is listed.
     */
    @Test
    fun everyDeclaredConstructorOfEveryAcceptanceClassIsClosed() {
        val tokens = listOf(
            RequestAcceptance::class.java,
            RequestAcceptance.Companion::class.java,
            PairedSignature::class.java,
            PairedSignature.Companion::class.java,
        )
        val wrappers = listOf(Verdict.Accepted::class, Verdict.Refused::class)
        val marker = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        fun isAccessor(constructor: Constructor<*>) = constructor.isSynthetic && constructor.parameterTypes.lastOrNull() == marker
        for (type in tokens) {
            assertTrue(type.declaredConstructors.isNotEmpty(), type.name)
            for (constructor in type.declaredConstructors) {
                assertTrue(Modifier.isPrivate(constructor.modifiers) || isAccessor(constructor), "$constructor")
            }
        }
        for (type in wrappers) {
            val kotlinVisibility = type.constructors.associate { it.javaConstructor to it.visibility }
            assertTrue(type.java.declaredConstructors.isNotEmpty(), type.java.name)
            for (constructor in type.java.declaredConstructors) {
                val visibility = kotlinVisibility[constructor]
                assertTrue(visibility == KVisibility.INTERNAL || visibility == KVisibility.PRIVATE || isAccessor(constructor), "$constructor")
            }
        }
        val listed = tokens.toSet() + wrappers.map { it.java }
        assertEquals(listed.map { it.name }.sorted(), classesOfThisFile().filterNot { it.isInterface }.map { it.name }.sorted())
    }

    /** The classes compiled from PairingAcceptance.kt, read from the test classpath by the SourceFile attribute of each class file. */
    private fun classesOfThisFile(): List<Class<*>> {
        val loader = checkNotNull(javaClass.classLoader)
        val folders = loader.getResources("app/airvault/core/islands").toList().filter { it.protocol == "file" }.map { File(it.toURI()) }
        val found = folders.flatMap { folder -> folder.listFiles { file -> file.name.endsWith(".class") }.orEmpty().toList() }
            .filter { sourceFileOf(it.readBytes()) == "PairingAcceptance.kt" }
            .map { Class.forName("app.airvault.core.islands." + it.name.removeSuffix(".class"), false, loader) }
        assertTrue(PairedSignature::class.java in found, "the classes of PairingAcceptance.kt were not found in $folders")
        return found
    }

    /** The SourceFile attribute of a class file (JVM specification 4.7.10), or null when it has none. */
    private fun sourceFileOf(bytes: ByteArray): String? {
        val input = DataInputStream(bytes.inputStream())
        input.skipBytes(8)
        val count = input.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count)
        var index = 1
        while (index < count) {
            when (val tag = input.readUnsignedByte()) {
                1 -> utf8[index] = input.readUTF()
                3, 4, 9, 10, 11, 12, 17, 18 -> input.skipBytes(4)
                5, 6 -> input.skipBytes(8).also { index++ }
                7, 8, 16, 19, 20 -> input.skipBytes(2)
                15 -> input.skipBytes(3)
                else -> error("constant pool tag $tag")
            }
            index++
        }
        input.skipBytes(6)
        input.skipBytes(2 * input.readUnsignedShort())
        repeat(2) {
            repeat(input.readUnsignedShort()) {
                input.skipBytes(6)
                repeat(input.readUnsignedShort()) {
                    input.skipBytes(2)
                    input.skipBytes(input.readInt())
                }
            }
        }
        repeat(input.readUnsignedShort()) {
            val name = utf8[input.readUnsignedShort()]
            val length = input.readInt()
            if (name == "SourceFile") return utf8[input.readUnsignedShort()]
            input.skipBytes(length)
        }
        return null
    }
}
