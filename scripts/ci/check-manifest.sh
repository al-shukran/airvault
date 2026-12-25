#!/usr/bin/env bash
# Guard the merged manifests (docs/testing/guideline.md 1.8): debug and release for :app and :lumio.
# Libraries add permissions during the merge, so the checks run on the merged output.
#   :app (Lensly) is offline: no android.permission.INTERNET and no android.permission.ACCESS_NETWORK_STATE.
#   :lumio (the companion) is the one app that uses the network. It may request only the permissions on the allow-list below.
#   The release manifests of :app and :lumio export only the components on the allow-list in exported-components.txt (#4326).
#   Every merged manifest set android:allowBackup to exactly "false".
#   Cleartext HTTP is allowed only in a src/debug/ source set of any module. check-cleartext-sources.sh reads the sources, so no release build is needed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

# The permissions Lumio may request, listed in lumio-permissions.txt (the release workflow reads that file too, #4176). Any other permission in its merged manifest fails the check. USE_BIOMETRIC is the device
# credential prompt that the shared vault shows before its hardware key is used; it has no network access. POST_NOTIFICATIONS
# is the arrival notice of a send (#698); Lumio only posts it when the owner has allowed notifications. HIDE_OVERLAY_WINDOWS lets
# Lumio's window hide other apps' overlay windows (#3653); it grants no access to data or the network. app.lumio.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
# is AndroidX's own-package permission for unexported receivers; no other app can hold it.
LUMIO_ALLOWED_PERMISSIONS="$(grep -v '^#' "$ROOT/scripts/ci/lumio-permissions.txt" | tr '\n' ' ')"

# The components that the release manifests of :app and :lumio may export, listed in exported-components.txt (#4326). An exported
# component that a release manifest names and the list does not fails the check.
EXPORTED_COMPONENTS_LIST="$ROOT/scripts/ci/exported-components.txt"

# Prints every "<module> <component>" line of the exported components allow-list. Fails, naming each bad line, when the list is
# missing or has a line that is not "<module> <component> # <reason>" for module app or lumio.
allowed_exported_components() {
    if [ ! -f "$EXPORTED_COMPONENTS_LIST" ]; then
        echo "check-manifest: error: the exported components allow-list $EXPORTED_COMPONENTS_LIST is missing" >&2
        return 1
    fi
    awk '
        /^[ \t]*#/ || /^[ \t]*$/ { next }
        {
            line = $0
            hash = index(line, "#")
            spec = hash ? substr(line, 1, hash - 1) : line
            reason = hash ? substr(line, hash + 1) : ""
            gsub(/^[ \t]+|[ \t]+$/, "", spec)
            gsub(/^[ \t]+|[ \t]+$/, "", reason)
            n = split(spec, parts, /[ \t]+/)
            if (n != 2) {
                print "check-manifest: error: " FILENAME ":" NR ": expected \"<module> <component> # <reason>\"" > "/dev/stderr"
                bad = 1
                next
            }
            if (reason == "") {
                print "check-manifest: error: " FILENAME ":" NR ": the entry for " parts[1] " " parts[2] " has no reason after \"#\"" > "/dev/stderr"
                bad = 1
                next
            }
            if (parts[1] != "app" && parts[1] != "lumio") {
                print "check-manifest: error: " FILENAME ":" NR ": " parts[1] " is not app or lumio, the modules with a release manifest" > "/dev/stderr"
                bad = 1
                next
            }
            print parts[1] " " parts[2]
        }
        END { exit bad }
    ' "$EXPORTED_COMPONENTS_LIST"
}

# Prints the merged manifest of one module and variant (debug or release), or nothing. AGP has moved this intermediate before, so a search is the fallback.
merged_manifest() {
    local module="$1" variant="${2:-debug}"
    local task="process$(printf '%s' "${variant:0:1}" | tr '[:lower:]' '[:upper:]')${variant:1}MainManifest"
    local path="$ROOT/$module/build/intermediates/merged_manifest/$variant/$task/AndroidManifest.xml"
    if [ ! -f "$path" ]; then
        path="$(find "$ROOT/$module/build/intermediates" -type f -name AndroidManifest.xml -path "*merged_manifest*/$variant/*" 2>/dev/null | head -n 1 || true)"
    fi
    printf '%s' "$path"
}

# Prints every permission name that the merged manifest requests, whatever its prefix, one per line. Only <uses-permission> elements count. A
# component's android:permission attribute demands a permission from callers, so it is not a request, and it is skipped.
requested_permissions() {
    awk '
        /<uses-permission/ { inside = 1; text = "" }
        inside { text = text " " $0 }
        inside && />/ {
            inside = 0
            if (match(text, /android:name="[^"]*"/)) {
                name = substr(text, RSTART, RLENGTH)
                sub(/^android:name="/, "", name)
                sub(/"$/, "", name)
                print name
            }
        }
    ' "$1" | sort -u
}

# Prints the name of every component (activity, activity-alias, service, receiver, provider) that a merged manifest exports, one per line.
# With "dump" as $2, only the components that also name android.permission.DUMP.
exported_components() {
    awk -v need_dump="${2:-}" '
        /^[ \t]*<(activity|activity-alias|service|receiver|provider)([ \t]|$)/ { inside = 1; text = "" }
        inside { text = text " " $0 }
        inside && />/ {
            inside = 0
            if (text ~ /android:exported="true"/ && (need_dump != "dump" || text ~ /android:permission="android.permission.DUMP"/) && match(text, /android:name="[^"]*"/)) {
                name = substr(text, RSTART, RLENGTH)
                sub(/^android:name="/, "", name)
                sub(/"$/, "", name)
                print name
            }
        }
    ' "$1" | sort -u
}

# check_debug_exports <debug merged> <release merged> <allowed names> <module>: every component the debug manifest exports is exported in the
# release one too, or is an allowed debug entry that names android.permission.DUMP. Prints each failure; returns 1 on any failure.
check_debug_exports() {
    local debug="$1" release="$2" allowed="$3" module="$4" component release_exported dump_guarded status=0
    release_exported="$(exported_components "$release")"
    dump_guarded="$(exported_components "$debug" dump)"
    for component in $(exported_components "$debug"); do
        grep -qxF "$component" <<<"$release_exported" && continue
        case " $allowed " in
            *" $component "*)
                if ! grep -qxF "$component" <<<"$dump_guarded"; then
                    echo "check-manifest: error: $component is a debug entry of $module but does not name android.permission.DUMP ($debug)" >&2
                    status=1
                fi
                ;;
            *)
                echo "check-manifest: error: $component is exported in the debug manifest of $module but not in the release one ($debug)" >&2
                status=1
                ;;
        esac
    done
    return "$status"
}

# check_release_exports <release merged> <allowed module-component pairs> <module>: every component the release manifest exports is on the
# allow-list for the module. Prints each failure naming the component; returns 1 on any failure.
check_release_exports() {
    local release="$1" allowed="$2" module="$3" component status=0
    for component in $(exported_components "$release"); do
        grep -qxF "$module $component" <<<"$allowed" && continue
        echo "check-manifest: error: $component is exported in the release manifest of :$module but is not on the exported components allow-list ($EXPORTED_COMPONENTS_LIST)" >&2
        status=1
    done
    return "$status"
}

# android:allowBackup must be exactly "false". $1 is the merged manifest and $2 its module, for the message.
check_allow_backup() {
    if grep -q 'android:allowBackup="false"' "$1"; then
        return 0
    fi
    if grep -q 'android:allowBackup=' "$1"; then
        echo "check-manifest: error: android:allowBackup must be \"false\" in the merged manifest of $2" >&2
    else
        echo "check-manifest: error: android:allowBackup is missing in the merged manifest of $2; it must be set to \"false\"" >&2
    fi
    return 1
}

# Always run the tasks. Reusing whatever intermediate happens to be in a build directory can check a manifest built from older
# inputs and pass a change it never saw.
echo "check-manifest: building the merged manifests"
./gradlew --offline :app:processDebugMainManifest :app:processReleaseMainManifest :lumio:processDebugMainManifest :lumio:processReleaseMainManifest

MERGED="$(merged_manifest app)"
LUMIO_MERGED="$(merged_manifest lumio)"
LUMIO_RELEASE_MERGED="$(merged_manifest lumio release)"
APP_RELEASE_MERGED="$(merged_manifest app release)"

if [ -z "$MERGED" ] || [ ! -f "$MERGED" ]; then
    echo "check-manifest: error: merged debug manifest of :app not found under app/build/intermediates" >&2
    exit 1
fi
if [ -z "$LUMIO_MERGED" ] || [ ! -f "$LUMIO_MERGED" ]; then
    echo "check-manifest: error: merged debug manifest of :lumio not found under lumio/build/intermediates" >&2
    exit 1
fi
if [ -z "$LUMIO_RELEASE_MERGED" ] || [ ! -f "$LUMIO_RELEASE_MERGED" ]; then
    echo "check-manifest: error: merged release manifest of :lumio not found under lumio/build/intermediates" >&2
    exit 1
fi
if [ -z "$APP_RELEASE_MERGED" ] || [ ! -f "$APP_RELEASE_MERGED" ]; then
    echo "check-manifest: error: merged release manifest of :app not found under app/build/intermediates" >&2
    exit 1
fi

if ! ALLOWED_EXPORTED="$(allowed_exported_components)"; then
    exit 1
fi

status=0

echo "check-manifest: checking $MERGED"
for permission in android.permission.INTERNET android.permission.ACCESS_NETWORK_STATE; do
    if grep -q "\"$permission\"" "$MERGED"; then
        echo "check-manifest: error: $permission is declared in the merged manifest; Lensly is offline by design" >&2
        status=1
    fi
done
check_allow_backup "$MERGED" ":app" || status=1
check_release_exports "$APP_RELEASE_MERGED" "$ALLOWED_EXPORTED" app || status=1

for lumio_manifest in "$LUMIO_MERGED" "$LUMIO_RELEASE_MERGED"; do
    echo "check-manifest: checking $lumio_manifest"
    for permission in $(requested_permissions "$lumio_manifest"); do
        case " $LUMIO_ALLOWED_PERMISSIONS " in
            *" $permission "*) ;;
            *)
                echo "check-manifest: error: $permission is not on the allow-list for :lumio ($lumio_manifest)" >&2
                status=1
                ;;
        esac
    done
    check_allow_backup "$lumio_manifest" ":lumio ($lumio_manifest)" || status=1
done
check_release_exports "$LUMIO_RELEASE_MERGED" "$ALLOWED_EXPORTED" lumio || status=1

# A debug build exports no component that the release build does not export (#4175). The exceptions are the debug entries named here,
# each of which must also be guarded by android.permission.DUMP. The shell holds it and an ordinary app does not. A platform-signed app can
# hold it on an emulator (#1986), so app.lumio.DebugDemoActivity also asks for a ticket that only the shell can write.
check_debug_exports "$LUMIO_MERGED" "$LUMIO_RELEASE_MERGED" "app.lumio.DebugEntry app.lumio.DebugDemoActivity" ":lumio" || status=1
check_debug_exports "$MERGED" "$APP_RELEASE_MERGED" "app.lensly.DebugEntry app.lensly.ui.gate.GatePreviewActivity app.lensly.ui.wallet.WalletPreviewActivity" ":app" || status=1

echo "check-manifest: checking cleartext allowances in every module's src"
"$ROOT/scripts/ci/check-cleartext-sources.sh" "$ROOT" || status=1

if [ "$status" -ne 0 ]; then
    echo "check-manifest: failed" >&2
    exit 1
fi

echo "check-manifest: ok (:app has no network permissions; :lumio requests only allow-listed permissions in debug and release; allowBackup=false in all three; release exports only allow-listed components; cleartext only in src/debug/)"
