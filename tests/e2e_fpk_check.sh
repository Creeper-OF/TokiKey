#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FPK="$(ls -1 "${ROOT}"/releases/server/tokikey-fnos-*-x86.fpk | sort -V | tail -n1)"
TMP="$(mktemp -d)"

cleanup() {
  if [[ -x "${TMP}/cmd/main" ]]; then
    TRIM_APPDEST="${TMP}/app" TRIM_PKGVAR="${TMP}/var" "${TMP}/cmd/main" stop >/dev/null 2>&1 || true
  fi
  rm -rf "${TMP}"
}
trap cleanup EXIT

echo "[1] Extracting .fpk & verifying MD5 checksum"
tar -xzf "${FPK}" -C "${TMP}"
EXP_MD5=$(grep '^checksum' "${TMP}/manifest" | awk -F= '{print $2}' | tr -d ' \r\n')
ACT_MD5=$(md5sum "${TMP}/app.tgz" | awk '{print $1}')
echo "    manifest checksum=${EXP_MD5}, actual=${ACT_MD5}"
test "${EXP_MD5}" = "${ACT_MD5}"

mkdir -p "${TMP}/app" "${TMP}/var"
tar -xzf "${TMP}/app.tgz" -C "${TMP}/app"
python3 - "${TMP}/app/ui/config" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
app = d[".url"]["tokikey.Application"]
assert app["type"] == "iframe"
assert app["gatewaySocket"] == "app.sock"
assert app["gatewayPrefix"] == "/app/tokikey"
print("    ui/config verified:", app["title"], app["type"], app["gatewayPrefix"])
PY

echo "[2] Running fnOS install_callback & cmd/main start"
export TRIM_APPDEST="${TMP}/app"
export TRIM_PKGVAR="${TMP}/var"
"${TMP}/cmd/install_callback"
"${TMP}/cmd/main" start
"${TMP}/cmd/main" status

echo "[3] Testing fnOS desktop Unix socket gateway (app.sock -> /app/tokikey/)"
test -S "${TMP}/app/app.sock"
curl -sf --unix-socket "${TMP}/app/app.sock" -D "${TMP}/hdr.txt" "http://localhost/app/tokikey/" | grep -q "时之钥"
grep -qi "X-Frame-Options: SAMEORIGIN" "${TMP}/hdr.txt"
curl -sf --unix-socket "${TMP}/app/app.sock" "http://localhost/app/tokikey/api/admin/status" | grep -q '"authenticated":false'
curl -sf --unix-socket "${TMP}/app/app.sock" -o "${TMP}/logo.png" "http://localhost/app/tokikey/logo.png"
file "${TMP}/logo.png" | grep -q "PNG image"

echo "[4] Testing simultaneous direct TCP :18720 access"
EXP_VER=$(grep '^version' "${TMP}/manifest" | awk -F= '{print $2}' | tr -d ' \r\n')
curl -sf "http://127.0.0.1:18720/api/v1/health" | grep -q "\"version\":\"${EXP_VER}\""

echo "[5] Running cmd/main stop & verifying cleanup"
"${TMP}/cmd/main" stop
test ! -S "${TMP}/app/app.sock"

echo "=== fnOS .fpk Full Lifecycle + app.sock + TCP 18720 E2E PASSED ==="
