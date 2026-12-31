package com.uc.jingting;

import android.content.Context;
import android.os.Build;
import android.os.Process;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * v0.20 crash observability: uncaught Java exceptions are appended to
 * filesDir/crash_log.txt before the process dies, and the offline engine
 * records a step breadcrumb (filesDir/offline_breadcrumb.txt) before each
 * risky native step so even a native abort (which no Java handler can
 * catch) leaves a trace the main process can show the user.
 */
final class CrashLog {
    private CrashLog() {}

    static File logFile(Context ctx) { return new File(ctx.getFilesDir(), "crash_log.txt"); }
    static File breadcrumbFile(Context ctx) {
        return new File(ctx.getFilesDir(), "offline_breadcrumb.txt");
    }

    /** Install the uncaught-exception logger once per process. */
    static void install(final Context ctx, final String processName) {
        final Thread.UncaughtExceptionHandler prev =
            Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter sw = new StringWriter();
                error.printStackTrace(new PrintWriter(sw));
                append(ctx, "崩溃 " + now() + " 进程=" + processName
                    + " pid=" + Process.myPid() + " 线程=" + thread.getName()
                    + " 设备=" + Build.MANUFACTURER + " " + Build.MODEL
                    + " Android=" + Build.VERSION.RELEASE
                    + " ABI=" + java.util.Arrays.toString(Build.SUPPORTED_ABIS)
                    + "\n" + sw + "\n");
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(thread, error);
            else { Process.killProcess(Process.myPid()); System.exit(10); }
        });
    }

    static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    static synchronized void append(Context ctx, String text) {
        try (FileOutputStream os = new FileOutputStream(logFile(ctx), true)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
            os.getFD().sync();
        } catch (Throwable ignored) {}
        // keep the log bounded (~256KB, drop the older half)
        try {
            File f = logFile(ctx);
            if (f.length() > 262144) {
                String all = readAll(f);
                String tail = all.substring(all.length() / 2);
                try (FileOutputStream os = new FileOutputStream(f, false)) {
                    os.write(tail.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {}
    }

    static void note(Context ctx, String text) {
        append(ctx, now() + " " + text + "\n");
    }

    /** Record the current offline step (overwrites; fsynced for crash safety). */
    static void breadcrumb(Context ctx, String step, String detail) {
        try (FileOutputStream os = new FileOutputStream(breadcrumbFile(ctx), false)) {
            os.write(Core.offlineBreadcrumb(step, System.currentTimeMillis(), detail)
                .getBytes(StandardCharsets.UTF_8));
            os.getFD().sync();
        } catch (Throwable ignored) {}
    }

    /** Parsed breadcrumb {step, epochMs, detail} or null when absent/invalid. */
    static String[] readBreadcrumb(Context ctx) {
        try {
            File f = breadcrumbFile(ctx);
            if (!f.exists()) return null;
            return Core.parseOfflineBreadcrumb(readAll(f));
        } catch (Throwable t) {
            return null;
        }
    }

    static void clearBreadcrumb(Context ctx) {
        try { breadcrumbFile(ctx).delete(); } catch (Throwable ignored) {}
    }

    static String readLog(Context ctx) {
        try {
            File f = logFile(ctx);
            if (!f.exists() || f.length() == 0) return "";
            String all = readAll(f);
            return all.length() > 12000 ? all.substring(all.length() - 12000) : all;
        } catch (Throwable t) {
            return "";
        }
    }

    static void clearLog(Context ctx) {
        try { logFile(ctx).delete(); } catch (Throwable ignored) {}
        clearBreadcrumb(ctx);
    }

    private static String readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 1048576)];
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                off += n;
            return new String(buf, 0, off, StandardCharsets.UTF_8);
        }
    }
}
