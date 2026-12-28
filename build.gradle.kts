plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
    // OWASP dependency-check (guideline 1.8). Declared here so every module resolves one version,
    // and applied in :app and :lumio, the two apps that ship dependencies.
    id("org.owasp.dependencycheck") version "13.1.0" apply false
}

buildscript {
    configurations.classpath {
        resolutionStrategy {
            // Transitive pins for the plugin classpath only (buildscript), not the app. dependency-check
            // 13.0.0 pulls these vulnerable versions in; 13.0.0 is the newest release on Maven Central
            // (checked 2026-11-11, no 13.x or 14.x after it), so a plugin upgrade cannot clear them and
            // the patched line is pinned here. Alert numbers come from Dependabot's open list.
            force(
                // Alerts 28-34: dependency-check ships jackson 2.22.1; 2.22.3 is the first release outside
                // both the 2.22.x ranges and every older 2.18.x range. Forcing the BOM keeps
                // jackson-annotations, dataformat-yaml, datatype-jsr310 and module-blackbird aligned.
                "com.fasterxml.jackson:jackson-bom:2.23.1",
                "com.fasterxml.jackson.core:jackson-core:2.23.1",
                "com.fasterxml.jackson.core:jackson-databind:2.23.1",
                // Alert 24: arrives at 33.6.0-jre; 33.8.0 is the latest patched release.
                "com.google.guava:guava:33.8.0-jre",
                // Alerts 5, 13, 14: arrives at 1.80.2; 1.87 is the latest patched release.
                "org.bouncycastle:bcprov-jdk18on:1.87",
                "org.bouncycastle:bcpkix-jdk18on:1.87",
                // Alert 4: arrives at 0.9.5.
                "org.bitbucket.b_c:jose4j:0.9.7",
                // Alert 3: arrives at 2.0.6.
                "org.jdom:jdom2:2.0.6.1",
                // Alerts 25, 26, 35: arrives at 1.23.1, below every fixed line (1.14.2, 1.15.3, 1.23.2).
                "org.jsoup:jsoup:1.24.1",
                // Alert 36: arrives at 20260522; 20260719 is the fixed build.
                "org.json:json:20261213",
                // Alerts 1 and 2: arrives below the fixed lines 4.5.13 and 3.18.0. These pinned versions are the
                // latest patched releases, so an explicit pin keeps the classpath from dropping back.
                "org.apache.httpcomponents:httpclient:4.5.14",
                "org.apache.commons:commons-lang3:3.22.0",
            )
        }
    }
}

// FS-657: a chain module reaches only modules under chains/, core/ and abi/, so the key holders in :shared, :app and :lumio are never
// on its classpath and it cannot name them. Checked on Gradle's own dependency model, after every project is configured, so every way of
// declaring a dependency counts. Every configuration of a chain module is followed, then the non-test configurations of each module it
// reaches. scripts/ci/check-chains-dependencies.sh stays as the second net and lists the libraries.
gradle.projectsEvaluated {
    fun allowedForChains(path: String) = path.startsWith(":chains:") || path.startsWith(":core:") || path == ":abi"
    fun Project.projectDependencies(withTests: Boolean): List<String> = configurations
        .filter { withTests || !(it.name.startsWith("test") || it.name.startsWith("androidTest")) }
        .flatMap { configuration -> configuration.dependencies.withType<ProjectDependency>().map { it.path } }
        .distinct()
    rootProject.subprojects.filter { it.path.startsWith(":chains:") }.forEach { chain ->
        val reached = mutableSetOf<String>()
        val pending = ArrayDeque(chain.projectDependencies(withTests = true).map { it to chain.path })
        while (pending.isNotEmpty()) {
            val (path, via) = pending.removeFirst()
            if (!reached.add(path)) continue
            check(allowedForChains(path)) {
                "${chain.path} reaches $path through $via: a chain module may depend only on modules under chains/, core/ and abi/ (FS-657)"
            }
            pending += project(path).projectDependencies(withTests = false).map { it to path }
        }
    }
}

// FS-655: the vault is reached only through :vault-gate, and Lumio's through :lumio-gate. Checked like the chain rule above, on the
// non-test configurations of every module: only :vault-gate and :lumio-gate may depend on :vault, only :lumio may depend on :lumio-gate
// (its Reset wipes without a password), neither gate may expose :vault through an api bucket, and :shared, :core:*, :chains:*, :abi and
// :tools:* may not depend on :vault-gate. Test source sets are not checked: test setup builds real vaults.
// Every configuration counts, resolvable ones too, so a bucket that implementation extends cannot hide an edge (#2646). A non-test
// configuration may not ask for a variant of a module, by capability (testFixtures(project(":shared"))) or by configuration name: test fixtures are test code and may
// carry :vault, as those of :shared do. A module's edge to its own main code adds nothing; the unit-test and androidTest classpaths AGP
// derives (debugUnitTestCompileClasspath, ...) also list the module's own test fixtures, and they are test classpaths.
gradle.projectsEvaluated {
    fun mayNotReachVaultGate(path: String) = path == ":shared" || path == ":abi" || path.startsWith(":core:") ||
        path.startsWith(":chains:") || path.startsWith(":tools:")
    fun isAgpTestClasspath(name: String) = name.contains("UnitTest") || name.contains("AndroidTest")
    rootProject.subprojects.forEach { module ->
        module.configurations
            .filter { !(it.name.startsWith("test") || it.name.startsWith("androidTest")) }
            .forEach { configuration ->
                configuration.dependencies.withType<ProjectDependency>().forEach { dependency ->
                    val variant = dependency.requestedCapabilities.isNotEmpty() || dependency.targetConfiguration != null
                    if (dependency.path == module.path && (!variant || isAgpTestClasspath(configuration.name))) return@forEach
                    check(!variant) {
                        "${module.path} ${configuration.name} asks for a variant of ${dependency.path} (such as its test fixtures): test fixtures may carry :vault, so only test configurations may use them (FS-655)"
                    }
                    if (dependency.path == ":vault") {
                        check(module.path == ":vault-gate" || module.path == ":lumio-gate") {
                            "${module.path} ${configuration.name} depends on :vault: only :vault-gate and :lumio-gate may depend on the vault (FS-655)"
                        }
                        // A gate's api buckets (api, compileOnlyApi and variant buckets such as debugApi) would hand :vault to its users.
                        check(!(configuration.name == "api" || configuration.name.endsWith("Api"))) {
                            "${module.path} ${configuration.name} exposes :vault: a gate must use implementation so the vault stays off its users' classpath (FS-655)"
                        }
                    }
                    if (dependency.path == ":lumio-gate") {
                        check(module.path == ":lumio") {
                            "${module.path} ${configuration.name} depends on :lumio-gate: only :lumio may reach Reset Lumio, which wipes without a password (FS-655)"
                        }
                    }
                    if (dependency.path == ":vault-gate") {
                        check(!mayNotReachVaultGate(module.path)) {
                            "${module.path} ${configuration.name} depends on :vault-gate: :shared, :core:*, :chains:*, :abi and :tools:* may not reach the vault gate (FS-655)"
                        }
                    }
                }
            }
    }
}

// Alert 27: androidx.benchmark pulls wire-runtime 6.4.0 onto the app's benchmark androidTest classpath, not
// the shipped runtime. 6.4.5 is the first patched release; pin Wire 7.2.2, the latest release. wire has no entry on
// releaseRuntimeClasspath, so the app's shipped dependencies stay exactly as they are.
subprojects {
    configurations.configureEach {
        resolutionStrategy.force(
            "com.squareup.wire:wire-runtime:7.2.2",
            "com.squareup.wire:wire-runtime-jvm:7.2.2",
        )
    }
}

// Alerts 1, 2, 5, 13, 14, 24: AGP 9.5.2 resolves lint 32.5.2 into androidLintTool, and that classpath carries
// httpclient 4.5.6, commons-lang3 3.16.0, bcprov and bcpkix 1.80.2 and guava 33.4.0-jre. AGP fixes the lint version,
// so the libraries are pinned here. Only lint runs this classpath; no pinned library reaches the APK or the test APKs.
subprojects {
    configurations.matching { it.name == "androidLintTool" }.configureEach {
        resolutionStrategy.force(
            "org.apache.httpcomponents:httpclient:4.5.14",
            "org.apache.commons:commons-lang3:3.22.0",
            "org.bouncycastle:bcprov-jdk18on:1.87",
            "org.bouncycastle:bcpkix-jdk18on:1.87",
            "com.google.guava:guava:33.8.0-jre",
        )
    }
}

// FS-655 property 3b: an App Password is an OwnerPassword, whose private constructor only the in-app keyboard's taps reach. A private
// constructor that a companion or a lambda calls gets a public synthetic twin in the bytecode, and Kotlin code that suppresses
// INVISIBLE_REFERENCE compiles a call to that twin. Every Kotlin compilation therefore treats error suppression as an error, and refuses to
// run when a build file has changed that or turned warnings off. Java cannot name a synthetic constructor. Reflection stays residual R1.
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        val refuseErrorSuppression = "-Xwarning-level=ERROR_SUPPRESSION:error"
        compilerOptions.freeCompilerArgs.add(refuseErrorSuppression)
        val freeArgs = compilerOptions.freeCompilerArgs
        val warningsOff = compilerOptions.suppressWarnings
        val taskPath = path
        doFirst {
            val args = freeArgs.get().filter { "ERROR_SUPPRESSION" in it || it == "-nowarn" }
            check(args == listOf(refuseErrorSuppression) && !warningsOff.get()) {
                "$taskPath must compile with $refuseErrorSuppression and with warnings on (FS-655 property 3b); it has $args"
            }
        }
    }
}

// Robolectric runs offline. Robolectric 4.17 downloads the Android SDK jar of the API level a test runs at (sdk = 36 here) from
// Maven Central during the test, with no retry, and a failed download failed the CI run. Here the jar is a Gradle dependency:
// Gradle fetches it with its retries and keeps it in the Gradle user home, which the CI dependency cache holds, so the offline CI
// steps find it in the restored cache. robolectric.offline=true turns a missing jar into an error rather than a download.
// 16-robolectric-13921718-i7 is the sdk = 36 jar of Robolectric 4.17 (DefaultSdkProvider); a Robolectric upgrade moves it.
val robolectricSdk by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    robolectricSdk("org.robolectric:android-all-instrumented:16-robolectric-13921718-2-i7")
}

val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdk")

val syncRobolectricSdk by tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(robolectricSdkDir)
}

// Only the modules whose unit tests run on Robolectric depend on the jar, so a JVM-only test task never waits for it.
listOf("app", "lumio", "shared", "vault", "vault-gate").forEach { module ->
    project(":$module").tasks.withType<Test>().configureEach {
        dependsOn(syncRobolectricSdk)
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
    }
}

// -PskipScreenshotTests leaves the Roborazzi pixel tests (*ScreenshotTest) of :app and :lumio out of the unit-test run. The CI gate
// passes it (scripts/ci/run-step.sh unit): goldens come only from the Linux runner, and nightly.yml records them there.
val skipScreenshotTests = providers.gradleProperty("skipScreenshotTests").isPresent
if (skipScreenshotTests) {
    listOf("app", "lumio").forEach { module ->
        project(":$module").tasks.withType<Test>().configureEach {
            filter { excludeTestsMatching("*ScreenshotTest") }
        }
    }
}

// Lint analysis is cacheable. AGP leaves lintAnalyze tasks uncacheable, so every lint run re-analyzed the Android modules
// (about four minutes) with no source change. The analysis reads only the module's inputs, and the lint report task still
// fails the build on an error, so this only skips re-analysis. The outputs keep absolute paths, so an entry is valid on the
// same checkout path, which CI always uses.
subprojects {
    tasks.matching { it.name.startsWith("lintAnalyze") }.configureEach {
        outputs.cacheIf("lint analysis depends only on its inputs") { true }
    }
}

// The Bitcoin fee check is a Rust island (islands/, crate airvault-islands), proved with Kani in islands/src/fee.rs. The JVM unit
// tests load its host build, and every Test task of every project depends on it. The apps package their Android builds in their
// own build files (gradle/islands-android.gradle.kts). The build runs in islands/, where rust-toolchain.toml pins the toolchain:
// rustup reads the pin from the working directory, not from --manifest-path.
val islandsHostDir = file("islands/target/release").absolutePath
val islandsHostLibrary = file("islands/target/release/" + System.mapLibraryName("airvault_islands"))
val cargoExecutable = File(System.getProperty("user.home"), ".cargo/bin/cargo").takeIf { it.exists() }?.absolutePath ?: "cargo"

val cargoHostBuild by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the host library of the Rust islands, which the JVM unit tests load."
    workingDir("islands")
    inputs.files(fileTree("islands") { exclude("target/**") })
    outputs.file(islandsHostLibrary)
    commandLine(cargoExecutable, "build", "--release", "--locked")
}

subprojects {
    tasks.withType<Test>().configureEach {
        // A failed test prints its full stack trace in the CI log, not only the first frames.
        testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        dependsOn(cargoHostBuild)
        // The library is an input, so a change to the Rust code reruns the tests that call it, even when their Kotlin is unchanged.
        inputs.file(islandsHostLibrary)
        // The directory of the host library. Islands copies it per class loader (core/islands), so the JVM needs no java.library.path.
        systemProperty("airvault.islands.testLibDir", islandsHostDir)
    }
}

// Every Test task has a deadline, so a hung test fails its task with Gradle's timeout message instead of holding the build to the
// CI job limit (Decision (2026-12-29)). A module's deadline is its longest recorded successful run of its test task plus 50%, rounded
// up to the minute, and never under 10 minutes. A module with no such record gets 30 minutes.
allprojects {
    tasks.withType<Test>().configureEach {
        timeout = when (project.path) {
            ":lumio" -> java.time.Duration.ofMinutes(70)
            ":vault" -> java.time.Duration.ofMinutes(23)
            ":shared" -> java.time.Duration.ofMinutes(10)
            else -> java.time.Duration.ofMinutes(30)
        }
    }
}

// -PtestPart=1 or 2 runs half of the test classes of every module: each part is one leg of ci.yml's tests job. A class belongs to the
// part of the parity of the hash of its class-file path, so a class and its nested classes (Outer$Inner) stay together, and every class
// is in exactly one part. Without the property every test runs, as it does locally and in nightly.yml. The fuzz lane never sets it.
val testPart = providers.gradleProperty("testPart").orNull
if (testPart != null) {
    check(testPart == "1" || testPart == "2") { "-PtestPart must be 1 or 2, not '$testPart'" }
    // A local, not the script's property: the configuration cache cannot store a reference to the build script.
    val part = testPart.toInt()
    subprojects {
        tasks.withType<Test>().configureEach {
            // A module whose classes all belong to the other part discovers no test here, and that is correct: the other part runs them.
            failOnNoDiscoveredTests = false
            exclude { element ->
                val path = element.relativePath.pathString
                !element.isDirectory && path.endsWith(".class") &&
                    Math.floorMod(path.removeSuffix(".class").substringBefore('$').hashCode(), 2) + 1 != part
            }
        }
    }
}

// resolveAll resolves every resolvable configuration of every project and every buildscript classpath. That covers the
// robolectricSdk configuration above, which holds the Robolectric android-all jar the tests read. CI runs it online on a
// dependency-cache miss to fill the Gradle module cache; every other CI step runs with --offline against that cache, so a
// missing artifact fails by name instead of being fetched. See scripts/ci/run-step.sh.
// Each project resolves its own configurations in its own task: Gradle rejects resolving another project's configuration
// from a task. Not configuration-cache compatible: the task reads the project's configurations at execution time.
// AGP's per-variant classpaths (for example benchmarkCompileClasspath) match several variants when no artifact type is
// requested, so a bare resolve() cannot choose. The task that compiles against one requests its artifact type and resolves
// it, so only that ambiguity is skipped here; every other resolution failure still fails resolveAll.
fun Configuration.resolveForCache() {
    try {
        resolve()
    } catch (e: Exception) {
        val ambiguous = generateSequence(e as Throwable) { it.cause }
            .any { it.message?.contains("cannot choose between the following variants") == true }
        if (!ambiguous) throw e
        println("resolveAll: skipped $name, which needs an artifact type to pick its variant")
    }
}

allprojects {
    tasks.register("resolveConfigurations") {
        group = "help"
        description = "Resolves every configuration of this project and of its buildscript."
        notCompatibleWithConfigurationCache("reads the project's configurations at execution time")
        doLast {
            buildscript.configurations.toList().filter { it.isCanBeResolved }.forEach { it.resolveForCache() }
            // Resolving can add configurations to the container, so take snapshots until no new resolvable one appears.
            val done = mutableSetOf<String>()
            var pending = configurations.toList().filter { it.isCanBeResolved }
            while (pending.isNotEmpty()) {
                pending.forEach { it.resolveForCache(); done += it.name }
                pending = configurations.toList().filter { it.isCanBeResolved && it.name !in done }
            }
        }
    }
}

tasks.register("resolveAll") {
    group = "help"
    description = "Resolves every configuration of every project and buildscript, so later --offline builds find each artifact."
    notCompatibleWithConfigurationCache("resolves a detached configuration of the root project at execution time")
    dependsOn(rootProject.allprojects.map { it.path.trimEnd(':') + ":resolveConfigurations" })
    doLast {
        // AGP runs aapt2 from a detached configuration that no project lists, and the configuration cache stores that task input,
        // so the artifact must be cached. CI runs linux; a build on macOS runs osx. The aapt2 version follows the AGP version in
        // gradle/libs.versions.toml; the build number is the one AGP ships with (16666295 for AGP 9.5.x).
        val aapt2Version = "${libs.versions.agp.get()}-16666295"
        listOf("linux", "osx").forEach { platform ->
            configurations.detachedConfiguration(dependencies.create("com.android.tools.build:aapt2:$aapt2Version:$platform")).resolve()
        }
    }
}
