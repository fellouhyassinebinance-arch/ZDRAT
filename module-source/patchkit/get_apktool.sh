#!/usr/bin/env bash
# Downloads apktool (the jar the patch script needs) and checks its hash.
set -euo pipefail
URL="https://github.com/iBotPeaches/Apktool/releases/download/v2.9.3/apktool_2.9.3.jar"
SHA="7956eb04194300ce0d0a84ad18771eebc94b89fb8d1ddcce8ea4c056818646f4"
OUT="$(dirname "$0")/apktool.jar"
curl -sL -o "$OUT" "$URL"
echo "$SHA  $OUT" | sha256sum -c -
