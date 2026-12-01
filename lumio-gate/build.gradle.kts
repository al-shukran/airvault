plugins {
    alias(libs.plugins.android.library)
}

// Lumio's way to its vault (FS-655 property 3): the gate Lumio builds around its vault, and Reset Lumio, which wipes the vault with no
// password because the owner confirmed it on the Reset screen. It keeps :vault as `implementation`, so :lumio, which reaches the vault
// only through this module and :vault-gate, cannot name Vault, wipeVault, FailureStore, FailureDelay or BiometricUnlock. Only :lumio may
// depend on this module (the root build.gradle.kts checks it), so :app cannot reach the password-free reset: the compiler refuses the
// name. Build types mirror :shared's, so each app variant matches the same one here.
android {
    namespace = "app.lumio.gate"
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
}

dependencies {
    // VaultGate, which LumioGate hands to Lumio.
    api(project(":vault-gate"))
    // The vault itself. `implementation`, never `api`: :lumio does not get :vault on its compile classpath.
    implementation(project(":vault"))
}
