package com.uc.jingting;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

import java.io.File;

/**
 * v0.39 background playback: a mediaPlayback foreground service keeps the
 * process (and the Activity's MediaPlayer) alive when the app is
 * backgrounded or the screen locks, and shows the media notification
 * (title / cover / prev-cue / play-pause / next-cue). Control actions are
 * broadcast back to MainActivity, which owns the player; the service
 * itself never touches playback, so tap-seek / frame-index logic is
 * untouched. A MediaSession mirrors state for lock-screen / headset
 * controls.
 */
public class PlaybackService extends Service {
    public static final String ACTION_TOGGLE = "com.uc.jingting.action.TOGGLE";
    public static final String ACTION_PREV = "com.uc.jingting.action.PREV_CUE";
    public static final String ACTION_NEXT = "com.uc.jingting.action.NEXT_CUE";
    public static final String ACTION_STOP = "com.uc.jingting.action.STOP";
    public static final String ACTION_CONTROL = "com.uc.jingting.action.CONTROL";
    public static final String EXTRA_CMD = "cmd";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_PLAYING = "playing";
    public static final String EXTRA_COVER = "cover";
    public static final String EXTRA_POS = "pos";
    public static final String EXTRA_DUR = "dur";
    private static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 3901;
    static volatile boolean running = false;

    private MediaSession session;
    private String lastCoverPath = "";
    private Bitmap coverBitmap;

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager)
            getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                "后台播放", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("播放中切到后台或锁屏时继续播放，可在此暂停");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        session = new MediaSession(this, "jingting");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { sendCmd(ACTION_TOGGLE); }
            @Override public void onPause() { sendCmd(ACTION_TOGGLE); }
            @Override public void onSkipToNext() { sendCmd(ACTION_NEXT); }
            @Override public void onSkipToPrevious() { sendCmd(ACTION_PREV); }
            @Override public void onStop() { sendCmd(ACTION_STOP); }
        });
        session.setActive(true);
    }

    private void sendCmd(String cmd) {
        Intent i = new Intent(ACTION_CONTROL);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_CMD, cmd);
        sendBroadcast(i);
    }

    private PendingIntent actionIntent(String action, int code) {
        Intent i = new Intent(this, PlaybackService.class).setAction(action);
        return PendingIntent.getService(this, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(action) || ACTION_PREV.equals(action)
                || ACTION_NEXT.equals(action)) {
            sendCmd(action);
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            sendCmd(ACTION_STOP);
            stopSelf();
            return START_NOT_STICKY;
        }
        String title = intent == null ? "精听跟读"
            : intent.getStringExtra(EXTRA_TITLE);
        String text = intent == null ? ""
            : intent.getStringExtra(EXTRA_TEXT);
        boolean playing = intent != null
            && intent.getBooleanExtra(EXTRA_PLAYING, false);
        String cover = intent == null ? null
            : intent.getStringExtra(EXTRA_COVER);
        long pos = intent == null ? 0 : intent.getLongExtra(EXTRA_POS, 0);
        long dur = intent == null ? 0 : intent.getLongExtra(EXTRA_DUR, 0);
        if (title == null || title.isEmpty()) title = "精听跟读";
        if (text == null) text = "";
        if (cover != null && !cover.equals(lastCoverPath)) {
            lastCoverPath = cover;
            coverBitmap = null;
            try {
                File f = new File(cover);
                if (f.exists()) coverBitmap = BitmapFactory.decodeFile(cover);
            } catch (Throwable ignored) {}
        }
        Notification n = buildNotification(title, text, playing);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
            running = true;
        } catch (Throwable t) {
            // FGS start can be refused from background on some ROMs;
            // playback itself continues, only the notification is lost.
            running = false;
        }
        updateSession(title, text, playing, pos, dur);
        return START_STICKY;
    }

    private Notification buildNotification(String title, String text,
            boolean playing) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
            | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.MediaStyle style = new Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2);
        if (session != null) style.setMediaSession(session.getSessionToken());
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text.isEmpty() ? "精听跟读" : text)
            .setContentIntent(content)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_previous, "上一句",
                actionIntent(ACTION_PREV, 1)).build())
            .addAction(new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play,
                playing ? "暂停" : "播放",
                actionIntent(ACTION_TOGGLE, 2)).build())
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_next, "下一句",
                actionIntent(ACTION_NEXT, 3)).build());
        if (coverBitmap != null) b.setLargeIcon(coverBitmap);
        return b.build();
    }

    private void updateSession(String title, String text, boolean playing,
            long pos, long dur) {
        if (session == null) return;
        try {
            MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, text)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
            if (coverBitmap != null)
                md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBitmap);
            session.setMetadata(md.build());
            session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING
                        : PlaybackState.STATE_PAUSED,
                    pos, playing ? 1f : 0f)
                .build());
        } catch (Throwable ignored) {}
    }

    @Override public void onDestroy() {
        running = false;
        if (session != null) { session.setActive(false); session.release(); }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
