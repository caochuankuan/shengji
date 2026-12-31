#!/usr/bin/env bash
# Builds libshengji.so (tinyasr + JNI bridge) into app/src/main/jniLibs.
# Usage: scripts/build-native.sh [arm64-v8a] [x86_64]
#        scripts/build-native.sh host   -> native/build/host/libshengji.so for JVM tests
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/native/tinyasr"
OUT="$ROOT/native/build"
API=26

link() { # cc out lib extra...
  local cc="$1" out="$2" lib="$3"; shift 3
  mkdir -p "$(dirname "$out")"
  "$cc" -O2 -shared -fPIC -fvisibility=hidden -I"$SRC/include" "$@" \
    -o "$out" "$ROOT/native/jni.c" "$lib" \
    -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,-z,max-page-size=16384 -s -lm -ldl
}

build_one() {
  local abi="$1" target
  case "$abi" in
    arm64-v8a) target=aarch64-linux-android ;;
    x86_64) target=x86_64-linux-android ;;
    host)
      local jh="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
      (cd "$SRC" && CARGO_TARGET_DIR="$OUT/target" cargo build --release --features c-api)
      link "${CC:-cc}" "$OUT/host/libshengji.so" "$OUT/target/release/libtinyasr.a" \
        -I"$jh/include" -I"$jh/include/linux" -lpthread
      return ;;
    *) echo "unknown ABI: $abi" >&2; exit 1 ;;
  esac
  local ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
  if [ -z "$ndk" ]; then
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -z "$sdk" ] && [ -f "$ROOT/local.properties" ]; then
      sdk="$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties")"
    fi
    ndk="$(ls -d "$sdk"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
  fi
  [ -n "$ndk" ] && [ -d "$ndk" ] || { echo "Android NDK not found. Set ANDROID_NDK_HOME." >&2; exit 1; }
  local cc
  cc="$(ls "$ndk"/toolchains/llvm/prebuilt/*/bin/"$target$API-clang" | head -1)"
  rustup target add "$target" >/dev/null
  (cd "$SRC" && CARGO_TARGET_DIR="$OUT/target" cargo build --release --features c-api --target "$target")
  link "$cc" "$ROOT/app/src/main/jniLibs/$abi/libshengji.so" "$OUT/target/$target/release/libtinyasr.a"
  echo "built $abi"
}

[ $# -gt 0 ] || set -- arm64-v8a
for abi in "$@"; do build_one "$abi"; done
