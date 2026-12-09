package app.lumio

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.bytecode.InstrumentationConfiguration

/**
 * Robolectric's runner, with the sandbox loading co.nstant.in.cbor from the test classpath. The android-all jars of SDK 14 to 17 ship their own copy
 * of that package, and the sandbox would load it in place of cbor 0.9, which hummingbird uses. Hummingbird's fountain decoder calls
 * CborDecoder.setMaxPreallocationSize, which only cbor 0.9 has, so a multi-part code read under the plain runner throws NoSuchMethodError (issue #2986).
 * A test that reads a frame of an animated code runs with this runner. Robolectric reuses a sandbox whose configuration equals this one, and the package
 * list is not part of that comparison, so a plain test that ran first in the same JVM would hand over its sandbox; the class excluded by name makes the
 * configuration differ (issue #3009).
 */
class CborRobolectricRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
            .doNotAcquirePackage("co.nstant.in.cbor.")
            .doNotAcquireClass("co.nstant.in.cbor.CborDecoder")
            .build()
}
