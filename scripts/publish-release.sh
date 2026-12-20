#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <version> [release-notes]"
  echo "Example: $0 1.0.4 \"Bug fixes and UI improvements\""
  exit 1
fi

VERSION="${1#v}"
TAG="v${VERSION}"
NOTES="${2:-Release ${TAG} of maopdf}"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APK_PATH="${REPO_ROOT}/releases/maopdf-${VERSION}.apk"

if [[ ! -f "${APK_PATH}" ]]; then
  echo "Error: APK not found at ${APK_PATH}"
  echo "Build the APK first and place it at releases/maopdf-${VERSION}.apk"
  exit 1
fi

git -C "${REPO_ROOT}" push origin main
gh release create "${TAG}" "${APK_PATH}" \
  --repo "1230235-cloud/maopdf" \
  --title "maopdf ${TAG}" \
  --notes "${NOTES}"

echo "Published ${TAG} to GitHub Releases."
