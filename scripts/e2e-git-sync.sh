#!/usr/bin/env bash
# End-to-end: Git-like incremental sync (blob dedupe + commit + paginated tree).
set -euo pipefail
API="${TWIGMARK_API_BASE:-http://127.0.0.1:7730}"
USER="gitsync_$(date +%s)"
EMAIL="${USER}@example.com"
PASS="TestPass123!"
WORKDIR="$(mktemp -d)"
trap 'rm -rf "$WORKDIR"' EXIT

sha256() { python3 -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$1"; }

echo "== register/login =="
curl -fsS -X POST "$API/api/auth/register" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER\",\"email\":\"$EMAIL\",\"password\":\"$PASS\"}" >/dev/null
TOKEN="$(curl -fsS -X POST "$API/api/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER\",\"password\":\"$PASS\"}" | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')"

mkdir -p "$WORKDIR/a/notes" "$WORKDIR/pull"
echo 'hello md' > "$WORKDIR/a/notes/readme.md"
printf '%s\n' '<map version="freeplane 1.3.0"><node TEXT="gitsync"/></map>' > "$WORKDIR/a/map.mm"
printf '\x89PNG\r\n\x1a\n' > "$WORKDIR/a/notes/dot.png"
H1=$(sha256 "$WORKDIR/a/notes/readme.md")
H2=$(sha256 "$WORKDIR/a/map.mm")
H3=$(sha256 "$WORKDIR/a/notes/dot.png")

echo "== check + upload missing blobs =="
MISS="$(curl -fsS -X POST "$API/api/sync/blobs/check" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "{\"hashes\":[\"$H1\",\"$H2\",\"$H3\"]}")"
echo "$MISS"
python3 -c 'import json,sys; m=json.load(sys.stdin)["missing"]; assert set(m)==set(sys.argv[1:]), m' "$H1" "$H2" "$H3" <<<"$MISS"
for pair in "notes/readme.md:$H1" "map.mm:$H2" "notes/dot.png:$H3"; do
  rel="${pair%%:*}"; hash="${pair##*:}"
  curl -fsS -X PUT "$API/api/sync/blob/$hash" -H "Authorization: Bearer $TOKEN" \
    --data-binary @"$WORKDIR/a/$rel" >/dev/null
done

echo "== commit #1 =="
COMMIT1="$(curl -fsS -X POST "$API/api/sync/commits" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"parentId\":null,\"message\":\"initial\",\"entries\":[
    {\"path\":\"notes/readme.md\",\"blobHash\":\"$H1\",\"size\":9},
    {\"path\":\"map.mm\",\"blobHash\":\"$H2\",\"size\":61},
    {\"path\":\"notes/dot.png\",\"blobHash\":\"$H3\",\"size\":8}
  ]}")"
echo "$COMMIT1"
CID1="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["commit"]["id"])' <<<"$COMMIT1")"

echo "== head =="
curl -fsS "$API/api/sync/head" -H "Authorization: Bearer $TOKEN"
echo

echo "== paginated tree =="
curl -fsS "$API/api/sync/tree?commit=$CID1&limit=2" -H "Authorization: Bearer $TOKEN"
echo

echo "== second push reuses blobs (edit one file) =="
echo 'hello md v2' > "$WORKDIR/a/notes/readme.md"
H1B=$(sha256 "$WORKDIR/a/notes/readme.md")
MISS2="$(curl -fsS -X POST "$API/api/sync/blobs/check" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "{\"hashes\":[\"$H1B\",\"$H2\",\"$H3\"]}")"
echo "$MISS2"
python3 -c 'import json,sys; m=set(json.load(sys.stdin)["missing"]); assert m==set([sys.argv[1]]), m' "$H1B" <<<"$MISS2"
curl -fsS -X PUT "$API/api/sync/blob/$H1B" -H "Authorization: Bearer $TOKEN" \
  --data-binary @"$WORKDIR/a/notes/readme.md" >/dev/null
COMMIT2="$(curl -fsS -X POST "$API/api/sync/commits" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"parentId\":\"$CID1\",\"message\":\"update readme\",\"entries\":[
    {\"path\":\"notes/readme.md\",\"blobHash\":\"$H1B\",\"size\":12},
    {\"path\":\"map.mm\",\"blobHash\":\"$H2\",\"size\":61},
    {\"path\":\"notes/dot.png\",\"blobHash\":\"$H3\",\"size\":8}
  ]}")"
echo "$COMMIT2"

echo "== history =="
curl -fsS "$API/api/sync/history?limit=5" -H "Authorization: Bearer $TOKEN"
echo
echo "E2E git-like sync OK"
