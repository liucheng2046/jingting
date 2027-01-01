#!/usr/bin/env bash
# v0.44: title translation + remove phone system/builtin-AI translation sources.
# v0.43: Hy-MT offline translation (llama.cpp STQ1_0) + builtin-AI probe.
# v0.42: podcast search/RSS preview+import (free materials removed), category picker, system translation.
# v0.41: free materials (VOA/BBC RSS + LibriVox) + shorter search hint.
# v0.40: video-first compact layout + 2.0x speed.
# v0.39: shadowing word-by-word score (offline-first) + background playback FGS.
# v0.38: geometric glyph hit test for inline 解析/✎ (blank area plays cue).
# v0.37: exact MP3 frame-index byte-offset tap seek + inline 解析/✎ after translation.
# v0.36: tap-cue seek lead-in 350ms + tighter landing check; 解析/✎ bottom-right row.
# v0.35: fix empty cue-fix menu (setMessage+setItems drops list; custom view) + subtle pencil entry.
# v0.34: single-cue re-recognize (clip +-0.5s, offline/cloud) + manual edit/split/merge.
# v0.33: manual cover refresh (single + batch, force bypass caches, cloud second chance for downloaded items).
# v0.32: status chips trimmed to five; delete entry vs clear downloads vs clear subtitles.
# v0.31: embedded cover art (local picture/frame, Baidu thumbs, cloud head Range + ID3/MP4 parse, disk+memory cache).
# Manual build: aapt2 + javac + d8 + zipalign + apksigner (no Gradle/AndroidX).
# v0.30: OPUS-MT offline translation (jni/opus_mt_jni.c bridge on the
# bundled ORT core; model downloaded in-app, not in APK).
# v0.29: missed-sentence rescue pass + cue timing precision (lead-in,
# word timestamps, SEEK_CLOSEST).
# v0.28: subtitle/translation shift repair + intro-music hallucination filter.
# v0.27: fix inconsistent recommended-sort comparator (total-order tuple).
# v0.26: playlist natural sort + sort panel + episode-range jump.
# v0.25: vocab panorama cards + SM-2 SRS training (flip/choice/spelling/cloze).
# v0.24: Silero VAD non-speech rejection + hallucination filter,
# auto-hiding fullscreen icon, hardened tap-cue seek.
# v0.23: no auto-pronounce + full video (surface-deferred prepare,
# embedded subtitle extraction, audio-track cloud transcription).
# v0.22: word-card/TTS/garbage-cue/settings-grid fixes.
# v0.21: sherpa-onnx v2.0.4 / ORT 1.28.2 (SM8850 SME2 SIGILL fix) + self-test.
# v0.19: bundles sherpa-onnx (v2.0.4 since v0.21) arm64-v8a native libs (libs/arm64-v8a/,
# stored uncompressed + page-aligned so they can be extracted/loaded) and the
# official sherpa-onnx Java API sources (src/com/k2fsa/sherpa/onnx/).
# See THIRD_PARTY_NOTICES.md. The ~240MB SenseVoice model is NOT in the APK;
# the app downloads it at runtime.
set -euo pipefail
cd "$(dirname "$0")"
TC="${ANDROID_TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="$TC/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TC/sdk/build-tools/35.0.0"
ANDROID_JAR="$TC/sdk/platforms/android-34/android.jar"
OUT="${APK_OUT:-$HOME/workspace/your_files/jingting-android}"
rm -rf build/classes build/dex build/gen build/native build/res.zip
mkdir -p build/classes build/dex "$OUT"

# 1. resources + manifest -> base apk + R.java
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml --java build/gen -A assets build/res.zip

# 2. compile java
find src build/gen -name '*.java' > build/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 \
  -cp "$ANDROID_JAR" -d build/classes @build/sources.txt

# 3. dex
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class')

# 4. package: base.apk + classes.dex + native libs (stored, not deflated,
# so extractNativeLibs / direct loading works; zipalign -p page-aligns .so)
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
mkdir -p build/native/lib/arm64-v8a
cp libs/arm64-v8a/libonnxruntime.so libs/arm64-v8a/libsherpa-onnx-jni.so \
  libs/arm64-v8a/libopusmt_jni.so libs/arm64-v8a/libhymt_jni.so \
  libs/arm64-v8a/libc++_shared.so build/native/lib/arm64-v8a/
(cd build/native && zip -q -0 -r ../unsigned.apk lib)
"$BT/zipalign" -f -P 16 4 build/unsigned.apk build/aligned.apk

# 5. debug key + sign
if [ ! -f build/debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/debug.keystore \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Jingting,C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android \
  --key-pass pass:android --min-sdk-version 21 --v1-signing-enabled=true --v2-signing-enabled=true --v3-signing-enabled=true \
  --out "$OUT/jingting-v0.44.apk" build/aligned.apk
echo "APK: $OUT/jingting-v0.44.apk"
"$BT/apksigner" verify --verbose --min-sdk-version 21 "$OUT/jingting-v0.44.apk"
"$BT/zipalign" -c -P 16 -v 4 "$OUT/jingting-v0.44.apk" | grep -E "\.so|Verification"
"$BT/aapt2" dump badging "$OUT/jingting-v0.44.apk"
unzip -l "$OUT/jingting-v0.44.apk" | grep -E 'lib/|classes' || true
ls -lh "$OUT/jingting-v0.44.apk"
sha256sum "$OUT/jingting-v0.44.apk"
