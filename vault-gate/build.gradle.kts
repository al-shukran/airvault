plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// The vault's gate (FS-655 property 3): VaultGate, the screens and ports that call the vault, and the Shred flow. It is the only main
// source set with :vault on its compile classpath, and it keeps :vault as `implementation`, so :app, which reaches the vault only
// through this module, cannot name Vault, wipeVault, FailureStore, FailureDelay or BiometricUnlock: the compiler refuses it. Packages
// stay app.lensly.*. Build types mirror :shared's, so each app variant matches the same one here.
android {
    namespace = "app.lensly.vaultgate"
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

    // testVaultGate, which the apps' tests build their gates with (src/testFixtures).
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
    // Storage, keys, UI kit: the gate builds on :shared, and :app reaches :shared through it as well.
    api(project(":shared"))
    // The vault itself. `implementation`, never `api`: a module that depends on this one does not get :vault on its compile classpath.
    implementation(project(":vault"))
    // The view models that keep a screen's running vault work across a rotation (#3596).
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // testVaultGate builds a gate around a vault that a test makes.
    testFixturesImplementation(project(":vault"))

    testImplementation(project(":vault"))
    testImplementation(testFixtures(project(":vault")))
    testImplementation(testFixtures(project(":shared")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.secp256k1.kmp.jni.jvm)
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:$junitJupiter")
    testRuntimeOnly(platform("org.junit:junit-bom:$junitJupiter"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Compose UI tests on Robolectric.
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
