# Third-party notices (offline transcription + translation)

## sherpa-onnx v2.0.4
- Java API sources under `src/com/k2fsa/sherpa/onnx/` and native library
  `libs/arm64-v8a/libsherpa-onnx-jni.so` are from the official sherpa-onnx
  v1.12.34 release (https://github.com/k2-fsa/sherpa-onnx), used unmodified.
- License: Apache License 2.0 (https://www.apache.org/licenses/LICENSE-2.0).
- Only the JNI library is bundled; per the upstream Android README,
  `libsherpa-onnx-c-api.so` / `libsherpa-onnx-cxx-api.so` are for non-JNI
  users and are not needed (and not included).

## ONNX Runtime
- `libs/arm64-v8a/libonnxruntime.so` is the ONNX Runtime build shipped in
  the official sherpa-onnx v2.0.4 Android package
  (https://github.com/microsoft/onnxruntime).
- License: MIT License.

## SenseVoiceSmall model (downloaded in-app, not bundled in the APK)
- `model.int8.onnx` (239,233,841 bytes) + `tokens.txt` (315,894 bytes) from
  `csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17`
  (SenseVoiceSmall int8 export for sherpa-onnx), downloaded at runtime from
  hf-mirror.com with huggingface.co as fallback into the app's private
  storage. The model is not redistributed inside this APK.

## Silero VAD model (bundled in APK assets since v0.24)
- `assets/silero_vad.onnx` (643,854 bytes) from the official sherpa-onnx
  release assets (https://github.com/k2-fsa/sherpa-onnx/releases,
  `silero_vad.onnx`), used unmodified for speech/non-speech segmentation
  so footsteps, phone rings and music are not sent to the recognizer.
- Silero VAD license: MIT License (https://github.com/snakers4/silero-vad).

## OPUS-MT en-zh model (downloaded in-app, not bundled in the APK)
- `encoder_model_quantized.onnx` (52,899,742 bytes),
  `decoder_model_quantized.onnx` (59,842,102 bytes) and `tokenizer.json`
  (6,380,952 bytes) from `Xenova/opus-mt-en-zh` (quantized ONNX export of
  Helsinki-NLP/opus-mt-en-zh, MarianMT), downloaded at runtime from
  hf-mirror.com with huggingface.co as fallback into the app's private
  storage. The model is not redistributed inside this APK.
- OPUS-MT models are released under CC BY 4.0
  (https://creativecommons.org/licenses/by/4.0/) by the Helsinki-NLP /
  OPUS-MT project (https://github.com/Helsinki-NLP/OPUS-MT).

## ONNX Runtime C API headers (jni/)
- `jni/onnxruntime_c_api.h`, `jni/onnxruntime_ep_c_api.h` and
  `jni/onnxruntime_error_code.h` are the official ONNX Runtime 1.28.0
  headers, vendored unmodified to compile `jni/opus_mt_jni.c`, a small
  original JNI bridge that runs OPUS-MT on the bundled
  `libonnxruntime.so` (see above). ONNX Runtime license: MIT.

## llama.cpp (bundled native library since v0.43)
- `libs/arm64-v8a/libhymt_jni.so` statically links llama.cpp/ggml
  (https://github.com/ggml-org/llama.cpp) including the STQ1_0 kernel
  from PR #22836 (Tencent AngelSlim), built unmodified with the Android
  NDK; `jni/hymt_jni.cpp` is an original small JNI bridge.
  `libs/arm64-v8a/libc++_shared.so` is the NDK C++ runtime.
- llama.cpp license: MIT License.

## Hy-MT1.5-1.8B-1.25bit model (downloaded in-app, not bundled)
- `Hy-MT1.5-1.8B-1.25bit.gguf` (461,860,704 bytes) from
  `AngelSlim/Hy-MT1.5-1.8B-1.25bit-GGUF`, downloaded at runtime from
  hf-mirror.com with huggingface.co as fallback into the app's private
  storage. The model is not redistributed inside this APK.
- Powered by Tencent HY. Tencent HY is licensed under the Tencent HY
  Community License Agreement, Copyright © 2025 Tencent. All Rights
  Reserved. The trademark rights of "Tencent HY" are owned by Tencent
  or its affiliate. (Territory excludes EU/UK/South Korea; see the
  License.txt in the model repository.)
