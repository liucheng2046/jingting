package com.uc.jingting;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.UnderlineSpan;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.view.inputmethod.EditorInfo;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** 精听跟读 v0.12 — original English intensive-listening player.
 *  Layout organization (home / channels / learn / settings tabs + bilingual
 *  player) follows generic conventions of listening apps; all code, text,
 *  colours and sample data are original. */
public class MainActivity extends Activity {
    private static final int REQ_MEDIA = 1, REQ_SUB_EN = 2, REQ_REC = 3, REQ_SUB_ZH = 4;
    private static final int BLUE = Color.parseColor("#4F46E5"); // primary blue-violet
    private static final int BLUE_SOFT = Color.parseColor("#EEF0FF");
    private static final int INK = Color.parseColor("#1F2430");
    private static final int GRAY = Color.parseColor("#8A90A3");
    private static final int HL = Color.parseColor("#FFF3CD");
    private static final int BANNER = Color.parseColor("#FFF6E8");
    private static final int ORANGE = Color.parseColor("#E8912D");
    private static final int BG = Color.parseColor("#F5F6FA");
    private static final int LINE = Color.parseColor("#E7E9F2");
    // original gradient pairs for category / item covers (picked by name hash)
    private static final int[][] COVER_COLORS = {
        {Color.parseColor("#6366F1"), Color.parseColor("#8B5CF6")},
        {Color.parseColor("#0EA5E9"), Color.parseColor("#38BDF8")},
        {Color.parseColor("#F59E0B"), Color.parseColor("#FBBF24")},
        {Color.parseColor("#10B981"), Color.parseColor("#34D399")},
        {Color.parseColor("#EC4899"), Color.parseColor("#F472B6")},
        {Color.parseColor("#F97316"), Color.parseColor("#FB923C")},
        {Color.parseColor("#14B8A6"), Color.parseColor("#2DD4BF")},
        {Color.parseColor("#64748B"), Color.parseColor("#94A3B8")},
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();
    private SharedPreferences prefs;

    // library state
    private List<Core.Item> items = new ArrayList<>();
    private List<String> categories = new ArrayList<>(); // saved category names (incl. empty ones)
    private List<String> recentCategories = new ArrayList<>(); // v0.42 picker order
    private String groupFilter = "全部";
    private int sortMode = Core.SORT_RECOMMENDED; // v0.26, persisted globally
    private Button sortBtnView;
    private boolean onPlayerScreen = false;
    private int navTab = 0;    // 0 首页 1 我听 2 我学 3 设置
    private int listenTab = 0; // 我听: 0 频道收藏 1 播放列表
    private String searchQuery = "";
    // v0.9 batch delete: edit mode on the playlist, selection by item id
    private boolean editMode = false;
    private final Set<String> selectedIds = new HashSet<>();
    private ItemAdapter playlistAdapter;
    private TextView editCountView, selectAllView, deleteSelectedView,
        clearDownloadsView, clearSubtitlesView, refreshCoversView;
    private volatile boolean coverRefreshCancelled;
    // v0.10 fast retrieval in a huge category: in-place playlist search,
    // status quick filters, jump-to-number highlight, scroll memory.
    // v0.32: only 全部状态/未听/已听/收藏/已下载 chips remain (the old
    // 有字幕 chip and dg·365 suffix chips are gone; suffix search still
    // works via the search box, e.g. "170 dg").
    private int statusFilter = Core.FILTER_ALL;
    private List<Core.Item> currentVis = new ArrayList<>();
    private ListView playlistList;
    private TextView resultCountView, emptyView, clearSearchView;
    private LinearLayout filterChipsRow;
    private String highlightItemId = "";
    private final Map<String, int[]> listScrollPos = new java.util.HashMap<>();

    // playback state
    private MediaPlayer player;
    private SurfaceView surface;
    private boolean surfaceReady = false, prepared = false, seeking = false;
    // v0.23 video: container + fullscreen toggle + deferred prepare.
    // MediaPlayer prepared before a Surface exists may drop the video
    // track (audio plays, picture stays black), so video prepare waits
    // for surfaceCreated.
    private FrameLayout videoBox;
    private Button fullscreenBtn;
    private boolean videoFullscreen = false;
    // v0.24: fullscreen button auto-hides while playing; tap video to show
    private final Runnable hideFullscreenBtn = () -> {
        if (fullscreenBtn != null && player != null && prepared && player.isPlaying())
            fullscreenBtn.setVisibility(View.GONE);
    };
    private int pendingJumpCue = -1; // v0.24: cue tap before player prepared
    private long lastJumpAtMs = 0; // v0.36 tap-cue highlight guard
    // v0.37 exact MP3 seek: playback may restart at a frame byte offset;
    // playBaseMs is that frame's time, positions are base+player position.
    private long playBaseMs = 0, playFullDurMs = 0;
    private Core.Mp3Index mp3Index;
    private String mp3IndexKey = "";
    private java.io.FileInputStream offsetStream;
    private int seekGen = 0, seekPendingGen = -1;
    private String lastSeekDiag = "";
    private int videoW = 0, videoH = 0;
    private Runnable pendingPrepare;
    private final Set<String> embeddedTried = new HashSet<>();
    private Core.Item currentItem;
    private List<Core.Cue> cues = new ArrayList<>();
    private int currentCue = -1;
    private float speed = 1.0f;
    private int playMode = Core.MODE_SEQUENCE;
    private int readingMode = 0; // 0 bilingual, 1 en only, 2 zh only, 3 blind
    private boolean loopOne = false;
    private List<Core.Chapter> chapters = new ArrayList<>();
    private int chapterLoop = -1;
    private float cueTextSize = 18f;
    private boolean notesTab = false;
    private boolean ttsPlaying = false;
    private long lastSavePosAt = 0;
    private boolean streaming = false;   // current item playing from a Baidu dlink
    private int streamRetry = 0;         // dlink refresh retries for this open
    private View hintView;               // top overlay hint (replaces bottom Toast)

    // player screen views
    private TextView titleView, titleZhView, statsView, timeView, wordBar, chapterBtn, groupLabel;
    private SeekBar seek;
    private Button playBtn, speedBtn, modeBtn, readingBtn, shuffleBtn, tabText, tabNotes;
    private ListView cueList;
    private CueAdapter cueAdapter;
    private LinearLayout notesBox;
    private EditText notesEdit;

    private TextToSpeech tts;
    // v0.22 TTS state: ready only after init callback + English voice check;
    // speak requests before that are queued, failures try other engines.
    private volatile boolean ttsReady = false;
    private volatile boolean ttsFailed = false;
    private String ttsEnginePkg = "";
    private final List<String> ttsEnginesTried = new ArrayList<>();
    private String pendingSpeakText;
    private Button pendingSpeakBtn;
    private Button speakingBtn;
    private String speakingBtnLabel = "";
    private boolean resumeAfterSpeak = false;
    private AudioFocusRequest ttsFocusRequest;
    private MediaRecorder recorder;
    // v0.39 background playback + shadowing score state
    private AudioFocusRequest playFocusRequest;
    private boolean resumeOnFocusGain = false;
    private String lastServiceSyncKey = "";
    private boolean notifPermAsked = false;
    private long recordStartMs = 0, recordDurMs = 0;
    private int shadowCueIdx = -1;
    private String shadowRefText = "";
    private long shadowRefMs = 0;
    private TextView shadowScoreView;
    private Button shadowScoreBtn;
    private File recordFile;
    private boolean recording = false;
    private Button recordBtn;
    private volatile boolean downloadCancelled = false;
    private volatile boolean aiCancelled = false;
    private volatile boolean translateCancelled = false;
    private volatile boolean resegmentCancelled = false;
    // v0.19 offline transcription: model download state + settings views
    private volatile boolean offlineDownloading = false;
    private volatile boolean offlineDownloadCancelled = false;
    private TextView offlineStatusView;
    private Button offlineDownloadBtn;
    // v0.20: offline engine runs in OfflineService's ":offline" process;
    // these track the in-flight job so a native crash there is reported
    // (with the breadcrumb step) instead of flashing the whole app away.
    private volatile int offlineGen = 0;
    // v0.30: OPUS-MT offline translation model download + job state
    private volatile boolean mtDownloading = false;
    private volatile boolean mtDownloadCancelled = false;
    private TextView mtStatusView;
    private Button mtDownloadBtn;
    // v0.43: Hy-MT offline translation model download + settings views
    private volatile boolean hymtDownloading = false;
    private volatile boolean hymtDownloadCancelled = false;
    private TextView hymtStatusView;
    private Button hymtDownloadBtn;
    private volatile int mtGen = 0;
    private ServiceConnection mtConn;
    private Messenger mtMessenger;
    private volatile String mtJobError = "";
    private ServiceConnection offlineConn;
    private Messenger offlineServiceMessenger;
    // v0.5 streaming cache: serial background downloads (no bandwidth pile-up),
    // short-lived dlink reuse, and one in-flight download per cloud file.
    private final ExecutorService cacheIo = Executors.newSingleThreadExecutor();
    private final Map<Long, String> dlinkCache = new ConcurrentHashMap<>();
    private final Map<Long, Long> dlinkFetchedAt = new ConcurrentHashMap<>();
    private final Set<Long> downloadingFsIds =
        Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());
    private volatile int playGen = 0; // bumped per open; stale cache tasks abort
    private final Set<Long> cacheQueued =
        Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());

    // original sample dialogue (written for this app, not copied course text)
    private static final String[][] SAMPLE = {
        {"Hi, is this seat taken?", "你好，这个座位有人吗？"},
        {"No, please sit down.", "没有，请坐。"},
        {"Thanks. I am waiting for a friend.", "谢谢，我在等一位朋友。"},
        {"Would you like some water first?", "先喝点水吗？"},
        {"Yes, please. And could I see the menu?", "好的，另外可以看一下菜单吗？"},
        {"Of course. Take your time.", "当然，慢慢看。"},
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        CrashLog.install(this, "main");
        prefs = getSharedPreferences("jingting", MODE_PRIVATE);
        speed = Core.normalizeSpeed(prefs.getFloat("play_speed", 1.0f)); // v0.40 remembered
        sortMode = prefs.getInt("sort_mode", Core.SORT_RECOMMENDED);
        if (sortMode < 0 || sortMode >= Core.SORT_NAMES.length)
            sortMode = Core.SORT_RECOMMENDED;
        // v0.27: v0.26's comparator was inconsistent on mixed titles
        // (englishpod_ / englishpod_B / "001. ..." cycle) and scrambled
        // big lists; force the fixed recommended order once on upgrade
        // so nobody stays on a stale mode, then honour later choices.
        if (!prefs.getBoolean("sort_mode_v27", false)) {
            sortMode = Core.SORT_RECOMMENDED;
            prefs.edit().putInt("sort_mode", sortMode)
                .putBoolean("sort_mode_v27", true).apply();
            listScrollPos.clear();
        }
        ensureAiSlotsMigrated();
        items = Core.itemsFromJson(prefs.getString("items_json", ""));
        categories = loadCategories();
        recentCategories = loadRecentCategories();
        if (items.isEmpty()) {
            Core.Item s = new Core.Item();
            s.id = "sample"; s.title = "示例对话 · 在咖啡馆（点开试听）";
            s.path = ""; s.source = "内置示例"; s.group = "示例";
            s.durationMs = SAMPLE.length * 4000L; s.dateMs = System.currentTimeMillis();
            s.downloaded = true;
            items.add(s);
            saveItems();
        }
        registerPlaybackControlReceiver();
        initTts(null); // v0.22: verified init with engine fallback
        buildMainScreen(0);
        ui.post(tick);
        // v0.20: if the previous offline run died mid-step (native crash
        // leaves a breadcrumb), tell the user where instead of silence.
        String[] crumb = CrashLog.readBreadcrumb(this);
        if (crumb != null && !Core.OFFLINE_STEP_DONE.equals(crumb[0])) {
            final String stepLabel = Core.offlineStepLabel(crumb[0]);
            final String detail = crumb[2];
            ui.postDelayed(() -> new AlertDialog.Builder(this)
                .setTitle("上次离线转录中断")
                .setMessage("上次离线转录在「" + stepLabel + "」步骤中断"
                    + (detail.isEmpty() ? "" : "（" + detail + "）")
                    + "。v0.20 起离线引擎在独立进程运行，崩溃不会再闪退整个 App；"
                    + "模型文件也会先做完整性校验。可重试离线转录，"
                    + "或到「设置 → 离线转录」查看/复制崩溃日志发给开发者。")
                .setPositiveButton("知道了", (d, w) -> CrashLog.clearBreadcrumb(this))
                .setNegativeButton("查看日志", (d, w) -> {
                    CrashLog.clearBreadcrumb(this);
                    showCrashLogDialog();
                }).show(), 600);
        } else if (crumb != null) {
            CrashLog.clearBreadcrumb(this);
        }
    }

    // ---------- v0.22: TTS init / speak with engine fallback ----------
    /**
     * Init TTS and verify an English voice actually exists. The old code
     * ignored setLanguage()'s result, so on phones whose default engine
     * (e.g. HyperOS) has no English voice data, speak() silently did
     * nothing. Now: check language availability, fall back to other
     * installed engines, and only then report failure with guidance.
     */
    private void initTts(String enginePkg) {
        ttsReady = false;
        TextToSpeech.OnInitListener listener = st -> ui.post(() -> {
            if (st != TextToSpeech.SUCCESS) { tryNextTtsEngine(); return; }
            int lang = tts.setLanguage(Locale.US);
            if (lang == TextToSpeech.LANG_MISSING_DATA
                    || lang == TextToSpeech.LANG_NOT_SUPPORTED)
                lang = tts.setLanguage(Locale.ENGLISH);
            if (lang == TextToSpeech.LANG_MISSING_DATA
                    || lang == TextToSpeech.LANG_NOT_SUPPORTED)
                lang = tts.setLanguage(Locale.UK);
            if (lang == TextToSpeech.LANG_MISSING_DATA
                    || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                tryNextTtsEngine();
                return;
            }
            try {
                tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            } catch (Exception ignored) {}
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                public void onStart(String id) {
                    ui.post(() -> {
                        if (speakingBtn != null) speakingBtn.setText("🔊 朗读中…");
                    });
                }
                public void onError(String id) { ui.post(() -> onSpeakFinished(id, true)); }
                public void onDone(String id) { ui.post(() -> onSpeakFinished(id, false)); }
            });
            ttsReady = true;
            ttsFailed = false;
            if (pendingSpeakText != null) {
                String text = pendingSpeakText;
                Button b = pendingSpeakBtn;
                pendingSpeakText = null; pendingSpeakBtn = null;
                speakEnglish(text, b);
            }
        });
        try {
            tts = enginePkg == null ? new TextToSpeech(this, listener)
                : new TextToSpeech(this, listener, enginePkg);
            ttsEnginePkg = enginePkg == null ? "" : enginePkg;
            if (enginePkg != null && !ttsEnginesTried.contains(enginePkg))
                ttsEnginesTried.add(enginePkg);
        } catch (Exception e) {
            tryNextTtsEngine();
        }
    }
    /** Current engine unusable: try the next installed one, else give up. */
    private void tryNextTtsEngine() {
        List<String> candidates = new ArrayList<>();
        try {
            if (tts != null) {
                for (TextToSpeech.EngineInfo ei : tts.getEngines())
                    if (ei != null && ei.name != null
                            && !ttsEnginesTried.contains(ei.name)
                            && !ei.name.equals(ttsEnginePkg))
                        candidates.add(ei.name);
            }
        } catch (Exception ignored) {}
        try { if (tts != null) tts.shutdown(); } catch (Exception ignored) {}
        tts = null;
        if (!candidates.isEmpty()) { initTts(candidates.get(0)); return; }
        ttsFailed = true;
        ttsReady = false;
        if (pendingSpeakText != null) {
            pendingSpeakText = null; pendingSpeakBtn = null;
            showTtsUnavailable();
        }
    }
    private void showTtsUnavailable() {
        new AlertDialog.Builder(this).setTitle("朗读不可用")
            .setMessage("系统语音引擎没有可用的英文语音，朗读发不出声音。\n\n"
                + "请到系统「设置 → 更多设置 → 无障碍 → 文字转语音（TTS）输出」"
                + "（小米 HyperOS：设置 → 更多设置 → 无障碍 → 听觉 → 文字转语音），"
                + "把首选引擎切换为带英文语音的引擎（如 Google 语音服务 / 讯飞语音），"
                + "或在引擎里下载英文语音包，回来再点朗读。")
            .setPositiveButton("打开系统 TTS 设置", (d, w) -> {
                try {
                    startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(
                            android.provider.Settings.ACTION_SETTINGS));
                    } catch (Exception ignored) {}
                }
            })
            .setNegativeButton("知道了", null).show();
    }
    /**
     * Speak English text (word / sentence / vocab). Pauses the player,
     * requests audio focus, shows 朗读中 on the button, resumes playback
     * when done. Queues until TTS init finishes instead of dropping.
     */
    private void speakEnglish(String text, Button btn) {
        if (text == null || text.trim().isEmpty()) return;
        if (!ttsReady) {
            if (ttsFailed) { showTtsUnavailable(); return; }
            pendingSpeakText = text;
            pendingSpeakBtn = btn;
            if (btn != null) btn.setText("🔊 语音准备中…");
            toast("语音引擎准备中，马上朗读");
            if (tts == null) initTts(null);
            return;
        }
        speakingBtn = btn;
        speakingBtnLabel = btn == null ? "" : btn.getText().toString();
        if (btn != null) btn.setText("🔊 朗读中…");
        boolean wasPlaying = player != null && prepared && player.isPlaying();
        if (wasPlaying) {
            player.pause();
            if (playBtn != null) playBtn.setText("▶");
        }
        resumeAfterSpeak = wasPlaying;
        requestTtsAudioFocus();
        int r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "speak");
        if (r == TextToSpeech.ERROR) {
            onSpeakFinished("speak", true);
            toast("朗读失败，系统语音引擎可能没有英文语音");
        }
    }
    private void onSpeakFinished(String id, boolean error) {
        if (id != null && id.startsWith("cue")) { onTtsCueDone(); return; }
        if (speakingBtn != null && !speakingBtnLabel.isEmpty())
            speakingBtn.setText(speakingBtnLabel);
        speakingBtn = null;
        speakingBtnLabel = "";
        abandonTtsAudioFocus();
        if (resumeAfterSpeak) {
            resumeAfterSpeak = false;
            resumeAfterCard(true);
        }
        if (error) toast("朗读出错，可检查系统 TTS 引擎的英文语音");
    }
    private void requestTtsAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            ttsFocusRequest = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                .build();
            am.requestAudioFocus(ttsFocusRequest);
        } catch (Exception ignored) {}
    }
    private void abandonTtsAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null && ttsFocusRequest != null)
                am.abandonAudioFocusRequest(ttsFocusRequest);
        } catch (Exception ignored) {}
        ttsFocusRequest = null;
    }

    @Override public void onBackPressed() {
        if (podScreen && podCurrent != null) { podCurrent = null; podSelected.clear(); showPodcasts(); }
        else if (podScreen) { podScreen = false; buildMainScreen(0); }
        else if (vocabScreen == 2) buildVocabScreen();
        else if (vocabScreen == 4 || vocabScreen == 5) buildStudyHub();
        else if (vocabScreen == 1 || vocabScreen == 3) buildMainScreen(2);
        else if (editMode && !onPlayerScreen) { exitEditMode(); buildMainScreen(1); }
        else if (onPlayerScreen) leavePlayer();
        else if (navTab != 0) buildMainScreen(0);
        else super.onBackPressed();
    }

    // ---------- small UI helpers ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    /**
     * Short hint shown as a small semi-transparent pill near the TOP of the
     * screen. The system Toast sits at the bottom and covered the player
     * toolbar labels (倍速/播放模式/…), so all hints go through here instead.
     */
    private void toast(String msg) {
        try {
            FrameLayout decor = (FrameLayout) getWindow().getDecorView();
            if (hintView != null) decor.removeView(hintView);
            TextView hint = tv(msg, 13, Color.WHITE);
            hint.setGravity(Gravity.CENTER);
            hint.setMaxLines(3);
            hint.setPadding(dp(14), dp(6), dp(14), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(190, 34, 34, 34));
            bg.setCornerRadius(dp(18));
            hint.setBackground(bg);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = dp(122); // below top toolbar + tabs, clear of both bars
            lp.leftMargin = dp(24); lp.rightMargin = dp(24);
            decor.addView(hint, lp);
            hintView = hint;
            ui.postDelayed(() -> {
                if (hintView == hint) { decor.removeView(hint); hintView = null; }
            }, msg.length() > 24 ? 2600 : 1600);
        } catch (Exception e) {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }
    }
    private TextView tv(String t, float size, int color) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(size); v.setTextColor(color);
        return v;
    }
    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(this); b.setText(t); b.setOnClickListener(l);
        b.setAllCaps(false);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return b;
    }
    private Button toolBtn(String label, View.OnClickListener l) {
        Button b = btn(label, l);
        b.setTextSize(13);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(INK);
        return b;
    }

    /**
     * v0.37: 解析 + ✎ inline right after the translation text (user:
     * no extra row, card stays compact; short translation = buttons
     * right behind it, long = at the end of the last line). Suffix is
     * "  解析 ✎" (6 chars): 解析 at [len-4,len-2), ✎ at [len-1,len).
     * Taps are resolved by character offset in the touch handlers, so
     * the two stay adjacent yet distinct from tap-to-play.
     */
    private static final String CUE_ACTION_SUFFIX = "  解析 ✎";
    private CharSequence withCueActions(CharSequence base) {
        SpannableStringBuilder sb = new SpannableStringBuilder(base);
        sb.append(CUE_ACTION_SUFFIX);
        int len = sb.length();
        sb.setSpan(new android.text.style.ForegroundColorSpan(GRAY),
            len - 4, len - 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.RelativeSizeSpan(0.82f),
            len - 4, len - 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.ForegroundColorSpan(
                Color.parseColor("#C3C8D6")),
            len - 1, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.RelativeSizeSpan(0.82f),
            len - 1, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }
    /**
     * v0.38: 1 = 解析 tapped, 2 = ✎ tapped, 0 = neither, by actual
     * glyph bounds (+2dp tolerance). The v0.37 offset test clamped
     * taps in the blank area right of the line end to the last
     * character (✎), so any blank tap opened the fix menu; now blank
     * area falls through to tap-to-play, as the user asked.
     */
    private int cueActionAtPoint(TextView view, float x, float y) {
        int len = view.getText().length();
        if (len < CUE_ACTION_SUFFIX.length()) return 0;
        return Core.cueActionHit(x, y,
            glyphRects(view, len - 4, len - 2),
            glyphRects(view, len - 1, len), dp(2));
    }
    /** Per-character glyph rects [l,t,r,b] in view coordinates. */
    private float[][] glyphRects(TextView view, int start, int end) {
        android.text.Layout layout = view.getLayout();
        if (layout == null || start < 0 || end <= start) return new float[0][];
        int len = view.getText().length();
        float[][] rects = new float[end - start][4];
        for (int i = start; i < end; i++) {
            int line = layout.getLineForOffset(i);
            float left = layout.getPrimaryHorizontal(i);
            float right;
            if (i + 1 >= len || layout.getLineForOffset(i + 1) == line)
                right = layout.getPrimaryHorizontal(Math.min(i + 1, len));
            else
                right = layout.getLineRight(line); // wrapped to next line
            if (right < left) { float t = left; left = right; right = t; }
            int baseline = layout.getLineBaseline(line);
            rects[i - start][0] = left + view.getPaddingLeft() - view.getScrollX();
            rects[i - start][1] = baseline + layout.getLineAscent(line)
                + view.getPaddingTop() - view.getScrollY();
            rects[i - start][2] = right + view.getPaddingLeft() - view.getScrollX();
            rects[i - start][3] = baseline + layout.getLineDescent(line)
                + view.getPaddingTop() - view.getScrollY();
        }
        return rects;
    }
    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }
    /** Rounded-rectangle background (cards, chips, covers). */
    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radiusDp));
        return g;
    }
    private GradientDrawable roundedStroke(int color, int radiusDp, int strokeColor) {
        GradientDrawable g = rounded(color, radiusDp);
        g.setStroke(dp(1), strokeColor);
        return g;
    }
    /** White rounded card container with the standard outer margins. */
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(Color.WHITE, 16));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(6), dp(16), dp(6));
        c.setLayoutParams(lp);
        return c;
    }
    /** System ripple / pressed feedback on cards and rows. */
    private void pressable(View v) {
        TypedValue tvv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tvv, true))
            v.setForeground(getDrawable(tvv.resourceId));
        v.setClickable(true);
    }
    private TextView sectionTitle(String t) {
        TextView v = tv(t, 17, INK);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(dp(16), dp(16), dp(16), dp(4));
        return v;
    }
    /** Gradient cover block with the first character(s) of a name. */
    private TextView coverView(String name, int wDp, int hDp, float textSize) {
        int[] pair = COVER_COLORS[Core.coverColorIndex(name, COVER_COLORS.length)];
        GradientDrawable g = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, pair);
        g.setCornerRadius(dp(12));
        String label = name == null || name.isEmpty() ? "♪"
            : name.substring(0, Math.min(2, name.length()));
        TextView v = tv(label, textSize, Color.WHITE);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), dp(hDp)));
        return v;
    }

    // ---------- v0.31: embedded cover art ----------
    // Letter block stays as placeholder/fallback; the real embedded cover
    // (local file picture / video frame / Baidu thumb / cloud file head)
    // fades in over it once extracted. Thumbnails cache on disk (~200px)
    // plus a small memory LRU, so scrolling a 1094-item category neither
    // re-extracts nor janks; only bound (visible) rows ever enqueue work.
    private final Map<String, Bitmap> coverMemCache =
        Collections.synchronizedMap(new java.util.LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
                return size() > 150;
            }
        });
    private final Set<String> coverInFlight =
        Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Set<String> coverFailedSession =
        Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final java.util.concurrent.ThreadPoolExecutor coverIo =
        new java.util.concurrent.ThreadPoolExecutor(2, 2, 30,
            java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.LinkedBlockingQueue<Runnable>());

    private File coverDir() { File d = new File(getFilesDir(), "covers"); d.mkdirs(); return d; }
    private String coverKeyOf(Core.Item it) {
        return Core.coverCacheKey(it.id, it.cloudFsId, it.path, it.size);
    }

    /**
     * Item cover: letter placeholder with the embedded picture fading in
     * over it when available. Not clickable itself, so card taps and
     * long-presses behave exactly as before.
     */
    private View itemCoverView(Core.Item it, int wDp, int hDp, float textSize) {
        FrameLayout box = new FrameLayout(this);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), dp(hDp)));
        box.setClipToOutline(true);
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
            }
        });
        TextView letter = coverView(it == null ? "" : it.group, wDp, hDp, textSize);
        letter.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(letter);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setClickable(false);
        img.setFocusable(false);
        box.addView(img, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (it == null || "sample".equals(it.id)) return box;
        String key = coverKeyOf(it);
        img.setTag(key);
        Bitmap mem = coverMemCache.get(key);
        if (mem != null && !mem.isRecycled()) { img.setImageBitmap(mem); return box; }
        loadCoverAsync(it, img, key);
        return box;
    }

    private void loadCoverAsync(Core.Item it, ImageView img, String key) {
        if (coverFailedSession.contains(key)) return;
        if (!coverInFlight.add(key)) return; // another row is already fetching it
        if (coverIo.getQueue().size() > 60) { // fast fling: skip, next bind retries
            coverInFlight.remove(key);
            return;
        }
        coverIo.execute(() -> {
            try {
                Bitmap bm = fetchCoverBitmap(it, key);
                if (bm == null) { coverFailedSession.add(key); return; }
                coverMemCache.put(key, bm);
                ui.post(() -> {
                    if (key.equals(img.getTag()) && img.isAttachedToWindow()) {
                        img.setAlpha(0f);
                        img.setImageBitmap(bm);
                        img.animate().alpha(1f).setDuration(220).start();
                    }
                });
            } catch (Exception ignored) {
                coverFailedSession.add(key); // letter fallback stays, never blocks the list
            } finally {
                coverInFlight.remove(key);
            }
        });
    }

    /** Disk cache -> local -> cloud. Blocking; coverIo only. */
    private Bitmap fetchCoverBitmap(Core.Item it, String key) throws Exception {
        return fetchCoverDetailed(it, key, false, new int[1]);
    }

    /**
     * Cover fetch with outcome reporting. force=true is the manual
     * 刷新封面 path: bypasses disk/negative/session caches, retries the
     * cloud lookup once with a bigger head window, and — unlike the
     * automatic path — still tries the cloud when a downloaded local
     * file yields no picture (dg files: local copy may carry no APIC
     * while Baidu still has a thumb, or extraction failed silently).
     * outcome[0] = Core.COVER_OK / COVER_NONE (file really has no
     * cover) / COVER_FAILED (network/token, retry later).
     */
    private Bitmap fetchCoverDetailed(Core.Item it, String key, boolean force,
            int[] outcome) {
        outcome[0] = Core.COVER_FAILED;
        File jpg = new File(coverDir(), key + ".jpg");
        File none = new File(coverDir(), key + ".none");
        if (force) {
            coverMemCache.remove(key);
            coverFailedSession.remove(key);
            jpg.delete();
            none.delete();
        } else if (jpg.exists() && jpg.length() > 0) {
            Bitmap bm = decodeCoverFile(jpg);
            if (bm != null) { outcome[0] = Core.COVER_OK; return bm; }
            jpg.delete(); // corrupt cache: fall through and re-extract
        }
        boolean localExists = !it.path.isEmpty() && new File(it.path).exists();
        Bitmap bm = null;
        boolean localDefinitiveNone = false;
        if (localExists) {
            bm = extractLocalCover(new File(it.path), it);
            if (bm == null) bm = extractLocalHeadCover(new File(it.path));
            // A readable local file with no embedded picture is definitive
            // for that copy (video frames aside, handled above).
            localDefinitiveNone = bm == null;
        }
        if (bm == null && it.coverUrl != null && it.coverUrl.startsWith("http")
                && (force || !localExists)) {
            try {
                byte[] data = httpGetBytesCapped(it.coverUrl, 2 * 1024 * 1024, null);
                if (data != null) bm = decodeCoverBytes(data);
            } catch (Exception ignored) {}
        }
        boolean cloudDefinitiveNone = false;
        boolean cloudFailed = false;
        if (bm == null && it.isCloud() && it.cloudFsId > 0) {
            boolean markerFresh = !force && none.exists()
                && !Core.coverRetryDue(none.lastModified(), System.currentTimeMillis());
            // Automatic path spends network only without a local copy;
            // manual refresh always asks the cloud as a second chance.
            if (!markerFresh && (force || !localExists)) {
                int[] cloudOutcome = new int[1];
                bm = fetchCloudCover(it, force, cloudOutcome);
                cloudDefinitiveNone = cloudOutcome[0] == Core.COVER_NONE;
                cloudFailed = cloudOutcome[0] == Core.COVER_FAILED;
            }
        }
        if (bm == null) {
            boolean definitive = cloudDefinitiveNone
                || (localDefinitiveNone && !cloudFailed);
            outcome[0] = definitive ? Core.COVER_NONE : Core.COVER_FAILED;
            // Negative cache keeps auto-load from re-asking every scroll;
            // manual refresh deletes it first, so it never blocks refresh.
            try { new FileOutputStream(none).close(); } catch (Exception ignored) {}
            none.setLastModified(System.currentTimeMillis());
            return null;
        }
        Bitmap thumb = scaleCoverThumb(bm);
        try (FileOutputStream fos = new FileOutputStream(jpg)) {
            thumb.compress(Bitmap.CompressFormat.JPEG, 85, fos);
        } catch (Exception ignored) {}
        none.delete();
        outcome[0] = Core.COVER_OK;
        return thumb;
    }

    /** Parse ID3 APIC / MP4 covr straight from a local file head. */
    private Bitmap extractLocalHeadCover(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int cap = (int) Math.min(f.length(), Core.COVER_HEAD_MAX_BYTES);
            if (cap <= 0) return null;
            byte[] head = new byte[cap];
            int off = 0, n;
            while (off < cap && (n = in.read(head, off, cap - off)) > 0) off += n;
            if (off < cap) head = java.util.Arrays.copyOf(head, off);
            byte[] img = Core.parseHeadCover(head);
            return img == null ? null : decodeCoverBytes(img);
        } catch (Exception e) {
            return null;
        }
    }

    /** Manual single-item cover refresh with a plain-language result. */
    private void refreshCover(Core.Item it) {
        boolean localExists = !it.path.isEmpty() && new File(it.path).exists();
        if (!Core.canRefreshCover(it.id, localExists, it.isCloud(), it.cloudFsId)) {
            toast("该条目没有可刷新封面的来源文件");
            return;
        }
        toast("正在刷新封面…");
        String key = coverKeyOf(it);
        coverIo.execute(() -> {
            int[] outcome = new int[1];
            Bitmap bm = fetchCoverDetailed(it, key, true, outcome);
            if (bm != null) coverMemCache.put(key, bm);
            ui.post(() -> {
                if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
                if (outcome[0] == Core.COVER_OK) toast("已更新封面");
                else if (outcome[0] == Core.COVER_NONE)
                    toast("该文件无内置封面");
                else toast("封面获取失败，稍后再试");
            });
        });
    }

    /**
     * Batch cover refresh: strictly sequential (large selections must
     * not hammer Baidu), progress dialog with cancel, summary counts.
     */
    private void refreshCoversBatch(Set<String> ids) {
        List<Core.Item> targets = new ArrayList<>();
        for (Core.Item it : items) if (ids.contains(it.id)) targets.add(it);
        if (targets.isEmpty()) { toast("先勾选要刷新封面的材料"); return; }
        coverRefreshCancelled = false;
        TextView progress = tv("正在刷新封面 0/" + targets.size(), 15, INK);
        progress.setPadding(dp(22), dp(16), dp(22), dp(8));
        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("刷新所选封面")
            .setView(progress)
            .setNegativeButton("取消", (d, w) -> coverRefreshCancelled = true)
            .setCancelable(false)
            .show();
        new Thread(() -> {
            int ok = 0, none = 0, failed = 0, done = 0;
            for (Core.Item it : targets) {
                if (coverRefreshCancelled) break;
                boolean localExists = !it.path.isEmpty() && new File(it.path).exists();
                if (!Core.canRefreshCover(it.id, localExists, it.isCloud(), it.cloudFsId)) {
                    failed++;
                } else {
                    String key = coverKeyOf(it);
                    int[] outcome = new int[1];
                    Bitmap bm = fetchCoverDetailed(it, key, true, outcome);
                    if (bm != null) coverMemCache.put(key, bm);
                    if (outcome[0] == Core.COVER_OK) ok++;
                    else if (outcome[0] == Core.COVER_NONE) none++;
                    else failed++;
                    // gentle pacing for cloud lookups (Baidu rate limits)
                    if (it.isCloud() && !localExists) {
                        try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                    }
                }
                done++;
                final int dNow = done;
                ui.post(() -> {
                    progress.setText("正在刷新封面 " + dNow + "/" + targets.size());
                    if (playlistAdapter != null && dNow % 10 == 0)
                        playlistAdapter.notifyDataSetChanged();
                });
            }
            final int fOk = ok, fNone = none, fFailed = failed;
            final boolean cancelled = coverRefreshCancelled;
            ui.post(() -> {
                dlg.dismiss();
                if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
                toast(Core.coverRefreshSummary(fOk, fNone, fFailed, cancelled));
            });
        }).start();
    }

    private Bitmap decodeCoverFile(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 1;
        Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        return bm != null && bm.getWidth() > 0 ? bm : null;
    }

    private Bitmap scaleCoverThumb(Bitmap bm) {
        int w = bm.getWidth(), h = bm.getHeight();
        int longest = Math.max(w, h);
        if (longest <= Core.COVER_TARGET_PX) return bm;
        float s = (float) Core.COVER_TARGET_PX / longest;
        return Bitmap.createScaledBitmap(bm,
            Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
    }

    private Bitmap decodeCoverBytes(byte[] data) {
        if (!Core.isImageBytes(data)) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = Core.coverSampleSize(bounds.outWidth, bounds.outHeight,
            Core.COVER_TARGET_PX);
        return BitmapFactory.decodeByteArray(data, 0, data.length, o);
    }

    /** Embedded picture (mp3 APIC / m4a covr); video falls back to a frame. */
    private Bitmap extractLocalCover(File f, Core.Item it) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            byte[] pic = r.getEmbeddedPicture();
            if (pic != null) {
                Bitmap bm = decodeCoverBytes(pic);
                if (bm != null) return bm;
            }
            if (isVideoItem(it)) {
                long atUs = 1000_000L; // 1s in, past black intro frames
                if (it.durationMs > 0) atUs = Math.min(atUs, it.durationMs * 100L);
                Bitmap frame = r.getFrameAtTime(atUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame != null) return frame;
            }
        } catch (Exception ignored) {
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * Cloud cover without downloading the file: Baidu thumbs first, else a
     * capped Range read of the file head parsed for ID3 APIC / MP4 covr.
     * force (manual refresh) retries once and may widen the head window
     * to the traffic cap. outcome distinguishes no-cover from failure.
     */
    private Bitmap fetchCloudCover(Core.Item it, boolean force, int[] outcome) {
        outcome[0] = Core.COVER_FAILED;
        int attempts = force ? 2 : 1;
        for (int attempt = 0; attempt < attempts; attempt++) {
            try {
                String token = prefs.getString("bd_access", "");
                if (token.isEmpty()) return null;
                String metas = httpGet(Core.baiduFilemetasUrl(token, it.cloudFsId));
                if (metas == null || metas.isEmpty()) continue;
                String thumb = Core.parseBaiduThumb(metas);
                if (!thumb.isEmpty()) {
                    byte[] data = httpGetBytesCapped(thumb, 1024 * 1024, null);
                    Bitmap bm = data == null ? null : decodeCoverBytes(data);
                    if (bm != null) { outcome[0] = Core.COVER_OK; return bm; }
                }
                if (Core.isVideoName(it.cloudPath)) {
                    outcome[0] = Core.COVER_NONE; // no thumb, no head frame
                    return null;
                }
                String dlink = Core.parseDlink(metas);
                if (dlink.isEmpty()) continue;
                String url = Core.streamUrl(dlink, token);
                int window = Core.coverHeadWindow(0, 0, force);
                byte[] head = httpGetBytesCapped(url, window, "bytes=0-" + (window - 1));
                if (head == null) continue;
                byte[] img = Core.parseHeadCover(head);
                int tagSize = Core.id3TagSize(head);
                if (img == null) {
                    int wider = Core.coverHeadWindow(1, tagSize, force);
                    if (wider > head.length) {
                        byte[] more = httpGetBytesCapped(url, wider,
                            "bytes=0-" + (wider - 1));
                        if (more != null) { head = more; img = Core.parseHeadCover(more); }
                    }
                }
                if (img != null) {
                    Bitmap bm = decodeCoverBytes(img);
                    if (bm != null) { outcome[0] = Core.COVER_OK; return bm; }
                    outcome[0] = Core.COVER_NONE; // picture present but undecodable
                    return null;
                }
                // Definitive only when the whole ID3 tag was inside the
                // bytes read (or there is no ID3 tag in a full first
                // window); a truncated tag stays retryable.
                if ((tagSize > 0 && head.length >= tagSize)
                        || (tagSize == 0 && head.length >= Core.COVER_HEAD_BYTES))
                    outcome[0] = Core.COVER_NONE;
                return null;
            } catch (Exception e) {
                // fall through to retry (force) or failure outcome
            }
        }
        return null;
    }

    /** GET at most cap bytes (Range honoured or not); null on any failure. */
    private byte[] httpGetBytesCapped(String url, int cap, String range) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "pan.baidu.com");
            if (range != null) c.setRequestProperty("Range", range);
            int code = c.getResponseCode();
            if (code != 200 && code != 206) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while (bos.size() < cap && (n = in.read(buf, 0,
                        Math.min(buf.length, cap - bos.size()))) > 0)
                    bos.write(buf, 0, n);
            }
            return bos.size() > 0 ? bos.toByteArray() : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Drop cached cover files/memory for a deleted item. */
    private void evictCover(Core.Item it) {
        String key = coverKeyOf(it);
        coverMemCache.remove(key);
        coverFailedSession.remove(key);
        new File(coverDir(), key + ".jpg").delete();
        new File(coverDir(), key + ".none").delete();
    }
    private TextView chip(String t, boolean selected, View.OnClickListener l) {
        TextView v = tv(t, 13, selected ? Color.WHITE : INK);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(14), dp(7), dp(14), dp(7));
        v.setBackground(rounded(selected ? BLUE : Color.WHITE, 18));
        if (selected) v.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        v.setLayoutParams(lp);
        if (l != null) { v.setOnClickListener(l); pressable(v); }
        return v;
    }
    /** Two chips side by side, each half the width (v0.22 settings grids). */
    private LinearLayout chipGridRow(TextView a, TextView b) {
        LinearLayout r = row();
        r.setPadding(0, dp(2), 0, dp(2));
        for (TextView c : new TextView[]{a, b}) {
            c.setTextSize(13.5f);
            c.setPadding(dp(8), dp(10), dp(8), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            c.setLayoutParams(lp);
            r.addView(c);
        }
        return r;
    }
    private ProgressDialog progress(String msg) {
        ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(msg); pd.setCancelable(false); pd.show();
        return pd;
    }

    // ---------- v0.11: Markdown rendering for AI replies ----------
    /** Inline Markdown -> styled text (bold/italic/code/link/strike). */
    private CharSequence inlineSpanned(String md) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (Core.MdRun r : Core.parseInline(md)) {
            int start = sb.length();
            sb.append(r.text);
            int end = sb.length();
            if (end <= start) continue;
            int style = r.bold && r.italic ? Typeface.BOLD_ITALIC
                : r.bold ? Typeface.BOLD : r.italic ? Typeface.ITALIC : -1;
            if (style >= 0) sb.setSpan(new android.text.style.StyleSpan(style),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (r.code) {
                sb.setSpan(new android.text.style.TypefaceSpan("monospace"),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.BackgroundColorSpan(BLUE_SOFT),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.92f),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (!r.link.isEmpty()) {
                sb.setSpan(new android.text.style.ForegroundColorSpan(BLUE),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (r.strike) sb.setSpan(new android.text.style.StrikethroughSpan(),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }
    private TextView mdText(String md, float size, int color) {
        TextView v = tv("", size, color);
        v.setText(inlineSpanned(md));
        v.setLineSpacing(0, 1.3f);
        v.setTextIsSelectable(true);
        return v;
    }
    private LinearLayout.LayoutParams mdLp(int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(topDp), 0, dp(bottomDp));
        return lp;
    }
    /**
     * Render Markdown (AI 解析/翻译 replies) as native views: headings,
     * quotes, lists, tables, code, dividers. Never throws on odd input —
     * Core.parseMarkdown degrades malformed markup to readable text.
     */
    private View markdownView(String md, float baseSize) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        List<Core.MdBlock> blocks;
        try { blocks = Core.parseMarkdown(md); }
        catch (Exception e) { blocks = new ArrayList<>(); }
        if (blocks.isEmpty()) {
            box.addView(mdText(md == null ? "" : md, baseSize, INK));
            return box;
        }
        float[] headSizes = {21, 19, 17.5f, 16.5f, 15.5f, 15};
        for (Core.MdBlock b : blocks) {
            switch (b.type) {
                case Core.MD_HEADING: {
                    int lvl = Math.max(1, Math.min(6, b.level));
                    TextView h = mdText(b.text, headSizes[lvl - 1], lvl <= 2 ? BLUE : INK);
                    h.setTypeface(Typeface.DEFAULT_BOLD);
                    h.setLayoutParams(mdLp(lvl <= 2 ? 16 : 12, 6));
                    box.addView(h);
                    if (lvl <= 2) {
                        View rule = new View(this);
                        rule.setBackgroundColor(LINE);
                        LinearLayout.LayoutParams rp = mdLp(0, 8);
                        rp.height = Math.max(1, dp(1));
                        rule.setLayoutParams(rp);
                        box.addView(rule);
                    }
                    break;
                }
                case Core.MD_QUOTE: {
                    LinearLayout q = row();
                    q.setBackground(rounded(BLUE_SOFT, 10));
                    q.setPadding(dp(12), dp(10), dp(12), dp(10));
                    View bar = new View(this);
                    bar.setBackground(rounded(BLUE, 2));
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        dp(3), ViewGroup.LayoutParams.MATCH_PARENT);
                    blp.rightMargin = dp(10);
                    bar.setLayoutParams(blp);
                    q.addView(bar);
                    TextView qt = mdText(b.text, baseSize, Color.parseColor("#3D4459"));
                    qt.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    q.addView(qt);
                    q.setLayoutParams(mdLp(6, 10));
                    box.addView(q);
                    break;
                }
                case Core.MD_HR: {
                    View rule = new View(this);
                    rule.setBackgroundColor(LINE);
                    LinearLayout.LayoutParams rp = mdLp(10, 10);
                    rp.height = Math.max(1, dp(1));
                    rule.setLayoutParams(rp);
                    box.addView(rule);
                    break;
                }
                case Core.MD_UL: case Core.MD_OL: {
                    LinearLayout r = row();
                    r.setGravity(Gravity.TOP);
                    TextView mark = tv(b.type == Core.MD_OL ? b.marker + "." : "•",
                        baseSize, BLUE);
                    mark.setTypeface(Typeface.DEFAULT_BOLD);
                    mark.setGravity(Gravity.CENTER_HORIZONTAL);
                    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        dp(b.type == Core.MD_OL ? 30 : 20), ViewGroup.LayoutParams.WRAP_CONTENT);
                    mlp.leftMargin = dp(b.level * 16);
                    mark.setLayoutParams(mlp);
                    r.addView(mark);
                    TextView t = mdText(b.text, baseSize, INK);
                    t.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    r.addView(t);
                    r.setLayoutParams(mdLp(3, 3));
                    box.addView(r);
                    break;
                }
                case Core.MD_TABLE: {
                    box.addView(mdTableView(b, baseSize));
                    break;
                }
                case Core.MD_CODE: {
                    TextView code = tv(b.text, baseSize - 1.5f, INK);
                    code.setTypeface(Typeface.MONOSPACE);
                    code.setBackground(rounded(Color.parseColor("#F1F2F7"), 10));
                    code.setPadding(dp(12), dp(10), dp(12), dp(10));
                    code.setTextIsSelectable(true);
                    HorizontalScrollView hs = new HorizontalScrollView(this);
                    hs.addView(code);
                    hs.setLayoutParams(mdLp(6, 10));
                    box.addView(hs);
                    break;
                }
                default: { // paragraph
                    TextView t = mdText(b.text, baseSize, INK);
                    t.setLayoutParams(mdLp(4, 6));
                    box.addView(t);
                }
            }
        }
        return box;
    }
    /** Table block: header row highlighted, cells wrap, wide tables scroll sideways. */
    private View mdTableView(Core.MdBlock b, float baseSize) {
        int cols = b.rows.isEmpty() ? 0 : b.rows.get(0).size();
        int[] widths = new int[cols];
        for (int c = 0; c < cols; c++) {
            int longest = 4;
            for (List<String> row : b.rows)
                if (c < row.size()) longest = Math.max(longest,
                    Core.markdownPlainText(row.get(c)).length());
            widths[c] = dp(Math.max(72, Math.min(190, 44 + longest * 7)));
        }
        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < b.rows.size(); r++) {
            LinearLayout rowView = row();
            rowView.setGravity(Gravity.TOP);
            for (int c = 0; c < cols; c++) {
                String cell = c < b.rows.get(r).size() ? b.rows.get(r).get(c) : "";
                TextView tvCell = mdText(cell, baseSize - 1, INK);
                if (r == 0) tvCell.setTypeface(Typeface.DEFAULT_BOLD);
                tvCell.setPadding(dp(9), dp(7), dp(9), dp(7));
                tvCell.setBackground(roundedStroke(
                    r == 0 ? BLUE_SOFT : (r % 2 == 0 ? Color.WHITE : Color.parseColor("#F8F9FD")),
                    4, LINE));
                tvCell.setLayoutParams(new LinearLayout.LayoutParams(
                    widths[c], ViewGroup.LayoutParams.WRAP_CONTENT));
                rowView.addView(tvCell);
            }
            table.addView(rowView);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(table);
        hs.setLayoutParams(mdLp(6, 12));
        return hs;
    }
    /** Replace a container's content with rendered Markdown (translation cards). */
    private void setMarkdownBody(LinearLayout container, String md, float baseSize) {
        container.removeAllViews();
        container.addView(markdownView(md, baseSize));
    }
    /**
     * Pretty Markdown dialog (解析 / 使用说明): rounded card, header with
     * close button, scrollable rendered content, full-width confirm.
     */
    private AlertDialog showMarkdownDialog(String title, String subtitle, String md) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(14));
        LinearLayout head = row();
        TextView ht = tv(title, 19, INK);
        ht.setTypeface(Typeface.DEFAULT_BOLD);
        ht.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(ht);
        final AlertDialog[] holder = new AlertDialog[1];
        TextView close = tv("✕", 17, GRAY);
        close.setPadding(dp(10), dp(4), dp(2), dp(4));
        close.setOnClickListener(v -> { if (holder[0] != null) holder[0].dismiss(); });
        pressable(close);
        head.addView(close);
        box.addView(head);
        if (subtitle != null && !subtitle.trim().isEmpty()) {
            TextView sub = mdText(subtitle, 15, Color.parseColor("#3D4459"));
            sub.setBackground(rounded(BLUE_SOFT, 10));
            sub.setPadding(dp(12), dp(9), dp(12), dp(9));
            sub.setLayoutParams(mdLp(10, 4));
            box.addView(sub);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(markdownView(md, 15.5f));
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(sv);
        Button ok = btn("知道了", v -> { if (holder[0] != null) holder[0].dismiss(); });
        fullWidth(ok);
        ok.setBackground(rounded(BLUE, 14));
        ok.setTextColor(Color.WHITE);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(ok);
        AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        holder[0] = dlg;
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(rounded(Color.WHITE, 20));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.94);
            int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.88);
            dlg.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            sv.post(() -> {
                if (sv.getHeight() > h) {
                    ViewGroup.LayoutParams lp = sv.getLayoutParams();
                    lp.height = h;
                    sv.setLayoutParams(lp);
                }
            });
        }
        return dlg;
    }
    /** Buttons created by btn() are row-weighted (width 0); in a vertical
     *  container they must be full width or they vanish (settings 保存 bug). */
    private void fullWidth(Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lp.setMargins(0, dp(10), 0, dp(2));
        b.setLayoutParams(lp);
    }
    /** Real version from the installed package — never hard-code it in UI. */
    private String appVersionLabel() {
        try {
            android.content.pm.PackageInfo pi =
                getPackageManager().getPackageInfo(getPackageName(), 0);
            long code = android.os.Build.VERSION.SDK_INT >= 28
                ? pi.getLongVersionCode() : pi.versionCode;
            return "v" + pi.versionName + " (" + code + ")";
        } catch (Exception e) {
            return "";
        }
    }

    private void saveItems() {
        prefs.edit().putString("items_json", Core.itemsToJson(items)).apply();
    }
    private List<String> loadCategories() {
        List<String> out = new ArrayList<>();
        try {
            for (Object o : Core.asList(Core.parseJson(prefs.getString("categories_json", "[]")))) {
                String g = Core.asStr(o).trim();
                if (!g.isEmpty() && !out.contains(g)) out.add(g);
            }
        } catch (Exception ignored) {}
        for (Core.Item it : items) if (!out.contains(it.group)) out.add(it.group);
        return out;
    }
    private void saveCategories() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < categories.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(Core.jsonStr(categories.get(i)));
        }
        prefs.edit().putString("categories_json", sb.append(']').toString()).apply();
    }
    private void ensureCategory(String name) {
        String g = name == null ? "" : name.trim();
        if (!g.isEmpty() && !categories.contains(g)) { categories.add(g); saveCategories(); }
    }
    /** Ids with a saved subtitle file (AI/imported) in the subs directory. */
    private Set<String> subtitleIdsOnDisk() {
        Set<String> ids = new HashSet<>();
        File[] files = subsDir().listFiles();
        if (files != null) for (File f : files) {
            String n = f.getName();
            if (n.endsWith(".en.srt")) ids.add(n.substring(0, n.length() - 7));
            else if (n.endsWith(".zh.srt")) ids.add(n.substring(0, n.length() - 7));
        }
        return ids;
    }
    /**
     * Playlist pipeline, all in memory (fast at 1000+ items): category ->
     * status quick filter -> keyword search (exact episode number ranked
     * first) or the chosen sort when not searching.
     */
    private List<Core.Item> visibleItems() {
        statusFilter = Core.normalizeStatusFilter(statusFilter);
        List<Core.Item> base = Core.filterGroup(items, groupFilter);
        base = Core.filterByStatus(base, statusFilter, null);
        if (!searchQuery.trim().isEmpty())
            return Core.searchItems(base, searchQuery, sortMode);
        return Core.sortItems(base, sortMode);
    }
    private boolean retrievalActive() {
        return !searchQuery.trim().isEmpty()
            || Core.normalizeStatusFilter(statusFilter) != Core.FILTER_ALL;
    }
    private Core.Item findItem(String id) {
        for (Core.Item it : items) if (it.id.equals(id)) return it;
        return null;
    }

    // ---------- main screens: 首页 / 我听 / 我学 / 设置 ----------
    /** Refresh whichever main tab is current (kept name for existing callers). */
    private void buildListScreen() { buildMainScreen(navTab); }

    private void buildMainScreen(int tab) {
        if (tab != 1) exitEditMode();
        navTab = tab;
        onPlayerScreen = false;
        vocabScreen = 0; podScreen = false;
        if (videoFullscreen) { // leaving player: restore portrait
            videoFullscreen = false;
            try {
                setRequestedOrientation(
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            } catch (Exception ignored) {}
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        View content = tab == 0 ? homeContent()
            : tab == 1 ? listenContent()
            : tab == 2 ? learnContent() : settingsContent();
        content.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(content);
        if (currentItem != null) root.addView(miniPlayerBar());
        root.addView(bottomNav());
        setContentView(root);
    }

    private View bottomNav() {
        LinearLayout nav = row();
        nav.setBackgroundColor(Color.WHITE);
        nav.setPadding(dp(8), dp(6), dp(8), dp(8));
        String[] icons = {"⌂", "♫", "✎", "⚙"};
        String[] labels = {"首页", "我听", "我学", "设置"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, dp(4), 0, dp(4));
            cell.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            boolean sel = idx == navTab;
            if (sel) cell.setBackground(rounded(BLUE_SOFT, 14));
            TextView icon = tv(icons[i], 19, sel ? BLUE : GRAY);
            icon.setGravity(Gravity.CENTER);
            TextView label = tv(labels[i], 12, sel ? BLUE : GRAY);
            label.setGravity(Gravity.CENTER);
            if (sel) label.setTypeface(Typeface.DEFAULT_BOLD);
            cell.addView(icon); cell.addView(label);
            cell.setOnClickListener(v -> { if (idx != navTab) buildMainScreen(idx); });
            pressable(cell);
            nav.addView(cell);
        }
        return nav;
    }

    private View miniPlayerBar() {
        LinearLayout mini = row();
        mini.setBackground(rounded(Color.WHITE, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(6), dp(12), dp(2));
        mini.setLayoutParams(lp);
        mini.setPadding(dp(12), dp(8), dp(12), dp(8));
        mini.addView(itemCoverView(currentItem, 44, 44, 15));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(8), 0);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv(currentItem.title, 14, INK);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        final TextView miniSub = tv(miniSubText(), 12, GRAY);
        texts.addView(miniSub);
        mini.addView(texts);
        final Button miniPlay = toolBtn(isPlayingNow() ? "⏸" : "▶", null);
        miniPlay.setOnClickListener(v -> {
            togglePlay();
            if (!onPlayerScreen) { // restart path opened the player instead
                miniPlay.setText(isPlayingNow() ? "⏸" : "▶");
                miniSub.setText(miniSubText());
            }
        });
        miniPlay.setTextSize(20);
        miniPlay.setTextColor(BLUE);
        miniPlay.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mini.addView(miniPlay);
        mini.setOnClickListener(v -> buildPlayerScreen());
        pressable(mini);
        return mini;
    }

    private String miniSubText() {
        if (Core.isPreviewItem(currentItem))
            return isPlayingNow() ? "播客试听中 · 未导入材料库" : "播客试听 · 未导入材料库";
        return isPlayingNow() ? "正在播放 · 点开继续精听" : "点击继续播放";
    }

    private ScrollView scrollOf(LinearLayout body) {
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(16));
        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        return sv;
    }

    private View homeContent() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL); // before adding children, so default layout params are full-width
        TextView title = tv("精听跟读", 26, INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(16), dp(14), dp(16), 0);
        body.addView(title);
        TextView sub = tv("我的英语材料库 · 共 " + items.size() + " 篇", 13, GRAY);
        sub.setPadding(dp(16), dp(2), dp(16), dp(8));
        body.addView(sub);

        // search
        LinearLayout searchCard = card();
        searchCard.setOrientation(LinearLayout.HORIZONTAL);
        searchCard.setGravity(Gravity.CENTER_VERTICAL);
        searchCard.setPadding(dp(14), dp(2), dp(6), dp(2));
        final EditText search = new EditText(this);
        search.setHint("搜索材料");
        search.setText(searchQuery);
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Runnable doSearch = () -> {
            searchQuery = search.getText().toString().trim();
            groupFilter = "全部"; navTab = 1; listenTab = 1;
            statusFilter = Core.FILTER_ALL;
            buildMainScreen(1);
        };
        search.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch.run(); return true; }
            return false;
        });
        searchCard.addView(search);
        Button go = toolBtn("搜索", v -> doSearch.run());
        go.setTextColor(BLUE);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        searchCard.addView(go);
        body.addView(searchCard);

        // category chips
        body.addView(categoryBar(false));

        // continue playing
        Core.Item last = findItem(prefs.getString("last_item", ""));
        if (last != null) {
            body.addView(sectionTitle("继续播放"));
            LinearLayout c = card();
            c.setOrientation(LinearLayout.HORIZONTAL);
            c.setGravity(Gravity.CENTER_VERTICAL);
            c.addView(itemCoverView(last, 60, 60, 18));
            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(dp(14), 0, dp(8), 0);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView t = tv(last.title, 16, INK);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setMaxLines(2);
            mid.addView(t);
            int pct = Core.progressPercent(last);
            mid.addView(tv(last.group + (last.lastPosMs > 0
                ? " · 已听至 " + Core.fmtClock(last.lastPosMs) + (pct > 0 ? "（" + pct + "%）" : "")
                : " · 点开开始精听"), 12, GRAY));
            if (pct > 0) {
                android.widget.ProgressBar pb = new android.widget.ProgressBar(
                    this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(100); pb.setProgress(pct);
                pb.setPadding(0, dp(6), 0, 0);
                mid.addView(pb);
            }
            c.addView(mid);
            TextView play = tv("▶", 24, BLUE);
            c.addView(play);
            c.setOnClickListener(v -> openItem(last, true));
            pressable(c);
            body.addView(c);
        }

        // quick entries (all real actions): one white card, 3x2 even grid
        body.addView(sectionTitle("快捷入口"));
        body.addView(quickGrid());
        body.addView(podcastBanner());

        // my categories as channel cards
        body.addView(sectionTitle("我的分类"));
        List<Core.CategoryStat> stats = Core.categoryStats(items, categories);
        if (stats.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv("还没有分类。点「百度网盘」批量导入一个文件夹，或「本地导入」添加材料。", 14, GRAY));
            body.addView(c);
        }
        for (Core.CategoryStat st : stats) body.addView(categoryCard(st));

        // recent
        List<Core.Item> recent = Core.recentItems(items, prefs.getString("last_item", ""), 3);
        if (!recent.isEmpty()) {
            body.addView(sectionTitle("最近播放"));
            for (Core.Item it : recent) body.addView(itemCard(it));
        }
        return scrollOf(body);
    }

    /**
     * Quick entries as a "king-kong" grid (v0.13): all six actions live in
     * ONE white card as an even 3x2 grid (weight-1 cells, so every column
     * is the same width on any screen). Each entry is a 48dp rounded-square
     * icon tile in a soft tint with a matching deep glyph, above a single-
     * line label — same tile size, same icon/label gap, same label size.
     * Columns: glyph, label (also the quickAction key), tile bg, glyph color.
     */
    private View quickGrid() {
        String[][] entries = {
            {"☁", "百度网盘", "#E8F0FE", "#3B6FD4"},
            {"＋", "本地导入", "#E6F7EE", "#1E9E6A"},
            {"AI", "AI字幕", "#EEF0FF", "#4F46E5"},
            {"Aa", "单词训练", "#FFF3E2", "#E8912D"},
            {"☆", "生词本", "#FDEEF4", "#D94F7A"},
            {"♥", "我的收藏", "#F3EAFE", "#7C4DDB"},
        };
        LinearLayout card = card();
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            for (int c = 0; c < 3; c++) {
                String[] e = entries[r * 3 + c];
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(0, dp(10), 0, dp(10));
                cell.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView icon = tv(e[0], e[0].length() > 1 ? 17 : 21,
                    Color.parseColor(e[3]));
                icon.setTypeface(Typeface.DEFAULT_BOLD);
                icon.setGravity(Gravity.CENTER);
                icon.setBackground(rounded(Color.parseColor(e[2]), 14));
                icon.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
                TextView label = tv(e[1], 13, INK);
                label.setGravity(Gravity.CENTER);
                label.setSingleLine(true);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setPadding(0, dp(8), 0, 0);
                cell.addView(icon);
                cell.addView(label);
                final String name = e[1];
                cell.setOnClickListener(v -> quickAction(name));
                pressable(cell);
                row.addView(cell);
            }
            card.addView(row);
        }
        return card;
    }

    private void quickAction(String name) {
        if (name.equals("百度网盘")) showBaidu();
        else if (name.equals("本地导入")) pickFile(REQ_MEDIA, new String[]{"audio/*", "video/*"});
        else if (name.equals("AI字幕")) {
            if (currentItem != null) { buildPlayerScreen(); runAiTranscription(); }
            else new AlertDialog.Builder(this).setTitle("AI字幕")
                .setMessage("打开任意一篇材料，点播放页顶部的「AI字幕」，会自动生成英文字幕并同步生成中文译文。\n\n云端字幕需要先在「设置」填好自己的 AI 接口（大陆网络推荐「硅基流动（国内直连·免费）」预设 + 它的 Key）；也可以在「设置 → 离线转录」下载约 240MB 本地模型后免费离线生成（无需 Key/网络）。")
                .setPositiveButton("去设置", (d, w) -> buildMainScreen(3))
                .setNegativeButton("知道了", null).show();
        }
        else if (name.equals("单词训练")) showWordTraining();
        else if (name.equals("生词本")) showVocab();
        else if (name.equals("我的收藏")) openCategory("收藏");
    }

    /**
     * v0.42 category bar (home + playlist, identical): a few quick chips
     * (全部 / current / recent / biggest) plus a 全部分类 button opening a
     * one-screen picker — the old sideways-scrolling chip strip hid most
     * categories off-screen. On the playlist (keepRetrieval) switching
     * keeps search/filters; from home it opens the category clean.
     */
    private View categoryBar(boolean keepRetrieval) {
        LinearLayout bar = row();
        bar.setPadding(dp(12), dp(2), dp(12), dp(2));
        Map<String, Integer> counts = Core.categoryCounts(items);
        List<String> groups = Core.groupsOf(items, categories);
        for (String g : Core.quickCategoryChips(groups, counts,
                recentCategories, groupFilter, 2)) {
            final String cat = g;
            Integer n = counts.get(g);
            TextView t = chip(g + " · " + (n == null ? 0 : n),
                g.equals(groupFilter), v -> selectCategory(cat, keepRetrieval));
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(dp(8), dp(7), dp(8), dp(7));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            qlp.setMargins(dp(4), dp(4), dp(4), dp(4));
            t.setLayoutParams(qlp);
            if (!"全部".equals(g) && !"收藏".equals(g))
                t.setOnLongClickListener(v -> { showCategoryMenu(cat); return true; });
            bar.addView(t);
        }
        TextView all = chip("全部分类 ▾", false, v -> showCategoryPicker(keepRetrieval));
        all.setPadding(dp(12), dp(7), dp(12), dp(7));
        all.setTypeface(Typeface.DEFAULT_BOLD);
        all.setTextColor(BLUE);
        all.setBackground(rounded(BLUE_SOFT, 18));
        bar.addView(all);
        TextView add = chip("＋", false, v -> promptNewCategory(null));
        add.setContentDescription("新建分类");
        bar.addView(add);
        return bar;
    }

    private void selectCategory(String cat, boolean keepRetrieval) {
        rememberCategory(cat);
        if (keepRetrieval) {
            groupFilter = cat;
            listScrollPos.remove(cat); // top on switch
            selectedIds.clear();
            buildMainScreen(1);
        } else openCategory(cat);
    }

    /** One-screen category picker: search + counts + recent first. */
    private void showCategoryPicker(boolean keepRetrieval) {
        Map<String, Integer> counts = Core.categoryCounts(items);
        List<String> groups = Core.groupsOf(items, categories);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));
        final EditText search = new EditText(this);
        search.setHint("搜索分类");
        search.setSingleLine(true);
        search.setBackground(rounded(BG, 12));
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        box.addView(search);
        ScrollView sv = new ScrollView(this);
        int listH = Math.min(dp(460),
            (int) (getResources().getDisplayMetrics().heightPixels * 0.55f));
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, listH));
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, dp(4));
        sv.addView(list);
        box.addView(sv);
        final AlertDialog[] dlgRef = new AlertDialog[1];
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            List<String> ordered = Core.categoryPickerOrder(groups, counts,
                recentCategories, search.getText().toString());
            if (ordered.isEmpty()) {
                TextView none = tv("没有符合的分类，换个关键词试试。", 14, GRAY);
                none.setPadding(dp(8), dp(16), dp(8), dp(16));
                list.addView(none);
                return;
            }
            for (String g : ordered) {
                final String cat = g;
                boolean sel = cat.equals(groupFilter);
                LinearLayout r = row();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(12), dp(10), dp(12), dp(10));
                if (sel) r.setBackground(rounded(BLUE_SOFT, 12));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, dp(2), 0, dp(2));
                r.setLayoutParams(rlp);
                TextView name = tv(cat, 15, sel ? BLUE : INK);
                if (sel) name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                r.addView(name);
                if (recentCategories.contains(cat)
                        && !"全部".equals(cat) && !"收藏".equals(cat)) {
                    TextView badge = tv("最近", 11, GRAY);
                    badge.setBackground(rounded(BG, 8));
                    badge.setPadding(dp(6), dp(2), dp(6), dp(2));
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.setMargins(0, 0, dp(8), 0);
                    badge.setLayoutParams(blp);
                    r.addView(badge);
                }
                Integer n = counts.get(cat);
                r.addView(tv("共" + (n == null ? 0 : n) + "篇", 13, GRAY));
                if (sel) {
                    TextView tick = tv("  ✓", 15, BLUE);
                    tick.setTypeface(Typeface.DEFAULT_BOLD);
                    r.addView(tick);
                }
                r.setOnClickListener(v -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    selectCategory(cat, keepRetrieval);
                });
                if (!"全部".equals(cat) && !"收藏".equals(cat))
                    r.setOnLongClickListener(v -> {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        showCategoryMenu(cat);
                        return true;
                    });
                pressable(r);
                list.addView(r);
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {
                render[0].run();
            }
            public void afterTextChanged(Editable e) {}
        });
        render[0].run();
        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("选择分类（共 " + groups.size() + " 个 · 长按可重命名/删除）")
            .setView(box)
            .setPositiveButton("＋ 新建分类", (d, w) -> promptNewCategory(null))
            .setNegativeButton("取消", null)
            .create();
        dlgRef[0] = dlg;
        dlg.show();
    }

    private List<String> loadRecentCategories() {
        List<String> out = new ArrayList<>();
        try {
            for (Object o : Core.asList(Core.parseJson(
                    prefs.getString("recent_categories_json", "[]")))) {
                String g = Core.asStr(o).trim();
                if (!g.isEmpty() && !out.contains(g)) out.add(g);
            }
        } catch (Exception ignored) {}
        return out;
    }
    private void rememberCategory(String cat) {
        recentCategories = Core.recentCategoriesUpdate(recentCategories, cat, 8);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < recentCategories.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(Core.jsonStr(recentCategories.get(i)));
        }
        prefs.edit().putString("recent_categories_json",
            sb.append(']').toString()).apply();
    }

    private void openCategory(String cat) {
        rememberCategory(cat);
        groupFilter = cat;
        listScrollPos.remove(cat); // v0.27: switching category starts at top
        searchQuery = "";
        statusFilter = Core.FILTER_ALL;
        selectedIds.clear();
        navTab = 1; listenTab = 1;
        buildMainScreen(1);
    }

    private View categoryCard(Core.CategoryStat st) {
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.addView(coverView(st.name, 72, 72, 22));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(14), 0, dp(8), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv(st.name, 17, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(t);
        mid.addView(tv("共" + st.count + "篇"
            + (st.playedCount > 0 ? " · 已听" + st.playedCount + "篇" : "")
            + (st.latestMs > 0 ? " · " + Core.fmtDate(st.latestMs) : ""), 13, GRAY));
        c.addView(mid);
        c.addView(tv("›", 22, GRAY));
        final String cat = st.name;
        c.setOnClickListener(v -> openCategory(cat));
        if (!"全部".equals(cat) && !"收藏".equals(cat))
            c.setOnLongClickListener(v -> { showCategoryMenu(cat); return true; });
        pressable(c);
        return c;
    }


    /** v0.44: Chinese title line (only when cached + shown). */
    private TextView titleZhLine(String zh, int sp) {
        if (zh == null || zh.trim().isEmpty()
                || !prefs.getBoolean("show_title_zh", true)) return null;
        TextView v = tv(zh.trim(), sp, GRAY);
        v.setMaxLines(2);
        return v;
    }
    private String importedTitleZh(String audioUrl) {
        for (Core.Item it : items)
            if (audioUrl != null && audioUrl.equals(it.streamUrl))
                return it.titleZh == null ? "" : it.titleZh;
        return "";
    }
    /** One material as a white card (home recent / learn lists). */
    private View itemCard(Core.Item it) {
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.addView(itemCoverView(it, 56, 56, 16));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv((it.favorite ? "★ " : "") + it.title, 15, INK);
        t.setMaxLines(2);
        mid.addView(t);
        TextView zhLine = titleZhLine(it.titleZh, 13);
        if (zhLine != null) mid.addView(zhLine);
        mid.addView(tv(itemSubText(it), 12, GRAY));
        c.addView(mid);
        c.addView(tv(it.downloaded ? "▶" : "☁", 17, BLUE));
        if (!"sample".equals(it.id)) {
            TextView more = tv("⋮", 20, GRAY);
            more.setGravity(Gravity.CENTER);
            more.setPadding(dp(10), dp(6), dp(2), dp(6));
            more.setOnClickListener(v -> showItemMenu(it));
            pressable(more);
            c.addView(more);
        }
        c.setOnClickListener(v -> openItem(it, false));
        c.setOnLongClickListener(v -> { showItemMenu(it); return true; });
        pressable(c);
        return c;
    }

    private String itemSubText(Core.Item it) {
        StringBuilder sub = new StringBuilder(
            it.durationMs > 0 ? "时长 " + Core.fmtClock(it.durationMs)
                : it.isCloud() && !it.downloaded ? "百度网盘 · 点开直接播放"
                : it.isStream() && !it.downloaded ? it.source + " · 点开直接播放" : "时长 --:--");
        if (it.size > 0) sub.append(" | ").append(Core.fmtSize(it.size));
        if (it.playCount > 0) sub.append(" | 已听").append(it.playCount).append("次");
        sub.append(" | ").append(it.group);
        return sub.toString();
    }

    private View listenContent() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView title = tv("我听", 26, INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(16), dp(14), dp(16), dp(4));
        body.addView(title);

        LinearLayout tabs = row();
        tabs.setPadding(dp(16), dp(2), dp(16), dp(6));
        String[] names = {"频道收藏", "播放列表"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView t = tv(names[i], 17, idx == listenTab ? INK : GRAY);
            if (idx == listenTab) t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setPadding(0, dp(4), dp(22), dp(4));
            t.setOnClickListener(v -> { listenTab = idx; buildMainScreen(1); });
            pressable(t);
            tabs.addView(t);
        }
        View sp = new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        tabs.addView(sp);
        TextView edit = tv(listenTab == 0 ? "＋ 新建分类"
            : editMode ? "完成" : "批量管理", 14, BLUE);
        edit.setOnClickListener(v -> {
            if (listenTab == 0) promptNewCategory(null);
            else if (editMode) { exitEditMode(); buildMainScreen(1); }
            else { editMode = true; selectedIds.clear(); buildMainScreen(1); }
        });
        pressable(edit);
        tabs.addView(edit);
        body.addView(tabs);

        if (listenTab == 0) {
            LinearLayout scrollBody = new LinearLayout(this);
            for (Core.CategoryStat st : Core.categoryStats(items, categories))
                scrollBody.addView(categoryCard(st));
            // all + favorites shortcuts as channel cards
            Map<String, Integer> counts = Core.categoryCounts(items);
            Core.CategoryStat all = new Core.CategoryStat();
            all.name = "全部"; all.count = counts.containsKey("全部") ? counts.get("全部") : 0;
            Core.CategoryStat fav = new Core.CategoryStat();
            fav.name = "收藏"; fav.count = counts.containsKey("收藏") ? counts.get("收藏") : 0;
            scrollBody.addView(categoryCard(all));
            scrollBody.addView(categoryCard(fav));
            TextView tip = tv("长按分类卡片可重命名 / 删除分类（不删材料）", 12, GRAY);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(dp(16), dp(10), dp(16), dp(10));
            scrollBody.addView(tip);
            View sv = scrollOf(scrollBody);
            sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            body.addView(sv);
            return body;
        }

        // playlist: resident search + quick filters (v0.10, for 1000+ item
        // categories). Typing filters in place without rebuilding the
        // screen, so the keyboard and focus stay put.
        body.addView(categoryBar(true));
        body.addView(playlistSearchBar());
        HorizontalScrollView fhsv = new HorizontalScrollView(this);
        fhsv.setHorizontalScrollBarEnabled(false);
        filterChipsRow = row();
        filterChipsRow.setPadding(dp(12), 0, dp(12), dp(2));
        fhsv.addView(filterChipsRow);
        body.addView(fhsv);
        refreshFilterChips();

        if (editMode) {
            // v0.32: two-row batch bar — count/select-all on top, then the
            // three distinct actions (delete entries / clear downloads /
            // clear subtitles) as equal-width buttons so none is cramped.
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.VERTICAL);
            bar.setBackground(rounded(Color.WHITE, 14));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(dp(16), dp(4), dp(16), dp(4));
            bar.setLayoutParams(blp);
            bar.setPadding(dp(14), dp(8), dp(14), dp(10));
            LinearLayout top = row();
            editCountView = tv("", 14, INK);
            editCountView.setTypeface(Typeface.DEFAULT_BOLD);
            editCountView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            top.addView(editCountView);
            selectAllView = tv("全选", 14, BLUE);
            selectAllView.setPadding(dp(10), dp(4), dp(2), dp(4));
            selectAllView.setOnClickListener(v -> {
                if (Core.allVisibleSelected(selectedIds, currentVis)) selectedIds.clear();
                else Core.selectAllVisible(selectedIds, currentVis);
                refreshEditBar(currentVis);
                if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
            });
            pressable(selectAllView);
            top.addView(selectAllView);
            bar.addView(top);
            LinearLayout actions = row();
            actions.setPadding(0, dp(6), 0, 0);
            deleteSelectedView = batchActionBtn("删除所选条目",
                Color.parseColor("#D92D20"), v -> {
                    if (selectedIds.isEmpty()) { toast("先勾选要删除的材料"); return; }
                    confirmDelete(new HashSet<>(selectedIds));
                });
            actions.addView(deleteSelectedView);
            clearDownloadsView = batchActionBtn("清除所选下载", BLUE, v -> {
                if (selectedIds.isEmpty()) { toast("先勾选要清除下载的材料"); return; }
                confirmClearDownloads(new HashSet<>(selectedIds));
            });
            actions.addView(clearDownloadsView);
            clearSubtitlesView = batchActionBtn("清除所选字幕", BLUE, v -> {
                if (selectedIds.isEmpty()) { toast("先勾选要清除字幕的材料"); return; }
                confirmClearSubtitles(new HashSet<>(selectedIds));
            });
            actions.addView(clearSubtitlesView);
            bar.addView(actions);
            LinearLayout actions2 = row();
            actions2.setPadding(0, dp(6), 0, 0);
            refreshCoversView = batchActionBtn("刷新所选封面", BLUE, v -> {
                if (selectedIds.isEmpty()) { toast("先勾选要刷新封面的材料"); return; }
                refreshCoversBatch(new HashSet<>(selectedIds));
            });
            actions2.addView(refreshCoversView);
            bar.addView(actions2);
            body.addView(bar);
        } else {
            LinearLayout tools = row();
            tools.setPadding(dp(12), dp(2), dp(12), dp(2));
            sortBtnView = toolBtn("⇅ " + sortShortName(sortMode),
                v -> showSortPanel());
            sortBtnView.setTextColor(BLUE);
            tools.addView(sortBtnView);
            tools.addView(toolBtn("＋ 导入媒体", v -> pickFile(REQ_MEDIA, new String[]{"audio/*", "video/*"})));
            tools.addView(toolBtn("☁ 百度网盘", v -> showBaidu()));
            tools.addView(toolBtn("↗ 分享", v -> shareLibrary()));
            body.addView(tools);
        }

        LinearLayout emptyCard = card();
        emptyView = tv("", 14, GRAY);
        emptyCard.addView(emptyView);
        emptyCard.setVisibility(View.GONE);
        body.addView(emptyCard);
        playlistList = new ListView(this);
        playlistList.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        playlistList.setDivider(null);
        playlistList.setPadding(0, dp(2), 0, dp(8));
        playlistList.setClipToPadding(false);
        playlistAdapter = new ItemAdapter(new ArrayList<>());
        playlistList.setAdapter(playlistAdapter);
        playlistList.setOnItemClickListener((p, v, pos, id) ->
            onPlaylistTap(currentVis.get(pos), currentVis));
        playlistList.setOnItemLongClickListener((p, v, pos, id) -> {
            if (editMode) onPlaylistTap(currentVis.get(pos), currentVis);
            else showItemMenu(currentVis.get(pos));
            return true;
        });
        // remember where the user was in each (unfiltered) category, so
        // coming back from the player does not restart the long scroll
        playlistList.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int state) {}
            public void onScroll(AbsListView view, int first, int count, int total) {
                if (retrievalActive() || total == 0) return;
                View child = view.getChildAt(0);
                listScrollPos.put(groupFilter,
                    new int[]{first, child == null ? 0 : child.getTop()});
            }
        });
        body.addView(playlistList);
        refreshPlaylist(true);
        return body;
    }


    private String sortShortName(int mode) {
        switch (mode) {
            case Core.SORT_TIME_OLD: return "时间旧→新";
            case Core.SORT_TIME_NEW: return "时间新→旧";
            case Core.SORT_TITLE_AZ: return "从A到Z";
            case Core.SORT_TITLE_ZA: return "从Z到A";
            case Core.SORT_RECENT: return "最近播放";
            default: return "推荐排序";
        }
    }

    /**
     * v0.26 bottom sort panel (reference layout): episode-range quick
     * jump chips on top, single-choice sort modes, and 全部/未听/已听
     * display filter linked to the status chips. Sort choice is global
     * (one habit across categories) and persisted.
     */
    private void showSortPanel() {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(8));
        TextView head = tv("排序（共" + currentVis.size() + "篇）", 17, INK);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(head);

        // episode range quick jump (only when the list is long enough)
        List<Core.RangeSeg> segs = Core.rangeSegments(currentVis, 40);
        if (segs.size() > 1) {
            TextView segTip = tv("编号范围（点选定位）", 12, GRAY);
            segTip.setPadding(0, dp(12), 0, dp(2));
            box.addView(segTip);
            for (int i = 0; i < segs.size(); i += 4) {
                LinearLayout r = row();
                for (int k = i; k < Math.min(i + 4, segs.size()); k++) {
                    final Core.RangeSeg seg = segs.get(k);
                    TextView c = chip(seg.label, false, v -> {
                        if (holder[0] != null) holder[0].dismiss();
                        jumpToPlaylistIndex(seg.startIndex);
                    });
                    c.setBackground(rounded(Color.parseColor("#F1F2F7"), 10));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                    lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                    c.setLayoutParams(lp);
                    r.addView(c);
                }
                for (int k = segs.size() - i; k < 4; k++) {
                    View sp = new View(this);
                    sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
                    r.addView(sp);
                }
                box.addView(r);
            }
        }

        String[] icons = {"Ⓐ", "🕐", "🕐", "⇅", "⇅", "▶"};
        for (int i = 0; i < Core.SORT_NAMES.length; i++) {
            final int mode = i;
            LinearLayout r = row();
            r.setPadding(dp(2), dp(13), dp(2), dp(13));
            r.addView(tv(icons[i], 16, GRAY));
            TextView name = tv("  " + Core.SORT_NAMES[i], 16, INK);
            name.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(name);
            if (mode == sortMode) {
                TextView check = tv("✓", 17, BLUE);
                check.setTypeface(Typeface.DEFAULT_BOLD);
                r.addView(check);
            }
            r.setOnClickListener(v -> {
                sortMode = mode;
                prefs.edit().putInt("sort_mode", sortMode).apply();
                if (sortBtnView != null)
                    sortBtnView.setText("⇅ " + sortShortName(sortMode));
                listScrollPos.remove(groupFilter); // order changed
                refreshPlaylist(false);
                if (playlistList != null) playlistList.post(() ->
                    playlistList.setSelection(0));
                if (holder[0] != null) holder[0].dismiss();
                toast("已按「" + Core.SORT_NAMES[mode] + "」排序");
            });
            pressable(r);
            box.addView(r);
            if (i < Core.SORT_NAMES.length - 1) {
                View div = new View(this);
                div.setBackgroundColor(LINE);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));
                box.addView(div);
            }
        }

        // display filter, linked with the status chips above the list
        LinearLayout fr = row();
        fr.setPadding(dp(2), dp(14), dp(2), dp(6));
        TextView fl = tv("▤  文章显示", 16, INK);
        fl.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        fr.addView(fl);
        String[] fnames = {"全部", "未听", "已听"};
        int[] fvals = {Core.FILTER_ALL, Core.FILTER_UNPLAYED, Core.FILTER_PLAYED};
        for (int i = 0; i < 3; i++) {
            final int f = fvals[i];
            fr.addView(chip(fnames[i], statusFilter == f, v -> {
                statusFilter = f;
                refreshFilterChips();
                refreshPlaylist(false);
                if (holder[0] != null) holder[0].dismiss();
                showSortPanel(); // reopen with fresh selection + count
            }));
        }
        box.addView(fr);

        TextView close = tv("关闭", 15, GRAY);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, dp(12), 0, dp(12));
        close.setOnClickListener(v -> { if (holder[0] != null) holder[0].dismiss(); });
        pressable(close);
        box.addView(close);

        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this).setView(sv).create();
        holder[0] = dlg;
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(rounded(Color.WHITE, 20));
            android.view.WindowManager.LayoutParams lp =
                dlg.getWindow().getAttributes();
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.gravity = Gravity.BOTTOM;
            dlg.getWindow().setAttributes(lp);
        }
    }

    /** Scroll the playlist to an index and flash that card. */
    private void jumpToPlaylistIndex(int index) {
        if (index < 0 || index >= currentVis.size()) return;
        final Core.Item hit = currentVis.get(index);
        highlightItemId = hit.id;
        if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
        if (playlistList != null) playlistList.post(() -> {
            playlistList.setSelection(index);
            playlistList.smoothScrollToPosition(index);
        });
        toast("已定位到 " + hit.title);
        ui.postDelayed(() -> {
            if (hit.id.equals(highlightItemId)) {
                highlightItemId = "";
                if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
            }
        }, 2600);
    }

    /** Resident playlist search box: type to filter, Enter jumps to the hit. */
    private View playlistSearchBar() {
        LinearLayout searchCard = card();
        searchCard.setOrientation(LinearLayout.HORIZONTAL);
        searchCard.setGravity(Gravity.CENTER_VERTICAL);
        searchCard.setPadding(dp(14), dp(2), dp(6), dp(2));
        final EditText search = new EditText(this);
        search.setHint("搜索材料");
        search.setText(searchQuery);
        search.setSelection(search.getText().length());
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        searchCard.addView(tv("🔍", 15, GRAY));
        searchCard.addView(search);
        resultCountView = tv("", 13, BLUE);
        searchCard.addView(resultCountView);
        clearSearchView = tv("✕", 17, GRAY);
        clearSearchView.setPadding(dp(10), dp(6), dp(10), dp(6));
        clearSearchView.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clearSearchView.setOnClickListener(v -> search.setText(""));
        pressable(clearSearchView);
        searchCard.addView(clearSearchView);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                searchQuery = s.toString();
                clearSearchView.setVisibility(
                    searchQuery.trim().isEmpty() ? View.GONE : View.VISIBLE);
                refreshPlaylist(false);
            }
        });
        search.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { jumpToFirstMatch(); return true; }
            return false;
        });
        return searchCard;
    }

    /** Enter in the search box: scroll to and flash the best match. */
    private void jumpToFirstMatch() {
        if (currentVis.isEmpty()) { toast("没有找到匹配的材料"); return; }
        final Core.Item hit = currentVis.get(0);
        highlightItemId = hit.id;
        if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
        if (playlistList != null) playlistList.post(() -> {
            playlistList.setSelection(0);
            playlistList.smoothScrollToPosition(0);
        });
        toast("已定位到 " + hit.title);
        ui.postDelayed(() -> {
            if (hit.id.equals(highlightItemId)) {
                highlightItemId = "";
                if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
            }
        }, 2600);
    }

    /**
     * v0.32 status chips only: 全部状态/未听/已听/收藏/已下载. The old
     * 有字幕 chip and the dg·365/rv·364/pb·352/pr·13 suffix chips were
     * removed at the user's request; a stale removed-filter value is
     * normalised back to 全部状态. Suffix narrowing still works through
     * the search box ("170 dg").
     */
    private void refreshFilterChips() {
        if (filterChipsRow == null) return;
        statusFilter = Core.normalizeStatusFilter(statusFilter);
        filterChipsRow.removeAllViews();
        for (int i = 0; i < Core.STATUS_FILTERS.length; i++) {
            final int f = Core.STATUS_FILTERS[i];
            filterChipsRow.addView(chip(Core.STATUS_FILTER_NAMES[i],
                statusFilter == f, v -> {
                    statusFilter = f;
                    refreshFilterChips();
                    refreshPlaylist(false);
                }));
        }
    }

    /**
     * Recompute the visible playlist in place (search typing, filter chips):
     * updates the adapter, the result count, the empty state and the batch
     * selection scope. Optionally restores the remembered scroll position.
     */
    private void refreshPlaylist(boolean restoreScroll) {
        currentVis = visibleItems();
        Core.pruneSelection(selectedIds, currentVis);
        if (playlistAdapter != null) playlistAdapter.setData(currentVis);
        if (resultCountView != null)
            resultCountView.setText(retrievalActive() ? "找到 " + currentVis.size() + " 篇" : "");
        if (emptyView != null) {
            View emptyCard = (View) emptyView.getParent();
            if (emptyCard != null)
                emptyCard.setVisibility(currentVis.isEmpty() ? View.VISIBLE : View.GONE);
            emptyView.setText(retrievalActive()
                ? "没有找到匹配的材料，换个编号/关键词，或清除筛选试试。"
                : "这个分类还没有材料。点「导入媒体」，或点「百度网盘」批量导入整个文件夹。");
        }
        if (editMode) refreshEditBar(currentVis);
        if (restoreScroll && !retrievalActive() && playlistList != null) {
            int[] pos = listScrollPos.get(groupFilter);
            if (pos != null && pos[0] > 0 && pos[0] < currentVis.size()) {
                final int index = pos[0], top = pos[1];
                playlistList.post(() -> playlistList.setSelectionFromTop(index, top));
            }
        }
    }

    private View learnContent() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL); // before adding children, so default layout params are full-width
        TextView title = tv("我学", 26, INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(16), dp(14), dp(16), dp(4));
        body.addView(title);
        Core.LibraryStat st = Core.libraryStats(items);
        int vocabN = prefs.getStringSet("vocab", new HashSet<>()).size();
        body.addView(statGrid(new String[][]{
            {String.valueOf(st.total), "材料总数"},
            {String.valueOf(st.playedItems), "已听篇数"},
            {String.valueOf(vocabN), "生词"},
            {String.valueOf(st.totalPlays), "累计播放"},
            {String.valueOf(st.favorites), "收藏材料"},
            {String.valueOf(st.downloaded), "已下载"}}));

        body.addView(sectionTitle("学习工具"));
        int dueN = Core.dueCount(vocabEntries(), System.currentTimeMillis());
        int masteredN = Core.masteredCount(vocabEntries());
        body.addView(entryCard("☆", "生词本",
            vocabN + " 个生词 · 今日待复习 " + dueN + " · 已掌握 " + masteredN,
            v -> showVocab()));
        body.addView(entryCard("W", "单词训练",
            dueN > 0 ? "今日 " + dueN + " 词到期 · 翻卡/选择/拼写/填空"
                : "遗忘曲线复习 · 翻卡/选择/拼写/填空",
            v -> showWordTraining()));
        body.addView(entryCard("♥", "收藏材料", st.favorites + " 篇", v -> openCategory("收藏")));
        body.addView(entryCard("?", "使用说明", "手势、分类、AI字幕与译文", v -> showHelp()));

        List<Core.Item> recent = Core.recentItems(items, prefs.getString("last_item", ""), 5);
        body.addView(sectionTitle("最近播放"));
        if (recent.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv("还没有播放记录，去「首页」或「我听」打开一篇材料开始精听。", 14, GRAY));
            body.addView(c);
        }
        for (Core.Item it : recent) body.addView(itemCard(it));
        return scrollOf(body);
    }

    /**
     * Library stats as ONE white card with an even 3x2 grid (v0.14, same
     * design language as the v0.13 quick-entry grid): weight-1 cells fill
     * the card width on any screen, hairline dividers between cells/rows.
     * Numbers and labels are single-line; the number size steps down for
     * longer values so a 4-digit count (e.g. 1095) never wraps.
     * (The old separate stat rows shrank to content width: the page body
     * was still horizontal when they were added, so they got wrap-content
     * layout params and the weight cells collapsed, wrapping 1095/labels.)
     */
    private View statGrid(String[][] stats) {
        LinearLayout card = card();
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        int dividerColor = Color.parseColor("#EEF0F6");
        for (int r = 0; r < 2; r++) {
            if (r > 0) {
                View hLine = new View(this);
                hLine.setBackgroundColor(dividerColor);
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                hlp.setMargins(dp(14), 0, dp(14), 0);
                hLine.setLayoutParams(hlp);
                card.addView(hLine);
            }
            LinearLayout row = row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            for (int c = 0; c < 3; c++) {
                if (c > 0) {
                    View vLine = new View(this);
                    vLine.setBackgroundColor(dividerColor);
                    LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(1), dp(44));
                    vLine.setLayoutParams(vlp);
                    row.addView(vLine);
                }
                String[] e = stats[r * 3 + c];
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(4), dp(12), dp(4), dp(10));
                cell.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                int len = e[0].length();
                float numSize = len <= 2 ? 24 : len == 3 ? 23 : len == 4 ? 22
                    : len == 5 ? 19 : 16;
                TextView num = tv(e[0], numSize, BLUE);
                num.setTypeface(Typeface.DEFAULT_BOLD);
                num.setGravity(Gravity.CENTER);
                num.setSingleLine(true);
                TextView label = tv(e[1], 12, GRAY);
                label.setGravity(Gravity.CENTER);
                label.setSingleLine(true);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setPadding(0, dp(4), 0, 0);
                cell.addView(num);
                cell.addView(label);
                row.addView(cell);
            }
            card.addView(row);
        }
        return card;
    }

    private View entryCard(String icon, String name, String desc, View.OnClickListener l) {
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.addView(coverView(name, 48, 48, 17));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(14), 0, dp(8), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv(name, 16, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        mid.addView(t);
        mid.addView(tv(desc, 12, GRAY));
        c.addView(mid);
        c.addView(tv("›", 22, GRAY));
        c.setOnClickListener(l);
        pressable(c);
        return c;
    }

    private void shareLibrary() {
        StringBuilder sb = new StringBuilder("我的精听材料（共 ").append(items.size()).append(" 条）：\n");
        for (Core.Item it : items) sb.append("· ").append(it.title).append('\n');
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, sb.toString());
        startActivity(Intent.createChooser(i, "分享材料清单"));
    }

    private void showItemMenu(Core.Item it) {
        List<String> labels = new ArrayList<>();
        labels.add(it.favorite ? "取消收藏" : "收藏");
        labels.add("移动到分类（当前：" + it.group + "）");
        if ((it.isCloud() || it.isStream()) && !it.downloaded) { labels.add("直接播放（流式）"); labels.add("下载到本地（离线）"); }
        // v0.32: three distinct removals — clear download / clear
        // subtitles (both keep the entry) vs delete the entry itself.
        if (Core.canClearDownload(it)) labels.add("只删除已下载内容（保留条目）");
        if (hasSavedSubtitles(it)) labels.add("清除字幕内容（保留条目）");
        if (!"sample".equals(it.id)) labels.add("刷新封面");
        labels.add("单词训练");
        labels.add("批量管理（多选）");
        if (!"sample".equals(it.id)) labels.add("删除条目…");
        new AlertDialog.Builder(this).setTitle(it.title)
            .setItems(labels.toArray(new String[0]), (d, which) -> {
                String act = labels.get(which);
                if (act.contains("收藏")) { it.favorite = !it.favorite; saveItems(); buildListScreen(); }
                else if (act.startsWith("移动到分类")) showMoveToCategory(it);
                else if (act.equals("直接播放（流式）")) openItem(it, false);
                else if (act.equals("下载到本地（离线）")) {
                    if (it.isStream() && !it.isCloud()) downloadStreamItem(it, false);
                    else downloadCloudItem(it, false);
                }
                else if (act.startsWith("只删除已下载内容")) {
                    Set<String> one = new HashSet<>();
                    one.add(it.id);
                    confirmClearDownloads(one);
                }
                else if (act.startsWith("清除字幕内容")) {
                    Set<String> one = new HashSet<>();
                    one.add(it.id);
                    confirmClearSubtitles(one);
                }
                else if (act.equals("刷新封面")) refreshCover(it);
                else if (act.equals("单词训练")) showWordTraining();
                else if (act.startsWith("批量管理")) {
                    editMode = true; listenTab = 1;
                    selectedIds.clear();
                    if (!"sample".equals(it.id)) selectedIds.add(it.id);
                    buildMainScreen(1);
                }
                else if (act.startsWith("删除条目")) {
                    Set<String> one = new HashSet<>();
                    one.add(it.id);
                    confirmDelete(one);
                }
            }).show();
    }


    // ---------- v0.9: single / batch deletion ----------
    private void exitEditMode() {
        editMode = false;
        selectedIds.clear();
    }

    /** Equal-width batch action button (v0.32 three-action batch bar). */
    private TextView batchActionBtn(String label, int color, View.OnClickListener l) {
        TextView t = tv(label, 13, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(4), dp(9), dp(4), dp(9));
        t.setBackground(rounded(Color.parseColor("#F1F2F7"), 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(dp(3), 0, dp(3), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        pressable(t);
        return t;
    }

    private void refreshEditBar(List<Core.Item> vis) {
        if (editCountView != null)
            editCountView.setText("已选 " + selectedIds.size() + " 篇");
        if (selectAllView != null)
            selectAllView.setText(Core.allVisibleSelected(selectedIds, vis) ? "取消全选" : "全选");
        boolean empty = selectedIds.isEmpty();
        if (deleteSelectedView != null)
            deleteSelectedView.setTextColor(empty
                ? GRAY : Color.parseColor("#D92D20"));
        if (clearDownloadsView != null)
            clearDownloadsView.setTextColor(empty ? GRAY : BLUE);
        if (clearSubtitlesView != null)
            clearSubtitlesView.setTextColor(empty ? GRAY : BLUE);
        if (refreshCoversView != null)
            refreshCoversView.setTextColor(empty ? GRAY : BLUE);
    }

    /** Playlist tap: toggle selection in edit mode, otherwise open and play. */
    private void onPlaylistTap(Core.Item it, List<Core.Item> vis) {
        if (!editMode) { openItem(it, false); return; }
        if ("sample".equals(it.id)) { toast("内置示例不能删除"); return; }
        Core.toggleSelection(selectedIds, it.id);
        refreshEditBar(vis);
        if (playlistAdapter != null) playlistAdapter.notifyDataSetChanged();
    }

    /** Real bytes of an item's app-private media copy + saved subtitles. */
    private long localBytesOf(Core.Item it) {
        long bytes = 0;
        String base = getFilesDir().getAbsolutePath();
        if (Core.isAppPrivatePath(it.path, base)) {
            File f = new File(it.path);
            if (f.exists()) bytes += f.length();
        }
        for (String suffix : new String[]{".en.srt", ".zh.srt"}) {
            File f = new File(subsDir(), it.id + suffix);
            if (f.exists()) bytes += f.length();
        }
        return bytes;
    }

    /** Confirm dialog shared by single and batch deletion. */
    private void confirmDelete(Set<String> ids) {
        Map<String, Long> bytes = new java.util.HashMap<>();
        for (Core.Item it : items) if (ids.contains(it.id)) bytes.put(it.id, localBytesOf(it));
        Core.DeletePlan plan = Core.planDeletion(items, ids, bytes,
            currentItem == null ? "" : currentItem.id);
        if (plan.count == 0) { toast("没有可删除的材料"); return; }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(10), dp(22), dp(4));
        StringBuilder msg = new StringBuilder();
        if (plan.count == 1) msg.append("从材料库删除条目「").append(plan.targets.get(0).title).append("」？\n");
        else msg.append("从材料库删除选中的 ").append(plan.count).append(" 篇条目？\n");
        if (plan.cloudCount > 0)
            msg.append("\n其中 ").append(plan.cloudCount)
               .append(" 篇是百度网盘条目：只删 App 里的条目，不会删除网盘里的原文件。");
        msg.append("\n本地导入的材料只删 App 内的副本，你手机里的原文件不会动。");
        if (plan.includesCurrent)
            msg.append("\n正在播放的材料在其中，删除后会停止播放。");
        msg.append("\n\n删除后不可恢复。");
        box.addView(tv(msg.toString(), 14, INK));

        final CheckBox alsoLocal = new CheckBox(this);
        alsoLocal.setText("同时删除 App 内的本地下载文件和字幕"
            + (plan.localBytes > 0 ? "（释放约 " + Core.fmtSize(plan.localBytes) + "）" : ""));
        alsoLocal.setChecked(plan.localBytes > 0);
        alsoLocal.setEnabled(plan.localBytes > 0);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(10), 0, 0);
        alsoLocal.setLayoutParams(clp);
        box.addView(alsoLocal);
        box.addView(tv(plan.localBytes > 0
            ? "不勾选则只删材料库条目，本地文件留在 App 里占空间。"
            : "这些材料在 App 里没有本地文件，只有条目会被删除。", 12, GRAY));

        new AlertDialog.Builder(this)
            .setTitle(plan.count == 1 ? "删除条目" : "删除所选条目")
            .setView(box)
            .setPositiveButton("删除条目", (d, w) -> performDelete(plan, alsoLocal.isChecked()))
            .setNegativeButton("取消", null)
            .show();
    }

    private void performDelete(Core.DeletePlan plan, boolean deleteLocalFiles) {
        Set<String> ids = new HashSet<>();
        for (Core.Item it : plan.targets) ids.add(it.id);
        // Stop playback first if the current item is going away.
        if (plan.includesCurrent) {
            playGen++;
            stopTtsSample();
            if (player != null) { try { player.release(); } catch (Exception ignored) {} player = null; }
            prepared = false;
            streaming = false;
            currentItem = null;
            cues = new ArrayList<>();
            currentCue = -1;
        }
        if (ids.contains(prefs.getString("last_item", "")))
            prefs.edit().remove("last_item").apply();
        List<Core.Item> removed = Core.removeItems(items, ids);
        String base = getFilesDir().getAbsolutePath();
        SharedPreferences.Editor ed = prefs.edit();
        for (Core.Item it : removed) {
            ed.remove("note_" + it.id);
            if (deleteLocalFiles) {
                // Only app-private copies are ever deleted, never user originals.
                if (Core.isAppPrivatePath(it.path, base)) new File(it.path).delete();
                new File(subsDir(), it.id + ".en.srt").delete();
                new File(subsDir(), it.id + ".zh.srt").delete();
                new File(subsDir(), it.id + ".ext").delete(); // v0.28 marker
                new File(subsDir(), it.id + ".nosub").delete(); // v0.32 marker
            }
            if (it.cloudFsId > 0) invalidateDlink(it.cloudFsId);
            evictCover(it); // v0.31: derived cover cache goes with the item
        }
        ed.apply();
        exitEditMode();
        saveItems();
        // Categories are kept even when emptied (shown as 共0篇, deletable by long-press).
        toast("已删除 " + removed.size() + " 篇条目"
            + (deleteLocalFiles && plan.localBytes > 0
                ? "，释放约 " + Core.fmtSize(plan.localBytes) : ""));
        buildListScreen();
    }

    // ---------- v0.32: clear downloads / clear subtitles (entries kept) ----------
    /** Real bytes of an item's app-private media copy (0 when none). */
    private long mediaBytesOf(Core.Item it) {
        if (Core.isAppPrivatePath(it.path, getFilesDir().getAbsolutePath())) {
            File f = new File(it.path);
            if (f.exists()) return f.length();
        }
        return 0;
    }
    /** Real bytes of an item's saved subtitle files. */
    private long subtitleBytesOf(Core.Item it) {
        long bytes = 0;
        for (String suffix : new String[]{".en.srt", ".zh.srt"}) {
            File f = new File(subsDir(), it.id + suffix);
            if (f.exists()) bytes += f.length();
        }
        return bytes;
    }
    /** True when the app holds a saved subtitle copy for this item. */
    private boolean hasSavedSubtitles(Core.Item it) {
        return it != null && !"sample".equals(it.id)
            && (new File(subsDir(), it.id + ".en.srt").exists()
                || new File(subsDir(), it.id + ".zh.srt").exists());
    }
    /**
     * v0.32: after 清除字幕内容, paired cloud subtitles and embedded
     * tracks must not silently refill on the next open — that would undo
     * the clear. The .nosub marker suppresses auto-fetch/auto-extract
     * until the user manually imports, extracts or regenerates
     * (saveCuesForItem with real cues removes the marker).
     */
    private boolean subtitlesCleared(Core.Item it) {
        return it != null && new File(subsDir(), it.id + ".nosub").exists();
    }
    private void markSubtitlesCleared(Core.Item it, boolean cleared) {
        if (it == null || "sample".equals(it.id)) return;
        try {
            File marker = new File(subsDir(), it.id + ".nosub");
            if (cleared) writeText(marker, "cleared");
            else marker.delete();
        } catch (Exception ignored) {}
    }
    /** True when clearing this download now could disturb playback/download. */
    private boolean downloadInUse(Core.Item it) {
        if (it.cloudFsId > 0 && (downloadingFsIds.contains(it.cloudFsId)
                || cacheQueued.contains(it.cloudFsId))) return true;
        // The player is reading this exact local file (playing or paused):
        // defer instead of pulling the file from under it.
        return currentItem == it && player != null && !streaming;
    }

    /** Confirm: delete only the downloaded copies, entries stay. */
    private void confirmClearDownloads(Set<String> ids) {
        Map<String, Long> bytes = new java.util.HashMap<>();
        for (Core.Item it : items) if (ids.contains(it.id)) bytes.put(it.id, mediaBytesOf(it));
        Core.ClearPlan plan = Core.planClearDownloads(items, ids, bytes,
            currentItem == null ? "" : currentItem.id);
        if (plan.count == 0) {
            toast("所选材料没有可清除的下载（只有已下载到手机的百度网盘条目可以只删下载、保留条目）");
            return;
        }
        int deferred = 0;
        for (Core.Item it : plan.targets) if (downloadInUse(it)) deferred++;
        StringBuilder msg = new StringBuilder();
        if (plan.count == 1)
            msg.append("只删除「").append(plan.targets.get(0).title).append("」已下载到手机的文件？\n");
        else msg.append("只删除选中的 ").append(plan.count).append(" 篇已下载到手机的文件？\n");
        msg.append("\n条目保留在材料库，恢复为云端直播，点开可直接流式播放；")
           .append("字幕和播放记录保留，百度网盘原文件不动。");
        if (plan.bytes > 0) msg.append("\n预计释放约 ").append(Core.fmtSize(plan.bytes)).append("。");
        if (plan.skippedCount > 0)
            msg.append("\n另有 ").append(plan.skippedCount)
               .append(" 篇未下载或不是网盘条目，不受影响。");
        if (deferred > 0)
            msg.append("\n其中 ").append(deferred)
               .append(" 篇正在播放或正在下载，本次先跳过，不中断播放；切换材料后再清除。");
        new AlertDialog.Builder(this)
            .setTitle(plan.count == 1 ? "只删除已下载内容" : "清除所选下载")
            .setMessage(msg.toString())
            .setPositiveButton("清除下载", (d, w) -> performClearDownloads(plan))
            .setNegativeButton("取消", null)
            .show();
    }

    private void performClearDownloads(Core.ClearPlan plan) {
        String base = getFilesDir().getAbsolutePath();
        int cleared = 0, deferred = 0;
        long freed = 0;
        for (Core.Item it : plan.targets) {
            if (downloadInUse(it)) { deferred++; continue; }
            // Only app-private copies are ever deleted, never user originals.
            if (!Core.isAppPrivatePath(it.path, base)) { deferred++; continue; }
            File f = new File(it.path);
            long len = f.exists() ? f.length() : 0;
            if (f.exists() && !f.delete()) { deferred++; continue; }
            freed += len;
            it.path = "";
            it.downloaded = false;
            cleared++;
        }
        if (cleared > 0) saveItems();
        StringBuilder msg = new StringBuilder();
        if (cleared > 0) {
            msg.append("已清除 ").append(cleared).append(" 篇下载，条目保留");
            if (freed > 0) msg.append("，释放约 ").append(Core.fmtSize(freed));
        } else msg.append("没有清除下载");
        if (deferred > 0) msg.append("；").append(deferred).append(" 篇正在使用已跳过");
        toast(msg.toString());
        if (!onPlayerScreen) buildListScreen();
    }

    /** Confirm: clear saved English+Chinese subtitles only, entry stays. */
    private void confirmClearSubtitles(Set<String> ids) {
        Map<String, Long> bytes = new java.util.HashMap<>();
        for (Core.Item it : items) if (ids.contains(it.id)) bytes.put(it.id, subtitleBytesOf(it));
        Core.ClearPlan plan = Core.planClearSubtitles(items, ids, subtitleIdsOnDisk(), bytes,
            currentItem == null ? "" : currentItem.id);
        if (plan.count == 0) { toast("所选材料还没有已保存的字幕，不用清除"); return; }
        StringBuilder msg = new StringBuilder();
        if (plan.count == 1)
            msg.append("清除「").append(plan.targets.get(0).title).append("」的字幕内容？\n");
        else msg.append("清除选中的 ").append(plan.count).append(" 篇字幕内容？\n");
        msg.append("\n只删除 App 内保存的英文字幕和中文译文（清屏），条目、下载文件和播放记录保留；")
           .append("导入/内嵌提取的字幕清的也是 App 内副本，原文件和视频内嵌轨不动。")
           .append("\n清除后不会自动补回，之后可重新生成、导入或手动提取内嵌字幕。");
        if (plan.includesCurrent)
            msg.append("\n正在播放的材料在其中，音频继续播放，只清字幕。");
        if (plan.skippedCount > 0)
            msg.append("\n另有 ").append(plan.skippedCount).append(" 篇没有字幕，不受影响。");
        msg.append("\n\n清除后不可恢复。");
        new AlertDialog.Builder(this)
            .setTitle(plan.count == 1 ? "清除字幕内容" : "清除所选字幕")
            .setMessage(msg.toString())
            .setPositiveButton("清除字幕", (d, w) -> performClearSubtitles(plan))
            .setNegativeButton("取消", null)
            .show();
    }

    private void performClearSubtitles(Core.ClearPlan plan) {
        int cleared = 0;
        boolean clearedCurrent = false;
        SharedPreferences.Editor ed = prefs.edit();
        for (Core.Item it : plan.targets) {
            // Drop cached sentence translations for these cues too, so a
            // later regeneration does not silently resurrect old text.
            try {
                File en = new File(subsDir(), it.id + ".en.srt");
                if (en.exists())
                    for (Core.Cue q : Core.parseSubtitles(readAll(new FileInputStream(en))))
                        ed.remove(Core.sentenceCacheKey(q.text));
            } catch (Exception ignored) {}
            boolean gone = true;
            for (String suffix : new String[]{".en.srt", ".zh.srt", ".ext"}) {
                File f = new File(subsDir(), it.id + suffix);
                if (f.exists() && !f.delete()) gone = false;
            }
            if (!gone) continue;
            markSubtitlesCleared(it, true);
            embeddedTried.remove(it.id);
            cleared++;
            if (currentItem == it) clearedCurrent = true;
        }
        ed.apply();
        if (clearedCurrent) {
            cues = new ArrayList<>();
            currentCue = -1;
            chapters = new ArrayList<>();
            chapterLoop = -1;
            if (statsView != null) statsView.setText(statsText());
            if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        }
        toast(cleared > 0
            ? "已清除 " + cleared + " 篇字幕内容，条目保留，可重新生成字幕"
            : "字幕清除失败，请重试");
        if (!onPlayerScreen) buildListScreen();
    }

    private void showMoveToCategory(Core.Item it) {
        List<String> labels = new ArrayList<>(categories);
        for (Core.Item x : items) if (!labels.contains(x.group)) labels.add(x.group);
        labels.add("＋ 新建分类…");
        new AlertDialog.Builder(this).setTitle("移动到分类")
            .setItems(labels.toArray(new String[0]), (d, which) -> {
                if (which == labels.size() - 1) {
                    promptNewCategory(name -> {
                        it.group = name; saveItems(); buildListScreen();
                        toast("已移到分类「" + name + "」");
                    });
                } else {
                    it.group = labels.get(which);
                    ensureCategory(it.group);
                    saveItems(); buildListScreen();
                    toast("已移到分类「" + it.group + "」");
                }
            }).show();
    }

    private void promptNewCategory(java.util.function.Consumer<String> after) {
        promptText("新建分类", "", name -> {
            String g = name.trim();
            if (g.isEmpty() || "全部".equals(g) || "收藏".equals(g)) { toast("分类名不能是「全部/收藏」或为空"); return; }
            ensureCategory(g);
            if (after != null) after.accept(g);
            else openCategory(g);
        });
    }

    private void showCategoryMenu(String cat) {
        new AlertDialog.Builder(this).setTitle("分类「" + cat + "」")
            .setItems(new String[]{"重命名分类", "删除分类（材料移到默认分类）", "新建分类"}, (d, which) -> {
                if (which == 0) {
                    promptText("重命名分类", cat, name -> {
                        String g = name.trim();
                        if (g.isEmpty() || "全部".equals(g) || "收藏".equals(g)) { toast("分类名不能是「全部/收藏」或为空"); return; }
                        Core.renameCategory(items, cat, g);
                        categories.remove(cat);
                        ensureCategory(g);
                        if (groupFilter.equals(cat)) groupFilter = g;
                        saveItems(); buildListScreen();
                    });
                } else if (which == 1) {
                    if (Core.DEFAULT_GROUP.equals(cat)) { toast("默认分类不能删除"); return; }
                    new AlertDialog.Builder(this).setTitle("删除分类「" + cat + "」？")
                        .setMessage("分类里的材料不会删除，会移到「" + Core.DEFAULT_GROUP + "」。")
                        .setPositiveButton("删除", (d2, w2) -> {
                            int moved = Core.deleteCategory(items, cat);
                            categories.remove(cat);
                            ensureCategory(Core.DEFAULT_GROUP);
                            if (groupFilter.equals(cat)) groupFilter = "全部";
                            saveItems(); saveCategories(); buildListScreen();
                            toast("分类已删除，" + moved + " 条材料移到默认分类");
                        })
                        .setNegativeButton("取消", null).show();
                } else promptNewCategory(null);
            }).show();
    }

    private class ItemAdapter extends BaseAdapter {
        private List<Core.Item> data;
        ItemAdapter(List<Core.Item> d) { data = d; }
        /** Swap in freshly filtered results without rebuilding the screen. */
        void setData(List<Core.Item> d) { data = d; notifyDataSetChanged(); }
        public int getCount() { return data.size(); }
        public Object getItem(int p) { return data.get(p); }
        public long getItemId(int p) { return p; }
        public View getView(int p, View convert, ViewGroup parent) {
            Core.Item it = data.get(p);
            FrameLayout wrap = new FrameLayout(MainActivity.this);
            wrap.setPadding(dp(16), dp(5), dp(16), dp(5));
            LinearLayout r = row();
            boolean selected = editMode && selectedIds.contains(it.id);
            boolean highlighted = it.id.equals(highlightItemId);
            r.setBackground(selected
                ? roundedStroke(BLUE_SOFT, 16, BLUE)
                : highlighted ? roundedStroke(HL, 16, ORANGE)
                : rounded(Color.WHITE, 16));
            r.setPadding(dp(12), dp(12), dp(12), dp(12));
            if (editMode) {
                TextView box = tv("sample".equals(it.id) ? "—" : selected ? "☑" : "☐",
                    24, selected ? BLUE : GRAY);
                box.setGravity(Gravity.CENTER);
                box.setPadding(0, 0, dp(10), 0);
                r.addView(box);
            }
            r.addView(itemCoverView(it, 64, 64, 17));
            LinearLayout mid = new LinearLayout(MainActivity.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(dp(12), 0, dp(8), 0);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView t = tv((it.favorite ? "★ " : "") + it.title, 16, INK);
            t.setMaxLines(2);
            mid.addView(t);
            TextView zhLine = titleZhLine(it.titleZh, 13);
            if (zhLine != null) mid.addView(zhLine);
            mid.addView(tv(itemSubText(it), 12, GRAY));
            LinearLayout tags = row();
            tags.setPadding(0, dp(5), 0, 0);
            TextView tag = tv(it.group, 11, BLUE);
            tag.setBackground(rounded(BLUE_SOFT, 10));
            tag.setPadding(dp(8), dp(2), dp(8), dp(2));
            tags.addView(tag);
            TextView state = tv(it.downloaded ? "已下载" : "云端直播", 11, GRAY);
            state.setBackground(rounded(BG, 10));
            state.setPadding(dp(8), dp(2), dp(8), dp(2));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.setMargins(dp(6), 0, 0, 0);
            state.setLayoutParams(slp);
            tags.addView(state);
            if (!it.subEnPath.isEmpty() || !it.subZhPath.isEmpty()) {
                TextView sub = tv("有字幕", 11, GRAY);
                sub.setBackground(rounded(BG, 10));
                sub.setPadding(dp(8), dp(2), dp(8), dp(2));
                LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ulp.setMargins(dp(6), 0, 0, 0);
                sub.setLayoutParams(ulp);
                tags.addView(sub);
            }
            mid.addView(tags);
            r.addView(mid);
            TextView status = tv(it.downloaded ? "▶" : "☁", 18, BLUE);
            status.setGravity(Gravity.CENTER);
            r.addView(status);
            if (!editMode && !"sample".equals(it.id)) {
                TextView more = tv("⋮", 20, GRAY);
                more.setGravity(Gravity.CENTER);
                more.setPadding(dp(12), dp(6), dp(2), dp(6));
                more.setOnClickListener(v -> showItemMenu(it));
                pressable(more);
                r.addView(more);
            }
            wrap.addView(r);
            // Bind click/long-click on the card itself. pressable() marks the
            // inner card clickable for the ripple; without its own listener it
            // would swallow the touch and ListView.onItemClick would never fire
            // (v0.7 bug: tapping a playlist card did nothing).
            final Core.Item item = it;
            View.OnClickListener open = v -> onPlaylistTap(item, data);
            View.OnLongClickListener menu = v -> {
                if (editMode) onPlaylistTap(item, data); else showItemMenu(item);
                return true;
            };
            r.setOnClickListener(open);
            r.setOnLongClickListener(menu);
            wrap.setOnClickListener(open);
            wrap.setOnLongClickListener(menu);
            pressable(r);
            return wrap;
        }
    }

    /** Leave the player: preview playback returns to the podcast list. */
    private void leavePlayer() {
        saveProgress();
        if (previewReturnToPodcast && Core.isPreviewItem(currentItem)) {
            previewReturnToPodcast = false;
            showPodcasts();
        } else buildMainScreen(navTab);
    }

    // ---------- screen 2: player / study ----------
    private void buildPlayerScreen() {
        onPlayerScreen = true;
        vocabScreen = 0; podScreen = false;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout top = row();
        top.setBackgroundColor(Color.WHITE);
        top.setPadding(dp(6), dp(4), dp(6), dp(4));
        Button back = toolBtn("‹", v -> leavePlayer());
        back.setTextSize(24);
        back.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        top.addView(back);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(spacer);
        top.addView(toolBtn("A字号", v -> {
            cueTextSize = cueTextSize >= 22 ? 16 : cueTextSize + 2;
            if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        }));
        top.addView(toolBtn("AI字幕", v -> runAiTranscription()));
        top.addView(toolBtn("AI译文", v -> runAiTranslate()));
        top.addView(toolBtn("＋字幕", v -> showSubtitleImportMenu()));
        top.addView(toolBtn("⋮", v -> showPlayerMenu()));
        root.addView(top);

        // v0.40: video sits directly under the top bar; title/stats/hint
        // compress so the cue list gets the space. Audio layout unchanged.
        final boolean isVideo = isVideoItem(currentItem);
        LinearLayout tabRow = row();
        tabRow.setBackgroundColor(Color.WHITE);
        tabRow.setPadding(dp(14), 0, dp(14), 0);
        tabText = toolBtn("原文", v -> { notesTab = false; buildPlayerScreen(); });
        tabNotes = toolBtn("笔记", v -> { notesTab = true; buildPlayerScreen(); });
        for (Button b : new Button[]{tabText, tabNotes}) {
            b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            b.setPadding(dp(6), dp(6), dp(16), dp(6));
        }
        tabText.setTextColor(notesTab ? GRAY : BLUE);
        tabNotes.setTextColor(notesTab ? BLUE : GRAY);
        tabRow.addView(tabText); tabRow.addView(tabNotes);
        View sp2 = new View(this);
        sp2.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        tabRow.addView(sp2);
        groupLabel = tv(currentItem == null ? "" : currentItem.group + "  ›", 13, GRAY);
        groupLabel.setOnClickListener(v -> {
            saveProgress();
            if (Core.isPreviewItem(currentItem)) { leavePlayer(); return; }
            if (currentItem != null) openCategory(currentItem.group);
        });
        tabRow.addView(groupLabel);
        if (!isVideo) root.addView(tabRow); // video: added after videoBox

        // v0.31: embedded cover beside the title (letter block fallback)
        LinearLayout titleRow = row();
        titleRow.setPadding(dp(16), isVideo ? dp(4) : dp(10), dp(16), isVideo ? dp(2) : dp(6));
        if (currentItem != null && !isVideo) titleRow.addView(itemCoverView(currentItem, 56, 56, 16));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(currentItem == null || isVideo ? 0 : dp(12), 0, 0, 0);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        titleView = tv(currentItem == null ? "精听跟读" : currentItem.title, isVideo ? 15 : 20, INK);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setMaxLines(isVideo ? 1 : 2);
        if (isVideo) titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setOnLongClickListener(v -> { showTitleZhMenu(); return true; });
        titleCol.addView(titleView);
        titleZhView = tv("", 13, GRAY);
        titleZhView.setMaxLines(isVideo ? 1 : 2);
        if (isVideo) titleZhView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleZhView.setPadding(0, dp(2), 0, 0);
        titleZhView.setOnClickListener(v -> showTitleZhMenu());
        refreshTitleZhView();
        titleCol.addView(titleZhView);
        statsView = tv(statsText(), 12, GRAY);
        statsView.setPadding(0, dp(4), 0, 0);
        if (isVideo) statsView.setVisibility(View.GONE); // v0.40 merged away
        titleCol.addView(statsView);
        titleRow.addView(titleCol);
        if (!isVideo) root.addView(titleRow); // video: added after videoBox

        // v0.23 video area: SurfaceView in a black container with a
        // fullscreen toggle. The holder callback attaches the surface to
        // the player and releases any deferred prepare; destroying the
        // surface detaches it so the player never renders into a dead
        // surface (black picture with sound).
        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(Color.BLACK);
        videoBox.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, isVideo ? Math.min(dp(180),
                Core.videoMaxHeight(getResources().getDisplayMetrics().heightPixels)) : 0));
        videoBox.setVisibility(isVideo ? View.VISIBLE : View.GONE);
        surface = new SurfaceView(this);
        surface.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final SurfaceView sv = surface;
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder h) {
                if (surface != sv) return; // stale view from a rebuilt screen
                surfaceReady = true;
                attachSurfaceToPlayer();
                Runnable pending = pendingPrepare;
                pendingPrepare = null;
                if (pending != null) pending.run();
            }
            public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) {
                if (surface == sv) attachSurfaceToPlayer();
            }
            public void surfaceDestroyed(SurfaceHolder h) {
                if (surface != sv) return;
                surfaceReady = false;
                if (player != null) {
                    try { player.setSurface(null); } catch (Exception ignored) {}
                }
            }
        });
        videoBox.addView(surface);
        // v0.24: small translucent icon-only button that auto-hides 3s
        // after appearing while playing (it used to permanently cover the
        // bottom-right of the picture). Tapping the video brings it back.
        fullscreenBtn = btn(videoFullscreen ? "⛶" : "⛶",
            v -> toggleVideoFullscreen());
        fullscreenBtn.setTextColor(Color.WHITE);
        fullscreenBtn.setTextSize(15);
        fullscreenBtn.setPadding(0, 0, 0, 0);
        fullscreenBtn.setMinWidth(0);
        fullscreenBtn.setMinimumWidth(0);
        fullscreenBtn.setMinHeight(0);
        fullscreenBtn.setMinimumHeight(0);
        fullscreenBtn.setBackground(rounded(Color.argb(90, 0, 0, 0), 18));
        fullscreenBtn.setContentDescription(videoFullscreen ? "退出全屏" : "全屏");
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
            dp(36), dp(36), Gravity.BOTTOM | Gravity.END);
        flp.setMargins(0, 0, dp(8), dp(8));
        fullscreenBtn.setLayoutParams(flp);
        fullscreenBtn.setVisibility(isVideo ? View.VISIBLE : View.GONE);
        videoBox.addView(fullscreenBtn);
        View.OnClickListener revealBtn = v -> showFullscreenBtnTemporarily();
        surface.setOnClickListener(revealBtn);
        videoBox.setOnClickListener(revealBtn);
        if (isVideo) showFullscreenBtnTemporarily();
        root.addView(videoBox);
        if (isVideo) { root.addView(tabRow); root.addView(titleRow); }
        if (isVideo && videoW > 0) adjustVideoBoxHeight();
        if (videoFullscreen && isVideo) applyVideoFullscreenLayout();

        wordBar = tv(gestureHintText(), 13, GRAY);
        wordBar.setSingleLine(true);
        wordBar.setEllipsize(android.text.TextUtils.TruncateAt.END);
        wordBar.setMinHeight(dp(30));
        wordBar.setGravity(Gravity.CENTER_VERTICAL);
        wordBar.setPadding(dp(16), dp(6), dp(16), dp(6));
        wordBar.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (isVideo) wordBar.setVisibility(View.GONE); // v0.40 hint row hidden for video
        root.addView(wordBar);

        // notes tab content
        notesBox = new LinearLayout(this);
        notesBox.setOrientation(LinearLayout.VERTICAL);
        notesBox.setPadding(dp(16), dp(6), dp(16), dp(6));
        notesBox.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        notesEdit = new EditText(this);
        notesEdit.setHint("记下生词、连读、没听清的句子…");
        notesEdit.setGravity(Gravity.TOP);
        notesEdit.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        if (currentItem != null) notesEdit.setText(prefs.getString("note_" + currentItem.id, ""));
        notesBox.addView(notesEdit);
        Button saveNote = btn("保存笔记", v -> {
            if (currentItem != null) {
                prefs.edit().putString("note_" + currentItem.id, notesEdit.getText().toString()).apply();
                toast("笔记已保存");
            }
        });
        fullWidth(saveNote);
        notesBox.addView(saveNote);
        notesBox.setVisibility(notesTab ? View.VISIBLE : View.GONE);
        root.addView(notesBox);

        cueList = new ListView(this);
        cueList.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        cueList.setDivider(null);
        cueList.setPadding(0, dp(4), 0, dp(4));
        cueList.setClipToPadding(false);
        cueAdapter = new CueAdapter();
        cueList.setAdapter(cueAdapter);
        cueList.setVisibility(notesTab ? View.GONE : View.VISIBLE);
        root.addView(cueList);

        // bottom toolbar: speed / mode / reading / shadow / training
        LinearLayout bar = row();
        bar.setBackgroundColor(Color.WHITE);
        bar.setPadding(dp(6), dp(6), dp(6), 0);
        speedBtn = toolBtn(speed + "x\n倍速", v -> cycleSpeed());
        modeBtn = toolBtn(modeLabel() + "\n播放模式", v -> cyclePlayMode());
        readingBtn = toolBtn("▤\n" + readingLabel(), v -> cycleReadingMode());
        bar.addView(speedBtn); bar.addView(modeBtn); bar.addView(readingBtn);
        bar.addView(toolBtn("🎤\n跟读原文", v -> showShadowDialog()));
        bar.addView(toolBtn("W\n单词训练", v -> showWordTraining()));
        root.addView(bar);

        seek = new SeekBar(this);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {}
            public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                if (player != null && prepared) {
                    File mp3 = localMp3File();
                    if (mp3 != null && mp3Index != null
                            && mp3Key(mp3).equals(mp3IndexKey))
                        restartAtByteOffset(mp3, s.getProgress());
                    else seekToMsExact(s.getProgress(), -1);
                }
            }
        });
        if (player != null && prepared) {
            seek.setMax((int) Math.max(1, playerDurMs()));
            seek.setProgress((int) playerPosMs());
        } else if (currentItem != null) {
            seek.setMax((int) Math.max(1, currentItem.durationMs));
            seek.setProgress((int) currentItem.lastPosMs);
        }
        root.addView(seek);

        LinearLayout timeRow = row();
        timeRow.setPadding(dp(16), 0, dp(16), 0);
        chapterBtn = tv("章节拆分 ›", 13, BLUE);
        chapterBtn.setOnClickListener(v -> showChapters());
        timeRow.addView(chapterBtn);
        View sp3 = new View(this);
        sp3.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        timeRow.addView(sp3);
        timeView = tv(timeText(), 13, GRAY);
        timeRow.addView(timeView);
        root.addView(timeRow);

        LinearLayout controls = row();
        controls.setBackgroundColor(Color.WHITE);
        controls.setPadding(dp(10), dp(2), dp(10), dp(10));
        controls.addView(toolBtn("☰", v -> { saveProgress(); buildMainScreen(navTab); }));
        controls.addView(toolBtn("⏮", v -> stepTrack(-1)));
        playBtn = toolBtn(isPlayingNow() ? "⏸" : "▶", v -> togglePlay());
        playBtn.setTextSize(30);
        controls.addView(playBtn);
        controls.addView(toolBtn("⏭", v -> stepTrack(1)));
        shuffleBtn = toolBtn("⇄", v -> {
            playMode = playMode == Core.MODE_SHUFFLE ? Core.MODE_SEQUENCE : Core.MODE_SHUFFLE;
            refreshModeLabels();
            toast(playMode == Core.MODE_SHUFFLE ? "随机播放" : "顺序播放");
        });
        controls.addView(shuffleBtn);
        root.addView(controls);
        refreshModeLabels();
        setContentView(root);
        if (currentCue >= 0 && cueList != null) cueList.setSelection(currentCue);
        if (!prefs.getBoolean("gesture_hint_shown", false)) {
            prefs.edit().putBoolean("gesture_hint_shown", true).apply();
            toast("单击句子播放 · 长按单词看翻译");
        }
    }

    private String gestureHintText() {
        return prefs.getInt("word_tap_mode", Core.WORD_TAP_LONG_PRESS) == Core.WORD_TAP_CLICK
            ? "单击单词看翻译，单击句子空白处播放该句"
            : "单击句子播放 · 长按单词看翻译 · 长按中文行看整句";
    }
    private String statsText() {
        if (cues.isEmpty()) return "暂无字幕：点上方「＋字幕」导入，或用「AI字幕」生成";
        return "共" + Core.totalWords(cues) + "词 · " + Core.wordsPerMinute(cues)
            + "词/分钟 · 词汇量约" + Core.uniqueWords(cues) + " ›";
    }
    private String timeText() {
        long pos = player != null && prepared ? playerPosMs()
            : currentItem == null ? 0 : currentItem.lastPosMs;
        long dur = player != null && prepared ? playerDurMs()
            : currentItem == null ? 0 : currentItem.durationMs;
        return Core.fmtClock(pos) + " / " + Core.fmtClock(dur);
    }
    private String modeLabel() {
        return playMode == Core.MODE_LOOP_ONE ? "单曲循环"
            : playMode == Core.MODE_SHUFFLE ? "随机播放" : "顺序播放";
    }
    private String readingLabel() {
        return new String[]{"双语对照", "只看英文", "只看中文", "盲听模式"}[readingMode];
    }
    private void refreshModeLabels() {
        if (modeBtn != null) modeBtn.setText(modeLabel() + "\n播放模式");
        if (readingBtn != null) readingBtn.setText("▤\n" + readingLabel());
        if (shuffleBtn != null) shuffleBtn.setTextColor(playMode == Core.MODE_SHUFFLE ? BLUE : INK);
        if (speedBtn != null) speedBtn.setText(speed + "x\n倍速");
    }
    private void cyclePlayMode() {
        playMode = (playMode + 1) % 3;
        refreshModeLabels();
        toast(modeLabel());
    }
    private void cycleReadingMode() {
        readingMode = (readingMode + 1) % 4;
        refreshModeLabels();
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        toast(readingLabel());
    }

    private class CueAdapter extends BaseAdapter {
        public int getCount() { return cues.size(); }
        public Object getItem(int p) { return cues.get(p); }
        public long getItemId(int p) { return p; }
        public View getView(int p, View convert, ViewGroup parent) {
            Core.Cue q = cues.get(p);
            FrameLayout wrap = new FrameLayout(MainActivity.this);
            wrap.setPadding(dp(16), dp(4), dp(16), dp(4));
            LinearLayout box = new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(14), dp(10), dp(14), dp(10));
            box.setBackground(rounded(p == currentCue ? HL : Color.WHITE, 14));
            box.setOnClickListener(v -> jumpCue(p));
            wrap.setOnClickListener(v -> jumpCue(p)); // v0.24: whole card tappable
            pressable(box);

            if (readingMode == 3) {
                TextView blind = tv("······（盲听中，单击播放该句）", cueTextSize, GRAY);
                blind.setOnClickListener(v -> jumpCue(p));
                box.addView(blind);
                wrap.addView(box);
                return wrap;
            }
            if (readingMode != 2) {
                TextView en = new TextView(MainActivity.this);
                en.setTextSize(cueTextSize);
                en.setTextColor(INK);
                en.setLineSpacing(0, 1.15f);
                en.setText(readingMode == 1
                    ? withCueActions(wordSpans(q)) : wordSpans(q));
                en.setHighlightColor(Color.TRANSPARENT);
                en.setOnTouchListener(new CueTouchListener(en, q, p,
                    readingMode == 1));
                box.addView(en);
            }
            if (readingMode != 1) {
                boolean noZh = q.translation.isEmpty();
                String zh = noZh ? "（暂无译文，点此生成译文）" : q.translation;
                TextView zhView = tv(zh, cueTextSize - 2, noZh ? BLUE : GRAY);
                // v0.37: 解析/✎ inline right after the translation,
                // no extra row; card height stays compact
                if (!noZh) zhView.setText(withCueActions(zh));
                zhView.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                zhView.setOnTouchListener(new ZhTouchListener(zhView, q, p, noZh));
                box.addView(zhView);
            }
            wrap.addView(box);
            return wrap;
        }
    }

    /**
     * v0.37 Chinese-line gestures with inline 解析/✎: tap = play cue,
     * long-press = sentence card, tap on 解析/✎ suffix = that action.
     */
    private class ZhTouchListener implements View.OnTouchListener {
        private final TextView view;
        private final Core.Cue cue;
        private final int pos;
        private final boolean noZh;
        private float downX, downY;
        private boolean longFired = false;
        private Runnable longRun;
        ZhTouchListener(TextView view, Core.Cue cue, int pos, boolean noZh) {
            this.view = view; this.cue = cue; this.pos = pos; this.noZh = noZh;
        }
        @Override public boolean onTouch(View v, MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX(); downY = ev.getY(); longFired = false;
                    final float x = downX, y = downY;
                    longRun = () -> {
                        if (!noZh && cueActionAtPoint(view, x, y) != 0) return;
                        longFired = true;
                        if (noZh) runAiTranslate(); else tapSentence(cue, pos);
                    };
                    ui.postDelayed(longRun, 450);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(ev.getX() - downX) > dp(12)
                        || Math.abs(ev.getY() - downY) > dp(12)) cancelLong();
                    return true;
                case MotionEvent.ACTION_UP:
                    cancelLong();
                    if (!longFired
                        && Math.abs(ev.getX() - downX) <= dp(12)
                        && Math.abs(ev.getY() - downY) <= dp(12)) {
                        if (noZh) { runAiTranslate(); return true; }
                        int act = cueActionAtPoint(view, ev.getX(), ev.getY());
                        if (act == 1) analyzeCue(cue);
                        else if (act == 2) showCueFixMenu(cue, pos);
                        else jumpCue(pos);
                    }
                    return true;
                default:
                    cancelLong();
                    return true;
            }
        }
        private void cancelLong() {
            if (longRun != null) { ui.removeCallbacks(longRun); longRun = null; }
        }
    }

    /**
     * Subtitle English-line gestures (v0.7, fixes mis-tapping word translation
     * when the user just wants to play a sentence):
     *  - long-press mode (default): single tap anywhere on the sentence plays
     *    it; long-press on a word opens its translation card.
     *  - legacy click mode: single tap on a word translates, elsewhere plays.
     * Scrolling still works: the ListView intercepts moves and we get CANCEL.
     */
    private class CueTouchListener implements View.OnTouchListener {
        private final TextView view;
        private final Core.Cue cue;
        private final int pos;
        private final boolean hasActions;
        private float downX, downY;
        private boolean longFired = false;
        private Runnable longRun;
        CueTouchListener(TextView view, Core.Cue cue, int pos, boolean hasActions) {
            this.view = view; this.cue = cue; this.pos = pos;
            this.hasActions = hasActions;
        }
        @Override public boolean onTouch(View v, MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX(); downY = ev.getY(); longFired = false;
                    final float x = downX, y = downY;
                    longRun = () -> {
                        if (hasActions && cueActionAtPoint(view, x, y) != 0) return;
                        String w = wordAt(view, x, y);
                        if (w != null) { longFired = true; tapWord(w, cue); }
                    };
                    ui.postDelayed(longRun, 450);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(ev.getX() - downX) > dp(12)
                        || Math.abs(ev.getY() - downY) > dp(12)) cancelLong();
                    return true;
                case MotionEvent.ACTION_UP:
                    cancelLong();
                    if (!longFired
                        && Math.abs(ev.getX() - downX) <= dp(12)
                        && Math.abs(ev.getY() - downY) <= dp(12)) {
                        if (hasActions) {
                            int act = cueActionAtPoint(view, ev.getX(), ev.getY());
                            if (act == 1) { analyzeCue(cue); return true; }
                            if (act == 2) { showCueFixMenu(cue, pos); return true; }
                        }
                        int mode = prefs.getInt("word_tap_mode", Core.WORD_TAP_LONG_PRESS);
                        String action = Core.cueGestureAction(true, mode, Core.GESTURE_TAP);
                        String w = "word".equals(action) ? wordAt(view, ev.getX(), ev.getY()) : null;
                        if (w != null) tapWord(w, cue);
                        else jumpCue(pos);
                    }
                    return true;
                default:
                    cancelLong();
                    return true;
            }
        }
        private void cancelLong() {
            if (longRun != null) { ui.removeCallbacks(longRun); longRun = null; }
        }
    }

    /** English word under a touch point in a subtitle TextView, or null. */
    private String wordAt(TextView view, float x, float y) {
        android.text.Layout layout = view.getLayout();
        if (layout == null) return null;
        int line = layout.getLineForVertical((int) (y - view.getPaddingTop()));
        int offset = layout.getOffsetForHorizontal(line, x - view.getPaddingLeft());
        String text = view.getText().toString();
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("[A-Za-z][A-Za-z']*").matcher(text);
        while (m.find()) {
            if (offset >= m.start() && offset < m.end()) {
                // v0.38: offset clamps blank taps past the line end to
                // the last word; require the point on the word glyphs
                return Core.pointInRects(x, y,
                    glyphRects(view, m.start(), m.end()), dp(6))
                    ? m.group() : null;
            }
        }
        return null;
    }

    /** English sentence; saved vocab words get an underline (no click spans:
     *  gestures are handled by CueTouchListener so taps can play the cue). */
    private CharSequence wordSpans(Core.Cue cue) {
        String text = cue.text;
        SpannableString ss = new SpannableString(text);
        Set<String> vocab = prefs.getStringSet("vocab", new HashSet<>());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z']*").matcher(text);
        while (m.find()) {
            if (vocab.contains(m.group().toLowerCase(Locale.US))) {
                ss.setSpan(new UnderlineSpan(), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ss;
    }

    /**
     * Tap a subtitle word: structured card (v0.22) with phonetics, part of
     * speech, core meaning highlighted, context meaning, collocations and
     * an example — parsed from the fielded model reply, Markdown fallback.
     * Playback pauses while the card is open and resumes on close.
     */
    private void tapWord(String word, Core.Cue cue) {
        if (wordBar != null) wordBar.setText("单词：" + word);
        boolean wasPlaying = pauseForCard();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(4));
        // header: word big + speak button
        LinearLayout head = row();
        TextView wordTitle = tv(word, 27, INK);
        wordTitle.setTypeface(Typeface.DEFAULT_BOLD);
        wordTitle.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(wordTitle);
        Button speakBtn = btn("🔊 朗读", null);
        speakBtn.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        speakBtn.setBackground(rounded(BLUE_SOFT, 18));
        speakBtn.setTextColor(BLUE);
        speakBtn.setOnClickListener(v -> speakEnglish(word, speakBtn));
        head.addView(speakBtn);
        box.addView(head);
        // the sentence the word came from, as a soft quote block
        TextView sentenceView = tv(cue.text, 14, GRAY);
        sentenceView.setBackground(rounded(BG, 10));
        sentenceView.setPadding(dp(12), dp(9), dp(12), dp(9));
        sentenceView.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(10), 0, dp(4));
        sentenceView.setLayoutParams(slp);
        box.addView(sentenceView);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(6));
        box.addView(body);
        LinearLayout btns = row();
        btns.addView(btn("☆ 收藏生词", v -> addVocab(word, cue)));
        btns.addView(btn("整句翻译", v -> tapSentence(cue, cues.indexOf(cue))));
        box.addView(btns);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this).setView(scroll)
            .setPositiveButton("关闭", null).create();
        dlg.setOnDismissListener(d -> {
            if (tts != null) tts.stop();
            abandonTtsAudioFocus();
            resumeAfterCard(wasPlaying);
        });
        dlg.show();
        // v0.23: no auto-pronounce by default; user taps 朗读 when wanted
        // (settings toggle can re-enable).
        if (prefs.getBoolean("auto_pronounce_word", Core.AUTO_PRONOUNCE_DEFAULT))
            speakEnglish(word, speakBtn);
        String cacheKey = Core.translationCacheKey(word, cue.text);
        String cached = prefs.getString(cacheKey, "");
        if (!cached.isEmpty()) { renderWordCard(body, cached); return; }
        if (prefs.getString("ai_key", "").isEmpty()) {
            setMarkdownBody(body, "还没有配置 AI 接口，无法自动翻译。\n\n去「设置」填 OpenAI 兼容接口的 Base URL、API Key 和对话模型后，点词就能直接看语境释义。朗读和收藏现在就能用。", 15);
            LinearLayout r = row();
            r.addView(btn("去设置", v -> { dlg.dismiss(); showSettings(); }));
            box.addView(r);
            return;
        }
        setMarkdownBody(body, "正在翻译…", 15);
        io.execute(() -> {
            try {
                String resp = httpPostJson(aiBase() + "/chat/completions",
                    prefs.getString("ai_key", ""),
                    Core.chatRequestJson(prefs.getString("ai_chat_model", "gpt-4o-mini"),
                        Core.wordTranslateSystem(), Core.wordTranslateUser(word, cue.text)));
                String content = Core.parseChatContent(resp);
                if (content.isEmpty()) throw new Exception("接口没有返回内容");
                prefs.edit().putString(cacheKey, content).apply();
                ui.post(() -> { if (dlg.isShowing()) renderWordCard(body, content); });
            } catch (Exception e) {
                ui.post(() -> { if (dlg.isShowing()) setMarkdownBody(body,
                    "翻译失败：" + e.getMessage() + "\n\n检查设置里的接口地址、Key 和模型后重试。", 15); });
            }
        });
    }

    /** Small section label inside the word card. */
    private TextView wordSectionLabel(String t) {
        TextView v = tv(t, 12, BLUE);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(12), 0, dp(4));
        v.setLayoutParams(lp);
        return v;
    }
    private View wordDivider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.setMargins(0, dp(12), 0, 0);
        v.setLayoutParams(lp);
        return v;
    }
    /**
     * v0.22 structured word-card rendering: phonetic/POS chips, core
     * meaning highlighted in a soft block, context meaning, collocation
     * list, example EN/ZH. Unparseable replies degrade to Markdown.
     */
    private void renderWordCard(LinearLayout body, String content) {
        Core.WordCard w = Core.parseWordCard(content);
        if (!w.structured()) { setMarkdownBody(body, content, 16); return; }
        body.removeAllViews();
        // phonetics + part of speech chips
        if (!w.phoneticUk.isEmpty() || !w.phoneticUs.isEmpty() || !w.pos.isEmpty()) {
            LinearLayout chips = row();
            chips.setPadding(0, dp(4), 0, 0);
            if (!w.phoneticUk.isEmpty()) chips.addView(wordChip("英 " + w.phoneticUk));
            if (!w.phoneticUs.isEmpty() && !w.phoneticUs.equals(w.phoneticUk))
                chips.addView(wordChip("美 " + w.phoneticUs));
            if (!w.pos.isEmpty()) {
                TextView pos = wordChip(w.pos);
                pos.setBackground(rounded(BLUE, 14));
                pos.setTextColor(Color.WHITE);
                pos.setTypeface(Typeface.DEFAULT_BOLD);
                chips.addView(pos);
            }
            body.addView(chips);
        }
        // core meaning: the highlight of the card
        LinearLayout meaningBox = new LinearLayout(this);
        meaningBox.setOrientation(LinearLayout.VERTICAL);
        meaningBox.setBackground(rounded(BLUE_SOFT, 12));
        meaningBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, dp(10), 0, 0);
        meaningBox.setLayoutParams(mlp);
        meaningBox.addView(tv("释义", 12, BLUE));
        TextView meaning = tv(w.meaning, 19, INK);
        meaning.setTypeface(Typeface.DEFAULT_BOLD);
        meaning.setLineSpacing(0, 1.25f);
        meaning.setTextIsSelectable(true);
        meaningBox.addView(meaning);
        body.addView(meaningBox);
        if (!w.contextMeaning.isEmpty()) {
            body.addView(wordSectionLabel("本句中"));
            TextView ctx = tv(w.contextMeaning, 15.5f, INK);
            ctx.setLineSpacing(0, 1.3f);
            ctx.setTextIsSelectable(true);
            body.addView(ctx);
        }
        if (!w.collocations.isEmpty()) {
            body.addView(wordDivider());
            body.addView(wordSectionLabel("常见搭配"));
            for (String c : w.collocations) {
                LinearLayout r = row();
                r.setGravity(Gravity.TOP);
                TextView dot = tv("•", 15, BLUE);
                dot.setTypeface(Typeface.DEFAULT_BOLD);
                dot.setGravity(Gravity.CENTER_HORIZONTAL);
                dot.setLayoutParams(new LinearLayout.LayoutParams(
                    dp(18), ViewGroup.LayoutParams.WRAP_CONTENT));
                r.addView(dot);
                TextView t = tv(c, 15, INK);
                t.setLineSpacing(0, 1.3f);
                t.setTextIsSelectable(true);
                t.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                r.addView(t);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, dp(2), 0, dp(2));
                r.setLayoutParams(rlp);
                body.addView(r);
            }
        }
        if (!w.exampleEn.isEmpty()) {
            body.addView(wordDivider());
            body.addView(wordSectionLabel("例句"));
            TextView en = tv(w.exampleEn, 15.5f, INK);
            en.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.ITALIC));
            en.setLineSpacing(0, 1.3f);
            en.setTextIsSelectable(true);
            body.addView(en);
            if (!w.exampleZh.isEmpty()) {
                TextView zh = tv(w.exampleZh, 14.5f, GRAY);
                zh.setLineSpacing(0, 1.3f);
                zh.setTextIsSelectable(true);
                body.addView(zh);
            }
        }
    }
    private TextView wordChip(String t) {
        TextView v = tv(t, 13.5f, INK);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12), dp(5), dp(12), dp(5));
        v.setBackground(rounded(BG, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        v.setLayoutParams(lp);
        return v;
    }

    /**
     * Tap the Chinese line (or 整句翻译): show EN/ZH对照; if no translation
     * yet, fetch one from the user's chat API and cache it on the cue.
     */
    private void tapSentence(Core.Cue cue, int cueIdx) {
        boolean wasPlaying = pauseForCard();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(4));
        box.addView(tv(cue.text, 16, INK));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(6), 0, dp(6));
        box.addView(body);
        LinearLayout btns = row();
        Button speakSentenceBtn = btn("🔊 朗读整句", null);
        speakSentenceBtn.setOnClickListener(v -> speakEnglish(cue.text, speakSentenceBtn));
        btns.addView(speakSentenceBtn);
        if (cueIdx >= 0) btns.addView(btn("▶ 跳到这句", v -> jumpCue(cueIdx)));
        box.addView(btns);
        LinearLayout btns2 = row();
        final AlertDialog[] dlgRef = new AlertDialog[1];
        btns2.addView(btn("↻ 重新翻译本句", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            retranslateCue(cue, cueIdx);
        }));
        box.addView(btns2);
        // v0.34: single-cue fix actions, same menu as the cue card button
        LinearLayout btns3 = row();
        btns3.addView(btn("🎙 重新识别本句", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            reRecognizeCue(cue, cueIdx);
        }));
        btns3.addView(btn("✎ 手动修正", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            editCueDialog(cue, cueIdx);
        }));
        box.addView(btns3);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("整句翻译").setView(box)
            .setPositiveButton("关闭", null).create();
        dlgRef[0] = dlg;
        dlg.setOnDismissListener(d -> resumeAfterCard(wasPlaying));
        dlg.show();
        if (!cue.translation.isEmpty()) { setMarkdownBody(body, cue.translation, 16); return; }
        String cacheKey = Core.sentenceCacheKey(cue.text);
        String cached = prefs.getString(cacheKey, "");
        if (!cached.isEmpty()) { setMarkdownBody(body, cached, 15.5f); return; }
        if (translateSourceOffline() && offlineModelReadyNow()) {
            setMarkdownBody(body, "正在离线翻译…", 15);
            io.execute(() -> {
                List<String> out = runMtJobBlocking(
                    java.util.Collections.singletonList(cue.text),
                    java.util.Collections.singletonList(prevCueText(cueIdx)),
                    null, () -> false);
                String zh = out == null || out.isEmpty() ? "" : out.get(0).trim();
                ui.post(() -> {
                    if (!dlg.isShowing()) return;
                    if (zh.isEmpty()) {
                        setMarkdownBody(body, "离线翻译失败"
                            + (mtJobError.isEmpty() ? "" : "：" + mtJobError), 15);
                        return;
                    }
                    cue.translation = zh;
                    prefs.edit().putString(cacheKey, zh).apply();
                    saveCuesForItem();
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                    setMarkdownBody(body, zh, 16);
                });
            });
            return;
        }
        if (prefs.getString("ai_key", "").isEmpty()) {
            setMarkdownBody(body, translateSourceOffline()
                ? "这句还没有译文，离线翻译模型也还没下载。\n\n去「设置 → 离线翻译」下载 Hy-MT 模型（约440MB）或 OPUS-MT（约119MB）后点中文行就能离线翻译。"
                : "这句还没有译文，也没有配置 AI 接口。\n\n去「设置」填好接口后点中文行就能翻译，或用「⋮」菜单导入中文译文字幕。", 15);
            LinearLayout r = row();
            r.addView(btn("去设置", v -> { dlg.dismiss(); showSettings(); }));
            box.addView(r);
            return;
        }
        setMarkdownBody(body, "正在翻译…", 15);
        io.execute(() -> {
            try {
                String resp = httpPostJson(aiBase() + "/chat/completions",
                    prefs.getString("ai_key", ""),
                    Core.chatRequestJson(prefs.getString("ai_chat_model", "gpt-4o-mini"),
                        Core.sentenceTranslateSystem(), cue.text));
                String content = Core.parseChatContent(resp);
                if (content.isEmpty()) throw new Exception("接口没有返回内容");
                prefs.edit().putString(cacheKey, content).apply();
                // first line is the translation: keep it on the cue for the list
                String first = content.split("\n")[0].trim();
                if (!first.isEmpty()) {
                    cue.translation = first;
                    ui.post(() -> { saveCuesForItem(); if (cueAdapter != null) cueAdapter.notifyDataSetChanged(); });
                }
                ui.post(() -> { if (dlg.isShowing()) setMarkdownBody(body, content, 15.5f); });
            } catch (Exception e) {
                ui.post(() -> { if (dlg.isShowing()) setMarkdownBody(body, "翻译失败：" + e.getMessage(), 15); });
            }
        });
    }

    /** v0.16: re-translate a single cue, overwriting its old translation on success. */
    private void retranslateCue(Core.Cue cue, int cueIdx) {
        if (translateSourceOffline()) {
            if (!requireMtModel("重新翻译本句")) return;
            ProgressDialog pd = progress("正在离线重新翻译本句…");
            io.execute(() -> {
                List<String> out = runMtJobBlocking(
                    java.util.Collections.singletonList(cue.text),
                    java.util.Collections.singletonList(prevCueText(cueIdx)),
                    pd, () -> false);
                ui.post(() -> {
                    pd.dismiss();
                    String zh = out == null || out.isEmpty() ? "" : out.get(0).trim();
                    if (zh.isEmpty()) {
                        toast("离线重新翻译失败"
                            + (mtJobError.isEmpty() ? "" : "：" + mtJobError));
                        return;
                    }
                    cue.translation = zh;
                    prefs.edit().putString(Core.sentenceCacheKey(cue.text), zh).apply();
                    saveCuesForItem();
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                    toast("本句已重新翻译（离线）");
                });
            });
            return;
        }
        if (!requireAiKey("重新翻译本句")) return;
        String model = prefs.getString("ai_chat_model", "").trim();
        if (model.isEmpty()) { toast("还没填对话模型，去「设置」填好后再试"); return; }
        ProgressDialog pd = progress("正在重新翻译本句…");
        io.execute(() -> {
            try {
                String content = chatOnce(model, Core.singleTranslateSystem(model), cue.text, null, () -> false);
                if (content == null || content.startsWith("接口错误："))
                    throw new Exception(content == null ? "已取消" : content);
                String first = content.split("\n")[0].trim();
                boolean ok;
                if (cueIdx >= 0 && cueIdx < cues.size() && cues.get(cueIdx) == cue)
                    ok = Core.applySingleTranslation(cues, cueIdx, first, true);
                else {
                    ok = !Core.translationLooksMisaligned(cue.text, first) && !first.isEmpty();
                    if (ok) cue.translation = first;
                }
                if (!ok) throw new Exception("返回译文疑似整段错位，已保留原译文，请重试");
                prefs.edit().putString(Core.sentenceCacheKey(cue.text), first).apply();
                ui.post(() -> {
                    pd.dismiss();
                    saveCuesForItem();
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                    toast("本句已重新翻译");
                });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); toast("重新翻译失败：" + e.getMessage()); });
            }
        });
    }


    // ---------- v0.34: single-cue re-recognize / manual edit ----------
    /** Per-cue fix menu (cue card 修正 button). Explicit button entry so
     *  tap-to-play, long-press-word and long-press-Chinese stay as-is. */
    private void showCueFixMenu(Core.Cue cue, int cueIdx) {
        if (currentItem == null || "sample".equals(currentItem.id)) {
            toast("示例对话不能修正，打开一篇自己的材料再试");
            return;
        }
        int idx = (cueIdx >= 0 && cueIdx < cues.size() && cues.get(cueIdx) == cue)
            ? cueIdx : cues.indexOf(cue);
        if (idx < 0) { toast("这句已不在当前字幕里"); return; }
        boolean offline = Core.SUBTITLE_SOURCE_OFFLINE.equals(
            prefs.getString("subtitle_source", Core.SUBTITLE_SOURCE_CLOUD));
        String[] labels = Core.cueFixMenuLabels(offline, idx + 1 < cues.size());
        // v0.35 root-cause fix: AlertDialog.setMessage() + setItems()
        // shows only the message (the list is dropped), which is why
        // v0.34's menu was empty on device. Build the dialog as a
        // custom view instead: original sentence + five tappable rows.
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        TextView orig = tv(cue.text, 15, GRAY);
        orig.setPadding(0, 0, 0, dp(8));
        box.addView(orig);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("修正这一句")
            .setView(box)
            .setNegativeButton("取消", null).create();
        for (int w = 0; w < labels.length; w++) {
            final int which = w;
            TextView row = tv(labels[w], 16, INK);
            row.setPadding(dp(4), dp(13), dp(4), dp(13));
            row.setBackground(rounded(BG, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(3), 0, dp(3));
            row.setLayoutParams(lp);
            pressable(row);
            row.setOnClickListener(v -> {
                dlg.dismiss();
                if (which == 0) reRecognizeCue(cue, idx);
                else if (which == 1) editCueDialog(cue, idx);
                else if (which == 2) retranslateCue(cue, idx);
                else if (which == 3) splitCueDialog(cue, idx);
                else if (idx + 1 < cues.size()) confirmMergeCue(cue, idx);
                else toast("已是最后一句，没有下一句可合并");
            });
            box.addView(row);
        }
        dlg.show();
    }

    private EditText cueEditField(LinearLayout box, String label, String value) {
        box.addView(tv(label, 13, GRAY));
        EditText et = new EditText(this);
        et.setText(value);
        et.setTextSize(16);
        et.setMinLines(2);
        et.setGravity(Gravity.TOP);
        et.setBackground(rounded(BG, 10));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(10));
        et.setLayoutParams(lp);
        box.addView(et);
        return et;
    }

    /** Manual edit: English and/or Chinese; save writes SRT immediately.
     *  修改英文后可一键重新翻译本句. */
    private void editCueDialog(Core.Cue cue, int cueIdx) {
        int idx = (cueIdx >= 0 && cueIdx < cues.size() && cues.get(cueIdx) == cue)
            ? cueIdx : cues.indexOf(cue);
        if (idx < 0) { toast("这句已不在当前字幕里"); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        EditText en = cueEditField(box, "英文字幕", cue.text);
        EditText zh = cueEditField(box, "中文译文（可留空，之后点「AI译文」补齐）",
            cue.translation);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("手动修正这一句")
            .setView(scroll)
            .setPositiveButton("保存", null)
            .setNeutralButton("保存并重新翻译", null)
            .setNegativeButton("取消", null).create();
        dlg.setOnShowListener(d -> {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (!Core.editCue(cues, idx, en.getText().toString(),
                        zh.getText().toString())) {
                    toast("英文字幕不能为空");
                    return;
                }
                afterCueEdit(idx, "这一句已修正并保存");
                dlg.dismiss();
            });
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (!Core.editCue(cues, idx, en.getText().toString(), "")) {
                    toast("英文字幕不能为空");
                    return;
                }
                afterCueEdit(idx, null);
                dlg.dismiss();
                retranslateCue(cues.get(idx), idx);
            });
        });
        dlg.show();
    }

    private void afterCueEdit(int idx, String toastMsg) {
        saveCuesForItem();
        if (statsView != null) statsView.setText(statsText());
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        if (toastMsg != null) toast(toastMsg);
    }

    /** Split a merged cue into two; fields prefilled at the suggested
     *  sentence/clause boundary nearest the middle, both editable. */
    private void splitCueDialog(Core.Cue cue, int cueIdx) {
        int idx = (cueIdx >= 0 && cueIdx < cues.size() && cues.get(cueIdx) == cue)
            ? cueIdx : cues.indexOf(cue);
        if (idx < 0) { toast("这句已不在当前字幕里"); return; }
        String text = cue.text.trim();
        int at = Core.suggestSplitIndex(text);
        String first = at > 0 ? text.substring(0, at).trim() : text;
        String second = at > 0 ? text.substring(at).trim() : "";
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        box.addView(tv("把这一句拆成两段，时间按词数分配；译文可留空后点「AI译文」补齐。",
            13, GRAY));
        EditText en1 = cueEditField(box, "第一段英文", first);
        EditText zh1 = cueEditField(box, "第一段译文", "");
        EditText en2 = cueEditField(box, "第二段英文", second);
        EditText zh2 = cueEditField(box, "第二段译文", "");
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("拆分这一句")
            .setView(scroll)
            .setPositiveButton("拆分并保存", null)
            .setNegativeButton("取消", null).create();
        dlg.setOnShowListener(d ->
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (!Core.splitCue(cues, idx, en1.getText().toString(),
                        zh1.getText().toString(), en2.getText().toString(),
                        zh2.getText().toString())) {
                    toast("两段英文都不能为空");
                    return;
                }
                afterCueEdit(idx, "已拆成两句并保存");
                dlg.dismiss();
            }));
        dlg.show();
    }

    private void confirmMergeCue(Core.Cue cue, int idx) {
        new AlertDialog.Builder(this).setTitle("合并下一句")
            .setMessage("把这一句和下一句合并成一段？\n\n"
                + cue.text + "\n+ " + cues.get(idx + 1).text)
            .setPositiveButton("合并并保存", (d, w) -> {
                if (Core.mergeCueWithNext(cues, idx))
                    afterCueEdit(idx, "已合并下一句并保存");
                else toast("合并失败，这句可能已变化");
            })
            .setNegativeButton("取消", null).show();
    }

    /**
     * v0.34: re-recognize only this cue's audio (span ±0.5s, clamped at
     * neighbour gaps) with the current subtitle source, replace the cue
     * (splitting back apart when it was several merged sentences), then
     * re-translate the new cue(s) with the current translation source.
     * Any failure keeps the original cue untouched.
     */
    private void reRecognizeCue(Core.Cue cue, int cueIdx) {
        final Core.Item it = currentItem;
        if (it == null || "sample".equals(it.id)) {
            toast("示例对话不用重新识别，打开一篇自己的材料再试");
            return;
        }
        final int idx = (cueIdx >= 0 && cueIdx < cues.size()
                && cues.get(cueIdx) == cue) ? cueIdx : cues.indexOf(cue);
        if (idx < 0) { toast("这句已不在当前字幕里"); return; }
        final boolean offline = Core.SUBTITLE_SOURCE_OFFLINE.equals(
            prefs.getString("subtitle_source", Core.SUBTITLE_SOURCE_CLOUD));
        if (offline) {
            if (!isArm64Device()) { toast("本机不支持离线转录，请把字幕来源切回云端 AI"); return; }
            if (!"ready".equals(offlineModelStateNow())) {
                new AlertDialog.Builder(this).setTitle("重新识别本句（离线）")
                    .setMessage("字幕来源是离线转录，但模型还没下载。请先到「设置 → 离线转录」"
                        + "下载模型（约 240MB），或把字幕来源切回云端 AI。")
                    .setPositiveButton("去设置", (d, w) -> showSettings())
                    .setNegativeButton("取消", null).show();
                return;
            }
        } else if (!requireAiKey("重新识别本句")) return;
        boolean localExists = !it.path.isEmpty() && new File(it.path).exists();
        if (!localExists && !it.isCloud() && !it.isStream()) {
            toast("媒体文件不在手机上了，请重新导入");
            return;
        }
        if (!localExists && it.isCloud() && prefs.getString("bd_access", "").isEmpty()) {
            toast("百度网盘授权已失效，请点「百度网盘」重新授权后再试");
            return;
        }
        long durMs = it.durationMs;
        if (durMs <= 0 && player != null && prepared) {
            durMs = playerDurMs();
        }
        final long[] clip = Core.cueClipRange(cues, idx, 500, durMs);
        aiCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("重新识别这一句");
        pd.setMessage(localExists ? "正在截取这一句的音频…"
            : it.isStream() && !it.isCloud() ? "正在下载素材文件（播放不受影响）…" : "正在从百度网盘下载文件（播放不受影响）…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        final int gen = ++offlineGen;
        pd.setOnCancelListener(d -> { aiCancelled = true; sendOfflineCancel(); });
        pd.show();
        io.execute(() -> {
            try {
                File file = localExists ? new File(it.path)
                    : ensureLocalFile(it, new DlProgress() {
                        public boolean cancelled() { return aiCancelled; }
                        public void progress(int pct) {
                            ui.post(() -> { if (pd.isShowing()) pd.setProgress(pct / 5); });
                        }
                    });
                if (aiCancelled) throw new Exception("已取消");
                ui.post(() -> { if (pd.isShowing()) {
                    pd.setIndeterminate(true);
                    pd.setMessage("正在截取这一句的音频…");
                }});
                File wav = extractCueClipWav(it, file, clip[0], clip[1]);
                if (aiCancelled) throw new Exception("已取消");
                if (offline) {
                    ui.post(() -> { if (pd.isShowing())
                        pd.setMessage("正在离线重新识别这一句…"); });
                    String bad = verifyOfflineModelSha();
                    if (bad != null) throw new Exception(
                        "离线模型文件损坏，请到「设置 → 离线转录」重新下载");
                    startOfflineServiceJob(gen, it, wav, pd, idx, clip[0]);
                } else {
                    ui.post(() -> { if (pd.isShowing())
                        pd.setMessage("正在用云端 AI 重新识别这一句…"); });
                    Core.TranscriptionResult tr =
                        transcribeFile(wav, clip[1] - clip[0]);
                    finishSingleCueRecognition(it, idx, clip[0], tr.cues, pd);
                }
            } catch (Throwable e) {
                ui.post(() -> { pd.dismiss();
                    toast(aiCancelled ? "已取消重新识别，原句保留"
                        : "重新识别失败，原句保留：" + e.getMessage()); });
            }
        });
    }

    /** Decode the media and write only [startMs,endMs) as 16kHz mono WAV. */
    private File extractCueClipWav(Core.Item it, File media,
            long startMs, long endMs) throws Exception {
        OfflineTranscriber decoder = new OfflineTranscriber(this,
            new OfflineTranscriber.Callback() {
                public boolean cancelled() { return aiCancelled; }
                public void progress(int pct, String message) {}
            });
        float[] all = decoder.decodeAudioTo16kMono(media);
        int from = (int) Math.max(0, Math.min(all.length,
            startMs * Core.OFFLINE_SAMPLE_RATE / 1000));
        int to = (int) Math.max(from, Math.min(all.length,
            endMs * Core.OFFLINE_SAMPLE_RATE / 1000));
        if (to - from < Core.OFFLINE_SAMPLE_RATE / 4)
            throw new Exception("这一句的时间段里没解码出声音");
        float[] clip = java.util.Arrays.copyOfRange(all, from, to);
        File wav = new File(getCacheDir(), "cue_clip_" + it.id + ".wav");
        writeWav16kMono(wav, clip);
        return wav;
    }

    private void writeWav16kMono(File wav, float[] samples) throws Exception {
        try (OutputStream os = new java.io.BufferedOutputStream(
                new FileOutputStream(wav))) {
            int dataBytes = samples.length * 2;
            os.write(new byte[]{'R','I','F','F'});
            writeLe32(os, 36 + dataBytes);
            os.write(new byte[]{'W','A','V','E','f','m','t',' '});
            writeLe32(os, 16); writeLe16(os, 1); writeLe16(os, 1);
            writeLe32(os, Core.OFFLINE_SAMPLE_RATE);
            writeLe32(os, Core.OFFLINE_SAMPLE_RATE * 2);
            writeLe16(os, 2); writeLe16(os, 16);
            os.write(new byte[]{'d','a','t','a'});
            writeLe32(os, dataBytes);
            byte[] buf = new byte[65536];
            int pos = 0;
            for (float v : samples) {
                int s16 = (int) Math.max(-32768, Math.min(32767, v * 32767f));
                buf[pos++] = (byte) (s16 & 0xFF);
                buf[pos++] = (byte) ((s16 >> 8) & 0xFF);
                if (pos == buf.length) { os.write(buf); pos = 0; }
            }
            if (pos > 0) os.write(buf, 0, pos);
        }
    }

    /**
     * Tail of single-cue re-recognition (io thread): swap the cue for the
     * recognized sentence(s), save, refresh in place, then re-translate
     * the new cue(s) per the translation source. Failure = original kept.
     */
    private void finishSingleCueRecognition(Core.Item it, int idx, long clipStartMs,
            List<Core.Cue> recognized, ProgressDialog pd) {
        if (aiCancelled) {
            ui.post(() -> { pd.dismiss(); toast("已取消重新识别，原句保留"); });
            return;
        }
        final List<Core.Cue> replaced = new ArrayList<>();
        final boolean[] ok = {false};
        // mutate on the UI thread: cues list is read by the adapter there
        ui.post(() -> {
            if (currentItem != it || idx >= cues.size()) {
                pd.dismiss();
                toast("材料已切换，原句保留");
                return;
            }
            List<Core.Cue> seg = Core.replaceCueWithRecognized(
                cues, idx, recognized, clipStartMs);
            if (seg == null) {
                pd.dismiss();
                toast("这一段没识别出完整句子，原句保留，可手动修正");
                return;
            }
            replaced.addAll(seg);
            ok[0] = true;
            saveCuesForItem();
            if (statsView != null) statsView.setText(statsText());
            if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
            if (pd.isShowing()) pd.setMessage("识别完成，正在重新翻译…");
        });
        // wait briefly for the UI mutation, then translate off-thread
        for (int i = 0; i < 100 && replaced.isEmpty() && !aiCancelled; i++) {
            try { Thread.sleep(50); } catch (InterruptedException e) { break; }
            if (!pd.isShowing()) return; // failure path already toasted
        }
        if (!ok[0]) return;
        TranslateResult tr = translateMissingCues(it, cues, pd, () -> aiCancelled);
        saveCuesForItem(it, cues);
        ui.post(() -> {
            pd.dismiss();
            if (currentItem == it && cueAdapter != null)
                cueAdapter.notifyDataSetChanged();
            String first = replaced.isEmpty() ? "" : replaced.get(0).text;
            if (tr.remaining == 0 || tr.total == 0)
                toast("这一句已重新识别"
                    + (replaced.size() > 1 ? "并拆成 " + replaced.size() + " 句" : "")
                    + "：" + first);
            else
                toast("这一句已重新识别：" + first
                    + "（译文未生成，可点「AI译文」补齐"
                    + (tr.error.isEmpty() ? "" : "：" + tr.error) + "）");
        });
    }

    /** Pause playback for a translation card; returns whether to resume on close. */
    private boolean pauseForCard() {
        boolean was = player != null && prepared && player.isPlaying();
        if (was) { player.pause(); if (playBtn != null) playBtn.setText("▶"); }
        return was;
    }
    private void resumeAfterCard(boolean wasPlaying) {
        if (wasPlaying && player != null && prepared && onPlayerScreen) {
            try { player.start(); if (playBtn != null) playBtn.setText("⏸"); }
            catch (Exception ignored) {}
        }
    }

    // ---------- opening items / playback ----------
    private File subsDir() { File d = new File(getFilesDir(), "subs"); d.mkdirs(); return d; }
    private File mediaDir() { File d = new File(getFilesDir(), "media"); d.mkdirs(); return d; }

    private void openItem(Core.Item it, boolean resume) {
        try { openItemInner(it, resume); }
        catch (Exception e) {
            new AlertDialog.Builder(this).setTitle("打开失败")
                .setMessage("「" + it.title + "」没能打开：" + e.getMessage())
                .setPositiveButton("知道了", null).show();
        }
    }

    private void openItemInner(Core.Item it, boolean resume) {
        playGen++;
        currentItem = it;
        maybeTranslateTitle(it, false);
        if (!Core.isPreviewItem(it)) {
            previewReturnToPodcast = false;
            prefs.edit().putString("last_item", it.id).apply();
            it.lastPlayedMs = System.currentTimeMillis(); saveItems();
        }
        if ("sample".equals(it.id)) {
            loadCuesForItem(it);
            buildPlayerScreen();
            currentCue = 0;
            if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
            toast("示例对话：点播放用系统语音逐句朗读，或点任意一句");
            return;
        }
        boolean localReady = it.downloaded && !it.path.isEmpty() && new File(it.path).exists();
        if (localReady) {
            streaming = false;
            loadCuesForItem(it);
            buildPlayerScreen();
            playFile(new File(it.path), resume ? it.lastPosMs : 0);
            if (it.isCloud() && cloudSubsMissing(it)) fetchSubsInBackground(it);
            maybeExtractEmbedded(it, false);
            return;
        }
        if (it.isCloud()) {
            streamCloudItem(it, resume);
            return;
        }
        if (it.isStream()) {
            streamMaterialItem(it, resume);
            return;
        }
        loadCuesForItem(it);
        buildPlayerScreen();
        new AlertDialog.Builder(this).setTitle("文件不在手机上了")
            .setMessage("「" + it.title + "」的本地文件已不存在，请重新导入，或从百度网盘重新下载。")
            .setPositiveButton("知道了", null).show();
    }

    /** Paired cloud subtitles not yet fetched into the local subtitle store. */
    private boolean cloudSubsMissing(Core.Item it) {
        if (subtitlesCleared(it)) return false; // v0.32: cleared stays cleared
        boolean enExists = new File(subsDir(), it.id + ".en.srt").exists();
        if (!it.subEnPath.isEmpty() && !enExists) return true;
        // Chinese-only subtitles are stored as the main text file.
        return !it.subZhPath.isEmpty() && !new File(subsDir(), it.id + ".zh.srt").exists()
            && !(it.subEnPath.isEmpty() && enExists);
    }

    /** Fetch paired subtitles without blocking playback; refresh cues when done. */
    private void fetchSubsInBackground(Core.Item it) {
        io.execute(() -> {
            fetchCloudSubtitles(it);
            ui.post(() -> {
                if (currentItem == it && onPlayerScreen) {
                    int keepCue = currentCue;
                    loadCuesForItem(it);
                    currentCue = keepCue < cues.size() ? keepCue : -1;
                    if (statsView != null) statsView.setText(statsText());
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                }
            });
        });
    }

    // ---------- v0.23 embedded subtitle extraction ----------
    /**
     * If a video has no subtitles yet, try its embedded subtitle tracks
     * before asking for AI/offline generation. Local file: extract now.
     * Cloud item: only when the file is already coming down for the
     * stream cache (small) or force=true (menu), to avoid silently
     * downloading a huge video just to look for subtitles.
     */
    private void maybeExtractEmbedded(Core.Item it, boolean force) {
        if (it == null || "sample".equals(it.id) || !isVideoItem(it)) return;
        if (!force && subtitlesCleared(it)) return; // v0.32 manual extract only
        if (!force && !cues.isEmpty()) return;
        if (!force && !embeddedTried.add(it.id)) return;
        boolean local = !it.path.isEmpty() && new File(it.path).exists();
        if (!local && !it.isCloud()) return;
        if (!local && !force && !Core.shouldCacheWhileStreaming(it.size)) return;
        io.execute(() -> {
            try {
                File file = local ? new File(it.path)
                    : ensureLocalFile(it, null);
                List<Core.Cue> extracted = extractEmbeddedSubtitles(file);
                if (extracted.isEmpty()) {
                    if (force) ui.post(() -> toast(
                        "这个视频没有可读取的内嵌字幕轨（可能是画面烧录字幕），"
                        + "可点「AI字幕」或「离线生成字幕」自动生成"));
                    return;
                }
                saveCuesForItem(it, extracted);
                markExternalSubs(it, true); // v0.28: embedded = external
                ui.post(() -> {
                    if (currentItem == it && onPlayerScreen) {
                        int keepCue = currentCue;
                        loadCuesForItem(it);
                        currentCue = keepCue < cues.size() ? keepCue : -1;
                        if (statsView != null) statsView.setText(statsText());
                        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                        toast("已读取视频内嵌字幕（" + extracted.size()
                            + "句），点任意一句可跳转到对应时间");
                    }
                });
            } catch (Exception e) {
                if (force) ui.post(() -> toast("提取内嵌字幕失败：" + e.getMessage()));
            }
        });
    }

    /**
     * Read every subtitle track via MediaExtractor and merge into
     * bilingual cues: English track primary, Chinese aligned by time
     * (DP), bilingual single track split per cue, Chinese-only shown as
     * main text. Blocking; io thread only.
     */
    private List<Core.Cue> extractEmbeddedSubtitles(File file) {
        List<List<Core.Cue>> tracks = new ArrayList<>();
        List<String> langs = new ArrayList<>();
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            for (int t = 0; t < extractor.getTrackCount(); t++) {
                MediaFormat f = extractor.getTrackFormat(t);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (!Core.isSubtitleMime(mime)) continue;
                String lang = "";
                try {
                    if (f.containsKey(MediaFormat.KEY_LANGUAGE))
                        lang = f.getString(MediaFormat.KEY_LANGUAGE);
                } catch (Exception ignored) {}
                List<Core.Cue> trackCues = readSubtitleTrack(extractor, t, mime);
                if (!trackCues.isEmpty()) {
                    tracks.add(trackCues);
                    langs.add(lang == null ? "" : lang.toLowerCase(Locale.ROOT));
                }
            }
        } catch (Exception ignored) {
            return new ArrayList<>();
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
        }
        if (tracks.isEmpty()) return new ArrayList<>();
        List<Core.Cue> en = null, zh = null, mixed = null;
        for (int i = 0; i < tracks.size(); i++) {
            String kind = Core.subtitleLanguage(tracks.get(i));
            String tag = langs.get(i);
            if (kind.isEmpty()) {
                if (tag.startsWith("zh") || tag.startsWith("chi")) kind = "zh";
                else if (tag.startsWith("en") || tag.startsWith("eng")) kind = "en";
                else continue;
            }
            if ("en".equals(kind) && en == null) en = tracks.get(i);
            else if ("zh".equals(kind) && zh == null) zh = tracks.get(i);
            else if ("mixed".equals(kind) && mixed == null) mixed = tracks.get(i);
        }
        if (en == null && mixed != null) {
            // bilingual single track: split each cue into en + zh lines
            List<Core.Cue> split = new ArrayList<>();
            for (Core.Cue q : mixed) {
                String[] parts = Core.splitBilingualCue(q.text);
                if (parts[0].isEmpty() && parts[1].isEmpty()) continue;
                Core.Cue c = new Core.Cue(q.startMs, q.endMs,
                    parts[0].isEmpty() ? parts[1] : parts[0]);
                if (!parts[0].isEmpty()) c.translation = parts[1];
                split.add(c);
            }
            en = split;
            mixed = null;
        }
        if (en == null) en = zh != null ? zh : tracks.get(0);
        else if (zh != null) Core.alignTranslations(en, zh);
        en = Core.filterGarbageCues(en);
        en.sort((a, b) -> Long.compare(a.startMs, b.startMs));
        return en;
    }

    /** Read one subtitle track's samples; end = next sample start (or +3s). */
    private List<Core.Cue> readSubtitleTrack(MediaExtractor extractor,
                                             int track, String mime) {
        List<Core.Cue> raw = new ArrayList<>();
        try {
            extractor.unselectTrack(track);
        } catch (Exception ignored) {}
        // deselect everything else by re-selecting only this track:
        for (int t = 0; t < extractor.getTrackCount(); t++) {
            try { extractor.unselectTrack(t); } catch (Exception ignored) {}
        }
        extractor.selectTrack(track);
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
        ByteBuffer buf = ByteBuffer.allocate(1024 * 1024);
        List<long[]> times = new ArrayList<>();
        List<byte[]> samples = new ArrayList<>();
        while (true) {
            buf.clear();
            int size;
            try { size = extractor.readSampleData(buf, 0); }
            catch (Exception e) { break; }
            if (size < 0) break;
            long tUs = extractor.getSampleTime();
            byte[] data = new byte[size];
            buf.position(0);
            buf.get(data, 0, size);
            times.add(new long[]{tUs / 1000});
            samples.add(data);
            if (!extractor.advance()) break;
            if (samples.size() > 20000) break; // sanity cap
        }
        for (int i = 0; i < samples.size(); i++) {
            long start = times.get(i)[0];
            long end = i + 1 < times.size()
                ? Math.min(times.get(i + 1)[0], start + 10000) : start + 3000;
            if (end <= start) end = start + 2000;
            Core.Cue cue = Core.parseEmbeddedCue(mime, samples.get(i),
                samples.get(i).length, start, end);
            if (cue != null) raw.add(cue);
        }
        return raw;
    }

    /** dlink for a cloud file (short-lived; never persisted, reused ~8min). Blocking; io only. */
    private String fetchDlink(long fsId) throws Exception { return fetchDlink(fsId, false); }
    private String fetchDlink(long fsId, boolean forceFresh) throws Exception {
        if (!forceFresh) {
            String cached = dlinkCache.get(fsId);
            Long at = dlinkFetchedAt.get(fsId);
            if (cached != null && at != null && Core.dlinkFresh(at, System.currentTimeMillis()))
                return cached;
        }
        String metas = httpGet(Core.baiduFilemetasUrl(prefs.getString("bd_access", ""), fsId));
        String dlink = Core.parseDlink(metas);
        if (dlink.isEmpty()) throw new Exception("没拿到直链 dlink，errno=" + Core.baiduErrno(metas));
        String url = Core.streamUrl(dlink, prefs.getString("bd_access", ""));
        dlinkCache.put(fsId, url);
        dlinkFetchedAt.put(fsId, System.currentTimeMillis());
        return url;
    }
    private void invalidateDlink(long fsId) {
        dlinkCache.remove(fsId); dlinkFetchedAt.remove(fsId);
    }

    /**
     * Stream a cloud item directly from Baidu (no download): fetch a fresh
     * dlink and hand it to MediaPlayer with the pan.baidu.com User-Agent.
     * Paired subtitles (small) are fetched in parallel.
     */
    private void streamCloudItem(Core.Item it, boolean resume) {
        if (prefs.getString("bd_access", "").isEmpty()) {
            loadCuesForItem(it);
            buildPlayerScreen();
            setBuffering(false, null);
            new AlertDialog.Builder(this).setTitle("百度网盘授权已失效")
                .setMessage("在线播放需要先重新授权百度网盘。")
                .setPositiveButton("去授权", (d, w) -> showBaidu())
                .setNegativeButton("取消", null).show();
            return;
        }
        streaming = true;
        streamRetry = 0;
        loadCuesForItem(it);
        buildPlayerScreen();
        setBuffering(true, "正在连接百度网盘…");
        if (cloudSubsMissing(it)) fetchSubsInBackground(it);
        maybeExtractEmbedded(it, false);
        long startPos = resume ? it.lastPosMs : 0;
        io.execute(() -> {
            try {
                String url = fetchDlink(it.cloudFsId);
                ui.post(() -> { if (currentItem == it) playStream(it, url, startPos, true); });
            } catch (Exception e) {
                ui.post(() -> { if (currentItem == it) streamFailed(it, startPos, e.getMessage()); });
            }
        });
    }

    private void playStream(Core.Item it, String url, long startPosMs, boolean countPlay) {
        try {
            MediaPlayer mp = newPlayer();
            mp.setDataSource(this, Uri.parse(url), Core.streamHeaders());
            configurePlayer(mp, startPosMs, countPlay, () -> {
                // stream error: refresh the dlink once, then offer download fallback
                long pos = it.lastPosMs;
                try { if (prepared) pos = mp.getCurrentPosition(); } catch (Exception ignored) {}
                if (streamRetry < 1) {
                    streamRetry++;
                    setBuffering(true, "直链失效，正在重新获取…");
                    final long resumePos = pos;
                    io.execute(() -> {
                        try {
                            invalidateDlink(it.cloudFsId);
                            String fresh = fetchDlink(it.cloudFsId, true);
                            ui.post(() -> { if (currentItem == it) playStream(it, fresh, resumePos, false); });
                        } catch (Exception e) {
                            ui.post(() -> { if (currentItem == it) streamFailed(it, resumePos, e.getMessage()); });
                        }
                    });
                } else {
                    streamFailed(it, pos, "在线播放失败（直链过期、限速或网络问题）");
                }
            });
            preparePlayerWhenReady(mp, it);
        } catch (Exception e) {
            streamFailed(it, startPosMs, e.getMessage());
        }
    }

    /** Streaming gave up: offer retry or the download-then-play fallback. */
    private void streamFailed(Core.Item it, long startPosMs, String why) {
        if (startPosMs > 0) { it.lastPosMs = startPosMs; saveItems(); }
        setBuffering(false, null);
        prepared = false;
        if (playBtn != null) playBtn.setText("▶");
        new AlertDialog.Builder(this).setTitle("在线播放失败")
            .setMessage(why + "\n\n可以重试在线播放，或把文件下载到手机后播放（下载后也能离线听、生成 AI 字幕）。")
            .setPositiveButton("下载后播放", (d, w) -> downloadCloudItem(it, startPosMs > 0))
            .setNeutralButton("重试在线播放", (d, w) -> streamCloudItem(it, startPosMs > 0))
            .setNegativeButton("取消", null).show();
    }

    /** Stream a podcast episode (imported or preview) from its audio URL. */
    private void streamMaterialItem(Core.Item it, boolean resume) {
        streaming = true;
        streamRetry = 0;
        loadCuesForItem(it);
        buildPlayerScreen();
        setBuffering(true, "正在连接播客服务器…");
        long startPos = resume ? it.lastPosMs : 0;
        playMaterialStream(it, startPos, true);
    }

    private void playMaterialStream(Core.Item it, long startPosMs, boolean countPlay) {
        try {
            MediaPlayer mp = newPlayer();
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("User-Agent", "jingting-android/" + appVersionLabel());
            mp.setDataSource(this, Uri.parse(it.streamUrl), headers);
            configurePlayer(mp, startPosMs, countPlay, () -> {
                long pos = it.lastPosMs;
                try { if (prepared) pos = mp.getCurrentPosition(); } catch (Exception ignored) {}
                if (streamRetry < 1) {
                    streamRetry++;
                    setBuffering(true, "连接中断，正在重试…");
                    playMaterialStream(it, pos, false);
                } else {
                    materialStreamFailed(it, pos);
                }
            });
            preparePlayerWhenReady(mp, it);
        } catch (Exception e) {
            materialStreamFailed(it, startPosMs);
        }
    }

    private void materialStreamFailed(Core.Item it, long startPosMs) {
        if (startPosMs > 0) {
            it.lastPosMs = startPosMs;
            if (!Core.isPreviewItem(it)) saveItems();
        }
        setBuffering(false, null);
        prepared = false;
        if (playBtn != null) playBtn.setText("▶");
        AlertDialog.Builder b = new AlertDialog.Builder(this)
            .setTitle("在线播放失败")
            .setMessage(Core.podcastNetError("连接播客服务器", "音频流没能打开")
                + "\n\n也可以把这一集下载到手机后播放（下载后也能离线听、生成字幕）。")
            .setNeutralButton("重试在线播放", (d, w) -> streamMaterialItem(it, startPosMs > 0))
            .setNegativeButton("取消", null);
        if (Core.isPreviewItem(it)) {
            b.setPositiveButton("导入后下载", (d, w) -> {
                importPreviewingEpisode();
                if (!Core.isPreviewItem(currentItem))
                    downloadStreamItem(currentItem, startPosMs > 0);
            });
        } else {
            b.setPositiveButton("下载后播放",
                (d, w) -> downloadStreamItem(it, startPosMs > 0));
        }
        b.show();
    }

    /** Download an imported podcast episode to the phone (offline option). */
    private void downloadStreamItem(Core.Item it, boolean resume) {
        downloadCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("下载单集");
        pd.setMessage(it.title);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> downloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                ensureLocalFile(it, new DlProgress() {
                    public boolean cancelled() { return downloadCancelled; }
                    public void progress(int pct) { ui.post(() -> pd.setProgress(pct)); }
                });
                ui.post(() -> {
                    pd.dismiss();
                    saveItems();
                    streaming = false;
                    loadCuesForItem(it);
                    buildPlayerScreen();
                    playFile(new File(it.path), resume ? it.lastPosMs : 0);
                });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss();
                    toast("下载失败：" + e.getMessage()); buildListScreen(); });
            }
        });
    }

    private void setBuffering(boolean on, String msg) {
        if (wordBar != null) wordBar.setText(on && msg != null ? "⏳ " + msg : gestureHintText());
        if (playBtn != null) playBtn.setText(on ? "⏳" : (isPlayingNow() ? "⏸" : "▶"));
    }

    /** Download a cloud item to the phone (offline option / streaming fallback). */
    private void downloadCloudItem(Core.Item it, boolean resume) {
        if (prefs.getString("bd_access", "").isEmpty()) {
            toast("百度网盘授权已失效，请点「百度网盘」重新授权后再播放");
            buildListScreen();
            return;
        }
        downloadCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("从百度网盘下载");
        pd.setMessage(it.title);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> downloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                ensureLocalFile(it, new DlProgress() {
                    public boolean cancelled() { return downloadCancelled; }
                    public void progress(int pct) { ui.post(() -> pd.setProgress(pct)); }
                });
                fetchCloudSubtitles(it);
                ui.post(() -> {
                    pd.dismiss();
                    saveItems();
                    streaming = false;
                    loadCuesForItem(it);
                    buildPlayerScreen();
                    playFile(new File(it.path), resume ? it.lastPosMs : 0);
                });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); toast("网盘下载失败：" + e.getMessage()); buildListScreen(); });
            }
        });
    }

    /** Fetch paired en/zh subtitles into subsDir; never overwrites existing local subtitles. */
    private void fetchCloudSubtitles(Core.Item it) {
        if (subtitlesCleared(it)) return; // v0.32: cleared stays cleared
        try {
            File enFile = new File(subsDir(), it.id + ".en.srt");
            File zhFile = new File(subsDir(), it.id + ".zh.srt");
            if (!it.subEnPath.isEmpty() && !enFile.exists()) {
                String name = it.subEnPath.substring(it.subEnPath.lastIndexOf('/') + 1);
                File tmp = downloadBaiduByFsId(it.subEnFsId, name, null);
                List<Core.Cue> parsed = Core.parseSubtitles(readAll(new FileInputStream(tmp)));
                if (!parsed.isEmpty()) writeText(enFile, Core.cuesToSrt(parsed));
            }
            if (!it.subZhPath.isEmpty() && !zhFile.exists()) {
                String name = it.subZhPath.substring(it.subZhPath.lastIndexOf('/') + 1);
                File tmp = downloadBaiduByFsId(it.subZhFsId, name, null);
                List<Core.Cue> parsed = Core.parseSubtitles(readAll(new FileInputStream(tmp)));
                if (!parsed.isEmpty()) {
                    // No English subtitle: show the Chinese one as the main text.
                    writeText(enFile.exists() ? zhFile : enFile, Core.cuesToSrt(parsed));
                }
            }
        } catch (Exception ignored) {
            // Subtitle fetch failure should not block playback.
        }
    }

    private void writeText(File f, String text) throws Exception {
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void loadCuesForItem(Core.Item it) {
        cues = new ArrayList<>();
        currentCue = -1;
        chapters = new ArrayList<>();
        chapterLoop = -1;
        if ("sample".equals(it.id)) {
            for (int i = 0; i < SAMPLE.length; i++) {
                Core.Cue q = new Core.Cue(i * 4000L, i * 4000L + 3800, SAMPLE[i][0]);
                q.translation = SAMPLE[i][1];
                cues.add(q);
            }
            return;
        }
        try {
            File en = new File(subsDir(), it.id + ".en.srt");
            if (en.exists()) cues = Core.parseSubtitles(readAll(new FileInputStream(en)));
            File zh = new File(subsDir(), it.id + ".zh.srt");
            if (zh.exists() && !cues.isEmpty()) {
                Core.alignTranslations(cues, Core.parseSubtitles(readAll(new FileInputStream(zh))));
            }
            // v0.28: repair translations shifted by a hallucinated first
            // cue ("The." from intro music) in AI/offline-generated
            // subtitles. Imported/embedded/paired external subtitles are
            // never auto-modified (.ext marker / paired zh path).
            boolean externalSubs = new File(subsDir(), it.id + ".ext").exists()
                || (it.subZhPath != null && !it.subZhPath.isEmpty());
            boolean repaired = !externalSubs
                && Core.repairShiftedTranslations(cues);
            // v0.22: clean already-saved garbage (intro "で。" / "。" cues and
            // prompt-echo translations) so old materials fix themselves
            int before = cues.size();
            cues = Core.filterGarbageCues(cues);
            boolean cleaned = repaired || cues.size() != before;
            for (Core.Cue q : cues) {
                if (Core.translationLooksLikePromptEcho(q.translation)) {
                    q.translation = "";
                    cleaned = true;
                }
            }
            if (cleaned && !cues.isEmpty()) saveCuesForItem(it, cues);
        } catch (Exception ignored) {}
    }

    /** v0.28: mark subtitles as external (imported/embedded/paired) so
     *  load-time shift repair never auto-modifies them; generated
     *  subtitles clear the marker in finishTranscription. */
    private void markExternalSubs(Core.Item it, boolean external) {
        if (it == null || "sample".equals(it.id)) return;
        try {
            File marker = new File(subsDir(), it.id + ".ext");
            if (external) writeText(marker, "external");
            else marker.delete();
        } catch (Exception ignored) {}
    }

    private void saveCuesForItem() {
        if (currentItem == null || "sample".equals(currentItem.id)
                || Core.isPreviewItem(currentItem)) return;
        saveCuesForItem(currentItem, cues);
    }
    private void saveCuesForItem(Core.Item it, List<Core.Cue> list) {
        if (it == null || "sample".equals(it.id) || Core.isPreviewItem(it)) return;
        if (list != null && !list.isEmpty()) markSubtitlesCleared(it, false);
        try {
            try (OutputStream os = new FileOutputStream(new File(subsDir(), it.id + ".en.srt"))) {
                os.write(Core.cuesToSrt(list).getBytes(StandardCharsets.UTF_8));
            }
            List<Core.Cue> zh = new ArrayList<>();
            for (Core.Cue q : list) if (!q.translation.isEmpty())
                zh.add(new Core.Cue(q.startMs, q.endMs, q.translation));
            if (!zh.isEmpty()) {
                try (OutputStream os = new FileOutputStream(new File(subsDir(), it.id + ".zh.srt"))) {
                    os.write(Core.cuesToSrt(zh).getBytes(StandardCharsets.UTF_8));
                }
            } else {
                // no translations left (e.g. cleared by re-segmentation):
                // drop the stale zh file so it cannot re-align on next load
                new File(subsDir(), it.id + ".zh.srt").delete();
            }
        } catch (Exception ignored) {}
    }

    private Core.Item registerItem(File f, String name, String source, String group) {
        for (Core.Item it : items) {
            if (it.path.equals(f.getAbsolutePath())) {
                it.size = f.length(); it.downloaded = true;
                if (it.durationMs <= 0) it.durationMs = probeDuration(f);
                saveItems();
                return it;
            }
        }
        Core.Item it = new Core.Item();
        it.id = "it" + System.currentTimeMillis();
        it.title = name.replaceAll("\\.[^.]+$", "");
        it.path = f.getAbsolutePath();
        it.source = source; it.group = group;
        it.size = f.length();
        it.durationMs = probeDuration(f);
        it.dateMs = System.currentTimeMillis();
        it.downloaded = true;
        items.add(it);
        saveItems();
        return it;
    }

    private long probeDuration(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) { return 0; }
        finally { try { r.release(); } catch (Exception ignored) {} }
    }

    // ---------- v0.23 video helpers ----------
    private boolean isVideoItem(Core.Item it) {
        return it != null && (Core.isVideoName(it.path)
            || Core.isVideoName(it.cloudPath)
            || Core.isVideoName(it.title));
    }

    /** Bind the current SurfaceView to the player (both APIs, belt+braces). */
    private void attachSurfaceToPlayer() {
        if (player == null || surface == null || !surfaceReady) return;
        try { player.setDisplay(surface.getHolder()); } catch (Exception ignored) {}
        try { player.setSurface(surface.getHolder().getSurface()); }
        catch (Exception ignored) {}
    }

    /** Size the video container to the video aspect (capped), unless fullscreen. */
    private void adjustVideoBoxHeight() {
        if (videoBox == null || videoFullscreen) return;
        int w = videoBox.getWidth();
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
        int maxH = Core.videoMaxHeight(getResources().getDisplayMetrics().heightPixels); // v0.40 30% cap
        int h = Core.videoHeightForWidth(w, videoW, videoH, maxH, Math.min(dp(180), maxH));
        ViewGroup.LayoutParams lp = videoBox.getLayoutParams();
        if (lp != null && lp.height != h) { lp.height = h; videoBox.setLayoutParams(lp); }
    }

    /** Show the fullscreen icon, then auto-hide after 3s of playback. */
    private void showFullscreenBtnTemporarily() {
        if (fullscreenBtn == null || !isVideoItem(currentItem)) return;
        fullscreenBtn.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideFullscreenBtn);
        ui.postDelayed(hideFullscreenBtn, 3000);
    }

    private void toggleVideoFullscreen() {
        videoFullscreen = !videoFullscreen;
        if (fullscreenBtn != null)
            fullscreenBtn.setContentDescription(videoFullscreen ? "退出全屏" : "全屏");
        showFullscreenBtnTemporarily();
        try {
            setRequestedOrientation(videoFullscreen
                ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        } catch (Exception ignored) {}
        applyVideoFullscreenLayout();
        attachSurfaceToPlayer();
    }

    private void applyVideoFullscreenLayout() {
        if (videoBox == null) return;
        ViewGroup.LayoutParams lp = videoBox.getLayoutParams();
        if (lp == null) return;
        if (videoFullscreen) {
            lp.height = (int) (getResources().getDisplayMetrics().heightPixels * 0.68f);
            if (cueList != null) cueList.setVisibility(View.GONE);
            if (notesBox != null) notesBox.setVisibility(View.GONE);
        } else {
            if (cueList != null && !notesTab) cueList.setVisibility(View.VISIBLE);
            if (notesBox != null && notesTab) notesBox.setVisibility(View.VISIBLE);
            lp.height = Math.min(dp(180), Core.videoMaxHeight(
                getResources().getDisplayMetrics().heightPixels));
            videoBox.setLayoutParams(lp);
            adjustVideoBoxHeight();
            return;
        }
        videoBox.setLayoutParams(lp);
    }

    /**
     * Prepare now, or (video without a live surface) defer until
     * surfaceCreated. Preparing a video MediaPlayer with no surface can
     * drop the video track: sound + subtitles play, picture black.
     * A 2s fallback prepares anyway if the callback never arrives.
     */
    private void preparePlayerWhenReady(MediaPlayer mp, Core.Item it) {
        if (!isVideoItem(it) || surfaceReady) {
            attachSurfaceToPlayer();
            mp.prepareAsync();
            return;
        }
        setBuffering(true, "正在打开视频画面…");
        pendingPrepare = () -> {
            if (player == mp) { attachSurfaceToPlayer(); mp.prepareAsync(); }
        };
        ui.postDelayed(() -> {
            Runnable pending = pendingPrepare;
            if (pending != null && player == mp) {
                pendingPrepare = null;
                pending.run();
            }
        }, 2000);
    }

    private MediaPlayer newPlayer() {
        if (player != null) { player.release(); player = null; }
        playBaseMs = 0; playFullDurMs = 0; seekGen++; seekPendingGen = -1;
        if (offsetStream != null) {
            try { offsetStream.close(); } catch (Exception ignored) {}
            offsetStream = null;
        }
        stopTtsSample();
        player = new MediaPlayer();
        prepared = false;
        pendingPrepare = null;
        try { player.setScreenOnWhilePlaying(true); } catch (Exception ignored) {}
        player.setOnVideoSizeChangedListener((mp, w, h) -> {
            if (w > 0 && h > 0) {
                videoW = w; videoH = h;
                ui.post(this::adjustVideoBoxHeight);
            }
        });
        attachSurfaceToPlayer();
        return player;
    }

    /** Shared listeners for local files and Baidu streams (seek/speed/loop/progress). */
    private void configurePlayer(MediaPlayer mp, long startPosMs, boolean countPlay, Runnable onError) {
        configurePlayer(mp, startPosMs, countPlay, true, onError);
    }
    private void configurePlayer(MediaPlayer mp, long startPosMs, boolean countPlay,
                                 boolean autoStart, Runnable onError) {
        mp.setOnPreparedListener(p -> {
            prepared = true;
            setBuffering(false, null);
            attachSurfaceToPlayer();
            try {
                if (p.getVideoWidth() > 0) {
                    videoW = p.getVideoWidth(); videoH = p.getVideoHeight();
                    adjustVideoBoxHeight();
                }
            } catch (Exception ignored) {}
            if (currentItem != null && playBaseMs == 0) {
                currentItem.durationMs = p.getDuration();
                if (!Core.isPreviewItem(currentItem)) {
                    if (countPlay) { currentItem.playCount++;
                        currentItem.lastPlayedMs = System.currentTimeMillis(); }
                    saveItems();
                }
            }
            if (seek != null) seek.setMax((int) Math.max(1, playerDurMs()));
            applySpeed();
            if (playBaseMs == 0 && startPosMs > 0 && startPosMs < p.getDuration() - 1000)
                p.seekTo((int) startPosMs);
            if (autoStart) p.start();
            // v0.24: a cue tapped before prepare completes jumps now
            if (pendingJumpCue >= 0) {
                int jump = pendingJumpCue;
                pendingJumpCue = -1;
                ui.post(() -> jumpCue(jump));
            }
            if (pendingJumpMs >= 0) {
                long ms = pendingJumpMs;
                pendingJumpMs = -1;
                ui.post(() -> jumpToMs(ms));
            }
            if (playBtn != null) playBtn.setText(autoStart ? "⏸" : "▶");
            // v0.5: cache current cloud file in background + prefetch next track
            if (currentItem != null && streaming && currentItem.isCloud()
                    && !currentItem.downloaded) startCacheWhileStreaming(currentItem);
            prefetchNext();
        });
        mp.setOnInfoListener((p, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) setBuffering(true, "正在缓冲…");
            else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) setBuffering(false, null);
            return true;
        });
        mp.setOnCompletionListener(p -> onTrackComplete());
        mp.setOnErrorListener((p, what, extra) -> { onError.run(); return true; });
    }

    private void playFile(File f, long startPosMs) { playFile(f, startPosMs, true, true); }
    private void playFile(File f, long startPosMs, boolean countPlay, boolean autoStart) {
        if (Core.isMp3Name(f.getName())) ensureMp3Index(f);
        try {
            MediaPlayer mp = newPlayer();
            mp.setDataSource(f.getAbsolutePath());
            configurePlayer(mp, startPosMs, countPlay, autoStart,
                () -> toast("播放出错，格式可能不支持"));
            preparePlayerWhenReady(mp, currentItem);
        } catch (Exception e) { toast("打开失败：" + e.getMessage()); }
    }

    /** Progress/cancel callbacks for background cloud downloads. */
    private interface DlProgress {
        boolean cancelled();
        void progress(int pct);
    }

    /**
     * Ensure a cloud item's file is on the phone, downloading if needed.
     * One in-flight download per fs_id: concurrent callers (stream cache,
     * AI subtitles, manual download) wait for the same download instead of
     * pulling the file twice. Blocking; background thread only.
     */
    private File ensureLocalFile(Core.Item it, DlProgress prog) throws Exception {
        if (it.downloaded && !it.path.isEmpty() && new File(it.path).exists())
            return new File(it.path);
        while (downloadingFsIds.contains(it.cloudFsId)) {
            if (prog != null && prog.cancelled()) throw new Exception("已取消");
            Thread.sleep(300);
            if (it.downloaded && !it.path.isEmpty() && new File(it.path).exists())
                return new File(it.path);
        }
        if (it.isStream() && !it.isCloud()) {
            // podcast stream item: direct audio URL, keyed by item id hash
            long key = -(long) it.id.hashCode() - 1L;
            while (downloadingFsIds.contains(key)) {
                if (prog != null && prog.cancelled()) throw new Exception("已取消");
                Thread.sleep(300);
                if (it.downloaded && !it.path.isEmpty() && new File(it.path).exists())
                    return new File(it.path);
            }
            if (!downloadingFsIds.add(key)) return ensureLocalFile(it, prog);
            try {
                String name = it.streamUrl;
                int q = name.indexOf('?'); if (q > 0) name = name.substring(0, q);
                name = name.substring(name.lastIndexOf('/') + 1);
                if (name.isEmpty() || !name.contains(".")) name = it.id + ".mp3";
                File out = downloadFromUrl(it.streamUrl, key, name, prog,
                    "jingting-android/" + appVersionLabel());
                it.path = out.getAbsolutePath();
                it.size = out.length();
                it.downloaded = true;
                if (it.durationMs <= 0) it.durationMs = probeDuration(out);
                saveItems();
                return out;
            } finally {
                downloadingFsIds.remove(key);
            }
        }
        if (!downloadingFsIds.add(it.cloudFsId)) return ensureLocalFile(it, prog);
        try {
            String name = it.cloudPath.substring(it.cloudPath.lastIndexOf('/') + 1);
            File out = downloadFromUrl(fetchDlink(it.cloudFsId), it.cloudFsId, name, prog);
            it.path = out.getAbsolutePath();
            it.size = out.length();
            it.downloaded = true;
            if (it.durationMs <= 0) it.durationMs = probeDuration(out);
            saveItems();
            return out;
        } finally {
            downloadingFsIds.remove(it.cloudFsId);
        }
    }

    /** Cache current cloud file while it streams; switch to local when done. */
    private void startCacheWhileStreaming(Core.Item it) {
        if (!Core.shouldCacheWhileStreaming(it.size)) return; // big file: stream only
        if (!cacheQueued.add(it.cloudFsId)) return; // already caching this file
        final int gen = playGen;
        cacheIo.execute(() -> {
            try {
                File out = ensureLocalFile(it, new DlProgress() {
                    public boolean cancelled() { return gen != playGen && currentItem != it; }
                    public void progress(int pct) {}
                });
                ui.post(() -> {
                    if (currentItem == it && streaming && onPlayerScreen && prepared) {
                        long pos = it.lastPosMs;
                        boolean wasPlaying = false;
                        try { pos = playerPosMs(); wasPlaying = player.isPlaying(); }
                        catch (Exception ignored) {}
                        long remain = it.durationMs > 0 ? it.durationMs - pos : Long.MAX_VALUE;
                        streaming = false;
                        if (remain > 3000) playFile(out, pos, false, wasPlaying);
                        // near the end: let the stream finish, next open is local
                    }
                });
            } catch (Exception ignored) {
                // Cache failure never interrupts streaming playback.
            } finally {
                cacheQueued.remove(it.cloudFsId);
            }
        });
    }

    /** Prefetch next track's dlink; pre-download it too when it is a short lesson. */
    private void prefetchNext() {
        try {
            List<Core.Item> vis = visibleItems();
            int idx = currentItem == null ? -1 : vis.indexOf(currentItem);
            int next = Core.prefetchIndex(idx, vis.size(), playMode);
            if (next < 0) return;
            Core.Item target = vis.get(next);
            if (!target.isCloud() || target.downloaded
                    || prefs.getString("bd_access", "").isEmpty()) return;
            final int gen = playGen;
            io.execute(() -> {
                try { fetchDlink(target.cloudFsId); } catch (Exception ignored) {}
            });
            // Don't steal bandwidth from a big streaming file: only pre-download
            // when current playback is local or itself a small/cached file.
            boolean currentLight = !streaming || currentItem == null
                || currentItem.downloaded || Core.shouldPrefetchDownload(currentItem.size);
            if (currentLight && Core.shouldPrefetchDownload(target.size)
                    && cacheQueued.add(target.cloudFsId)) {
                cacheIo.execute(() -> {
                    try {
                        ensureLocalFile(target, new DlProgress() {
                            public boolean cancelled() { return gen != playGen && currentItem != target; }
                            public void progress(int pct) {}
                        });
                    } catch (Exception ignored) {}
                    finally { cacheQueued.remove(target.cloudFsId); }
                });
            }
        } catch (Exception ignored) {}
    }

    private void onTrackComplete() {
        saveProgress();
        if (Core.isPreviewItem(currentItem)) {
            if (playMode == Core.MODE_LOOP_ONE && onPlayerScreen)
                streamMaterialItem(currentItem, false);
            else if (playBtn != null) playBtn.setText("▶");
            return;
        }
        List<Core.Item> vis = visibleItems();
        int idx = currentItem == null ? -1 : vis.indexOf(currentItem);
        int next = Core.nextTrack(idx, vis.size(), playMode, Math.random());
        if (next >= 0 && playMode != Core.MODE_LOOP_ONE && next != idx) {
            openItem(vis.get(next), false);
        } else if (playMode == Core.MODE_LOOP_ONE && currentItem != null
                && !"sample".equals(currentItem.id)) {
            if (!currentItem.path.isEmpty() && new File(currentItem.path).exists())
                playFile(new File(currentItem.path), 0);
            else if (currentItem.isCloud()) streamCloudItem(currentItem, false);
            else if (currentItem.isStream()) streamMaterialItem(currentItem, false);
        } else if (playBtn != null) playBtn.setText("▶");
    }

    private void stepTrack(int dir) {
        if (Core.isPreviewItem(currentItem)) {
            toast("试听中：导入到材料库后可上下篇切换");
            return;
        }
        List<Core.Item> vis = visibleItems();
        if (vis.isEmpty() || currentItem == null) return;
        int idx = vis.indexOf(currentItem);
        int next = (idx + dir + vis.size()) % vis.size();
        saveProgress();
        openItem(vis.get(next), false);
    }

    private boolean isPlayingNow() {
        return ttsPlaying || (player != null && prepared && player.isPlaying());
    }
    /** v0.37: absolute position/duration, accounting for byte-offset restart. */
    private long playerPosMs() {
        if (player == null || !prepared) return playBaseMs;
        try { return playBaseMs + Math.max(0, player.getCurrentPosition()); }
        catch (Exception e) { return playBaseMs; }
    }
    private long playerDurMs() {
        if (playFullDurMs > 0) return playFullDurMs;
        if (player != null && prepared) {
            try { return player.getDuration(); } catch (Exception ignored) {}
        }
        return currentItem != null ? currentItem.durationMs : 0;
    }
    private File localMp3File() {
        if (currentItem == null || isVideoItem(currentItem)) return null;
        if (currentItem.path.isEmpty() || !Core.isMp3Name(currentItem.path)) return null;
        File f = new File(currentItem.path);
        return f.exists() && f.length() > 0 && f.length() <= 64L * 1048576 ? f : null;
    }
    private String mp3Key(File f) {
        return f.getAbsolutePath() + "|" + f.length() + "|" + f.lastModified();
    }
    /** Build the frame index off-thread (on open, so taps are exact). */
    private void ensureMp3Index(File f) {
        if (f == null) return;
        String key = mp3Key(f);
        if (key.equals(mp3IndexKey) && mp3Index != null) return;
        io.execute(() -> {
            Core.Mp3Index idx = buildMp3IndexFromFile(f);
            if (idx != null) ui.post(() -> {
                if (currentItem != null && f.getAbsolutePath().equals(currentItem.path)) {
                    mp3Index = idx; mp3IndexKey = key;
                }
            });
        });
    }
    private Core.Mp3Index buildMp3IndexFromFile(File f) {
        try {
            byte[] data = new byte[(int) f.length()];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int off = 0, n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0)
                    off += n;
                if (off < data.length) return null;
            }
            return Core.buildMp3Index(data);
        } catch (Exception e) { return null; }
    }

    private void togglePlay() {
        if (currentItem != null && "sample".equals(currentItem.id)) {
            if (ttsPlaying) stopTtsSample();
            else startTtsSample(Math.max(0, currentCue));
            if (playBtn != null) playBtn.setText(ttsPlaying ? "⏸" : "▶");
            return;
        }
        if (player == null || !prepared) {
            if (currentItem != null && currentItem.isStream() && !currentItem.isCloud()
                    && (currentItem.path.isEmpty() || !new File(currentItem.path).exists())) {
                streamMaterialItem(currentItem, true);
            } else if (currentItem != null && currentItem.isCloud()
                    && (currentItem.path.isEmpty() || !new File(currentItem.path).exists())) {
                streamCloudItem(currentItem, true);
            } else if (currentItem != null && !currentItem.path.isEmpty()) {
                playFile(new File(currentItem.path), currentItem.lastPosMs);
            } else toast("先从列表打开一个材料");
            return;
        }
        if (player.isPlaying()) {
            player.pause(); saveProgress();
            if (playBtn != null) playBtn.setText("▶");
        } else {
            player.start();
            if (playBtn != null) playBtn.setText("⏸");
        }
    }

    private void startTtsSample(int fromCue) {
        if (cues.isEmpty()) return;
        if (!ttsReady) { // v0.22: don't silently no-op
            if (ttsFailed) showTtsUnavailable();
            else toast("语音引擎准备中，稍后再点播放");
            return;
        }
        ttsPlaying = true;
        currentCue = Math.max(0, Math.min(fromCue, cues.size() - 1));
        speakCue(currentCue);
    }
    private void speakCue(int idx) {
        if (!ttsPlaying || idx >= cues.size()) { stopTtsSample(); return; }
        currentCue = idx;
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        if (cueList != null) cueList.smoothScrollToPosition(idx);
        tts.speak(cues.get(idx).text, TextToSpeech.QUEUE_FLUSH, null, "cue" + idx);
    }
    private void onTtsCueDone() {
        if (!ttsPlaying) return;
        if (loopOne) speakCue(currentCue);
        else if (currentCue + 1 < cues.size()) speakCue(currentCue + 1);
        else stopTtsSample();
    }
    private void stopTtsSample() {
        ttsPlaying = false;
        if (tts != null) tts.stop();
        if (playBtn != null && onPlayerScreen) playBtn.setText("▶");
    }

    private void cycleSpeed() {
        // v0.40: 0.5/0.75/1.0/1.25/1.5/1.75/2.0, remembered, applied
        // immediately mid-playback (audio and video share the player).
        speed = Core.nextSpeed(speed);
        prefs.edit().putFloat("play_speed", speed).apply();
        refreshModeLabels();
        applySpeed();
        toast(speed + "x 倍速");
    }
    private void applySpeed() {
        if (player != null && prepared) {
            try { player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed)); } catch (Exception ignored) {}
        }
        if (tts != null) tts.setSpeechRate(speed);
    }

    /**
     * v0.24 tap-a-cue jump, hardened: seek target clamped to the media
     * duration, playback (re)started, and the landing position verified
     * shortly after (cloud streams can silently ignore a seek while
     * buffering; retry once, then tell the user). Tapping before the
     * player is prepared queues the jump instead of dropping it, and
     * tapping with no player at all opens the item at that cue.
     */
    private void jumpCue(int idx) {
        if (cues.isEmpty()) return;
        idx = Math.max(0, Math.min(idx, cues.size() - 1));
        currentCue = idx;
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        if (cueList != null) cueList.smoothScrollToPosition(idx);
        if (currentItem != null && "sample".equals(currentItem.id)) {
            ttsPlaying = true;
            speakCue(idx);
            if (playBtn != null) playBtn.setText("⏸");
            return;
        }
        if (player != null && prepared) {
            seekToCueNow(idx, true);
        } else if (player != null) {
            pendingJumpCue = idx; // applied in onPrepared
            toast("正在打开媒体，马上跳到这一句…");
        } else if (currentItem != null) {
            pendingJumpCue = idx;
            openItem(currentItem, false);
        } else toast("先从列表打开一个材料");
    }

    /**
     * v0.37: exact cue seek. Audit showed tap index/target were right
     * and auto-play highlight matched, yet tapping played the next
     * sentence even with 350ms lead-in: MediaPlayer's MP3 time->byte
     * mapping (Xing TOC / bitrate estimate) lands late on VBR files
     * while getCurrentPosition reports the requested time. Local MP3
     * therefore restarts playback at the exact frame byte offset from
     * the scanned index; other media pause, seek, wait for
     * OnSeekComplete, then start (no start-before-seek race), with one
     * corrective re-seek if the reported landing is still late.
     */
    private void seekToCueNow(int idx, boolean verify) {
        if (idx < 0 || idx >= cues.size()) return;
        long prevEnd = idx > 0 ? cues.get(idx - 1).endMs : -1;
        long target = Core.cueSeekTargetMs(cues.get(idx).startMs, prevEnd, playerDurMs());
        lastJumpAtMs = System.currentTimeMillis();
        File mp3 = localMp3File();
        if (mp3 != null) {
            if (mp3Index != null && mp3Key(mp3).equals(mp3IndexKey)) {
                if (verify) recordSeekDiag(idx, target, "mp3帧偏移");
                restartAtByteOffset(mp3, target);
                return;
            }
            // index not built yet (just opened): build, then jump exact
            if (verify) recordSeekDiag(idx, target, "mp3建索引后偏移");
            final Core.Item it = currentItem;
            io.execute(() -> {
                Core.Mp3Index built = buildMp3IndexFromFile(mp3);
                ui.post(() -> {
                    if (currentItem != it || currentCue != idx) return;
                    if (built != null) {
                        mp3Index = built; mp3IndexKey = mp3Key(mp3);
                        restartAtByteOffset(mp3, target);
                    } else seekToMsExact(target, idx);
                });
            });
            return;
        }
        if (verify) recordSeekDiag(idx, target, "seek完成再播");
        seekToMsExact(target, idx);
    }

    private void recordSeekDiag(int idx, long target, String mode) {
        long cueStart = idx >= 0 && idx < cues.size() ? cues.get(idx).startMs : -1;
        lastSeekDiag = "点第" + (idx + 1) + "句 句首" + cueStart + "ms 目标"
            + target + "ms 方式:" + mode + " 点前位置" + playerPosMs() + "ms";
        prefs.edit().putString("last_seek_diag", lastSeekDiag).apply();
        final int cueIdx = idx;
        ui.postDelayed(() -> {
            if (currentCue != cueIdx) return;
            lastSeekDiag += " 700ms后位置" + playerPosMs() + "ms";
            prefs.edit().putString("last_seek_diag", lastSeekDiag).apply();
        }, 700);
    }

    /** Restart local MP3 playback at the exact frame at/before target. */
    private void restartAtByteOffset(File f, long targetMs) {
        if (mp3Index == null) { seekToMsExact(targetMs, currentCue); return; }
        int frame = mp3Index.frameForTime(Math.max(0, targetMs));
        long offset = mp3Index.offsets[frame];
        long frameTime = mp3Index.timesMs[frame];
        try {
            MediaPlayer mp = newPlayer();
            playBaseMs = frameTime;
            playFullDurMs = mp3Index.durationMs;
            offsetStream = new java.io.FileInputStream(f);
            mp.setDataSource(offsetStream.getFD(), offset, f.length() - offset);
            final Core.Item it = currentItem;
            configurePlayer(mp, 0, false, true, () -> {
                toast("精确跳转失败，改用普通播放");
                if (currentItem == it) playFile(f, targetMs, false, true);
            });
            mp.prepareAsync();
            if (playBtn != null) playBtn.setText("⏸");
            showFullscreenBtnTemporarily();
        } catch (Exception e) {
            toast("跳转失败：" + e.getMessage());
            playFile(f, targetMs, false, true);
        }
    }

    /** Non-MP3 / streaming seek: pause first, start on seek-complete. */
    private void seekToMsExact(long targetMs, int cueIdx) {
        if (player == null || !prepared) return;
        final long target = Math.max(0, targetMs);
        final int gen = ++seekGen;
        seekPendingGen = gen;
        try {
            if (player.isPlaying()) player.pause();
            player.setOnSeekCompleteListener(mp -> {
                if (gen != seekGen || player != mp) return;
                seekPendingGen = -1;
                try { mp.start(); } catch (Exception ignored) {}
                if (playBtn != null) playBtn.setText("⏸");
                verifySeekLanding(target, cueIdx, gen);
            });
            // seek within an offset-restarted stream is relative to base
            player.seekTo(Math.max(0, target - playBaseMs),
                android.media.MediaPlayer.SEEK_CLOSEST);
        } catch (Exception e) {
            toast("跳转失败：" + e.getMessage());
            return;
        }
        showFullscreenBtnTemporarily();
        // seek-complete may never fire while buffering: start anyway
        ui.postDelayed(() -> {
            if (gen != seekGen || seekPendingGen != gen
                    || player == null || !prepared) return;
            seekPendingGen = -1;
            try { player.start(); } catch (Exception ignored) {}
            if (playBtn != null) playBtn.setText("⏸");
            verifySeekLanding(target, cueIdx, gen);
        }, 1500);
    }

    private void verifySeekLanding(long target, int cueIdx, int gen) {
        ui.postDelayed(() -> {
            if (gen != seekGen || player == null || !prepared
                    || (cueIdx >= 0 && currentCue != cueIdx)) return;
            long pos = playerPosMs();
            long expected = target + Math.round(700 * speed);
            if (pos <= expected + 600) return;
            // landed late: one corrective seek by the observed error
            long corrected = Math.max(0, target - (pos - expected));
            recordSeekDiag(cueIdx, corrected, "纠偏seek");
            seekToMsExact(corrected, cueIdx);
        }, 700);
    }

    private void saveProgress() {
        if (Core.isPreviewItem(currentItem)) {
            // preview position lives only on the temp item, never persisted
            if (player != null && prepared) currentItem.lastPosMs = playerPosMs();
            return;
        }
        if (currentItem != null && player != null && prepared) {
            currentItem.lastPosMs = playerPosMs();
            saveItems();
        }
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            syncPlaybackService(); // v0.39 background notification state
            if (player != null && prepared && onPlayerScreen) {
                int pos = (int) playerPosMs();
                if (seek != null && !seeking) {
                    if (seek.getMax() != (int) playerDurMs())
                        seek.setMax((int) Math.max(1, playerDurMs()));
                    seek.setProgress(pos);
                }
                if (timeView != null) timeView.setText(timeText());
                if (System.currentTimeMillis() - lastSavePosAt > 3000 && player.isPlaying()) {
                    lastSavePosAt = System.currentTimeMillis();
                    saveProgress();
                }
                // chapter loop
                if (chapterLoop >= 0 && chapterLoop < chapters.size() && player.isPlaying()
                        && pos >= chapters.get(chapterLoop).endMs) {
                    lastJumpAtMs = System.currentTimeMillis();
                    seekToCueNow(chapters.get(chapterLoop).fromCue, false);
                } else if (loopOne && currentCue >= 0 && currentCue < cues.size()
                        && pos >= cues.get(currentCue).endMs && player.isPlaying()) {
                    lastJumpAtMs = System.currentTimeMillis();
                    seekToCueNow(currentCue, false);
                } else {
                    int idx = -1;
                    for (int i = 0; i < cues.size(); i++)
                        if (pos >= cues.get(i).startMs - Core.CUE_SEEK_LEAD_MS
                                && pos < cues.get(i).endMs) { idx = i; break; }
                    // just tapped a cue: lead-in silence must not flip
                    // the highlight back to the previous sentence
                    if (System.currentTimeMillis() - lastJumpAtMs < 1200) idx = currentCue;
                    if (idx >= 0 && idx != currentCue) {
                        currentCue = idx;
                        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                        if (cueList != null) cueList.smoothScrollToPosition(idx);
                    }
                }
            }
            ui.postDelayed(this, 300);
        }
    };

    // ---------- chapters ----------
    private void showChapters() {
        if (cues.isEmpty()) { toast("先有字幕才能拆分章节"); return; }
        new AlertDialog.Builder(this).setTitle("章节拆分")
            .setItems(new String[]{"每 10 句一章", "每 20 句一章", "每 1 分钟一章", "每 3 分钟一章",
                    chapterLoop >= 0 ? "关闭章节循环" : "章节循环（先选章节）"}, (d, which) -> {
                if (which == 0) chapters = Core.splitByCount(cues, 10);
                else if (which == 1) chapters = Core.splitByCount(cues, 20);
                else if (which == 2) chapters = Core.splitByMinutes(cues, 1);
                else if (which == 3) chapters = Core.splitByMinutes(cues, 3);
                else { chapterLoop = -1; toast("章节循环已关闭"); return; }
                showChapterList();
            }).show();
    }
    private void showChapterList() {
        String[] labels = new String[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            Core.Chapter ch = chapters.get(i);
            labels[i] = ch.label() + "（第" + (ch.fromCue + 1) + "–" + (ch.toCue + 1) + "句）"
                + (chapterLoop == i ? " · 循环中" : "");
        }
        new AlertDialog.Builder(this).setTitle("章节（点按跳转，长按菜单选循环）")
            .setItems(labels, (d, which) -> {
                jumpCue(chapters.get(which).fromCue);
                new AlertDialog.Builder(this).setTitle(chapters.get(which).label())
                    .setItems(new String[]{"只播放本章一遍", "循环播放本章"}, (d2, w2) -> {
                        chapterLoop = w2 == 1 ? which : -1;
                        toast(w2 == 1 ? "章节循环已开" : "播放本章");
                    }).show();
            }).show();
    }

    /** Preview episodes must be imported before subtitles/download stick. */
    private void promptImportPreview(String feature) {
        new AlertDialog.Builder(this).setTitle(feature)
            .setMessage("这一集还在试听、没有导入材料库，字幕和进度没地方保存。\n\n"
                + "先导入到分类「" + (currentItem == null ? "播客" : currentItem.group)
                + "」，再生成字幕精听。")
            .setPositiveButton("导入到材料库", (d, w) -> {
                importPreviewingEpisode();
                buildPlayerScreen();
            })
            .setNegativeButton("继续试听", null).show();
    }

    private void showPlayerMenu() {
        if (Core.isPreviewItem(currentItem)) {
            new AlertDialog.Builder(this).setTitle("播客试听")
                .setItems(new String[]{
                    loopOne ? "关闭单句循环" : "开启单句循环",
                    "导入到材料库",
                    "导入并下载到本地（离线/AI字幕）",
                    "返回播客单集列表",
                    "设置",
                    "使用说明"}, (d, which) -> {
                    if (which == 0) {
                        loopOne = !loopOne;
                        toast(loopOne ? "单句循环已开" : "单句循环已关");
                    } else if (which == 1) {
                        importPreviewingEpisode();
                        buildPlayerScreen();
                    } else if (which == 2) {
                        importPreviewingEpisode();
                        if (!Core.isPreviewItem(currentItem))
                            downloadStreamItem(currentItem, true);
                    } else if (which == 3) leavePlayer();
                    else if (which == 4) showSettings();
                    else showHelp();
                }).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("更多")
            .setItems(new String[]{
                loopOne ? "关闭单句循环" : "开启单句循环",
                "提取内嵌字幕（视频自带字幕轨）",
                "离线生成字幕（本地·免费）",
                "生成译文（AI 翻译缺失句）",
                "重新翻译全部（清除旧译文）",
                "清除译文（只清中文，保留英文）",
                "清除字幕内容（英+中，清屏）",
                "重新断句（一句一段）",
                "导入英文字幕",
                "导入中文译文字幕",
                "生词本",
                "设置",
                "使用说明",
                currentItem != null && (currentItem.isCloud() || currentItem.isStream())
                        && !currentItem.downloaded
                    ? "下载到本地（离线/AI字幕）" : "已下载到本地"}, (d, which) -> {
                if (which == 0) { loopOne = !loopOne; toast(loopOne ? "单句循环已开" : "单句循环已关"); }
                else if (which == 1) {
                    if (currentItem != null && isVideoItem(currentItem)) {
                        toast("正在读取视频内嵌字幕…");
                        maybeExtractEmbedded(currentItem, true);
                    } else toast("当前材料不是视频，没有内嵌字幕轨");
                }
                else if (which == 2) runOfflineTranscription();
                else if (which == 3) runAiTranslate();
                else if (which == 4) confirmRetranslateAll();
                else if (which == 5) confirmClearTranslations();
                else if (which == 6) {
                    if (currentItem == null) toast("先打开一篇材料");
                    else if (!hasSavedSubtitles(currentItem))
                        toast("这篇还没有已保存的字幕，不用清除");
                    else {
                        Set<String> one = new HashSet<>();
                        one.add(currentItem.id);
                        confirmClearSubtitles(one);
                    }
                }
                else if (which == 7) confirmResegment();
                else if (which == 8) pickFile(REQ_SUB_EN, new String[]{"*/*"});
                else if (which == 9) pickFile(REQ_SUB_ZH, new String[]{"*/*"});
                else if (which == 10) showVocab();
                else if (which == 11) showSettings();
                else if (which == 12) showHelp();
                else if (currentItem != null && currentItem.isStream()
                        && !currentItem.isCloud() && !currentItem.downloaded)
                    downloadStreamItem(currentItem, true);
                else if (currentItem != null && currentItem.isCloud() && !currentItem.downloaded)
                    downloadCloudItem(currentItem, true);
                else toast("这个材料已经在手机上了");
            }).show();
    }
    /** v0.16: clear current material's translations (English cues kept). */
    private void confirmClearTranslations() {
        if (currentItem == null || cues.isEmpty()) { toast("先导入或生成英文字幕"); return; }
        if ("sample".equals(currentItem.id)) { toast("示例对话的译文不用清除"); return; }
        int have = cues.size() - Core.missingTranslationIndexes(cues).size();
        if (have == 0) { toast("这篇还没有译文，不用清除"); return; }
        new AlertDialog.Builder(this).setTitle("清除译文")
            .setMessage("清除这篇材料全部 " + have + " 句中文译文？英文字幕和时间轴保留，"
                + "清除后可点「AI译文」重新生成。此操作不可恢复。")
            .setPositiveButton("清除译文", (d, w) -> {
                int n = clearTranslationsNow();
                toast("已清除 " + n + " 句译文，点「AI译文」可重新生成");
            })
            .setNegativeButton("取消", null).show();
    }

    /** v0.16: clear all translations, then immediately re-translate with current AI config. */
    private void confirmRetranslateAll() {
        if (currentItem == null || cues.isEmpty()) { toast("先导入或生成英文字幕"); return; }
        if ("sample".equals(currentItem.id)) { toast("示例对话不用重新翻译"); return; }
        // check config BEFORE clearing, so a missing Key/model never wipes translations
        if (translateSourceOffline()) {
            if (!requireMtModel("重新翻译")) return;
        } else if (!requireAiKey("重新翻译")) return;
        if (!translateSourceOffline()
                && prefs.getString("ai_chat_model", "").trim().isEmpty()) {
            new AlertDialog.Builder(this).setTitle("重新翻译全部")
                .setMessage("还没填对话模型。去「设置」点服务商预设（如硅基流动国内直连）或手动填对话模型后再重新翻译，旧译文不会被清掉。")
                .setPositiveButton("去设置", (d, w) -> showSettings())
                .setNegativeButton("取消", null).show();
            return;
        }
        int have = cues.size() - Core.missingTranslationIndexes(cues).size();
        new AlertDialog.Builder(this).setTitle("重新翻译全部")
            .setMessage("先清除这篇全部 " + have + " 句旧译文，再按当前"
                + translateSourceLabel() + "逐句重新翻译"
                + cues.size() + " 句？英文字幕保留，生成过程可取消（已完成部分保留）。")
            .setPositiveButton("清除并重新翻译", (d, w) -> {
                clearTranslationsNow();
                startAiTranslate();
            })
            .setNegativeButton("取消", null).show();
    }

    /** Clear translations in memory + zh subtitle file + sentence cache. Returns count. */
    private int clearTranslationsNow() {
        int n = Core.clearTranslations(cues);
        SharedPreferences.Editor ed = prefs.edit();
        for (Core.Cue q : cues) ed.remove(Core.sentenceCacheKey(q.text));
        ed.apply();
        saveCuesForItem(); // zh list now empty -> stale .zh.srt deleted by saveCuesForItem
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        return n;
    }

    /** v0.15: re-segment current subtitles into one sentence per cue. */
    private void confirmResegment() {
        if (currentItem == null || cues.isEmpty()) { toast("先导入或生成英文字幕"); return; }
        if ("sample".equals(currentItem.id)) { toast("示例对话不用重新断句"); return; }
        new AlertDialog.Builder(this).setTitle("重新断句（一句一段）")
            .setMessage("把当前 " + cues.size() + " 段字幕重新断成一句一段：长段按句子/从句切分，"
                + "过短的碎片（如 Yeah.）合并到上一句，时间轴按词数重新分配。\n\n"
                + "没有被切分的句子译文会保留；被切分句子的译文无法逐句对应，会被清除，"
                + "之后点「AI译文」即可按新句补齐。此操作不可恢复。")
            .setPositiveButton("重新断句", (d, w) -> runResegment())
            .setNegativeButton("取消", null).show();
    }

    private void runResegment() {
        final Core.Item it = currentItem;
        final List<Core.Cue> before = cues;
        if (it == null || before.isEmpty()) return;
        boolean smart = prefs.getBoolean("ai_smart_segment", true);
        boolean useLlm = smart && Core.needsPunctuation(before)
            && !prefs.getString("ai_key", "").isEmpty()
            && !prefs.getString("ai_chat_model", "").trim().isEmpty();
        if (!useLlm) {
            applyResegment(it, before, Core.resegmentCues(before), false);
            return;
        }
        resegmentCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("重新断句");
        pd.setMessage("正在断句（补标点）…");
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> resegmentCancelled = true);
        pd.show();
        io.execute(() -> {
            List<Core.Cue> punctuated = null;
            try {
                punctuated = punctuateCues(before, pd, () -> resegmentCancelled);
            } catch (Exception ignored) {}
            final List<Core.Cue> result = punctuated;
            ui.post(() -> {
                pd.dismiss();
                if (resegmentCancelled) { toast("已取消重新断句，原字幕未改动"); return; }
                if (currentItem != it || cues != before) return;
                if (result == null || result.isEmpty()) {
                    // degrade to word-count segmentation, keep the transcript
                    applyResegment(it, before, Core.resegmentCues(before), true);
                } else {
                    Core.ResegmentResult r = new Core.ResegmentResult();
                    r.cues = result;
                    r.splitCues = 1;
                    for (Core.Cue q : before)
                        if (q.translation != null && !q.translation.trim().isEmpty())
                            r.clearedTranslations++;
                    applyResegment(it, before, r, false);
                }
            });
        });
    }

    private void applyResegment(Core.Item it, List<Core.Cue> before,
            Core.ResegmentResult r, boolean degraded) {
        if (r.cues.isEmpty()) { toast("断句失败，原字幕未改动"); return; }
        boolean unchanged = r.cues.size() == before.size() && r.splitCues == 0
            && r.mergedCues == 0;
        if (unchanged) { toast("已经是一句一段了，不用重新断句"); return; }
        cues = r.cues;
        currentCue = -1;
        saveCuesForItem(it, cues);
        if (statsView != null) statsView.setText(statsText());
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        String msg = "已重新断句：" + before.size() + " 段 → " + cues.size() + " 句";
        if (degraded) msg += "（智能断句未成功，已按词数切分）";
        if (r.clearedTranslations > 0)
            msg += "；" + r.clearedTranslations + " 句译文需重新生成，点「AI译文」补齐";
        toast(msg);
    }

    /**
     * LLM punctuation pass for unpunctuated transcripts: chunk the text,
     * ask the chat model to add punctuation one sentence per line, validate
     * word preservation per chunk, then map sentences back onto the
     * original timeline. Returns null on cancel/failure (caller degrades).
     * Blocking; io thread only.
     */
    private List<Core.Cue> punctuateCues(List<Core.Cue> original, ProgressDialog pd,
            java.util.function.BooleanSupplier cancelled) throws Exception {
        String model = prefs.getString("ai_chat_model", "").trim();
        if (model.isEmpty() || prefs.getString("ai_key", "").isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (Core.Cue q : original) sb.append(q.text).append(' ');
        List<String> chunks = Core.chunkTextByWords(sb.toString(), 500);
        List<String> sentences = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            if (cancelled.getAsBoolean()) return null;
            final int shown = i + 1;
            ui.post(() -> {
                if (pd != null && pd.isShowing())
                    pd.setMessage("正在断句（补标点 " + shown + "/" + chunks.size() + "）…");
            });
            String content = chatOnce(model, Core.punctuateSystem(),
                Core.punctuateUser(chunks.get(i)), pd, cancelled);
            if (content == null || cancelled.getAsBoolean()) return null;
            if (content.startsWith("接口错误：")) return null;
            List<String> parsed = Core.parsePunctuatedLines(content, chunks.get(i));
            if (parsed.isEmpty()) return null;
            sentences.addAll(parsed);
        }
        if (sentences.isEmpty()) return null;
        List<Core.Cue> mapped = Core.mapSentencesToTimeline(sentences, original);
        return mapped.isEmpty() ? null : mapped;
    }

    private void showSubtitleImportMenu() {
        if (Core.isPreviewItem(currentItem)) { promptImportPreview("导入字幕"); return; }
        new AlertDialog.Builder(this).setTitle("导入字幕")
            .setItems(new String[]{"英文字幕 SRT/VTT/LRC", "中文译文字幕 SRT/VTT/LRC"}, (d, which) ->
                pickFile(which == 0 ? REQ_SUB_EN : REQ_SUB_ZH, new String[]{"*/*"}))
            .show();
    }

    // ---------- v0.25: vocab book, panorama word card, SRS training ----------
    // Replaces the old popup flashcard: full-screen vocab list, a rich
    // per-word panorama page (AI card content cached locally, keyword
    // image with gradient fallback), SM-2 forgetting-curve scheduling and
    // four practice modes (flip / choice / spelling / cloze).
    private List<Core.VocabEntry> vocabEntries; // lazy-loaded cache
    private int vocabScreen = 0; // 0 none 1 list 2 detail 3 hub 4 study 5 summary
    private String detailWord = "";
    private long pendingJumpMs = -1; // jump back to a word's source cue

    // study session state
    private int studyMode = 0; // 0 flip 1 choice 2 spelling 3 cloze
    private boolean studyDueOnly = true;
    private List<Core.VocabEntry> studyQueue = new ArrayList<>();
    private int studyIdx = 0, studyCorrect = 0;
    private final List<Core.VocabEntry> studyWrong = new ArrayList<>();
    private boolean studyPracticeOnly = false; // wrong-word redo: no SRS change
    private boolean studyAnswered = false;

    private List<Core.VocabEntry> vocabEntries() {
        if (vocabEntries != null) return vocabEntries;
        vocabEntries = Core.vocabFromJson(prefs.getString("vocab_entries_json", ""));
        if (vocabEntries.isEmpty()) {
            // migrate the legacy bare word set (+ known/unknown tallies)
            List<String> legacy = vocabList();
            if (!legacy.isEmpty()) {
                long now = System.currentTimeMillis();
                vocabEntries = Core.migrateLegacyVocab(legacy, now);
                for (Core.VocabEntry e : vocabEntries) {
                    e.correct = prefs.getInt("known_" + e.word, 0);
                    e.wrong = prefs.getInt("unknown_" + e.word, 0);
                }
                saveVocabEntries();
            }
        }
        return vocabEntries;
    }
    private void saveVocabEntries() {
        if (vocabEntries == null) return;
        Set<String> set = new HashSet<>();
        for (Core.VocabEntry e : vocabEntries) set.add(e.word);
        prefs.edit()
            .putString("vocab_entries_json", Core.vocabToJson(vocabEntries))
            .putStringSet("vocab", set) // keep underline lookup in sync
            .apply();
    }
    private Core.VocabEntry findEntry(String word) {
        for (Core.VocabEntry e : vocabEntries())
            if (e.word.equalsIgnoreCase(word)) return e;
        return null;
    }

    private void addVocab(String word) { addVocab(word, null); }
    private void addVocab(String word, Core.Cue cue) {
        String w = word.trim().toLowerCase(Locale.US);
        Core.VocabEntry e = findEntry(w);
        boolean isNew = e == null;
        if (isNew) {
            e = new Core.VocabEntry();
            e.word = w;
            e.addedMs = System.currentTimeMillis();
            e.dueMs = e.addedMs; // learn it today
            vocabEntries().add(0, e);
        }
        if (cue != null) {
            e.sentence = cue.text;
            e.sentenceZh = cue.translation;
            e.cueStartMs = cue.startMs;
            if (currentItem != null) {
                e.sourceItemId = currentItem.id;
                e.sourceTitle = currentItem.title;
            }
            // seed the card from the tap-word cache when already fetched
            if (!e.hasCard()) {
                String cached = prefs.getString(
                    Core.translationCacheKey(word, cue.text), "");
                if (!cached.isEmpty())
                    Core.applyWordCard(e, Core.parseWordCard(cached));
            }
        }
        saveVocabEntries();
        toast(isNew ? "已收藏：" + w + "（生词本可查看全景卡片）" : "已更新收藏：" + w);
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
    }
    private List<String> vocabList() {
        List<String> list = new ArrayList<>(prefs.getStringSet("vocab", new HashSet<>()));
        Collections.sort(list);
        return list;
    }

    // ----- shared sub-screen scaffolding -----
    private LinearLayout subScreenRoot(String title, Runnable back) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        LinearLayout head = row();
        head.setPadding(dp(6), dp(10), dp(16), dp(6));
        TextView backBtn = tv("‹", 30, BLUE);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        backBtn.setOnClickListener(v -> back.run());
        pressable(backBtn);
        head.addView(backBtn);
        TextView t = tv(title, 21, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(t);
        root.addView(head);
        return root;
    }
    private Button primaryBtn(String label, View.OnClickListener l) {
        Button b = btn(label, l);
        b.setBackground(rounded(BLUE, 14));
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(15.5f);
        b.setPadding(dp(10), dp(12), dp(10), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(6), dp(16), dp(6));
        b.setLayoutParams(lp);
        return b;
    }
    private Button softBtn(String label, int bg, int fg, View.OnClickListener l) {
        Button b = btn(label, l);
        b.setBackground(rounded(bg, 14));
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(15);
        b.setPadding(dp(8), dp(11), dp(8), dp(11));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setLayoutParams(lp);
        return b;
    }
    private int masteryColor(int pct) {
        return pct >= 80 ? Color.parseColor("#10B981")
            : pct >= 50 ? Color.parseColor("#0EA5E9")
            : pct >= 25 ? ORANGE : Color.parseColor("#EC4899");
    }
    /** Thin mastery progress bar (track + filled portion). */
    private View masteryBar(int pct, int heightDp) {
        FrameLayout track = new FrameLayout(this);
        track.setBackground(rounded(LINE, heightDp));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.setMargins(0, dp(6), 0, dp(2));
        track.setLayoutParams(lp);
        if (pct > 0) {
            View fill = new View(this);
            fill.setBackground(rounded(masteryColor(pct), heightDp));
            track.addView(fill, new FrameLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT));
            track.post(() -> {
                int w = track.getWidth() * Math.min(100, pct) / 100;
                fill.setLayoutParams(new FrameLayout.LayoutParams(
                    Math.max(dp(heightDp), w), ViewGroup.LayoutParams.MATCH_PARENT));
            });
        }
        return track;
    }
    /** Gradient hero block for a word (image overlays it when fetched). */
    private FrameLayout wordHero(Core.VocabEntry e, int heightDp, boolean big) {
        FrameLayout hero = new FrameLayout(this);
        int[] pair = COVER_COLORS[Core.coverColorIndex(e.word, COVER_COLORS.length)];
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, pair);
        g.setCornerRadius(dp(18));
        hero.setBackground(g);
        hero.setClipToOutline(true);
        hero.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(18));
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.setMargins(dp(16), dp(8), dp(16), dp(8));
        hero.setLayoutParams(lp);
        // keyword image (cached); gradient stays as the offline fallback
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(img, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadWordImage(e, img);
        // dark scrim at the bottom so the word stays readable over photos
        View scrim = new View(this);
        GradientDrawable sg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.TRANSPARENT, Color.argb(165, 15, 18, 38)});
        sg.setCornerRadius(dp(18));
        scrim.setBackground(sg);
        hero.addView(scrim, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.BOTTOM | Gravity.START);
        texts.setPadding(dp(18), dp(12), dp(18), dp(14));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        texts.setLayoutParams(tlp);
        TextView w = tv(e.word, big ? 38 : 30, Color.WHITE);
        w.setTypeface(Typeface.DEFAULT_BOLD);
        w.setShadowLayer(6, 0, 2, Color.argb(120, 0, 0, 0));
        texts.addView(w);
        String sub = (e.phoneticUs.isEmpty() ? e.phoneticUk : "美 " + e.phoneticUs)
            + (e.pos.isEmpty() ? "" : "  ·  " + e.pos);
        if (!sub.trim().isEmpty()) {
            TextView s = tv(sub, 14.5f, Color.argb(235, 255, 255, 255));
            s.setShadowLayer(4, 0, 1, Color.argb(120, 0, 0, 0));
            texts.addView(s);
        }
        hero.addView(texts);
        // speak button, top-right, tap-only (no auto-pronounce)
        Button speak = btn("🔊", null);
        speak.setTextSize(17);
        speak.setBackground(rounded(Color.argb(210, 255, 255, 255), 22));
        speak.setTextColor(BLUE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(46), dp(46));
        blp.gravity = Gravity.TOP | Gravity.END;
        blp.setMargins(0, dp(12), dp(12), 0);
        speak.setLayoutParams(blp);
        speak.setOnClickListener(v -> speakEnglish(e.word, speak));
        hero.addView(speak);
        return hero;
    }
    private File wordImageFile(String word) {
        File d = new File(getFilesDir(), "wordimg");
        d.mkdirs();
        return new File(d, word.replaceAll("[^A-Za-z0-9_-]", "_") + ".jpg");
    }
    /**
     * Keyword image from LoremFlickr (free, no key), cached on disk.
     * Any failure (offline / blocked / slow) silently keeps the gradient
     * cover, so the card is never blank.
     */
    private void loadWordImage(Core.VocabEntry e, ImageView img) {
        File f = wordImageFile(e.word);
        if (f.exists() && f.length() > 5000) {
            Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (bm != null) { img.setImageBitmap(bm); return; }
        }
        String kw = e.imageKeyword.isEmpty() ? e.word : e.imageKeyword;
        String url = "https://loremflickr.com/800/500/"
            + Uri.encode(kw.trim().replace(' ', ','));
        io.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(9000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0");
                if (c.getResponseCode() != 200) return;
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        if (bos.size() > 2_500_000) return; // too big, skip
                    }
                }
                byte[] data = bos.toByteArray();
                if (data.length < 5000) return;
                Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bm == null) return;
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(data);
                } catch (Exception ignored) {}
                ui.post(() -> { if (img.isAttachedToWindow()) img.setImageBitmap(bm); });
            } catch (Exception ignored) { /* gradient fallback stays */ }
        });
    }

    // ---------- v0.42: podcasts (Apple search + RSS, preview/import) ----------
    // Replaces v0.41 free materials at the user's request. Episodes
    // already imported then (e.g. BBC) are ordinary stream items and
    // keep playing from the library; only the discovery UI changed.
    private String podQuery = "";
    private String podEpisodeQuery = "";
    private boolean podLoading = false;
    private String podError = "";
    private List<Core.Podcast> podResults = new ArrayList<>();
    private Core.Podcast podCurrent = null; // null: search screen
    private List<Core.Episode> podEpisodes = new ArrayList<>();
    private final Set<String> podSelected = new HashSet<>();
    private int podGen = 0;
    private boolean podScreen = false;
    private boolean previewReturnToPodcast = false;
    private TextView podSelView;
    private static final int POD_EPISODE_RENDER_CAP = 200;

    /** Home banner card under the quick grid (keeps the 3x2 grid intact). */
    private View podcastBanner() {
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = tv("♪", 21, Color.parseColor("#0E7490"));
        icon.setTypeface(Typeface.DEFAULT_BOLD);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(rounded(Color.parseColor("#E0F5FA"), 14));
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        c.addView(icon);
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(14), 0, dp(8), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv("播客", 16, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        mid.addView(t);
        mid.addView(tv("搜索英语播客 · 点单集直接试听 · 可导入材料库", 12, GRAY));
        c.addView(mid);
        c.addView(tv("›", 22, GRAY));
        c.setOnClickListener(v -> showPodcasts());
        pressable(c);
        return c;
    }

    private void showPodcasts() {
        onPlayerScreen = false;
        podScreen = true;
        LinearLayout root = subScreenRoot("播客", () -> {
            if (podCurrent != null) {
                podCurrent = null; podSelected.clear(); showPodcasts();
            } else { podScreen = false; buildMainScreen(0); }
        });
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        if (podCurrent == null) buildPodcastSearch(body);
        else buildPodcastEpisodes(body);
        ScrollView sv = scrollOf(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(sv);
        if (podCurrent != null) {
            LinearLayout bar = row();
            bar.setPadding(dp(16), dp(8), dp(16), dp(10));
            bar.setBackgroundColor(Color.WHITE);
            podSelView = tv("已选 " + podSelected.size() + " 集", 14, GRAY);
            podSelView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            bar.addView(podSelView);
            Button imp = toolBtn("导入所选", v -> importSelectedPodcast());
            imp.setTextColor(Color.WHITE);
            imp.setTypeface(Typeface.DEFAULT_BOLD);
            imp.setBackground(rounded(BLUE, 12));
            imp.setPadding(dp(18), dp(10), dp(18), dp(10));
            bar.addView(imp);
            root.addView(bar);
        }
        if (currentItem != null) root.addView(miniPlayerBar());
        setContentView(root);
    }

    private void buildPodcastSearch(LinearLayout body) {
        // search row (Apple iTunes podcast search, no key)
        LinearLayout searchCard = card();
        searchCard.setOrientation(LinearLayout.HORIZONTAL);
        searchCard.setGravity(Gravity.CENTER_VERTICAL);
        searchCard.setPadding(dp(14), dp(2), dp(6), dp(2));
        final EditText search = new EditText(this);
        search.setHint("搜播客，如 BBC / English learning");
        search.setText(podQuery);
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Runnable doSearch = () -> {
            String q = search.getText().toString().trim();
            if (q.isEmpty()) { toast("先输入播客名或关键词"); return; }
            podQuery = q;
            loadPodcastSearch(q);
        };
        search.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch.run(); return true; }
            return false;
        });
        searchCard.addView(search);
        Button go = toolBtn("搜索", v -> doSearch.run());
        go.setTextColor(BLUE);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        searchCard.addView(go);
        body.addView(searchCard);

        // preset English-learning searches, wrapped two per row
        TextView presetTitle = tv("英语学习播客快捷搜索", 13, GRAY);
        presetTitle.setPadding(dp(16), dp(8), dp(16), dp(2));
        body.addView(presetTitle);
        for (int i = 0; i < Core.PODCAST_QUICK_SEARCHES.length; i += 2) {
            LinearLayout r = row();
            r.setPadding(dp(12), 0, dp(12), 0);
            for (int j = i; j < Math.min(i + 2, Core.PODCAST_QUICK_SEARCHES.length); j++) {
                final String term = Core.PODCAST_QUICK_SEARCHES[j];
                TextView t = chip(term, term.equals(podQuery), v -> {
                    podQuery = term;
                    loadPodcastSearch(term);
                });
                t.setSingleLine(true);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                t.setTextSize(12.5f);
                t.setPadding(dp(6), dp(7), dp(6), dp(7));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                clp.setMargins(dp(4), dp(4), dp(4), dp(4));
                t.setLayoutParams(clp);
                r.addView(t);
            }
            body.addView(r);
        }

        // paste an RSS subscription URL
        LinearLayout rssCard = card();
        rssCard.setOrientation(LinearLayout.HORIZONTAL);
        rssCard.setGravity(Gravity.CENTER_VERTICAL);
        rssCard.setPadding(dp(14), dp(2), dp(6), dp(2));
        final EditText rss = new EditText(this);
        rss.setHint("粘贴 RSS 订阅链接");
        rss.setSingleLine(true);
        rss.setBackgroundColor(Color.TRANSPARENT);
        rss.setImeOptions(EditorInfo.IME_ACTION_GO);
        rss.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Runnable openRss = () -> {
            String url = Core.normalizeFeedUrlInput(rss.getText().toString());
            if (url.isEmpty()) {
                toast("没认出 RSS 链接，粘贴完整的 https://… 订阅地址试试");
                return;
            }
            Core.Podcast pc = new Core.Podcast();
            pc.feedUrl = url;
            pc.name = "RSS 订阅";
            openPodcast(pc);
        };
        rss.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) { openRss.run(); return true; }
            return false;
        });
        rssCard.addView(rss);
        Button paste = toolBtn("粘贴", v -> {
            try {
                ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()
                        && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence text = cm.getPrimaryClip().getItemAt(0)
                        .coerceToText(this);
                    if (text != null) rss.setText(text.toString().trim());
                }
            } catch (Exception ignored) {}
        });
        paste.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rssCard.addView(paste);
        Button open = toolBtn("打开订阅", v -> openRss.run());
        open.setTextColor(BLUE);
        open.setTypeface(Typeface.DEFAULT_BOLD);
        open.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rssCard.addView(open);
        body.addView(rssCard);

        if (podLoading) {
            LinearLayout c = card();
            c.addView(tv("⏳ 正在搜索播客…", 15, GRAY));
            body.addView(c);
        } else if (!podError.isEmpty()) {
            body.addView(podcastErrorCard(() -> {
                if (!podQuery.isEmpty()) loadPodcastSearch(podQuery);
                else { podError = ""; showPodcasts(); }
            }));
        } else if (podResults.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv(podQuery.isEmpty()
                ? "点上方快捷词，或搜索播客名；也可以粘贴 RSS 订阅链接。\n"
                    + "进播客后点任意单集直接试听（不入库），勾选可导入材料库精听。"
                : "没搜到「" + podQuery + "」，换个关键词试试。", 14, GRAY));
            body.addView(c);
        }
        for (Core.Podcast pc : podResults) body.addView(podcastRow(pc));
    }

    private View podcastErrorCard(Runnable retry) {
        LinearLayout c = card();
        c.addView(tv(podError, 14, Color.parseColor("#B3261E")));
        Button b = toolBtn("重试", v -> retry.run());
        b.setTextColor(BLUE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(b);
        return c;
    }

    private View podcastRow(Core.Podcast pc) {
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.addView(materialCoverView(pc.artworkUrl, pc.name, 56));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv(pc.name, 15, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMaxLines(2);
        mid.addView(t);
        StringBuilder meta = new StringBuilder();
        if (!pc.author.isEmpty()) meta.append(pc.author);
        if (!pc.genre.isEmpty()) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(pc.genre);
        }
        if (pc.episodeCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append("共 ").append(pc.episodeCount).append(" 集");
        }
        if (meta.length() > 0) {
            TextView m = tv(meta.toString(), 12, GRAY);
            m.setMaxLines(1);
            m.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(m);
        }
        c.addView(mid);
        c.addView(tv("›", 22, GRAY));
        c.setOnClickListener(v -> openPodcast(pc));
        pressable(c);
        return c;
    }

    private void buildPodcastEpisodes(LinearLayout body) {
        Core.Podcast pc = podCurrent;
        LinearLayout head = card();
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(materialCoverView(pc.artworkUrl, pc.name, 52));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv(pc.name, 16, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMaxLines(2);
        mid.addView(t);
        mid.addView(tv((pc.author.isEmpty() ? "" : pc.author + " · ")
            + "共 " + podEpisodes.size() + " 集 · 点单集试听，勾选导入", 12, GRAY));
        head.addView(mid);
        TextView back = tv("‹ 返回搜索", 14, BLUE);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setOnClickListener(v -> {
            podCurrent = null; podSelected.clear(); showPodcasts();
        });
        pressable(back);
        head.addView(back);
        body.addView(head);

        // filter episodes by title (local, no network)
        LinearLayout filterCard = card();
        filterCard.setOrientation(LinearLayout.HORIZONTAL);
        filterCard.setGravity(Gravity.CENTER_VERTICAL);
        filterCard.setPadding(dp(14), dp(2), dp(6), dp(2));
        final EditText filter = new EditText(this);
        filter.setHint("按标题过滤单集");
        filter.setText(podEpisodeQuery);
        filter.setSingleLine(true);
        filter.setBackgroundColor(Color.TRANSPARENT);
        filter.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        filter.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Runnable doFilter = () -> {
            podEpisodeQuery = filter.getText().toString().trim();
            showPodcasts();
        };
        filter.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doFilter.run(); return true; }
            return false;
        });
        filterCard.addView(filter);
        Button go = toolBtn("过滤", v -> doFilter.run());
        go.setTextColor(BLUE);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        filterCard.addView(go);
        body.addView(filterCard);

        if (podLoading) {
            LinearLayout c = card();
            c.addView(tv("⏳ 正在加载单集…", 15, GRAY));
            body.addView(c);
            return;
        }
        if (!podError.isEmpty()) {
            body.addView(podcastErrorCard(() -> openPodcast(pc)));
            return;
        }
        List<Core.Episode> eps = Core.filterEpisodes(podEpisodes, podEpisodeQuery);
        if (eps.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv(podEpisodeQuery.isEmpty()
                ? "这个播客暂时没有可播放的单集。"
                : "没有符合「" + podEpisodeQuery + "」的单集。", 14, GRAY));
            body.addView(c);
            return;
        }
        int shown = Math.min(eps.size(), POD_EPISODE_RENDER_CAP);
        for (int i = 0; i < shown; i++) body.addView(episodeRow(pc, eps.get(i)));
        if (eps.size() > shown) {
            TextView more = tv("共 " + eps.size() + " 集，先显示前 " + shown
                + " 集，用上方过滤找更早的单集。", 12, GRAY);
            more.setGravity(Gravity.CENTER);
            more.setPadding(dp(16), dp(10), dp(16), dp(10));
            body.addView(more);
        }
    }

    private void loadPodcastSearch(String term) {
        final int gen = ++podGen;
        podLoading = true;
        podError = "";
        showPodcasts();
        io.execute(() -> {
            try {
                String json = httpGet(Core.itunesSearchUrl(term));
                List<Core.Podcast> done = Core.parseItunesPodcasts(json);
                ui.post(() -> {
                    if (gen != podGen) return;
                    podLoading = false;
                    podResults = done;
                    if (podScreen && podCurrent == null) showPodcasts();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (gen != podGen) return;
                    podLoading = false;
                    podResults = new ArrayList<>();
                    podError = Core.podcastNetError("搜索播客",
                        e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage());
                    if (podScreen && podCurrent == null) showPodcasts();
                });
            }
        });
    }

    private void openPodcast(Core.Podcast pc) {
        podCurrent = pc;
        podSelected.clear();
        podEpisodeQuery = "";
        podEpisodes = new ArrayList<>();
        final int gen = ++podGen;
        podLoading = true;
        podError = "";
        showPodcasts();
        io.execute(() -> {
            try {
                String xml = httpGet(pc.feedUrl);
                Core.Feed feed = Core.parseRssFeed(xml);
                List<Core.Episode> eps = new ArrayList<>();
                for (Core.Episode e : feed.episodes) if (e.isAudio()) eps.add(e);
                if (eps.isEmpty())
                    throw new Exception("这个订阅里没有可播放的单集（可能不是播客 RSS）");
                ui.post(() -> {
                    if (gen != podGen) return;
                    podLoading = false;
                    // RSS paste: adopt the feed's own title/author/cover
                    if (!feed.title.isEmpty()
                            && ("RSS 订阅".equals(pc.name) || pc.name.isEmpty()))
                        pc.name = feed.title;
                    if (pc.author.isEmpty()) pc.author = feed.author;
                    if (pc.artworkUrl.isEmpty()) pc.artworkUrl = feed.coverUrl;
                    podEpisodes = eps;
                    if (podScreen && podCurrent == pc) showPodcasts();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (gen != podGen) return;
                    podLoading = false;
                    podError = Core.podcastNetError("加载单集",
                        e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage());
                    if (podScreen && podCurrent == pc) showPodcasts();
                });
            }
        });
    }

    /** Podcast cover: letter placeholder + async remote image. */
    private View materialCoverView(String coverUrl, String name, int sizeDp) {
        FrameLayout box = new FrameLayout(this);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        box.setClipToOutline(true);
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
            }
        });
        TextView letter = coverView(name, sizeDp, sizeDp, 16);
        letter.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(letter);
        if (coverUrl != null && coverUrl.startsWith("http")) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setClickable(false);
            img.setFocusable(false);
            img.setTag(coverUrl);
            box.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            coverIo.execute(() -> {
                try {
                    byte[] data = httpGetBytesCapped(coverUrl, 2 * 1024 * 1024, null);
                    Bitmap bm = data == null ? null : decodeCoverBytes(data);
                    if (bm != null) ui.post(() -> {
                        if (coverUrl.equals(img.getTag()) && img.isAttachedToWindow())
                            img.setImageBitmap(scaleCoverThumb(bm));
                    });
                } catch (Exception ignored) {}
            });
        }
        return box;
    }

    private View episodeRow(Core.Podcast pc, Core.Episode e) {
        boolean imported = Core.streamUrlExists(items, e.audioUrl);
        boolean previewing = Core.isPreviewItem(currentItem)
            && e.audioUrl.equals(currentItem.streamUrl);
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        CheckBox cb = new CheckBox(this);
        cb.setChecked(podSelected.contains(e.audioUrl));
        cb.setEnabled(!imported);
        cb.setOnCheckedChangeListener((btn, checked) -> {
            if (checked) podSelected.add(e.audioUrl);
            else podSelected.remove(e.audioUrl);
            if (podSelView != null)
                podSelView.setText("已选 " + podSelected.size() + " 集");
        });
        c.addView(cb);
        c.addView(materialCoverView(
            e.coverUrl.isEmpty() ? pc.artworkUrl : e.coverUrl, pc.name, 48));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(6), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv((previewing ? "▶ " : "") + e.title, 15, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMaxLines(2);
        mid.addView(t);
        TextView zhLine = titleZhLine(importedTitleZh(e.audioUrl), 13);
        if (zhLine != null) mid.addView(zhLine);
        StringBuilder meta = new StringBuilder();
        if (e.durationMs > 0) meta.append(Core.fmtClock(e.durationMs));
        if (e.dateMs > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new java.util.Date(e.dateMs)));
        }
        if (e.size > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(Core.fmtSize(e.size));
        }
        if (previewing) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append("试听中");
        }
        if (meta.length() > 0) mid.addView(tv(meta.toString(), 12, GRAY));
        c.addView(mid);
        if (imported) {
            TextView badge = tv("已导入", 12, Color.parseColor("#1E9E6A"));
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setBackground(rounded(Color.parseColor("#E6F7EE"), 10));
            badge.setPadding(dp(8), dp(4), dp(8), dp(4));
            c.addView(badge);
        } else {
            TextView imp = tv("导入", 13, BLUE);
            imp.setTypeface(Typeface.DEFAULT_BOLD);
            imp.setPadding(dp(8), dp(6), dp(4), dp(6));
            imp.setOnClickListener(v -> importPodcastEpisodes(
                java.util.Collections.singletonList(e)));
            pressable(imp);
            c.addView(imp);
        }
        // Tap = play now: imported episodes open the library entry (keeps
        // progress/subtitles); others preview as a temporary item that
        // is never added to the library.
        c.setOnClickListener(v -> previewEpisode(pc, e));
        pressable(c);
        return c;
    }

    private void previewEpisode(Core.Podcast pc, Core.Episode e) {
        for (Core.Item it : items) {
            if (e.audioUrl.equals(it.streamUrl)) {
                previewReturnToPodcast = false;
                openItem(it, false);
                return;
            }
        }
        previewReturnToPodcast = true;
        openItem(Core.previewItem(pc.name, e, System.currentTimeMillis()), false);
        toast("试听中，未导入材料库；回播客页点「导入」可入库精听");
    }

    private void importSelectedPodcast() {
        if (podSelected.isEmpty()) { toast("先勾选要导入的单集"); return; }
        List<Core.Episode> picked = new ArrayList<>();
        for (Core.Episode e : podEpisodes)
            if (podSelected.contains(e.audioUrl)) picked.add(e);
        importPodcastEpisodes(picked);
    }

    private void importPodcastEpisodes(List<Core.Episode> eps) {
        if (podCurrent == null) return;
        String group = podCurrent.name;
        int added = Core.importEpisodes(items, "播客", group, eps,
            System.currentTimeMillis());
        for (Core.Episode e : eps) podSelected.remove(e.audioUrl);
        if (added > 0) {
            ensureCategory(group);
            saveItems();
            // Previewing an episode that just got imported: hand playback
            // over to the library entry so progress/subtitles stick.
            if (Core.isPreviewItem(currentItem)) {
                for (Core.Item it : items) {
                    if (it.streamUrl.equals(currentItem.streamUrl)) {
                        currentItem = it;
                        previewReturnToPodcast = false;
                        break;
                    }
                }
            }
        }
        if (added > 0) for (Core.Item it : items)
            if (group.equals(it.group)) maybeTranslateTitle(it, false);
        toast(added > 0
            ? "已导入 " + added + " 集到分类「" + group + "」，点开即可流式播放"
            : "所选单集都已经导入过了");
        showPodcasts();
    }

    /** Import the currently previewing episode (from player / failure). */
    private void importPreviewingEpisode() {
        if (!Core.isPreviewItem(currentItem)) return;
        Core.Episode e = new Core.Episode();
        e.title = currentItem.title;
        e.audioUrl = currentItem.streamUrl;
        e.mime = "audio/mpeg";
        e.coverUrl = currentItem.coverUrl;
        e.transcriptUrl = currentItem.transcriptUrl;
        e.durationMs = currentItem.durationMs;
        e.size = currentItem.size;
        e.dateMs = currentItem.dateMs;
        String group = currentItem.group;
        int added = Core.importEpisodes(items, "播客", group,
            java.util.Collections.singletonList(e), System.currentTimeMillis());
        if (added > 0) {
            ensureCategory(group);
            saveItems();
            for (Core.Item it : items) {
                if (it.streamUrl.equals(e.audioUrl)) {
                    long pos = currentItem.lastPosMs;
                    currentItem = it;
                    currentItem.lastPosMs = pos;
                    previewReturnToPodcast = false;
                    prefs.edit().putString("last_item", it.id).apply();
                    break;
                }
            }
            toast("已导入到分类「" + group + "」");
        } else toast("这一集已经在材料库里了");
    }

    // ----- vocab list screen -----
    private void showVocab() { buildVocabScreen(); }
    private void buildVocabScreen() {
        vocabScreen = 1;
        onPlayerScreen = false;
        List<Core.VocabEntry> all = vocabEntries();
        long now = System.currentTimeMillis();
        LinearLayout root = subScreenRoot("生词本（" + all.size() + "）",
            () -> buildMainScreen(2));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        // stats header
        LinearLayout stats = card();
        LinearLayout sr = row();
        sr.addView(statCell(String.valueOf(Core.dueCount(all, now)), "今日待复习",
            Color.parseColor("#EC4899")));
        sr.addView(statCell(String.valueOf(Core.masteredCount(all)), "已掌握",
            Color.parseColor("#10B981")));
        sr.addView(statCell(String.valueOf(all.size()), "生词总数", BLUE));
        stats.addView(sr);
        body.addView(stats);
        if (!all.isEmpty()) {
            int due = Core.dueCount(all, now);
            body.addView(primaryBtn(due > 0
                ? "▶ 开始今日复习（" + due + " 词到期）" : "▶ 单词训练（自由练习）",
                v -> showWordTraining()));
        }
        if (all.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv("还没有生词。\n\n在字幕里长按一个单词，点「☆ 收藏生词」，"
                + "它会出现在这里，并按遗忘曲线安排复习。", 15, GRAY));
            body.addView(c);
        }
        // due first, then by next review time
        List<Core.VocabEntry> sorted = new ArrayList<>(all);
        Collections.sort(sorted, (a, b) -> Long.compare(a.dueMs, b.dueMs));
        for (Core.VocabEntry e : sorted) body.addView(vocabRow(e, now));
        if (!all.isEmpty()) {
            TextView clear = tv("清空生词本", 14, Color.parseColor("#D94F7A"));
            clear.setGravity(Gravity.CENTER);
            clear.setPadding(0, dp(16), 0, dp(8));
            clear.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("清空生词本？")
                .setMessage("全部 " + all.size() + " 个生词和复习记录都会删除，不能恢复。")
                .setPositiveButton("清空", (d, w) -> {
                    vocabEntries.clear();
                    saveVocabEntries();
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                    buildVocabScreen();
                })
                .setNegativeButton("取消", null).show());
            pressable(clear);
            body.addView(clear);
        }
        ScrollView sv = scrollOf(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(sv);
        if (currentItem != null) root.addView(miniPlayerBar());
        setContentView(root);
    }
    private View statCell(String num, String label, int color) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView n = tv(num, 24, color);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setGravity(Gravity.CENTER);
        cell.addView(n);
        TextView l = tv(label, 12, GRAY);
        l.setGravity(Gravity.CENTER);
        cell.addView(l);
        return cell;
    }
    private View vocabRow(Core.VocabEntry e, long now) {
        LinearLayout c = card();
        LinearLayout top = row();
        top.addView(coverView(e.word, 46, 46, 15));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(6), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout wl = row();
        TextView w = tv(e.word, 18, INK);
        w.setTypeface(Typeface.DEFAULT_BOLD);
        wl.addView(w);
        if (!e.pos.isEmpty()) {
            TextView pos = tv(" " + e.pos, 12.5f, BLUE);
            wl.addView(pos);
        }
        mid.addView(wl);
        String meaning = e.meaning.isEmpty() ? "点开生成全景卡片"
            : Core.firstMeaning(e.meaning);
        TextView m = tv(meaning, 13.5f, GRAY);
        m.setSingleLine(true);
        m.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(m);
        top.addView(mid);
        boolean due = e.dueMs <= now;
        TextView badge = tv(Core.dueLabel(e, now), 11.5f,
            due ? Color.WHITE : GRAY);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(9), dp(4), dp(9), dp(4));
        badge.setBackground(rounded(due ? Color.parseColor("#EC4899") : BG, 12));
        if (due) badge.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(badge);
        c.addView(top);
        int pct = Core.masteryPercent(e);
        c.addView(masteryBar(pct, 6));
        LinearLayout foot = row();
        TextView stage = tv(Core.stageLabel(e) + " · 掌握度 " + pct + "%", 12, GRAY);
        stage.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        foot.addView(stage);
        if (!e.sourceTitle.isEmpty()) {
            TextView src = tv("来自 " + e.sourceTitle, 12, GRAY);
            src.setSingleLine(true);
            src.setEllipsize(android.text.TextUtils.TruncateAt.END);
            src.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            src.setGravity(Gravity.END);
            foot.addView(src);
        }
        c.addView(foot);
        c.setOnClickListener(v -> buildWordDetail(e.word));
        pressable(c);
        return c;
    }

    // ----- word panorama detail -----
    private void buildWordDetail(String word) {
        Core.VocabEntry e = findEntry(word);
        if (e == null) { buildVocabScreen(); return; }
        vocabScreen = 2;
        detailWord = e.word;
        onPlayerScreen = false;
        long now = System.currentTimeMillis();
        LinearLayout root = subScreenRoot("单词卡片", this::buildVocabScreen);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(wordHero(e, 190, true));
        TextView imgNote = tv("配图按词义关键词在线获取并缓存（LoremFlickr），"
            + "无网时显示渐变封面", 11, GRAY);
        imgNote.setPadding(dp(18), 0, dp(18), dp(2));
        body.addView(imgNote);
        // mastery + schedule strip
        LinearLayout sched = card();
        int pct = Core.masteryPercent(e);
        LinearLayout sr = row();
        TextView stage = tv(Core.stageLabel(e) + " · 掌握度 " + pct + "%", 14.5f, INK);
        stage.setTypeface(Typeface.DEFAULT_BOLD);
        stage.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        sr.addView(stage);
        TextView due = tv(Core.dueLabel(e, now), 13,
            e.dueMs <= now ? Color.parseColor("#EC4899") : GRAY);
        if (e.dueMs <= now) due.setTypeface(Typeface.DEFAULT_BOLD);
        sr.addView(due);
        sched.addView(sr);
        sched.addView(masteryBar(pct, 8));
        int total = e.correct + e.wrong;
        sched.addView(tv("复习 " + total + " 次 · 答对 " + e.correct
            + (total > 0 ? "（" + (e.correct * 100 / total) + "%）" : "")
            + " · 当前间隔 " + (e.intervalDays > 0 ? e.intervalDays + " 天" : "新词")
            + " · 遗忘 " + e.lapses + " 次", 12.5f, GRAY));
        body.addView(sched);
        // card content
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        body.addView(content);
        renderWordDetailBody(content, e);
        // actions
        body.addView(primaryBtn("▶ 练这个词（翻卡）", v -> {
            List<Core.VocabEntry> one = new ArrayList<>();
            one.add(e);
            startStudy(0, one, false);
        }));
        LinearLayout r = row();
        r.setPadding(dp(12), 0, dp(12), 0);
        r.addView(softBtn("↻ 重新生成卡片", BLUE_SOFT, BLUE,
            v -> fetchWordDetail(e, content, true)));
        r.addView(softBtn("删除生词", Color.parseColor("#FDEEF4"),
            Color.parseColor("#D94F7A"), v -> new AlertDialog.Builder(this)
                .setTitle("删除生词 " + e.word + "？")
                .setMessage("卡片内容和复习记录都会删除。")
                .setPositiveButton("删除", (d, w) -> {
                    vocabEntries().remove(e);
                    saveVocabEntries();
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                    buildVocabScreen();
                })
                .setNegativeButton("取消", null).show()));
        body.addView(r);
        ScrollView sv = scrollOf(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(sv);
        if (currentItem != null) root.addView(miniPlayerBar());
        setContentView(root);
        // auto-generate the panorama once when missing
        if (!e.hasDetail() && !prefs.getString("ai_key", "").isEmpty())
            fetchWordDetail(e, content, false);
    }
    private void renderWordDetailBody(LinearLayout body, Core.VocabEntry e) {
        body.removeAllViews();
        if (!e.hasCard()) {
            LinearLayout c = card();
            boolean hasKey = !prefs.getString("ai_key", "").isEmpty();
            c.addView(tv(hasKey
                ? "正在生成全景卡片（释义、词根、记忆法、搭配、例句）…"
                : "还没有卡片内容。配置 AI 接口后，点开生词会自动生成释义、"
                    + "词根词缀、记忆法、搭配和例句，并缓存到本地离线查看。",
                14.5f, GRAY));
            if (!hasKey) {
                Button go = btn("去设置 AI 接口", v -> showSettings());
                go.setBackground(rounded(BLUE, 12));
                go.setTextColor(Color.WHITE);
                go.setTypeface(Typeface.DEFAULT_BOLD);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, dp(10), 0, 0);
                go.setLayoutParams(lp);
                c.addView(go);
            }
            body.addView(c);
        } else {
            // core meaning highlight
            LinearLayout mc = card();
            mc.setBackground(rounded(BLUE_SOFT, 16));
            mc.addView(tv("核心释义", 12, BLUE));
            TextView meaning = tv(e.meaning, 20, INK);
            meaning.setTypeface(Typeface.DEFAULT_BOLD);
            meaning.setLineSpacing(0, 1.3f);
            meaning.setTextIsSelectable(true);
            mc.addView(meaning);
            if (!e.contextMeaning.isEmpty()) {
                TextView ctx = tv("本句中：" + e.contextMeaning, 14.5f, INK);
                ctx.setLineSpacing(0, 1.35f);
                ctx.setPadding(0, dp(6), 0, 0);
                ctx.setTextIsSelectable(true);
                mc.addView(ctx);
            }
            body.addView(mc);
            detailSection(body, "🧩 词根词缀", e.roots);
            detailSection(body, "💡 记忆法", e.mnemonic);
            if (!e.collocations.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (String c : e.collocations) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("• ").append(c);
                }
                detailSection(body, "🔗 常见搭配", sb.toString());
            }
            if (!e.exampleEn.isEmpty())
                detailSection(body, "✏️ 例句",
                    e.exampleEn + (e.exampleZh.isEmpty() ? "" : "\n" + e.exampleZh));
            detailSection(body, "≈ 同义词", e.synonyms);
            detailSection(body, "≠ 反义词", e.antonyms);
            detailSection(body, "🔄 词形变化", e.forms);
        }
        // source sentence context + jump back
        if (!e.sentence.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv("📍 收藏时的原句"
                + (e.sourceTitle.isEmpty() ? "" : " · " + e.sourceTitle), 12, BLUE));
            TextView en = tv(e.sentence, 16, INK);
            en.setLineSpacing(0, 1.35f);
            en.setPadding(0, dp(4), 0, 0);
            en.setTextIsSelectable(true);
            c.addView(en);
            if (!e.sentenceZh.isEmpty()) {
                TextView zh = tv(e.sentenceZh, 14, GRAY);
                zh.setLineSpacing(0, 1.35f);
                c.addView(zh);
            }
            if (!e.sourceItemId.isEmpty()) {
                Button jump = btn("▶ 回到原句播放", v -> jumpBackToSource(e));
                jump.setBackground(rounded(BLUE_SOFT, 12));
                jump.setTextColor(BLUE);
                jump.setTypeface(Typeface.DEFAULT_BOLD);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, dp(10), 0, 0);
                jump.setLayoutParams(lp);
                c.addView(jump);
            }
            body.addView(c);
        }
    }
    private void detailSection(LinearLayout body, String title, String text) {
        if (text == null || text.trim().isEmpty()) return;
        LinearLayout c = card();
        TextView t = tv(title, 13, BLUE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t);
        TextView v = tv(text.trim(), 15.5f, INK);
        v.setLineSpacing(0, 1.4f);
        v.setPadding(0, dp(4), 0, 0);
        v.setTextIsSelectable(true);
        c.addView(v);
        body.addView(c);
    }
    private final Set<String> fetchingWords = new HashSet<>();
    private void fetchWordDetail(Core.VocabEntry e, LinearLayout content,
                                 boolean force) {
        if (!fetchingWords.add(e.word)) return;
        if (prefs.getString("ai_key", "").isEmpty()) {
            toast("还没有配置 AI 接口，去「设置」填好后可生成卡片");
            return;
        }
        if (!force && e.hasDetail()) return;
        io.execute(() -> {
            try {
                String user = "单词：" + e.word
                    + (e.sentence.isEmpty() ? "" : "\n句子：" + e.sentence);
                String resp = httpPostJson(aiBase() + "/chat/completions",
                    prefs.getString("ai_key", ""),
                    Core.chatRequestJson(prefs.getString("ai_chat_model", "gpt-4o-mini"),
                        Core.wordDetailSystem(), user));
                String text = Core.parseChatContent(resp);
                if (text.isEmpty()) throw new Exception("接口没有返回内容");
                Core.WordCard w = Core.parseWordCard(text);
                if (!w.structured()) throw new Exception("返回内容无法解析");
                ui.post(() -> {
                    fetchingWords.remove(e.word);
                    Core.applyWordCard(e, w);
                    saveVocabEntries();
                    if (vocabScreen == 2 && e.word.equals(detailWord))
                        buildWordDetail(e.word); // refresh hero + sections
                    else renderWordDetailBody(content, e);
                });
            } catch (Exception ex) {
                ui.post(() -> {
                    fetchingWords.remove(e.word);
                    toast("卡片生成失败：" + ex.getMessage());
                });
            }
        });
    }
    private void jumpBackToSource(Core.VocabEntry e) {
        Core.Item target = null;
        for (Core.Item it : items)
            if (it.id.equals(e.sourceItemId)) { target = it; break; }
        if (target == null) { toast("原材料不在材料库里了"); return; }
        vocabScreen = 0; podScreen = false;
        pendingJumpMs = e.cueStartMs;
        openItem(target, false);
        // cues may already be loaded synchronously (local file)
        if (pendingJumpMs >= 0 && player != null && prepared) {
            long ms = pendingJumpMs;
            pendingJumpMs = -1;
            jumpToMs(ms);
        }
    }
    private void jumpToMs(long ms) {
        if (ms < 0) return;
        int best = -1;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < cues.size(); i++) {
            long d = Math.abs(cues.get(i).startMs - ms);
            if (d < bestDiff) { bestDiff = d; best = i; }
        }
        if (best >= 0) jumpCue(best);
        else if (player != null && prepared) seekToMsExact(ms, -1);
    }

    // ----- study hub -----
    private void showWordTraining() { buildStudyHub(); }
    private void buildStudyHub() {
        vocabScreen = 3;
        onPlayerScreen = false;
        List<Core.VocabEntry> all = vocabEntries();
        long now = System.currentTimeMillis();
        int due = Core.dueCount(all, now);
        LinearLayout root = subScreenRoot("单词训练", () -> buildMainScreen(2));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout stats = card();
        LinearLayout sr = row();
        sr.addView(statCell(String.valueOf(due), "今日待复习",
            Color.parseColor("#EC4899")));
        sr.addView(statCell(String.valueOf(Core.masteredCount(all)), "已掌握",
            Color.parseColor("#10B981")));
        sr.addView(statCell(String.valueOf(all.size()), "生词总数", BLUE));
        stats.addView(sr);
        long next = Core.nextDueMs(all, now);
        if (due == 0 && next > 0) {
            TextView hint = tv("今天的复习已完成 🎉 下一个词 "
                + Core.dueLabel(dummyDue(next), now) + "，也可以自由练习全部生词。",
                13.5f, GRAY);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(0, dp(8), 0, 0);
            stats.addView(hint);
        }
        body.addView(stats);
        if (all.isEmpty()) {
            LinearLayout c = card();
            c.addView(tv("生词本是空的。先在字幕里长按单词收藏，再来这里按遗忘曲线复习。",
                15, GRAY));
            body.addView(c);
        } else {
            // scope toggle
            LinearLayout scope = row();
            scope.setPadding(dp(12), dp(2), dp(12), dp(2));
            scope.addView(softBtn("今日到期（" + due + "）",
                studyDueOnly ? BLUE : Color.WHITE,
                studyDueOnly ? Color.WHITE : INK,
                v -> { studyDueOnly = true; buildStudyHub(); }));
            scope.addView(softBtn("全部生词（" + all.size() + "）",
                !studyDueOnly ? BLUE : Color.WHITE,
                !studyDueOnly ? Color.WHITE : INK,
                v -> { studyDueOnly = false; buildStudyHub(); }));
            body.addView(scope);
            body.addView(sectionTitle("选择练习模式"));
            body.addView(modeCard("🃏", "翻卡复习",
                "看词回忆 → 翻面自评，按遗忘曲线排下次复习", 0));
            body.addView(modeCard("🎯", "选择题",
                "看词选义 / 看义选词，干扰项来自你的生词", 1));
            body.addView(modeCard("⌨️", "拼写练习",
                "看释义（可听发音）拼出单词", 2));
            body.addView(modeCard("📝", "例句填空",
                "原句挖空，选出被挖掉的词", 3));
            TextView note = tv("答对会拉长复习间隔（1天→4天→7天→15天→30天…），"
                + "答错会缩短并安排重练，这就是遗忘曲线复习法。", 12.5f, GRAY);
            note.setPadding(dp(18), dp(10), dp(18), 0);
            note.setLineSpacing(0, 1.4f);
            body.addView(note);
        }
        ScrollView sv = scrollOf(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(sv);
        if (currentItem != null) root.addView(miniPlayerBar());
        setContentView(root);
    }
    private Core.VocabEntry dummyDue(long dueMs) {
        Core.VocabEntry e = new Core.VocabEntry();
        e.dueMs = dueMs;
        return e;
    }
    private View modeCard(String icon, String name, String desc, int mode) {
        LinearLayout c = card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        TextView ic = tv(icon, 26, INK);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(rounded(BLUE_SOFT, 14));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(54), dp(54)));
        c.addView(ic);
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(14), 0, dp(6), 0);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView t = tv(name, 17, INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        mid.addView(t);
        TextView d = tv(desc, 13, GRAY);
        d.setLineSpacing(0, 1.35f);
        mid.addView(d);
        c.addView(mid);
        c.addView(tv("›", 24, GRAY));
        c.setOnClickListener(v -> {
            long now = System.currentTimeMillis();
            List<Core.VocabEntry> queue = studyDueOnly
                ? Core.dueQueue(vocabEntries(), now)
                : new ArrayList<>(vocabEntries());
            if (queue.isEmpty()) {
                toast(studyDueOnly ? "今天没有到期的词，切换到「全部生词」自由练习"
                    : "生词本是空的");
                return;
            }
            Collections.shuffle(queue, new java.util.Random(now));
            startStudy(mode, queue, false);
        });
        pressable(c);
        return c;
    }

    // ----- study session -----
    private void startStudy(int mode, List<Core.VocabEntry> queue,
                            boolean practiceOnly) {
        studyMode = mode;
        studyQueue = new ArrayList<>(queue);
        studyIdx = 0;
        studyCorrect = 0;
        studyWrong.clear();
        studyPracticeOnly = practiceOnly;
        buildStudyCard();
    }
    private void gradeCurrent(Core.VocabEntry e, int grade) {
        if (!studyPracticeOnly) {
            Core.srsReview(e, grade, System.currentTimeMillis());
            saveVocabEntries();
        }
        if (grade == Core.GRADE_FORGOT) {
            if (!studyWrong.contains(e)) studyWrong.add(e);
        } else studyCorrect++;
    }
    private void nextStudyCard() {
        studyIdx++;
        if (studyIdx >= studyQueue.size()) buildStudySummary();
        else buildStudyCard();
    }
    private LinearLayout studyScaffold(Core.VocabEntry e) {
        vocabScreen = 4;
        onPlayerScreen = false;
        String[] modeNames = {"翻卡复习", "选择题", "拼写练习", "例句填空"};
        LinearLayout root = subScreenRoot(modeNames[studyMode]
            + (studyPracticeOnly ? " · 错词重练" : ""), this::buildStudyHub);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        // session progress
        LinearLayout prog = new LinearLayout(this);
        prog.setOrientation(LinearLayout.VERTICAL);
        prog.setPadding(dp(16), dp(2), dp(16), 0);
        TextView pt = tv("第 " + (studyIdx + 1) + " / " + studyQueue.size()
            + " 词 · 已答对 " + studyCorrect, 13, GRAY);
        prog.addView(pt);
        prog.addView(masteryBar(studyQueue.isEmpty() ? 0
            : studyIdx * 100 / studyQueue.size(), 7));
        body.addView(prog);
        ScrollView sv = scrollOf(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(sv);
        setContentView(root);
        return body;
    }
    private void buildStudyCard() {
        if (studyIdx >= studyQueue.size()) { buildStudySummary(); return; }
        Core.VocabEntry e = studyQueue.get(studyIdx);
        studyAnswered = false;
        // cloze needs a source sentence; choice needs a meaning.
        // Fall back gracefully so a card is never unanswerable.
        boolean hasCloze = !Core.makeCloze(e.sentence, e.word).isEmpty();
        if (studyMode == 3 && !hasCloze) {
            if (e.hasCard()) buildChoiceCard(e); else buildSpellingCard(e);
            return;
        }
        if (studyMode == 1 && !e.hasCard()) {
            if (hasCloze) buildClozeCard(e); else buildSpellingCard(e);
            return;
        }
        if (studyMode == 0) buildFlipCard(e);
        else if (studyMode == 1) buildChoiceCard(e);
        else if (studyMode == 2) buildSpellingCard(e);
        else buildClozeCard(e);
        // lazily enrich the card content for later modes/detail
        if (!e.hasDetail() && !prefs.getString("ai_key", "").isEmpty()) {
            LinearLayout dummy = new LinearLayout(this);
            fetchWordDetail(e, dummy, false);
        }
    }
    private void buildFlipCard(Core.VocabEntry e) {
        LinearLayout body = studyScaffold(e);
        FrameLayout hero = wordHero(e, 210, true);
        body.addView(hero);
        LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.VERTICAL);
        back.setVisibility(View.GONE);
        body.addView(back);
        renderWordDetailBody(back, e);
        final TextView[] hintRef = new TextView[1];
        Button flip = primaryBtn("翻面看释义", v -> {
            if (hintRef[0] != null) hintRef[0].setVisibility(View.GONE);
            // flip animation: squeeze to edge, swap content, expand back
            hero.animate().rotationY(90).setDuration(160)
                .withEndAction(() -> {
                    hero.setRotationY(-90);
                    back.setVisibility(View.VISIBLE);
                    hero.animate().rotationY(0).setDuration(160).start();
                }).start();
            v.setVisibility(View.GONE);
            LinearLayout grades = new LinearLayout(this);
            grades.setOrientation(LinearLayout.VERTICAL);
            grades.setPadding(dp(12), dp(4), dp(12), 0);
            LinearLayout r1 = row(), r2 = row();
            r1.addView(gradeBtn(e, Core.GRADE_FORGOT, "😵 忘了",
                Color.parseColor("#FDEEF4"), Color.parseColor("#D94F7A")));
            r1.addView(gradeBtn(e, Core.GRADE_VAGUE, "🤔 模糊",
                Color.parseColor("#FFF3E2"), Color.parseColor("#C77414")));
            r2.addView(gradeBtn(e, Core.GRADE_GOOD, "🙂 记得",
                Color.parseColor("#E0F2FE"), Color.parseColor("#0369A1")));
            r2.addView(gradeBtn(e, Core.GRADE_EASY, "😎 熟练",
                Color.parseColor("#D1FAE5"), Color.parseColor("#047857")));
            grades.addView(r1);
            grades.addView(r2);
            body.addView(grades);
        });
        body.addView(flip);
        TextView hint = tv("先在心里想它的意思和用法，再翻面自评", 13, GRAY);
        hint.setGravity(Gravity.CENTER);
        hintRef[0] = hint;
        body.addView(hint);
    }
    private Button gradeBtn(Core.VocabEntry e, int grade, String label,
                            int bg, int fg) {
        return softBtn(label + "\n" + Core.srsPreviewLabel(e, grade), bg, fg, v -> {
            if (studyAnswered) return;
            studyAnswered = true;
            gradeCurrent(e, grade);
            nextStudyCard();
        });
    }
    private void buildChoiceCard(Core.VocabEntry e) {
        LinearLayout body = studyScaffold(e);
        int mode = studyIdx % 2; // alternate 看词选义 / 看义选词
        Core.ChoiceQuestion q = Core.buildChoice(e, vocabEntries(), mode,
            System.nanoTime() + studyIdx * 7919L);
        if (mode == 0) body.addView(wordHero(e, 170, true));
        LinearLayout qc = card();
        TextView prompt = tv(q.prompt, mode == 0 ? 17 : 21, INK);
        prompt.setTypeface(Typeface.DEFAULT_BOLD);
        prompt.setGravity(Gravity.CENTER);
        prompt.setLineSpacing(0, 1.35f);
        qc.addView(prompt);
        TextView sub = tv(q.promptSub, 13, GRAY);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(4), 0, 0);
        qc.addView(sub);
        body.addView(qc);
        LinearLayout opts = new LinearLayout(this);
        opts.setOrientation(LinearLayout.VERTICAL);
        opts.setPadding(dp(12), dp(2), dp(12), 0);
        List<Button> buttons = new ArrayList<>();
        for (int i = 0; i < q.options.size(); i++) {
            final int idx = i;
            Button b = softBtn(q.options.get(i), Color.WHITE, INK, null);
            b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
            ((LinearLayout.LayoutParams) b.getLayoutParams())
                .setMargins(dp(4), dp(5), dp(4), dp(5));
            b.setPadding(dp(14), dp(14), dp(14), dp(14));
            b.setOnClickListener(v -> {
                if (studyAnswered) return;
                studyAnswered = true;
                boolean ok = idx == q.correctIndex;
                for (int k = 0; k < buttons.size(); k++) {
                    Button ob = buttons.get(k);
                    if (k == q.correctIndex) {
                        ob.setBackground(rounded(Color.parseColor("#D1FAE5"), 14));
                        ob.setTextColor(Color.parseColor("#047857"));
                    } else if (k == idx) {
                        ob.setBackground(rounded(Color.parseColor("#FDEEF4"), 14));
                        ob.setTextColor(Color.parseColor("#D94F7A"));
                    }
                    ob.setEnabled(false);
                }
                gradeCurrent(e, ok ? Core.GRADE_GOOD : Core.GRADE_FORGOT);
                showAnswerFooter(body, e, ok);
            });
            buttons.add(b);
            opts.addView(b);
        }
        body.addView(opts);
    }
    private void buildSpellingCard(Core.VocabEntry e) {
        LinearLayout body = studyScaffold(e);
        LinearLayout qc = card();
        qc.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView meaning = tv(e.meaning.isEmpty() ? "（释义待生成，先听发音拼写）"
            : e.meaning, 20, INK);
        meaning.setTypeface(Typeface.DEFAULT_BOLD);
        meaning.setGravity(Gravity.CENTER);
        meaning.setLineSpacing(0, 1.35f);
        qc.addView(meaning);
        if (!e.phoneticUs.isEmpty() || !e.phoneticUk.isEmpty()) {
            TextView ph = tv((e.phoneticUk.isEmpty() ? "" : "英 " + e.phoneticUk + "  ")
                + (e.phoneticUs.isEmpty() ? "" : "美 " + e.phoneticUs), 14, GRAY);
            ph.setGravity(Gravity.CENTER);
            ph.setPadding(0, dp(6), 0, 0);
            qc.addView(ph);
        }
        Button speak = btn("🔊 听发音", null);
        speak.setBackground(rounded(BLUE_SOFT, 16));
        speak.setTextColor(BLUE);
        speak.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.gravity = Gravity.CENTER_HORIZONTAL;
        slp.setMargins(0, dp(12), 0, dp(2));
        speak.setLayoutParams(slp);
        speak.setPadding(dp(20), dp(8), dp(20), dp(8));
        speak.setOnClickListener(v -> speakEnglish(e.word, speak));
        qc.addView(speak);
        body.addView(qc);
        EditText input = new EditText(this);
        input.setHint("输入英文拼写");
        input.setTextSize(20);
        input.setGravity(Gravity.CENTER);
        input.setSingleLine(true);
        input.setBackground(roundedStroke(Color.WHITE, 14, LINE));
        input.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(dp(16), dp(8), dp(16), dp(4));
        input.setLayoutParams(ilp);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        body.addView(input);
        TextView hint = tv("提示：" + Core.spellingHint(e.word), 14, GRAY);
        hint.setGravity(Gravity.CENTER);
        hint.setVisibility(View.GONE);
        body.addView(hint);
        LinearLayout r = row();
        r.setPadding(dp(12), dp(2), dp(12), 0);
        r.addView(softBtn("看提示", Color.WHITE, GRAY,
            v -> hint.setVisibility(View.VISIBLE)));
        Button check = softBtn("检查", BLUE, Color.WHITE, null);
        check.setOnClickListener(v -> {
            if (studyAnswered) return;
            studyAnswered = true;
            boolean ok = Core.checkSpelling(input.getText().toString(), e.word);
            input.setEnabled(false);
            input.setBackground(roundedStroke(
                ok ? Color.parseColor("#D1FAE5") : Color.parseColor("#FDEEF4"),
                14, ok ? Color.parseColor("#10B981") : Color.parseColor("#EC4899")));
            if (!ok) input.setText(input.getText().toString().trim()
                + "  →  " + e.word);
            gradeCurrent(e, ok ? Core.GRADE_GOOD : Core.GRADE_FORGOT);
            showAnswerFooter(body, e, ok);
        });
        input.setOnEditorActionListener((v, actionId, ev) -> {
            check.performClick();
            return true;
        });
        r.addView(check);
        body.addView(r);
    }
    private void buildClozeCard(Core.VocabEntry e) {
        LinearLayout body = studyScaffold(e);
        String cloze = Core.makeCloze(e.sentence, e.word);
        LinearLayout qc = card();
        TextView prompt = tv(cloze, 19, INK);
        prompt.setLineSpacing(0, 1.45f);
        qc.addView(prompt);
        if (!e.sentenceZh.isEmpty()) {
            TextView zh = tv(e.sentenceZh, 14, GRAY);
            zh.setLineSpacing(0, 1.35f);
            zh.setPadding(0, dp(8), 0, 0);
            qc.addView(zh);
        }
        TextView sub = tv("选出被挖掉的词", 13, GRAY);
        sub.setPadding(0, dp(8), 0, 0);
        qc.addView(sub);
        body.addView(qc);
        Core.ChoiceQuestion q = Core.buildChoice(e, vocabEntries(), 1,
            System.nanoTime() + studyIdx * 104729L);
        LinearLayout opts = new LinearLayout(this);
        opts.setOrientation(LinearLayout.VERTICAL);
        opts.setPadding(dp(12), dp(2), dp(12), 0);
        List<Button> buttons = new ArrayList<>();
        for (int i = 0; i < q.options.size(); i++) {
            final int idx = i;
            Button b = softBtn(q.options.get(i), Color.WHITE, INK, null);
            b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
            ((LinearLayout.LayoutParams) b.getLayoutParams())
                .setMargins(dp(4), dp(5), dp(4), dp(5));
            b.setPadding(dp(14), dp(14), dp(14), dp(14));
            b.setOnClickListener(v -> {
                if (studyAnswered) return;
                studyAnswered = true;
                boolean ok = idx == q.correctIndex;
                prompt.setText(e.sentence);
                for (int k = 0; k < buttons.size(); k++) {
                    Button ob = buttons.get(k);
                    if (k == q.correctIndex) {
                        ob.setBackground(rounded(Color.parseColor("#D1FAE5"), 14));
                        ob.setTextColor(Color.parseColor("#047857"));
                    } else if (k == idx) {
                        ob.setBackground(rounded(Color.parseColor("#FDEEF4"), 14));
                        ob.setTextColor(Color.parseColor("#D94F7A"));
                    }
                    ob.setEnabled(false);
                }
                gradeCurrent(e, ok ? Core.GRADE_GOOD : Core.GRADE_FORGOT);
                showAnswerFooter(body, e, ok);
            });
            buttons.add(b);
            opts.addView(b);
        }
        body.addView(opts);
    }
    /** After answering: verdict + mini card + next button. */
    private void showAnswerFooter(LinearLayout body, Core.VocabEntry e, boolean ok) {
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        LinearLayout verdict = card();
        verdict.setBackground(rounded(ok ? Color.parseColor("#ECFDF5")
            : Color.parseColor("#FFF1F2"), 16));
        TextView vt = tv(ok ? "✓ 答对了" : "✗ 答错了，记住它", 17,
            ok ? Color.parseColor("#047857") : Color.parseColor("#BE123C"));
        vt.setTypeface(Typeface.DEFAULT_BOLD);
        verdict.addView(vt);
        TextView line = tv(e.word
            + (e.phoneticUs.isEmpty() ? "" : "  美 " + e.phoneticUs)
            + (e.meaning.isEmpty() ? "" : "  ·  " + e.meaning), 15, INK);
        line.setLineSpacing(0, 1.35f);
        line.setPadding(0, dp(4), 0, 0);
        verdict.addView(line);
        if (!e.mnemonic.isEmpty()) {
            TextView mn = tv("💡 " + e.mnemonic, 13.5f, GRAY);
            mn.setLineSpacing(0, 1.35f);
            mn.setPadding(0, dp(4), 0, 0);
            verdict.addView(mn);
        }
        TextView sched = tv("下次复习：" + Core.dueLabel(e, System.currentTimeMillis())
            + " · 掌握度 " + Core.masteryPercent(e) + "%", 12.5f, GRAY);
        sched.setPadding(0, dp(6), 0, 0);
        verdict.addView(sched);
        foot.addView(verdict);
        foot.addView(primaryBtn(studyIdx + 1 >= studyQueue.size()
            ? "查看本轮成绩" : "下一词 ›", v -> nextStudyCard()));
        body.addView(foot);
        foot.post(() -> {
            View parent = (View) body.getParent();
            if (parent instanceof ScrollView)
                ((ScrollView) parent).fullScroll(View.FOCUS_DOWN);
        });
    }
    private void buildStudySummary() {
        vocabScreen = 5;
        onPlayerScreen = false;
        int total = studyQueue.size();
        int correct = total - studyWrong.size();
        LinearLayout root = subScreenRoot("本轮完成", this::buildStudyHub);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout hero = card();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView emoji = tv(correct == total ? "🏆" : correct * 2 >= total ? "🎉" : "💪",
            52, INK);
        emoji.setGravity(Gravity.CENTER);
        hero.addView(emoji);
        TextView score = tv("答对 " + correct + " / " + total, 26, INK);
        score.setTypeface(Typeface.DEFAULT_BOLD);
        score.setGravity(Gravity.CENTER);
        hero.addView(score);
        long now = System.currentTimeMillis();
        long next = Core.nextDueMs(vocabEntries(), now);
        int dueLeft = Core.dueCount(vocabEntries(), now);
        TextView sub = tv(dueLeft > 0
            ? "还有 " + dueLeft + " 个词到期，继续复习效果更好"
            : next > 0 ? "今日复习完成 🎉 下一个词 " + Core.dueLabel(dummyDue(next), now)
            : "全部生词都复习完了", 14, GRAY);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, 0);
        hero.addView(sub);
        body.addView(hero);
        if (!studyWrong.isEmpty()) {
            body.addView(sectionTitle("本轮错词（" + studyWrong.size() + "）"));
            for (Core.VocabEntry e : studyWrong) body.addView(vocabRow(e, now));
            List<Core.VocabEntry> wrongCopy = new ArrayList<>(studyWrong);
            int mode = studyMode;
            body.addView(primaryBtn("↻ 错词重练（不改变复习计划）",
                v -> startStudy(mode, wrongCopy, true)));
        }
        LinearLayout r = row();
        r.setPadding(dp(12), dp(2), dp(12), 0);
        r.addView(softBtn("回训练中心", Color.WHITE, INK,
            v -> buildStudyHub()));
        r.addView(softBtn("看生词本", BLUE_SOFT, BLUE,
            v -> buildVocabScreen()));
        body.addView(r);
        ScrollView sv = scrollOf(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(sv);
        if (currentItem != null) root.addView(miniPlayerBar());
        setContentView(root);
    }



    // ---------- v0.39 background playback ----------
    private final BroadcastReceiver playbackControlReceiver =
            new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String cmd = i.getStringExtra(PlaybackService.EXTRA_CMD);
            if (PlaybackService.ACTION_TOGGLE.equals(cmd)) togglePlay();
            else if (PlaybackService.ACTION_PREV.equals(cmd))
                jumpCue(Math.max(0, currentCue - 1));
            else if (PlaybackService.ACTION_NEXT.equals(cmd))
                jumpCue(Math.min(cues.size() - 1, currentCue + 1));
            else if (PlaybackService.ACTION_STOP.equals(cmd)) {
                if (player != null && prepared && player.isPlaying()) {
                    player.pause(); saveProgress();
                    if (playBtn != null) playBtn.setText("\u25b6");
                }
                stopPlaybackService();
            }
            lastServiceSyncKey = ""; // force notification refresh
            syncPlaybackService();
        }
    };
    private void registerPlaybackControlReceiver() {
        IntentFilter f = new IntentFilter(PlaybackService.ACTION_CONTROL);
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(playbackControlReceiver, f,
                Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(playbackControlReceiver, f);
    }
    private boolean mediaPlaying() {
        try {
            return player != null && prepared && player.isPlaying()
                && currentItem != null && !"sample".equals(currentItem.id);
        } catch (Exception e) { return false; }
    }
    /**
     * Keep the mediaPlayback foreground service + notification in step
     * with the player (called from the 300ms tick, which keeps running
     * in background while the service holds the process). Starts the
     * service on first play, updates on title/cue/play-state change,
     * stops it when nothing is loaded. Video backgrounded: surface is
     * destroyed by the system, audio keeps playing, picture reattaches
     * on return (attachSurfaceToPlayer in onResume).
     */
    private void syncPlaybackService() {
        boolean playing = mediaPlaying();
        boolean loaded = currentItem != null
            && !"sample".equals(currentItem.id)
            && player != null && prepared;
        if (!loaded) {
            if (PlaybackService.running) stopPlaybackService();
            return;
        }
        if (playing) requestPlayAudioFocus();
        String cueText = currentCue >= 0 && currentCue < cues.size()
            ? cues.get(currentCue).text : "";
        String key = currentItem.id + "|" + playing + "|" + currentCue;
        if (key.equals(lastServiceSyncKey) && PlaybackService.running)
            return;
        lastServiceSyncKey = key;
        if (playing && Build.VERSION.SDK_INT >= 33 && !notifPermAsked
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
            notifPermAsked = true;
            requestPermissions(new String[]{
                Manifest.permission.POST_NOTIFICATIONS}, 39);
        }
        Intent i = new Intent(this, PlaybackService.class);
        i.putExtra(PlaybackService.EXTRA_TITLE, currentItem.title);
        i.putExtra(PlaybackService.EXTRA_TEXT, cueText);
        i.putExtra(PlaybackService.EXTRA_PLAYING, playing);
        i.putExtra(PlaybackService.EXTRA_POS, playerPosMs());
        i.putExtra(PlaybackService.EXTRA_DUR, playerDurMs());
        File cover = new File(coverDir(), coverKeyOf(currentItem) + ".jpg");
        if (cover.exists())
            i.putExtra(PlaybackService.EXTRA_COVER, cover.getAbsolutePath());
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Throwable ignored) {}
    }
    private void stopPlaybackService() {
        lastServiceSyncKey = "";
        try { stopService(new Intent(this, PlaybackService.class)); }
        catch (Exception ignored) {}
    }
    /** Audio focus: other apps / calls pause us; duck for transient. */
    private void requestPlayAudioFocus() {
        if (playFocusRequest != null) return;
        try {
            AudioManager am = (AudioManager)
                getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            playFocusRequest = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                .setOnAudioFocusChangeListener(change -> {
                    if (player == null || !prepared) return;
                    try {
                        if (change == AudioManager.AUDIOFOCUS_LOSS
                                || change
                                    == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            if (player.isPlaying()) {
                                resumeOnFocusGain = change
                                    == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
                                player.pause(); saveProgress();
                                if (playBtn != null)
                                    playBtn.setText("\u25b6");
                            }
                        } else if (change
                                == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                            player.setVolume(0.25f, 0.25f);
                        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                            player.setVolume(1f, 1f);
                            if (resumeOnFocusGain && !player.isPlaying()) {
                                resumeOnFocusGain = false;
                                player.start();
                                if (playBtn != null)
                                    playBtn.setText("\u23f8");
                            }
                        }
                    } catch (Exception ignored) {}
                    lastServiceSyncKey = "";
                })
                .build();
            am.requestAudioFocus(playFocusRequest);
        } catch (Exception ignored) {}
    }
    private void abandonPlayAudioFocus() {
        try {
            AudioManager am = (AudioManager)
                getSystemService(Context.AUDIO_SERVICE);
            if (am != null && playFocusRequest != null)
                am.abandonAudioFocusRequest(playFocusRequest);
        } catch (Exception ignored) {}
        playFocusRequest = null;
    }

    // ---------- shadowing ----------
    private void showShadowDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(8));
        shadowCueIdx = currentCue;
        Core.Cue cue = currentCue >= 0 && currentCue < cues.size()
            ? cues.get(currentCue) : null;
        shadowRefText = cue == null ? "" : cue.text;
        shadowRefMs = cue == null ? 0 : Math.max(0, cue.endMs - cue.startMs);
        box.addView(tv(cue == null ? "（先点一句字幕）" : cue.text, 17, INK));
        if (cue != null && !cue.translation.isEmpty())
            box.addView(tv(cue.translation, 14, GRAY));
        String saved = cue == null || currentItem == null ? ""
            : prefs.getString(shadowScoreKey(currentItem.id, shadowCueIdx), "");
        shadowScoreView = tv(saved.isEmpty()
            ? "录完点「打分」，逐词对比错读/漏读/多读。打分优先用离线模型"
                + "（免费无网），没下载模型时用已配置的云端转录。"
            : "上次成绩：" + saved, 14, GRAY);
        shadowScoreView.setPadding(0, dp(8), 0, dp(4));
        box.addView(shadowScoreView);
        recordBtn = btn(recording ? "停止录音" : "开始跟读录音", v -> toggleRecord());
        fullWidth(recordBtn);
        box.addView(recordBtn);
        shadowScoreBtn = btn("打分（逐词对比）", v -> scoreShadowRecording());
        fullWidth(shadowScoreBtn);
        box.addView(shadowScoreBtn);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button replayCue = btn("▶ 原声", v -> jumpCue(shadowCueIdx));
        Button playRec = btn("▶ 我的录音", v -> playRecording());
        Button alternate = btn("⇄ 交替回放", v -> alternateShadowPlayback());
        for (Button b : new Button[]{replayCue, playRec, alternate}) {
            b.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(b);
        }
        box.addView(row);
        new AlertDialog.Builder(this).setTitle("跟读打分").setView(box)
            .setPositiveButton("关闭", null).show();
    }
    private String shadowScoreKey(String itemId, int cueIdx) {
        return "shadow_score_" + itemId + "_" + cueIdx;
    }
    /** Original cue, then own recording, back to back for comparison. */
    private void alternateShadowPlayback() {
        if (recordFile == null || !recordFile.exists()) {
            toast("还没有录音，先点「开始跟读录音」");
            return;
        }
        jumpCue(shadowCueIdx);
        long cueMs = shadowRefMs > 0 ? shadowRefMs : 3000;
        ui.postDelayed(() -> {
            if (player != null && prepared && player.isPlaying()) {
                player.pause();
                if (playBtn != null) playBtn.setText("\u25b6");
            }
            playRecording();
        }, cueMs + 600);
    }
    /**
     * v0.39: transcribe the shadow recording and score it word by word.
     * Offline SenseVoice first (free, no network) when the model is
     * downloaded; otherwise the configured cloud transcription slot
     * (Groq needs VPN on mainland networks). The recording never leaves
     * the phone except to the user's own configured cloud slot.
     */
    private void scoreShadowRecording() {
        if (recording) { toast("先停止录音再打分"); return; }
        if (recordFile == null || !recordFile.exists()
                || recordFile.length() < 2000) {
            toast("还没有录音，先点「开始跟读录音」读一遍");
            return;
        }
        if (shadowRefText.isEmpty()) { toast("先点一句字幕再跟读"); return; }
        final File rec = recordFile;
        final String ref = shadowRefText;
        final long refMs = shadowRefMs, hypMs = recordDurMs;
        final Core.Item it = currentItem;
        final int cueIdx = shadowCueIdx;
        boolean offlineReady = isArm64Device()
            && "ready".equals(offlineModelStateNow());
        if (offlineReady) {
            aiCancelled = false;
            ProgressDialog pd = new ProgressDialog(this);
            pd.setTitle("跟读打分（离线）");
            pd.setMessage("正在离线转写你的录音…");
            pd.setCancelable(true);
            final int gen = ++offlineGen;
            pd.setOnCancelListener(d -> { aiCancelled = true; sendOfflineCancel(); });
            pd.show();
            io.execute(() -> {
                String bad = verifyOfflineModelSha();
                if (bad != null) {
                    ui.post(() -> { pd.dismiss();
                        toast("离线模型文件损坏，请到「设置 → 离线转录」重新下载"); });
                    return;
                }
                shadowOfflineJob(gen, rec, pd, ref, refMs, hypMs, it, cueIdx);
            });
            return;
        }
        if (!requireAiKey("跟读打分")) return;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("跟读打分（云端）");
        pd.setMessage("正在用已配置的云端转录识别你的录音"
            + "（Groq 在大陆网络需要科学上网）…");
        pd.setCancelable(true);
        final boolean[] cancelled = {false};
        pd.setOnCancelListener(d -> cancelled[0] = true);
        pd.show();
        io.execute(() -> {
            try {
                Core.TranscriptionResult tr = transcribeFile(rec,
                    hypMs > 0 ? hypMs : 10000);
                if (cancelled[0]) { ui.post(pd::dismiss); return; }
                StringBuilder heard = new StringBuilder();
                for (Core.Cue q : tr.cues) {
                    if (heard.length() > 0) heard.append(' ');
                    heard.append(q.text);
                }
                ui.post(() -> { pd.dismiss();
                    showShadowScore(ref, heard.toString(), refMs, hypMs,
                        it, cueIdx); });
            } catch (Throwable e) {
                ui.post(() -> { pd.dismiss();
                    toast("打分转写失败：" + e.getMessage()
                        + "。可下载离线模型后断网打分"); });
            }
        });
    }
    /** Offline scoring job in the ":offline" process (crash-isolated). */
    private void shadowOfflineJob(final int gen, final File rec,
            final ProgressDialog pd, final String ref, final long refMs,
            final long hypMs, final Core.Item it, final int cueIdx) {
        final File resultFile = new File(getFilesDir(), "shadow_result.srt");
        final boolean[] finished = {false};
        final Messenger replyMessenger = new Messenger(
                new Handler(Looper.getMainLooper()) {
            @Override public void handleMessage(Message msg) {
                Bundle data = msg.getData();
                if (data == null || data.getInt("gen", -1) != gen
                        || finished[0]) return;
                if (msg.what == OfflineService.MSG_DONE) {
                    finished[0] = true;
                    unbindOfflineService();
                    CrashLog.clearBreadcrumb(MainActivity.this);
                    io.execute(() -> {
                        try {
                            List<Core.Cue> parsed = Core.parseSubtitles(
                                readAll(new FileInputStream(resultFile)));
                            StringBuilder heard = new StringBuilder();
                            for (Core.Cue q : parsed) {
                                if (heard.length() > 0) heard.append(' ');
                                heard.append(q.text);
                            }
                            ui.post(() -> { pd.dismiss();
                                showShadowScore(ref, heard.toString(),
                                    refMs, hypMs, it, cueIdx); });
                        } catch (Throwable e) {
                            ui.post(() -> { pd.dismiss();
                                toast("打分失败：" + e.getMessage()); });
                        }
                    });
                } else if (msg.what == OfflineService.MSG_ERROR) {
                    finished[0] = true;
                    unbindOfflineService();
                    pd.dismiss();
                    toast(aiCancelled ? "已取消打分"
                        : "离线打分失败：" + data.getString("message", "未知错误"));
                }
            }
        });
        offlineConn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name,
                    IBinder service) {
                offlineServiceMessenger = new Messenger(service);
                try {
                    Message m = Message.obtain(null, OfflineService.MSG_START);
                    Bundle data = new Bundle();
                    data.putInt("gen", gen);
                    data.putString("file", rec.getAbsolutePath());
                    data.putString("model", offlineModelFile().getAbsolutePath());
                    data.putString("tokens",
                        offlineTokensFile().getAbsolutePath());
                    data.putString("result", resultFile.getAbsolutePath());
                    m.setData(data);
                    m.replyTo = replyMessenger;
                    offlineServiceMessenger.send(m);
                } catch (RemoteException e) {
                    if (!finished[0]) {
                        finished[0] = true;
                        pd.dismiss();
                        toast("无法启动离线引擎进程：" + e.getMessage());
                    }
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                offlineServiceMessenger = null;
                if (finished[0] || gen != offlineGen) return;
                finished[0] = true;
                pd.dismiss();
                toast(aiCancelled ? "已取消打分"
                    : "离线引擎进程异常退出，App 没有闪退，可重试或改用云端打分");
            }
            @Override public void onBindingDied(ComponentName name) {
                onServiceDisconnected(name);
            }
        };
        boolean bound;
        try {
            bound = bindService(new Intent(this, OfflineService.class),
                offlineConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) { bound = false; }
        if (!bound) {
            finished[0] = true;
            ui.post(() -> { pd.dismiss();
                toast("无法启动离线引擎进程，可改用云端打分"); });
        }
    }
    /** Render the word-by-word result and persist the score per cue. */
    private void showShadowScore(String ref, String heard, long refMs,
            long hypMs, Core.Item it, int cueIdx) {
        Core.ShadowScore sc = Core.scoreShadowing(ref, heard, refMs, hypMs);
        String summary = sc.score + " 分 · 准确率 " + sc.accuracy
            + "% · 完整度 " + sc.completeness + "%"
            + (sc.fluency >= 0 ? " · 流畅度 " + sc.fluency + "%" : "")
            + "（读对 " + sc.correct + "/" + sc.refCount + " 词）";
        if (it != null && cueIdx >= 0)
            prefs.edit().putString(shadowScoreKey(it.id, cueIdx), summary)
                .apply();
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(summary).append("\n\n");
        int green = Color.parseColor("#16A34A");
        int red = Color.parseColor("#DC2626");
        int amber = Color.parseColor("#D97706");
        for (Core.ShadowWord w : sc.words) {
            String shown = w.status == 3 ? "+" + w.hyp
                : w.status == 1 ? w.ref + "(" + w.hyp + ")" : w.ref;
            int start = sb.length();
            sb.append(shown).append(' ');
            int color = w.status == 0 ? green
                : w.status == 3 ? amber : red;
            sb.setSpan(new ForegroundColorSpan(color), start,
                start + shown.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (w.status == 2)
                sb.setSpan(new StrikethroughSpan(), start,
                    start + shown.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        sb.append("\n\n绿色读对 · 红色错读（括号里是你读的）/漏读（划线）"
            + " · 橙色多读\n识别到：")
            .append(heard == null || heard.trim().isEmpty()
                ? "（没识别出声音，靠近麦克风再读一遍）" : heard.trim());
        if (shadowScoreView != null) shadowScoreView.setText(sb);
        else new AlertDialog.Builder(this).setTitle("跟读打分")
            .setMessage(sb).setPositiveButton("知道了", null).show();
    }
    private void toggleRecord() {
        if (recording) { stopRecord(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_REC);
            return;
        }
        try {
            recordFile = new File(getCacheDir(), "shadow.m4a");
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setOutputFile(recordFile.getAbsolutePath());
            recorder.prepare(); recorder.start();
            recording = true;
            recordStartMs = System.currentTimeMillis(); recordDurMs = 0;
            if (recordBtn != null) recordBtn.setText("停止录音");
            if (player != null && prepared && player.isPlaying()) {
                player.pause();
                if (playBtn != null) playBtn.setText("▶");
            }
            stopTtsSample();
        } catch (Exception e) { toast("录音失败：" + e.getMessage()); }
    }
    private void stopRecord() {
        try { recorder.stop(); } catch (Exception ignored) {}
        try { recorder.release(); } catch (Exception ignored) {}
        recorder = null; recording = false;
        recordDurMs = Math.max(0, System.currentTimeMillis() - recordStartMs);
        if (recordBtn != null) recordBtn.setText("开始跟读录音");
        toast("录音完成，点「打分」逐词对比，或交替回放原声与录音");
    }
    private void playRecording() {
        if (recordFile == null || !recordFile.exists()) { toast("还没有录音，先点「开始跟读录音」"); return; }
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(recordFile.getAbsolutePath());
            mp.setOnCompletionListener(MediaPlayer::release);
            mp.prepare(); mp.start();
        } catch (Exception e) { toast("回放失败：" + e.getMessage()); }
    }

    // ---------- file picking / loading ----------
    private void pickFile(int req, String[] types) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(types.length == 1 ? types[0] : "*/*");
        if (types.length > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types);
        startActivityForResult(i, req);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_MEDIA) {
            String name = queryName(uri);
            ProgressDialog pd = progress("正在导入媒体…");
            io.execute(() -> {
                try {
                    File f = copyToMedia(uri, name);
                    ui.post(() -> {
                        pd.dismiss();
                        Core.Item it = registerItem(f, name, "本地", "本地导入");
                        openItem(it, false);
                    });
                } catch (Exception e) {
                    ui.post(() -> { pd.dismiss(); toast("导入失败：" + e.getMessage()); });
                }
            });
        } else if (req == REQ_SUB_EN || req == REQ_SUB_ZH) {
            boolean zh = req == REQ_SUB_ZH;
            io.execute(() -> {
                try {
                    String text = readAll(getContentResolver().openInputStream(uri));
                    List<Core.Cue> parsed = Core.parseSubtitles(text);
                    ui.post(() -> {
                        if (parsed.isEmpty()) { toast("没解析出字幕，请确认是 SRT/VTT/LRC 文件"); return; }
                        markExternalSubs(currentItem, true); // v0.28 imported
                        if (zh) attachTranslation(parsed);
                        else {
                            // keep existing translations by re-aligning
                            List<Core.Cue> oldZh = new ArrayList<>();
                            for (Core.Cue q : cues) if (!q.translation.isEmpty())
                                oldZh.add(new Core.Cue(q.startMs, q.endMs, q.translation));
                            cues = parsed;
                            if (!oldZh.isEmpty()) Core.alignTranslations(cues, oldZh);
                            currentCue = -1;
                            saveCuesForItem();
                            refreshPlayerAfterCues("已导入英文字幕 " + parsed.size() + " 句");
                        }
                    });
                } catch (Exception e) { ui.post(() -> toast("字幕读取失败：" + e.getMessage())); }
            });
        }
    }

    private void attachTranslation(List<Core.Cue> zh) {
        if (cues.isEmpty()) { toast("先导入英文字幕，再导入中文译文对齐"); return; }
        int matched = Core.alignTranslations(cues, zh);
        saveCuesForItem();
        refreshPlayerAfterCues("中文译文已对齐 " + matched + "/" + cues.size() + " 句");
    }

    private void refreshPlayerAfterCues(String msg) {
        if (!onPlayerScreen) buildPlayerScreen();
        if (statsView != null) statsView.setText(statsText());
        if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
        toast(msg);
    }

    private String queryName(Uri uri) {
        String name = "media";
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.getString(idx) != null) name = c.getString(idx);
            }
        } catch (Exception ignored) {}
        return name;
    }

    private File copyToMedia(Uri uri, String name) throws Exception {
        File out = new File(mediaDir(), name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        return out;
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line; while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    // ---------- settings / help ----------
    private EditText field(LinearLayout parent, String label, String value, boolean secret) {
        parent.addView(tv(label, 13, GRAY));
        EditText et = new EditText(this);
        et.setText(value); et.setSingleLine(true);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        parent.addView(et);
        return et;
    }
    /** Settings is a bottom-nav page now; old callers land on that tab. */
    private void showSettings() { buildMainScreen(3); }

    // ---------- v0.17: per-provider AI config slots ----------
    /** Snapshot of every AI-config pref key as a plain map for Core slot logic. */
    private java.util.Map<String, String> aiSlotPrefsMap() {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        for (String k : new String[]{"ai_base", "ai_key", "ai_model", "ai_chat_model",
                "ai_active_provider"})
            m.put(k, prefs.getString(k, ""));
        for (String id : Core.AI_PROVIDER_IDS)
            for (String f : new String[]{"base", "key", "model", "chat_model"})
                m.put(Core.aiSlotPrefKey(id, f), prefs.getString(Core.aiSlotPrefKey(id, f), ""));
        return m;
    }
    private void writeAiSlotPrefsMap(java.util.Map<String, String> m) {
        SharedPreferences.Editor e = prefs.edit();
        for (java.util.Map.Entry<String, String> en : m.entrySet())
            e.putString(en.getKey(), en.getValue() == null ? "" : en.getValue());
        e.apply();
    }
    /** Classify the old single AI config into its provider slot once; keeps its Key. */
    private void ensureAiSlotsMigrated() {
        java.util.Map<String, String> m = aiSlotPrefsMap();
        Core.migrateAiSlots(m);
        writeAiSlotPrefsMap(m);
    }

    private View settingsContent() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL); // before adding children, so default layout params are full-width
        TextView title = tv("设置", 26, INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(16), dp(14), dp(16), dp(4));
        body.addView(title);
        TextView note = tv("所有密钥只保存在本机 App 私有存储，SecretKey / API Key 不要外传。", 13, GRAY);
        note.setPadding(dp(16), 0, dp(16), dp(6));
        body.addView(note);

        LinearLayout baidu = card();
        baidu.addView(settingsCardTitle("☁ 百度网盘"));
        final EditText appKey = field(baidu, "百度开放平台 AppKey", prefs.getString("bd_appkey", ""), false);
        final EditText secret = field(baidu, "百度开放平台 SecretKey", prefs.getString("bd_secret", ""), true);
        final EditText redirect = field(baidu, "百度回调地址（默认 oob）", prefs.getString("bd_redirect", "oob"), false);
        baidu.addView(tv(prefs.getString("bd_access", "").isEmpty()
            ? "授权状态：未授权（填好后到「百度网盘」里授权）" : "授权状态：已保存授权令牌", 13, GRAY));
        body.addView(baidu);

        LinearLayout ai = card();
        ai.addView(settingsCardTitle("AI 接口（自备）"));
        ai.addView(tv("服务商（四家配置分别保存，切换无缝保留各自的 Key 和模型）", 13, GRAY));
        // v0.22: 2x2 grid so all four providers fit one screen, no swiping
        final TextView sfChip = chip("硅基流动", false, null);
        final TextView bailianChip = chip("阿里云百炼", false, null);
        final TextView zhipuChip = chip("智谱GLM", false, null);
        final TextView groqChip = chip("Groq", false, null);
        ai.addView(chipGridRow(sfChip, bailianChip));
        ai.addView(chipGridRow(zhipuChip, groqChip));
        ai.addView(tv("免费性质：硅基流动长期免费（限流）；智谱GLM 对话 glm-4.7-flash 长期免费"
            + "（限流，需 +86 手机号注册并实名），转录付费且单次≤30秒、不适合整篇，智谱主要解决翻译；"
            + "阿里云百炼新用户免费额度 90 天（转录/对话每模型 100 万 Token，华北2·北京），"
            + "到期或用完默认转按量付费，注册需实名、地域务必选华北2（北京），"
            + "建议在百炼控制台开启「免费额度用完即停」防扣费；Groq 长期免费但需科学上网。"
            + "硅基流动、百炼、智谱均大陆可直连。百炼转录走同步接口、本地文件直传、真实句级时间戳，"
            + "单文件最长约 5 分钟；paraformer 等异步转写需公网文件地址，本地文件用不了，故未接入。"
            + "硅基流动对话可选免费翻译专用模型 Hunyuan-MT-7B（快）。"
            + "四家的地址、Key、模型各自保存：在每家下面各填一次 Key 保存，"
            + "之后点上方切换就自动载入那家的配置，保存设置后该家生效"
            + "（硅基流动/百炼 sk- 开头、智谱 id.secret 格式、Groq gsk_ 开头，四家 Key 不通用）。", 12, GRAY));
        // v0.17: fields show the slot of the provider being edited (starts as
        // the active provider); switching stashes the current fields back into
        // their own slot first, then loads the target slot — Keys never cross.
        final java.util.Map<String, String> slotMap = aiSlotPrefsMap();
        Core.migrateAiSlots(slotMap);
        final String[] editingProvider = {Core.activeAiProvider(slotMap)};
        final String[] activeProvider = {editingProvider[0]};
        String[] initialSlot = Core.loadAiSlot(slotMap, editingProvider[0]);
        final EditText aiBase = field(ai, "AI 接口 Base URL（OpenAI 兼容）", initialSlot[0], false);
        final EditText aiKey = field(ai, "AI API Key", initialSlot[1], true);
        final EditText aiModel = field(ai, "转录模型（AI字幕）", initialSlot[2], false);
        // v0.16: model quick choices follow the provider in the Base URL —
        // SiliconFlow choices under SiliconFlow, Groq choices under Groq,
        // none for a custom/unknown provider (manual entry only).
        final LinearLayout transcribeOptions = new LinearLayout(this);
        transcribeOptions.setOrientation(LinearLayout.VERTICAL);
        ai.addView(transcribeOptions);
        final EditText chatModel = field(ai, "对话模型（翻译/解析）", initialSlot[3], false);
        final LinearLayout chatOptions = new LinearLayout(this);
        chatOptions.setOrientation(LinearLayout.VERTICAL);
        ai.addView(chatOptions);
        final TextView aiHint = tv("", 12, GRAY);
        aiHint.setPadding(0, dp(6), 0, 0);
        ai.addView(aiHint);
        final Runnable[] refreshModelOptions = new Runnable[1];
        refreshModelOptions[0] = () -> {
            String id = Core.presetIdForBase(aiBase.getText().toString());
            addModelOptions(transcribeOptions, id, true, aiModel, refreshModelOptions[0]);
            addModelOptions(chatOptions, id, false, chatModel, refreshModelOptions[0]);
        };
        final Runnable[] paintPreset = new Runnable[1];
        paintPreset[0] = () -> {
            for (Object[] pair : new Object[][]{
                    {sfChip, Core.PRESET_SILICONFLOW}, {bailianChip, Core.PRESET_BAILIAN},
                    {zhipuChip, Core.PRESET_ZHIPU}, {groqChip, Core.PRESET_GROQ}}) {
                TextView c = (TextView) pair[0];
                String id = (String) pair[1];
                boolean editing = id.equals(editingProvider[0]);
                boolean configured = editing
                    ? !aiKey.getText().toString().trim().isEmpty()
                    : Core.aiProviderConfigured(slotMap, id);
                c.setText(Core.providerDisplayName(id)
                    + (configured ? "（已配置）" : "（未填Key）")
                    + (id.equals(activeProvider[0]) ? "·生效中" : ""));
                c.setBackground(rounded(editing ? BLUE : BG, 18));
                c.setTextColor(editing ? Color.WHITE : INK);
            }
            refreshModelOptions[0].run();
        };
        // manual Base URL edits switch the option area by domain immediately
        TextWatcher paintWatcher = new TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(Editable e) { paintPreset[0].run(); }
        };
        aiBase.addTextChangedListener(paintWatcher);
        aiKey.addTextChangedListener(paintWatcher);
        TextWatcher modelWatcher = new TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(Editable e) { refreshModelOptions[0].run(); }
        };
        aiModel.addTextChangedListener(modelWatcher);
        chatModel.addTextChangedListener(modelWatcher);
        // Stash the fields into the slot they belong to (by domain/Key prefix),
        // so unsaved edits survive a provider switch.
        final Runnable stashCurrentSlot = () -> {
            String[] cur = {aiBase.getText().toString(), aiKey.getText().toString(),
                aiModel.getText().toString(), chatModel.getText().toString()};
            Core.stashAiSlot(slotMap, Core.providerIdForConfig(cur[0], cur[1]), cur);
            writeAiSlotPrefsMap(slotMap);
        };
        java.util.function.Consumer<String> applyPreset = id -> {
            if (id.equals(editingProvider[0])) { paintPreset[0].run(); return; }
            stashCurrentSlot.run();
            editingProvider[0] = id;
            String[] slot = Core.loadAiSlot(slotMap, id);
            aiBase.setText(slot[0]);
            aiKey.setText(slot[1]);
            aiModel.setText(slot[2]);
            chatModel.setText(slot[3]);
            paintPreset[0].run();
            boolean configured = !slot[1].trim().isEmpty();
            aiHint.setText("已切换到" + Core.providerDisplayName(id)
                + "（" + Core.providerFreeNote(id) + "），"
                + (configured ? "使用其保存的 Key 和模型。"
                    : "该服务商尚未填 Key，请填入它自己的 Key（"
                        + (Core.PRESET_GROQ.equals(id) ? "gsk_ 开头"
                            : Core.PRESET_BAILIAN.equals(id) ? "sk- 开头，地域华北2·北京"
                            : Core.PRESET_ZHIPU.equals(id) ? "id.secret 格式，中间有点"
                            : "sk- 开头") + "）。")
                + "点「保存设置」后" + Core.providerDisplayName(id) + "生效"
                + (id.equals(activeProvider[0]) ? "。" : "（当前生效的仍是"
                    + Core.providerDisplayName(activeProvider[0]) + "）。")
                + "可先点「测试连接」验证这一套配置。");
            toast("已切换到" + Core.providerDisplayName(id) + "，记得保存设置");
        };
        sfChip.setOnClickListener(v -> applyPreset.accept(Core.PRESET_SILICONFLOW));
        bailianChip.setOnClickListener(v -> applyPreset.accept(Core.PRESET_BAILIAN));
        zhipuChip.setOnClickListener(v -> applyPreset.accept(Core.PRESET_ZHIPU));
        groqChip.setOnClickListener(v -> applyPreset.accept(Core.PRESET_GROQ));
        pressable(sfChip); pressable(bailianChip); pressable(zhipuChip); pressable(groqChip);
        aiHint.setText("当前生效：" + Core.providerDisplayName(activeProvider[0])
            + "（" + Core.providerFreeNote(activeProvider[0]) + "）"
            + "。点上方其他服务商可切换查看/填写它的配置，四家互不影响。");
        paintPreset[0].run();
        Button testAi = btn("测试连接", v -> testAiConnection(
            aiBase.getText().toString().trim(), aiKey.getText().toString().trim(), aiHint));
        fullWidth(testAi);
        ai.addView(testAi);
        body.addView(ai);

        // v0.19: offline transcription card (local SenseVoiceSmall, free)
        LinearLayout offline = card();
        offline.addView(settingsCardTitle("离线转录（本地·免费）"));
        offline.addView(tv("字幕来源（播放页「AI字幕」按钮按此生成；播放页「⋮」菜单也可单次选「离线生成字幕」）", 13, GRAY));
        final String[] subtitleSource = {prefs.getString("subtitle_source",
            Core.SUBTITLE_SOURCE_CLOUD)};
        LinearLayout sourceRow = row();
        sourceRow.setPadding(0, dp(6), 0, dp(2));
        final TextView cloudChip = chip("云端 AI", false, null);
        final TextView offlineChip = chip("离线转录", false, null);
        final Runnable[] paintSource = new Runnable[1];
        paintSource[0] = () -> {
            boolean off = Core.SUBTITLE_SOURCE_OFFLINE.equals(subtitleSource[0]);
            cloudChip.setBackground(rounded(off ? BG : BLUE, 18));
            cloudChip.setTextColor(off ? INK : Color.WHITE);
            offlineChip.setBackground(rounded(off ? BLUE : BG, 18));
            offlineChip.setTextColor(off ? Color.WHITE : INK);
        };
        cloudChip.setOnClickListener(v -> {
            subtitleSource[0] = Core.SUBTITLE_SOURCE_CLOUD;
            prefs.edit().putString("subtitle_source", Core.SUBTITLE_SOURCE_CLOUD).apply();
            paintSource[0].run();
            toast("字幕来源已切换为云端 AI");
        });
        offlineChip.setOnClickListener(v -> {
            subtitleSource[0] = Core.SUBTITLE_SOURCE_OFFLINE;
            prefs.edit().putString("subtitle_source", Core.SUBTITLE_SOURCE_OFFLINE).apply();
            paintSource[0].run();
            toast("ready".equals(Core.offlineModelState(
                    offlineModelFile().length(), offlineTokensFile().length(), offlinePartBytes()))
                ? "字幕来源已切换为离线转录（本地·免费）"
                : "字幕来源已切换为离线转录，请先下载下方模型");
        });
        pressable(cloudChip); pressable(offlineChip);
        sourceRow.addView(cloudChip); sourceRow.addView(offlineChip);
        offline.addView(sourceRow);
        paintSource[0].run();
        // v0.22: recognition language — English default stops intro music
        // being misheard as Japanese kana ("で。"); auto for mixed audio.
        offline.addView(tv("离线识别语言（英文材料选「英文」，中英混杂选「自动识别」）", 13, GRAY));
        final String[] offlineLang = {prefs.getString("offline_language", "en")};
        final TextView langEnChip = chip("英文（推荐）", false, null);
        final TextView langAutoChip = chip("自动识别", false, null);
        final Runnable[] paintLang = new Runnable[1];
        paintLang[0] = () -> {
            boolean en = !"auto".equals(offlineLang[0]);
            langEnChip.setBackground(rounded(en ? BLUE : BG, 18));
            langEnChip.setTextColor(en ? Color.WHITE : INK);
            langAutoChip.setBackground(rounded(en ? BG : BLUE, 18));
            langAutoChip.setTextColor(en ? INK : Color.WHITE);
        };
        langEnChip.setOnClickListener(v -> {
            offlineLang[0] = "en";
            prefs.edit().putString("offline_language", "en").apply();
            paintLang[0].run();
            toast("离线识别语言：英文");
        });
        langAutoChip.setOnClickListener(v -> {
            offlineLang[0] = "auto";
            prefs.edit().putString("offline_language", "auto").apply();
            paintLang[0].run();
            toast("离线识别语言：自动识别");
        });
        pressable(langEnChip); pressable(langAutoChip);
        offline.addView(chipGridRow(langEnChip, langAutoChip));
        paintLang[0].run();
        offline.addView(tv("SenseVoiceSmall 本地模型（中英日韩粤、带标点、逐词时间戳），"
            + "下载约 240MB 到 App 私有目录后断网可用、不需 API Key、不限文件大小；"
            + "仅支持 arm64-v8a 设备。自动中文译文按下方「译文来源」生成"
            + "（遵循「AI字幕后自动生成译文」开关）；译文来源切到离线翻译并下载模型、后，"
            + "转录+翻译全程断网可用。"
            + "预计 1 分钟音频约数秒到十几秒（视手机性能）。", 12, GRAY));
        offlineStatusView = tv("", 13, INK);
        offlineStatusView.setPadding(0, dp(8), 0, dp(4));
        offline.addView(offlineStatusView);
        LinearLayout offlineBtnRow = row();
        offlineDownloadBtn = btn("下载模型（约240MB）", v -> confirmDownloadOfflineModel());
        Button offlineDeleteBtn = btn("删除模型", v -> confirmDeleteOfflineModel());
        offlineBtnRow.addView(offlineDownloadBtn);
        offlineBtnRow.addView(offlineDeleteBtn);
        offline.addView(offlineBtnRow);
        // v0.20: crash/step log for diagnosing offline failures
        LinearLayout logBtnRow = row();
        Button viewLogBtn = btn("查看崩溃日志", v -> showCrashLogDialog());
        Button copyLogBtn = btn("复制日志", v -> copyCrashLog());
        logBtnRow.addView(viewLogBtn);
        logBtnRow.addView(copyLogBtn);
        offline.addView(logBtnRow);
        // v0.21: one-tap engine self-test (native load + model + decode)
        LinearLayout selfTestRow = row();
        Button selfTestBtn = btn("测试离线引擎", v -> runOfflineSelfTest());
        selfTestRow.addView(selfTestBtn);
        offline.addView(selfTestRow);
        refreshOfflineStatus();
        body.addView(offline);

        // v0.30: offline translation card; v0.44 sources: cloud/offline only.
        LinearLayout mt = card();
        mt.addView(settingsCardTitle("离线翻译（本地·免费）"));
        mt.addView(tv("译文来源（「AI译文」/自动译文/重新翻译/标题译题按此生成；离线逐句对应、不会错位）", 13, GRAY));
        final String[] translateSource = {Core.normalizeTranslateSource(
            prefs.getString("translate_source", Core.TRANSLATE_SOURCE_CLOUD))};
        LinearLayout mtSourceRow = row();
        mtSourceRow.setPadding(0, dp(6), 0, dp(2));
        final TextView mtCloudChip = chip("云端 AI", false, null);
        final TextView mtOfflineChip = chip("离线翻译", false, null);
        for (TextView c : new TextView[]{mtCloudChip, mtOfflineChip}) {
            c.setTextSize(12.5f);
            c.setPadding(dp(10), dp(7), dp(10), dp(7));
            c.setSingleLine(true);
        }
        final Runnable[] paintMtSource = new Runnable[1];
        paintMtSource[0] = () -> {
            String src = translateSource[0];
            mtCloudChip.setBackground(rounded(
                Core.TRANSLATE_SOURCE_CLOUD.equals(src) ? BLUE : BG, 18));
            mtCloudChip.setTextColor(
                Core.TRANSLATE_SOURCE_CLOUD.equals(src) ? Color.WHITE : INK);
            mtOfflineChip.setBackground(rounded(
                Core.TRANSLATE_SOURCE_OFFLINE.equals(src) ? BLUE : BG, 18));
            mtOfflineChip.setTextColor(
                Core.TRANSLATE_SOURCE_OFFLINE.equals(src) ? Color.WHITE : INK);
        };
        mtCloudChip.setOnClickListener(v -> {
            translateSource[0] = Core.TRANSLATE_SOURCE_CLOUD;
            prefs.edit().putString("translate_source",
                Core.TRANSLATE_SOURCE_CLOUD).apply();
            paintMtSource[0].run();
            toast("译文来源已切换为云端 AI");
        });
        mtOfflineChip.setOnClickListener(v -> {
            translateSource[0] = Core.TRANSLATE_SOURCE_OFFLINE;
            prefs.edit().putString("translate_source",
                Core.TRANSLATE_SOURCE_OFFLINE).apply();
            paintMtSource[0].run();
            toast(offlineModelReadyNow()
                ? "译文来源已切换为离线翻译（本地·免费）"
                : "译文来源已切换为离线翻译，请先下载下方模型");
        });
        pressable(mtCloudChip); pressable(mtOfflineChip);
        mtSourceRow.addView(mtCloudChip); mtSourceRow.addView(mtOfflineChip);
        HorizontalScrollView mtSourceScroll = new HorizontalScrollView(this);
        mtSourceScroll.setHorizontalScrollBarEnabled(false);
        mtSourceScroll.addView(mtSourceRow);
        mt.addView(mtSourceScroll);
        paintMtSource[0].run();
        mt.addView(tv("离线翻译模型（二选一，默认 Hy-MT；已下载的 OPUS-MT 不会被删，"
            + "Hy-MT 没下载时自动用 OPUS-MT）", 13, GRAY));
        final String[] offlineEngine = {offlineEnginePref()};
        LinearLayout engineRow = row();
        engineRow.setPadding(0, dp(6), 0, dp(2));
        final TextView hymtChip = chip("Hy-MT（推荐·约440MB）", false, null);
        final TextView opusChip = chip("OPUS-MT（约119MB）", false, null);
        for (TextView c : new TextView[]{hymtChip, opusChip}) {
            c.setTextSize(12.5f);
            c.setPadding(dp(10), dp(7), dp(10), dp(7));
            c.setSingleLine(true);
        }
        final Runnable[] paintEngine = new Runnable[1];
        paintEngine[0] = () -> {
            boolean hymt = Core.OFFLINE_ENGINE_HYMT.equals(offlineEngine[0]);
            hymtChip.setBackground(rounded(hymt ? BLUE : BG, 18));
            hymtChip.setTextColor(hymt ? Color.WHITE : INK);
            opusChip.setBackground(rounded(hymt ? BG : BLUE, 18));
            opusChip.setTextColor(hymt ? INK : Color.WHITE);
        };
        hymtChip.setOnClickListener(v -> {
            offlineEngine[0] = Core.OFFLINE_ENGINE_HYMT;
            prefs.edit().putString("offline_mt_engine",
                Core.OFFLINE_ENGINE_HYMT).apply();
            paintEngine[0].run();
            toast("ready".equals(hymtModelStateNow())
                ? "离线翻译模型已切换为 Hy-MT"
                : "离线翻译模型已切换为 Hy-MT，请先下载下方模型（约440MB）");
        });
        opusChip.setOnClickListener(v -> {
            offlineEngine[0] = Core.OFFLINE_ENGINE_OPUS;
            prefs.edit().putString("offline_mt_engine",
                Core.OFFLINE_ENGINE_OPUS).apply();
            paintEngine[0].run();
            toast("离线翻译模型已切换为 OPUS-MT");
        });
        pressable(hymtChip); pressable(opusChip);
        engineRow.addView(hymtChip); engineRow.addView(opusChip);
        mt.addView(engineRow);
        paintEngine[0].run();
        mt.addView(tv("腾讯 Hy-MT1.5-1.8B 1.25bit 本地翻译模型，下载约 440MB 后断网可用、"
            + "不需 API Key，逐句带上一句上下文翻译，效果明显好于 OPUS-MT；"
            + "与离线转录搭配可全程离线生成双语字幕。仅支持 arm64-v8a 设备，"
            + "逐句速度取决于手机性能，长时间翻译可能发热。Powered by Tencent HY。", 12, GRAY));
        hymtStatusView = tv("", 13, INK);
        hymtStatusView.setPadding(0, dp(8), 0, dp(4));
        mt.addView(hymtStatusView);
        LinearLayout hymtBtnRow = row();
        hymtDownloadBtn = btn("下载 Hy-MT（约440MB）", v -> confirmDownloadHymtModel());
        Button hymtDeleteBtn = btn("删除 Hy-MT", v -> confirmDeleteHymtModel());
        hymtBtnRow.addView(hymtDownloadBtn);
        hymtBtnRow.addView(hymtDeleteBtn);
        mt.addView(hymtBtnRow);
        refreshHymtStatus();
        mt.addView(tv("OPUS-MT 英译中本地模型（旧模型，保留可选），下载约 119MB 后断网可用；"
            + "逐句翻译，日常对话质量够用，长难句和专有名词较弱。", 12, GRAY));
        mtStatusView = tv("", 13, INK);
        mtStatusView.setPadding(0, dp(8), 0, dp(4));
        mt.addView(mtStatusView);
        LinearLayout mtBtnRow = row();
        mtDownloadBtn = btn("下载模型（约119MB）", v -> confirmDownloadMtModel());
        Button mtDeleteBtn = btn("删除模型", v -> confirmDeleteMtModel());
        mtBtnRow.addView(mtDownloadBtn);
        mtBtnRow.addView(mtDeleteBtn);
        mt.addView(mtBtnRow);
        refreshMtStatus();
        body.addView(mt);

        // v0.39 background playback note (Xiaomi battery guidance)
        LinearLayout bg = card();
        bg.addView(settingsCardTitle("后台播放与跟读打分"));
        bg.addView(tv("播放中切到后台或锁屏会继续播放，通知栏可暂停/恢复、"
            + "跳上一句/下一句；视频切后台只播声音，回来画面自动恢复。"
            + "若小米手机后台被杀导致停播：到系统设置 → 应用 → 精听跟读 → "
            + "省电策略选「无限制」，并允许自启动/后台运行（不强制，"
            + "按需设置）。跟读打分在播放页「跟读原文」里：录音后点「打分」"
            + "逐词对比，优先离线模型（免费无网），没下载模型时用已配置的"
            + "云端转录（Groq 需科学上网）；录音只用于当次打分与本地回放。",
            12, GRAY));
        body.addView(bg);

        LinearLayout play = card();
        play.addView(settingsCardTitle("播放与字幕"));
        final CheckBox autoTranslate = new CheckBox(this);
        autoTranslate.setText("AI字幕后自动生成译文");
        autoTranslate.setChecked(prefs.getBoolean("ai_auto_translate", true));
        autoTranslate.setPadding(0, dp(6), 0, dp(6));
        play.addView(autoTranslate);
        final CheckBox autoPronounce = new CheckBox(this);
        autoPronounce.setText("长按单词时自动朗读（默认关，点「朗读」才读）");
        autoPronounce.setChecked(prefs.getBoolean("auto_pronounce_word",
            Core.AUTO_PRONOUNCE_DEFAULT));
        autoPronounce.setPadding(0, dp(2), 0, dp(2));
        play.addView(autoPronounce);
        final CheckBox smartSegment = new CheckBox(this);
        smartSegment.setText("AI 智能断句（一句一段）");
        smartSegment.setChecked(prefs.getBoolean("ai_smart_segment", true));
        smartSegment.setPadding(0, dp(2), 0, dp(2));
        play.addView(smartSegment);
        play.addView(tv("AI字幕自动断成一句一段；转录几乎没有标点时，用对话模型补标点断句"
            + "（只断句不改词，失败自动降级为按词数切分）。", 12, GRAY));
        play.addView(tv("点词看翻译的方式", 13, GRAY));
        final int[] wordMode = {prefs.getInt("word_tap_mode", Core.WORD_TAP_LONG_PRESS)};
        LinearLayout modeRow = row();
        modeRow.setPadding(0, dp(6), 0, dp(2));
        final TextView longChip = chip("长按单词翻译（推荐）", wordMode[0] == Core.WORD_TAP_LONG_PRESS, null);
        final TextView clickChip = chip("单击单词翻译（旧）", wordMode[0] == Core.WORD_TAP_CLICK, null);
        Runnable paintMode = () -> {
            longChip.setBackground(rounded(wordMode[0] == Core.WORD_TAP_LONG_PRESS ? BLUE : BG, 18));
            longChip.setTextColor(wordMode[0] == Core.WORD_TAP_LONG_PRESS ? Color.WHITE : INK);
            clickChip.setBackground(rounded(wordMode[0] == Core.WORD_TAP_CLICK ? BLUE : BG, 18));
            clickChip.setTextColor(wordMode[0] == Core.WORD_TAP_CLICK ? Color.WHITE : INK);
        };
        longChip.setOnClickListener(v -> { wordMode[0] = Core.WORD_TAP_LONG_PRESS; paintMode.run(); });
        clickChip.setOnClickListener(v -> { wordMode[0] = Core.WORD_TAP_CLICK; paintMode.run(); });
        pressable(longChip); pressable(clickChip);
        modeRow.addView(longChip); modeRow.addView(clickChip);
        play.addView(modeRow);
        play.addView(tv("长按模式下：单击句子任意位置播放该句，长按单词看翻译，不会误触。", 12, GRAY));
        body.addView(play);

        LinearLayout saveCard = card();
        Button save = btn("保存设置", v -> {
            prefs.edit()
                .putString("bd_appkey", appKey.getText().toString().trim())
                .putString("bd_secret", secret.getText().toString().trim())
                .putString("bd_redirect", redirect.getText().toString().trim().isEmpty()
                    ? "oob" : redirect.getText().toString().trim())
                .putBoolean("ai_auto_translate", autoTranslate.isChecked())
                .putBoolean("ai_smart_segment", smartSegment.isChecked())
                .putBoolean("auto_pronounce_word", autoPronounce.isChecked())
                .putInt("word_tap_mode", wordMode[0])
                .apply();
            // v0.17: save into this provider's own slot and make it active;
            // the other provider's saved config is left untouched.
            String[] cur = {aiBase.getText().toString(), aiKey.getText().toString(),
                aiModel.getText().toString(), chatModel.getText().toString()};
            String id = Core.providerIdForConfig(cur[0], cur[1]);
            Core.activateAiSlot(slotMap, id, cur);
            writeAiSlotPrefsMap(slotMap);
            editingProvider[0] = id;
            activeProvider[0] = id;
            paintPreset[0].run();
            aiHint.setText("已保存，当前生效：" + Core.providerDisplayName(id)
                + "。其他服务商的配置已保留，点上方切换即可。");
            toast("已保存，当前生效：" + Core.providerDisplayName(id));
        });
        fullWidth(save);
        save.setBackground(rounded(BLUE, 14));
        save.setTextColor(Color.WHITE);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        saveCard.addView(save);
        body.addView(saveCard);

        LinearLayout about = card();
        about.addView(settingsCardTitle("关于"));
        about.addView(tv("精听跟读 " + appVersionLabel() + " · 原创原型\n百度网盘与 AI 功能都使用你自己填写的凭证。", 13, GRAY));
        Button help = btn("使用说明", v -> showHelp());
        fullWidth(help);
        about.addView(help);
        body.addView(about);
        return scrollOf(body);
    }

    private TextView settingsCardTitle(String t) {
        TextView v = tv(t, 16, INK);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, 0, 0, dp(8));
        return v;
    }

    /** Short chip label for a quick-choice model id. */
    private String modelChipLabel(String model) {
        if (Core.SILICONFLOW_TRANSCRIBE_MODEL.equals(model)) return "SenseVoiceSmall（免费·默认）";
        if (Core.SILICONFLOW_TRANSCRIBE_MODEL_PAID.equals(model)) return "Qwen3-ASR-1.7B（付费约¥0.0132/分钟）";
        if (Core.SILICONFLOW_CHAT_MODEL_TRANSLATE.equals(model))
            return "Hunyuan-MT-7B（免费·翻译专用·快）";
        if (Core.SILICONFLOW_CHAT_MODEL.equals(model)) return "Qwen3-8B（免费·默认）";
        if (Core.SILICONFLOW_CHAT_MODEL_ALT.equals(model)) return "GLM-4-9B-0414（免费）";
        if (Core.GROQ_TRANSCRIBE_MODEL.equals(model)) return "whisper-large-v3-turbo（默认·快）";
        if (Core.GROQ_TRANSCRIBE_MODEL_ALT.equals(model)) return "whisper-large-v3（更准）";
        if (Core.GROQ_CHAT_MODEL.equals(model)) return "gpt-oss-120b（默认）";
        if (Core.GROQ_CHAT_MODEL_ALT.equals(model)) return "gpt-oss-20b（更快）";
        if (Core.BAILIAN_TRANSCRIBE_MODEL.equals(model))
            return "qwen-audio-3.1-asr-flash（默认·真实时间戳）";
        if (Core.BAILIAN_TRANSCRIBE_MODEL_ALT.equals(model))
            return "qwen3-asr-flash（无时间戳·估算）";
        if (Core.BAILIAN_CHAT_MODEL.equals(model)) return "qwen-flash（默认）";
        if (Core.BAILIAN_CHAT_MODEL_ALT.equals(model)) return "qwen-turbo（备选）";
        if (Core.ZHIPU_CHAT_MODEL.equals(model)) return "glm-4.7-flash（长期免费·默认）";
        if (Core.ZHIPU_CHAT_MODEL_ALT.equals(model)) return "glm-4-flash-250414（免费·备选）";
        if (Core.ZHIPU_TRANSCRIBE_MODEL.equals(model)) return "glm-asr-2512（付费·≤30秒）";
        return model;
    }

    /**
     * Fill a settings model-option area for the current provider only.
     * Unknown/custom provider: no quick choices, manual entry only.
     */
    private void addModelOptions(LinearLayout box, String presetId, boolean transcribe,
                                 EditText field, Runnable refresh) {
        box.removeAllViews();
        String[] models = transcribe ? Core.providerTranscribeModels(presetId)
                                     : Core.providerChatModels(presetId);
        if (models.length == 0) {
            box.addView(tv("自定义服务商：手动填写上方模型名（填硅基流动、阿里云百炼、智谱GLM 或 Groq 的 Base URL 会显示对应快捷选项）", 12, GRAY));
            return;
        }
        box.addView(tv(Core.providerDisplayName(presetId) + (transcribe ? "转录" : "对话")
            + "模型快捷选项（点选填入上方，保存后生效）", 13, GRAY));
        // v0.22: two-per-row grid, fully visible without horizontal swiping
        String current = field.getText().toString().trim();
        for (int i = 0; i < models.length; i += 2) {
            TextView[] pair = new TextView[2];
            for (int j = 0; j < 2 && i + j < models.length; j++) {
                final String m = models[i + j];
                boolean selected = m.equals(current);
                TextView c = chip(modelChipLabel(m), selected, v -> {
                    field.setText(m);
                    refresh.run();
                    toast("已填入模型 " + m + "，记得保存设置");
                });
                c.setBackground(rounded(selected ? BLUE : BG, 18));
                c.setTextColor(selected ? Color.WHITE : INK);
                pair[j] = c;
            }
            if (pair[1] == null) { // odd count: invisible spacer keeps halves
                pair[1] = chip("", false, null);
                pair[1].setVisibility(View.INVISIBLE);
            }
            box.addView(chipGridRow(pair[0], pair[1]));
        }
        String note;
        if (Core.PRESET_BAILIAN.equals(presetId) && transcribe)
            note = "qwen-audio-3.1-asr-flash 为默认：本地文件直传、返回真实句级时间戳，"
                + "单文件最长约 5 分钟，新用户免费额度 100 万 Token（华北2·北京，90 天）；"
                + "qwen3-asr-flash 不返回时间戳，时间轴按句长估算，仅作备选。";
        else if (Core.PRESET_BAILIAN.equals(presetId))
            note = "qwen-flash / qwen-turbo 新用户每模型 100 万免费 Token（华北2·北京，90 天），"
                + "翻译/解析用 qwen-flash 即可；建议控制台开启「免费额度用完即停」防扣费。";
        else if (Core.PRESET_SILICONFLOW.equals(presetId) && transcribe)
            note = "SenseVoiceSmall 免费，断句由 App 自动优化为一句一段；"
                + "Qwen3-ASR-1.7B 按音频时长付费（约 ¥0.0132/分钟，以硅基流动价格页为准），"
                + "会扣账户余额/代金券，不想付费不要选。";
        else if (Core.PRESET_ZHIPU.equals(presetId) && transcribe)
            note = "glm-asr-2512 是付费转录（约 0.72 元/小时），且单次最长 30 秒、文件≤25MB、"
                + "仅 wav/mp3，不适合整篇转录；整篇 AI字幕请切换硅基流动/百炼/Groq，"
                + "智谱主要用来做长期免费的翻译/解析。";
        else if (Core.PRESET_ZHIPU.equals(presetId))
            note = "glm-4.7-flash 长期免费（200K 上下文，需 +86 手机号注册并实名，"
                + "并发按账号等级限流，App 翻译已做 3 路并发+429 退避降并发）；"
                + "glm-4-flash-250414 同为免费备选。";
        else if (Core.PRESET_SILICONFLOW.equals(presetId))
            note = "三个对话模型在硅基流动均免费（有速率限制）：Hunyuan-MT-7B 是翻译专用模型、"
                + "速度快，纯翻译可优先选它；句子解析/点词翻译建议仍用 Qwen3-8B。";
        else if (transcribe)
            note = "Groq 转录模型，免费额度内可用；turbo 更快，whisper-large-v3 更准。";
        else
            note = "Groq 对话模型，免费额度内可用；gpt-oss-120b 质量更好，20b 响应更快。";
        box.addView(tv(note, 12, GRAY));
    }

    private void showHelp() {
        showMarkdownDialog("使用说明", "", ""
            + "## 界面与材料\n\n"
            + "底部四栏 **首页 / 我听 / 我学 / 设置**。首页可搜索材料、继续播放、用快捷入口导入；「我听」里频道收藏是分类大卡片，播放列表是全部材料。\n\n"
            + "- 点「本地导入」选手机音视频，或点「百度网盘」授权后浏览（先在「设置」填百度开放平台 AppKey/SecretKey）\n"
            + "- 网盘里点任意文件夹可 **批量导入此文件夹**（含子文件夹），分类名默认是文件夹名可改；只登记云端条目不下载，点开某篇直接在线播放，同目录同名字幕自动配对\n"
            + "- 长按分类卡片可重命名/删除分类；长按条目或点卡片右侧「⋮」可收藏、移动到分类、下载离线、只删除已下载内容（保留条目）、清除字幕内容（保留条目）、刷新封面、删除条目\n"
            + "- 首页「播客」可搜索英语播客（有 BBC/VOA 等快捷词）或粘贴 RSS 订阅链接；进播客点任意单集直接**试听**（不进材料库），勾选或点「导入」把单集导入材料库（分类=播客名、自动去重），导入后可下载、生成双语字幕精听。播客服务器多在境外，大陆直连不通时会有明确提示\n"
            + "- 分类太多时点「**全部分类 ▾**」一屏选：可搜索分类、看篇数、最近用的排前面（首页和我听一致），不用再横滑找\n"
            + "- 播放列表右上角「批量管理」可多选、全选，底部三种操作分开：**删除所选条目**（从材料库移除，可选同时删 App 内本地文件和字幕）、**清除所选下载**（只删已下载文件释放空间，条目保留恢复云端直播）、**清除所选字幕**（只清英+中字幕清屏，条目和下载保留）、**刷新所选封面**（逐个重新提取封面，带进度可取消）；封面没拉到的条目也可长按单篇「刷新封面」，文件本身无封面会明确提示；操作前都会确认并写清影响范围，**不会删百度网盘原文件，也不会删手机里的本地原文件**\n\n"
            + "### 大分类找材料\n\n"
            + "播放列表顶部搜索框输入编号或关键词即实时过滤（如 `170`、`170 dg`，空格分隔多关键词），纯编号时该编号的篇目排最前，按键盘搜索键定位并高亮；下方可按全部状态/未听/已听/收藏/已下载快捷筛选（后缀用搜索框搜，如 `170 dg`），搜索与筛选只作用于当前分类，批量管理全选也只选搜索结果；列表滚动位置按分类记住，返回时恢复。点「⇅ 推荐排序」打开排序面板：推荐排序按课号数值排列、同课的 dg/pb/rv/pr 聚在一起，也可按时间/标题/最近播放排序，面板顶部编号范围（1~40、41~80…）点选快速定位，排序选择会被记住。\n\n"
            + "## 字幕\n\n"
            + "播放页点「＋字幕」导入英文或中文译文 SRT/VTT/LRC，译文按时间自动对齐；没有字幕时在「设置」填好 AI 接口（大陆网络可选硅基流动/阿里云百炼/智谱GLM，均国内直连，可先「测试连接」），点 **AI字幕** 自动生成英文字幕并同步生成中文译文（单文件上限约 25MB，百炼转录单文件最长约 5 分钟且时间戳真实，智谱转录付费且单次≤30秒不适合整篇，设置里可关自动译文）。已有英文字幕没译文时，点顶栏「AI译文」或任意一句「暂无译文」即可补齐，不用重新转录。\n\n"
            + "**离线转录（本地·免费）**：设置 → 离线转录先下载约 240MB 的 SenseVoiceSmall 模型（建议 WiFi，支持断点续传），把字幕来源切到「离线转录」后点 **AI字幕**，或在播放页「⋮」菜单单次选「离线生成字幕」——断网、无 Key 也能生成带逐词时间戳的英文字幕，不限文件大小（仅 arm64 设备）；中文译文按「译文来源」生成：云端走已配置的对话模型；切到「离线翻译」并在设置下载 Hy-MT 模型（约 440MB，效果更好；旧 OPUS-MT 约 119MB 保留可选）后，转录+翻译全程断网、无 Key 也能生成双语字幕，逐句对应不会错位；英文标题下方会自动显示中文译题（长按标题可重新翻译）。\n\n"
            + "**免费性质**：硅基流动长期免费（限流，对话可选免费翻译专用 Hunyuan-MT-7B）；智谱GLM 对话 glm-4.7-flash 长期免费（限流，需实名）；百炼新用户免费额度 90 天、到期默认收费（建议开「免费额度用完即停」，地域华北2·北京）；Groq 长期免费但需科学上网。\n\n"
            + "AI字幕会自动断成 **一句一段**：长段按句子/从句切分、碎片合并，转录几乎没有标点时用对话模型补标点断句（设置「播放与字幕」里可关「AI 智能断句」）。已有字幕断句不理想时，播放页「⋮」菜单点 **重新断句（一句一段）**，被切分句子的译文会被清除，之后点「AI译文」补齐。译文错位或不满意时，「⋮」菜单可 **清除译文（只清中文）**、**清除字幕内容（英+中清屏，条目保留）** 或 **重新翻译全部**，长按中文行还能 **重新翻译本句**。单句识别错了（截断/多句合并）点译文后浅灰 **✎**：可 **重新识别本句**（只截这一句音频按当前字幕来源重识别并重新翻译，合并句会自动拆开）、**手动修正** 英文/译文、**拆分本句** 或 **合并下一句**，保存即回存字幕。设置里的模型快捷选项按服务商区分：硅基流动、阿里云百炼、智谱GLM、Groq 各显示自己的转录/对话模型，手动改 Base URL 会自动切换。**四家 API 配置分别保存**：在每家下面各填一次 Key 保存，之后点上方服务商切换就自动载入那家的地址、Key 和模型，保存设置后该家生效，切换不会把一家的 Key 带到另一家。译文生成为每批 15 句、3 路并发，限流（429）时自动指数退避并降并发重试。\n\n"
            + "## 精听\n\n"
            + "点任意一句跳转播放；底部工具栏切换倍速、顺序/单曲循环/随机、双语/只英文/只中文/盲听；「章节拆分」按句数或分钟拆章并可循环本章；「⋮」里可开单句循环。\n\n"
            + "## 点读与生词\n\n"
            + "- **单击**字幕句子任意位置（包括单词上）只播放该句，不会误触翻译\n"
            + "- **长按英文单词**弹出语境翻译（用你设置的 AI 接口，结果会缓存），可朗读、收藏\n"
            + "- 单击中文行播放该句，长按中文行看整句对照，句末「解析」讲解长难句\n"
            + "- 播放会在翻译卡打开时暂停，关闭后继续；生词带下划线；「生词本」点开是全景单词卡（释义/词根/记忆法/搭配/例句/配图），「单词训练」按遗忘曲线复习（翻卡/选择/拼写/例句填空）\n"
            + "- 习惯旧方式可在「设置 → 播放与字幕」切换为单击单词翻译\n\n"
            + "## 跟读\n\n"
            + "「跟读原文」录自己的声音，点「打分」逐词对比错读/漏读/多读（优先离线模型免费无网，没下载时用已配置云端转录），可交替回放原声与录音。播放中切后台/锁屏继续播，通知栏可暂停与跳句。句末「解析」用自备 AI 接口讲解长难句。\n\n"
            + "> 原创原型，百度网盘与 AI 功能都使用你自己填写的凭证，密钥只存本机。");
    }

    private void promptText(String title, java.util.function.Consumer<String> ok) {
        promptText(title, "", ok);
    }
    private void promptText(String title, String prefill, java.util.function.Consumer<String> ok) {
        EditText et = new EditText(this);
        et.setText(prefill);
        et.setSelection(et.getText().length());
        new AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("确定", (d, w) -> ok.accept(et.getText().toString()))
            .setNegativeButton("取消", null).show();
    }

    // ---------- HTTP helpers ----------
    private String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000); c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "jingting-android/" + appVersionLabel());
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : readAll(in);
        if (code >= 400) throw new Exception("HTTP " + code + " " + body);
        return body;
    }
    private String httpPostJson(String url, String apiKey, String json) throws Exception {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(20000); c.setReadTimeout(300000);
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + apiKey);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream os = c.getOutputStream()) {
                os.write(json.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = in == null ? "" : readAll(in);
            if (code >= 400) throw new Exception(Core.aiErrorMessage(code, body, url));
            return body;
        } catch (IOException e) {
            throw new Exception(Core.aiNetworkErrorMessage(url,
                e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                aiSlotPrefsMap()));
        }
    }
    /** Settings "测试连接": probe GET {base}/models with the values currently in the fields. */
    private void testAiConnection(String base, String key, TextView hint) {
        String b = base == null ? "" : base.replaceAll("/+$", "");
        if (b.isEmpty()) { hint.setText("先填 Base URL（或点上方预设）再测试连接。"); return; }
        if (key == null || key.isEmpty()) {
            String h = Core.keyMismatchHint(Core.presetIdForBase(b), "");
            hint.setText(h.isEmpty() ? "先填 API Key 再测试连接。" : h + "，填好后再测试。");
            return;
        }
        hint.setText("正在测试连接…");
        io.execute(() -> {
            String result;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(b + "/models").openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                c.setRequestProperty("Authorization", "Bearer " + key);
                int code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) readAll(in);
                result = Core.aiTestResultMessage(code, b);
            } catch (Exception e) {
                result = "测试连接失败：" + Core.aiNetworkErrorMessage(b,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                    aiSlotPrefsMap());
            }
            final String shown = result;
            ui.post(() -> { hint.setText(shown); toast(shown); });
        });
    }
    private boolean requireAiKey(String feature) {
        if (!prefs.getString("ai_key", "").isEmpty()) return true;
        new AlertDialog.Builder(this).setTitle(feature + "（自备 API）").setMessage(
            "请先在「设置」填写 AI 接口。大陆网络可选硅基流动（长期免费）、智谱GLM"
                + "（对话长期免费，Key 为 id.secret 格式）或阿里云百炼（免费额度 90 天，"
                + "地域华北2·北京），填入对应 Key 后保存；Groq 长期免费但在大陆可能连不上。")
            .setPositiveButton("去设置", (d, w) -> showSettings())
            .setNegativeButton("取消", null).show();
        return false;
    }
    private String aiBase() {
        return prefs.getString("ai_base", "https://api.openai.com/v1").replaceAll("/+$", "");
    }

    // ---------- AI chat: translate / analyze ----------
    private static final class TranslateResult {
        int applied = 0, total = 0, remaining = 0;
        boolean cancelled = false;
        String error = "";
    }

    /**
     * Batch-translate every cue that still lacks a translation (v0.18:
     * batches of 15, up to 3 concurrent batch requests on a dedicated
     * executor so the io thread blocking on futures cannot deadlock).
     * Replies are alignment-validated (whole-paragraph repeats rejected);
     * missing/misaligned lines fall back to per-sentence requests capped
     * at 2 concurrent. HTTP 429 backs off exponentially (2s/5s/10s) and
     * serializes later batches; 401/403/404 abort fast. Existing
     * translations are never overwritten. Saves after each batch so a
     * cancel keeps what is already done. Blocking; io thread only.
     */
    private TranslateResult translateMissingCues(Core.Item it, List<Core.Cue> list,
            ProgressDialog pd, java.util.function.BooleanSupplier cancelled) {
        TranslateResult r = new TranslateResult();
        List<Integer> missing = Core.missingTranslationIndexes(list);
        r.total = missing.size();
        if (missing.isEmpty()) return r;
        if (translateSourceOffline()) // v0.30: local OPUS-MT, one-to-one
            return translateMissingCuesOffline(it, list, missing, pd, cancelled);
        String model = prefs.getString("ai_chat_model", "").trim();
        if (prefs.getString("ai_key", "").isEmpty() || model.isEmpty()) {
            r.error = "还没填对话模型/API Key，去「设置」填好后再生成译文";
            r.remaining = r.total;
            return r;
        }
        List<List<Integer>> batches = Core.translationBatches(missing, Core.TRANSLATE_BATCH);
        AtomicInteger applied = new AtomicInteger();
        AtomicInteger doneSentences = new AtomicInteger();
        AtomicBoolean fatal = new AtomicBoolean();
        AtomicBoolean rateLimited = new AtomicBoolean();
        AtomicReference<String> firstError = new AtomicReference<>("");
        AtomicLong lastUiPost = new AtomicLong();
        Object applyLock = new Object(); // cue mutation + save stay consistent
        Semaphore serialGate = new Semaphore(1); // post-429: one batch at a time
        Semaphore fallbackGate = new Semaphore(Core.TRANSLATE_FALLBACK_CONCURRENCY);
        Runnable progress = () -> {
            long now = System.currentTimeMillis();
            int done = Math.min(doneSentences.get(), r.total);
            if (done < r.total && now - lastUiPost.get() < 300) return; // throttle
            lastUiPost.set(now);
            ui.post(() -> {
                if (pd != null && pd.isShowing()) {
                    pd.setIndeterminate(false);
                    pd.setMax(r.total);
                    pd.setProgress(done);
                    pd.setMessage("生成中文译文 " + done + "/" + r.total + " 句…");
                }
                if (currentItem == it && cues == list && cueAdapter != null)
                    cueAdapter.notifyDataSetChanged();
            });
        };
        ExecutorService pool = Executors.newFixedThreadPool(
            Math.max(1, Core.translateConcurrency(batches.size(), false)));
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (List<Integer> batch : batches) {
                futures.add(pool.submit(() -> {
                    boolean gated = false;
                    try {
                        if (cancelled.getAsBoolean() || fatal.get()) return null;
                        // once any batch hit 429, later batches run serially
                        if (rateLimited.get()) {
                            while (!serialGate.tryAcquire(200,
                                    java.util.concurrent.TimeUnit.MILLISECONDS)) {
                                if (cancelled.getAsBoolean() || fatal.get()) return null;
                            }
                            gated = true;
                        }
                        if (cancelled.getAsBoolean() || fatal.get()) return null;
                        List<Integer> pending = new ArrayList<>(batch);
                        try {
                            String content = chatOnce(model, Core.batchTranslateSystem(model),
                                Core.batchTranslateUser(list, pending, model), pd, cancelled,
                                4, () -> rateLimited.set(true));
                            if (content == null) return null; // cancelled in backoff
                            if (content.startsWith("接口错误："))
                                throw new Exception(content);
                            synchronized (applyLock) {
                                applied.addAndGet(Core.applyNumberedTranslations(list,
                                    Core.parseNumberedLines(content), pending));
                                pending = Core.stillMissing(list, pending);
                            }
                        } catch (Exception e) {
                            String msg = e.getMessage() == null
                                ? String.valueOf(e) : e.getMessage();
                            firstError.compareAndSet("", msg);
                            if (Core.aiErrorIsFatal(msg)) fatal.set(true);
                        }
                        // per-sentence fallback for missed/misaligned lines
                        if (!fatal.get() && !pending.isEmpty()
                                && !cancelled.getAsBoolean()) {
                            for (int idx : new ArrayList<>(pending)) {
                                if (cancelled.getAsBoolean() || fatal.get()) break;
                                boolean slot = false;
                                try {
                                    while (!slot) {
                                        if (cancelled.getAsBoolean() || fatal.get()) break;
                                        slot = fallbackGate.tryAcquire(200,
                                            java.util.concurrent.TimeUnit.MILLISECONDS);
                                    }
                                    if (!slot || cancelled.getAsBoolean() || fatal.get())
                                        continue;
                                    String content = chatOnce(model,
                                        Core.singleTranslateSystem(model), list.get(idx).text,
                                        pd, cancelled, 2, () -> rateLimited.set(true));
                                    if (content == null) break; // cancelled
                                    if (content.startsWith("接口错误："))
                                        throw new Exception(content);
                                    String first = content.split("\n")[0].trim();
                                    synchronized (applyLock) {
                                        if (Core.applySingleTranslation(list, idx, first, false))
                                            applied.incrementAndGet();
                                    }
                                } catch (Exception e) {
                                    String msg = e.getMessage() == null
                                        ? String.valueOf(e) : e.getMessage();
                                    firstError.compareAndSet("", msg);
                                    if (Core.aiErrorIsFatal(msg)) { fatal.set(true); break; }
                                } finally {
                                    if (slot) fallbackGate.release();
                                }
                                progress.run();
                            }
                        }
                        return null;
                    } finally {
                        if (gated) serialGate.release();
                        doneSentences.addAndGet(batch.size());
                        synchronized (applyLock) { saveCuesForItem(it, list); }
                        progress.run();
                    }
                }));
            }
            for (Future<?> f : futures) {
                try { f.get(); } catch (Exception ignored) {}
            }
        } finally {
            pool.shutdownNow();
        }
        r.applied = applied.get();
        r.error = firstError.get();
        r.cancelled = cancelled.getAsBoolean();
        r.remaining = Core.missingTranslationIndexes(list).size();
        return r;
    }

    /** One chat call; on HTTP 429 wait 2s and retry once. Null = cancelled while waiting. */
    private String chatOnce(String model, String system, String user,
            ProgressDialog pd, java.util.function.BooleanSupplier cancelled) throws Exception {
        return chatOnce(model, system, user, pd, cancelled, 2, null);
    }

    /**
     * One chat call with exponential 429 backoff (Core.translateBackoffMs:
     * 2s/5s/10s) up to maxAttempts tries; onRateLimited fires on each 429 so
     * concurrent translation can serialize later batches. Null = cancelled
     * while waiting.
     */
    private String chatOnce(String model, String system, String user,
            ProgressDialog pd, java.util.function.BooleanSupplier cancelled,
            int maxAttempts, Runnable onRateLimited) throws Exception {
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            try {
                String body = httpPostJson(aiBase() + "/chat/completions",
                    prefs.getString("ai_key", ""),
                    Core.chatRequestJson(model, system, user));
                String content = Core.parseChatContent(body);
                if (content.isEmpty()) throw new Exception("接口没有返回译文内容");
                return content;
            } catch (Exception e) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (msg.contains("429") && attempt + 1 < maxAttempts) {
                    if (onRateLimited != null) onRateLimited.run();
                    ui.post(() -> {
                        if (pd != null && pd.isShowing())
                            pd.setMessage("接口限流（429），退避后自动重试…");
                    });
                    long waitMs = Core.translateBackoffMs(attempt);
                    for (long waited = 0; waited < waitMs; waited += 500) {
                        if (cancelled.getAsBoolean()) return null;
                        Thread.sleep(Math.min(500, waitMs - waited));
                    }
                    continue;
                }
                // keep the provider-aware readable message (incl. Bailian
                // free-quota exhaustion) instead of re-deriving from the code
                if (msg.contains("FreeTierOnly") || msg.contains("AllocationQuota")
                        || msg.contains("免费额度已用完")) throw e;
                if (msg.contains("429")) throw new Exception(Core.aiErrorMessage(429, "", aiBase()));
                if (msg.contains("401")) throw new Exception(Core.aiErrorMessage(401, "", aiBase()));
                if (msg.contains("403")) throw new Exception(Core.aiErrorMessage(403, "", aiBase()));
                if (msg.contains("404")) throw new Exception(Core.aiErrorMessage(404, "", aiBase()));
                throw e;
            }
        }
        throw new Exception("接口限流（429），稍后再点「AI译文」重试");
    }

    /** One-tap fill-in for materials that have English cues but no translation. */
    private void runAiTranslate() {
        final Core.Item it = currentItem;
        final List<Core.Cue> list = cues;
        if (it == null || list.isEmpty()) { toast("先导入或生成英文字幕"); return; }
        int missing = Core.missingTranslationIndexes(list).size();
        if (missing == 0) { toast("这篇已经有完整译文了"); return; }
        if (translateSourceOffline()) {
            if (!requireMtModel("AI 译文")) return;
            startAiTranslate();
            return;
        }
        if (!requireAiKey("AI 译文")) return;
        if (prefs.getString("ai_chat_model", "").trim().isEmpty()) {
            new AlertDialog.Builder(this).setTitle("AI 译文")
                .setMessage("还没填对话模型。去「设置」点服务商预设（如硅基流动/智谱GLM/阿里云百炼国内直连）或手动填对话模型后再生成译文。")
                .setPositiveButton("去设置", (d, w) -> showSettings())
                .setNegativeButton("取消", null).show();
            return;
        }
        startAiTranslate();
    }

    /** Run translation for all currently-missing cues (config already checked). */
    private void startAiTranslate() {
        final Core.Item it = currentItem;
        final List<Core.Cue> list = cues;
        if (it == null || list.isEmpty()) return;
        int missing = Core.missingTranslationIndexes(list).size();
        if (missing == 0) { toast("这篇已经有完整译文了"); return; }
        translateCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("AI 译文");
        pd.setMessage("生成中文译文 0/" + missing + " 句…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(missing);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> translateCancelled = true);
        pd.show();
        io.execute(() -> {
            TranslateResult r = translateMissingCues(it, list, pd, () -> translateCancelled);
            ui.post(() -> {
                pd.dismiss();
                if (currentItem == it && cues == list) {
                    if (statsView != null) statsView.setText(statsText());
                    if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
                }
                if (r.cancelled)
                    toast("已取消译文生成，已完成 " + r.applied + " 句保留，可再点「AI译文」继续");
                else if (r.remaining == 0)
                    toast("译文已生成 " + r.applied + " 句");
                else
                    toast("译文生成 " + r.applied + "/" + r.total + " 句，还差 " + r.remaining
                        + " 句，可再点「AI译文」重试"
                        + (r.error.isEmpty() ? "" : "（" + r.error + "）"));
            });
        });
    }

    private void analyzeCue(Core.Cue q) {
        if (!requireAiKey("句子解析")) return;
        ProgressDialog pd = progress("AI 正在解析这句…");
        io.execute(() -> {
            try {
                String body = httpPostJson(aiBase() + "/chat/completions",
                    prefs.getString("ai_key", ""),
                    Core.chatRequestJson(prefs.getString("ai_chat_model", "gpt-4o-mini"),
                        "你是英语老师，用中文简洁讲解句子：先给译文，再拆结构、讲重点词组和连读弱读提示。"
                            + "用 Markdown 排版（## 小标题、- 列表、**加粗**重点、> 引用译文），"
                            + "表格只在成分对照确实更清楚时才用且不超过四列，不要输出代码块。",
                        q.text));
                String content = Core.parseChatContent(body);
                ui.post(() -> {
                    pd.dismiss();
                    showMarkdownDialog("解析", q.text,
                        content.isEmpty() ? "接口没有返回内容" : content);
                });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); toast("解析失败：" + e.getMessage()); });
            }
        });
    }

    // ---------- Baidu Netdisk ----------
    private void showBaidu() {
        String appKey = prefs.getString("bd_appkey", "");
        if (appKey.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("百度网盘（自备凭证）").setMessage(
                "直连百度网盘需要你自己的百度开放平台凭证：\n"
                + "1. 在百度网盘开放平台创建个人应用并完成开发者认证；\n"
                + "2. 把 AppKey、SecretKey 填到本 App「设置」里（回调地址默认 oob，需与开放平台应用配置一致）；\n"
                + "3. 回到这里点授权登录。\n\n"
                + "暂时不想配置的话，也可以先用百度网盘 App 把文件下载到手机，再点「导入媒体」。")
                .setPositiveButton("去设置", (d, w) -> showSettings())
                .setNegativeButton("取消", null).show();
            return;
        }
        if (prefs.getString("bd_access", "").isEmpty()) {
            new AlertDialog.Builder(this).setTitle("百度网盘授权")
                .setItems(new String[]{"网页授权登录", "手动粘贴授权码 code", "手动粘贴 access_token"}, (d, which) -> {
                    if (which == 0) baiduWebAuth();
                    else if (which == 1) promptText("粘贴授权码 code", code -> exchangeCode(code.trim()));
                    else promptText("粘贴 access_token", tok -> {
                        prefs.edit().putString("bd_access", tok.trim()).apply();
                        toast("已保存 access_token"); browseBaidu("/");
                    });
                }).show();
        } else {
            new AlertDialog.Builder(this).setTitle("百度网盘")
                .setItems(new String[]{"浏览网盘文件", "刷新授权令牌", "重新授权", "清除授权"}, (d, which) -> {
                    if (which == 0) browseBaidu("/");
                    else if (which == 1) refreshBaiduToken();
                    else if (which == 2) baiduWebAuth();
                    else { prefs.edit().remove("bd_access").remove("bd_refresh").apply(); toast("已清除授权"); }
                }).show();
        }
    }

    private void baiduWebAuth() {
        String url = Core.baiduAuthorizeUrl(prefs.getString("bd_appkey", ""), prefs.getString("bd_redirect", "oob"));
        WebView web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        final AlertDialog[] holder = new AlertDialog[1];
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                String code = Core.extractCode(u);
                if (code != null && !code.isEmpty()) {
                    if (holder[0] != null) holder[0].dismiss();
                    exchangeCode(code);
                    return true;
                }
                return false;
            }
        });
        holder[0] = new AlertDialog.Builder(this)
            .setTitle("百度账号授权（oob 模式页面会显示 code，可复制后用手动粘贴）")
            .setView(web).setNegativeButton("关闭", null).create();
        holder[0].show();
        web.loadUrl(url);
    }

    private void exchangeCode(String code) {
        if (code.isEmpty()) { toast("授权码为空"); return; }
        ProgressDialog pd = progress("正在换取百度授权令牌…");
        io.execute(() -> {
            try {
                String body = httpGet(Core.baiduTokenUrl(
                    prefs.getString("bd_appkey", ""), prefs.getString("bd_secret", ""),
                    code, prefs.getString("bd_redirect", "oob")));
                Map<String, String> tok = Core.parseTokenResponse(body);
                ui.post(() -> {
                    pd.dismiss();
                    if (tok.containsKey("access_token")) {
                        prefs.edit().putString("bd_access", tok.get("access_token"))
                            .putString("bd_refresh", tok.getOrDefault("refresh_token", "")).apply();
                        toast("百度网盘授权成功");
                        browseBaidu("/");
                    } else toast("授权失败：" + tok.getOrDefault("error_description", body));
                });
            } catch (Exception e) { ui.post(() -> { pd.dismiss(); toast("授权请求失败：" + e.getMessage()); }); }
        });
    }

    private void refreshBaiduToken() {
        String rt = prefs.getString("bd_refresh", "");
        if (rt.isEmpty()) { toast("没有 refresh_token，请重新授权"); return; }
        ProgressDialog pd = progress("正在刷新令牌…");
        io.execute(() -> {
            try {
                String body = httpGet(Core.baiduRefreshUrl(
                    prefs.getString("bd_appkey", ""), prefs.getString("bd_secret", ""), rt));
                Map<String, String> tok = Core.parseTokenResponse(body);
                ui.post(() -> {
                    pd.dismiss();
                    if (tok.containsKey("access_token")) {
                        prefs.edit().putString("bd_access", tok.get("access_token"))
                            .putString("bd_refresh", tok.getOrDefault("refresh_token", rt)).apply();
                        toast("令牌已刷新");
                    } else toast("刷新失败：" + tok.getOrDefault("error_description", body));
                });
            } catch (Exception e) { ui.post(() -> { pd.dismiss(); toast("刷新失败：" + e.getMessage()); }); }
        });
    }

    /** List one Baidu directory fully (paged, 1000 per page). Blocking; call on io thread. */
    private List<Core.BaiduFile> listBaiduDirAll(String dir) throws Exception {
        List<Core.BaiduFile> out = new ArrayList<>();
        int start = 0;
        while (true) {
            String body = httpGet(Core.baiduListUrl(prefs.getString("bd_access", ""), dir, start));
            int errno = Core.baiduErrno(body);
            if (errno != 0) throw new Exception("网盘读取失败 errno=" + errno
                + "（令牌可能过期，可刷新或重新授权）目录 " + dir);
            List<Core.BaiduFile> page = Core.parseBaiduList(body);
            out.addAll(page);
            if (page.size() < 1000) return out;
            start += page.size();
        }
    }

    private void browseBaidu(String dir) {
        ProgressDialog pd = progress("正在读取网盘目录 " + dir + " …");
        io.execute(() -> {
            try {
                List<Core.BaiduFile> files = listBaiduDirAll(dir);
                ui.post(() -> { pd.dismiss(); showBaiduDir(dir, files); });
            } catch (Exception e) { ui.post(() -> { pd.dismiss(); toast("网盘请求失败：" + e.getMessage()); }); }
        });
    }

    private void showBaiduDir(String dir, List<Core.BaiduFile> files) {
        // rows: -2 = batch-import current dir, -1 = parent, >=0 = index into shown
        List<Core.BaiduFile> shown = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<Integer> kinds = new ArrayList<>();
        labels.add("📥 批量导入当前目录（含子文件夹）"); kinds.add(-2); shown.add(null);
        if (!dir.equals("/")) { labels.add("⬆ 返回上级"); kinds.add(-1); shown.add(null); }
        for (Core.BaiduFile f : files) if (f.isDir) {
            labels.add("📁 " + f.name + "（点开可批量导入）"); kinds.add(shown.size()); shown.add(f);
        }
        for (Core.BaiduFile f : files) {
            if (!f.isDir && (Core.isMedia(f.name) || Core.isSubtitle(f.name))) {
                labels.add((Core.isSubtitle(f.name) ? "💬 " : "🎵 ") + f.name
                    + "（" + Core.fmtSize(f.size) + "）");
                kinds.add(shown.size()); shown.add(f);
            }
        }
        new AlertDialog.Builder(this).setTitle("百度网盘 " + dir)
            .setItems(labels.toArray(new String[0]), (d, which) -> {
                int kind = kinds.get(which);
                if (kind == -2) { promptBatchImport(dir); return; }
                if (kind == -1) {
                    String parent = dir.substring(0, Math.max(1, dir.lastIndexOf('/')));
                    browseBaidu(parent.isEmpty() ? "/" : parent);
                    return;
                }
                Core.BaiduFile f = shown.get(kind);
                if (f == null) return;
                if (f.isDir) showBaiduFolderMenu(f);
                else downloadBaiduFile(f);
            })
            .setNegativeButton("关闭", null).show();
    }

    private void showBaiduFolderMenu(Core.BaiduFile folder) {
        new AlertDialog.Builder(this).setTitle("📁 " + folder.name)
            .setItems(new String[]{
                "📥 批量导入此文件夹（含子文件夹）",
                "打开文件夹浏览"}, (d, which) -> {
                if (which == 0) promptBatchImport(folder.path);
                else browseBaidu(folder.path);
            })
            .setNegativeButton("取消", null).show();
    }

    /** Confirm category name (prefilled with folder name), then recursively register. */
    private void promptBatchImport(String dir) {
        promptText("批量导入到分类（可改名）", Core.folderNameOf(dir), name -> {
            String cat = name.trim();
            if (cat.isEmpty() || "全部".equals(cat) || "收藏".equals(cat)) {
                toast("分类名不能是「全部/收藏」或为空");
                return;
            }
            runBatchImport(dir, cat);
        });
    }

    private static final int IMPORT_MAX_DEPTH = 5;
    private static final int IMPORT_MAX_FILES = 2000;

    private void runBatchImport(String dir, String category) {
        downloadCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("批量导入");
        pd.setMessage("正在扫描 " + dir + " …");
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> downloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                List<Core.BaiduFile> media = new ArrayList<>();
                List<Core.BaiduFile> subs = new ArrayList<>();
                boolean[] truncated = {false};
                scanBaiduDir(dir, 0, media, subs, truncated, pd);
                ui.post(() -> {
                    pd.dismiss();
                    Core.ImportPlan plan = Core.planImport(items, media, subs, category,
                        System.currentTimeMillis());
                    items.addAll(plan.newItems);
                    ensureCategory(category);
                    saveItems();
                    String msg = "分类「" + category + "」：新增 " + plan.newItems.size() + " 篇"
                        + "，跳过已导入 " + plan.skipped + " 篇"
                        + "，配对字幕 " + plan.pairedSubs + " 篇"
                        + (plan.updatedSubs > 0 ? "，补齐旧条目字幕 " + plan.updatedSubs + " 篇" : "")
                        + "。\n\n只登记了云端条目，没有下载文件；点开任意一篇时才下载播放，不占手机空间。"
                        + (truncated[0] ? "\n\n注意：文件夹超过上限（深度 " + IMPORT_MAX_DEPTH
                            + " 层 / " + IMPORT_MAX_FILES + " 个文件），超出的部分未导入，可进子文件夹分批导入。" : "");
                    new AlertDialog.Builder(this).setTitle("批量导入完成").setMessage(msg)
                        .setPositiveButton("查看该分类", (d, w) -> openCategory(category))
                        .setNegativeButton("知道了", null).show();
                });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); toast("批量导入失败：" + e.getMessage()); });
            }
        });
    }

    /** Recursive scan collecting media + subtitle files. Blocking; io thread only. */
    private void scanBaiduDir(String dir, int depth, List<Core.BaiduFile> media,
                              List<Core.BaiduFile> subs, boolean[] truncated,
                              ProgressDialog pd) throws Exception {
        if (downloadCancelled) throw new Exception("已取消导入");
        ui.post(() -> pd.setMessage("正在扫描 " + dir + "\n已找到音视频 " + media.size() + " 个"));
        for (Core.BaiduFile f : listBaiduDirAll(dir)) {
            if (downloadCancelled) throw new Exception("已取消导入");
            if (f.isDir) {
                if (depth < IMPORT_MAX_DEPTH) scanBaiduDir(f.path, depth + 1, media, subs, truncated, pd);
                else truncated[0] = true;
            } else if (Core.isMedia(f.name)) {
                if (media.size() < IMPORT_MAX_FILES) media.add(f);
                else truncated[0] = true;
            } else if (Core.isSubtitle(f.name)) {
                subs.add(f);
            }
        }
    }

    /**
     * Download one Baidu file by fs_id into the media dir (fs_id-prefixed name
     * avoids collisions between folders). Blocking; io thread only.
     * pd may be null (silent download, e.g. subtitles).
     */
    private File downloadBaiduByFsId(long fsId, String name, ProgressDialog pd) throws Exception {
        return downloadFromUrl(fetchDlink(fsId), fsId, name, new DlProgress() {
            public boolean cancelled() { return downloadCancelled; }
            public void progress(int pct) { if (pd != null) ui.post(() -> pd.setProgress(pct)); }
        });
    }

    /** Download a dlink to the media dir (temp file, renamed when complete). Blocking; io only. */
    private File downloadFromUrl(String link, long fsId, String name, DlProgress prog)
            throws Exception {
        return downloadFromUrl(link, fsId, name, prog, "pan.baidu.com");
    }
    private File downloadFromUrl(String link, long fsId, String name, DlProgress prog,
            String userAgent) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(link).openConnection();
        c.setConnectTimeout(20000); c.setReadTimeout(120000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", userAgent);
        int code = c.getResponseCode();
        if (code >= 400) {
            invalidateDlink(fsId); // stale link: next attempt fetches a fresh one
            throw new Exception("下载 HTTP " + code
                + (fsId > 0 ? "（链接可能过期或账号限速）" : "（素材服务器拒绝或链接失效）"));
        }
        long total = c.getContentLengthLong();
        File out = new File(mediaDir(),
            "bd_" + fsId + "_" + name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        File tmp = new File(out.getAbsolutePath() + ".part");
        try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(tmp)) {
            byte[] buf = new byte[262144]; int n; long done = 0; int lastPct = -1;
            while ((n = in.read(buf)) > 0) {
                if (prog != null && prog.cancelled()) throw new Exception("已取消下载");
                os.write(buf, 0, n); done += n;
                if (prog != null && total > 0) {
                    int pct = (int) (done * 100 / total);
                    if (pct != lastPct) { lastPct = pct; prog.progress(pct); }
                }
            }
        } catch (Exception e) {
            tmp.delete();
            throw e;
        }
        if (out.exists()) out.delete();
        if (!tmp.renameTo(out)) throw new Exception("保存下载文件失败");
        return out;
    }

    private void downloadBaiduFile(Core.BaiduFile f) {
        downloadCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("下载到 App");
        pd.setMessage(f.name);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> downloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                File out = downloadBaiduByFsId(f.fsId, f.name, pd);
                ui.post(() -> {
                    pd.dismiss();
                    if (Core.isSubtitle(f.name)) {
                        io.execute(() -> {
                            try {
                                String text = readAll(new FileInputStream(out));
                                List<Core.Cue> parsed = Core.parseSubtitles(text);
                                boolean zh = looksChinese(text);
                                ui.post(() -> {
                                    if (zh) attachTranslation(parsed);
                                    else {
                                        cues = parsed; currentCue = -1;
                                        saveCuesForItem();
                                        refreshPlayerAfterCues("已从网盘导入字幕 " + parsed.size() + " 句");
                                    }
                                });
                            } catch (Exception e) { ui.post(() -> toast("字幕解析失败：" + e.getMessage())); }
                        });
                    } else {
                        Core.Item it = null;
                        for (Core.Item x : items) if (f.path.equals(x.cloudPath)) { it = x; break; }
                        if (it == null) {
                            it = registerItem(out, f.name, "百度网盘", "百度网盘");
                            ensureCategory("百度网盘");
                        }
                        it.cloudPath = f.path;
                        it.cloudFsId = f.fsId;
                        it.path = out.getAbsolutePath();
                        it.size = out.length();
                        it.downloaded = true;
                        if (it.durationMs <= 0) it.durationMs = probeDuration(out);
                        saveItems();
                        openItem(it, false);
                    }
                });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); toast("网盘下载失败：" + e.getMessage()); });
            }
        });
    }

    private static boolean looksChinese(String text) {
        int zh = 0, en = 0;
        for (char ch : text.toCharArray()) {
            if (ch >= 0x4E00 && ch <= 0x9FFF) zh++;
            else if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) en++;
        }
        return zh > en / 4;
    }

    // ---------- AI transcription ----------
    /**
     * AI subtitles for the current item. Cloud items are downloaded in the
     * background first (playback keeps streaming), then transcribed with the
     * user's OpenAI-compatible API; cues are saved as SRT for next time.
     */
    /** Player "AI字幕" button: dispatch by the subtitle source chosen in settings. */
    /**
     * v0.23: extract a video's audio track to a 16kHz mono WAV for cloud
     * transcription upload (reuses the offline decoder). Blocking; io only.
     */
    private File extractAudioWav(Core.Item it, File videoFile) throws Exception {
        OfflineTranscriber decoder = new OfflineTranscriber(this,
            new OfflineTranscriber.Callback() {
                public boolean cancelled() { return aiCancelled; }
                public void progress(int pct, String message) {}
            });
        float[] samples = decoder.decodeAudioTo16kMono(videoFile);
        if (samples.length < Core.OFFLINE_SAMPLE_RATE / 2)
            throw new Exception("视频里没解码出声音，请确认视频可正常播放，"
                + "或改用离线生成字幕");
        File wav = new File(getCacheDir(), "ai_audio_" + it.id + ".wav");
        try (OutputStream os = new java.io.BufferedOutputStream(
                new FileOutputStream(wav))) {
            int dataBytes = samples.length * 2;
            // WAV header: PCM16 mono 16kHz
            os.write(new byte[]{'R','I','F','F'});
            writeLe32(os, 36 + dataBytes);
            os.write(new byte[]{'W','A','V','E','f','m','t',' '});
            writeLe32(os, 16); writeLe16(os, 1); writeLe16(os, 1);
            writeLe32(os, Core.OFFLINE_SAMPLE_RATE);
            writeLe32(os, Core.OFFLINE_SAMPLE_RATE * 2);
            writeLe16(os, 2); writeLe16(os, 16);
            os.write(new byte[]{'d','a','t','a'});
            writeLe32(os, dataBytes);
            byte[] buf = new byte[65536];
            int pos = 0;
            for (float v : samples) {
                int s16 = (int) Math.max(-32768, Math.min(32767, v * 32767f));
                buf[pos++] = (byte) (s16 & 0xFF);
                buf[pos++] = (byte) ((s16 >> 8) & 0xFF);
                if (pos == buf.length) { os.write(buf); pos = 0; }
            }
            if (pos > 0) os.write(buf, 0, pos);
        }
        return wav;
    }
    private static void writeLe32(OutputStream os, int v) throws Exception {
        os.write(v & 0xFF); os.write((v >> 8) & 0xFF);
        os.write((v >> 16) & 0xFF); os.write((v >> 24) & 0xFF);
    }
    private static void writeLe16(OutputStream os, int v) throws Exception {
        os.write(v & 0xFF); os.write((v >> 8) & 0xFF);
    }

    private void runAiTranscription() {
        if (Core.isPreviewItem(currentItem)) { promptImportPreview("AI字幕"); return; }
        if (Core.SUBTITLE_SOURCE_OFFLINE.equals(
                prefs.getString("subtitle_source", Core.SUBTITLE_SOURCE_CLOUD)))
            runOfflineTranscription();
        else
            runCloudTranscription();
    }

    private void runCloudTranscription() {
        final Core.Item it = currentItem;
        if (it == null || "sample".equals(it.id)) {
            toast("示例对话不用生成字幕，打开一篇自己的材料再试");
            return;
        }
        if (!requireAiKey("AI 字幕")) return;
        boolean localExists = !it.path.isEmpty() && new File(it.path).exists();
        long knownSize = localExists ? new File(it.path).length() : it.size;
        // v0.23: videos are transcribed from their extracted audio track,
        // so the 25MB upload cap applies to the audio, not the video file.
        boolean isVideo = isVideoItem(it);
        String plan = Core.transcriptionPlan(localExists, it.isCloud() || it.isStream(),
            isVideo ? 0 : knownSize);
        if ("too_big".equals(plan)) {
            toast("文件约 " + (knownSize / 1048576)
                + "MB，超过接口 25MB 上限，请截取或压缩后再试");
            return;
        }
        if ("missing".equals(plan)) {
            toast("媒体文件不在手机上了，请重新导入");
            return;
        }
        if ("download".equals(plan) && it.isCloud()
                && prefs.getString("bd_access", "").isEmpty()) {
            toast("百度网盘授权已失效，请点「百度网盘」重新授权后再生成字幕");
            return;
        }
        aiCancelled = false;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("AI 字幕");
        pd.setMessage("download".equals(plan)
            ? it.isStream() && !it.isCloud() ? "正在下载素材文件（播放不受影响）…" : "正在从百度网盘下载文件（播放不受影响）…" : "生成英文字幕…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> aiCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                File file;
                if ("download".equals(plan)) {
                    file = ensureLocalFile(it, new DlProgress() {
                        public boolean cancelled() { return aiCancelled; }
                        public void progress(int pct) { ui.post(() -> pd.setProgress(pct)); }
                    });
                    if (!isVideo && file.length() > Core.AI_MAX_BYTES)
                        throw new Exception("文件约 " + (file.length() / 1048576)
                            + "MB，超过接口 25MB 上限，请截取或压缩后再试");
                    ui.post(() -> { pd.setIndeterminate(true);
                        pd.setMessage("下载完成，生成英文字幕…"); });
                } else {
                    file = new File(it.path);
                    ui.post(() -> pd.setIndeterminate(true));
                }
                if (aiCancelled) throw new Exception("已取消");
                if (isVideo) {
                    ui.post(() -> { pd.setIndeterminate(true);
                        pd.setMessage("正在提取视频音轨…"); });
                    file = extractAudioWav(it, file);
                    if (file.length() > Core.AI_MAX_BYTES)
                        throw new Exception("视频音轨约 " + (file.length() / 1048576)
                            + "MB，超过接口 25MB 上限（约13分钟以上），"
                            + "请改用离线生成字幕（本地·不限大小）");
                    ui.post(() -> pd.setMessage("音轨提取完成，生成英文字幕…"));
                }
                long durMs = it.durationMs;
                if (durMs <= 0) durMs = probeDuration(file);
                if (durMs <= 0 && currentItem == it && player != null && prepared) {
                    durMs = playerDurMs();
                }
                if (durMs > 0 && it.durationMs <= 0) it.durationMs = durMs;
                Core.TranscriptionResult trResult = transcribeFile(file, durMs);
                List<Core.Cue> segCues = trResult.cues;
                boolean punctDegraded = false;
                // v0.15: unpunctuated transcript -> LLM punctuation pass
                // (one sentence per cue). Cancel/failure keeps the original
                // word-count segmentation; the transcript is never lost.
                if (trResult.needsPunctuation
                        && prefs.getBoolean("ai_smart_segment", true)
                        && !prefs.getString("ai_key", "").isEmpty()
                        && !prefs.getString("ai_chat_model", "").trim().isEmpty()) {
                    ui.post(() -> pd.setMessage("转录完成，正在断句（补标点）…"));
                    try {
                        List<Core.Cue> punctuated =
                            punctuateCues(segCues, pd, () -> aiCancelled);
                        if (punctuated != null && !punctuated.isEmpty())
                            segCues = punctuated;
                        else punctDegraded = !aiCancelled;
                    } catch (Exception e) {
                        punctDegraded = !aiCancelled;
                    }
                    ui.post(() -> pd.setMessage("生成英文字幕…"));
                }
                final List<Core.Cue> parsed = segCues;
                final String estNote = (trResult.estimatedTimeline
                    ? "（该模型未返回时间戳，时间轴按句长估算，点句跳转可能略有偏差）" : "")
                    + (punctDegraded ? "（智能断句未成功，已按词数切分）" : "");
                finishTranscription(it, parsed, pd, estNote, "AI字幕");
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); toast("AI 字幕失败：" + e.getMessage()); });
            }
        });
    }

    /**
     * Shared tail of cloud/offline transcription: keep existing Chinese
     * aligned, save SRT, show cues immediately, then auto-translate when
     * enabled and a cloud chat model+Key are configured (offline English
     * still succeeds without them). Blocking; io thread only. pd is
     * dismissed here on every path.
     */
    private void finishTranscription(Core.Item it, List<Core.Cue> rawParsed,
            ProgressDialog pd, String note, String label) {
        // v0.28 final gate: drop garbage/hallucination cues (intro-music
        // "The.") before saving or translating, whichever path produced
        // them (cloud/offline/punctuation pass), so translation input is
        // one-to-one with real sentences.
        final List<Core.Cue> parsed = Core.filterTranscriptionCues(rawParsed);
        markExternalSubs(it, false); // generated subtitles, repair allowed
        try {
            File zh = new File(subsDir(), it.id + ".zh.srt");
            if (zh.exists()) Core.alignTranslations(parsed,
                Core.parseSubtitles(readAll(new FileInputStream(zh))));
        } catch (Exception ignored) {}
        saveCuesForItem(it, parsed);
        ui.post(() -> {
            if (currentItem == it && onPlayerScreen) {
                cues = parsed; currentCue = -1;
                if (statsView != null) statsView.setText(statsText());
                if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
            }
        });
        int missingZh = Core.missingTranslationIndexes(parsed).size();
        boolean autoZh = prefs.getBoolean("ai_auto_translate", true);
        if (!autoZh || missingZh == 0 || aiCancelled) {
            ui.post(() -> {
                pd.dismiss();
                if (currentItem == it && onPlayerScreen)
                    refreshPlayerAfterCues(label + "已生成 " + parsed.size() + " 句" + note
                        + (missingZh > 0 && !autoZh ? "（自动译文已关，点「AI译文」补齐）" : ""));
                else toast(label + "已生成 " + parsed.size() + " 句" + note + "（" + it.title + "）");
            });
            return;
        }
        if (translateSourceOffline() && !offlineModelReadyNow()) {
            ui.post(() -> {
                pd.dismiss();
                toast("英文字幕已生成；离线翻译模型还没下载，中文译文未生成，"
                    + "去「设置 → 离线翻译」下载模型后点「AI译文」补齐");
                if (currentItem == it && onPlayerScreen && cueAdapter != null)
                    cueAdapter.notifyDataSetChanged();
            });
            return;
        }
        if (!translateSourceOffline()
                && (prefs.getString("ai_key", "").isEmpty()
                || prefs.getString("ai_chat_model", "").trim().isEmpty())) {
            ui.post(() -> {
                pd.dismiss();
                toast("英文字幕已生成；还没填对话模型/API Key，中文译文未生成"
                    + "（离线转录本身不需要网络/Key），去「设置」填好后点「AI译文」补齐");
                if (currentItem == it && onPlayerScreen && cueAdapter != null)
                    cueAdapter.notifyDataSetChanged();
            });
            return;
        }
        ui.post(() -> {
            pd.setIndeterminate(false);
            pd.setMax(missingZh);
            pd.setProgress(0);
            pd.setMessage("英文字幕完成，生成中文译文 0/" + missingZh + " 句…");
        });
        TranslateResult tr = translateMissingCues(it, parsed, pd, () -> aiCancelled);
        saveCuesForItem(it, parsed);
        ui.post(() -> {
            pd.dismiss();
            if (currentItem == it && onPlayerScreen) {
                if (cues != parsed) { cues = parsed; currentCue = -1; }
                if (statsView != null) statsView.setText(statsText());
                if (cueAdapter != null) cueAdapter.notifyDataSetChanged();
            }
            String bilingual = "AI字幕".equals(label) ? "AI 双语字幕" : "离线双语字幕";
            if (tr.cancelled)
                toast("英文字幕已生成，译文已取消（已完成 " + tr.applied
                    + " 句保留），可点「AI译文」继续");
            else if (tr.remaining == 0)
                toast(bilingual + "已生成 " + parsed.size() + " 句" + note);
            else
                toast("英文字幕已生成，译文 " + tr.applied + "/" + tr.total
                    + " 句，还差 " + tr.remaining + " 句，可点「AI译文」重试"
                    + (tr.error.isEmpty() ? "" : "（" + tr.error + "）"));
        });
    }



    // ---------- v0.44: title translation ----------
    private final java.util.Set<String> titleZhInFlight =
        java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private void refreshTitleZhView() {
        if (titleZhView == null) return;
        String zh = currentItem == null || currentItem.titleZh == null
            ? "" : currentItem.titleZh.trim();
        boolean show = !zh.isEmpty() && prefs.getBoolean("show_title_zh", true);
        titleZhView.setText(zh);
        titleZhView.setVisibility(show ? View.VISIBLE : View.GONE);
    }
    private void showTitleZhMenu() {
        final Core.Item it = currentItem;
        if (it == null || !Core.titleHasLatin(it.title)) return;
        boolean shown = prefs.getBoolean("show_title_zh", true);
        String[] opts = {"重新翻译标题", shown ? "隐藏中文译题" : "显示中文译题"};
        new AlertDialog.Builder(this).setTitle(it.title)
            .setItems(opts, (d, w) -> {
                if (w == 0) {
                    prefs.edit().putBoolean("show_title_zh", true).apply();
                    maybeTranslateTitle(it, true);
                    toast("正在翻译标题…");
                } else {
                    prefs.edit().putBoolean("show_title_zh", !shown).apply();
                    refreshTitleZhView();
                }
            }).show();
    }
    /** Auto-fill Chinese title in background; never blocks playback. */
    private void maybeTranslateTitle(Core.Item it, boolean force) {
        if (it == null || "sample".equals(it.id)) return;
        if (!Core.titleHasLatin(it.title)) return;
        if (!force && !Core.needsTitleTranslation(it.title, it.titleZh)) return;
        if (!titleZhInFlight.add(it.id + "|" + it.title)) return;
        io.execute(() -> {
            String zh = "";
            try { zh = translateTitleBlocking(it.title); }
            catch (Exception ignored) {}
            titleZhInFlight.remove(it.id + "|" + it.title);
            if (!Core.titleTranslationOk(it.title, zh)) {
                if (force) ui.post(() -> toast(
                    "标题翻译失败，保留英文标题（检查译文来源/模型/Key）"));
                return;
            }
            it.titleZh = zh;
            if (!Core.isPreviewItem(it)) saveItems();
            final String doneZh = zh;
            ui.post(() -> {
                if (currentItem == it) refreshTitleZhView();
                if (force) toast("标题已翻译：" + doneZh);
            });
        });
    }
    /** Current translate source first, other available source as fallback. */
    private String translateTitleBlocking(String title) throws Exception {
        boolean offlineFirst = translateSourceOffline();
        for (int k = 0; k < 2; k++) {
            boolean useOffline = k == 0 ? offlineFirst : !offlineFirst;
            try {
                if (useOffline) {
                    if (!offlineModelReadyNow()) continue;
                    List<String> out = runMtJobBlocking(
                        java.util.Collections.singletonList(title),
                        java.util.Collections.singletonList(""),
                        null, () -> false);
                    String zh = Core.cleanTitleTranslation(
                        out == null || out.isEmpty() ? "" : out.get(0));
                    if (Core.titleTranslationOk(title, zh)) return zh;
                } else {
                    String model = prefs.getString("ai_chat_model", "").trim();
                    if (prefs.getString("ai_key", "").isEmpty()
                            || model.isEmpty()) continue;
                    String content = chatOnce(model,
                        "把英文标题翻译成简洁自然的中文标题，只输出译文一行，不要解释、不要引号。保留期号/编号。",
                        title, null, () -> false);
                    String zh = Core.cleanTitleTranslation(content);
                    if (Core.titleTranslationOk(title, zh)) return zh;
                }
            } catch (Exception e) {
                if (k == 1) throw e;
            }
        }
        return "";
    }

    // ---------- v0.30: offline translation (OPUS-MT en->zh) ----------
    private String translateSource() {
        return Core.normalizeTranslateSource(
            prefs.getString("translate_source", Core.TRANSLATE_SOURCE_CLOUD));
    }
    private boolean translateSourceOffline() {
        return Core.TRANSLATE_SOURCE_OFFLINE.equals(translateSource());
    }
    private String translateSourceLabel() {
        if (translateSourceOffline())
            return Core.OFFLINE_ENGINE_HYMT.equals(effectiveOfflineEngineNow())
                ? "离线翻译（Hy-MT）" : "离线翻译模型";
        return " AI 配置";
    }
    /** User's offline engine pick (Hy-MT default since v0.43). */
    private String offlineEnginePref() {
        return Core.normalizeOfflineEngine(
            prefs.getString("offline_mt_engine", Core.OFFLINE_ENGINE_HYMT));
    }
    /** Engine that will actually run (falls back to downloaded model). */
    private String effectiveOfflineEngineNow() {
        return Core.effectiveOfflineEngine(offlineEnginePref(),
            "ready".equals(hymtModelStateNow()),
            "ready".equals(mtModelStateNow()));
    }
    private boolean offlineModelReadyNow() {
        return !effectiveOfflineEngineNow().isEmpty();
    }

    private File mtDir() {
        File d = new File(getFilesDir(), "models/opus-mt-en-zh");
        d.mkdirs();
        return d;
    }
    private File mtFile(String name) { return new File(mtDir(), name); }
    private long mtPartBytes() {
        long n = 0;
        for (String name : new String[]{Core.MT_ENCODER_FILE, Core.MT_DECODER_FILE,
                Core.MT_TOKENIZER_FILE}) {
            File p = new File(mtDir(), name + ".part");
            if (p.exists()) n += p.length();
        }
        return n;
    }
    private String mtModelStateNow() {
        return Core.mtModelState(mtFile(Core.MT_ENCODER_FILE).length(),
            mtFile(Core.MT_DECODER_FILE).length(),
            mtFile(Core.MT_TOKENIZER_FILE).length(), mtPartBytes());
    }
    /** Guide to download instead of failing when the MT model is absent. */
    private boolean requireMtModel(String feature) {
        if (offlineModelReadyNow()) return true;
        new AlertDialog.Builder(this).setTitle(feature + "（离线翻译）")
            .setMessage("译文来源是离线翻译，但模型还没下载：Hy-MT 效果更好"
                + "（约440MB），OPUS-MT 更小（约119MB），建议连 WiFi 下载。"
                + "下载后断网也能逐句翻译，不用 API Key。")
            .setPositiveButton("去下载", (d, w) -> showSettings())
            .setNegativeButton("取消", null).show();
        return false;
    }
    private void refreshMtStatus() {
        if (mtStatusView == null) return;
        String state = mtModelStateNow();
        String text;
        if (!isArm64Device())
            text = "模型状态：本机不是 arm64-v8a 设备，离线翻译不支持（云端译文不受影响）";
        else if (mtDownloading)
            text = "模型状态：下载中…（进度见弹窗，可取消后断点续传）";
        else if ("ready".equals(state))
            text = "模型状态：已下载（约 119MB），可断网离线翻译";
        else if ("corrupt".equals(state))
            text = "模型状态：文件损坏（大小不符），请点「重新下载模型」";
        else if ("partial".equals(state))
            text = "模型状态：已下载一部分（约 " + Math.max(1, mtPartBytes() / 1048576)
                + "MB），点下载可断点续传";
        else
            text = "模型状态：未下载（约 119MB，建议连 WiFi 下载）";
        mtStatusView.setText(text);
        if (mtDownloadBtn != null) {
            mtDownloadBtn.setEnabled(isArm64Device() && !mtDownloading);
            mtDownloadBtn.setText("ready".equals(state) ? "模型已下载"
                : "corrupt".equals(state) ? "重新下载模型"
                : "partial".equals(state) ? "继续下载模型" : "下载模型（约119MB）");
        }
    }
    private void confirmDownloadMtModel() {
        if (!isArm64Device()) { toast("本机不是 arm64-v8a 设备，离线翻译不支持"); return; }
        if (mtDownloading) { toast("模型正在下载中"); return; }
        if ("ready".equals(mtModelStateNow())) { toast("离线翻译模型已下载"); return; }
        new AlertDialog.Builder(this).setTitle("下载离线翻译模型")
            .setMessage("下载 OPUS-MT 英译中本地模型约 119MB 到 App 私有目录"
                + "（优先国内镜像 hf-mirror，失败自动切 huggingface；支持断点续传，"
                + "取消后再次下载会接着下）。建议连 WiFi。下载完成后断网也能免费翻译。")
            .setPositiveButton("开始下载", (d, w) -> startMtModelDownload())
            .setNegativeButton("取消", null).show();
    }
    private void startMtModelDownload() {
        mtDownloading = true;
        mtDownloadCancelled = false;
        refreshMtStatus();
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("下载离线翻译模型");
        pd.setMessage("正在连接下载源…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> mtDownloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                long base = 0;
                for (String name : new String[]{Core.MT_TOKENIZER_FILE,
                        Core.MT_ENCODER_FILE, Core.MT_DECODER_FILE}) {
                    downloadModelFile(mtDir(), name, Core.mtExpectedBytes(name),
                        Core.mtDownloadUrls(name), base, Core.MT_TOTAL_BYTES,
                        () -> mtDownloadCancelled, pd);
                    base += Core.mtExpectedBytes(name);
                }
                if (!"ready".equals(mtModelStateNow()))
                    throw new Exception("模型文件大小校验不通过，请删除后重新下载");
                ui.post(() -> { if (pd.isShowing()) pd.setMessage("下载完成，正在校验模型完整性…"); });
                String bad = verifyMtSha();
                if (bad != null) {
                    mtFile(bad).delete();
                    throw new Exception("模型文件 " + bad + " 完整性校验不通过（下载内容损坏），"
                        + "已删除该文件，请重新点下载（会重新下载该文件）");
                }
                ui.post(() -> {
                    pd.dismiss();
                    toast("离线翻译模型已下载完成，把译文来源切到离线翻译即可断网翻译");
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? String.valueOf(e) : e.getMessage();
                ui.post(() -> {
                    pd.dismiss();
                    if (mtDownloadCancelled || msg.contains("已取消"))
                        toast("已取消下载，已下部分保留，再次点下载可断点续传");
                    else
                        new AlertDialog.Builder(this).setTitle("模型下载失败")
                            .setMessage(msg + "\n\n已下载部分已保留，检查网络后再次点「下载模型」"
                                + "可断点续传（会自动尝试 hf-mirror 与 huggingface 两个源）。")
                            .setPositiveButton("知道了", null).show();
                });
            } finally {
                mtDownloading = false;
                ui.post(this::refreshMtStatus);
            }
        });
    }
    private void confirmDeleteMtModel() {
        if (mtDownloading) { toast("模型正在下载，先取消下载再删除"); return; }
        if ("missing".equals(mtModelStateNow())) { toast("还没有下载离线翻译模型"); return; }
        new AlertDialog.Builder(this).setTitle("删除离线翻译模型")
            .setMessage("删除本地 OPUS-MT 模型（约 119MB）释放空间？"
                + "之后离线翻译需重新下载；云端译文不受影响。")
            .setPositiveButton("删除", (d, w) -> {
                for (String name : new String[]{Core.MT_ENCODER_FILE, Core.MT_DECODER_FILE,
                        Core.MT_TOKENIZER_FILE}) {
                    mtFile(name).delete();
                    new File(mtDir(), name + ".part").delete();
                }
                prefs.edit().remove("mt_sha_verified").apply();
                refreshMtStatus();
                toast("离线翻译模型已删除");
            })
            .setNegativeButton("取消", null).show();
    }
    /** SHA-256 verify MT files once per (size,mtime) stamp; bad file name or null. */
    private String verifyMtSha() {
        StringBuilder stamp = new StringBuilder();
        for (String name : new String[]{Core.MT_ENCODER_FILE, Core.MT_DECODER_FILE,
                Core.MT_TOKENIZER_FILE}) {
            File f = mtFile(name);
            stamp.append(f.length()).append(':').append(f.lastModified()).append(';');
        }
        if (stamp.toString().equals(prefs.getString("mt_sha_verified", ""))) return null;
        try {
            for (String name : new String[]{Core.MT_TOKENIZER_FILE, Core.MT_ENCODER_FILE,
                    Core.MT_DECODER_FILE}) {
                if (!Core.mtSha256Ok(sha256Hex(mtFile(name)), name)) return name;
            }
        } catch (Exception e) {
            return Core.MT_ENCODER_FILE;
        }
        prefs.edit().putString("mt_sha_verified", stamp.toString()).apply();
        return null;
    }

    // ---------- v0.43: Hy-MT offline translation (llama.cpp) ----------
    private File hymtDir() {
        File d = new File(getFilesDir(), "models/hy-mt");
        d.mkdirs();
        return d;
    }
    private File hymtModelFile() { return new File(hymtDir(), Core.HYMT_MODEL_FILE); }
    private long hymtPartBytes() {
        File part = new File(hymtDir(), Core.HYMT_MODEL_FILE + ".part");
        return part.exists() ? part.length() : 0;
    }
    private String hymtModelStateNow() {
        return Core.hymtModelState(hymtModelFile().length(), hymtPartBytes());
    }
    private void refreshHymtStatus() {
        if (hymtStatusView == null) return;
        String state = hymtModelStateNow();
        String text;
        if (!isArm64Device())
            text = "Hy-MT 状态：本机不是 arm64-v8a 设备，不支持";
        else if (hymtDownloading)
            text = "Hy-MT 状态：下载中…（进度见弹窗，可取消后断点续传）";
        else if ("ready".equals(state))
            text = "Hy-MT 状态：已下载（约 440MB），可断网离线翻译（效果明显好于 OPUS-MT）";
        else if ("corrupt".equals(state))
            text = "Hy-MT 状态：文件损坏（大小不符），请点「重新下载」";
        else if ("partial".equals(state))
            text = "Hy-MT 状态：已下载一部分（约 " + Math.max(1, hymtPartBytes() / 1048576)
                + "MB / 440MB），点下载可断点续传";
        else
            text = "Hy-MT 状态：未下载（约 440MB，建议连 WiFi）";
        hymtStatusView.setText(text);
        if (hymtDownloadBtn != null) {
            hymtDownloadBtn.setEnabled(isArm64Device() && !hymtDownloading);
            hymtDownloadBtn.setText("ready".equals(state) ? "Hy-MT 已下载"
                : "corrupt".equals(state) ? "重新下载 Hy-MT"
                : "partial".equals(state) ? "继续下载 Hy-MT（共约440MB）"
                : "下载 Hy-MT（约440MB）");
        }
    }
    private void confirmDownloadHymtModel() {
        if (!isArm64Device()) { toast("本机不是 arm64-v8a 设备，Hy-MT 不支持"); return; }
        if (hymtDownloading) { toast("Hy-MT 模型正在下载中"); return; }
        if ("ready".equals(hymtModelStateNow())) { toast("Hy-MT 模型已下载"); return; }
        new AlertDialog.Builder(this).setTitle("下载 Hy-MT 离线翻译模型")
            .setMessage("下载腾讯 Hy-MT1.5-1.8B 1.25bit 本地模型，大小约 440MB"
                + "（461,860,704 字节），到 App 私有目录（优先国内镜像 hf-mirror，"
                + "失败自动切 huggingface；支持断点续传，取消后再次下载会接着下）。"
                + "建议连 WiFi 并预留约 500MB 空间。下载完成后断网也能免费翻译，"
                + "效果明显好于 OPUS-MT；逐句翻译速度取决于手机性能，可能会发热。")
            .setPositiveButton("开始下载（约440MB）", (d, w) -> startHymtModelDownload())
            .setNegativeButton("取消", null).show();
    }
    private void startHymtModelDownload() {
        hymtDownloading = true;
        hymtDownloadCancelled = false;
        refreshHymtStatus();
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("下载 Hy-MT 模型（约440MB）");
        pd.setMessage("正在连接下载源…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> hymtDownloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                downloadModelFile(hymtDir(), Core.HYMT_MODEL_FILE,
                    Core.HYMT_MODEL_BYTES, Core.hymtDownloadUrls(), 0,
                    Core.HYMT_MODEL_BYTES, () -> hymtDownloadCancelled, pd);
                if (!"ready".equals(hymtModelStateNow()))
                    throw new Exception("模型文件大小校验不通过，请删除后重新下载");
                ui.post(() -> { if (pd.isShowing()) pd.setMessage("下载完成，正在校验模型完整性…"); });
                if (!verifyHymtSha()) {
                    hymtModelFile().delete();
                    throw new Exception("模型文件完整性校验不通过（下载内容损坏），"
                        + "已删除，请重新点下载");
                }
                ui.post(() -> {
                    pd.dismiss();
                    toast("Hy-MT 模型已下载完成，离线翻译将默认用它逐句翻译");
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? String.valueOf(e) : e.getMessage();
                ui.post(() -> {
                    pd.dismiss();
                    if (hymtDownloadCancelled || msg.contains("已取消"))
                        toast("已取消下载，已下部分保留，再次点下载可断点续传");
                    else
                        new AlertDialog.Builder(this).setTitle("Hy-MT 模型下载失败")
                            .setMessage(msg + "\n\n已下载部分已保留，检查网络后再次点下载"
                                + "可断点续传（会自动尝试 hf-mirror 与 huggingface 两个源）。")
                            .setPositiveButton("知道了", null).show();
                });
            } finally {
                hymtDownloading = false;
                ui.post(this::refreshHymtStatus);
            }
        });
    }
    private void confirmDeleteHymtModel() {
        if (hymtDownloading) { toast("Hy-MT 模型正在下载，先取消下载再删除"); return; }
        if ("missing".equals(hymtModelStateNow())) { toast("还没有下载 Hy-MT 模型"); return; }
        new AlertDialog.Builder(this).setTitle("删除 Hy-MT 模型")
            .setMessage("删除本地 Hy-MT 模型（约 440MB）释放空间？之后离线翻译"
                + "会改用已下载的 OPUS-MT（若有），或需重新下载；云端译文不受影响。")
            .setPositiveButton("删除", (d, w) -> {
                hymtModelFile().delete();
                new File(hymtDir(), Core.HYMT_MODEL_FILE + ".part").delete();
                prefs.edit().remove("hymt_sha_verified").apply();
                refreshHymtStatus();
                toast("Hy-MT 模型已删除");
            })
            .setNegativeButton("取消", null).show();
    }
    /** SHA-256 verify Hy-MT file once per (size,mtime) stamp. */
    private boolean verifyHymtSha() {
        File f = hymtModelFile();
        String stamp = f.length() + ":" + f.lastModified();
        if (stamp.equals(prefs.getString("hymt_sha_verified", ""))) return true;
        try {
            if (!Core.hymtSha256Ok(sha256Hex(f))) return false;
        } catch (Exception e) {
            return false;
        }
        prefs.edit().putString("hymt_sha_verified", stamp).apply();
        return true;
    }

    /**
     * Hy-MT variant of the offline job: same ":offline" process protocol,
     * input lines carry the previous cue as reference context. A native
     * crash/OOM keeps the finished prefix (result file is rewritten per
     * sentence) instead of losing the whole batch.
     */
    private List<String> runHyMtJobBlocking(List<String> texts, List<String> contexts,
            ProgressDialog pd, java.util.function.BooleanSupplier cancelled) {
        mtJobError = "";
        if (!verifyHymtSha()) {
            mtJobError = "Hy-MT 模型完整性校验不通过，请到「设置 → 离线翻译」重新下载";
            return null;
        }
        final int gen = ++mtGen;
        final File inputFile = new File(getFilesDir(), "hymt_input.txt");
        final File resultFile = new File(getFilesDir(), "hymt_result.txt");
        try (FileOutputStream os = new FileOutputStream(inputFile, false)) {
            for (int i = 0; i < texts.size(); i++) {
                String ctx = contexts != null && i < contexts.size()
                    && contexts.get(i) != null ? contexts.get(i) : "";
                os.write((Core.mtEscapeLine(texts.get(i).replace('\t', ' '))
                    + "\t" + Core.mtEscapeLine(ctx.replace('\t', ' ')) + "\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            os.getFD().sync();
        } catch (Exception e) {
            mtJobError = "写入翻译任务失败：" + e.getMessage();
            return null;
        }
        resultFile.delete();
        final java.util.concurrent.CountDownLatch latch =
            new java.util.concurrent.CountDownLatch(1);
        final boolean[] finished = {false};
        final Messenger replyMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
            @Override public void handleMessage(Message msg) {
                Bundle data = msg.getData();
                if (data == null || data.getInt("gen", -1) != gen || finished[0]) return;
                if (msg.what == OfflineService.MSG_PROGRESS) {
                    if (pd != null && pd.isShowing()) {
                        pd.setIndeterminate(false);
                        pd.setMax(data.getInt("total", texts.size()));
                        pd.setProgress(data.getInt("done", 0));
                        pd.setMessage("Hy-MT 离线翻译 " + data.getInt("done", 0)
                            + "/" + data.getInt("total", texts.size()) + " 句…");
                    }
                } else if (msg.what == OfflineService.MSG_DONE) {
                    finished[0] = true;
                    latch.countDown();
                } else if (msg.what == OfflineService.MSG_ERROR) {
                    finished[0] = true;
                    mtJobError = data.getString("message", "未知错误");
                    latch.countDown();
                }
            }
        });
        mtConn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                mtMessenger = new Messenger(service);
                try {
                    Message m = Message.obtain(null, OfflineService.MSG_HYMT_START);
                    Bundle data = new Bundle();
                    data.putInt("gen", gen);
                    data.putString("input", inputFile.getAbsolutePath());
                    data.putString("result", resultFile.getAbsolutePath());
                    data.putString("model", hymtModelFile().getAbsolutePath());
                    m.setData(data);
                    m.replyTo = replyMessenger;
                    mtMessenger.send(m);
                } catch (RemoteException e) {
                    if (!finished[0]) {
                        finished[0] = true;
                        mtJobError = "无法启动离线翻译进程：" + e.getMessage();
                        latch.countDown();
                    }
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                mtMessenger = null;
                if (finished[0] || gen != mtGen) return;
                finished[0] = true;
                mtJobError = "Hy-MT 离线翻译进程异常退出（原生层崩溃或被系统回收内存），"
                    + "App 本身没有闪退，已完成部分保留，可改用 OPUS-MT/云端";
                latch.countDown();
            }
            @Override public void onBindingDied(ComponentName name) {
                onServiceDisconnected(name);
            }
        };
        boolean bound;
        try {
            bound = bindService(new Intent(this, OfflineService.class),
                mtConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            bound = false;
        }
        if (!bound) {
            mtJobError = "无法启动离线翻译进程，请改用云端译文";
            return null;
        }
        try {
            boolean cancelSent = false;
            while (!latch.await(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (cancelled.getAsBoolean() && !cancelSent && mtMessenger != null) {
                    cancelSent = true;
                    try {
                        mtMessenger.send(Message.obtain(null,
                            OfflineService.MSG_HYMT_CANCEL));
                    } catch (RemoteException ignored) {}
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            mtJobError = "已取消";
        } finally {
            try { unbindService(mtConn); } catch (Throwable ignored) {}
            mtConn = null;
            mtMessenger = null;
        }
        List<String> out = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(resultFile),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) out.add(Core.mtUnescapeLine(line));
        } catch (Exception ignored) {}
        if (out.isEmpty() && !mtJobError.isEmpty()) return null;
        while (out.size() < texts.size()) out.add("");
        return out;
    }

    /** Previous cue's English as Hy-MT reference context ("" if none). */
    private String prevCueText(int cueIdx) {
        if (cues == null || cueIdx <= 0 || cueIdx > cues.size()) return "";
        String t = cues.get(cueIdx - 1).text;
        return t == null ? "" : t.replace('\t', ' ');
    }

    /**
     * Run one offline-translation job (Hy-MT or OPUS-MT) in ":offline" and block the calling
     * io thread until done/cancelled. Returns translations aligned with
     * texts ("" for unfinished/failed lines), or null on hard failure
     * (mtJobError set). Progress dialog updated per sentence.
     */
    private List<String> runMtJobBlocking(List<String> texts, List<String> contexts,
            ProgressDialog pd, java.util.function.BooleanSupplier cancelled) {
        mtJobError = "";
        if (texts.isEmpty()) return new ArrayList<>();
        if (Core.OFFLINE_ENGINE_HYMT.equals(effectiveOfflineEngineNow()))
            return runHyMtJobBlocking(texts, contexts, pd, cancelled);
        String bad = verifyMtSha();
        if (bad != null) {
            mtJobError = "离线翻译模型文件 " + bad + " 完整性校验不通过，请到「设置 → 离线翻译」重新下载";
            return null;
        }
        final int gen = ++mtGen;
        final File inputFile = new File(getFilesDir(), "mt_input.txt");
        final File resultFile = new File(getFilesDir(), "mt_result.txt");
        try (FileOutputStream os = new FileOutputStream(inputFile, false)) {
            for (String t : texts)
                os.write((Core.mtEscapeLine(t) + "\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            os.getFD().sync();
        } catch (Exception e) {
            mtJobError = "写入翻译任务失败：" + e.getMessage();
            return null;
        }
        resultFile.delete();
        final java.util.concurrent.CountDownLatch latch =
            new java.util.concurrent.CountDownLatch(1);
        final boolean[] finished = {false};
        final Messenger replyMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
            @Override public void handleMessage(Message msg) {
                Bundle data = msg.getData();
                if (data == null || data.getInt("gen", -1) != gen || finished[0]) return;
                if (msg.what == OfflineService.MSG_PROGRESS) {
                    if (pd != null && pd.isShowing()) {
                        pd.setIndeterminate(false);
                        pd.setMax(data.getInt("total", texts.size()));
                        pd.setProgress(data.getInt("done", 0));
                        pd.setMessage("离线翻译 " + data.getInt("done", 0)
                            + "/" + data.getInt("total", texts.size()) + " 句…");
                    }
                } else if (msg.what == OfflineService.MSG_DONE) {
                    finished[0] = true;
                    latch.countDown();
                } else if (msg.what == OfflineService.MSG_ERROR) {
                    finished[0] = true;
                    mtJobError = data.getString("message", "未知错误");
                    latch.countDown();
                }
            }
        });
        mtConn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                mtMessenger = new Messenger(service);
                try {
                    Message m = Message.obtain(null, OfflineService.MSG_MT_START);
                    Bundle data = new Bundle();
                    data.putInt("gen", gen);
                    data.putString("input", inputFile.getAbsolutePath());
                    data.putString("result", resultFile.getAbsolutePath());
                    data.putString("encoder", mtFile(Core.MT_ENCODER_FILE).getAbsolutePath());
                    data.putString("decoder", mtFile(Core.MT_DECODER_FILE).getAbsolutePath());
                    data.putString("tokenizer",
                        mtFile(Core.MT_TOKENIZER_FILE).getAbsolutePath());
                    m.setData(data);
                    m.replyTo = replyMessenger;
                    mtMessenger.send(m);
                } catch (RemoteException e) {
                    if (!finished[0]) {
                        finished[0] = true;
                        mtJobError = "无法启动离线翻译进程：" + e.getMessage();
                        latch.countDown();
                    }
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                mtMessenger = null;
                if (finished[0] || gen != mtGen) return;
                finished[0] = true;
                mtJobError = "离线翻译进程异常退出（原生层崩溃或被系统回收内存），"
                    + "App 本身没有闪退，可改用云端译文";
                latch.countDown();
            }
            @Override public void onBindingDied(ComponentName name) {
                onServiceDisconnected(name);
            }
        };
        boolean bound;
        try {
            bound = bindService(new Intent(this, OfflineService.class),
                mtConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            bound = false;
        }
        if (!bound) {
            mtJobError = "无法启动离线翻译进程，请改用云端译文";
            return null;
        }
        try {
            boolean cancelSent = false;
            while (!latch.await(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (cancelled.getAsBoolean() && !cancelSent && mtMessenger != null) {
                    cancelSent = true;
                    try {
                        mtMessenger.send(Message.obtain(null,
                            OfflineService.MSG_MT_CANCEL));
                    } catch (RemoteException ignored) {}
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            mtJobError = "已取消";
        } finally {
            try { unbindService(mtConn); } catch (Throwable ignored) {}
            mtConn = null;
            mtMessenger = null;
        }
        if (!mtJobError.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(resultFile),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) out.add(Core.mtUnescapeLine(line));
        } catch (Exception e) {
            mtJobError = "读取离线译文失败：" + e.getMessage();
            return null;
        }
        while (out.size() < texts.size()) out.add("");
        return out;
    }

    /** Offline variant of translateMissingCues: exact one-to-one pairing. */
    private TranslateResult translateMissingCuesOffline(Core.Item it, List<Core.Cue> list,
            List<Integer> missing, ProgressDialog pd,
            java.util.function.BooleanSupplier cancelled) {
        TranslateResult r = new TranslateResult();
        r.total = missing.size();
        if (!offlineModelReadyNow()) {
            r.error = "离线翻译模型还没下载，去「设置 → 离线翻译」下载 Hy-MT（约440MB）"
                + "或 OPUS-MT（约119MB）后重试";
            r.remaining = r.total;
            return r;
        }
        List<String> texts = new ArrayList<>();
        List<String> contexts = new ArrayList<>();
        for (int idx : missing) {
            texts.add(list.get(idx).text);
            contexts.add(idx > 0 && list.get(idx - 1).text != null
                ? list.get(idx - 1).text.replace('\t', ' ') : "");
        }
        List<String> out = runMtJobBlocking(texts, contexts, pd, cancelled);
        if (out == null) {
            r.error = mtJobError;
            r.cancelled = cancelled.getAsBoolean();
            r.remaining = Core.missingTranslationIndexes(list).size();
            return r;
        }
        for (int k = 0; k < missing.size() && k < out.size(); k++) {
            String zh = out.get(k) == null ? "" : out.get(k).trim();
            if (!zh.isEmpty()
                    && Core.applySingleTranslation(list, missing.get(k), zh, false))
                r.applied++;
        }
        saveCuesForItem(it, list);
        ui.post(() -> {
            if (currentItem == it && cues == list && cueAdapter != null)
                cueAdapter.notifyDataSetChanged();
        });
        r.cancelled = cancelled.getAsBoolean();
        r.remaining = Core.missingTranslationIndexes(list).size();
        if (r.remaining > 0 && !r.cancelled && r.error.isEmpty())
            r.error = "部分句子离线翻译为空，可再点「AI译文」重试"
                + (mtJobError.isEmpty() ? "" : "（" + mtJobError + "）");
        return r;
    }

    // ---------- v0.19: offline transcription (sherpa-onnx SenseVoiceSmall) ----------
    private File offlineDir() {
        File d = new File(getFilesDir(), "models/sensevoice");
        d.mkdirs();
        return d;
    }
    private File offlineModelFile() { return new File(offlineDir(), Core.OFFLINE_MODEL_FILE); }
    private File offlineTokensFile() { return new File(offlineDir(), Core.OFFLINE_TOKENS_FILE); }
    private long offlinePartBytes() {
        long n = 0;
        File mp = new File(offlineDir(), Core.OFFLINE_MODEL_FILE + ".part");
        File tp = new File(offlineDir(), Core.OFFLINE_TOKENS_FILE + ".part");
        if (mp.exists()) n += mp.length();
        if (tp.exists()) n += tp.length();
        return n;
    }
    private boolean isArm64Device() {
        return Core.isArm64Supported(Build.SUPPORTED_ABIS);
    }
    private String offlineModelStateNow() {
        return Core.offlineModelState(offlineModelFile().length(),
            offlineTokensFile().length(), offlinePartBytes());
    }
    private void refreshOfflineStatus() {
        if (offlineStatusView == null) return;
        String state = offlineModelStateNow();
        String text;
        if (!isArm64Device())
            text = "模型状态：本机不是 arm64-v8a 设备，离线转录不支持（云端 AI字幕不受影响）";
        else if (offlineDownloading)
            text = "模型状态：下载中…（进度见弹窗，可取消后断点续传）";
        else if ("ready".equals(state))
            text = "模型状态：已下载（约 240MB），可断网离线转录";
        else if ("corrupt".equals(state))
            text = "模型状态：文件损坏（大小不符），请点「重新下载模型」";
        else if ("partial".equals(state))
            text = "模型状态：已下载一部分（约 " + Math.max(1, offlinePartBytes() / 1048576)
                + "MB），点下载可断点续传";
        else
            text = "模型状态：未下载（约 240MB，建议连 WiFi 下载）";
        offlineStatusView.setText(text);
        if (offlineDownloadBtn != null) {
            offlineDownloadBtn.setEnabled(isArm64Device() && !offlineDownloading);
            offlineDownloadBtn.setText("ready".equals(state) ? "模型已下载"
                : "corrupt".equals(state) ? "重新下载模型"
                : "partial".equals(state) ? "继续下载模型" : "下载模型（约240MB）");
        }
    }

    private void confirmDownloadOfflineModel() {
        if (!isArm64Device()) { toast("本机不是 arm64-v8a 设备，离线转录不支持"); return; }
        if (offlineDownloading) { toast("模型正在下载中"); return; }
        if ("ready".equals(offlineModelStateNow())) { toast("离线模型已下载，可直接用「离线生成字幕」"); return; }
        new AlertDialog.Builder(this).setTitle("下载离线模型")
            .setMessage("下载 SenseVoiceSmall 本地模型约 240MB 到 App 私有目录"
                + "（优先国内镜像 hf-mirror，失败自动切 huggingface；支持断点续传，"
                + "取消后再次下载会接着下）。建议连 WiFi。下载完成后断网也能免费转录。")
            .setPositiveButton("开始下载", (d, w) -> startOfflineModelDownload())
            .setNegativeButton("取消", null).show();
    }

    private void startOfflineModelDownload() {
        offlineDownloading = true;
        offlineDownloadCancelled = false;
        refreshOfflineStatus();
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("下载离线模型");
        pd.setMessage("正在连接下载源…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> offlineDownloadCancelled = true);
        pd.show();
        io.execute(() -> {
            try {
                downloadOfflineFile(Core.OFFLINE_TOKENS_FILE, 0, pd);
                downloadOfflineFile(Core.OFFLINE_MODEL_FILE, Core.OFFLINE_TOKENS_BYTES, pd);
                if (!"ready".equals(offlineModelStateNow()))
                    throw new Exception("模型文件大小校验不通过，请删除后重新下载");
                // v0.20: content integrity (SHA-256), not just size
                ui.post(() -> { if (pd.isShowing()) pd.setMessage("下载完成，正在校验模型完整性…"); });
                String bad = verifyOfflineModelSha();
                if (bad != null) {
                    new File(offlineDir(), bad).delete();
                    throw new Exception("模型文件 " + bad + " 完整性校验不通过（下载内容损坏），"
                        + "已删除该文件，请重新点下载（会重新下载该文件）");
                }
                ui.post(() -> {
                    pd.dismiss();
                    toast("离线模型已下载完成，可在播放页用「离线生成字幕」，或把字幕来源切到离线转录");
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? String.valueOf(e) : e.getMessage();
                ui.post(() -> {
                    pd.dismiss();
                    if (offlineDownloadCancelled || msg.contains("已取消"))
                        toast("已取消下载，已下部分保留，再次点下载可断点续传");
                    else
                        new AlertDialog.Builder(this).setTitle("模型下载失败")
                            .setMessage(msg + "\n\n已下载部分已保留，检查网络后再次点「下载模型」"
                                + "可断点续传（会自动尝试 hf-mirror 与 huggingface 两个源）。")
                            .setPositiveButton("知道了", null).show();
                });
            } finally {
                offlineDownloading = false;
                ui.post(this::refreshOfflineStatus);
            }
        });
    }

    /**
     * Download one model file with Range resume + mirror fallback, then
     * verify the exact byte size before renaming .part into place.
     * Blocking; io thread only.
     */
    private void downloadOfflineFile(String name, long baseDoneBytes, ProgressDialog pd)
            throws Exception {
        downloadModelFile(offlineDir(), name, Core.offlineExpectedBytes(name),
            Core.offlineDownloadUrls(name), baseDoneBytes, Core.OFFLINE_TOTAL_BYTES,
            () -> offlineDownloadCancelled, pd);
    }

    /**
     * Generic model-file download (v0.30, shared by SenseVoice + OPUS-MT):
     * Range resume + mirror fallback, exact-size verify before rename.
     */
    private void downloadModelFile(File dir, String name, long expected, String[] urls,
            long baseDoneBytes, long totalBytes,
            java.util.function.BooleanSupplier cancelFlag, ProgressDialog pd)
            throws Exception {
        File out = new File(dir, name);
        File part = new File(dir, name + ".part");
        if (out.exists() && out.length() == expected) return;
        if (out.exists()) out.delete(); // wrong size: corrupt, re-download
        if (part.exists() && part.length() > expected) part.delete();
        if (part.exists() && part.length() == expected) {
            if (!part.renameTo(out)) throw new Exception("保存模型文件失败（" + name + "）");
            return;
        }
        Exception lastError = null;
        for (String url : urls) {
            if (cancelFlag.getAsBoolean()) throw new Exception("已取消下载");
            long offset = part.exists() ? part.length() : 0;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "jingting-android/" + appVersionLabel());
                if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
                int code = c.getResponseCode();
                boolean append;
                if (code == 206) append = offset > 0;
                else if (code == 200) { append = false; offset = 0; } // Range ignored: restart
                else if (code == 416) { part.delete(); throw new Exception("下载源拒绝断点续传（HTTP 416），将从头重试"); }
                else throw new Exception("下载源返回 HTTP " + code + "（" + name + "）");
                long done = offset;
                try (InputStream in = c.getInputStream();
                     OutputStream os = new FileOutputStream(part, append)) {
                    byte[] buf = new byte[262144];
                    int n;
                    long lastUi = 0;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelFlag.getAsBoolean()) throw new Exception("已取消下载");
                        os.write(buf, 0, n);
                        done += n;
                        if (done > expected) {
                            os.close();
                            part.delete();
                            throw new Exception("下载文件大小超过预期（" + name + "），已删除损坏文件，请重试");
                        }
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 300) {
                            lastUi = now;
                            final long shownDone = done;
                            ui.post(() -> {
                                if (pd.isShowing()) {
                                    pd.setProgress(Core.offlineDownloadPercent(
                                        baseDoneBytes + shownDone, totalBytes));
                                    pd.setMessage("下载 " + name + "："
                                        + (shownDone / 1048576) + " / "
                                        + Math.max(1, expected / 1048576) + " MB（可取消，支持断点续传）");
                                }
                            });
                        }
                    }
                }
                if (part.length() == expected) {
                    if (out.exists()) out.delete();
                    if (!part.renameTo(out))
                        throw new Exception("保存模型文件失败（" + name + "）");
                    return;
                }
                throw new Exception("下载中断（" + name + " 已下 "
                    + (part.length() / 1048576) + "MB），将切换下载源续传");
            } catch (Exception e) {
                if (cancelFlag.getAsBoolean()) throw e;
                lastError = e; // keep .part, try the next source resuming from it
            }
        }
        throw lastError != null ? lastError : new Exception("模型下载失败（" + name + "）");
    }

    private void confirmDeleteOfflineModel() {
        if (offlineDownloading) { toast("模型正在下载，先取消下载再删除"); return; }
        if ("missing".equals(offlineModelStateNow())) { toast("还没有下载离线模型"); return; }
        new AlertDialog.Builder(this).setTitle("删除离线模型")
            .setMessage("删除本地 SenseVoiceSmall 模型（约 240MB）释放空间？"
                + "之后离线转录需重新下载；云端 AI字幕不受影响。")
            .setPositiveButton("删除", (d, w) -> {
                offlineModelFile().delete();
                offlineTokensFile().delete();
                new File(offlineDir(), Core.OFFLINE_MODEL_FILE + ".part").delete();
                new File(offlineDir(), Core.OFFLINE_TOKENS_FILE + ".part").delete();
                prefs.edit().remove("offline_sha_verified").apply();
                refreshOfflineStatus();
                toast("离线模型已删除");
            })
            .setNegativeButton("取消", null).show();
    }

    /**
     * Offline subtitles for the current item: download cloud file first if
     * needed (playback keeps streaming), decode locally, recognize with
     * sherpa-onnx SenseVoiceSmall. No 25MB limit, no Key/network needed
     * for the English cues.
     */
    private void runOfflineTranscription() {
        if (Core.isPreviewItem(currentItem)) { promptImportPreview("离线生成字幕"); return; }
        final Core.Item it = currentItem;
        if (it == null || "sample".equals(it.id)) {
            toast("示例对话不用生成字幕，打开一篇自己的材料再试");
            return;
        }
        if (!isArm64Device()) {
            new AlertDialog.Builder(this).setTitle("离线转录不支持")
                .setMessage("离线转录的本地引擎只支持 arm64-v8a 设备，本机架构为 "
                    + Arrays.toString(Build.SUPPORTED_ABIS)
                    + "。请改用云端 AI字幕（设置里把字幕来源切回云端 AI）。")
                .setPositiveButton("去设置", (d, w) -> showSettings())
                .setNegativeButton("取消", null).show();
            return;
        }
        String state = offlineModelStateNow();
        if (!"ready".equals(state)) {
            new AlertDialog.Builder(this).setTitle("离线转录")
                .setMessage("corrupt".equals(state)
                    ? "本地模型文件损坏（大小不符），请到「设置 → 离线转录」重新下载模型（约 240MB）。"
                    : "还没下载离线模型。请先到「设置 → 离线转录」下载 SenseVoiceSmall "
                        + "模型（约 240MB，建议 WiFi，支持断点续传），下载后断网也能免费转录。")
                .setPositiveButton("去设置下载", (d, w) -> showSettings())
                .setNegativeButton("取消", null).show();
            return;
        }
        boolean localExists = !it.path.isEmpty() && new File(it.path).exists();
        if (!localExists && !it.isCloud() && !it.isStream()) {
            toast("媒体文件不在手机上了，请重新导入");
            return;
        }
        if (!localExists && it.isCloud() && prefs.getString("bd_access", "").isEmpty()) {
            toast("百度网盘授权已失效，请点「百度网盘」重新授权后再生成字幕");
            return;
        }
        aiCancelled = false;
        final int gen = ++offlineGen;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("离线字幕（本地·免费）");
        pd.setMessage(localExists ? "正在校验离线模型…" : it.isStream() && !it.isCloud() ? "正在下载素材文件（播放不受影响）…" : "正在从百度网盘下载文件（播放不受影响）…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> {
            aiCancelled = true;
            sendOfflineCancel();
        });
        pd.show();
        io.execute(() -> {
            try {
                File file;
                if (!localExists) {
                    file = ensureLocalFile(it, new DlProgress() {
                        public boolean cancelled() { return aiCancelled; }
                        public void progress(int pct) {
                            ui.post(() -> { if (pd.isShowing()) pd.setProgress(pct / 5); });
                        }
                    });
                } else {
                    file = new File(it.path);
                }
                if (aiCancelled) throw new Exception("已取消");
                // v0.20: verify model integrity (SHA-256) before handing it
                // to native code; a same-size corrupt download otherwise
                // aborts inside sherpa-onnx with no Java error.
                ui.post(() -> { if (pd.isShowing()) pd.setMessage("正在校验离线模型完整性…"); });
                String badFile = verifyOfflineModelSha();
                if (badFile != null) {
                    ui.post(() -> {
                        pd.dismiss();
                        new AlertDialog.Builder(this).setTitle("离线模型已损坏")
                            .setMessage("模型文件 " + badFile + " 完整性校验（SHA-256）不通过，"
                                + "下载内容已损坏（大小对但内容不对），这正是之前离线字幕闪退的"
                                + "可能原因。删除后重新下载即可修复（约 240MB，建议 WiFi）。")
                            .setPositiveButton("删除并重新下载", (d, w) -> {
                                offlineModelFile().delete();
                                offlineTokensFile().delete();
                                prefs.edit().remove("offline_sha_verified").apply();
                                showSettings();
                                confirmDownloadOfflineModel();
                            })
                            .setNegativeButton("取消", null).show();
                    });
                    return;
                }
                if (aiCancelled) throw new Exception("已取消");
                ui.post(() -> { if (pd.isShowing()) pd.setMessage("正在启动离线引擎…"); });
                startOfflineServiceJob(gen, it, file, pd);
            } catch (OutOfMemoryError e) {
                ui.post(() -> { pd.dismiss();
                    toast("离线转录失败：内存不足，文件可能太长，请截取分段后再试"); });
            } catch (Throwable e) {
                ui.post(() -> { pd.dismiss();
                    toast(aiCancelled ? "已取消离线转录"
                        : "离线字幕失败：" + e.getMessage()); });
            }
        });
    }

    /**
     * v0.20: SHA-256 verify the downloaded model files. Returns the name
     * of the first bad file, or null when both are intact. A successful
     * verification is cached against file size+mtime so later runs skip
     * re-hashing 240MB. Blocking; io thread only.
     */
    private String verifyOfflineModelSha() {
        File model = offlineModelFile(), tokens = offlineTokensFile();
        String stamp = model.length() + ":" + model.lastModified()
            + ":" + tokens.length() + ":" + tokens.lastModified();
        if (stamp.equals(prefs.getString("offline_sha_verified", ""))) return null;
        CrashLog.breadcrumb(this, Core.OFFLINE_STEP_VERIFY, "");
        try {
            if (!Core.offlineSha256Ok(sha256Hex(tokens), Core.OFFLINE_TOKENS_FILE))
                return Core.OFFLINE_TOKENS_FILE;
            if (!Core.offlineSha256Ok(sha256Hex(model), Core.OFFLINE_MODEL_FILE))
                return Core.OFFLINE_MODEL_FILE;
        } catch (Exception e) {
            return Core.OFFLINE_MODEL_FILE;
        }
        prefs.edit().putString("offline_sha_verified", stamp).apply();
        return null;
    }

    private static String sha256Hex(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1048576];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    /**
     * v0.20: run the offline engine in OfflineService's ":offline"
     * process. A native crash there surfaces here as
     * onServiceDisconnected + the breadcrumb step, not an app flash-exit.
     */
    private void startOfflineServiceJob(final int gen, final Core.Item it,
            final File file, final ProgressDialog pd) {
        startOfflineServiceJob(gen, it, file, pd, -1, 0);
    }

    /** singleIdx >= 0: v0.34 single-cue re-recognition of a clip WAV;
     *  the result replaces only that cue instead of the whole subtitle. */
    private void startOfflineServiceJob(final int gen, final Core.Item it,
            final File file, final ProgressDialog pd,
            final int singleIdx, final long clipStartMs) {
        final File resultFile = new File(getFilesDir(),
            singleIdx >= 0 ? "offline_cue_result.srt" : "offline_result.srt");
        final boolean[] finished = {false};
        final Messenger replyMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
            @Override public void handleMessage(Message msg) {
                Bundle data = msg.getData();
                if (data == null || data.getInt("gen", -1) != gen || finished[0]) return;
                if (msg.what == OfflineService.MSG_PROGRESS) {
                    if (pd.isShowing()) {
                        pd.setProgress(data.getInt("pct", 0));
                        pd.setMessage(data.getString("message", "离线转录中…"));
                    }
                } else if (msg.what == OfflineService.MSG_DONE) {
                    finished[0] = true;
                    unbindOfflineService();
                    CrashLog.clearBreadcrumb(MainActivity.this);
                    io.execute(() -> {
                        try {
                            List<Core.Cue> parsed = Core.parseSubtitles(
                                readAll(new FileInputStream(resultFile)));
                            if (parsed.isEmpty()) throw new Exception("离线识别没有返回文字");
                            if (singleIdx >= 0)
                                finishSingleCueRecognition(it, singleIdx,
                                    clipStartMs, parsed, pd);
                            else
                                finishTranscription(it, parsed, pd,
                                    "（本地 SenseVoiceSmall，逐词时间戳）", "离线字幕");
                        } catch (Throwable e) {
                            ui.post(() -> { pd.dismiss();
                                toast("离线字幕失败：" + e.getMessage()); });
                        }
                    });
                } else if (msg.what == OfflineService.MSG_ERROR) {
                    finished[0] = true;
                    unbindOfflineService();
                    pd.dismiss();
                    String step = data.getString("step", "");
                    String message = data.getString("message", "未知错误");
                    if (aiCancelled || "已取消".equals(message)) {
                        toast("已取消离线转录");
                    } else {
                        showOfflineErrorDialog(step, message);
                    }
                }
            }
        });
        offlineConn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                offlineServiceMessenger = new Messenger(service);
                try {
                    Message m = Message.obtain(null, OfflineService.MSG_START);
                    Bundle data = new Bundle();
                    data.putInt("gen", gen);
                    data.putString("file", file.getAbsolutePath());
                    data.putString("model", offlineModelFile().getAbsolutePath());
                    data.putString("tokens", offlineTokensFile().getAbsolutePath());
                    data.putString("result", resultFile.getAbsolutePath());
                    m.setData(data);
                    m.replyTo = replyMessenger;
                    offlineServiceMessenger.send(m);
                } catch (RemoteException e) {
                    if (!finished[0]) {
                        finished[0] = true;
                        pd.dismiss();
                        showOfflineErrorDialog(Core.OFFLINE_STEP_START,
                            "无法启动离线引擎进程：" + e.getMessage());
                    }
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                // The :offline process died (native abort / LMK kill).
                offlineServiceMessenger = null;
                if (finished[0] || gen != offlineGen) return;
                finished[0] = true;
                pd.dismiss();
                String[] crumb = CrashLog.readBreadcrumb(MainActivity.this);
                String step = crumb != null ? crumb[0] : "";
                String detail = crumb != null ? crumb[2] : "";
                CrashLog.note(MainActivity.this,
                    "离线引擎进程异常退出 step=" + step + " " + detail);
                if (aiCancelled) { toast("已取消离线转录"); return; }
                showOfflineErrorDialog(step,
                    "离线引擎进程异常退出（原生层崩溃或被系统回收内存）"
                        + (detail.isEmpty() ? "" : "，中断位置：" + detail)
                        + "。App 本身没有闪退，云端 AI字幕可正常使用。");
            }
            @Override public void onBindingDied(ComponentName name) {
                onServiceDisconnected(name);
            }
        };
        boolean bound;
        try {
            bound = bindService(new Intent(this, OfflineService.class),
                offlineConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            bound = false;
        }
        if (!bound) {
            finished[0] = true;
            ui.post(() -> { pd.dismiss();
                showOfflineErrorDialog(Core.OFFLINE_STEP_START,
                    "无法启动离线引擎进程，请改用云端 AI字幕"); });
        }
    }

    /**
     * v0.21: one-tap offline engine self-test. Runs native load + model
     * load + a real decode of synthetic audio in the ":offline" process
     * and reports version/timings, or the exact breadcrumb step if the
     * engine process dies — verifying the SM8850 SIGILL fix on-device.
     */
    private void runOfflineSelfTest() {
        if (!isArm64Device()) { toast("本机不是 arm64-v8a 设备，离线转录不支持"); return; }
        if (!"ready".equals(offlineModelStateNow())) {
            toast("请先下载离线模型（约 240MB）再测试");
            return;
        }
        final int gen = ++offlineGen;
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("测试离线引擎");
        pd.setMessage("正在校验模型并运行自检…");
        pd.setCancelable(false);
        pd.show();
        io.execute(() -> {
            String bad = verifyOfflineModelSha();
            if (bad != null) {
                ui.post(() -> {
                    pd.dismiss();
                    showOfflineErrorDialog(Core.OFFLINE_STEP_VERIFY,
                        "模型文件 " + bad + " 完整性校验不通过，请删除后重新下载模型。");
                });
                return;
            }
            ui.post(() -> {
                if (pd.isShowing()) pd.setMessage("正在加载引擎并识别测试音频…");
                final boolean[] finished = {false};
                final Messenger replyMessenger = new Messenger(
                        new Handler(Looper.getMainLooper()) {
                    @Override public void handleMessage(Message msg) {
                        Bundle data = msg.getData();
                        if (data == null || data.getInt("gen", -1) != gen
                                || finished[0]) return;
                        if (msg.what == OfflineService.MSG_DONE) {
                            finished[0] = true;
                            unbindOfflineService();
                            CrashLog.clearBreadcrumb(MainActivity.this);
                            pd.dismiss();
                            new AlertDialog.Builder(MainActivity.this)
                                .setTitle("离线引擎自检")
                                .setMessage(data.getString("report", "自检通过 ✓"))
                                .setPositiveButton("知道了", null).show();
                        } else if (msg.what == OfflineService.MSG_ERROR) {
                            finished[0] = true;
                            unbindOfflineService();
                            pd.dismiss();
                            showOfflineErrorDialog(data.getString("step", ""),
                                "离线引擎自检失败：" + data.getString("message", "未知错误"));
                        }
                    }
                });
                offlineConn = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name,
                            IBinder service) {
                        offlineServiceMessenger = new Messenger(service);
                        try {
                            Message m = Message.obtain(null, OfflineService.MSG_START);
                            Bundle data = new Bundle();
                            data.putInt("gen", gen);
                            data.putBoolean("selftest", true);
                            data.putString("model", offlineModelFile().getAbsolutePath());
                            data.putString("tokens", offlineTokensFile().getAbsolutePath());
                            m.setData(data);
                            m.replyTo = replyMessenger;
                            offlineServiceMessenger.send(m);
                        } catch (RemoteException e) {
                            if (!finished[0]) {
                                finished[0] = true;
                                pd.dismiss();
                                showOfflineErrorDialog(Core.OFFLINE_STEP_START,
                                    "无法启动离线引擎进程：" + e.getMessage());
                            }
                        }
                    }
                    @Override public void onServiceDisconnected(ComponentName name) {
                        offlineServiceMessenger = null;
                        if (finished[0] || gen != offlineGen) return;
                        finished[0] = true;
                        pd.dismiss();
                        String[] crumb = CrashLog.readBreadcrumb(MainActivity.this);
                        String step = crumb != null ? crumb[0] : "";
                        String detail = crumb != null ? crumb[2] : "";
                        CrashLog.note(MainActivity.this,
                            "离线引擎自检进程异常退出 step=" + step + " " + detail);
                        showOfflineErrorDialog(step,
                            "离线引擎自检时进程异常退出（原生层崩溃）"
                                + (detail.isEmpty() ? "" : "，中断位置：" + detail)
                                + "。请查看崩溃日志发给开发者。");
                    }
                    @Override public void onBindingDied(ComponentName name) {
                        onServiceDisconnected(name);
                    }
                };
                boolean bound;
                try {
                    bound = bindService(new Intent(this, OfflineService.class),
                        offlineConn, Context.BIND_AUTO_CREATE);
                } catch (Throwable t) {
                    bound = false;
                }
                if (!bound && !finished[0]) {
                    finished[0] = true;
                    pd.dismiss();
                    showOfflineErrorDialog(Core.OFFLINE_STEP_START,
                        "无法启动离线引擎进程");
                }
            });
        });
    }

    private void sendOfflineCancel() {
        Messenger m = offlineServiceMessenger;
        if (m == null) return;
        try { m.send(Message.obtain(null, OfflineService.MSG_CANCEL)); }
        catch (RemoteException ignored) {}
    }

    private void unbindOfflineService() {
        offlineServiceMessenger = null;
        if (offlineConn != null) {
            try { unbindService(offlineConn); } catch (Throwable ignored) {}
            offlineConn = null;
        }
    }

    /** Offline failure dialog: step + message + log/cloud fallbacks. */
    private void showOfflineErrorDialog(String step, String message) {
        new AlertDialog.Builder(this).setTitle("离线字幕失败")
            .setMessage("失败步骤：" + Core.offlineStepLabel(step) + "\n" + message
                + "\n\n可改用云端 AI字幕（设置里把字幕来源切回云端 AI），"
                + "或查看崩溃日志发给开发者定位。")
            .setPositiveButton("查看日志", (d, w) -> showCrashLogDialog())
            .setNegativeButton("知道了", null).show();
    }

    private void showCrashLogDialog() {
        String log = CrashLog.readLog(this);
        String[] crumb = CrashLog.readBreadcrumb(this);
        String diag = prefs.getString("last_seek_diag", "");
        String head = (diag.isEmpty() ? "" : "最近点句跳转：" + diag + "\n\n")
            + (crumb != null
            ? "最近离线步骤：" + Core.offlineStepLabel(crumb[0])
                + (crumb[2].isEmpty() ? "" : "（" + crumb[2] + "）") + "\n\n"
            : "");
        TextView tv = tv(log.isEmpty() && head.isEmpty()
            ? "暂无崩溃/离线日志。" : head + log, 12, INK);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this).setTitle("崩溃/离线日志")
            .setView(sv)
            .setPositiveButton("复制日志", (d, w) -> copyCrashLog())
            .setNeutralButton("清除日志", (d, w) -> {
                CrashLog.clearLog(this);
                toast("日志已清除");
            })
            .setNegativeButton("关闭", null).show();
    }

    private void copyCrashLog() {
        String log = CrashLog.readLog(this);
        String[] crumb = CrashLog.readBreadcrumb(this);
        String diag = prefs.getString("last_seek_diag", "");
        String text = (diag.isEmpty() ? "" : "最近点句跳转：" + diag + "\n")
            + (crumb != null
            ? "最近离线步骤：" + Core.offlineStepLabel(crumb[0]) + " " + crumb[2] + "\n"
            : "") + log;
        if (text.trim().isEmpty()) { toast("暂无日志可复制"); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("jingting-log", text));
            toast("日志已复制，可粘贴发给开发者");
        }
    }

    /**
     * POST {base}/audio/transcriptions. Whisper-style APIs return verbose_json
     * segments; text-only models (SenseVoiceSmall via SiliconFlow) fall back
     * to estimated timelines in Core. If the provider rejects verbose_json /
     * timestamp params (HTTP 400), retry once with plain json. Blocking; io only.
     */
    /**
     * Bailian transcription (v0.18). Default qwen-audio-3.1-asr-flash:
     * Base64 Data URI to the DashScope multimodal-generation endpoint with
     * SSE, yielding real sentence timestamps. Alternative qwen3-asr-flash
     * goes through compatible-mode chat and returns text only (estimated
     * timeline). Sync API limits: <=5 minutes, <=25MB here. Blocking; io only.
     */
    private Core.TranscriptionResult transcribeFileBailian(File file, long durationMs)
            throws Exception {
        if (file.length() > Core.AI_MAX_BYTES)
            throw new Exception("文件约 " + (file.length() / 1048576)
                + "MB，超过 25MB 上限，请截取/压缩，或在「设置」切换硅基流动/Groq 转录");
        if (durationMs > 305000)
            throw new Exception("阿里云百炼同步转录单文件最长约 5 分钟，本文件约 "
                + Math.round(durationMs / 60000.0) + " 分钟，请截取后再试，"
                + "或在「设置」切换硅基流动/Groq 转录长文件");
        String model = prefs.getString("ai_model", "").trim();
        if (model.isEmpty()) model = Core.BAILIAN_TRANSCRIBE_MODEL;
        byte[] bytes;
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[262144]; int n;
            while ((n = in.read(buf)) > 0) {
                if (aiCancelled) throw new Exception("已取消");
                out.write(buf, 0, n);
            }
            bytes = out.toByteArray();
        }
        String base64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
        String format = Core.audioFormatForName(file.getName());
        Core.TranscriptionResult parsed;
        if (Core.BAILIAN_TRANSCRIBE_MODEL_ALT.equals(model)) {
            // qwen3-asr-flash: compatible-mode chat, text only, no timestamps
            String body = httpPostJson(aiBase() + "/chat/completions",
                prefs.getString("ai_key", ""),
                Core.bailianChatAsrRequestJson(model, base64, format));
            parsed = Core.parseBailianAsrJson(body, durationMs);
        } else {
            String json = Core.bailianAsrRequestJson(model, base64, format);
            int code; String body;
            try {
                HttpURLConnection c = (HttpURLConnection)
                    new URL(Core.BAILIAN_ASR_ENDPOINT).openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(20000); c.setReadTimeout(600000);
                c.setDoOutput(true);
                c.setRequestProperty("Authorization",
                    "Bearer " + prefs.getString("ai_key", ""));
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setRequestProperty("X-DashScope-SSE", "enable");
                c.setRequestProperty("Accept", "text/event-stream");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(json.getBytes(StandardCharsets.UTF_8));
                }
                code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in == null) {
                    body = "";
                } else if (code >= 400) {
                    body = readAll(in);
                } else {
                    // stream SSE events line by line (cancellable between lines)
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            if (aiCancelled) throw new Exception("已取消");
                            sb.append(line).append('\n');
                        }
                    }
                    body = sb.toString();
                }
            } catch (IOException e) {
                throw new Exception(Core.aiNetworkErrorMessage(aiBase(),
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                    aiSlotPrefsMap()));
            }
            if (code >= 400)
                throw new Exception(Core.aiErrorMessage(code, body, aiBase()));
            parsed = Core.parseBailianAsrSse(body, durationMs);
            if (parsed.cues.isEmpty())
                parsed = Core.parseBailianAsrJson(body, durationMs);
        }
        if (parsed.cues.isEmpty())
            throw new Exception("百炼接口返回里没解析出字幕"
                + (parsed.error.isEmpty() ? "" : "（" + parsed.error + "）")
                + "，请确认转录模型可用（默认 " + Core.BAILIAN_TRANSCRIBE_MODEL
                + "，地域华北2·北京，单文件不超过约 5 分钟）");
        return parsed;
    }

    private Core.TranscriptionResult transcribeFile(File file, long durationMs) throws Exception {
        // v0.18: Bailian has its own sync/SSE protocol, not /audio/transcriptions
        if (Core.PRESET_BAILIAN.equals(prefs.getString("ai_active_provider", ""))
                || Core.isBailianBase(aiBase()))
            return transcribeFileBailian(file, durationMs);
        // Zhipu ASR is paid and capped at 30s/wav|mp3: not for whole lessons.
        if (Core.PRESET_ZHIPU.equals(prefs.getString("ai_active_provider", ""))
                || Core.isZhipuBase(aiBase())) {
            String fmt = Core.audioFormatForName(file.getName());
            if (durationMs > Core.ZHIPU_ASR_MAX_MS)
                throw new Exception("智谱转录单次最长 30 秒且为付费模型，不适合整篇转录"
                    + "（本文件约 " + Math.round(durationMs / 1000.0) + " 秒）。"
                    + "请在「设置」切换硅基流动/阿里云百炼/Groq 做 AI字幕，"
                    + "智谱主要用来做长期免费的翻译（glm-4.7-flash）");
            if (!"wav".equals(fmt) && !"mp3".equals(fmt))
                throw new Exception("智谱转录仅支持 wav/mp3（当前 ." + fmt + "）且付费、单次≤30秒；"
                    + "整篇 AI字幕请切换硅基流动/阿里云百炼/Groq，智谱主要用于翻译");
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean verbose = attempt == 0;
            String boundary = "----jingting" + System.currentTimeMillis();
            int code; String body;
            try {
                HttpURLConnection c = (HttpURLConnection)
                    new URL(aiBase() + "/audio/transcriptions").openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(20000); c.setReadTimeout(600000);
                c.setDoOutput(true);
                c.setRequestProperty("Authorization", "Bearer " + prefs.getString("ai_key", ""));
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                try (OutputStream os = c.getOutputStream()) {
                    writePart(os, boundary, "model", prefs.getString("ai_model", "whisper-1"));
                    writePart(os, boundary, "language", "en");
                    writePart(os, boundary, "response_format", verbose ? "verbose_json" : "json");
                    if (verbose) {
                        writePart(os, boundary, "timestamp_granularities[]", "segment");
                        // v0.29: word timestamps where known to work, so
                        // cue starts align to the first word, not a
                        // word-count redistribution of the segment span
                        if (Core.wantsWordTimestamps(aiBase(),
                                prefs.getString("ai_model", "")))
                            writePart(os, boundary, "timestamp_granularities[]", "word");
                    }
                    os.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        + file.getName() + "\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                    try (InputStream in = new FileInputStream(file)) {
                        byte[] buf = new byte[262144]; int n;
                        while ((n = in.read(buf)) > 0) {
                            if (aiCancelled) throw new Exception("已取消");
                            os.write(buf, 0, n);
                        }
                    }
                    os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                }
                code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                body = in == null ? "" : readAll(in);
            } catch (IOException e) {
                throw new Exception(Core.aiNetworkErrorMessage(aiBase(),
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                    aiSlotPrefsMap()));
            }
            if (code >= 400) {
                String b = body == null ? "" : body.toLowerCase();
                boolean formatRejected = verbose && code == 400 && (b.contains("response_format")
                    || b.contains("verbose") || b.contains("timestamp"));
                if (formatRejected && !aiCancelled) continue; // retry as plain json
                throw new Exception(Core.aiErrorMessage(code, body, aiBase()));
            }
            Core.TranscriptionResult parsed = Core.parseTranscriptionResult(body, durationMs);
            if (parsed.cues.isEmpty())
                throw new Exception("接口返回里没解析出字幕，请确认转录模型可用（硅基流动可用 "
                    + Core.SILICONFLOW_TRANSCRIBE_MODEL + "，阿里云百炼可用 "
                    + Core.BAILIAN_TRANSCRIBE_MODEL + "，智谱可用 " + Core.ZHIPU_TRANSCRIBE_MODEL
                    + "（付费·≤30秒），Groq 可用 whisper-large-v3-turbo）");
            return parsed;
        }
        throw new Exception("转录失败，请稍后再试");
    }
    private static void writePart(OutputStream os, String boundary, String name, String value) throws Exception {
        os.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
            + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override protected void onPause() {
        super.onPause();
        saveProgress();
    }
    @Override protected void onResume() {
        super.onResume();
        // v0.23: surface may have been recreated while backgrounded
        attachSurfaceToPlayer();
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacks(tick);
        saveProgress();
        stopPlaybackService();
        abandonPlayAudioFocus();
        try { unregisterReceiver(playbackControlReceiver); }
        catch (Exception ignored) {}
        if (player != null) player.release();
        if (tts != null) tts.shutdown();
        io.shutdownNow();
        cacheIo.shutdownNow();
    }
}
