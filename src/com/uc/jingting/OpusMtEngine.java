package com.uc.jingting;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * v0.30: OPUS-MT (MarianMT en->zh, quantized ONNX) offline translation.
 * Native side is jni/opus_mt_jni.c, a minimal bridge over the ONNX Runtime
 * C API of the libonnxruntime.so already bundled for sherpa-onnx (the
 * official ORT Java JNI references symbol version VERS_1.28.0 while the
 * bundled core defines VERS_1.28.2, so it cannot be reused directly).
 * Always runs in the ":offline" process via OfflineService.
 */
public class OpusMtEngine {
    private static boolean libsLoaded = false;
    private long handle = 0;
    private final Core.MtTokenizer tokenizer;

    private static native long nativeCreate(String encPath, String decPath, int threads);
    private static native int[] nativeTranslate(long handle, int[] srcIds, int maxLen);
    private static native void nativeDestroy(long handle);
    private static native String nativeLastError();

    public OpusMtEngine(File encoder, File decoder, File tokenizerFile) throws Exception {
        synchronized (OpusMtEngine.class) {
            if (!libsLoaded) {
                // core first: libopusmt_jni.so links against it
                System.loadLibrary("onnxruntime");
                System.loadLibrary("opusmt_jni");
                libsLoaded = true;
            }
        }
        String json;
        try (InputStream in = new FileInputStream(tokenizerFile)) {
            byte[] buf = new byte[(int) tokenizerFile.length()];
            int off = 0;
            int n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                off += n;
            json = new String(buf, 0, off, StandardCharsets.UTF_8);
        }
        tokenizer = new Core.MtTokenizer(json);
        int threads = Math.max(2, Math.min(6,
            Runtime.getRuntime().availableProcessors()));
        handle = nativeCreate(encoder.getAbsolutePath(), decoder.getAbsolutePath(),
            threads);
        if (handle == 0) {
            String err = nativeLastError();
            throw new Exception("离线翻译模型加载失败"
                + (err == null || err.isEmpty() ? "" : "：" + err));
        }
    }

    /** Translate one English sentence to Chinese. Blocking; worker thread only. */
    public String translate(String english) throws Exception {
        if (handle == 0) throw new Exception("离线翻译引擎已关闭");
        String text = english == null ? "" : english.trim();
        if (text.isEmpty()) return "";
        int[] src = tokenizer.encode(text);
        int[] tgt = nativeTranslate(handle, src, Core.mtMaxTargetLen(src.length));
        if (tgt == null) {
            String err = nativeLastError();
            throw new Exception("离线翻译失败"
                + (err == null || err.isEmpty() ? "" : "：" + err));
        }
        return tokenizer.decode(tgt);
    }

    public void close() {
        if (handle != 0) {
            nativeDestroy(handle);
            handle = 0;
        }
    }
}
