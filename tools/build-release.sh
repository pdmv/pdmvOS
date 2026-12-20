#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./tools/validate.sh
./tools/build-offline.sh release
output="${1:-dist}"
mkdir -p "$output"
version=$(sed -n 's/^versionName=//p' version.properties)
artifact="$output/pdmvOS-${version}.apk"
cp app/build/outputs/apk/release/app-release.apk "$artifact"
(cd "$output" && shasum -a 256 "pdmvOS-$version.apk" > "pdmvOS-$version.apk.sha256")
python3 tools/check-release.py "$artifact"
printf 'Release: %s\n' "$artifact"
