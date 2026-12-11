#!/usr/bin/env bash
# Exercise the merge decisions without connecting to Transifex.
set -euo pipefail
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
javac -d "$scratch" .github/scripts/TranslationDelta.java
cd "$scratch"
make_delta() {
    java -cp . TranslationDelta before.properties after.properties source.properties remote-source.properties remote.properties delta.properties "$@"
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

# onlytranslated can export an untranslated string as an empty property.
printf 'new=New\nfallback=Close anyway\nother=Hello\n' > source.properties
cp source.properties before-source.properties
cp source.properties tip-source.properties
cp source.properties remote-source.properties
printf 'fallback=Close anyway\nother=Guten Tag\n' > before.properties
printf 'new=Neu\nfallback=Trotzdem schliessen\nother=Hallo\n' > after.properties
cp after.properties tip-locale.properties
printf 'new=\nfallback=\nother=Guten Tag\n' > remote.properties
make_delta
grep -Fxq 'new=Neu' delta.properties
grep -Fxq 'fallback=Trotzdem schliessen' delta.properties
printf 'new=\nfallback=\nother=\n' > remote.properties
if make_delta; then echo "Expected an unreviewed empty-translation conflict" >&2; exit 1; fi

# The bounded replay fills an explicitly reviewed empty slot and preserves the
# exact divergent remote text, including whitespace. A stale decision must fail.
printf 'de.other=empty\nde.new=%s\n' "$(printf 'Schon da ' | shasum -a 256 | cut -d' ' -f1)" > reviewed.properties
printf 'new=Schon da \nfallback=\nother=\n' > remote.properties
make_delta reviewed.properties de
grep -Fxq 'other=Hallo' delta.properties
if grep -q '^new=' delta.properties; then exit 1; fi
printf 'new=Schon da \nfallback=Trotzdem schliessen\nother=Hallo\n' > remote.properties
make_delta reviewed.properties de
test ! -s delta.properties
for current in 'Schon da' '' 'Neu'; do
    printf 'new=%s\nfallback=\nother=\n' "$current" > remote.properties
    if make_delta reviewed.properties de; then echo "Expected changed preserved value to fail" >&2; exit 1; fi
done
printf 'new=Schon da \nfallback=\nother=Guten Tag\n' > remote.properties
if make_delta reviewed.properties de; then echo "Expected changed empty slot to fail" >&2; exit 1; fi
