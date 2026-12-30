#!/usr/bin/env bash
# Builds the small git program in git/ for Android and drops it into the app as a "native library",
# next to cloudflared and for the same reasons. See build-cloudflared.sh.
#
# Needs: Go, and the Android NDK (ANDROID_NDK_HOME, or ANDROID_NDK_LATEST_HOME on GitHub runners).
#
# Usage: scripts/build-git.sh [abi ...]   (default: arm64-v8a armeabi-v7a)
set -euo pipefail

API_LEVEL=28 # matches minSdk
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/app/src/main/jniLibs"

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "error: set ANDROID_NDK_HOME to an Android NDK install" >&2
  exit 1
fi
TOOLCHAIN="$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)"

abis=("$@")
[ ${#abis[@]} -eq 0 ] && abis=(arm64-v8a armeabi-v7a)

cd "$ROOT/git"
export CGO_ENABLED=1 GOOS=android
for abi in "${abis[@]}"; do
  case "$abi" in
    arm64-v8a)   arch=arm64; cc="aarch64-linux-android$API_LEVEL-clang"; unset GOARM ;;
    armeabi-v7a) arch=arm;   cc="armv7a-linux-androideabi$API_LEVEL-clang"; export GOARM=7 ;;
    x86_64)      arch=amd64; cc="x86_64-linux-android$API_LEVEL-clang"; unset GOARM ;;
    *) echo "error: unsupported ABI $abi" >&2; exit 1 ;;
  esac
  echo "Building the git program for $abi"
  mkdir -p "$OUT/$abi"
  GOARCH="$arch" CC="$TOOLCHAIN/$cc" go build -mod=readonly -trimpath -ldflags="-s -w" -o "$OUT/$abi/libldhgit.so" .
  ls -l "$OUT/$abi/libldhgit.so"
done
