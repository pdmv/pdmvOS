#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
[[ -z "$(git status --porcelain)" ]] || { echo 'Commit thay đổi trước khi đóng gói mã nguồn.' >&2; exit 1; }
python3 tools/prepare-media-deps.py
export PATH="/opt/homebrew/opt/rustup/bin:$HOME/.cargo/bin:$PATH"
version=$(sed -n 's/^versionName=//p' version.properties)
name="pdmvOS-$version-source"
bundle=$(mktemp -d)
trap 'rm -rf "$bundle"' EXIT
root="$bundle/$name"
mkdir -p "$root/.cargo" dist
git archive HEAD | tar -xf - -C "$root"
mkdir -p "$root/third_party"
cp rust/target/airplay-aac/ffmpeg-7.1.5.tar.xz "$root/third_party/"
python3 - "$root" <<'MEDIA_CACHE'
from pathlib import Path
import json,shutil,sys
root=Path(sys.argv[1]);cache=root/'.local/media3/artifacts';cache.mkdir(parents=True,exist_ok=True)
for artifact in json.loads(Path('gradle/media3-artifacts.lock.json').read_text()):
    shutil.copyfile(Path('.local/media3/artifacts')/artifact['file'],cache/artifact['file'])
MEDIA_CACHE
(
  cd "$root"
  cargo vendor --locked --manifest-path rust/Cargo.toml vendor > .cargo/config.toml
)
tar -czf "$bundle/$name.tar.gz" -C "$bundle" "$name"
mv "$bundle/$name.tar.gz" "dist/$name.tar.gz"
(cd dist && shasum -a 256 "$name.tar.gz" > "$name.tar.gz.sha256")
