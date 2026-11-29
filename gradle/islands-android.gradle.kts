// Packages the Rust islands (islands/, crate airvault-islands) into an Android application. :app and :lumio apply this script, so the
// build of the library is defined once. It builds the library for the two ABIs that the apps ship, with the NDK clang of the app's
// pinned ndkVersion, and copies the .so files into a generated jniLibs folder that the app's merge tasks read. Each app builds into
// its own cargo target directory, so two apps in one build never write the same output. The decision the library makes is proved
// in islands/src/fee.rs.
//
// AGP's types are not on this script's compile classpath, so the applying build sets two values from its android {} block before
// it applies this script: extra["islandsMinSdk"] (its minSdk) and extra["islandsNdkVersion"] (its ndkVersion). After applying it, the
// build adds extra["islandsJniLibs"] to its main source set, as the build files do.

val minSdk = (extra["islandsMinSdk"] as Int?) ?: error("The app sets no minSdk, so the islands have no API level to build for.")
val ndkVersion = (extra["islandsNdkVersion"] as String?) ?: error("The app pins no ndkVersion, so the islands have no NDK to link with.")

// AGP installs the NDK under the SDK it finds: local.properties' sdk.dir, else ANDROID_HOME, else ANDROID_SDK_ROOT, in that order.
val localProperties = java.util.Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.reader()?.use { load(it) }
}
val sdkDir = localProperties.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    ?: error("No Android SDK: set sdk.dir in local.properties, or ANDROID_HOME.")
val ndkDir = File(sdkDir, "ndk/$ndkVersion")

val hostTag = if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
val clangDir = File(ndkDir, "toolchains/llvm/prebuilt/$hostTag/bin")
val islandsSource = rootProject.fileTree("islands") { exclude("target/**") }
val cargoExecutable = File(System.getProperty("user.home"), ".cargo/bin/cargo").takeIf { it.exists() }?.absolutePath ?: "cargo"

// The Rust target triple of each Android ABI that the app ships (abiFilters in app/build.gradle.kts and lumio/build.gradle.kts).
val islandsAbis = linkedMapOf("aarch64-linux-android" to "arm64-v8a", "x86_64-linux-android" to "x86_64")
val islandsTargetDir = layout.buildDirectory.dir("islands-target").get().asFile
val generatedJniLibs = layout.buildDirectory.dir("generated/islands/jniLibs").get().asFile
extra["islandsJniLibs"] = generatedJniLibs

val cargoAndroidBuild = tasks.register<Exec>("cargoAndroidBuild") {
    group = "build"
    description = "Builds the Rust islands for the Android ABIs of the app, with the NDK clang of its pinned ndkVersion."
    // Checked when the library is built, not when the project is configured, so a build that needs no library runs without this NDK.
    // The action reads local copies, not this script's properties, because the configuration cache cannot store a script object.
    val ndk = ndkDir
    val version = ndkVersion
    doFirst { check(ndk.isDirectory) { "The NDK $version is not installed at $ndk." } }
    workingDir(rootProject.file("islands"))
    environment("CARGO_TARGET_DIR", islandsTargetDir.absolutePath)
    islandsAbis.keys.forEach { triple ->
        environment("CARGO_TARGET_${triple.uppercase().replace('-', '_')}_LINKER", File(clangDir, "$triple$minSdk-clang").absolutePath)
    }
    inputs.files(islandsSource)
    outputs.files(islandsAbis.keys.map { File(islandsTargetDir, "$it/release/libairvault_islands.so") })
    commandLine("sh", "-c", islandsAbis.keys.joinToString(" && ") { "\"$cargoExecutable\" build --release --locked --target $it" })
}

val copyIslandsJniLibs = tasks.register<Copy>("copyIslandsJniLibs") {
    dependsOn(cargoAndroidBuild)
    islandsAbis.forEach { (triple, abi) ->
        from(File(islandsTargetDir, "$triple/release")) {
            include("libairvault_islands.so")
            into(abi)
        }
    }
    into(generatedJniLibs)
}

tasks.matching { it.name.matches(Regex("merge.*JniLibFolders")) }.configureEach {
    dependsOn(copyIslandsJniLibs)
}
