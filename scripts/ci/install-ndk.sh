#!/usr/bin/env bash
# Installs the NDK of the release build from its pinned archive (#3826). The build and rebuild jobs of .github/workflows/release.yml
# run it before Gradle. The runner image's own copy of the NDK is replaced, so an image update cannot change the compiler that builds
# the native libraries of a signed APK: the archive must have the SHA-256 recorded here, or the job fails before Gradle runs.
#
# NDK_VERSION is the ndkVersion of app/build.gradle.kts and lumio/build.gradle.kts; scripts/ci/check-workflow-guards.sh fails a pull
# request where they differ. To change the NDK: download the new linux archive from https://dl.google.com/android/repository/, check
# its SHA-1 against the <checksum> of its ndk;<version> entry in repository2-3.xml there, and record its SHA-256 below.
#
# Environment: ANDROID_HOME (the SDK, set on the runner image), RUNNER_TEMP (scratch space). Optional: NDK_ZIP, an archive already
# downloaded (scripts/ci/selftest-guards.sh uses it; the hash is checked all the same).

set -euo pipefail

NDK_VERSION=29.0.14206865
NDK_ARCHIVE=android-ndk-r29-linux.zip
NDK_SHA256=4abbbcdc842f3d4879206e9695d52709603e52dd68d3c1fff04b3b5e7a308ecf

sdk=${ANDROID_HOME:?ANDROID_HOME is not set}
tmp=$(mktemp -d "${RUNNER_TEMP:?RUNNER_TEMP is not set}/ndk.XXXXXX")
trap 'rm -rf "$tmp"' EXIT

zip=${NDK_ZIP:-}
if [ -z "$zip" ]; then
    zip=$tmp/$NDK_ARCHIVE
    curl -fsSL --retry 3 -o "$zip" "https://dl.google.com/android/repository/$NDK_ARCHIVE"
fi
actual=$(sha256sum "$zip" | cut -d ' ' -f 1)
if [ "$actual" != "$NDK_SHA256" ]; then
    echo "::error::The NDK archive $NDK_ARCHIVE has SHA-256 $actual, not the $NDK_SHA256 that scripts/ci/install-ndk.sh records for NDK $NDK_VERSION."
    exit 1
fi

unzip -q "$zip" -d "$tmp/unpacked"
dirs=("$tmp"/unpacked/*)
revision=$(sed -n 's/^Pkg\.Revision = //p' "${dirs[0]}/source.properties" 2>/dev/null || true)
if [ "${#dirs[@]}" -ne 1 ] || [ "$revision" != "$NDK_VERSION" ]; then
    echo "::error::The NDK archive $NDK_ARCHIVE does not hold one NDK of revision $NDK_VERSION (found revision '$revision')."
    exit 1
fi
rm -rf "$sdk/ndk/$NDK_VERSION"
mkdir -p "$sdk/ndk"
mv "${dirs[0]}" "$sdk/ndk/$NDK_VERSION"
echo "Installed NDK $NDK_VERSION from $NDK_ARCHIVE (SHA-256 $NDK_SHA256) at $sdk/ndk/$NDK_VERSION"
