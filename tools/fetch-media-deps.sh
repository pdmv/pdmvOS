#!/usr/bin/env bash
# Run once online, then build-offline.sh verifies and uses the pinned local cache.
set -euo pipefail
cd "$(dirname "$0")/.."
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$PWD/.local/toolchain/gradle}"
./gradlew -p tools/media-deps --project-cache-dir "$PWD/.local/media3/gradle-project" --no-daemon exportMedia "$@"
python3 tools/prepare-media-deps.py
