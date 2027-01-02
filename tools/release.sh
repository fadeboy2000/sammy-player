#!/bin/bash
# release.sh <music|player> <run id> <tag> <file name> <title> <notes file> [source commit]
# Signs the APK of a finished GitHub build here and writes what .github/workflows/release.yml needs to publish it.
# Needs sammy-release.jks and keystore.properties in $KEYS (never in git), apksigner in $BT, and bsdiff.
set -euo pipefail
app=$1 run=$2 tag=$3 file=$4 title=$5 notes=$6; repo=fadeboy2000/sammy-player; here=$(cd "$(dirname "$0")"; pwd)/..
w=$(mktemp -d); a=$(gh api "repos/$repo/actions/runs/$run/artifacts" --jq '.artifacts[0]|[.id,.name]|@tsv')
gh api "repos/$repo/actions/artifacts/${a%%$'\t'*}/zip" > "$w/a.zip"; unzip -q "$w/a.zip" -d "$w/u"; u=$(find "$w/u" -name '*.apk' | head -1)
p() { grep "^$1" "$KEYS/keystore.properties" | cut -d= -f2- | tr -d ' '; }; export KSP=$(p storePassword) KP=$(p keyPassword)
"$BT/zipalign" -P 16 4 "$u" "$w/al.apk"
"$BT/apksigner" sign --ks "$KEYS/sammy-release.jks" --ks-key-alias sammy --ks-pass env:KSP --key-pass env:KP --out "$w/$file" "$w/al.apk"
d="$here/release/$app"; mkdir -p "$d"; bsdiff "$u" "$w/$file" "$d/signed.bsdiff"
bspatch "$u" "$w/check.apk" "$d/signed.bsdiff"; cmp "$w/$file" "$w/check.apk"
jq -n --arg tag "$tag" --argjson run "$run" --arg artifact "${a##*$'\t'}" --arg commit "${7:-$(gh api "repos/$repo/actions/runs/$run" --jq .head_sha)}" --arg file "$file" --arg sha256 "$(sha256sum "$w/$file" | cut -d' ' -f1)" --arg title "$title" --rawfile notes "$notes" \
  '{tag:$tag,run:$run,artifact:$artifact,commit:$commit,file:$file,sha256:$sha256,title:$title,notes:$notes}' > "$d/release.json"
echo "$w/$file"
