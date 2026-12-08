#!/usr/bin/env bash
set -euo pipefail

export PATH="${HOME}/.cargo/bin:${PATH}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export CARGO_TARGET_DIR="${HOME}/.cache/tokikey-build/core-target"

echo "=== [1/2] Running tokikey-core tests (RFC4226 / RFC6238 / Steam / URI / Migration / Crypto) ==="
(cd "${ROOT}/core" && cargo test)

echo "=== [2/2] Running tokikey-server vet & unit tests ==="
(cd "${ROOT}/server" && go vet ./... && go test -v ./...)

echo "=== All core & server tests passed! ==="
