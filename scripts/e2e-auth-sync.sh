#!/usr/bin/env bash
# End-to-end: register → login → full-tree upload/download (mm/md/png + nested paths).
set -euo pipefail
API="${TWIGMARK_API_BASE:-http://127.0.0.1:7730}"
USER="e2e_$(date +%s)"
EMAIL="${USER}@example.com"
PASS="TestPass123!"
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

mkdir -p "$WORKDIR/local/notes" "$WORKDIR/local/assets" "$WORKDIR/pull"

printf '%s\n' '<map version="freeplane 1.3.0"><node TEXT="e2e tree"/></map>' > "$WORKDIR/local/e2e-tree.mm"
printf '%s\n' '# hello from e2e' > "$WORKDIR/local/notes/readme.md"
# Minimal valid-ish PNG header bytes for binary round-trip
printf '\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR' > "$WORKDIR/local/assets/dot.png"
printf '%s\n' 'linked note body' > "$WORKDIR/local/notes/linked.txt"

upload() {
  local rel="$1"
  curl -fsS -X PUT "$API/api/files/$rel" \
    -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/octet-stream' \
    --data-binary @"$WORKDIR/local/$rel"
  echo
}

echo "== upload tree =="
upload "e2e-tree.mm"
upload "notes/readme.md"
upload "assets/dot.png"
upload "notes/linked.txt"

echo "== list =="
LIST_JSON="$(curl -fsS "$API/api/files" -H "Authorization: Bearer $TOKEN")"
echo "$LIST_JSON"
python3 - "$LIST_JSON" <<'PY'
import json, sys
data = json.loads(sys.argv[1])
paths = {f["path"] for f in data.get("files", [])}
need = {"e2e-tree.mm", "notes/readme.md", "assets/dot.png", "notes/linked.txt"}
missing = need - paths
if missing:
    raise SystemExit(f"missing paths in list: {sorted(missing)}")
print("list contains all uploaded paths")
PY

echo "== download tree =="
for rel in e2e-tree.mm notes/readme.md assets/dot.png notes/linked.txt; do
  mkdir -p "$(dirname "$WORKDIR/pull/$rel")"
  curl -fsS "$API/api/files/$rel" -H "Authorization: Bearer $TOKEN" -o "$WORKDIR/pull/$rel"
  diff -q "$WORKDIR/local/$rel" "$WORKDIR/pull/$rel"
done
echo "download matches upload for all types"

echo "== me =="
curl -fsS "$API/api/auth/me" -H "Authorization: Bearer $TOKEN"
echo
echo "E2E auth+full-tree sync OK"
