#!/usr/bin/env bash
# Build reviewable local artifacts. Never stages, commits, tags, pushes or publishes.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/rustup/bin:$HOME/.cargo/bin:$PATH"
version=$(sed -n 's/^versionName=//p' version.properties)
output="${1:-dist/candidates/v$version}"
gradle_args=(--no-daemon)
if [[ "${PDMVOS_GRADLE_OFFLINE:-0}" == 1 ]]; then gradle_args+=(--offline); fi
if [[ "${PDMVOS_GRADLE_OFFLINE:-0}" != 1 ]]; then cargo fetch --locked --manifest-path rust/Cargo.toml; fi
./gradlew "${gradle_args[@]}" :app:lintRelease
./tools/build-release.sh "$output"
python3 tools/package-candidate.py "$output"
./tools/package-release-kit.sh "$output"
python3 - "$output" <<'PY'
from pathlib import Path
import hashlib,json,sys
root=Path(sys.argv[1])
files={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(root.iterdir()) if p.is_file() and p.name!='ARTIFACTS.json'}
(root/'ARTIFACTS.json').write_text(json.dumps({'unpublished':True,'files':files},indent=2)+'\n')
print('Candidate ready:',root)
PY
