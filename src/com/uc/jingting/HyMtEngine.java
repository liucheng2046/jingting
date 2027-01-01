package com.uc.jingting;

import java.io.File;

/**
 * v0.43: Tencent Hy-MT1.5-1.8B-1.25bit offline translation via llama.cpp
 * (STQ1_0 kernel, PR #22836) through jni/hymt_jni.cpp. Runs only in the
 * ":offline" process (OfflineService) so a native crash / OOM kill there
 * cannot flash-exit the app. Model (~440MB GGUF) is downloaded in-app,
 * not bundled in the APK. Greedy decoding, one cue at a time with the
 * previous cue as reference context: pairing stays exact one-to-one.
 */
public class HyMtEngine {
    static {
        // libc++_shared ships in the APK next to libhymt_jni.so
        System.loadLibrary("hymt_jni");
    }

    private long handle;

    private static native long nativeLoad(String modelPath, int nThreads);
    private static native String nativeTranslate(long handle, String prompt,
                                                 int maxTokens);
    private static native void nativeFree(long handle);

    public HyMtEngine(File modelFile) throws Exception {
        if (!modelFile.exists() || modelFile.length() != Core.HYMT_MODEL_BYTES)
            throw new Exception("Hy-MT 模型文件不完整，请到「设置 → 离线翻译」重新下载");
        int threads = Math.max(2, Math.min(6,
            Runtime.getRuntime().availableProcessors() - 2));
        handle = nativeLoad(modelFile.getAbsolutePath(), threads);
        if (handle == 0)
            throw new Exception("Hy-MT 模型加载失败（文件可能损坏或内存不足），"
                + "请重新下载模型或改用 OPUS-MT/云端");
    }

    /** Translate one English cue; prevText is reference context (may be ""). */
    public String translate(String text, String prevText) throws Exception {
        if (handle == 0) throw new Exception("Hy-MT 引擎已关闭");
        String prompt = Core.hymtPrompt(text, prevText);
        // output budget scales with input; subtitles are short
        int maxTokens = Math.max(48, Math.min(320, text.length() * 2));
        String raw = nativeTranslate(handle, prompt, maxTokens);
        if (raw == null) throw new Exception("Hy-MT 推理失败（内存不足？）");
        return Core.cleanHymtOutput(raw);
    }

    public void close() {
        if (handle != 0) {
            nativeFree(handle);
            handle = 0;
        }
    }
}
