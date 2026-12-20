#!/usr/bin/env bash
# Build the app with SDK/NDK and a verified local Maven cache; no network required.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${SDK:?Set ANDROID_HOME to the Android SDK}"
SDK_API=$(sed -n 's/^compileSdk=//p' gradle/android-toolchain.properties)
SDK_BT=$(sed -n 's/^buildTools=//p' gradle/android-toolchain.properties)
BT="$SDK/build-tools/$SDK_BT"
PLATFORM="$SDK/platforms/android-$SDK_API/android.jar"
MODE="${1:-debug}"
case "$MODE" in debug|release) ;; *) echo 'Use debug or release' >&2; exit 2;; esac
MIN_SDK="${PDMVOS_MIN_SDK:-26}"
VERSION_CODE=$(sed -n 's/^versionCode=//p' version.properties)
VERSION_NAME=$(sed -n 's/^versionName=//p' version.properties)
OUT="$PWD/app/build/offline-$MODE"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/generated" "app/build/outputs/apk/$MODE"
find "$OUT/classes" "$OUT/dex" "$OUT/generated" -type f -delete
python3 tools/prepare-media-deps.py
./tools/build-rust.sh
media_jars=()
while IFS= read -r media_jar; do media_jars+=("$media_jar"); done < .local/media3/jars.txt
media_classpath=$(paste -sd: .local/media3/jars.txt)
resource_args=()
resource_index=0
while IFS= read -r media_resources; do
  "$BT/aapt2" compile --dir "$media_resources" -o "$OUT/media-res-$resource_index.zip"
  resource_args+=(-R "$OUT/media-res-$resource_index.zip")
  resource_index=$((resource_index+1))
done < .local/media3/resources.txt
asset_args=()
while IFS= read -r media_assets; do asset_args+=(-A "$media_assets"); done < .local/media3/assets.txt
media_packages=$(paste -sd: .local/media3/packages.txt)
python3 - "$OUT/AndroidManifest.xml" <<'MANIFEST_PY'
import sys
from pathlib import Path
source=Path('app/src/main/AndroidManifest.xml').read_text()
Path(sys.argv[1]).write_text(source.replace('<manifest ', '<manifest package="dev.pdmv.os" ',1))
MANIFEST_PY
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/resources.zip"
"$BT/aapt2" link --auto-add-overlay -o "$OUT/base.apk" -I "$PLATFORM" \
  "${resource_args[@]}" -R "$OUT/resources.zip" --java "$OUT/generated" --extra-packages "$media_packages" \
  --manifest "$OUT/AndroidManifest.xml" ${asset_args[@]+"${asset_args[@]}"} -A app/src/main/assets \
  --min-sdk-version "$MIN_SDK" --target-sdk-version 35 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
python3 - "$OUT" <<'SOURCES_PY'
from pathlib import Path
import sys
out=Path(sys.argv[1]);sources=sorted(Path('app/src/main/java').rglob('*.java'))+sorted((out/'generated').rglob('*.java'))
(out/'java-sources.args').write_text(''.join('"'+str(p).replace('\\','\\\\').replace('"','\\"')+'"\n'for p in sources))
SOURCES_PY
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 -classpath "$PLATFORM:$media_classpath" \
  -d "$OUT/classes" "@$OUT/java-sources.args"
"$JAVA_HOME/bin/jar" --create --file "$OUT/classes.jar" -C "$OUT/classes" .
"$JAVA_HOME/bin/java" -cp "$(cat .local/media3/dexers.txt)" com.android.tools.r8.D8 \
  --"$MODE" --min-api "$MIN_SDK" --lib "$PLATFORM" --output "$OUT/dex" "$OUT/classes.jar" "${media_jars[@]}"
python3 - "$OUT" <<'PY'
import sys, zipfile
from pathlib import Path
root=Path(sys.argv[1])
with zipfile.ZipFile(root/'base.apk','a',zipfile.ZIP_DEFLATED) as apk:
    for dex in sorted((root/'dex').glob('*.dex')):
        apk.write(dex,dex.name)
    for so in sorted(Path('app/src/main/jniLibs').glob('*/*.so')):
        apk.write(so,f'lib/{so.parent.name}/{so.name}')
    # Preserve Java/Kotlin runtime resources; D8 consumes class files only.
    entries={}
    for name in Path('.local/media3/jars.txt').read_text().splitlines():
        with zipfile.ZipFile(name)as library:
            for entry in library.namelist():
                if entry.endswith('/')or entry.endswith('.class'):continue
                if entry.startswith('META-INF/')and not entry.startswith('META-INF/services/'):continue
                data=library.read(entry)
                if entry in entries and entries[entry]!=data:
                    if entry.startswith('META-INF/services/'):data=b'\n'.join(sorted(set(entries[entry].splitlines()+data.splitlines())))+b'\n'
                    else:raise SystemExit('Conflicting Java resource: '+entry)
                entries[entry]=data
    for entry,data in sorted(entries.items()):apk.writestr(entry,data)
PY
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
APK="$PWD/app/build/outputs/apk/$MODE/app-$MODE.apk"
if [[ "$MODE" == release ]]; then
  KEYSTORE="${PDMVOS_RELEASE_KEYSTORE:-$PWD/.local/signing/pdmvos-release.p12}"
  PASSFILE="${PDMVOS_RELEASE_PASSWORD_FILE:-$PWD/.local/signing/password}"
  [[ -f "$KEYSTORE" && -f "$PASSFILE" ]] || { echo 'Initialize release signing with tools/init-release-key.sh' >&2; exit 1; }
  lineage_args=()
  if [[ -n "${PDMVOS_SIGNING_LINEAGE:-}" ]]; then
    [[ "$MIN_SDK" -ge 28 ]] || { echo 'Key migration APK requires Android 9+' >&2;exit 1; }
    lineage_args=(--lineage "$PDMVOS_SIGNING_LINEAGE" --rotation-min-sdk-version 28 --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true)
  fi
  "$JAVA_HOME/bin/java" -jar "$BT/lib/apksigner.jar" sign ${lineage_args[@]+"${lineage_args[@]}"} --ks "$KEYSTORE" \
    --ks-key-alias pdmvos --ks-pass "file:$PASSFILE" \
    --out "$APK" "$OUT/aligned.apk"
else
  KEYSTORE="${PDMVOS_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"
  if [[ ! -f "$KEYSTORE" ]]; then
    KEYSTORE="$PWD/app/build/offline/debug.keystore"
    [[ -f "$KEYSTORE" ]] || { echo 'Missing existing debug key; configure PDMVOS_DEBUG_KEYSTORE' >&2; exit 1; }
  fi
  "$JAVA_HOME/bin/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KEYSTORE" \
    --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
    --out "$APK" "$OUT/aligned.apk"
fi
"$JAVA_HOME/bin/java" -jar "$BT/lib/apksigner.jar" verify --verbose "$APK"
printf 'APK: %s\n' "$APK"
