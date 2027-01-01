#!/usr/bin/env bash
# Build libhymt_jni.so (arm64) with NDK r27c, statically linking
# libllama/libggml from llama.cpp PR #22836 (STQ1_0 kernel).
# NOTE: the published Hy-MT GGUF stores STQ1_0 tensors as ggml type 42;
# PR head renumbered it to 43, so ggml.h must map STQ1_0=42 (Q2_0=43)
# or model loading fails with tensor offset mismatch.
set -euo pipefail
cd "$(dirname "$0")/.."
HB="$HOME/workspace/hymt-build"
NDK="$HB/android-ndk-r27c"
CXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang++"
"$CXX" -O3 -fPIC -shared -std=c++17 \
  -I"$HB/llama-pr/include" -I"$HB/llama-pr/ggml/include" \
  jni/hymt_jni.cpp -o libs/arm64-v8a/libhymt_jni.so \
  -Wl,--whole-archive \
  "$HB/build-android/src/libllama.a" \
  "$HB/build-android/ggml/src/libggml.a" \
  "$HB/build-android/ggml/src/libggml-cpu.a" \
  "$HB/build-android/ggml/src/libggml-base.a" \
  -Wl,--no-whole-archive \
  -llog -landroid -ldl -lm \
  -Wl,-soname,libhymt_jni.so
cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" \
  libs/arm64-v8a/
echo built; ls -lh libs/arm64-v8a/libhymt_jni.so libs/arm64-v8a/libc++_shared.so
