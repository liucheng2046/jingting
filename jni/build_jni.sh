#!/usr/bin/env bash
# Build libopusmt_jni.so (arm64) without the NDK: clang cross-compile,
# JDK jni.h + minimal libc shims (jni/shim), link against the bundled
# sherpa-onnx libonnxruntime.so so the recorded symbol version
# (VERS_1.28.2) matches the core library shipped in the APK, plus empty
# stub libc/libm/libdl (soname only; real bionic resolves at runtime).
set -euo pipefail
cd "$(dirname "$0")/.."
STUBS="$(mktemp -d)"
trap 'rm -rf "$STUBS"' EXIT
# stub libc with the symbols we reference (soname + names only)
cat > "$STUBS/stub.c" <<'STUB'
void* malloc(unsigned long n){return 0;} void* calloc(unsigned long a,unsigned long b){return 0;}
void free(void* p){} int snprintf(char* b,unsigned long n,const char* f,...){return 0;}
void* memcpy(void* d,const void* s,unsigned long n){return d;}
void* memset(void* d,int v,unsigned long n){return d;}
unsigned long strlen(const char* s){return 0;}
STUB
clang --target=aarch64-linux-android26 -nostdlib -shared -Wl,-soname,libc.so -o "$STUBS/libc.so" "$STUBS/stub.c"
for l in libm libdl; do
  clang --target=aarch64-linux-android26 -nostdlib -shared \
    -Wl,-soname,$l.so -o "$STUBS/$l.so" -x c /dev/null
done
JDK="$HOME/workspace/android-toolchain/jdk17"
clang --target=aarch64-linux-android26 -O2 -fPIC -shared -nostdlib -nostdinc \
  -isystem "$(clang -print-resource-dir)/include" \
  -Ijni/shim -I"$JDK/include" -I"$JDK/include/linux" -Ijni \
  jni/opus_mt_jni.c -o libs/arm64-v8a/libopusmt_jni.so \
  -L"$STUBS" -Llibs/arm64-v8a -lonnxruntime -lc -lm -ldl \
  -Wl,-soname,libopusmt_jni.so -Wl,--no-undefined
echo "built libs/arm64-v8a/libopusmt_jni.so"
readelf -d libs/arm64-v8a/libopusmt_jni.so | grep -E "NEEDED|SONAME"
nm -D libs/arm64-v8a/libopusmt_jni.so | grep -E " T Java_| U OrtGet"
