#!/usr/bin/env bash
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: $0 <major.minor> (e.g. $0 1.3)"
  exit 1
fi

BASE_VERSION="${1#v}"
# Strip optional patch if user passes 1.3.0 -> 1.3
BASE_VERSION="$(echo "$BASE_VERSION" | awk -F. '{print $1"."$2}')"

GRADLE_FILE="app/build.gradle.kts"
if [ ! -f "$GRADLE_FILE" ]; then
  echo "Error: $GRADLE_FILE not found (run from repo root)"
  exit 1
fi

sed -i -E "s/versionName = \"[0-9]+\.[0-9]+(\.\$computedVersionCode|\\.[0-9]+)?\"/versionName = \"${BASE_VERSION}.\$computedVersionCode\"/" "$GRADLE_FILE"
echo "Updated $GRADLE_FILE -> versionName = \"${BASE_VERSION}.\$computedVersionCode\""
