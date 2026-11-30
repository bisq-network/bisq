#!/usr/bin/env bash
# Exercise the merge decisions without connecting to Transifex.
set -euo pipefail
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
javac -d "$scratch" .github/scripts/TranslationDelta.java
cd "$scratch"
make_delta() {
    java -cp . TranslationDelta before.properties after.properties source.properties remote-source.properties remote.properties delta.properties
}

printf 'fallback=Close anyway\nreverted=Colour\nother=Hello\n' > source.properties
cp source.properties before-source.properties
cp source.properties tip-source.properties
cp source.properties remote-source.properties
printf 'fallback=Close anyway\nreverted=Alt\nother=Guten Tag\n' > before.properties
printf 'fallback=Trotzdem schliessen\nreverted=Neu\nother=Hallo\n' > after.properties
# The newer job processed a revert first. The older job may still upload
# the independent change and the first translation of the English fallback.
printf 'fallback=Trotzdem schliessen\nreverted=Alt\nother=Hallo\n' > tip-locale.properties
printf 'reverted=Alt\nother=Guten Tag\n' > remote.properties
make_delta
grep -Fxq 'fallback=Trotzdem schliessen' delta.properties
grep -Fxq 'other=Hallo' delta.properties
if grep -q '^reverted=' delta.properties; then exit 1; fi

# A missing online value is a conflict when Git previously held a translation.
printf 'reverted=Alt\n' > remote.properties
if make_delta; then echo "Expected a missing-translation conflict" >&2; exit 1; fi
# A translator working online owns any divergent value.
printf 'reverted=Alt\nother=Servus\n' > remote.properties
if make_delta; then echo "Expected a divergent-translation conflict" >&2; exit 1; fi
