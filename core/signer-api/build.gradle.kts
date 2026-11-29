import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Android modules that depend on this code compile to Java 21, so the pure-JVM chain modules do too.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    api(project(":core:model"))
    // The key-scope check is decided by the Rust island that :core:islands calls (islands/src/scope.rs).
    implementation(project(":core:islands"))
    // framesOf and the UR codecs expose the hummingbird UR type.
    api(libs.sparrowwallet.hummingbird)
    // Cbor.decode runs the canonical check of the islands (islands/src/cbor.rs) before it reads the item.
    implementation(project(":core:islands"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
