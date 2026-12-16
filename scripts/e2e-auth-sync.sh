#!/usr/bin/env bash
# End-to-end: register → login → upload/download mind map against local auth API.
set -euo pipefail
API="${TWIGMARK_API_BASE:-http://127.0.0.1:7730}"
USER="e2e_$(date +%s)"
EMAIL="${USER}@example.com"
PASS="TestPass123!"
MM_NAME="e2e-probe.mm"
WORKDIR="$(mktemp -d)"
trap 'rm -rf "$WORKDIR"' EXIT

echo "== health =="
curl -fsS "$API/health"
echo

echo "== register ($USER) =="
curl -fsS -X POST "$API/api/auth/register" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER\",\"email\":\"$EMAIL\",\"password\":\"$PASS\"}"
echo

echo "== login =="
LOGIN_JSON="$(curl -fsS -X POST "$API/api/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER\",\"password\":\"$PASS\"}")"
echo "$LOGIN_JSON"
TOKEN="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])' <<<"$LOGIN_JSON")"
test -n "$TOKEN"

echo "== upload $MM_NAME =="
printf '%s\n' '<map version="freeplane 1.3.0"><node TEXT="e2e probe"/></map>' > "$WORKDIR/$MM_NAME"
curl -fsS -X PUT "$API/api/files/$MM_NAME" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/x-freemind' \
  --data-binary @"$WORKDIR/$MM_NAME"
echo

echo "== list =="
curl -fsS "$API/api/files" -H "Authorization: Bearer $TOKEN"
echo

echo "== download =="
curl -fsS "$API/api/files/$MM_NAME" -H "Authorization: Bearer $TOKEN" -o "$WORKDIR/down.mm"
diff -u "$WORKDIR/$MM_NAME" "$WORKDIR/down.mm"
echo "download matches upload"

echo "== me =="
curl -fsS "$API/api/auth/me" -H "Authorization: Bearer $TOKEN"
echo
echo "E2E auth+sync OK"
