#!/usr/bin/env bash
# Runs in Android Termux, and steps into Ubuntu for the Railway half.
set -euo pipefail
N=2026-12-31-blue-phonepower
R=sudosilo/$N
cd "$(dirname "$0")"
HERE=$(pwd -P)
rm -f phonepower-address.txt
echo "***** SWITCHING TO UBUNTU *****"
proot-distro login ubuntu --bind "$HERE:/mnt/$N" -- bash -l "/mnt/$N/phonepower-railway.sh"
echo "***** BACK IN ANDROID TERMUX *****"
URL=$(cat phonepower-address.txt)
SHA=$(gh api "repos/$R/contents/phonepower-config.js" --jq .sha)
BODY=$(printf 'window.PHONEPOWER_API = "https://%s";\n' "$URL" | base64 -w0)
gh api -X PUT "repos/$R/contents/phonepower-config.js" -f message="Point the page at the server" -f content="$BODY" -f sha="$SHA" >/dev/null
gh api "repos/$R/pages" >/dev/null 2>&1 || gh api -X POST "repos/$R/pages" -f 'source[branch]=main' -f 'source[path]=/' >/dev/null
echo
echo "SAVE THIS, Phone Power server on Railway: https://$URL"
echo "SAVE THIS, Phone Power page: https://sudosilo.github.io/$N/"
