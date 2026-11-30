#!/usr/bin/env bash
set -euo pipefail

: "${TX_TOKEN:?Configure TX_TOKEN in the master-only transifex environment}"
root=$(git rev-parse --show-toplevel)
cd "$root"
after=HEAD
reviewed=
if [[ $# == 3 && $1 == --replay-merge ]]; then
    after=$2
    before="$after^1"
    reviewed="$root/$3"
    git merge-base --is-ancestor "$after" HEAD
    git diff --quiet "$after" HEAD -- core/.tx/config || {
        echo "The tested checkout uses a different Transifex mapping." >&2; exit 1
    }
elif [[ $# == 1 ]]; then
    before=$1
else
    echo "Supply the commit before the push, or --replay-merge MERGE DECISIONS." >&2; exit 1
fi
git merge-base --is-ancestor "$before" "$after"
i18n=core/src/main/resources/i18n
resource=bisq-desktop.displaystringsproperties
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
cp -R core/.tx "$stage/.tx"
git diff --no-renames --name-only -z "$before" "$after" -- "$i18n/displayStrings_*.properties" > "$stage/files"
javac -d "$stage" .github/scripts/TranslationDelta.java
git show "$before:$i18n/displayStrings.properties" > "$stage/before-source.properties"
# The upload job owns the concurrency slot now. Build completion order can
# differ from Git order. Consider this push only for values still on master.
git fetch --quiet --no-tags origin refs/heads/master
tip=$(git rev-parse 'FETCH_HEAD^{commit}')
git merge-base --is-ancestor HEAD "$tip"
git show "$tip:$i18n/displayStrings.properties" > "$stage/tip-source.properties"
# A source upload replaces the resource as a whole. Only publish a tested
# English file that is still current and mapped to the same resource on master.
source_file=$i18n/displayStrings.properties
git show "$after:$source_file" > "$stage/source.properties"
git diff --quiet HEAD "$tip" -- core/.tx/config || {
    echo "The Transifex resource mapping has changed on master; review this older run." >&2
    exit 1
}
source_inputs=$(git diff --name-only "$before" HEAD -- "$source_file" core/.tx/config .github/workflows/sync_transifex.yml)
source_still_current=$(git diff --name-only HEAD "$tip" -- "$source_file")
if [[ -n "$reviewed" ]] && ! git diff --quiet HEAD "$tip" -- "$3"; then
    echo "The reviewed replay decisions have since changed on master." >&2; exit 1
fi
cd "$stage"
translations=translations/$resource
remote_source=$translations/en.properties
pull_source() {
    rm -f "$remote_source"
    tx pull -f -s -r "$resource" </dev/null
    test -s "$remote_source"
}
compare_source() {
    java -cp "$stage" TranslationDelta --compare-source source.properties "$remote_source"
}
pull_source
if [[ -z "$reviewed" && -n "$source_inputs" && -z "$source_still_current" ]]; then
    comparison=$(compare_source)
    if [[ "$comparison" != equal ]]; then
        cp source.properties "$remote_source"
        tx push -s -r "$resource" </dev/null
        pull_source
        comparison=$(compare_source)
        if [[ "$comparison" != equal ]]; then
            echo "Transifex readback differs from the merged English source." >&2
            exit 1
        fi
    fi
    echo "Verified the current English source in Transifex."
fi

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
    if ! git -C "$root" cat-file -e "$after:$file"; then
        echo "A locale was removed: review $file in Transifex manually." >&2
        exit 1
    fi
    git -C "$root" show "$after:$file" > after.properties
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
        local -a args=(before.properties after.properties source.properties "$remote_source" "$target" delta.properties)
        if [[ -n "$reviewed" ]]; then args+=("$reviewed" "$locale"); fi
        java -cp "$stage" TranslationDelta "${args[@]}"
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
