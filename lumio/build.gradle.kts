plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
    id("org.owasp.dependencycheck")
}

// The version code is the number of commits on HEAD, as in :app: each build from the same history is newer than the one before, so an
// update cannot roll the app back to an older code. A build outside git keeps the code 1.
val gitCommitCount = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().toIntOrNull() ?: 1 }

// Lumio, the companion app. It shares the camera cover, the gate and the theme with Lensly through :shared, and it has its own manifest,
// navigation and Home. It holds no key material. The network permission is its own: check-manifest.sh holds its manifest to an allow-list.
android {
    namespace = "app.lumio"
    // okhttp 5.5.1 needs API 37, and Compose 1.13 needs API 37.1. targetSdk stays 36.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    // The NDK of the Rust islands (islands/), the same pin as :app, so both apps build the library with one toolchain.
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "app.lumio"
        minSdk = 31
        targetSdk = 36
        versionCode = gitCommitCount.get()
        versionName = "2.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The same ABIs as :app. Phones are arm64-v8a, and x86_64 covers the x86 emulators.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            // R8 minifies and optimizes the release build, and resource shrinking drops the resources no code path reaches.
            // proguard-rules.pro holds the keep rules, each with the reason it is needed.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }

        // Release's code for the emulator's jank and smoke checks: the same R8 build, signed with the debug key so a device can
        // install it. It is not debuggable, so its timings are release's. Its debug exemptions (FLAG_SECURE, the debugHidden extra)
        // apply on an emulator only, through BuildConfig.BENCHMARK in :shared. A phone running it is secure, as release is.
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            // :shared brings the same jars as :app, so the same META-INF files collide and are excluded the same way.
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module",
                "META-INF/versions/9/module-info.class",
            )
            // web3j's EIP-4844 blob code ships jc-kzg-4844's desktop libraries and a 800 KB trusted setup. Neither app builds
            // blob transactions or loads that code, so the files stay out of the APK.
            excludes += setOf("ethereum/ckzg4844/**", "trusted_setup.txt")
            // jffi (a jnr dependency) ships desktop natives under jni/ for Darwin, Windows, AIX, Linux and the BSDs. Android
            // loads native code only from lib/<abi>/, so the jni/ entries stay out of the APK.
            excludes += setOf("jni/**")
            // DISCLAIMER is shipped by two tuweni jars (both pulled in by web3j); keep one copy.
            pickFirsts += setOf("META-INF/DISCLAIMER", "META-INF/FastDoubleParser-LICENSE", "META-INF/FastDoubleParser-NOTICE", "META-INF/FastDoubleParser-ThirdParty-LICENSE")
        }
    }

    testOptions {
        unitTests {
            // Robolectric renders Compose screens from the merged resources (fonts, themes).
            isIncludeAndroidResources = true
            // The request log calls android.util.Log, which the plain JVM tests read as its defaults.
            isReturnDefaultValues = true
            // SafeVersionFileTest reads this file. As an input, a change to it alone runs the tests again instead of reusing a result.
            all { test -> test.inputs.file(rootProject.file("security/lensly-safe-version.lsv")).withPathSensitivity(PathSensitivity.NONE) }
        }
    }
}

// The Rust islands (islands/) behind the Bitcoin fee check: built with the app's minSdk and NDK, and packaged into its jniLibs. The
// script holds the build; these lines pass it the two values of this android block and add its generated jniLibs folder.
extra["islandsMinSdk"] = android.defaultConfig.minSdk
extra["islandsNdkVersion"] = android.ndkVersion
apply(from = rootProject.file("gradle/islands-android.gradle.kts"))
android.sourceSets["main"].jniLibs.srcDir(extra["islandsJniLibs"] as File)

// Screenshot tests write PNGs here, and they are committed. Record with :lumio:recordRoborazziDebug;
// check against the committed PNGs with :lumio:verifyRoborazziDebug.
roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

val junitJupiter = "5.14.4"

// Robolectric reads FileDescriptor state through jdk.internal.access, which the JDK does not export to unnamed modules. The same
// export as :app and :shared lets Robolectric start on the JDK this project builds with.
tasks.withType<Test>().configureEach {
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
    useJUnitPlatform()
    // Screens print times in the system zone (clockOf), so a render and a golden depend on the host's zone unless the tests pin it: a Mac in
    // Asia/Kolkata drew 19:32 where the frames and CI (UTC) have 14:02. Pinned here, every host renders the same screens.
    systemProperty("user.timezone", "UTC")
}

// OWASP dependency-check (guideline 1.8), run by the nightly workflow only, as in :app. Lumio ships its own runtime
// dependencies (OkHttp, Room, lifecycle-process, the chain wallets), so it is scanned on its own runtime classpath.
dependencyCheck {
    // Fail on a high-severity finding, CVSS 7.0 and above, as in :app.
    getFailBuildOnCVSS().set(7.0f)
    // Scan what ships: Lumio's runtime classpath.
    getScanConfigurations().set(listOf("releaseRuntimeClasspath"))
    // The same reviewed suppressions as :app (app/owasp-suppressions.xml), and Lumio's own (lumio/owasp-suppressions.xml).
    getSuppressionFiles().set(listOf(rootProject.file("app/owasp-suppressions.xml").absolutePath, file("owasp-suppressions.xml").absolutePath))
    // The NVD key is read from the environment, never from the repo (see :app).
    getNvd().getApiKey().set(providers.environmentVariable("NVD_API_KEY").orElse(""))
    // An Android APK is a zip of dex files, not a .NET assembly (see :app).
    getAnalyzers().getAssemblyEnabled().set(false)
    // The nightly passes -PowaspAutoUpdate=false after its own dependencyCheckUpdate step (see :app).
    getAutoUpdate().set((findProperty("owaspAutoUpdate") as String?)?.toBoolean() ?: true)
}

dependencies {
    implementation(project(":shared"))
    // VaultGate and the gate screens.
    implementation(project(":vault-gate"))
    // Lumio's vault and Reset Lumio. :vault is on neither module's api, so Lumio's main code cannot name the vault (FS-655 property 3).
    implementation(project(":lumio-gate"))
    implementation(project(":core:islands"))

    // Chain apps compiled into Lumio: each chain's wallet module is one dependency here.
    implementation(project(":chains:algorand:wallet"))
    implementation(project(":chains:bitcoin:wallet"))
    implementation(project(":chains:solana:wallet"))
    implementation(project(":chains:evm:wallet"))

    // The Esplora client reads JSON with the kotlinx.serialization library that :shared already ships in the APK.
    implementation(libs.kotlinx.serialization.json)

    // Balances and nonces come from a public JSON-RPC endpoint over HTTPS. :shared excludes web3j's OkHttp, so this declaration is the only one in the APK.
    implementation(libs.okhttp)

    // The in-app browser asks the installed WebView to delete its browsing data.
    implementation(libs.androidx.webkit)

    // The arrival notice posts only while the app is in the background, which ProcessLifecycleOwner tells.
    implementation(libs.androidx.lifecycle.process)
    // The view models that keep a password page's running vault work across a rotation (#3602).
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // The cache and the scan queue are one Room database in the app's private storage. Room's processor runs through KSP.
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    constraints {
        // Alert 24: room-compiler-processing 2.8.5 brings guava 33.2.1-jre into the KSP processor classpath. The floor
        // applies to that classpath only; no processor code reaches the APK.
        ksp("com.google.guava:guava:33.7.2-jre") { because("Dependabot alert 24") }
    }

    // The pairing codes are read as UR and Bitcoin key types, the same libraries :shared reads them with.
    implementation(libs.sparrowwallet.hummingbird)
    implementation(libs.bitcoin.kmp)

    // Unit tests on Robolectric. The JUnit 4 tests run on the Vintage engine, as they do in :app.
    testImplementation(testFixtures(project(":shared")))
    // testVaultGate: the gate fixture. The tests build real vaults, so they name the vault itself.
    testImplementation(testFixtures(project(":vault-gate")))
    // Lumio110FailureState: the failure-state records that Lumio 1.1.0 wrote (#2229).
    testImplementation(testFixtures(project(":vault")))
    testImplementation(project(":vault"))
    // Keys on the JVM need the native secp256k1 that :shared's own unit tests load.
    testImplementation(libs.secp256k1.kmp.jni.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)

    // The Esplora tests answer from a local MockWebServer, never from the network.
    testImplementation(libs.okhttp.mockwebserver3)
    // The Algorand send tests sign with a test key, the Ed25519 that :shared uses (its own classpath stays as it is).
    testImplementation(libs.bouncycastle.bcprov.jdk18on)
    // The command that signs the safe-version list, run against Lumio's reader.
    testImplementation(project(":tools:registry-pack"))
    // The scheduler and cache tests run in virtual time.
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // The goldens of the screens: Roborazzi captures from the same Robolectric compose rule as the behaviour tests.
    testImplementation(libs.zxing.core)
    testImplementation(libs.roborazzi.core)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.robolectric)
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:$junitJupiter")
    testRuntimeOnly(platform("org.junit:junit-bom:$junitJupiter"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Device tests of the database on the phone's own SQLite (LumioDatabaseUpgradeDeviceTest).
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
