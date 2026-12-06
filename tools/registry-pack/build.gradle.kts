plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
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
