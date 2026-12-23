# Keep rules for the release build of :app (R8 full mode, proguard-android-optimize.txt, see app/build.gradle.kts).
# A rule is here only where R8 cannot see how the code is reached. The libraries that ship their own rules are not repeated:
# kotlinx-serialization (META-INF/com.android.tools/r8), the secp256k1 JNI wrapper and zxing-cpp (their proguard.txt), and
# Compose, Navigation and CameraX (consumer rules in their AARs).

# Native methods. The JNI library binds each method by its class and method name, so a class that declares a native method
# keeps both. In :app that is BrotliEncoder.encode, bound by Java_app_lensly_app_export_BrotliEncoder_encode in brotli_jni.c.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# The Bitcoin fee check calls the Rust islands (islands/) through JNI. The JNI symbol is built from the class and method names, and
# the init block loads the library, so R8 keeps the class with its name, its initializer and its native methods.
-keep class app.airvault.core.islands.Islands {
    *;
}

# web3j and bitcoin-kmp. Lensly uses their public API (org.web3j.crypto, org.web3j.utils, fr.acinq.bitcoin). The signing and key
# code of both is kept whole rather than traced: a class it loses would fail at sign time, where the launch smoke test does not reach.
-keep class org.web3j.crypto.** { *; }
-keep class org.web3j.utils.** { *; }
-keep class fr.acinq.bitcoin.** { *; }
-dontwarn org.web3j.**
-dontwarn fr.acinq.bitcoin.**

# hummingbird, the UR library, which ships no keep rules. Version 1.7.6 makes no reflective call: its UR types are reached through class
# literals (RegistryType) and getClass() comparisons, which R8 follows. The rule keeps the package, 64 classes, so a later R8 change or
# a reflective use cannot strip a UR type that a sign request needs.
-keep class com.sparrowwallet.hummingbird.** { *; }

# Logging. R8 removes the android.util.Log write calls (v, d, i, w, e, wtf, println) from the release build, and
# scripts/ci/check-release-dex-log.sh fails on a release DEX that still has one. Only android.util.Log is covered: System.out,
# System.err, printStackTrace, java.util.logging and native code can still write to logcat.
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
    public static *** wtf(...);
    public static *** println(...);
}
# R8 keeps a call whose result is read. CameraX ends a branch of two suspend lambdas with Log.d (PipeCameraPresenceSource), so the
# compiled code boxes the result and then drops it. With the value given, R8 removes those calls too.
-assumevalues class android.util.Log {
    public static int d(java.lang.String, java.lang.String) return 0;
}

# jackson 3 (web3j 6) references java.beans annotations that Android lacks.
-dontwarn java.beans.ConstructorProperties
-dontwarn java.beans.Transient
