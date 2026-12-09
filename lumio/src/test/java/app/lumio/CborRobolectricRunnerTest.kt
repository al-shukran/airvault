package app.lumio

import kotlin.test.assertNotEquals
import org.junit.Test
import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.bytecode.InstrumentationConfiguration

/**
 * Robolectric reuses one sandbox for every test whose class loader configuration is equal, and that equality leaves out the packages not to
 * acquire. A configuration that differs from the plain runner's only in its doNotAcquirePackage rule is equal to it, so a test under
 * [CborRobolectricRunner] that ran after a plain Robolectric test in the same JVM got the plain sandbox, with the old cbor (issue #2994).
 */
class CborRobolectricRunnerTest {

    @Test
    fun itsSandboxIsNotThePlainRunners() {
        assertNotEquals(
            classLoaderConfig(RobolectricTestRunner(PairScanRefusalHoldTest::class.java)),
            classLoaderConfig(CborRobolectricRunner(PairScanRefusalHoldTest::class.java)),
        )
    }

    /** The configuration [runner] gives the sandbox of the animated-code test, read through the runner's own test methods. */
    private fun classLoaderConfig(runner: RobolectricTestRunner): InstrumentationConfiguration {
        val method = (protectedMethod("getChildren").invoke(runner) as List<*>)
            .filterIsInstance<FrameworkMethod>()
            .first { it.name == "aPartOfAnAnimatedCodeAfterARefusalClearsIt" }
        return protectedMethod("createClassLoaderConfig", FrameworkMethod::class.java).invoke(runner, method) as InstrumentationConfiguration
    }

    private fun protectedMethod(name: String, vararg types: Class<*>) =
        RobolectricTestRunner::class.java.getDeclaredMethod(name, *types).apply { isAccessible = true }
}
