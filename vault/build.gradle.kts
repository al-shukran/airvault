plugins {
    alias(libs.plugins.android.library)
}

// The vault (FS-655 property 3): the Vault, its failure state, biometric unlock and wipeVault, with no UI. Packages stay app.lensly.*.
// :shared does not depend on this module, so no :shared, core/*, chains/* or abi source can name a vault entry point, and :app reaches
// it only through :vault-gate, which keeps it off :app's compile classpath: the compiler refuses a name either way. Build types mirror
// :shared's, so each app variant matches the same one here.
android {
    namespace = "app.lensly.vault"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 31
    }

    buildTypes {
        // Matches the apps' benchmark build types by name, as :shared's does.
        create("benchmark")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // instrumentedVault, which the apps' tests build their vaults with (src/testFixtures).
    testFixtures {
        enable = true
    }

    testOptions {
        unitTests {
            // The Robolectric tests run against the merged resources.
            isIncludeAndroidResources = true
        }
    }
}

// The same JUnit Platform set-up as :shared's unit tests: Vintage runs the JUnit 4 tests.
val junitJupiter = "5.14.4"

tasks.withType<Test>().configureEach {
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
    useJUnitPlatform()
}

dependencies {
    // Storage, keys, UI kit: the vault builds on :shared, and the apps reach :shared through it as well.
    api(project(":shared"))
    // The erase decisions of the vault are made by the Rust island (islands/src/vault.rs).
    implementation(project(":core:islands"))

    testImplementation(testFixtures(project(":shared")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.secp256k1.kmp.jni.jvm)
    testImplementation(testFixtures(project(":chains:evm:signer")))
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:$junitJupiter")
    testRuntimeOnly(platform("org.junit:junit-bom:$junitJupiter"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Tests on Robolectric.
    testImplementation(libs.robolectric)
}
