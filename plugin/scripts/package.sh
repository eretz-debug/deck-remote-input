#!/usr/bin/env bash
# Build the installable Decky ZIP: <out>/DeckRemoteInput.zip
set -euo pipefail
cd "$(dirname "$0")/.."
out="$(realpath -m "${1:-out}")"
stage="$out/stage/DeckRemoteInput"
rm -rf "$out/stage" "$out/DeckRemoteInput.zip"
mkdir -p "$stage/dist"
test -f dist/index.js || { echo "run 'npm run build' first" >&2; exit 1; }
cp plugin.json package.json main.py ../LICENSE ../THIRD_PARTY_NOTICES.md "$stage/"
cp dist/index.js "$stage/dist/"
cp -r py_modules "$stage/"
find "$stage/py_modules" -name __pycache__ -prune -exec rm -rf {} +
if [ -d bin ]; then cp -r bin "$stage/"; fi
(cd "$out/stage" && zip -qr "$out/DeckRemoteInput.zip" DeckRemoteInput)
rm -rf "$out/stage"
echo "$out/DeckRemoteInput.zip"
