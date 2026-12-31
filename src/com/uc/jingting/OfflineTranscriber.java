package com.uc.jingting;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * v0.20 offline transcription engine, run inside OfflineService's separate
 * ":offline" process so a native abort in sherpa-onnx / onnxruntime (or an
 * LMK kill from the ~240MB model) cannot take the main app down with it.
 * Every risky step is breadcrumb-logged first; Java-side failures are
 * wrapped with the step name and reported to the main process.
 */
final class OfflineTranscriber {
    interface Callback {
        boolean cancelled();
        void progress(int pct, String message);
    }

    /** Failure tagged with the step that failed, for a readable dialog. */
    static final class StepException extends Exception {
        final String step;
        StepException(String step, String message) { super(message); this.step = step; }
        StepException(String step, Throwable cause) {
            super(cause.getClass().getSimpleName()
                + (cause.getMessage() == null ? "" : "：" + cause.getMessage()), cause);
            this.step = step;
        }
    }

    private final Context ctx;
    private final Callback cb;
    private static volatile boolean nativeLoaded = false;

    OfflineTranscriber(Context ctx, Callback cb) {
        this.ctx = ctx.getApplicationContext();
        this.cb = cb;
    }

    private void step(String step, String detail) {
        CrashLog.breadcrumb(ctx, step, detail);
    }

    /**
     * Explicit load order: onnxruntime first, then the JNI lib that links
     * against it. (The official Java API only loads sherpa-onnx-jni and
     * relies on the linker resolving its DT_NEEDED libonnxruntime.so;
     * loading both explicitly is harmless and makes failures attributable
     * to the exact library.)
     */
    private void ensureNativeLoaded() throws StepException {
        if (nativeLoaded) return;
        step(Core.OFFLINE_STEP_LOAD_ORT, "");
        try {
            System.loadLibrary("onnxruntime");
        } catch (Throwable t) {
            throw new StepException(Core.OFFLINE_STEP_LOAD_ORT, t);
        }
        step(Core.OFFLINE_STEP_LOAD_JNI, "");
        try {
            System.loadLibrary("sherpa-onnx-jni");
        } catch (Throwable t) {
            throw new StepException(Core.OFFLINE_STEP_LOAD_JNI, t);
        }
        nativeLoaded = true;
    }

    /**
     * Decode + segment + recognize one local file. Blocking; service
     * worker thread only. Progress: decode 0-20%, recognition 20-95%.
     */
    List<Core.Cue> transcribe(File file, File modelFile, File tokensFile)
            throws StepException {
        ensureNativeLoaded();
        step(Core.OFFLINE_STEP_DECODE, file.getName());
        float[] samples;
        try {
            samples = decodeAudioTo16kMono(file);
        } catch (StepException e) {
            throw e;
        } catch (Throwable t) {
            throw new StepException(Core.OFFLINE_STEP_DECODE, t);
        }
        if (cb.cancelled()) throw new StepException(Core.OFFLINE_STEP_DECODE, "已取消");
        if (samples.length < Core.OFFLINE_SAMPLE_RATE / 2)
            throw new StepException(Core.OFFLINE_STEP_DECODE,
                "音频太短或没解码出声音，请确认文件可正常播放");
        step(Core.OFFLINE_STEP_SEGMENT, samples.length + " samples");
        // v0.24: Silero VAD (bundled 643KB model) decides what is speech.
        // The old energy VAD sent footsteps/phone-ring/music to the
        // recognizer, which hallucinated "Yeah. Yeah. I." / "The.".
        // Silero returns no segment for non-speech, so those sounds are
        // never recognized. Energy VAD remains only as a fallback if the
        // VAD model itself fails to load/run.
        List<Core.AudioSegment> segments;
        try {
            segments = vadSegments(samples);
            step(Core.OFFLINE_STEP_SEGMENT, "silero-vad " + segments.size() + " speech segments");
        } catch (Throwable t) {
            step(Core.OFFLINE_STEP_SEGMENT, "silero-vad failed, energy fallback: " + t);
            segments = Core.segmentAudio(samples);
        }
        if (segments.isEmpty())
            throw new StepException(Core.OFFLINE_STEP_SEGMENT,
                "没检测到人声（可能是纯音乐/背景声/静音或音量太小），无法生成字幕");

        step(Core.OFFLINE_STEP_LOAD_MODEL, modelFile.getAbsolutePath());
        cb.progress(20, "正在加载离线模型…");
        com.k2fsa.sherpa.onnx.OfflineRecognizer recognizer = null;
        try {
            recognizer = createRecognizer(modelFile, tokensFile);
            List<Core.Cue> cues = new ArrayList<>();
            for (int i = 0; i < segments.size(); i++) {
                if (cb.cancelled())
                    throw new StepException(Core.OFFLINE_STEP_RECOGNIZE, "已取消");
                cb.progress(20 + 65 * (i + 1) / segments.size(),
                    "离线转录中 第 " + (i + 1) + "/" + segments.size()
                        + " 段（本地识别，播放不受影响）…");
                cues.addAll(recognizeSegment(recognizer, samples,
                    segments.get(i), (i + 1) + "/" + segments.size()));
            }
            // v0.29 rescue pass: re-recognize sound the VAD did not cover
            // (a sentence swallowed after a ringtone / under music) and
            // keep only complete-sentence results; ring/music/footstep
            // runs recognize as filler and are rejected by the gate.
            List<Core.AudioSegment> rescue = Core.rescueSegments(samples, segments);
            if (!rescue.isEmpty()) {
                step(Core.OFFLINE_STEP_RECOGNIZE,
                    "rescue " + rescue.size() + " uncovered segments");
                List<Core.Cue> rescueCues = new ArrayList<>();
                for (int i = 0; i < rescue.size(); i++) {
                    if (cb.cancelled())
                        throw new StepException(Core.OFFLINE_STEP_RECOGNIZE, "已取消");
                    cb.progress(85 + 10 * (i + 1) / rescue.size(),
                        "离线转录补漏检查中 第 " + (i + 1) + "/" + rescue.size()
                            + " 段（防漏句）…");
                    rescueCues.addAll(recognizeSegment(recognizer, samples,
                        rescue.get(i), "rescue " + (i + 1) + "/" + rescue.size()));
                }
                List<Core.Cue> accepted = Core.acceptRescueCues(rescueCues, cues);
                step(Core.OFFLINE_STEP_RECOGNIZE,
                    "rescue accepted " + accepted.size() + " cues");
                cues = Core.mergeRescueCues(cues, accepted);
            }
            // v0.24: drop filler-word hallucinations from any non-speech
            // that still slipped through (isolated/repeated "Yeah." etc.)
            cues = Core.filterTranscriptionCues(cues);
            if (cues.isEmpty())
                throw new StepException(Core.OFFLINE_STEP_RECOGNIZE,
                    "离线识别没有返回文字，请确认音频里有人声，或改用云端 AI字幕");
            step(Core.OFFLINE_STEP_DONE, cues.size() + " cues");
            return cues;
        } catch (StepException e) {
            throw e;
        } catch (Throwable t) {
            // UnsatisfiedLinkError / IllegalArgumentException (ptr==0) etc.
            throw new StepException(Core.OFFLINE_STEP_LOAD_MODEL, t);
        } finally {
            if (recognizer != null) {
                try { recognizer.release(); } catch (Throwable ignored) {}
            }
        }
    }


    /** Recognize one segment; breadcrumbs each native sub-step (v0.21). */
    private List<Core.Cue> recognizeSegment(
            com.k2fsa.sherpa.onnx.OfflineRecognizer recognizer,
            float[] samples, Core.AudioSegment seg, String label) {
        step(Core.OFFLINE_STEP_RECOGNIZE, label);
        com.k2fsa.sherpa.onnx.OfflineStream stream = null;
        try {
            step(Core.OFFLINE_STEP_RECOGNIZE, label + " createStream");
            stream = recognizer.createStream();
            step(Core.OFFLINE_STEP_RECOGNIZE, label + " acceptWaveform");
            stream.acceptWaveform(
                Arrays.copyOfRange(samples, seg.startSample, seg.endSample),
                Core.OFFLINE_SAMPLE_RATE);
            step(Core.OFFLINE_STEP_RECOGNIZE, label + " decode");
            recognizer.decode(stream);
            step(Core.OFFLINE_STEP_RECOGNIZE, label + " getResult");
            com.k2fsa.sherpa.onnx.OfflineRecognizerResult result =
                recognizer.getResult(stream);
            if (result == null) return new ArrayList<>();
            return Core.cuesFromTokens(result.getTokens(),
                result.getTimestamps(), result.getDurations(),
                seg.startSec(), seg.endSec(), result.getText());
        } finally {
            if (stream != null) stream.release();
        }
    }

    /**
     * v0.24 Silero VAD segmentation. The 643KB silero_vad.onnx is bundled
     * in APK assets (MIT, from the official sherpa-onnx release) and
     * extracted to private storage on first use. Verified locally with
     * sherpa-onnx Python: phone-ring tones and footstep thumps produce
     * zero speech segments, real speech is segmented normally.
     */
    private List<Core.AudioSegment> vadSegments(float[] samples) throws Exception {
        File vadModel = ensureVadModelFile();
        com.k2fsa.sherpa.onnx.SileroVadModelConfig silero =
            com.k2fsa.sherpa.onnx.SileroVadModelConfig.builder()
                .setModel(vadModel.getAbsolutePath())
                .setThreshold(0.35f) // v0.29: quiet/fast speech after ring/music
                .setMinSilenceDuration(0.25f)
                .setMinSpeechDuration(0.15f)
                .setWindowSize(512)
                .setMaxSpeechDuration(Core.OFFLINE_MAX_SEGMENT_SEC)
                .build();
        com.k2fsa.sherpa.onnx.VadModelConfig config =
            com.k2fsa.sherpa.onnx.VadModelConfig.builder()
                .setSileroVadModelConfig(silero)
                .setSampleRate(Core.OFFLINE_SAMPLE_RATE)
                .setNumThreads(1)
                .setDebug(false)
                .setProvider("cpu")
                .build();
        com.k2fsa.sherpa.onnx.Vad vad = new com.k2fsa.sherpa.onnx.Vad(config);
        try {
            List<long[]> spans = new ArrayList<>();
            for (int i = 0; i < samples.length; i += 512) {
                if (cb.cancelled())
                    throw new StepException(Core.OFFLINE_STEP_SEGMENT, "已取消");
                vad.acceptWaveform(Arrays.copyOfRange(samples, i,
                    Math.min(samples.length, i + 512)));
                while (!vad.empty()) {
                    com.k2fsa.sherpa.onnx.SpeechSegment seg = vad.front();
                    spans.add(new long[]{seg.getStart(),
                        seg.getStart() + seg.getSamples().length});
                    vad.pop();
                }
            }
            vad.flush();
            while (!vad.empty()) {
                com.k2fsa.sherpa.onnx.SpeechSegment seg = vad.front();
                spans.add(new long[]{seg.getStart(),
                    seg.getStart() + seg.getSamples().length});
                vad.pop();
            }
            return Core.normalizeVadSegments(spans, samples.length);
        } finally {
            try { vad.release(); } catch (Throwable ignored) {}
        }
    }

    /** Extract bundled silero_vad.onnx asset to private storage once. */
    private File ensureVadModelFile() throws Exception {
        File dir = new File(ctx.getFilesDir(), "offline");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, "silero_vad.onnx");
        if (out.exists() && out.length() == 643854L) return out;
        File tmp = new File(dir, "silero_vad.onnx.tmp");
        try (InputStream in = ctx.getAssets().open("silero_vad.onnx");
             java.io.OutputStream os = new java.io.FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        if (tmp.length() != 643854L) {
            tmp.delete();
            throw new IllegalStateException("silero_vad.onnx asset size mismatch");
        }
        if (out.exists()) out.delete();
        if (!tmp.renameTo(out)) throw new IllegalStateException("cannot install silero_vad.onnx");
        return out;
    }

    /**
     * SenseVoice recognizer with the exact config verified locally against
     * the same model files (sherpa-onnx Python 1.12.34 and 2.0.4, x86_64):
     * language default "" (=auto), use_itn=true, numThreads=2, provider=cpu,
     * greedy_search, feature sampleRate=16000/featureDim=80 (builder
     * defaults). v0.21 bundles sherpa-onnx v2.0.4 / ONNX Runtime 1.28.2:
     * the previous ORT 1.23.2 KleidiAI kernels execute SME2 instructions on
     * Snapdragon 8 Elite Gen 5 (SM8850, SME but no SME2, e.g. Xiaomi 17
     * Pro Max), SIGILL-crashing the first decode; fixed upstream in
     * ORT >= 1.24.3, and 1.28 also fixes SM8850 miscomputation in 1.27.
     */
    private com.k2fsa.sherpa.onnx.OfflineRecognizer createRecognizer(
            File modelFile, File tokensFile) {
        // v0.22: language "en" by default (settings can switch to auto).
        // Auto-detect misheard intro music as Japanese kana ("で。").
        String language = Core.normalizeOfflineLanguage(ctx
            .getSharedPreferences("jingting", Context.MODE_PRIVATE)
            .getString("offline_language", "en"));
        com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig senseVoice =
            com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig.builder()
                .setModel(modelFile.getAbsolutePath())
                .setLanguage(language)
                .setInverseTextNormalization(true)
                .build();
        com.k2fsa.sherpa.onnx.OfflineModelConfig modelConfig =
            com.k2fsa.sherpa.onnx.OfflineModelConfig.builder()
                .setSenseVoice(senseVoice)
                .setTokens(tokensFile.getAbsolutePath())
                .setNumThreads(2)
                .setDebug(false)
                .setProvider("cpu")
                .build();
        com.k2fsa.sherpa.onnx.OfflineRecognizerConfig config =
            com.k2fsa.sherpa.onnx.OfflineRecognizerConfig.builder()
                .setOfflineModelConfig(modelConfig)
                .setDecodingMethod("greedy_search")
                .build();
        return new com.k2fsa.sherpa.onnx.OfflineRecognizer(config);
    }

    /**
     * v0.21 engine self-test: load native libs + model and run one real
     * decode on 2s of synthetic audio (440Hz tone bursts), exercising the
     * exact path that crashed on SM8850. Returns a human-readable report;
     * a native crash kills only this ":offline" process and the main app
     * reports the breadcrumb step. Blocking; service worker thread only.
     */
    String selfTest(File modelFile, File tokensFile) throws StepException {
        long t0 = System.currentTimeMillis();
        ensureNativeLoaded();
        String version = "";
        try { version = com.k2fsa.sherpa.onnx.VersionInfo.getVersion(); }
        catch (Throwable ignored) {}
        step(Core.OFFLINE_STEP_LOAD_MODEL, "selftest " + modelFile.getAbsolutePath());
        com.k2fsa.sherpa.onnx.OfflineRecognizer recognizer = null;
        com.k2fsa.sherpa.onnx.OfflineStream stream = null;
        try {
            recognizer = createRecognizer(modelFile, tokensFile);
            long tLoad = System.currentTimeMillis() - t0;
            float[] samples = Core.selfTestSamples();
            step(Core.OFFLINE_STEP_RECOGNIZE, "selftest createStream");
            stream = recognizer.createStream();
            step(Core.OFFLINE_STEP_RECOGNIZE, "selftest acceptWaveform");
            stream.acceptWaveform(samples, Core.OFFLINE_SAMPLE_RATE);
            step(Core.OFFLINE_STEP_RECOGNIZE, "selftest decode");
            long t1 = System.currentTimeMillis();
            recognizer.decode(stream);
            long tDecode = System.currentTimeMillis() - t1;
            step(Core.OFFLINE_STEP_RECOGNIZE, "selftest getResult");
            com.k2fsa.sherpa.onnx.OfflineRecognizerResult result =
                recognizer.getResult(stream);
            String text = result == null ? "" : result.getText();
            step(Core.OFFLINE_STEP_DONE, "selftest ok");
            return "离线引擎自检通过 ✓\n"
                + "sherpa-onnx 版本：" + (version.isEmpty() ? "未知" : version) + "\n"
                + "模型加载耗时：" + tLoad + " ms\n"
                + "测试音频识别耗时：" + tDecode + " ms（2 秒合成音频）\n"
                + "识别输出：" + (text == null || text.trim().isEmpty()
                    ? "（无文字，合成音频正常）" : text.trim()) + "\n"
                + "可以正常使用离线生成字幕了。";
        } catch (Throwable t) {
            throw new StepException(Core.OFFLINE_STEP_LOAD_MODEL, t);
        } finally {
            if (stream != null) { try { stream.release(); } catch (Throwable ignored) {} }
            if (recognizer != null) { try { recognizer.release(); } catch (Throwable ignored) {} }
        }
    }

    /**
     * Decode a local media file (mp3/m4a/aac/wav/video audio track) to
     * 16kHz mono float PCM via MediaExtractor+MediaCodec, resampling each
     * decoded chunk incrementally (v0.20: no whole-file input-rate buffer).
     * WAV PCM is parsed directly. Blocking; worker thread only.
     */
    // v0.23: package-private so cloud transcription can reuse the same
    // decode path to extract a video's audio track before upload.
    float[] decodeAudioTo16kMono(File file) throws StepException {
        if (file.getName().toLowerCase(Locale.US).endsWith(".wav")) {
            float[] wav = decodeWavFile(file);
            if (wav != null) return wav;
        }
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            try {
                extractor.setDataSource(file.getAbsolutePath());
            } catch (Exception e) {
                throw new StepException(Core.OFFLINE_STEP_DECODE,
                    "无法打开媒体文件解码（格式可能不支持，"
                        + "离线转录支持 mp3/m4a/aac/wav 及视频音轨）：" + e.getMessage());
            }
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; format = f; break; }
            }
            if (track < 0 || format == null)
                throw new StepException(Core.OFFLINE_STEP_DECODE,
                    "文件里没有音轨，无法离线转录（支持 mp3/m4a/aac/wav 及视频音轨）");
            extractor.selectTrack(track);
            String mime = format.getString(MediaFormat.KEY_MIME);
            int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            try {
                codec = MediaCodec.createDecoderByType(mime);
                codec.configure(format, null, null, 0);
                codec.start();
            } catch (Exception e) {
                throw new StepException(Core.OFFLINE_STEP_DECODE,
                    "本机不支持解码该音频格式（" + mime
                        + "），请换 mp3/m4a/aac/wav 或改用云端 AI字幕");
            }
            int pcmEncoding = AudioFormat.ENCODING_PCM_16BIT;
            Core.Resampler resampler = new Core.Resampler(sampleRate, Core.OFFLINE_SAMPLE_RATE);
            FloatBuf mono16k = new FloatBuf();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            long lastUi = 0;
            int stallRounds = 0;
            while (!outputDone) {
                if (cb.cancelled())
                    throw new StepException(Core.OFFLINE_STEP_DECODE, "已取消");
                boolean progressed = false;
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        progressed = true;
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int size = inBuf == null ? -1 : extractor.readSampleData(inBuf, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size,
                                extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    progressed = true;
                    MediaFormat out = codec.getOutputFormat();
                    int newRate = out.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                        ? out.getInteger(MediaFormat.KEY_SAMPLE_RATE) : sampleRate;
                    if (out.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                        channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (out.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        pcmEncoding = out.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    if (newRate != sampleRate && mono16k.size == 0) {
                        // decoder reports the real rate before any output:
                        // rebuild the resampler so chunks convert correctly
                        sampleRate = newRate;
                        resampler = new Core.Resampler(sampleRate, Core.OFFLINE_SAMPLE_RATE);
                    }
                } else if (outIdx >= 0) {
                    progressed = true;
                    if (info.size > 0) {
                        ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                        if (outBuf != null) {
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            outBuf.order(ByteOrder.nativeOrder());
                            mono16k.add(resampler.feed(pcmToMono(outBuf, channels, pcmEncoding)));
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        outputDone = true;
                    long now = System.currentTimeMillis();
                    if (durationUs > 0 && now - lastUi > 400) {
                        lastUi = now;
                        int pct = (int) Math.min(20,
                            info.presentationTimeUs * 20 / durationUs);
                        cb.progress(pct, "正在解码音频…");
                    }
                }
                // v0.20: a wedged codec must error out, not hang/crash the run
                if (!progressed) {
                    if (++stallRounds > 1500) // ~15s+ of no progress
                        throw new StepException(Core.OFFLINE_STEP_DECODE,
                            "音频解码无响应（" + mime + "），请换 mp3/m4a/aac/wav 或改用云端 AI字幕");
                } else {
                    stallRounds = 0;
                }
            }
            mono16k.add(resampler.finish());
            if (mono16k.size == 0)
                throw new StepException(Core.OFFLINE_STEP_DECODE,
                    "解码没有得到音频数据，格式可能不支持（"
                        + mime + "），请换 mp3/m4a/aac/wav 或改用云端 AI字幕");
            return mono16k.toArray();
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            try { extractor.release(); } catch (Throwable ignored) {}
        }
    }

    private float[] pcmToMono(ByteBuffer buf, int channels, int pcmEncoding) {
        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            java.nio.FloatBuffer fb = buf.asFloatBuffer();
            float[] interleaved = new float[fb.remaining()];
            fb.get(interleaved);
            return Core.mixDownToMono(interleaved, channels);
        }
        if (pcmEncoding == AudioFormat.ENCODING_PCM_8BIT) {
            float[] interleaved = new float[buf.remaining()];
            for (int i = 0; i < interleaved.length; i++)
                interleaved[i] = ((buf.get() & 0xFF) - 128) / 128f;
            return Core.mixDownToMono(interleaved, channels);
        }
        java.nio.ShortBuffer sb = buf.asShortBuffer();
        short[] interleaved = new short[sb.remaining()];
        sb.get(interleaved);
        return Core.pcm16ToMonoFloat(interleaved, channels);
    }

    /** Minimal WAV (PCM16/PCM8/float) parser; null when not a supported WAV. */
    private float[] decodeWavFile(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] all;
            try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[262144];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cb.cancelled()) return null;
                    bos.write(buf, 0, n);
                }
                all = bos.toByteArray();
            }
            if (all.length < 44 || !"RIFF".equals(new String(all, 0, 4, java.nio.charset.StandardCharsets.US_ASCII))
                    || !"WAVE".equals(new String(all, 8, 4, java.nio.charset.StandardCharsets.US_ASCII)))
                return null;
            int audioFormat = 1, channels = 1, sampleRate = 16000, bits = 16;
            int dataOff = -1, dataLen = 0;
            int pos = 12;
            while (pos + 8 <= all.length) {
                String id = new String(all, pos, 4, java.nio.charset.StandardCharsets.US_ASCII);
                long chunkLen = (all[pos + 4] & 0xFFL) | ((all[pos + 5] & 0xFFL) << 8)
                    | ((all[pos + 6] & 0xFFL) << 16) | ((all[pos + 7] & 0xFFL) << 24);
                int body = pos + 8;
                if ("fmt ".equals(id) && chunkLen >= 16 && body + 16 <= all.length) {
                    audioFormat = (all[body] & 0xFF) | ((all[body + 1] & 0xFF) << 8);
                    channels = (all[body + 2] & 0xFF) | ((all[body + 3] & 0xFF) << 8);
                    sampleRate = (all[body + 4] & 0xFF) | ((all[body + 5] & 0xFF) << 8)
                        | ((all[body + 6] & 0xFF) << 16) | ((all[body + 7] & 0xFF) << 24);
                    bits = (all[body + 14] & 0xFF) | ((all[body + 15] & 0xFF) << 8);
                } else if ("data".equals(id)) {
                    dataOff = body;
                    dataLen = (int) Math.min(chunkLen, all.length - body);
                    break;
                }
                pos = body + (int) chunkLen + (int) (chunkLen % 2);
            }
            if (dataOff < 0 || channels < 1 || sampleRate <= 0) return null;
            ByteBuffer buf = ByteBuffer.wrap(all, dataOff, dataLen)
                .order(ByteOrder.LITTLE_ENDIAN);
            float[] mono;
            if (audioFormat == 3 && bits == 32) {
                java.nio.FloatBuffer fb = buf.asFloatBuffer();
                float[] interleaved = new float[fb.remaining()];
                fb.get(interleaved);
                mono = Core.mixDownToMono(interleaved, channels);
            } else if (bits == 16) {
                java.nio.ShortBuffer sb = buf.asShortBuffer();
                short[] interleaved = new short[sb.remaining()];
                sb.get(interleaved);
                mono = Core.pcm16ToMonoFloat(interleaved, channels);
            } else if (bits == 8) {
                float[] interleaved = new float[buf.remaining()];
                for (int i = 0; i < interleaved.length; i++)
                    interleaved[i] = ((buf.get() & 0xFF) - 128) / 128f;
                mono = Core.mixDownToMono(interleaved, channels);
            } else {
                return null;
            }
            return Core.resampleLinear(mono, sampleRate, Core.OFFLINE_SAMPLE_RATE);
        } catch (Exception e) {
            return null;
        }
    }

    /** Growable float buffer for decoded 16kHz mono PCM. */
    private static final class FloatBuf {
        float[] data = new float[1 << 16];
        int size = 0;
        void add(float[] chunk) {
            if (chunk == null || chunk.length == 0) return;
            if (size + chunk.length > data.length) {
                int cap = data.length;
                while (cap < size + chunk.length) cap *= 2;
                data = Arrays.copyOf(data, cap);
            }
            System.arraycopy(chunk, 0, data, size, chunk.length);
            size += chunk.length;
        }
        float[] toArray() { return Arrays.copyOf(data, size); }
    }
}
