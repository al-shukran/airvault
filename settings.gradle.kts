// Content filters: each group comes from the repository that hosts it. Google hosts the Android and AndroidX groups, and Maven Central
// hosts the rest. com.google.* is on both (Central has Guava, ZXing, protobuf and KSP), so both repositories may serve it.
val googleGroups = listOf("androidx(\\..*)?", "com\\.android(\\..*)?", "com\\.google(\\..*)?")
val centralExcludedGroups = listOf("androidx(\\..*)?", "com\\.android(\\..*)?")

pluginManagement {
    repositories {
        // pluginManagement is compiled on its own, so it cannot see the lists below; same filters, inline.
        google {
            content {
                includeGroupByRegex("androidx(\\..*)?")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google(\\..*)?")
            }
        }
        // Google's mirror of Maven Central: repo.maven.apache.org rate-limits CI runners (HTTP 429), and Gradle does not
        // fall back to the next repository on a 429. The artifacts are the same, and verification-metadata.xml pins them.
        maven {
            name = "MavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            content {
                excludeGroupByRegex("androidx(\\..*)?")
                excludeGroupByRegex("com\\.android(\\..*)?")
                // The Kotlin plugin markers are on Central and on the Portal, as different files. CI runners were served the
                // Portal's copy (the verification failures name the Portal), so the Portal is the one source for the markers, and
                // verification-metadata.xml pins its bytes. Kotlin's implementation jars still come from Central.
                excludeGroupByRegex("org\\.jetbrains\\.kotlin\\.(jvm|plugin\\..*)")
            }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content { googleGroups.forEach { includeGroupByRegex(it) } }
        }
        maven {
            name = "MavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            content { centralExcludedGroups.forEach { excludeGroupByRegex(it) } }
        }
    }
}

rootProject.name = "Lensly"
include(":app")
include(":lumio")
include(":shared")
include(":vault")
include(":vault-gate")
include(":lumio-gate")
include(":benchmark")
include(":tools:registry-pack")
include(":core:model")
include(":core:signer-api")
include(":core:wallet-api")
include(":core:conformance")
include(":core:islands")
include(":chains:algorand:common")
include(":chains:algorand:signer")
include(":chains:algorand:wallet")
include(":chains:bitcoin:common")
include(":chains:bitcoin:signer")
include(":chains:bitcoin:wallet")
include(":chains:evm:common")
include(":chains:evm:signer")
include(":chains:evm:wallet")
include(":chains:solana:common")
include(":abi")
include(":chains:solana:signer")
include(":chains:solana:wallet")
// The template is copied, never registered: it builds so that it stays compiling (docs/creating-airvault-apps.md, 2.5).
include(":chains:_template:common")
include(":chains:_template:signer")
include(":chains:_template:wallet")
