import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    // src/testFixtures holds Secp256k1, a test-only raw-key signer that this module's tests and :shared's tests both use. It never ships.
    id("java-test-fixtures")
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
    api(project(":core:signer-api"))
    api(project(":chains:evm:common"))
    api(project(":abi"))
    // The step coverage check is decided by the Rust island that :core:islands calls (islands/src/steps.rs).
    implementation(project(":core:islands"))
    // Keccak-256, EIP-55 checksums and the ABI-free helpers of the transaction and typed data codecs come from web3j's crypto module.
    implementation(libs.web3j.crypto) {
        // tuweni-bytes (via web3j crypto) declares org.connid and kotlin-stdlib-jdk8 1.8.21 for nothing it runs here. The jdk7/jdk8
        // stdlib split has been empty since Kotlin 1.8, and resolving its 1.8.21 jar intermittently failed CI ("Could not find").
        exclude(group = "org.connid")
        exclude(group = "io.vertx")
        exclude(group = "io.netty")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
    }
    // Secp256k1 in src/testFixtures signs with web3j's ECKeyPair, so the fixtures compile against the same crypto module and the same excludes.
    testFixturesImplementation(libs.web3j.crypto) {
        exclude(group = "org.connid")
        exclude(group = "io.vertx")
        exclude(group = "io.netty")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
    }
    // The registry's catalog entries are @Serializable, so the serialization plugin runs here as well as in :shared.
    implementation(libs.kotlinx.serialization.json)
    // The pins :shared holds for web3j's transitive libraries (Dependabot alerts 37-39). They keep this module on the
    // artifacts the verification metadata lists.
    constraints {
        implementation(libs.bouncycastle.bcprov.jdk18on)
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}

// RouterOracleGeneratorTest writes the generated router oracle cases only when run with -DrouterOracle.generate=<path>. Gradle keeps
// -D options in its own JVM, so the path is handed to the test JVM here; without it the test is skipped.
providers.systemProperty("routerOracle.generate").orNull?.let { path ->
    tasks.test { systemProperty("routerOracle.generate", path) }
}
