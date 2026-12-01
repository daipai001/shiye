#!/usr/bin/env sh
set -eu

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/frontend/user-extension-wxt"
OUT="${1:-$ROOT/dist}"

cd "$SRC"
npm run build
npm run build:firefox
npm run zip
npm run zip:firefox

mkdir -p "$OUT"
cp "$SRC"/.output/*.zip "$OUT"/
echo "extension packages created:"
ls -1 "$OUT"/shiye-extension-*.zip
