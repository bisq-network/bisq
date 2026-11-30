#!/usr/bin/env bash
set -euo pipefail

: "${TX_TOKEN:?Configure TX_TOKEN in the master-only transifex environment}"
before=${1:?Supply the commit before the push}
root=$(git rev-parse --show-toplevel)
cd "$root"
git merge-base --is-ancestor "$before" HEAD
i18n=core/src/main/resources/i18n
resource=bisq-desktop.displaystringsproperties
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
cp -R core/.tx "$stage/.tx"
git diff --no-renames --name-only -z "$before" HEAD -- "$i18n/displayStrings_*.properties" > "$stage/files"
javac -d "$stage" .github/scripts/TranslationDelta.java
git show "$before:$i18n/displayStrings.properties" > "$stage/before-source.properties"
# The upload job owns the concurrency slot now. Build completion order can
# differ from Git order. Consider this push only for values still on master.
git fetch --quiet --no-tags origin refs/heads/master
tip=$(git rev-parse 'FETCH_HEAD^{commit}')
git merge-base --is-ancestor HEAD "$tip"
git show "$tip:$i18n/displayStrings.properties" > "$stage/tip-source.properties"
cd "$stage"
tx pull -f -s -r "$resource"
translations=translations/$resource
test -s "$translations/en.properties"

while IFS= read -r -d '' file; do
    locale=${file#"$i18n/displayStrings_"}
    locale=${locale%.properties}
    # Transifex codes match the mapping in core/update_translations.sh.
    case "$locale" in
        zh-hans) lang=zh_CN ;;
        zh-hant) lang=zh_TW ;;
        pt-br) lang=pt_BR ;;
        pl) lang=pl_PL ;;
        th) lang=th_TH ;;
        cs|de|es|fa|fr|it|ja|pt|ru|vi) lang=$locale ;;
        *) echo "No Transifex mapping for $file" >&2; exit 1 ;;
    esac
    if [[ ! -f "$root/$file" ]]; then
        echo "A locale was removed: review $file in Transifex manually." >&2
        exit 1
    fi
    if git -C "$root" cat-file -e "$before:$file"; then
        git -C "$root" show "$before:$file" > before.properties
    else
        : > before.properties
    fi
    tip_file=$(git -C "$root" ls-tree --name-only "$tip" -- "$file")
    if [[ -z "$tip_file" ]]; then
        echo "$locale has since been removed from master."
        continue
    fi
    git -C "$root" show "$tip:$file" > tip-locale.properties
    target=$translations/$lang.properties
    pull_locale() {
        # Never mistake a previous upload payload for remote readback.
        rm -f "$target"
        tx pull -f -t -m onlytranslated -l "$lang" -r "$resource" </dev/null
        test -f "$target"
    }
    make_delta() {
        java -cp "$stage" TranslationDelta before.properties "$root/$file" \
            "$root/$i18n/displayStrings.properties" "$translations/en.properties" "$target" delta.properties
    }
    pull_locale
    make_delta
    if [[ ! -s delta.properties ]]; then
        echo "$locale has no outstanding changes from this push."
        continue
    fi
    cp delta.properties "$target"
    tx push -t -l "$lang" -r "$resource" </dev/null
    pull_locale
    make_delta
    if [[ -s delta.properties ]]; then
        echo "Transifex readback did not confirm all changed values for $locale." >&2
        exit 1
    fi
    echo "Verified merged changes for $locale."
done < files
