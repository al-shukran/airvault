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
    // The coverage check of a review is decided by the Rust island that :core:islands calls (islands/src/coverage.rs).
    implementation(project(":core:islands"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
