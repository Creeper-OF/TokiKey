#!/usr/bin/env bash
set -euo pipefail

export PATH="${HOME}/.cargo/bin:${PATH}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_CACHE="${HOME}/.cache/tokikey-build"
mkdir -p "${BUILD_CACHE}" "${ROOT}/releases/server" "${ROOT}/releases/desktop"

echo "=== [1/3] Building Go sync server (linux/amd64, linux/arm64, windows/amd64) ==="
(
  cd "${ROOT}/server"
  CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -trimpath -ldflags="-s -w" -o "${ROOT}/releases/server/tokikey-server-linux-amd64" ./cmd/tokikey-server
  CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -trimpath -ldflags="-s -w" -o "${ROOT}/releases/server/tokikey-server-linux-arm64" ./cmd/tokikey-server
  CGO_ENABLED=0 GOOS=windows GOARCH=amd64 go build -trimpath -ldflags="-s -w" -o "${ROOT}/releases/server/tokikey-server-windows-amd64.exe" ./cmd/tokikey-server
)

echo "=== [2/3] Cross-compiling Tauri v2 PC Desktop (x86_64-pc-windows-gnu) ==="
export CARGO_TARGET_DIR="${BUILD_CACHE}/desktop-target"
export CC_x86_64_pc_windows_gnu=x86_64-w64-mingw32-gcc
export AR_x86_64_pc_windows_gnu=x86_64-w64-mingw32-ar
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=x86_64-w64-mingw32-gcc

(
  cd "${ROOT}/desktop/src-tauri"
  cargo build --release --target x86_64-pc-windows-gnu
)

cp -f "${CARGO_TARGET_DIR}/x86_64-pc-windows-gnu/release/tokikey-desktop.exe" "${ROOT}/releases/desktop/tokikey-desktop.exe"
if [[ -f "${CARGO_TARGET_DIR}/x86_64-pc-windows-gnu/release/WebView2Loader.dll" ]]; then
  cp -f "${CARGO_TARGET_DIR}/x86_64-pc-windows-gnu/release/WebView2Loader.dll" "${ROOT}/releases/desktop/WebView2Loader.dll"
fi

echo "=== [3/3] Release artifacts ready ==="
ls -lh "${ROOT}/releases/desktop/tokikey-desktop.exe" "${ROOT}/releases/server/"
