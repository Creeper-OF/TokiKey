#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="${HOME}/Android/Sdk"
export ANDROID_SDK_ROOT="${ANDROID_HOME}"

GRADLE_BIN="$(find "${HOME}/.gradle/wrapper/dists" -name gradle -type f | head -n 1)"
if [[ -z "${GRADLE_BIN}" ]]; then
  echo "Gradle binary not found in ~/.gradle/wrapper/dists" >&2
  exit 1
fi

BUILD_ROOT="${HOME}/.cache/tokikey-build/android-build"
GRADLE_CACHE="${HOME}/.cache/tokikey-build/android-project-cache"
mkdir -p "${BUILD_ROOT}" "${GRADLE_CACHE}" "${ROOT}/releases/android"

echo "=== [1/3] Running Android Kotlin Core unit tests (spec/test-vectors.json) ==="
(
  cd "${ROOT}/android"
  "${GRADLE_BIN}" --no-daemon \
    --project-cache-dir "${GRADLE_CACHE}" \
    -PtokikeyBuildDir="${BUILD_ROOT}" \
    :app:testFullDebugUnitTest
)

echo "=== [2/3] Assembling Full & Offline Release APKs ==="
(
  cd "${ROOT}/android"
  "${GRADLE_BIN}" --no-daemon \
    --project-cache-dir "${GRADLE_CACHE}" \
    -PtokikeyBuildDir="${BUILD_ROOT}" \
    :app:assembleFullRelease :app:assembleOfflineRelease
)

FULL_APK="${BUILD_ROOT}/app/outputs/apk/full/release/app-full-release.apk"
OFFLINE_APK="${BUILD_ROOT}/app/outputs/apk/offline/release/app-offline-release.apk"

cp -f "${FULL_APK}" "${ROOT}/releases/android/tokikey-android-full-v1.5.1.apk"
cp -f "${OFFLINE_APK}" "${ROOT}/releases/android/tokikey-android-offline-v1.5.1.apk"

echo "=== [3/3] Verifying APK permissions & sizes ==="
AAPT2="${ANDROID_HOME}/build-tools/35.0.0/aapt2"
echo "--- Full APK permissions ---"
"${AAPT2}" dump permissions "${ROOT}/releases/android/tokikey-android-full-v1.5.1.apk"
echo "--- Offline APK permissions (must have NO INTERNET) ---"
"${AAPT2}" dump permissions "${ROOT}/releases/android/tokikey-android-offline-v1.5.1.apk"
if "${AAPT2}" dump permissions "${ROOT}/releases/android/tokikey-android-offline-v1.5.1.apk" | grep -q "android.permission.INTERNET"; then
  echo "ERROR: Offline APK unexpectedly declares INTERNET permission!" >&2
  exit 1
fi

ls -lh "${ROOT}/releases/android/"
