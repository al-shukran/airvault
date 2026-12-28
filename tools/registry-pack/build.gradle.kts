import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

// The test depends on :abi, an Android module compiled to Java 21.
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
    // Ed25519 signing and verification, the same library the app verifies with.
    implementation(libs.bouncycastle.bcprov.jdk18on)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    // Test only: the comparison test checks AbiSyntax against the application's parser. The signing tool itself does not run it.
    testImplementation(project(":abi"))
}

application {
    mainClass.set("app.lensly.tools.registrypack.MainKt")
}

// CLI paths are relative to the repository root, not to this module.
tasks.named<JavaExec>("run") {
    workingDir = rootDir
}
