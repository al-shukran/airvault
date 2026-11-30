#!/bin/sh
# Writes the Brotli pairing fixtures that PairReadBackPropertyTest reads (lumio/src/test/resources/pair-brotli).
#
# The fixtures are compressed with the repo's own Brotli encoder (app/src/main/cpp/brotli, the library behind Lensly's pairing export),
# built here for this host and called with the settings of BrotliEncoder.kt and brotli_jni.c: quality 11, window 22, generic mode.
# The fixture writer is the test writesThePairBrotliFixtures; it runs only when this script sets PAIR_BROTLI_FIXTURES and PAIR_BROTLI_HOST.
# Run this again after any change to the pairing generator or to the pairing codec's encoding. Needs cc and Gradle.
set -eu

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

cat > "$WORK/brotli-host.c" <<'EOF'
/* One-shot Brotli compression of stdin to stdout, with the settings of app/src/main/cpp/brotli_jni.c. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

#include <brotli/encode.h>

int main(void) {
    size_t cap = 1 << 16, length = 0;
    uint8_t *input = malloc(cap);
    if (input == NULL) return 1;
    for (;;) {
        if (length == cap) {
            cap *= 2;
            uint8_t *grown = realloc(input, cap);
            if (grown == NULL) return 1;
            input = grown;
        }
        size_t n = fread(input + length, 1, cap - length, stdin);
        if (n == 0) break;
        length += n;
    }
    size_t out_size = BrotliEncoderMaxCompressedSize(length);
    uint8_t *out = malloc(out_size);
    if (out == NULL) return 1;
    if (!BrotliEncoderCompress(11, 22, BROTLI_MODE_GENERIC, length, input, &out_size, out)) return 1;
    fwrite(out, 1, out_size, stdout);
    return 0;
}
EOF

cc -O2 -I "$ROOT/app/src/main/cpp/brotli/include" -o "$WORK/brotli-host" "$WORK/brotli-host.c" \
    "$ROOT"/app/src/main/cpp/brotli/common/*.c "$ROOT"/app/src/main/cpp/brotli/enc/*.c -lm

OUT="$ROOT/lumio/src/test/resources/pair-brotli"
rm -rf "$OUT"
cd "$ROOT"
PAIR_BROTLI_FIXTURES="$OUT" PAIR_BROTLI_HOST="$WORK/brotli-host" \
    ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}" \
    ./gradlew :lumio:testDebugUnitTest --rerun --tests 'app.lumio.pair.PairReadBackPropertyTest.writesThePairBrotliFixtures' \
    --no-daemon --max-workers=2

echo "wrote $(wc -l < "$OUT/seeds.txt" | tr -d ' ') fixtures to $OUT, $(du -sk "$OUT" | cut -f1) KB"
