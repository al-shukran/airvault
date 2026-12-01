plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// The vault (FS-655 property 3): the Vault, its failure state, biometric unlock, wipeVault, VaultGate and the screens and ports that
// call the vault. Packages stay app.lensly.*. :shared does not depend on this module, so no :shared, core/*, chains/* or abi source
// can name a vault entry point: the compiler refuses it. Build types mirror :shared's, so each app variant matches the same one here.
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

    buildFeatures {
        compose = true
    }

    // instrumentedVault, which the apps' tests build their vaults with (src/testFixtures).
    testFixtures {
        enable = true
    }

    testOptions {
        unitTests {
            // Robolectric renders Compose screens from the merged resources (fonts, themes).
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
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    testImplementation(testFixtures(project(":shared")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.secp256k1.kmp.jni.jvm)
    testImplementation(testFixtures(project(":chains:evm:signer")))
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:$junitJupiter")
    testRuntimeOnly(platform("org.junit:junit-bom:$junitJupiter"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Compose UI tests on Robolectric.
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
