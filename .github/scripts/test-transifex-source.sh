#!/usr/bin/env bash
# Replay push ranges against a local Git remote and a filesystem-backed tx stub.
set -euo pipefail
project=$(git rev-parse --show-toplevel)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
git init -q --bare "$scratch/origin"
git init -q -b master "$scratch/repo"
cd "$scratch/repo"
git config user.name Fixture
git config user.email fixture@example.invalid
git config commit.gpgsign false
git remote add origin "$scratch/origin"
i18n=core/src/main/resources/i18n
mkdir -p "$i18n" core/.tx .github/scripts "$scratch/bin" "$scratch/online"
cp "$project/core/.tx/config" core/.tx/
cp "$project/.github/scripts/"{TranslationDelta.java,sync-transifex.sh} .github/scripts/
export TX_FIXTURE="$scratch/online" TX_TOKEN=fixture PATH="$scratch/bin:$PATH"
cat > "$scratch/bin/tx" <<'CLI'
#!/usr/bin/env bash
set -euo pipefail
verb=$1
shift
locale=en
kind=
while (($#)); do
    case "$1" in
        -s|-t) kind=$1; shift ;;
        -r) test "$2" = bisq-desktop.displaystringsproperties; shift 2 ;;
        -l) locale=$2; shift 2 ;;
        -f) shift ;;
        -m) test "$2" = onlytranslated; shift 2 ;;
        *) exit 2 ;;
    esac
done
dir=translations/bisq-desktop.displaystringsproperties
mkdir -p "$dir"
if [[ "$verb" == pull ]]; then
    cp "$TX_FIXTURE/$locale.properties" "$dir/$locale.properties"
elif [[ "$verb" == push ]]; then
    echo "$kind $locale" >> "$TX_FIXTURE/uploads"
    if [[ "${DROP_SOURCE:-}" != yes || "$kind" != -s ]]; then
        cp "$dir/$locale.properties" "$TX_FIXTURE/$locale.properties"
    fi
else
    exit 2
fi
CLI
chmod +x "$scratch/bin/tx"
src=$i18n/displayStrings.properties
de=$i18n/displayStrings_de.properties
printf 'action=Close\n' > "$src"
printf 'action=Schließen\n' > "$de"
cp "$src" "$TX_FIXTURE/en.properties"
cp "$de" "$TX_FIXTURE/de.properties"
git add .
git commit -qm base
base=$(git rev-parse HEAD)
printf 'action=Close now\n' > "$src"
git commit -qam source
source_commit=$(git rev-parse HEAD)
git push -q origin master
run_sync() { bash .github/scripts/sync-transifex.sh "$1"; }
run_sync "$base"
cmp "$src" "$TX_FIXTURE/en.properties"
test "$(cat "$TX_FIXTURE/uploads")" = '-s en'
# Equivalent Java properties with different file formatting need no second push.
printf '# Reordered by Transifex\naction : Close now\n' > "$TX_FIXTURE/en.properties"
run_sync "$base"
test "$(cat "$TX_FIXTURE/uploads")" = '-s en'

printf 'action=Done\n' > "$src"
printf 'action=Fertig\n' > "$de"
git commit -qam mixed
mixed=$(git rev-parse HEAD)
git push -q origin master
: > "$TX_FIXTURE/uploads"
if DROP_SOURCE=yes run_sync "$source_commit"; then
    echo "Expected failed source readback" >&2; exit 1
fi
test "$(cat "$TX_FIXTURE/uploads")" = '-s en'
: > "$TX_FIXTURE/uploads"
run_sync "$source_commit"
test "$(cat "$TX_FIXTURE/uploads")" = $'-s en\n-t de'
: > "$TX_FIXTURE/uploads"
git checkout --quiet --detach "$source_commit"
run_sync "$base"
test ! -s "$TX_FIXTURE/uploads"
git checkout --quiet --detach "$mixed"
cmp "$src" "$TX_FIXTURE/en.properties"

# A mapping-only change also reconciles the source, including obsolete keys.
git switch --quiet master
echo '# mapping update' >> core/.tx/config
git commit -qam mapping
git push -q origin master
echo 'obsolete=Removed' >> "$TX_FIXTURE/en.properties"
run_sync "$mixed"
cmp "$src" "$TX_FIXTURE/en.properties"
test "$(cat "$TX_FIXTURE/uploads")" = '-s en'

# A recovery uses only the original push's locale delta. Later additions and
# superseded values belong to the later push, even on the first retry.
printf 'action=Done\nkept=Keep\nlater=Later\n' > "$src"
printf 'action=Fertig\nkept=Alt\nlater=Alt\n' > "$de"
git commit -qam baseline
printf 'action=Erledigt\nkept=Damals\nlater=Alt\n' > "$de"
git commit -qam translations
recover=$(git rev-parse HEAD)
printf 'action=Erledigt\nkept=Heute\nlater=Später\n' > "$de"
mkdir -p .github/transifex
printf 'de.action=empty\n' > .github/transifex/reviewed.properties
git add . && git commit -qm followup
git push -q origin master
cp "$src" "$TX_FIXTURE/en.properties"
printf 'action=\nkept=Alt\nlater=Alt\n' > "$TX_FIXTURE/de.properties"
: > "$TX_FIXTURE/uploads"
bash .github/scripts/sync-transifex.sh --replay-merge "$recover" .github/transifex/reviewed.properties
grep -Fxq 'action=Erledigt' "$TX_FIXTURE/de.properties"
if grep -Eq '^(kept|later)=' "$TX_FIXTURE/de.properties"; then echo 'Unrelated key in upload' >&2; exit 1; fi
test "$(cat "$TX_FIXTURE/uploads")" = '-t de'
bash .github/scripts/sync-transifex.sh --replay-merge "$recover" .github/transifex/reviewed.properties
test "$(cat "$TX_FIXTURE/uploads")" = '-t de'
