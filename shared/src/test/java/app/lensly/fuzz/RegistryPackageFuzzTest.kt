package app.lensly.fuzz

import app.lensly.core.registry.update.PackageFormat
import app.lensly.core.registry.update.RegistryUpdateException
import app.lensly.core.registry.update.TestPackages
import com.code_intelligence.jazzer.junit.FuzzTest
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.provider.MethodSource

/**
 * The registry package reader. A package it refuses throws [RegistryUpdateException], so any other exception fails the run. When the first
 * byte of the input is odd, the rest is signed with a test key first, so the fuzzer reaches the payload checks behind the signature.
 */
class RegistryPackageFuzzTest {

    @MethodSource("seeds")  // Jazzer requires @FuzzTest to be the last annotation on the method.
    @FuzzTest(maxDuration = "15m")
    fun packageReadRefusesOnlyWithItsException(bytes: ByteArray) {
        run(bytes)
    }

    @Test
    fun everySeedIsRead() {
        seeds().forEachIndexed { index, seed -> assertTrue(run(seed), "seed $index") }
    }

    companion object {
        private fun run(input: ByteArray): Boolean {
            if (input.isEmpty()) return false
            val rest = input.copyOfRange(1, input.size)
            val bytes = if (input[0].toInt() and 1 == 1) TestPackages.signedBytes(rest) else rest
            return try {
                PackageFormat.read(bytes, TestPackages.TRUSTED)
                true
            } catch (e: RegistryUpdateException) {
                false
            }
        }

        @JvmStatic
        fun seeds(): List<ByteArray> = listOf(
            byteArrayOf(0) + TestPackages.signed(TestPackages.payload()),
            byteArrayOf(1) + TestPackages.payload().toByteArray(),
        )
    }
}
