package com.uc.jingting;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v0.20: offline transcription runs in this service's separate ":offline"
 * process (see AndroidManifest). If sherpa-onnx/onnxruntime aborts
 * natively or the system kills the process for memory, only this process
 * dies; MainActivity gets onServiceDisconnected and shows which step it
 * died at (from the breadcrumb file) instead of the whole app flashing
 * away. Protocol (Messenger):
 *   client -> MSG_START {file, model, tokens, result, gen}
 *   client -> MSG_CANCEL
 *   service -> MSG_PROGRESS {gen, pct, message}
 *   service -> MSG_DONE {gen, cues}   (SRT written to the result file)
 *   service -> MSG_ERROR {gen, step, message}
 */
public class OfflineService extends Service {
    static final int MSG_START = 1;
    static final int MSG_CANCEL = 2;
    static final int MSG_PROGRESS = 3;
    static final int MSG_DONE = 4;
    static final int MSG_ERROR = 5;
    // v0.30: OPUS-MT offline translation job (same ":offline" process)
    static final int MSG_MT_START = 11;
    static final int MSG_MT_CANCEL = 12;
    // v0.43: Hy-MT offline translation job (llama.cpp, same process)
    static final int MSG_HYMT_START = 21;
    static final int MSG_HYMT_CANCEL = 22;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled = false;
    private Messenger messenger;
    private HandlerThread handlerThread;

    @Override public void onCreate() {
        super.onCreate();
        CrashLog.install(this, ":offline");
        handlerThread = new HandlerThread("offline-service");
        handlerThread.start();
        messenger = new Messenger(new Handler(handlerThread.getLooper()) {
            @Override public void handleMessage(Message msg) {
                if (msg.what == MSG_CANCEL || msg.what == MSG_MT_CANCEL
                        || msg.what == MSG_HYMT_CANCEL) {
                    cancelled = true;
                } else if (msg.what == MSG_HYMT_START) {
                    final Bundle data = msg.getData();
                    final Messenger replyTo = msg.replyTo;
                    cancelled = false;
                    worker.execute(() -> runHyMtJob(data, replyTo));
                } else if (msg.what == MSG_MT_START) {
                    final Bundle data = msg.getData();
                    final Messenger replyTo = msg.replyTo;
                    cancelled = false;
                    worker.execute(() -> runMtJob(data, replyTo));
                } else if (msg.what == MSG_START) {
                    final Bundle data = msg.getData();
                    final Messenger replyTo = msg.replyTo;
                    cancelled = false;
                    worker.execute(() -> runJob(data, replyTo));
                } else {
                    super.handleMessage(msg);
                }
            }
        });
    }

    @Override public IBinder onBind(Intent intent) {
        return messenger.getBinder();
    }

    @Override public void onDestroy() {
        cancelled = true;
        worker.shutdownNow();
        if (handlerThread != null) handlerThread.quitSafely();
        super.onDestroy();
    }

    private void runJob(Bundle data, Messenger replyTo) {
        final int gen = data.getInt("gen", 0);
        String filePath = data.getString("file", "");
        String modelPath = data.getString("model", "");
        String tokensPath = data.getString("tokens", "");
        String resultPath = data.getString("result", "");
        boolean selfTest = data.getBoolean("selftest", false);
        CrashLog.breadcrumb(this, Core.OFFLINE_STEP_START,
            selfTest ? "selftest" : new File(filePath).getName());
        CrashLog.note(this, selfTest ? "离线引擎自检开始"
            : "离线转录开始 file=" + new File(filePath).getName());
        try {
            OfflineTranscriber engine = new OfflineTranscriber(this,
                new OfflineTranscriber.Callback() {
                    public boolean cancelled() { return cancelled; }
                    public void progress(int pct, String message) {
                        Bundle b = new Bundle();
                        b.putInt("gen", gen);
                        b.putInt("pct", pct);
                        b.putString("message", message);
                        send(replyTo, MSG_PROGRESS, b);
                    }
                });
            if (selfTest) {
                String report = engine.selfTest(new File(modelPath), new File(tokensPath));
                CrashLog.note(this, "离线引擎自检通过");
                Bundle b = new Bundle();
                b.putInt("gen", gen);
                b.putInt("cues", 0);
                b.putString("report", report);
                send(replyTo, MSG_DONE, b);
                return;
            }
            List<Core.Cue> cues = engine.transcribe(
                new File(filePath), new File(modelPath), new File(tokensPath));
            // Hand cues back via a file: SRT can exceed comfortable Binder
            // payload sizes on long materials.
            File result = new File(resultPath);
            try (FileOutputStream os = new FileOutputStream(result, false)) {
                os.write(Core.cuesToSrt(cues).getBytes(StandardCharsets.UTF_8));
                os.getFD().sync();
            }
            CrashLog.note(this, "离线转录完成 " + cues.size() + " 句");
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putInt("cues", cues.size());
            send(replyTo, MSG_DONE, b);
        } catch (OfflineTranscriber.StepException e) {
            CrashLog.note(this, "离线转录失败 step=" + e.step + " " + e.getMessage());
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putString("step", e.step);
            b.putString("message", e.getMessage());
            send(replyTo, MSG_ERROR, b);
        } catch (Throwable t) {
            CrashLog.note(this, "离线转录异常 " + t);
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putString("step", "");
            b.putString("message", t.getClass().getSimpleName()
                + (t.getMessage() == null ? "" : "：" + t.getMessage()));
            send(replyTo, MSG_ERROR, b);
        }
    }

    /**
     * v0.30: translate a file of English sentences (one escaped cue per
     * line) with the local OPUS-MT model; results go to the result file in
     * the same order, one per line, so cue<->translation pairing is exact.
     * Progress is reported per sentence; cancel keeps finished lines.
     */
    private void runMtJob(Bundle data, Messenger replyTo) {
        final int gen = data.getInt("gen", 0);
        String inputPath = data.getString("input", "");
        String resultPath = data.getString("result", "");
        String encPath = data.getString("encoder", "");
        String decPath = data.getString("decoder", "");
        String tokPath = data.getString("tokenizer", "");
        CrashLog.breadcrumb(this, "mt_translate", new File(inputPath).getName());
        CrashLog.note(this, "离线翻译开始");
        OpusMtEngine engine = null;
        try {
            java.util.List<String> lines = new java.util.ArrayList<>();
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(inputPath),
                        StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null)
                    lines.add(Core.mtUnescapeLine(line));
            }
            engine = new OpusMtEngine(new File(encPath), new File(decPath),
                new File(tokPath));
            java.util.List<String> out = new java.util.ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (cancelled) break;
                String zh = engine.translate(lines.get(i));
                out.add(zh == null ? "" : zh);
                Bundle b = new Bundle();
                b.putInt("gen", gen);
                b.putInt("done", out.size());
                b.putInt("total", lines.size());
                send(replyTo, MSG_PROGRESS, b);
            }
            File result = new File(resultPath);
            try (FileOutputStream os = new FileOutputStream(result, false)) {
                for (String zh : out)
                    os.write((Core.mtEscapeLine(zh) + "\n")
                        .getBytes(StandardCharsets.UTF_8));
                os.getFD().sync();
            }
            CrashLog.note(this, "离线翻译完成 " + out.size() + "/" + lines.size());
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putInt("done", out.size());
            b.putInt("total", lines.size());
            b.putBoolean("cancelled", cancelled && out.size() < lines.size());
            send(replyTo, MSG_DONE, b);
        } catch (Throwable t) {
            CrashLog.note(this, "离线翻译异常 " + t);
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putString("step", "mt_translate");
            b.putString("message", t.getClass().getSimpleName()
                + (t.getMessage() == null ? "" : "：" + t.getMessage()));
            send(replyTo, MSG_ERROR, b);
        } finally {
            if (engine != null) engine.close();
        }
    }

    /**
     * v0.43: Hy-MT job. Input lines are escaped "english<TAB>prevEnglish"
     * (prev = reference context, may be empty); results one per line in
     * the same order. Progress per sentence; cancel keeps finished lines
     * (result file is rewritten after every sentence so a cancel/kill
     * mid-job still yields the finished prefix to the caller).
     */
    private void runHyMtJob(Bundle data, Messenger replyTo) {
        final int gen = data.getInt("gen", 0);
        String inputPath = data.getString("input", "");
        String resultPath = data.getString("result", "");
        String modelPath = data.getString("model", "");
        CrashLog.breadcrumb(this, "hymt_translate", new File(inputPath).getName());
        CrashLog.note(this, "Hy-MT 离线翻译开始");
        HyMtEngine engine = null;
        try {
            java.util.List<String[]> lines = new java.util.ArrayList<>();
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(inputPath),
                        StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int tab = line.indexOf('\t');
                    if (tab < 0) lines.add(new String[]{Core.mtUnescapeLine(line), ""});
                    else lines.add(new String[]{
                        Core.mtUnescapeLine(line.substring(0, tab)),
                        Core.mtUnescapeLine(line.substring(tab + 1))});
                }
            }
            engine = new HyMtEngine(new File(modelPath));
            java.util.List<String> out = new java.util.ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (cancelled) break;
                String zh;
                try {
                    zh = engine.translate(lines.get(i)[0], lines.get(i)[1]);
                } catch (Exception e) {
                    zh = "";
                    CrashLog.note(this, "Hy-MT 单句失败 " + e.getMessage());
                }
                out.add(zh == null ? "" : zh);
                writeMtResult(resultPath, out);
                Bundle b = new Bundle();
                b.putInt("gen", gen);
                b.putInt("done", out.size());
                b.putInt("total", lines.size());
                send(replyTo, MSG_PROGRESS, b);
            }
            writeMtResult(resultPath, out);
            CrashLog.note(this, "Hy-MT 离线翻译完成 " + out.size() + "/" + lines.size());
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putInt("done", out.size());
            b.putInt("total", lines.size());
            b.putBoolean("cancelled", cancelled && out.size() < lines.size());
            send(replyTo, MSG_DONE, b);
        } catch (Throwable t) {
            CrashLog.note(this, "Hy-MT 离线翻译异常 " + t);
            Bundle b = new Bundle();
            b.putInt("gen", gen);
            b.putString("step", "hymt_translate");
            b.putString("message", t.getClass().getSimpleName()
                + (t.getMessage() == null ? "" : "：" + t.getMessage()));
            send(replyTo, MSG_ERROR, b);
        } finally {
            if (engine != null) engine.close();
        }
    }

    private void writeMtResult(String resultPath, java.util.List<String> out)
            throws Exception {
        File result = new File(resultPath);
        try (FileOutputStream os = new FileOutputStream(result, false)) {
            for (String zh : out)
                os.write((Core.mtEscapeLine(zh) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            os.getFD().sync();
        }
    }

    private void send(Messenger to, int what, Bundle data) {
        if (to == null) return;
        try {
            Message m = Message.obtain(null, what);
            m.setData(data);
            to.send(m);
        } catch (RemoteException ignored) {
            // main process gone; nothing to report to
        }
    }
}
