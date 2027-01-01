#!/usr/bin/env bash
# Runs in Ubuntu. Puts the server on Railway, points the page at it, turns on GitHub Pages.
set -euo pipefail
N=2026-12-31-blue-phonepower
B=$N-backend
R=sudosilo/$N
cd "$(dirname "$0")/$B"
pwd
railway status >/dev/null 2>&1 || railway init --name "$N"
host() { grep -oE '[A-Za-z0-9.-]+\.up\.railway\.app' | head -n 1 || true; }
railway domain list --service "$B" --json >/dev/null 2>&1 || railway add --service "$B" --variables "PORT=8080"
railway volume --service "$B" list --json | grep -q '/data' || railway volume --service "$B" add --mount-path /data
URL=$(railway domain list --service "$B" --json | host)
[ -n "$URL" ] || URL=$(railway domain --service "$B" --port 8080 --json | host)
[ -n "$URL" ]
railway up --service "$B" --ci
for _ in $(seq 40); do curl -fsS "https://$URL/" >/dev/null 2>&1 && break; sleep 5; done
curl -fsS "https://$URL/" >/dev/null
SHA=$(gh api "repos/$R/contents/phonepower-config.js" --jq .sha)
BODY=$(printf 'window.PHONEPOWER_API = "https://%s";\n' "$URL" | base64 -w0)
gh api -X PUT "repos/$R/contents/phonepower-config.js" -f message="Point the page at the server" -f content="$BODY" -f sha="$SHA" >/dev/null
gh api "repos/$R/pages" >/dev/null 2>&1 || gh api -X POST "repos/$R/pages" -f 'source[branch]=main' -f 'source[path]=/' >/dev/null
echo
echo "SAVE THIS, Phone Power server on Railway: https://$URL"
echo "SAVE THIS, Phone Power page: https://sudosilo.github.io/$N/"
