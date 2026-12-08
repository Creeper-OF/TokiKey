#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BIN="${ROOT}/releases/server/tokikey-server-linux-amd64"
TMP_DIR="$(mktemp -d)"
PORT="18729"
COOKIE_JAR="${TMP_DIR}/cookies.txt"

cleanup() {
  if [[ -n "${SERVER_PID:-}" ]]; then
    kill "${SERVER_PID}" 2>/dev/null || true
    wait "${SERVER_PID}" 2>/dev/null || true
  fi
  rm -rf "${TMP_DIR}"
}
trap cleanup EXIT

echo "=== Starting compiled tokikey-server on 127.0.0.1:${PORT} ==="
"${BIN}" -addr "127.0.0.1:${PORT}" -data "${TMP_DIR}/server.json" >"${TMP_DIR}/server.log" 2>&1 &
SERVER_PID=$!

for _ in $(seq 1 25); do
  if curl -sf "http://127.0.0.1:${PORT}/api/v1/health" >/dev/null; then
    break
  fi
  sleep 0.1
done

echo "[1] Checking Web Console HTML, /api/v1/health & /api/v1/time"
curl -sf "http://127.0.0.1:${PORT}/" | grep -q "时之钥"
curl -sf "http://127.0.0.1:${PORT}/api/v1/health" | grep -q '"initialized":false'
curl -sf "http://127.0.0.1:${PORT}/api/v1/time" | grep -q '"unix_ms"'

echo "[2] First-visitor Super-Admin Setup"
SETUP_JSON=$(curl -sf -c "${COOKIE_JAR}" -X POST "http://127.0.0.1:${PORT}/api/admin/setup" \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"testpassword123"}')
SPACE_TOKEN=$(echo "${SETUP_JSON}" | python3 -c "import sys,json; print(json.load(sys.stdin)['default_space']['token'])")
test -n "${SPACE_TOKEN}"

echo "[3] Checking Pairing QR PNG & tokikey-sync:// URI"
curl -sf -b "${COOKIE_JAR}" "http://127.0.0.1:${PORT}/api/admin/spaces/personal/pair-qr?server=http://192.168.1.10:18720&format=uri" | grep -q 'tokikey-sync://pair'
curl -sf -b "${COOKIE_JAR}" -o "${TMP_DIR}/pair.png" "http://127.0.0.1:${PORT}/api/admin/spaces/personal/pair-qr?server=http://192.168.1.10:18720"
file "${TMP_DIR}/pair.png" | grep -q "PNG image"

echo "[4] Checking Dual Auth (Space Token + Admin Basic Auth), Push, Delete & Rollback"
curl -sf -X POST "http://127.0.0.1:${PORT}/api/v1/spaces/personal/sync" \
  -H "Authorization: Bearer ${SPACE_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"since_rev":0,"items":[{"id":"k1","updated_at_ms":1000,"deleted":false,"mode":"plain","payload":"{\"issuer\":\"GitHub\"}"}]}' | grep -q '"latest_rev":1'

# Delete via Basic Auth
curl -sf -u "admin:testpassword123" -X POST "http://127.0.0.1:${PORT}/api/v1/spaces/personal/sync" \
  -H "Content-Type: application/json" \
  -d '{"since_rev":1,"items":[{"id":"k1","updated_at_ms":2000,"deleted":true,"mode":"plain","payload":"{\"issuer\":\"GitHub\"}"}]}' | grep -q '"latest_rev":2'

# Rollback via Admin Web API
SNAP_ID=$(curl -sf -b "${COOKIE_JAR}" "http://127.0.0.1:${PORT}/api/admin/spaces/personal/snapshots" | python3 -c "import sys,json; print(json.load(sys.stdin)['snapshots'][0]['id'])")
curl -sf -b "${COOKIE_JAR}" -X POST "http://127.0.0.1:${PORT}/api/admin/spaces/personal/rollback" \
  -H "Content-Type: application/json" \
  -d "{\"snapshot_id\":\"${SNAP_ID}\"}" | grep -q '"active_count":1'

# Verify status endpoint reports newer rev > 2
curl -sf -H "Authorization: Bearer ${SPACE_TOKEN}" "http://127.0.0.1:${PORT}/api/v1/spaces/personal/status" | grep -q '"latest_rev":3'

echo "[5] Checking Multi-User Invite Registration, Isolation & Space Deletion"
INV_CODE=$(curl -sf -b "${COOKIE_JAR}" -X POST "http://127.0.0.1:${PORT}/api/admin/invites" \
  -H "Content-Type: application/json" \
  -d '{"note":"friend","ttl_hours":24}' | python3 -c "import sys,json; print(json.load(sys.stdin)['code'])")
test -n "${INV_CODE}"

USER_COOKIE="${TMP_DIR}/user_cookies.txt"
curl -sf -c "${USER_COOKIE}" -X POST "http://127.0.0.1:${PORT}/api/admin/register" \
  -H "Content-Type: application/json" \
  -d "{\"code\":\"${INV_CODE}\",\"username\":\"friend1\",\"password\":\"friendpass123\"}" | grep -q '"u_friend1"'

# Invited user cannot delete super-admin space (403)
HTTP_CODE=$(curl -s -o /dev/null -w "%{http_code}" -b "${USER_COOKIE}" -X DELETE "http://127.0.0.1:${PORT}/api/admin/spaces/personal")
test "${HTTP_CODE}" = "403"

# Invited user creates and deletes their own space
curl -sf -b "${USER_COOKIE}" -X POST "http://127.0.0.1:${PORT}/api/admin/spaces" \
  -H "Content-Type: application/json" \
  -d '{"id":"friend1_extra"}' | grep -q '"friend1_extra"'
curl -sf -b "${USER_COOKIE}" -X DELETE "http://127.0.0.1:${PORT}/api/admin/spaces/friend1_extra" | grep -q '"ok":true'

echo "=== Live E2E check (Setup / QR Pairing / Dual Auth / Rollback / Multi-User & Delete) PASSED ==="
