#!/usr/bin/env bash
# Deploy Twigmark auth API to VPS (loopback :7730).
# Usage: ./server/auth/deploy-to-vps.sh root@HOST
set -euo pipefail
TARGET="${1:?usage: $0 root@host}"
ROOT="$(cd "$(dirname "$0")" && pwd)"

echo "Deploying auth API -> $TARGET:/opt/twigmark-auth"

ssh "$TARGET" 'mkdir -p /opt/twigmark-auth /data/twigmark/auth'
scp "$ROOT/app.py" "$TARGET:/opt/twigmark-auth/app.py"
scp "$ROOT/mcp_gateway.py" "$TARGET:/opt/twigmark-auth/mcp_gateway.py"
scp "$ROOT/sync_store.py" "$TARGET:/opt/twigmark-auth/sync_store.py"
scp "$ROOT/twigmark-auth.service" "$TARGET:/etc/systemd/system/twigmark-auth.service"

ssh "$TARGET" 'bash -s' <<'REMOTE'
set -euo pipefail
chown -R www-data:www-data /opt/twigmark-auth /data/twigmark
chmod 755 /opt/twigmark-auth
chmod 644 /opt/twigmark-auth/app.py
systemctl daemon-reload
systemctl enable twigmark-auth
systemctl restart twigmark-auth
sleep 1
systemctl --no-pager --full status twigmark-auth | head -20
curl -sS http://127.0.0.1:7730/health || true
echo
REMOTE

echo "Done. Ensure nginx proxies /api/ to 127.0.0.1:7730 (see website/nginx-twigmark.conf)."
