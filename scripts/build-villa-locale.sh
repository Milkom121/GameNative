#!/usr/bin/env bash
# Builds libvilla_locale.so (see app/src/main/cpp/villa_locale.c) into jniLibs.
set -e
cd "$(dirname "$0")/.."
NDK="${ANDROID_NDK_HOME:-$(ls -d "${LOCALAPPDATA:-$HOME}/Android/Sdk/ndk/"*/ | tail -1)}"
CC="$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/clang* | grep -E '/clang(\.exe)?$')"
"$CC" --target=aarch64-linux-android29 -shared -fPIC -O2 -Wall -Wextra -Werror -s \
  -Wl,-z,max-page-size=16384 -Wl,-soname,libvilla_locale.so \
  -o app/src/main/jniLibs/arm64-v8a/libvilla_locale.so app/src/main/cpp/villa_locale.c
