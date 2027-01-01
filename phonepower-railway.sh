#!/usr/bin/env bash
# Runs in Ubuntu. Puts the server on Railway and saves its address for the Termux half.
set -euo pipefail
N=2026-12-31-blue-phonepower
B=$N-backend
cd "$(dirname "$0")/$B"
pwd
export PATH="$PATH:$HOME/.railway/bin:/usr/local/bin"
railway whoami >/dev/null 2>&1 || railway login --browserless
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
echo "$URL" > ../phonepower-address.txt
