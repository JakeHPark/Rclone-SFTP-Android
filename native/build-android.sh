#!/usr/bin/env bash
set -euo pipefail

out="${1:?Missing output path}"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_NDK_HOME}/ndk/28.2.13676358}"
case "$(uname -s)" in
  Linux) host=linux-x86_64 ;;
  Darwin) host=darwin-x86_64 ;;
  *) echo "Use Linux or macOS to build the Android executable." >&2; exit 1 ;;
esac

cc="$ndk/toolchains/llvm/prebuilt/$host/bin/aarch64-linux-android30-clang"
if [ ! -x "$cc" ]; then
  echo "Android NDK compiler missing: $cc" >&2
  exit 1
fi

cd -- "$(dirname -- "$0")"
mkdir -p -- "$(dirname -- "$out")"
GOOS=android GOARCH=arm64 CGO_ENABLED=1 CC="$cc" go build \
  -mod=readonly -trimpath -buildmode=pie \
  -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384' \
  -o "$out" .
