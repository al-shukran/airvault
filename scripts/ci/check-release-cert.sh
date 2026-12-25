#!/usr/bin/env bash
# Checks the output of `apksigner verify --verbose --print-certs-pem --min-sdk-version 24 <apk>` from stdin and prints the SHA-256
# digest of the APK's sole signing certificate. It reads the scheme results and signer count only from the lines before the first
# signer detail, and hashes the DER bytes of the one PEM certificate block printed by apksigner. It never reads a certificate
# SHA-256 digest line from apksigner's free-form signer text: a certificate subject (DN) can contain raw newlines and inject fake
# digest lines there (GHSA-4f29-vvrj-jc8w).
#
# Requires the v2 and v3 schemes, no v3.1 or v3.2 rotation/hybrid signing, one signer and exactly one PEM certificate block. Then it
# compares the digest with the tagged app's pinned EXPECTED_CERT_SHA256_LENSLY or EXPECTED_CERT_SHA256_LUMIO and fails on any difference.
#
# Usage: scripts/ci/check-release-cert.sh <app> <apk> < apksigner-verify-output
set -euo pipefail

app=${1:?usage: check-release-cert.sh <app> <apk>}
apk=${2:?usage: check-release-cert.sh <app> <apk>}
verify=$(cat)

if ! header=$(awk '{ print } /^Number of signers: / { found = 1; exit } END { if (!found) exit 1 }' <<<"$verify"); then
    echo "::error::apksigner printed no signer count for $apk." >&2
    exit 1
fi
v2=$(grep -E '^Verified using v2 scheme ' <<<"$header" || true)
if [ "$v2" != "Verified using v2 scheme (APK Signature Scheme v2): true" ]; then
    echo "::error::$apk is not signed with the v2 scheme." >&2
    exit 1
fi
v3=$(grep -E '^Verified using v3 scheme ' <<<"$header" || true)
if [ "$v3" != "Verified using v3 scheme (APK Signature Scheme v3): true" ]; then
    echo "::error::$apk is not signed with the v3 scheme." >&2
    exit 1
fi
if grep -Eq '^Verified using v3\.1 scheme .*: true$' <<<"$header"; then
    echo "::error::$apk uses APK Signature Scheme v3.1 key rotation; a release must be signed directly by its pinned certificate." >&2
    exit 1
fi
if grep -Eq '^Verified using v3\.2 scheme .*: true$' <<<"$header"; then
    echo "::error::$apk uses APK Signature Scheme v3.2 key rotation or hybrid signing; a release must be signed directly by its pinned certificate." >&2
    exit 1
fi
signers=$(grep -E '^Number of signers: ' <<<"$header" || true)
if [ "$signers" != "Number of signers: 1" ]; then
    echo "::error::apksigner reported no single signer for $apk." >&2
    exit 1
fi
begin=$(grep -c '^-----BEGIN CERTIFICATE-----$' <<<"$verify" || true)
end=$(grep -c '^-----END CERTIFICATE-----$' <<<"$verify" || true)
if [ "$begin" -ne 1 ] || [ "$end" -ne 1 ]; then
    echo "::error::apksigner printed $begin certificate block(s) and $end end marker(s) for $apk, not one; a rotated or multiple-signed APK is refused." >&2
    exit 1
fi
pem=$(sed -n '/^-----BEGIN CERTIFICATE-----$/,/^-----END CERTIFICATE-----$/p' <<<"$verify")
body=$(sed '1d;$d' <<<"$pem")
if [ -z "$body" ] || grep -Evq '^[A-Za-z0-9+/=]+$' <<<"$body"; then
    echo "::error::apksigner printed an invalid certificate block for $apk." >&2
    exit 1
fi
if ! cert=$(base64 --decode <<<"$body" | sha256sum | cut -d ' ' -f 1); then
    echo "::error::apksigner printed a certificate block that is not valid base64 for $apk." >&2
    exit 1
fi
if ! [[ $cert =~ ^[0-9a-f]{64}$ ]]; then
    echo "::error::The signing certificate of $apk did not hash to a SHA-256 digest." >&2
    exit 1
fi
case "$app" in
    lensly) expected=${EXPECTED_CERT_SHA256_LENSLY:-} ;;
    lumio) expected=${EXPECTED_CERT_SHA256_LUMIO:-} ;;
    *) echo "::error::No pinned signing certificate is defined for app '$app'." >&2; exit 1 ;;
esac
if [ -z "$expected" ]; then
    echo "::error::EXPECTED_CERT_SHA256_${app^^} is empty; cannot check the signing certificate of $apk." >&2
    exit 1
fi
if [ "$cert" != "$expected" ]; then
    echo "::error::apksigner reported certificate SHA-256 $cert for $apk, not the pinned $app signing certificate $expected." >&2
    exit 1
fi
printf '%s\n' "$cert"
