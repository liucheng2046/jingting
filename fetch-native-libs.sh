#!/usr/bin/env bash
# Fetch native libraries that are not stored in this repository:
#   libs/arm64-v8a/libonnxruntime.so      (ONNX Runtime, via sherpa-onnx)
#   libs/arm64-v8a/libsherpa-onnx-jni.so  (sherpa-onnx JNI)
#   assets/silero_vad.onnx                (Silero VAD model)
# Source: official sherpa-onnx GitHub releases (k2-fsa/sherpa-onnx),
# version v2.0.4, matching THIRD_PARTY_NOTICES.md.
# libopusmt_jni.so is NOT downloaded: build it from jni/opus_mt_jni.c with
#   bash jni/build_jni.sh
# (needs clang; links against the libonnxruntime.so fetched here, so run
# this script first.)
# libhymt_jni.so + libc++_shared.so are NOT downloaded either: build them
# with bash jni/build_hymt.sh (needs Android NDK r27c + a llama.cpp checkout
# including the STQ1_0 kernel from PR #22836; note the published Hy-MT GGUF
# uses STQ1_0 tensor type id 42, see comments in jni/build_hymt.sh).
# The Hy-MT model itself (~440MB GGUF) is downloaded in-app at runtime.
set -euo pipefail
cd "$(dirname "$0")"

VERSION="v2.0.4"
ARCHIVE="sherpa-onnx-${VERSION}-android.tar.bz2"
ARCHIVE_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/${VERSION}/${ARCHIVE}"
VAD_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"

# Expected SHA-256 of the files as shipped in jingting v0.40.
SHA_ONNXRUNTIME="33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1"
SHA_SHERPA_JNI="1df70a2f964d0a5d0ecc91c68fb989c2d3e65a012da20d64e7118994dac49853"
SHA_SILERO_VAD="9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

fail() { echo "ERROR: $*" >&2; exit 1; }

command -v curl >/dev/null 2>&1 || command -v wget >/dev/null 2>&1 \
  || fail "need curl or wget to download native libraries"
command -v tar >/dev/null 2>&1 || fail "need tar to extract $ARCHIVE"

download() { # url dest
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 3 -o "$2" "$1" || fail "download failed: $1 (check network / proxy, or download manually and place the file at $2)"
  else
    wget -O "$2" "$1" || fail "download failed: $1 (check network / proxy, or download manually and place the file at $2)"
  fi
}

check_sha() { # file expected
  local actual
  if command -v sha256sum >/dev/null 2>&1; then
    actual="$(sha256sum "$1" | awk '{print $1}')"
  elif command -v shasum >/dev/null 2>&1; then
    actual="$(shasum -a 256 "$1" | awk '{print $1}')"
  else
    echo "WARN: no sha256sum/shasum found, skipping checksum for $1" >&2
    return 0
  fi
  [ "$actual" = "$2" ] || fail "SHA-256 mismatch for $1
  expected: $2
  actual:   $actual
The upstream file may have changed; verify you fetched sherpa-onnx $VERSION, or update the hashes in this script after checking the new file."
  echo "OK  $1 (sha256 verified)"
}

mkdir -p libs/arm64-v8a assets
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

if [ -f libs/arm64-v8a/libonnxruntime.so ] && [ -f libs/arm64-v8a/libsherpa-onnx-jni.so ]; then
  echo "Native libs already present, verifying checksums..."
else
  echo "Downloading $ARCHIVE ..."
  download "$ARCHIVE_URL" "$TMP/$ARCHIVE"
  tar -xjf "$TMP/$ARCHIVE" -C "$TMP" || fail "failed to extract $ARCHIVE"
  for lib in libonnxruntime.so libsherpa-onnx-jni.so; do
    # Prefer the arm64-v8a copy wherever it sits in the archive layout.
    src="$(find "$TMP" -path '*arm64-v8a*' -name "$lib" | head -n 1)"
    [ -n "$src" ] || src="$(find "$TMP" -name "$lib" | head -n 1)"
    [ -n "$src" ] || fail "$lib not found inside $ARCHIVE; archive layout may have changed. Download manually from https://github.com/k2-fsa/sherpa-onnx/releases/tag/$VERSION and place $lib in libs/arm64-v8a/"
    cp "$src" "libs/arm64-v8a/$lib"
  done
fi
check_sha libs/arm64-v8a/libonnxruntime.so "$SHA_ONNXRUNTIME"
check_sha libs/arm64-v8a/libsherpa-onnx-jni.so "$SHA_SHERPA_JNI"

if [ -f assets/silero_vad.onnx ]; then
  echo "assets/silero_vad.onnx already present, verifying checksum..."
else
  echo "Downloading silero_vad.onnx ..."
  download "$VAD_URL" assets/silero_vad.onnx
fi
check_sha assets/silero_vad.onnx "$SHA_SILERO_VAD"

if [ ! -f libs/arm64-v8a/libopusmt_jni.so ]; then
  echo
  echo "NOTE: libs/arm64-v8a/libopusmt_jni.so is still missing."
  echo "Build it (needs clang) with:  bash jni/build_jni.sh"
fi
echo "Native libraries ready."
